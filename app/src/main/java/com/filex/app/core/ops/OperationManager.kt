package com.filex.app.core.ops

import kotlinx.coroutines.delay

import com.filex.app.core.archive.ArchivePaths

import com.filex.app.core.fs.VolumeInfo

import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.FsException
import com.filex.app.core.fs.PathUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.lingala.zip4j.io.outputstream.ZipOutputStream
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.AesKeyStrength
import net.lingala.zip4j.model.enums.CompressionLevel
import net.lingala.zip4j.model.enums.CompressionMethod
import net.lingala.zip4j.model.enums.EncryptionMethod
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.currentCoroutineContext

/**
 * Runs long file operations (copy / move / delete) off the UI, one coroutine per task.
 *
 * Guarantees:
 *  - never copies/moves a folder into itself
 *  - a failed or cancelled file copy never leaves a half-written file behind
 *  - one bad file is recorded in [TaskState.errors]; the rest of the job continues
 *  - a move only deletes a source folder when everything inside it was moved
 *  - name clashes pause the task and ask the UI ([TaskStatus.Conflict])
 */
class OperationManager(
    private val fs: FileSystem,
    private val scope: CoroutineScope,
    private val onTaskStarted: () -> Unit,
) {
    private val _tasks = MutableStateFlow<List<TaskState>>(emptyList())
    val tasks: StateFlow<List<TaskState>> = _tasks.asStateFlow()

    private val _finished = MutableSharedFlow<TaskState>(extraBufferCapacity = 32)
    /** Emits each task once when it ends (done, failed or cancelled). */
    val finished: SharedFlow<TaskState> = _finished.asSharedFlow()

    private val ids = AtomicLong()
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val pauseHandlers = ConcurrentHashMap<Long, () -> Unit>()

    /** Pauses a pausable task (it stops now and can be resumed by its owner). */
    fun pause(id: Long) {
        pauseHandlers.remove(id)?.invoke()
        jobs[id]?.cancel()
    }
    private val conflicts = ConcurrentHashMap<Long, CompletableDeferred<Pair<ConflictChoice, Boolean>>>()

    fun copy(sources: List<String>, destDir: String) =
        start(OpKind.COPY, sources, destDir) { transfer(sources, destDir, move = false) }

    fun move(sources: List<String>, destDir: String) =
        start(OpKind.MOVE, sources, destDir) { transfer(sources, destDir, move = true) }

    fun delete(paths: List<String>) = start(OpKind.DELETE, paths, null) { this.delete(paths) }

    /**
     * Extracts everything in [archiveRoot] ("…/a.zip!") into [destDir], or into a new
     * sub-folder [newFolder] (made unique) when given. Uses the normal copy path, so
     * conflicts, cancel and progress behave exactly like a copy.
     */
    fun extract(archiveRoot: String, destDir: String, newFolder: String?) =
        start(OpKind.EXTRACT, listOf(archiveRoot), destDir) {
            var target = destDir
            if (newFolder != null) {
                val name = if (!fs.exists(PathUtils.join(destDir, newFolder))) newFolder
                else PathUtils.uniqueName(destDir, newFolder, true) { fs.exists(it) }
                target = PathUtils.join(destDir, name)
                fs.mkdirs(target)
            }
            transfer(fs.list(archiveRoot).map { it.path }, target, move = false)
        }

    /** Creates a ZIP (AES-256 when [password] is set) at [destZip] from [sources]. */
    fun compress(
        sources: List<String>, destZip: String, password: String?,
        level: com.filex.app.core.archive.ZipLevel = com.filex.app.core.archive.ZipLevel.DEFAULT,
        storeCompressed: Boolean = true,
    ) = start(OpKind.COMPRESS, sources, destZip) {
        zipLevel = level; zipStoreCompressed = storeCompressed
        this.compress(sources, destZip, password?.takeIf { it.isNotEmpty() })
    }

    fun cancel(id: Long) {
        conflicts.remove(id)?.cancel()
        jobs[id]?.cancel()
    }

    fun answerConflict(id: Long, choice: ConflictChoice, applyToAll: Boolean) {
        conflicts.remove(id)?.complete(choice to applyToAll)
    }

    fun dismiss(id: Long) = _tasks.update { list -> list.filterNot { it.id == id && !it.isActive } }
    fun clearFinished() = _tasks.update { list -> list.filter { it.isActive } }

    /** Any long-running job (install, export, convert…) with the standard progress/cancel UI. */
    /** [origin]: the screen that owns the task ("downloader", "teledrive"…), opened when its notification is tapped. */
    fun custom(kind: OpKind, title: String, destination: String?, origin: String? = null, body: suspend TaskContext.() -> Unit): Long =
        start(kind, emptyList(), destination, titleOverride = title, origin = origin) { body(this) }

    private fun start(
        kind: OpKind,
        sources: List<String>,
        dest: String?,
        titleOverride: String? = null,
        origin: String? = null,
        body: suspend Run.() -> Unit,
    ): Long {
        val id = ids.incrementAndGet()
        val title = titleOverride ?: when (sources.size) {
            1 -> PathUtils.name(sources.first()).removeSuffix("!")
            else -> "${sources.size} items"
        }
        _tasks.update { it + TaskState(id, kind, title, dest, origin = origin) }
        onTaskStarted()
        val job = scope.launch(Dispatchers.IO) {
            val run = Run(id)
            try {
                run.body()
                run.finish(TaskStatus.Done)
            } catch (e: CancellationException) {
                run.finish(TaskStatus.Cancelled)
            } catch (e: InterruptedException) {
                // A blocking tool stopped by a cancel is a cancel, not a failure.
                run.finish(if (!(coroutineContext[Job]?.isActive ?: true)) TaskStatus.Cancelled else TaskStatus.Failed(e.message ?: "Interrupted"))
            } catch (e: Throwable) {
                run.finish(TaskStatus.Failed(e.message ?: e.javaClass.simpleName))
            } finally {
                pauseHandlers.remove(id)
                jobs.remove(id)
                conflicts.remove(id)
            }
        }
        jobs[id] = job
        return id
    }

    /** Mutable working state of one task; published to [tasks] at most every 120 ms. */
    private inner class Run(val id: Long) : TaskContext {
        var state: TaskState = _tasks.value.first { it.id == id }
        private var lastPublish = 0L
        private var applyToAll: ConflictChoice? = null
        private val errors = ArrayList<String>()
        private val touched = HashSet<String>()

        fun publish(force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (!force && now - lastPublish < 120) return
            // Speed: bytes since the last sample, smoothed so the number doesn't jump around.
            if (speedAt == 0L) { speedAt = now; speedBytes = state.doneBytes }
            else if (now - speedAt >= 1000) {
                val inst = (state.doneBytes - speedBytes) * 1000 / (now - speedAt)
                speed = if (speed == 0L) inst else (speed * 7 + inst * 3) / 10
                speedAt = now; speedBytes = state.doneBytes
            }
            lastPublish = now
            val snapshot = state.copy(errors = errors.toList(), touchedDirs = touched.toSet(), speed = speed.coerceAtLeast(0), pausable = pauseHandler != null)
            _tasks.update { list -> list.map { if (it.id == id) snapshot else it } }
        }

        fun finish(status: TaskStatus) {
            state = state.copy(status = status, currentName = "")
            publish(force = true)
            _finished.tryEmit(state.copy(errors = errors.toList(), touchedDirs = touched.toSet()))
        }

        private fun error(msg: String) {
            if (errors.size < 200) errors += msg
        }

        override fun setTotals(items: Int, bytes: Long) {
            state = state.copy(status = TaskStatus.Running, totalItems = items, totalBytes = bytes)
            publish(force = true)
        }
        override fun progressBytes(n: Long) = addBytes(n)
        override fun step(name: String) = itemDone(name)
        override fun status(text: String) {
            state = state.copy(status = TaskStatus.Running, currentName = text)
            publish(force = true)
        }
        override fun warn(message: String) = error(message)
        override fun touched(dir: String) { touched += dir }
        private var speed = 0L
        private var speedAt = 0L
        private var speedBytes = 0L
        @Volatile var pauseHandler: (() -> Unit)? = null
        override fun pausable(onPause: () -> Unit) { pauseHandler = onPause; pauseHandlers[id] = onPause; publish(force = true) }

        private fun touch(path: String) {
            PathUtils.parent(path)?.let { touched += it }
        }

        private fun addBytes(n: Long) {
            state = state.copy(doneBytes = state.doneBytes + n)
            publish()
        }

        private fun itemDone(name: String) {
            state = state.copy(doneItems = state.doneItems + 1, currentName = name)
            publish()
        }

        // ---------------------------------------------------------------- counting

        private suspend fun count(item: FileItem, followDirs: Boolean, acc: LongArray) {
            currentCoroutineContext().ensureActive()
            acc[0]++
            if (item.isDirectory && (!item.isSymlink || followDirs)) {
                val children = try { fs.list(item.path) } catch (e: FsException) { emptyList() }
                for (c in children) count(c, followDirs, acc)
            } else if (!item.isDirectory) {
                acc[1] += item.size
            }
        }

        // ---------------------------------------------------------------- delete

        suspend fun delete(paths: List<String>) {
            val items = paths.mapNotNull { fs.stat(it) }
            val acc = LongArray(2)
            items.forEach { count(it, followDirs = false, acc = acc) }
            state = state.copy(status = TaskStatus.Running, totalItems = acc[0].toInt())
            publish(force = true)
            for (item in items) {
                deleteTree(item)
                touch(item.path)
            }
        }

        private suspend fun deleteTree(item: FileItem): Boolean {
            currentCoroutineContext().ensureActive()
            var ok = true
            if (item.isDirectory && !item.isSymlink) {
                val children = try {
                    fs.list(item.path)
                } catch (e: FsException) {
                    error("${item.name}: ${e.message}")
                    return false
                }
                for (c in children) if (!deleteTree(c)) ok = false
            }
            if (ok) {
                try {
                    fs.deleteSingle(item.path)
                } catch (e: FsException) {
                    error(e.message ?: "Cannot delete ${item.name}")
                    ok = false
                }
            }
            itemDone(item.name)
            return ok
        }

        // ---------------------------------------------------------------- copy / move

        suspend fun transfer(sources: List<String>, destDir: String, move: Boolean) {
            val destStat = fs.stat(destDir)
            if (destStat == null || !destStat.isDirectory) throw FsException("Destination folder does not exist")
            for (src in sources) {
                // Also catches the same folder written two ways (/sdcard/… vs /storage/emulated/0/…).
                val canonInside = !ArchivePaths.isInside(src) && !ArchivePaths.isInside(destDir) && runCatching {
                    PathUtils.isSameOrInside(java.io.File(destDir).canonicalPath, java.io.File(src).canonicalPath)
                }.getOrDefault(false)
                if (PathUtils.isSameOrInside(destDir, src) || canonInside) {
                    throw FsException("Cannot ${if (move) "move" else "copy"} \"${PathUtils.name(src)}\" into itself")
                }
            }
            var items = sources.mapNotNull { p -> fs.stat(p).also { if (it == null) error("${PathUtils.name(p)}: not found") } }
            destVolume = if (ArchivePaths.isInside(destDir)) null else VolumeInfo.of(destDir)
            // Moves on the same storage are instant renames: do those first, without walking the
            // folder trees (a folder with 50,000 files moves in a blink instead of after a long count).
            var renamed = 0
            if (move) {
                state = state.copy(status = TaskStatus.Running)
                items = items.filter { item ->
                    currentCoroutineContext().ensureActive()
                    if (PathUtils.parent(item.path) == destDir) { renamed++; return@filter false }
                    if (ArchivePaths.isInside(item.path) || ArchivePaths.isInside(destDir)) return@filter true
                    val target = PathUtils.join(destDir, targetName(item.name))
                    if (!fs.exists(target) && fs.rename(item.path, target)) {
                        renamed++; touch(item.path); state = state.copy(currentName = item.name); false
                    } else true
                }
                touched += destDir
                if (items.isEmpty()) {
                    state = state.copy(totalItems = renamed, doneItems = renamed)
                    publish(force = true)
                    return
                }
            }
            val sizes = HashMap<String, LongArray>()
            val total = LongArray(2)
            for (item in items) {
                val acc = LongArray(2)
                count(item, followDirs = false, acc = acc)
                sizes[item.path] = acc
                total[0] += acc[0]; total[1] += acc[1]
            }
            state = state.copy(status = TaskStatus.Running, totalItems = total[0].toInt() + renamed, doneItems = renamed, totalBytes = total[1])
            publish(force = true)
            touched += destDir

            // Pre-flight: know the destination's limits before writing anything.
            val crossVolume = items.any { !VolumeInfo.sameVolume(it.path, destDir) || ArchivePaths.isInside(it.path) }
            if (!move || crossVolume) {
                val free = fs.freeSpace(destDir)
                if (free > 0 && total[1] > free) {
                    throw FsException("Not enough space: needs ${humanSize(total[1])}, only ${humanSize(free)} free on the destination")
                }
            }

            for (item in items) {
                currentCoroutineContext().ensureActive()
                val sameParent = PathUtils.parent(item.path) == destDir
                val acc = sizes[item.path] ?: LongArray(2)
                if (sameParent && move) {
                    // Moving into the folder it is already in: nothing to do.
                    skipProgress(acc)
                    continue
                }
                var target = PathUtils.join(destDir, targetName(item.name))
                if (sameParent) {
                    target = PathUtils.join(destDir, PathUtils.uniqueName(destDir, item.name, item.isDirectory) { fs.exists(it) })
                }
                // Fast path: same-volume rename of a whole top-level item.
                if (move && !fs.exists(target) && fs.rename(item.path, target)) {
                    state = state.copy(currentName = item.name)
                    skipProgress(acc)
                    touch(item.path)
                    continue
                }
                transferItem(item, target, move)
                if (move) touch(item.path)
            }
        }

        private fun skipProgress(acc: LongArray) {
            state = state.copy(doneItems = state.doneItems + acc[0].toInt(), doneBytes = state.doneBytes + acc[1])
            publish()
        }

        /** Returns true when [item] was fully transferred (so a move may delete the source). */
        private suspend fun transferItem(item: FileItem, target: String, move: Boolean): Boolean {
            currentCoroutineContext().ensureActive()
            if (item.isDirectory && item.isSymlink) {
                error("${item.name}: folder shortcuts (symlinks) are skipped")
                itemDone(item.name)
                return false
            }
            var dest = target
            /** File over file: the new one is written beside it and swapped in only once complete. */
            var swapInto: String? = null
            val existing = fs.stat(target)
            // The "existing" file is the source itself (another spelling of the same path, or a name that
            // differs only in letter case on storage that ignores case). Overwriting would delete the
            // source before copying it: keep both for a copy, leave it alone for a move.
            if (existing != null && !ArchivePaths.isInside(item.path) && !ArchivePaths.isInside(target) &&
                com.filex.app.util.FileTrees.same(item.path, target)) {
                if (move) {
                    val acc = LongArray(2); count(item, false, acc); skipProgress(acc); return false
                }
                val parent = PathUtils.parent(target) ?: "/"
                return transferItem(item, PathUtils.join(parent, PathUtils.uniqueName(parent, item.name, item.isDirectory) { fs.exists(it) }), false)
            }
            if (existing != null) {
                val parent = PathUtils.parent(target) ?: "/"
                when (askConflict(item, existing, parent)) {
                    ConflictChoice.SKIP -> {
                        val acc = LongArray(2)
                        count(item, false, acc)
                        skipProgress(acc)
                        return false
                    }
                    ConflictChoice.KEEP_BOTH -> {
                        dest = PathUtils.join(parent, PathUtils.uniqueName(parent, item.name, item.isDirectory) { fs.exists(it) })
                    }
                    ConflictChoice.OVERWRITE -> {
                        val merge = item.isDirectory && existing.isDirectory
                        if (!item.isDirectory && !existing.isDirectory) {
                            // The old file used to be deleted before copying: a copy that then failed
                            // (drive unplugged, source unreadable, cancel) lost both versions.
                            swapInto = target
                        } else if (!merge && !removeForOverwrite(existing)) {
                            val acc = LongArray(2)
                            count(item, false, acc)
                            skipProgress(acc)
                            return false
                        }
                    }
                }
            }

            return try {
                if (item.isDirectory) {
                    fs.mkdirs(dest)
                    itemDone(item.name)
                    val children = fs.list(item.path)
                    var allOk = true
                    for (c in children) {
                        if (!transferItem(c, PathUtils.join(dest, targetName(c.name)), move)) allOk = false
                    }
                    if (move && allOk) fs.deleteSingle(item.path)
                    allOk
                } else if (swapInto != null) {
                    val tmp = PathUtils.join(PathUtils.parent(swapInto) ?: "/", ".${PathUtils.name(swapInto)}.filex-part")
                    // Same drive: moving is just a rename, no need to copy the bytes.
                    val renamed = move && !ArchivePaths.isInside(item.path) && fs.rename(item.path, tmp)
                    if (!renamed) copyFile(item, tmp)
                    // Whatever goes wrong in the swap (false or an error), the moved file goes back where it was;
                    // it must never be left behind as a hidden ".filex-part" in the destination.
                    val swapped = try {
                        fs.replace(tmp, swapInto)
                    } catch (t: Throwable) {
                        if (renamed) runCatching { fs.rename(tmp, item.path) } else runCatching { fs.deleteSingle(tmp) }
                        throw t
                    }
                    if (!swapped) {
                        if (renamed) fs.rename(tmp, item.path) else runCatching { fs.deleteSingle(tmp) }
                        throw FsException("${item.name}: couldn't replace the existing file (it was left as it was)")
                    }
                    if (renamed) { addBytes(item.size); itemDone(item.name); touch(item.path) }
                    else if (move) fs.deleteSingle(item.path)
                    true
                } else {
                    copyFile(item, dest)
                    if (move) fs.deleteSingle(item.path)
                    true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: FsException) {
                error(e.message ?: item.name)
                false
            } catch (e: IOException) {
                error("${item.name}: ${e.message}")
                false
            }
        }

        private suspend fun removeForOverwrite(existing: FileItem): Boolean {
            return if (existing.isDirectory && !existing.isSymlink) {
                // Replacing a folder with a file: remove the folder tree first (no progress accounting).
                val saved = state
                val ok = deleteTree(existing)
                state = state.copy(doneItems = saved.doneItems, doneBytes = saved.doneBytes)
                ok
            } else try {
                fs.deleteSingle(existing.path); true
            } catch (e: FsException) {
                error(e.message ?: existing.name); false
            }
        }

        /** Destination filesystem of the running transfer (null = archive / unknown). */
        private var destVolume: VolumeInfo? = null

        /** Renames items whose names the destination filesystem (FAT/exFAT/NTFS) would reject. */
        private fun targetName(name: String): String {
            if (destVolume?.restrictsNames != true) return name
            val safe = VolumeInfo.safeName(name)
            if (safe != name) error("\"$name\" was saved as \"$safe\" (characters not allowed on this drive)")
            return safe
        }

        /**
         * Copies one file, built for flaky targets (USB OTG, SD cards):
         *  - refuses files FAT32 can't hold, before writing a byte
         *  - 1 MB buffer; data is forced to the device every 64 MB and at the end (fsync),
         *    so "done" really means on the drive and progress isn't just filling RAM
         *  - transient I/O errors are retried (up to 3 attempts) from a clean start
         *  - the written size is verified; a partial file is never left behind
         */
        private suspend fun copyFile(item: FileItem, dest: String) {
            state = state.copy(currentName = item.name)
            publish()
            if (destVolume?.isFat32 == true && item.size > VolumeInfo.FAT32_MAX) {
                throw FsException("${item.name}: ${humanSize(item.size)} is too large for this FAT32 drive (max 4 GB per file). Format it as exFAT to copy it.")
            }
            val buf = ByteArray(1024 * 1024)
            // Plain files the app can reach directly are copied by the kernel (FileChannel.transferTo),
            // without passing every byte through the app — much faster, less battery.
            val direct = !ArchivePaths.isInside(item.path) && !ArchivePaths.isInside(dest) &&
                java.io.File(item.path).canRead() && java.io.File(dest).parentFile?.canWrite() == true
            // Forcing data to the device is what makes USB/SD copies safe, but on internal storage it only
            // slows down folders full of small files; there it's done for big files only.
            val removable = destVolume?.root?.startsWith("/storage/emulated") == false
            val fullSync = removable || item.size >= 16L * 1024 * 1024
            var attempt = 0
            while (true) {
                attempt++
                var written = 0L
                try {
                    if (direct && attempt == 1) {
                        java.io.FileInputStream(item.path).channel.use { inCh ->
                            java.io.FileOutputStream(dest).use { fos ->
                                val outCh = fos.channel
                                val size = inCh.size()
                                var sinceSync = 0L
                                while (written < size) {
                                    currentCoroutineContext().ensureActive()
                                    val n = inCh.transferTo(written, minOf(8L * 1024 * 1024, size - written), outCh)
                                    if (n <= 0) break
                                    written += n; sinceSync += n
                                    addBytes(n)
                                    if (removable && sinceSync >= 64L * 1024 * 1024) { forceToDisk(fos, full = false); sinceSync = 0 }
                                }
                                if (written < size) throw IOException("${item.name}: copy stopped early")
                                if (fullSync) forceToDisk(fos, full = true)
                            }
                        }
                    } else fs.openRead(item.path).use { input ->
                        fs.openWrite(dest).use { out ->
                            var sinceSync = 0L
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                written += n
                                sinceSync += n
                                addBytes(n.toLong())
                                if (removable && sinceSync >= 64L * 1024 * 1024) { forceToDisk(out, full = false); sinceSync = 0 }
                            }
                            out.flush()
                            if (fullSync) forceToDisk(out, full = true)
                        }
                    }
                    val actual = fs.stat(dest)?.size
                    if (actual != null && actual != written) throw IOException("${item.name}: wrote $written bytes but the file has $actual")
                    // The size we counted may differ from what was actually read (file changed meanwhile).
                    if (actual != null && actual != item.size) state = state.copy(doneBytes = state.doneBytes - actual + item.size)
                    break
                } catch (e: Throwable) {
                    // Never leave a truncated file behind.
                    runCatching { fs.deleteSingle(dest) }
                    state = state.copy(doneBytes = state.doneBytes - written)
                    publish()
                    val retry = e is IOException && e !is FsException && attempt < 3 && !isFatal(e)
                    if (!retry) throw e
                    state = state.copy(currentName = "${item.name} (retry ${attempt + 1}/3)")
                    publish(force = true)
                    delay(1500L * attempt)
                }
            }
            fs.setLastModified(dest, item.lastModified)
            itemDone(item.name)
        }

        /** Out of space / read-only / permission problems won't fix themselves: don't retry those. */
        private fun isFatal(e: Throwable): Boolean {
            val m = (e.message ?: "").lowercase()
            return listOf("enospc", "no space", "erofs", "read-only", "eacces", "permission", "efbig", "too large", "enametoolong").any { it in m }
        }

        private fun forceToDisk(out: java.io.OutputStream, full: Boolean) {
            val fos = out as? java.io.FileOutputStream ?: return
            runCatching { if (full) fos.fd.sync() else fos.channel.force(false) }
        }

        // ---------------------------------------------------------------- compress

        var zipLevel = com.filex.app.core.archive.ZipLevel.DEFAULT
        var zipStoreCompressed = true

        suspend fun compress(sources: List<String>, destZip: String, password: String?) {
            if (fs.exists(destZip)) throw FsException("\"${PathUtils.name(destZip)}\" already exists")
            val items = sources.mapNotNull { fs.stat(it) }
            val total = LongArray(2)
            items.forEach { count(it, followDirs = false, acc = total) }
            state = state.copy(status = TaskStatus.Running, totalItems = total[0].toInt(), totalBytes = total[1])
            publish(force = true)
            touch(destZip)
            var ok = false
            try {
                val out = fs.openWrite(destZip)
                val zos = if (password == null) ZipOutputStream(out) else ZipOutputStream(out, password.toCharArray())
                zos.use { z -> for (item in items) zipItem(z, item, item.name, password != null) }
                ok = true
            } finally {
                if (!ok) runCatching { fs.deleteSingle(destZip) }
            }
        }

        private suspend fun zipItem(z: ZipOutputStream, item: FileItem, name: String, encrypt: Boolean) {
            currentCoroutineContext().ensureActive()
            if (item.isDirectory) {
                if (item.isSymlink) { error("${item.name}: folder shortcuts (symlinks) are skipped"); return }
                z.putNextEntry(zipParams("$name/", item, encrypt = false))
                z.closeEntry()
                itemDone(item.name)
                val children = try { fs.list(item.path) } catch (e: FsException) { error("${item.name}: ${e.message}"); return }
                for (c in children) zipItem(z, c, "$name/${c.name}", encrypt)
            } else {
                val input = try {
                    fs.openRead(item.path)
                } catch (e: FsException) {
                    error(e.message ?: item.name); itemDone(item.name); return
                }
                state = state.copy(currentName = item.name)
                z.putNextEntry(zipParams(name, item, encrypt))
                input.use {
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = it.read(buf)
                        if (n < 0) break
                        z.write(buf, 0, n)
                        addBytes(n.toLong())
                    }
                }
                z.closeEntry()
                itemDone(item.name)
            }
        }

        private fun zipParams(name: String, item: FileItem, encrypt: Boolean) = ZipParameters().apply {
            fileNameInZip = name
            val deflate = zipLevel.deflate
            val store = deflate == null || item.isDirectory ||
                (zipStoreCompressed && com.filex.app.core.archive.ZipLevel.isPrecompressed(item.name))
            compressionMethod = if (store) CompressionMethod.STORE else CompressionMethod.DEFLATE
            if (!store) compressionLevel = deflate!!
            // Stored (uncompressed) entries must declare their size up front, or zip4j refuses them.
            if (store) entrySize = if (item.isDirectory) 0 else item.size
            lastModifiedFileTime = item.lastModified.coerceAtLeast(315_532_800_000L) // zip can't store < 1980
            if (encrypt) {
                isEncryptFiles = true
                encryptionMethod = EncryptionMethod.AES
                aesKeyStrength = AesKeyStrength.KEY_STRENGTH_256
            }
        }

        private suspend fun askConflict(src: FileItem, existing: FileItem, targetDir: String): ConflictChoice {
            applyToAll?.let { return it }
            val deferred = CompletableDeferred<Pair<ConflictChoice, Boolean>>()
            conflicts[id] = deferred
            val request = ConflictRequest(
                name = src.name,
                targetDir = targetDir,
                sourceIsDir = src.isDirectory,
                targetIsDir = existing.isDirectory,
                sourceSize = src.size,
                targetSize = existing.size,
                sourceModified = src.lastModified,
                targetModified = existing.lastModified,
            )
            state = state.copy(status = TaskStatus.Conflict(request))
            publish(force = true)
            val (choice, all) = withContext(Dispatchers.Default) { deferred.await() }
            if (all) applyToAll = choice
            state = state.copy(status = TaskStatus.Running)
            publish(force = true)
            return choice
        }
    }
}

internal fun humanSize(b: Long): String = com.filex.app.util.Format.size(b)

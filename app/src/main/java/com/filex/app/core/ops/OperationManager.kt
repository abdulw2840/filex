package com.filex.app.core.ops

import com.filex.app.core.fs.wholeOrNothing
import com.filex.app.core.archive.applyEncryption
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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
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

    /**
     * The same ended tasks, kept until [OperationService] reads them: a task can fail before the service has
     * started and subscribed (a SharedFlow without subscribers drops it). Read by the service only.
     */
    private val _results = kotlinx.coroutines.channels.Channel<TaskState>(64, kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    val results: kotlinx.coroutines.channels.ReceiveChannel<TaskState> get() = _results

    /** How the last tasks ended. A clean one leaves [tasks] the moment it's done, so looking there afterwards finds nothing. */
    private val endings = object : LinkedHashMap<Long, TaskState>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, TaskState>?) = size > 200
    }
    private fun remember(t: TaskState) = synchronized(endings) { endings[t.id] = t }

    /**
     * Waits for task [id] to end and returns how it did, however quickly it was over. Null only for a task that never
     * existed (or ended ages ago). Screens that show a result use this instead of watching [tasks].
     */
    suspend fun awaitEnd(id: Long): TaskState? {
        tasks.first { list -> list.none { it.id == id && it.isActive } }
        return synchronized(endings) { endings[id] }
    }

    private fun reportEnded(t: TaskState) {
        _finished.tryEmit(t)
        _results.trySend(t)
    }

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
            var made: String? = null
            if (newFolder != null) {
                val restricts = !ArchivePaths.isInside(destDir) && VolumeInfo.of(destDir).restrictsNames
                val wanted = if (restricts) VolumeInfo.safeName(newFolder) else newFolder
                val name = if (!fs.exists(PathUtils.join(destDir, wanted))) wanted
                else PathUtils.uniqueName(destDir, wanted, true) { fs.exists(it) }
                target = PathUtils.join(destDir, name)
                fs.mkdirs(target)
                made = target
            }
            try {
                transfer(fs.list(archiveRoot).map { it.path }, target, move = false)
            } finally {
                // Wrong password / unreadable archive: don't leave behind the empty folder made for it.
                made?.let { m -> runCatching { if (fs.list(m).isEmpty()) fs.deleteSingle(m) } }
            }
        }

    /** Creates a ZIP (AES-256 when [password] is set) at [destZip] from [sources]. */
    fun compress(
        sources: List<String>, destZip: String, password: String?,
        level: com.filex.app.core.archive.ZipLevel = com.filex.app.core.archive.ZipLevel.DEFAULT,
        storeCompressed: Boolean = true,
        encryption: com.filex.app.core.archive.ZipEncryption = com.filex.app.core.archive.ZipEncryption.AES_256,
    ) = start(OpKind.COMPRESS, sources, destZip) {
        zipLevel = level; zipStoreCompressed = storeCompressed; zipEncryption = encryption
        this.compress(sources, destZip, password?.takeIf { it.isNotEmpty() })
    }

    fun cancel(id: Long) {
        conflicts.remove(id)?.cancel()
        jobs[id]?.cancel()
    }

    fun answerConflict(id: Long, choice: ConflictChoice, applyToAll: Boolean) {
        conflicts.remove(id)?.complete(choice to applyToAll)
    }

    private val _shown = MutableStateFlow<Long?>(null)
    /** The task whose progress window is open, over whatever page; null = none, or it was sent to the background. */
    val shown: StateFlow<Long?> = _shown.asStateFlow()
    fun show(id: Long?) { _shown.value = id }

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
        // Registered before it can run: a cancel/pause right after starting must find the job.
        val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
            val run = Run(id)
            // Speed and time left go on counting while a slow drive keeps the copy waiting.
            val beat = launch { while (true) { delay(500); run.beat() } }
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
                beat.cancel()
                pauseHandlers.remove(id)
                jobs.remove(id)
                conflicts.remove(id)
            }
        }
        jobs[id] = job
        job.invokeOnCompletion { _ ->
            jobs.remove(id, job)
            pauseHandlers.remove(id)
            conflicts.remove(id)
            // Cancelled before its body ever ran: it must not stay "Preparing" forever.
            val stuck = _tasks.value.firstOrNull { it.id == id && it.isActive }
            if (stuck != null) {
                val ended = stuck.copy(status = TaskStatus.Cancelled, currentName = "")
                remember(ended)
                _tasks.update { list -> list.map { if (it.id == id) ended else it } }
                reportEnded(ended)
            }
        }
        job.start()
        return id
    }

    /** Mutable working state of one task; published to [tasks] at most every 120 ms. */
    private inner class Run(val id: Long) : TaskContext {
        var state: TaskState = _tasks.value.first { it.id == id }
        private var lastPublish = 0L
        /** "Apply to all" answers, kept per conflict shape (file-file, folder-folder, file-folder). */
        private val applyToAll = HashMap<String, ConflictChoice>()
        /** Folders this task created, so a walk never descends into its own output. */
        private val madeDirs = HashSet<String>()
        /** Names already reported as renamed for FAT/exFAT. */
        private val warnedNames = HashSet<String>()
        // Custom task bodies may report from several threads.
        private val errors = java.util.Collections.synchronizedList(ArrayList<String>())
        private val touched = java.util.Collections.synchronizedSet(HashSet<String>())
        private fun errorsNow(): List<String> = synchronized(errors) { errors.toList() }
        private fun touchedNow(): Set<String> = synchronized(touched) { touched.toSet() }

        // Several threads can report at once: one at a time, or their counts overwrite each other.
        @Synchronized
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
            val snapshot = state.copy(errors = errorsNow(), touchedDirs = touchedNow(), speed = speed.coerceAtLeast(0), pausable = pauseHandler != null)
            _tasks.update { list -> list.map { if (it.id == id) snapshot else it } }
        }

        /** Nothing new to tell, but time went by. */
        @Synchronized
        fun beat() { if (state.status is TaskStatus.Running && state.totalBytes > 0) publish() }

        fun finish(status: TaskStatus) {
            synchronized(this) { state = state.copy(status = status, currentName = "") }
            // Kept before it's shown as over: whoever waits for the end finds it there.
            remember(state.copy(errors = errorsNow(), touchedDirs = touchedNow()))
            publish(force = true)
            reportEnded(state.copy(errors = errorsNow(), touchedDirs = touchedNow()))
        }

        private fun error(msg: String) {
            synchronized(errors) { if (errors.size < 200) errors += msg }
        }

        @Synchronized
        override fun setTotals(items: Int, bytes: Long) {
            state = state.copy(status = TaskStatus.Running, totalItems = items.coerceAtLeast(0), totalBytes = bytes)
            publish(force = true)
        }
        override fun progressBytes(n: Long) = addBytes(n)
        @Synchronized
        override fun alreadyThere(n: Long) {
            speedBytes += n
            addBytes(n)
        }
        override fun step(name: String) = itemDone(name)
        @Synchronized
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

        @Synchronized
        private fun addBytes(n: Long) {
            state = state.copy(doneBytes = state.doneBytes + n)
            publish()
        }

        @Synchronized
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
            state = state.copy(status = TaskStatus.Running, totalItems = acc[0].toIntCapped())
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

        /** The originals go once they're copied. */
        private var moving = false

        suspend fun transfer(sources: List<String>, destDirIn: String, move: Boolean) {
            moving = move
            // "/a/b/" and "/a/b" are the same folder (the same-parent checks below compare strings).
            val destDir = if (destDirIn.length > 1) destDirIn.trimEnd('/').ifEmpty { "/" } else destDirIn
            val destStat = fs.stat(destDir)
            if (destStat == null || !destStat.isDirectory) throw FsException("Destination folder does not exist")
            for (src in sources) {
                // Also catches the same folder written two ways (/sdcard/… vs /storage/emulated/0/…, /data/media/0,
                // letter case on shared storage). Fails closed: a path that can't be resolved is compared as written.
                if (SamePlace.inside(destDir, src)) {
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
            state = state.copy(status = TaskStatus.Running, totalItems = (total[0] + renamed).toIntCapped(), doneItems = renamed, totalBytes = total[1])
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
            state = state.copy(doneItems = (state.doneItems + acc[0]).toIntCapped(), doneBytes = state.doneBytes + acc[1])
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
                        // A link to a folder is not a folder to merge into: it is replaced like a file.
                        val existingIsDir = existing.isDirectory && !existing.isSymlink
                        if (!item.isDirectory && !existingIsDir) {
                            // The old file used to be deleted before copying: a copy that then failed
                            // (drive unplugged, source unreadable, cancel) lost both versions.
                            swapInto = target
                        } else if (item.isDirectory != existingIsDir) {
                            // File over folder or folder over file: copy first, remove the old one only after.
                            return replaceShape(item, existing, target, move)
                        }
                    }
                }
            }

            return try {
                if (item.isDirectory) {
                    // Listed before the copy's folder exists, and our own new folders are never walked:
                    // a copy into itself that slipped past the checks can't recurse until the disk is full.
                    val children = fs.list(item.path)
                    fs.mkdirs(dest)
                    madeDirs += SamePlace.normalize(dest)
                    itemDone(item.name)
                    var allOk = true
                    for (c in children) {
                        if (SamePlace.normalize(c.path) in madeDirs) continue
                        if (!transferItem(c, PathUtils.join(dest, targetName(c.name)), move)) allOk = false
                    }
                    if (move && allOk) fs.deleteSingle(item.path)
                    allOk
                } else if (swapInto != null) {
                    val swapDir = PathUtils.parent(swapInto) ?: "/"
                    // A fresh name each time: never a user's own file, nor another copy's temp file.
                    val tmp = PathUtils.join(swapDir, tempName(swapDir, PathUtils.name(swapInto), "filex-part"))
                    // Same drive: moving is just a rename, no need to copy the bytes.
                    val renamed = move && !ArchivePaths.isInside(item.path) && fs.rename(item.path, tmp)
                    val whole = renamed || copyFile(item, tmp)
                    // Whatever goes wrong in the swap (false or an error), the moved file goes back where it was;
                    // if even that fails, say exactly where it is.
                    val stranded = "${item.name}: couldn't put it back; it is now \"${PathUtils.name(tmp)}\" in $swapDir"
                    val swapped = try {
                        com.filex.app.core.fs.RootFileSystem.replaceWarning.remove()
                        fs.replace(tmp, swapInto).also {
                            // Root swapped it in but couldn't give it the old owner / permissions: not fatal, but said.
                            com.filex.app.core.fs.RootFileSystem.replaceWarning.get()?.let { w -> error(w) }
                            com.filex.app.core.fs.RootFileSystem.replaceWarning.remove()
                        }
                    } catch (t: Throwable) {
                        if (renamed) { if (!runCatching { fs.rename(tmp, item.path) }.getOrDefault(false)) error(stranded) }
                        else runCatching { fs.deleteSingle(tmp) }
                        throw t
                    }
                    if (!swapped) {
                        if (renamed) {
                            if (!runCatching { fs.rename(tmp, item.path) }.getOrDefault(false)) {
                                throw FsException("${item.name}: couldn't replace the existing file (it was left as it was), and couldn't put the moved file back; it is now \"${PathUtils.name(tmp)}\" in $swapDir")
                            }
                        } else runCatching { fs.deleteSingle(tmp) }
                        throw FsException("${item.name}: couldn't replace the existing file (it was left as it was)")
                    }
                    if (renamed) { addBytes(item.size); itemDone(item.name); touch(item.path) }
                    else if (move) return dropSource(item, whole)
                    true
                } else {
                    val whole = copyFile(item, dest)
                    if (move) dropSource(item, whole) else true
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

        /** A move's last step. Something that was still being written to while it was copied keeps its original: the copy is an older state. */
        private fun dropSource(item: FileItem, unchanged: Boolean): Boolean {
            if (!unchanged) { error("${item.name}: it changed while it was being moved, so the original was kept too"); return false }
            fs.deleteSingle(item.path)
            return true
        }

        /**
         * File over folder or folder over file (or over a link). The new item is first copied completely under a
         * hidden temporary name beside the old one; only then is the old one set aside, the new one renamed into
         * place, and the old one deleted. Any failure or cancel before that leaves the old item untouched.
         */
        private suspend fun replaceShape(item: FileItem, existing: FileItem, target: String, move: Boolean): Boolean {
            val parent = PathUtils.parent(target) ?: "/"
            val name = PathUtils.name(target)
            val tmp = PathUtils.join(parent, tempName(parent, name, "filex-part"))
            val kept = "${item.name}: \"$name\" in $parent was kept as it was"
            var whole = true
            val copied = try {
                if (item.isDirectory) transferItem(item, tmp, move = false) else { whole = copyFile(item, tmp); true }
            } catch (e: CancellationException) {
                removeQuietly(tmp)
                throw e
            } catch (e: FsException) {
                error(e.message ?: item.name); false
            } catch (e: IOException) {
                error("${item.name}: ${e.message}"); false
            }
            if (!copied) {
                removeQuietly(tmp)
                error(kept)
                return false
            }
            val aside = PathUtils.join(parent, tempName(parent, name, "filex-old"))
            if (!runCatching { fs.rename(target, aside) }.getOrDefault(false)) {
                removeQuietly(tmp)
                error("${item.name}: couldn't replace \"$name\" (it was left as it was)")
                return false
            }
            if (!runCatching { fs.rename(tmp, target) }.getOrDefault(false)) {
                val back = runCatching { fs.rename(aside, target) }.getOrDefault(false)
                removeQuietly(tmp)
                error(if (back) "${item.name}: couldn't replace \"$name\" (it was left as it was)"
                    else "${item.name}: couldn't replace \"$name\"; the old one is now \"${PathUtils.name(aside)}\" in $parent")
                return false
            }
            // The new item is in place; now the old one goes.
            if (!removeQuietly(aside)) error("${existing.name}: the replaced item couldn't be fully deleted; what's left is \"${PathUtils.name(aside)}\" in $parent")
            if (move) {
                val src = fs.stat(item.path)
                if (!whole || src != null && !item.isDirectory && (src.size != item.size || src.lastModified != item.lastModified)) return dropSource(item, false)
                // A folder that got something new meanwhile keeps it: only what was copied goes.
                if (src != null && item.isDirectory && !sameTree(item.path, target)) { error("${item.name}: it changed while it was being moved, so the original was kept too"); return false }
                if (src != null && !deleteSilently(src)) error("${item.name}: copied, but the original couldn't be fully removed")
                else touch(item.path)
            }
            return true
        }

        /** Everything in folder [from] is in [to] too, the files as big. */
        private suspend fun sameTree(from: String, to: String): Boolean = runCatching { fs.list(from) }.getOrNull()?.all { c ->
            val there = fs.stat(PathUtils.join(to, targetName(c.name))) ?: return@all false
            if (c.isDirectory && !c.isSymlink) there.isDirectory && sameTree(c.path, there.path) else c.isSymlink || there.size == c.size
        } == true

        /** Deletes [item]'s tree (never following links) without counting it as progress. */
        private suspend fun deleteSilently(item: FileItem): Boolean {
            val saved = state
            val ok = deleteTree(item)
            state = state.copy(doneItems = saved.doneItems, doneBytes = saved.doneBytes)
            return ok
        }

        /** Removes a temporary item even while the task is being cancelled. True when nothing is left. */
        private suspend fun removeQuietly(path: String): Boolean = withContext(NonCancellable) {
            val found = runCatching { fs.stat(path) }.getOrNull() ?: return@withContext true
            deleteSilently(found)
        }

        /** ".name.<random>.suffix", short enough for any filesystem and not taken in [dir]. */
        private fun tempName(dir: String, name: String, suffix: String): String {
            var short = name.take(40)
            if (short.isNotEmpty() && short.last().isHighSurrogate()) short = short.dropLast(1)
            repeat(20) {
                val nonce = java.lang.Long.toHexString(kotlin.random.Random.nextLong() ushr 16)
                val candidate = ".$short.$nonce.$suffix"
                if (!fs.exists(PathUtils.join(dir, candidate))) return candidate
            }
            throw FsException("$name: couldn't find a free temporary name in $dir")
        }

        /** Destination filesystem of the running transfer (null = archive / unknown). */
        private var destVolume: VolumeInfo? = null

        /** Renames items whose names the destination filesystem (FAT/exFAT/NTFS) would reject. */
        private fun targetName(name: String): String {
            if (destVolume?.restrictsNames != true) return name
            val safe = VolumeInfo.safeName(name)
            if (safe != name && warnedNames.add(name)) error("\"$name\" was saved as \"$safe\" (characters not allowed on this drive)")
            return safe
        }

        /**
         * Copies one file, built for flaky targets (USB OTG, SD cards):
         *  - refuses files FAT32 can't hold, before writing a byte
         *  - 1 MB buffer; data is forced to the device every 64 MB and at the end (fsync),
         *    so "done" really means on the drive and progress isn't just filling RAM
         *  - transient I/O errors are retried (up to 3 attempts) from a clean start
         *  - the written size is verified; a partial file is never left behind
         *  - a source that ends too early (a root shell killed, a server hanging up quietly) is a failure, not a short file
         * True when the source is still what was copied (see [dropSource]).
         */
        private suspend fun copyFile(item: FileItem, dest: String): Boolean {
            state = state.copy(currentName = item.name)
            publish()
            if (destVolume?.isFat32 == true && item.size > VolumeInfo.FAT32_MAX) {
                throw FsException("${item.name}: ${humanSize(item.size)} is too large for this FAT32 drive (max 4 GB per file). Format it as exFAT to copy it.")
            }
            // Only made when it's needed: a folder of thousands of small files would ask for a megabyte each.
            val buf by lazy(LazyThreadSafetyMode.NONE) { ByteArray(1024 * 1024) }
            // Plain files the app can reach directly are copied by the kernel (FileChannel.transferTo),
            // without passing every byte through the app — much faster, less battery.
            val direct = !ArchivePaths.isInside(item.path) && !ArchivePaths.isInside(dest) &&
                java.io.File(item.path).canRead() && java.io.File(dest).parentFile?.canWrite() == true
            // Forcing data to the device is what makes USB/SD copies safe, but on internal storage it only
            // slows down folders full of small files; there it's done for big files only.
            val plain = !ArchivePaths.isInside(item.path) && !com.filex.app.core.fs.RemotePaths.isInside(item.path)
            val local = java.io.File(item.path).takeIf { plain && it.canRead() }
            var stamp = 0L
            var total = 0L
            val removable = destVolume?.root?.startsWith("/storage/emulated") == false
            val flush = Flush(removable)
            // Moved, the copy is soon the only one: it has to be on the storage before the original goes, also if the battery dies.
            val fullSync = removable || item.size >= (if (moving) 1L else 16L) * 1024 * 1024
            var attempt = 0
            while (true) {
                attempt++
                var written = 0L
                // Only a file this attempt opened for writing may be deleted on failure: if opening the
                // source failed, whatever is at [dest] isn't ours.
                var created = false
                stamp = local?.lastModified() ?: 0L
                try {
                    if (direct && attempt == 1) {
                        java.io.FileInputStream(item.path).channel.use { inCh ->
                            java.io.FileOutputStream(dest).also { created = true }.use { fos ->
                                val outCh = fos.channel
                                val size = inCh.size()
                                while (written < size) {
                                    currentCoroutineContext().ensureActive()
                                    val n = inCh.transferTo(written, minOf(flush.piece, size - written), outCh)
                                    if (n <= 0) break
                                    written += n
                                    flush.wrote(fos, n)
                                    addBytes(n)
                                }
                                if (written < size) throw IOException("${item.name}: copy stopped early")
                                if (fullSync) forceToDisk(fos, full = true)
                            }
                        }
                    } else fs.openRead(item.path).use { input ->
                        fs.openWrite(dest).also { created = true }.use { out -> out.wholeOrNothing {
                            // Past the size this item said it holds (a single .gz, or an archive entry with a false
                            // size), the space check before the copy no longer covers it: stop before the storage fills.
                            val guard = com.filex.app.core.fs.SpaceGuard { fs.freeSpace(PathUtils.parent(dest) ?: "/") }
                            while (true) {
                                currentCoroutineContext().ensureActive()
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                written += n
                                flush.wrote(out, n.toLong())
                                addBytes(n.toLong())
                                if (written > item.size) guard.wrote(n.toLong())
                            }
                            out.flush()
                            if (fullSync) forceToDisk(out, full = true)
                        } }
                    }
                    // Less came than there is. (An archive entry can lie about its size; those are checked by their checksum.)
                    if (written < item.size && !ArchivePaths.isInside(item.path) && !madeUp(item.path)) {
                        val now = fs.stat(item.path)?.size
                        if (now == null || now > written) throw IOException("${item.name}: only ${humanSize(written)} of ${humanSize(item.size)} could be read")
                    }
                    total = written
                    val actual = fs.stat(dest)?.size
                    if (actual != null && actual != written) throw IOException("${item.name}: wrote $written bytes but the file has $actual")
                    // The size we counted may differ from what was actually read (file changed meanwhile).
                    if (actual != null && actual != item.size) state = state.copy(doneBytes = state.doneBytes - actual + item.size)
                    break
                } catch (e: Throwable) {
                    // Never leave a truncated file behind.
                    if (created) runCatching { fs.deleteSingle(dest) }
                    state = state.copy(doneBytes = state.doneBytes - written)
                    publish()
                    // A server that says no (no room, not allowed) says it again; only a connection that broke is worth another try.
                    val retry = e is IOException && e !is FsException && e !is com.filex.app.core.net.ServerRefusal && attempt < 3 && !isFatal(e)
                    if (!retry) throw if (e is IOException && com.filex.app.core.fs.SpaceGuard.isFull(e)) {
                        FsException("${item.name}: your storage is full. Free some space and try again.", e)
                    } else e
                    state = state.copy(currentName = "${item.name} (retry ${attempt + 1}/3)")
                    publish(force = true)
                    delay(1500L * attempt)
                }
            }
            fs.setLastModified(dest, item.lastModified)
            itemDone(item.name)
            return local == null || (local.length() == total && local.lastModified() == stamp)
        }

        /** /proc, /sys and /dev: the system makes these up as they're read, and the sizes it gives (often 4096) mean nothing. */
        private fun madeUp(path: String): Boolean {
            val p = com.filex.app.core.fs.RemotePaths.split(path)?.second ?: path
            return listOf("/proc/", "/sys/", "/dev/", "/config/", "/acct/", "/d/").any { p.startsWith(it) }
        }

        /** Out of space / read-only / permission problems won't fix themselves: don't retry those. */
        private fun isFatal(e: Throwable): Boolean {
            val m = (e.message ?: "").lowercase()
            return listOf("enospc", "no space", "erofs", "read-only", "eacces", "permission", "efbig", "too large", "enametoolong", "enoent", "no such file").any { it in m }
        }

        /**
         * A card or USB drive takes data far slower than Android hands it over: without waiting for it, the progress would race
         * ahead and then stand still for seconds. So it's written through in small steps, each as big as the drive manages in
         * about a third of a second: the numbers stay live, and pulling the drive early costs little.
         */
        private inner class Flush(private val on: Boolean) {
            private var step = 4L shl 20
            private var open = 0L
            /** How much to hand over at once. */
            val piece: Long get() = if (on) minOf(step, 4L shl 20) else 8L shl 20
            fun wrote(out: java.io.OutputStream, n: Long) {
                if (!on) return
                open += n
                if (open < step) return
                val from = System.nanoTime()
                forceToDisk(out, full = false)
                val ms = (System.nanoTime() - from) / 1_000_000
                open = 0
                step = when { ms > 500 -> maxOf(step / 2, 1L shl 20); ms < 180 -> minOf(step * 2, 64L shl 20); else -> step }
            }
        }

        private fun forceToDisk(out: java.io.OutputStream, full: Boolean) {
            val fos = out as? java.io.FileOutputStream ?: return
            runCatching { if (full) fos.fd.sync() else fos.channel.force(false) }
        }

        // ---------------------------------------------------------------- compress

        var zipLevel = com.filex.app.core.archive.ZipLevel.DEFAULT
        var zipStoreCompressed = true
        var zipEncryption = com.filex.app.core.archive.ZipEncryption.AES_256

        suspend fun compress(sources: List<String>, destZip: String, password: String?) {
            // A zip inside a folder being zipped would be read while it grows, until the disk is full.
            for (src in sources) if (SamePlace.inside(destZip, src)) {
                throw FsException("Can't save \"${PathUtils.name(destZip)}\" inside \"${PathUtils.name(src)}\", which is being compressed. Choose another folder.")
            }
            if (fs.exists(destZip)) throw FsException("\"${PathUtils.name(destZip)}\" already exists")
            val items = sources.mapNotNull { fs.stat(it) }
            val total = LongArray(2)
            items.forEach { count(it, followDirs = false, acc = total) }
            state = state.copy(status = TaskStatus.Running, totalItems = total[0].toIntCapped(), totalBytes = total[1])
            publish(force = true)
            touch(destZip)
            var ok = false
            var created = false
            try {
                val out = fs.openWrite(destZip).also { created = true }
                val zos = try {
                    if (password == null) ZipOutputStream(out) else ZipOutputStream(out, password.toCharArray())
                } catch (t: Throwable) {
                    runCatching { out.close() }
                    throw t
                }
                zos.use { z -> out.wholeOrNothing { for (item in items) zipItem(z, item, item.name, password != null) } }
                ok = true
            } finally {
                if (!ok && created) runCatching { fs.deleteSingle(destZip) }
            }
        }

        private suspend fun zipItem(z: ZipOutputStream, item: FileItem, name: String, encrypt: Boolean) {
            currentCoroutineContext().ensureActive()
            if (item.isDirectory) {
                if (item.isSymlink) { error("${item.name}: folder shortcuts (symlinks) are skipped"); itemDone(item.name); return }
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
                (zipStoreCompressed && zipLevel != com.filex.app.core.archive.ZipLevel.MAXIMUM && zipLevel != com.filex.app.core.archive.ZipLevel.SMALLEST && com.filex.app.core.archive.ZipLevel.isPrecompressed(item.name))
            compressionMethod = if (store) CompressionMethod.STORE else CompressionMethod.DEFLATE
            if (!store) compressionLevel = deflate!!
            // Stored (uncompressed) entries must declare their size up front, or zip4j refuses them.
            if (store) entrySize = if (item.isDirectory) 0 else item.size
            lastModifiedFileTime = item.lastModified.coerceAtLeast(315_532_800_000L) // zip can't store < 1980
            if (encrypt) applyEncryption("x", zipEncryption)
        }

        private suspend fun askConflict(src: FileItem, existing: FileItem, targetDir: String): ConflictChoice {
            val existingIsDir = existing.isDirectory && !existing.isSymlink
            // "Overwrite all" for files must never silently wipe a folder later on: each shape asks once.
            val shape = when {
                src.isDirectory && existingIsDir -> "dir"
                !src.isDirectory && !existingIsDir -> "file"
                else -> "mixed"
            }
            applyToAll[shape]?.let { return it }
            val deferred = CompletableDeferred<Pair<ConflictChoice, Boolean>>()
            conflicts[id] = deferred
            val request = ConflictRequest(
                name = src.name,
                targetDir = targetDir,
                sourceIsDir = src.isDirectory,
                targetIsDir = existingIsDir,
                sourceSize = src.size,
                targetSize = existing.size,
                sourceModified = src.lastModified,
                targetModified = existing.lastModified,
            )
            state = state.copy(status = TaskStatus.Conflict(request))
            publish(force = true)
            val (choice, all) = withContext(Dispatchers.Default) { deferred.await() }
            if (all) applyToAll[shape] = choice
            state = state.copy(status = TaskStatus.Running)
            publish(force = true)
            return choice
        }
    }
}

internal fun humanSize(b: Long): String = com.filex.app.util.Format.size(b)

private fun Long.toIntCapped(): Int = coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()

/**
 * Compares locations the way Android storage really works, for "is this inside that?" safety checks.
 * /sdcard, /storage/self/primary and /data/media/<n> are /storage/emulated/<n>; /mnt/media_rw/<id> is
 * /storage/<id>; shared storage ignores letter case.
 */
internal object SamePlace {
    fun normalize(path: String): String {
        val parts = ArrayList<String>()
        for (seg in path.split('/')) when (seg) {
            "", "." -> {}
            ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.size - 1)
            else -> parts += seg
        }
        var p = "/" + parts.joinToString("/")
        fun alias(from: String, to: String) {
            if (p == from || p.startsWith("$from/")) p = to + p.substring(from.length)
        }
        alias("/sdcard", "/storage/emulated/0")
        alias("/mnt/sdcard", "/storage/emulated/0")
        alias("/storage/self/primary", "/storage/emulated/0")
        Regex("^/data/media/(\\d+)(?=/|$)").find(p)?.let { m -> p = "/storage/emulated/" + m.groupValues[1] + p.substring(m.value.length) }
        Regex("^/mnt/media_rw/([^/]+)(?=/|$)").find(p)?.let { m -> p = "/storage/" + m.groupValues[1] + p.substring(m.value.length) }
        if (p.startsWith("/storage/")) p = p.lowercase()
        return p
    }

    /** True when [child] is [ancestor] or inside it, by spelling or after resolving links. Errs on "inside". */
    fun inside(child: String, ancestor: String): Boolean {
        if (PathUtils.isSameOrInside(normalize(child), normalize(ancestor))) return true
        // The ancestor's own last part isn't resolved: a link being copied is not the folder it points to.
        val c = runCatching { java.io.File(child).canonicalPath }.getOrNull() ?: return false
        val a = runCatching {
            val f = java.io.File(ancestor)
            val parent = f.parentFile ?: return@runCatching f.canonicalPath
            PathUtils.join(parent.canonicalPath, f.name)
        }.getOrNull() ?: return false
        return PathUtils.isSameOrInside(normalize(c), normalize(a))
    }
}

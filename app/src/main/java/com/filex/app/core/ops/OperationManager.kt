package com.filex.app.core.ops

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
    private val conflicts = ConcurrentHashMap<Long, CompletableDeferred<Pair<ConflictChoice, Boolean>>>()

    fun copy(sources: List<String>, destDir: String) = start(OpKind.COPY, sources, destDir)
    fun move(sources: List<String>, destDir: String) = start(OpKind.MOVE, sources, destDir)
    fun delete(paths: List<String>) = start(OpKind.DELETE, paths, null)

    fun cancel(id: Long) {
        conflicts.remove(id)?.cancel()
        jobs[id]?.cancel()
    }

    fun answerConflict(id: Long, choice: ConflictChoice, applyToAll: Boolean) {
        conflicts.remove(id)?.complete(choice to applyToAll)
    }

    fun dismiss(id: Long) = _tasks.update { list -> list.filterNot { it.id == id && !it.isActive } }
    fun clearFinished() = _tasks.update { list -> list.filter { it.isActive } }

    private fun start(kind: OpKind, sources: List<String>, dest: String?): Long {
        val id = ids.incrementAndGet()
        val title = when (sources.size) {
            1 -> PathUtils.name(sources.first())
            else -> "${sources.size} items"
        }
        _tasks.update { it + TaskState(id, kind, title, dest) }
        onTaskStarted()
        val job = scope.launch(Dispatchers.IO) {
            val run = Run(id)
            try {
                when (kind) {
                    OpKind.DELETE -> run.delete(sources)
                    else -> run.transfer(sources, dest!!, kind == OpKind.MOVE)
                }
                run.finish(TaskStatus.Done)
            } catch (e: CancellationException) {
                run.finish(TaskStatus.Cancelled)
            } catch (e: Throwable) {
                run.finish(TaskStatus.Failed(e.message ?: e.javaClass.simpleName))
            } finally {
                jobs.remove(id)
                conflicts.remove(id)
            }
        }
        jobs[id] = job
        return id
    }

    /** Mutable working state of one task; published to [tasks] at most every 120 ms. */
    private inner class Run(val id: Long) {
        var state: TaskState = _tasks.value.first { it.id == id }
        private var lastPublish = 0L
        private var applyToAll: ConflictChoice? = null
        private val errors = ArrayList<String>()
        private val touched = HashSet<String>()

        fun publish(force: Boolean = false) {
            val now = System.currentTimeMillis()
            if (!force && now - lastPublish < 120) return
            lastPublish = now
            val snapshot = state.copy(errors = errors.toList(), touchedDirs = touched.toSet())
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
                if (PathUtils.isSameOrInside(destDir, src)) {
                    throw FsException("Cannot ${if (move) "move" else "copy"} \"${PathUtils.name(src)}\" into itself")
                }
            }
            val items = sources.mapNotNull { p -> fs.stat(p).also { if (it == null) error("${PathUtils.name(p)}: not found") } }
            val sizes = HashMap<String, LongArray>()
            val total = LongArray(2)
            for (item in items) {
                val acc = LongArray(2)
                count(item, followDirs = false, acc = acc)
                sizes[item.path] = acc
                total[0] += acc[0]; total[1] += acc[1]
            }
            state = state.copy(status = TaskStatus.Running, totalItems = total[0].toInt(), totalBytes = total[1])
            publish(force = true)
            touched += destDir

            for (item in items) {
                currentCoroutineContext().ensureActive()
                val sameParent = PathUtils.parent(item.path) == destDir
                val acc = sizes[item.path] ?: LongArray(2)
                if (sameParent && move) {
                    // Moving into the folder it is already in: nothing to do.
                    skipProgress(acc)
                    continue
                }
                var target = PathUtils.join(destDir, item.name)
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
            val existing = fs.stat(target)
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
                        if (!merge && !removeForOverwrite(existing)) {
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
                        if (!transferItem(c, PathUtils.join(dest, c.name), move)) allOk = false
                    }
                    if (move && allOk) fs.deleteSingle(item.path)
                    allOk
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

        private suspend fun copyFile(item: FileItem, dest: String) {
            state = state.copy(currentName = item.name)
            publish()
            val buf = ByteArray(256 * 1024)
            var written = 0L
            try {
                fs.openRead(item.path).use { input ->
                    fs.openWrite(dest).use { out ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            written += n
                            addBytes(n.toLong())
                        }
                    }
                }
            } catch (e: Throwable) {
                // Never leave a truncated file behind.
                runCatching { fs.deleteSingle(dest) }
                state = state.copy(doneBytes = state.doneBytes - written)
                throw e
            }
            // The size we counted may differ from what was actually read (file changed meanwhile).
            if (written != item.size) state = state.copy(doneBytes = state.doneBytes - written + item.size)
            fs.setLastModified(dest, item.lastModified)
            itemDone(item.name)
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

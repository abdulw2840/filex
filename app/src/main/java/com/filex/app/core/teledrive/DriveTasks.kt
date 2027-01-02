package com.filex.app.core.teledrive

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.ops.OpKind
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.ops.TaskContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

/**
 * TeleDrive work that runs as filex tasks: shown in Tasks and in the progress notification,
 * cancellable, and kept alive by the operations service with the screen off.
 */
class DriveTasks(private val app: Context, private val drive: TeleDrive, private val ops: OperationManager) {

    private fun label(folder: String) = if (DrivePaths.normalize(folder) == "/") "TeleDrive" else "TeleDrive${DrivePaths.normalize(folder)}"

    /** Uploads local files and folders (folders keep their structure) into [folder]. */
    fun uploadPaths(paths: List<String>, folder: String): Long {
        val title = if (paths.size == 1) PathUtils.name(paths.first()) else "${paths.size} items"
        return ops.custom(OpKind.UPLOAD, "$title to TeleDrive", label(folder), origin = "teledrive") {
            drive.awaitReady()
            data class Job(val file: File, val folder: String)
            val jobs = ArrayList<Job>()
            val emptyDirs = ArrayList<String>()
            status("Counting…")
            for (p in paths) {
                val f = File(p)
                if (f.isDirectory) {
                    val base = DrivePaths.join(folder, f.name)
                    var any = false
                    com.filex.app.util.FileTrees.walk(f).forEach { c ->
                        val rel = c.parentFile!!.path.removePrefix(f.path)
                        if (c.isFile) { jobs += Job(c, DrivePaths.normalize(base + rel)); any = true }
                        else if (c.isDirectory && c.list()?.isEmpty() == true) emptyDirs += DrivePaths.normalize(base + c.path.removePrefix(f.path))
                    }
                    if (!any) emptyDirs += base
                } else if (f.isFile) jobs += Job(f, DrivePaths.normalize(folder))
                else warn("Can't read ${f.name}")
            }
            setTotals(jobs.size, jobs.sumOf { it.file.length() })
            for (d in emptyDirs.distinct()) runCatching { drive.createFolder(DrivePaths.parent(d) ?: "/", DrivePaths.name(d)) }
            uploadJournaled(jobs.map { it.file to it.folder })
        }
    }

    /** Uploads [jobs], noting them first so whatever is left can be offered again if filex is killed. */
    private suspend fun TaskContext.uploadJournaled(jobs: List<Pair<File, String>>) {
        val jid = PendingUploads.begin()
        try {
            PendingUploads.add(app, jobs.map { (f, folder) -> PendingUploads.Item(jid, f.name, f.path, folder) })
            uploadAll(jobs.asSequence(), jid)
        } finally {
            PendingUploads.finish(app, jid)
        }
    }

    /**
     * Uploads the files a killed upload left behind. Telegram itself resumes the file that was being sent
     * when filex died: if it's still going it's stopped and sent again (so progress shows here); files
     * already in TeleDrive with the same name and size are skipped, so nothing ends up there twice.
     */
    fun retry(items: List<PendingUploads.Item>): Long {
        val title = if (items.size == 1) items.first().name else "${items.size} files"
        return ops.custom(OpKind.UPLOAD, "$title to TeleDrive", "TeleDrive", origin = "teledrive") {
            drive.awaitReady()
            status("Checking what TeleDrive already has…")
            if (drive.awaitIndex() == null) throw TdException(0, "Couldn't check what TeleDrive already has, try again once it's connected")
            val jobs = ArrayList<Pair<File, String>>()
            var skipped = 0
            for (it in items) {
                val f = File(it.path ?: continue)
                if (!f.isFile) { warn("${it.name}: file no longer there"); continue }
                if (it.msg != 0L && drive.stillSending(it.msg)) drive.cancelSend(it.msg)
                if (drive.has(it.folder, f.name, f.length())) { skipped++; continue }
                jobs += f to it.folder
            }
            setTotals(jobs.size, jobs.sumOf { it.first.length() })
            if (skipped > 0) status("$skipped already in TeleDrive")
            uploadJournaled(jobs)
        }
    }

    /** Files shared into filex from other apps (content:// URIs), or shared text. */
    /**
     * [onPrepared] runs once the shared files are copied: the sharing screen may close only then,
     * because the read permission for the other app's files ends with it.
     */
    fun uploadShared(uris: List<Uri>, text: String?, subject: String?, folder: String, onPrepared: () -> Unit = {}): Long {
        val title = when {
            uris.size == 1 -> displayName(uris.first()) ?: "Shared file"
            uris.size > 1 -> "${uris.size} files"
            else -> "Shared text"
        }
        val prepared = java.util.concurrent.atomic.AtomicBoolean(false)
        val ready = { if (prepared.compareAndSet(false, true)) onPrepared() }
        return ops.custom(OpKind.UPLOAD, "$title to TeleDrive", label(folder), origin = "teledrive") {
            val dir = File(app.cacheDir, "teledrive-share/${System.nanoTime()}").apply { mkdirs() }
            try {
                // Inside the try: if TeleDrive can't connect, the sharing screen must still be let go.
                drive.awaitReady()
                status("Preparing…")
                val used = HashSet<String>()
                fun unique(name: String): String {
                    val clean = DrivePaths.cleanName(name).ifEmpty { "file" }
                    val base = clean.substringBeforeLast('.', clean)
                    val ext = if (clean.contains('.')) "." + clean.substringAfterLast('.') else ""
                    var n = clean
                    var i = 1
                    while (!used.add(n.lowercase())) n = "$base (${i++})$ext"
                    return n
                }
                val temps = HashSet<File>()
                setTotals(uris.size + if (uris.isEmpty() && !text.isNullOrBlank()) 1 else 0, uris.sumOf { sizeOf(it).coerceAtLeast(0) })
                // One file at a time: uploaded straight from where it is when filex can read it, otherwise copied,
                // uploaded and the copy deleted at once. Copying everything first needed room for all of it.
                // The right to read them ends with the sharing screen, so they're all opened while it's still there: what is
                // open stays readable. A few hundred at a time (the phone's limit); the screen goes once the last one is open.
                val direct = uris.map { directFile(it) }
                val opened = HashMap<Int, java.io.InputStream?>()
                var nextToOpen = 0
                fun openAhead() {
                    while (nextToOpen < uris.size && opened.size < 200) {
                        val k = nextToOpen++
                        if (direct[k] == null) opened[k] = runCatching { app.contentResolver.openInputStream(uris[k]) }.getOrNull()
                    }
                    if (nextToOpen >= uris.size) ready()
                }
                val guard = com.filex.app.core.fs.SpaceGuard { dir.usableSpace }
                val jobs = sequence {
                    for ((k, u) in uris.withIndex()) {
                        val here = direct[k]
                        if (here != null) { yield(here to DrivePaths.normalize(folder)); continue }
                        openAhead()
                        val name = unique(displayName(u) ?: "file_${System.currentTimeMillis()}")
                        val out = File(dir, name)
                        val source = opened.remove(k)
                        val size = sizeOf(u)
                        if (size > 0 && size > dir.usableSpace - com.filex.app.core.fs.SpaceGuard.RESERVE) {
                            runCatching { source?.close() }
                            warn("$name: not enough free space on this phone to prepare it")
                            continue
                        }
                        val ok = runCatching {
                            (source ?: throw IllegalStateException("no data")).use { input ->
                                out.outputStream().use { o ->
                                    val buf = ByteArray(256 * 1024)
                                    while (true) {
                                        val n = input.read(buf)
                                        if (n < 0) break
                                        o.write(buf, 0, n)
                                        guard.wrote(n.toLong())
                                    }
                                }
                            }
                        }.isSuccess
                        if (ok) { temps += out; yield(out to DrivePaths.normalize(folder)) }
                        else { out.delete(); warn("Couldn't read $name from the sharing app") }
                    }
                    if (uris.isEmpty() && !text.isNullOrBlank()) {
                        val base = subject?.takeIf { it.isNotBlank() }?.take(60)
                            ?: "Shared ${java.text.SimpleDateFormat("yyyy-MM-dd HH.mm.ss", java.util.Locale.US).format(java.util.Date())}"
                        val f = File(dir, unique("$base.txt")).apply { writeText(text) }
                        temps += f
                        yield(f to DrivePaths.normalize(folder))
                    }
                }
                openAhead()
                // Noted before starting, so files still to go can be offered again if filex gets killed.
                val jid = PendingUploads.begin()
                try {
                    // Only files filex can open again later can be offered for a retry; content:// shares end with the sharing screen.
                    PendingUploads.add(app, direct.filterNotNull().map { PendingUploads.Item(jid, it.name, it.path, DrivePaths.normalize(folder)) })
                    uploadAll(jobs, jid, isTemp = { it in temps }) { f -> if (f in temps) f.delete() }
                } finally {
                    PendingUploads.finish(app, jid)
                    opened.values.forEach { runCatching { it?.close() } }
                }
            } catch (e: Throwable) {
                ready()
                throw e
            } finally {
                dir.deleteRecursively()
            }
        }
    }

    /**
     * [after]: called once a file is done (temporary copies are deleted right away, not at the very end).
     * [journal]: the [PendingUploads] id each finished file is crossed off from.
     */
    private suspend fun TaskContext.uploadAll(
        jobs: Sequence<Pair<File, String>>, journal: Long, isTemp: (File) -> Boolean = { false }, after: (File) -> Unit = {},
    ) {
        val m = Meter(this)
        var before = 0L
        for ((file, folder) in jobs) {
            currentCoroutineContext().ensureActive()
            status(file.name)
            try {
                drive.upload(file, folder, onQueued = { id -> if (!isTemp(file)) PendingUploads.sending(app, journal, file.path, id) }) { sent -> m.to(before + sent) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                warn("${file.name}: ${e.message}")
            }
            before += file.length()
            m.to(before)
            step(file.name)
            PendingUploads.done(app, journal, if (isTemp(file)) null else file.path)
            after(file)
        }
    }

    /** TDLib reports absolute bytes; [TaskContext.progressBytes] takes increments. */
    private class Meter(private val ctx: TaskContext) {
        private var last = 0L
        fun to(now: Long) { if (now > last) { ctx.progressBytes(now - last); last = now } }
        fun startAt(now: Long) { if (now > last) { ctx.alreadyThere(now - last); last = now } }
    }

    /** Downloads [f], counted on top of [before]. The first report holds what an earlier try left behind. */
    private suspend fun fetch(f: DriveFile, m: Meter, before: Long = 0): File {
        var first = true
        return drive.download(f) { got ->
            if (first) m.startAt(before + got) else m.to(before + got)
            first = false
        }
    }

    /**
     * Downloads files and folders into the local folder [dest]. Folders are recreated;
     * existing files are never overwritten (a "(1)" copy is made instead).
     */
    fun download(files: List<DriveFile>, folders: List<String>, dest: String, onDone: ((List<String>) -> Unit)? = null): Long {
        val count = files.size + folders.size
        val title = files.singleOrNull()?.name ?: folders.singleOrNull()?.let { DrivePaths.name(it) } ?: "$count items"
        return ops.custom(OpKind.DOWNLOAD, title, dest, origin = "teledrive") {
            val idx = drive.index.value
            val jobs = ArrayList<Pair<DriveFile, File>>()
            files.forEach { jobs += it to File(dest) }
            for (folder in folders) {
                val base = File(dest, DrivePaths.name(folder))
                idx?.filesUnder(folder)?.forEach { f ->
                    val rel = f.folder.removePrefix(DrivePaths.normalize(folder)).trimStart('/')
                    jobs += f to (if (rel.isEmpty()) base else File(base, rel))
                }
                idx?.folders?.filter { DrivePaths.isSameOrInside(it, folder) }?.forEach { sub ->
                    File(base, sub.removePrefix(DrivePaths.normalize(folder)).trimStart('/')).mkdirs()
                }
                base.mkdirs()
            }
            val much = jobs.sumOf { it.first.size }
            val free = File(dest).usableSpace
            if (free > 0 && much > free - com.filex.app.core.fs.SpaceGuard.RESERVE) {
                throw com.filex.app.core.fs.FsException("Not enough space: this needs ${com.filex.app.util.Format.size(much)} and only ${com.filex.app.util.Format.size(free)} is free. Free some space and try again.")
            }
            setTotals(jobs.size, much)
            val saved = ArrayList<String>()
            val m = Meter(this)
            var before = 0L
            for ((f, dir) in jobs) {
                currentCoroutineContext().ensureActive()
                status(f.name)
                try {
                    dir.mkdirs()
                    val cached = fetch(f, m, before)
                    val target = freeName(dir, f.name)
                    copyAtomically(cached, target)
                    saved += target.path
                    touched(dir.path)
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    warn("${f.name}: ${e.message}")
                } finally {
                    // TDLib's own cached copy (up to 4 GB) goes whether this worked, failed or was cancelled.
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { drive.forget(f) }
                }
                before += f.size
                m.to(before)
                step(f.name)
            }
            touched(dest)
            onDone?.invoke(saved)
        }
    }

    /** Downloads one file to the cache (re-used while it's still there) and hands back its path. */
    fun fetchForViewing(f: DriveFile, onReady: (String) -> Unit): Long? {
        val dir = File(app.cacheDir, "teledrive-open/${f.messageId}")
        val out = File(dir, DrivePaths.cleanName(f.name))
        if (out.isFile && out.length() == f.size) { dir.setLastModified(System.currentTimeMillis()); onReady(out.path); return null }
        // Previews of TeleDrive files were never cleaned: keep at most 300 MB of them, oldest go first.
        com.filex.app.util.TempFiles.trim(File(app.cacheDir, "teledrive-open"), 300L * 1024 * 1024, keep = dir)
        return ops.custom(OpKind.DOWNLOAD, f.name, null, origin = "teledrive") {
            setTotals(1, f.size)
            dir.mkdirs()
            val cached = fetch(f, Meter(this))
            copyAtomically(cached, out)
            drive.forget(f)
            step(f.name)
            onReady(out.path)
        }
    }

    fun delete(files: List<DriveFile>, folders: List<String>): Long {
        val title = files.singleOrNull()?.name ?: folders.singleOrNull()?.let { DrivePaths.name(it) } ?: "${files.size + folders.size} items"
        return ops.custom(OpKind.DELETE, "$title from TeleDrive", null, origin = "teledrive") {
            val idx = drive.index.value
            val total = files.size + folders.sumOf { f -> idx?.filesUnder(f)?.size ?: 0 }
            setTotals(total, 0)
            var last = 0
            drive.delete(files, folders) { done -> repeat(done - last) { step("") }; last = done }
        }
    }

    /** Moves files and folders into [target] (rewrites captions; nothing is re-uploaded). */
    fun move(files: List<DriveFile>, folders: List<String>, target: String): Long =
        ops.custom(OpKind.MOVE, (files.singleOrNull()?.name ?: folders.singleOrNull()?.let { DrivePaths.name(it) } ?: "${files.size + folders.size} items"), label(target), origin = "teledrive") {
            val idx = drive.index.value
            setTotals(files.size + folders.sumOf { idx?.filesUnder(it)?.size ?: 0 }, 0)
            for (f in files) {
                try { drive.relocate(f, target, f.name) } catch (e: Exception) { if (e is CancellationException) throw e; warn("${f.name}: ${e.message}") }
                step(f.name)
            }
            for (folder in folders) {
                val dest = DrivePaths.join(target, DrivePaths.name(folder))
                if (DrivePaths.isSameOrInside(dest, folder)) { warn("Can't move a folder into itself"); continue }
                try { drive.relocateFolder(folder, dest) { step(it) } } catch (e: Exception) { if (e is CancellationException) throw e; warn("${DrivePaths.name(folder)}: ${e.message}") }
            }
        }

    fun renameFolder(folder: String, newName: String): Long {
        // An empty name would put everything into the folder above.
        val clean = DrivePaths.cleanName(newName).ifEmpty { DrivePaths.name(folder) }
        val dest = DrivePaths.join(DrivePaths.parent(folder) ?: "/", clean)
        return ops.custom(OpKind.MOVE, DrivePaths.name(folder), label(dest), origin = "teledrive") {
            setTotals(drive.index.value?.filesUnder(folder)?.size ?: 0, 0)
            drive.relocateFolder(folder, dest) { step(it) }
        }
    }

    private fun displayName(u: Uri): String? = runCatching {
        app.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: u.lastPathSegment?.substringAfterLast('/')

    /** Size the sharing app reports, or -1. */
    private fun sizeOf(u: Uri): Long = runCatching {
        app.contentResolver.query(u, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { c -> if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else -1L }
    }.getOrNull() ?: -1L

    /** The shared item's real file, when the link names one filex can read (never filex's own private files). */
    private fun directFile(u: Uri): File? = runCatching {
        val path = if (u.scheme == "file") u.path else
            app.contentResolver.query(u, arrayOf("_data"), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        // The path is the other app's word: one into filex's cache (open vault files), its own folders or the vault is refused.
        path?.let(::File)?.takeIf { it.isFile && it.canRead() && !com.filex.app.util.Intents.isPrivateIncoming(app, it.path) }
    }.getOrNull()

    companion object {
        fun freeName(dir: File, rawName: String): File {
            // Fitted to Android's 255-byte name limit (with room for " (2)" and a .part suffix).
            val name = com.filex.app.util.FileNames.fit(DrivePaths.cleanName(rawName)).ifEmpty { "file" }
            var f = File(dir, name)
            if (!f.exists()) return f
            val base = name.substringBeforeLast('.', name)
            val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
            var i = 1
            while (f.exists()) f = File(dir, "$base (${i++})$ext")
            return f
        }

        /** Writes to a temporary name first, so a cancelled copy never leaves half a file behind. */
        fun copyAtomically(src: File, dest: File) {
            val tmp = File(dest.parentFile, com.filex.app.util.FileNames.temp(dest.name, "filex-part"))
            try {
                src.inputStream().use { i -> java.io.FileOutputStream(tmp).use { o -> i.copyTo(o, 512 * 1024); o.fd.sync() } }
                if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = false); tmp.delete() }
            } catch (e: Throwable) {
                tmp.delete()
                throw e
            }
        }
    }
}

package com.filex.app.core.provider

import com.filex.app.core.fs.wholeOrNothing
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Point
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.webkit.MimeTypeMap
import com.filex.app.FilexApp
import com.filex.app.core.apps.RootShell
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.FileTypes
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.StorageRoots
import java.io.File
import java.io.FileNotFoundException

/**
 * Puts "filex" in Android's own file chooser (the side panel when a website or app asks for a file),
 * like MT Manager does. Browsing goes through filex's file system, so folders Android hides
 * (Android/data, Android/obb) open through root or Shizuku when they're available.
 *
 * Only the system file chooser can talk to this (MANAGE_DOCUMENTS), and it only hands the other app
 * the one file the user picked. filex's own private data and the vault are never listed.
 */
class FilexDocumentsProvider : DocumentsProvider() {

    private val fs: FileSystem get() = (context!!.applicationContext as FilexApp).graph.fs

    override fun onCreate() = true

    private fun roots() = runCatching { StorageRoots.list(context!!) }.getOrDefault(emptyList())
        .ifEmpty { listOf(com.filex.app.core.fs.StorageRoot(StorageRoots.internal, "Internal storage", false, 0, 0)) }

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val c = MatrixCursor(projection ?: ROOT_COLUMNS)
        for (r in roots()) {
            c.newRow().apply {
                add(Root.COLUMN_ROOT_ID, r.path)
                add(Root.COLUMN_DOCUMENT_ID, r.path)
                add(Root.COLUMN_TITLE, "filex")
                add(Root.COLUMN_SUMMARY, r.label)
                add(Root.COLUMN_ICON, com.filex.app.R.mipmap.ic_launcher)
                add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD or Root.FLAG_LOCAL_ONLY)
                if (r.total > 0) { add(Root.COLUMN_AVAILABLE_BYTES, r.free); add(Root.COLUMN_CAPACITY_BYTES, r.total) }
            }
        }
        return c
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val path = guard(documentId)
        val c = MatrixCursor(projection ?: DOC_COLUMNS)
        val item = runCatching { fs.stat(path) }.getOrNull() ?: throw FileNotFoundException(path)
        addRow(c, item, roots().any { it.path == path })
        return c
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        val dir = guard(parentDocumentId)
        val c = MatrixCursor(projection ?: DOC_COLUMNS)
        val items = runCatching { fs.list(dir) }.getOrElse { throw FileNotFoundException(it.message) }
        for (it in items) if (!hidden(it.path)) addRow(c, it, false)
        c.setNotificationUri(context!!.contentResolver, android.provider.DocumentsContract.buildChildDocumentsUri(AUTHORITY, parentDocumentId))
        return c
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val path = guard(documentId)
        val pfdMode = ParcelFileDescriptor.parseMode(mode)
        val file = File(path)
        val writing = mode.contains('w') || mode.contains('a')
        // Plain files: handed over directly (fast, seekable). Only when the real location is still inside a
        // storage root (a link can't lead the other app somewhere else).
        val own = ownPlace(file)
        // The app can't resolve links under Android/data of other apps: ask root / Shizuku instead, and refuse
        // when it can't be resolved at all (never stream an unchecked path).
        val canonPath = own ?: helperPlace(path) ?: throw SecurityException("Not available")
        // A link that leads out of storage or into filex's own data is never followed, not even through root.
        if (!insideRoot(canonPath) || hidden(canonPath)) throw SecurityException("Not available")
        // A folder is never opened as a file (a write would try to swap a file in its place).
        if (runCatching { fs.stat(path) }.getOrNull()?.let { it.isDirectory && !it.isSymlink } == true) {
            throw FileNotFoundException("That's a folder")
        }
        if (own != null && (if (writing) file.canWrite() || (!file.exists() && file.parentFile?.canWrite() == true) else file.canRead())) {
            return ParcelFileDescriptor.open(file, pfdMode)
        }
        // Files only root / Shizuku can reach: streamed through a pipe.
        val (readEnd, writeEnd) = ParcelFileDescriptor.createReliablePipe()
        if (!writing) {
            Thread {
                // writeEnd is closed exactly once: cleanly after the whole file, or WITH the error, so the reading
                // app sees a failure instead of a normal (but cut-short) end of file.
                val failure = try {
                    fs.openRead(path).use { input -> input.copyTo(java.io.FileOutputStream(writeEnd.fileDescriptor), 256 * 1024) }
                    null
                } catch (e: Throwable) {
                    // Throwable, not Exception: an Error (out of memory…) must still close the pipe, or the reader hangs.
                    e.message ?: "read failed"
                }
                if (failure == null) runCatching { writeEnd.close() } else runCatching { writeEnd.closeWithError(failure) }
            }.apply { isDaemon = true }.start()
            return readEnd
        }
        // A pipe only goes one way from the start: adding to the end ("a") or read-and-write ("rw") can't be
        // done through it, and pretending would wipe the file. Refused instead.
        if (mode.contains('a') || mode.contains('r')) {
            runCatching { readEnd.close(); writeEnd.close() }
            throw FileNotFoundException("This file can only be replaced as a whole")
        }
        // Written to a temporary file next to it and swapped in only when the other app finished cleanly;
        // a cancelled or failed save leaves the original untouched.
        Thread {
            val parent = PathUtils.parent(path) ?: "/"
            // Short and unique: two saves at once never share a temp file, and a long name can't pass 255 bytes.
            val tmp = PathUtils.join(parent, ".filex-" + java.util.UUID.randomUUID().toString().take(8) + ".save")
            var readClosed = false
            var swapping = false
            try {
                fs.openWrite(tmp).use { out -> out.wholeOrNothing { java.io.FileInputStream(readEnd.fileDescriptor).copyTo(out, 256 * 1024) } }
                // The other app crashed or gave up: the pipe says so, and the original must stay as it was.
                readEnd.checkError()
                swapping = true
                val swapped = try {
                    com.filex.app.core.fs.RootFileSystem.replaceWarning.remove()
                    fs.replace(tmp, path)
                } finally {
                    com.filex.app.core.fs.RootFileSystem.replaceWarning.get()?.let { w ->
                        android.util.Log.w("FilexDocuments", w)
                        com.filex.app.core.fs.RootFileSystem.replaceWarning.remove()
                    }
                }
                swapping = false
                if (!swapped) throw java.io.IOException("Couldn't put the saved file in place")
                runCatching { readEnd.close() }
                readClosed = true
            } catch (e: Throwable) {
                android.util.Log.w("FilexDocuments", "Save into ${PathUtils.name(path)} failed: ${e.message}")
                // The temp file is removed unless the swap itself broke halfway (then it may be the only new copy).
                if (!swapping) runCatching { fs.deleteSingle(tmp) }
                // Still open: the writing app gets the error on its next write or close.
                if (!readClosed) runCatching { readEnd.closeWithError(e.message ?: "write failed") }
            }
        }.apply { isDaemon = true }.start()
        return writeEnd
    }

    /**
     * Where [file] really is, as far as the app itself can follow it; null when it can't. File.canonicalPath isn't enough:
     * for what Android hides it gives the path back as it was, links and all.
     */
    private fun ownPlace(file: File): String? {
        runCatching { file.toPath().toRealPath().toString() }.getOrNull()?.let { return it }
        // A new file: there's nothing there yet (also not for root, and not a link to nowhere), and its folder can be followed.
        if (java.nio.file.Files.isSymbolicLink(file.toPath()) || runCatching { fs.stat(file.path) }.getOrElse { return null } != null) return null
        return runCatching { File(file.parentFile!!.toPath().toRealPath().toFile(), file.name).path }.getOrNull()
    }

    /** The same through root or Shizuku, looked up where they really read it. */
    private fun helperPlace(path: String): String? = runCatching {
        val routing = fs as? com.filex.app.core.fs.RoutingFileSystem
        // Root only when the user switched it on in Settings (no surprise su prompt); otherwise Shizuku.
        val rootOn = (context!!.applicationContext as FilexApp).graph.rootEnabled
        fun cmd(p: String) = "readlink -f -- ${RootShell.q(p)}"
        val (ok, out) = when {
            rootOn && RootShell.available() -> RootShell.run(cmd(routing?.placeForRoot(path) ?: path)).let { it.ok to it.out }
            RootShell.hasShizuku() -> RootShell.shizukuExec(cmd(path)).let { it.isSuccess to it.out }
            else -> false to emptyList<String>()
        }
        // The whole answer must be one absolute path: a line break means something odd, refused.
        val whole = out.joinToString("\n").trim()
        if (ok && whole.startsWith("/") && !whole.contains('\n')) routing?.placeShown(whole) ?: whole else null
    }.getOrNull()

    override fun openDocumentThumbnail(documentId: String, sizeHint: Point, signal: CancellationSignal?): android.content.res.AssetFileDescriptor? {
        val path = guard(documentId)
        val f = File(path)
        val canon = runCatching { f.canonicalPath }.getOrNull() ?: return null
        if (!insideRoot(canon) || hidden(canon)) return null
        if (!f.canRead() || !FileTypes.mimeOf(f.extension.lowercase()).startsWith("image/")) return null
        val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        return android.content.res.AssetFileDescriptor(pfd, 0, android.content.res.AssetFileDescriptor.UNKNOWN_LENGTH)
    }

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val dir = guard(parentDocumentId)
        val clean = displayName.replace('/', '_').trim().ifEmpty { "file" }
        val isDir = mimeType == Document.MIME_TYPE_DIR
        var name = clean
        if (!isDir && !name.contains('.')) {
            MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)?.let { name = "$name.$it" }
        }
        // ".hidden" has no extension: its whole name is the base (a dot at the start isn't one).
        val dot = if (isDir) -1 else name.lastIndexOf('.').takeIf { it > 0 } ?: -1
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var target = PathUtils.join(dir, name)
        var i = 1
        while (runCatching { fs.exists(target) }.getOrDefault(false)) target = PathUtils.join(dir, "$base (${i++})$ext")
        guard(target)
        runCatching { if (isDir) fs.mkdirs(target) else fs.createFile(target) }.getOrElse { throw FileNotFoundException(it.message) }
        notifyChange(parentDocumentId)
        return target
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        val path = guard(documentId)
        val parent = PathUtils.parent(path) ?: throw FileNotFoundException(path)
        val target = guard(PathUtils.join(parent, displayName.replace('/', '_').trim()))
        if (target == path) return path
        // A folder with one of filex's places in it would take that place along under another name.
        if (com.filex.app.core.fs.PrivatePlaces.holdsPrivate(File(path))) throw SecurityException("This folder can't be renamed from here")
        // Never onto an existing file: a plain rename would silently replace it.
        if (runCatching { fs.exists(target) }.getOrDefault(true)) throw IllegalStateException("\"${PathUtils.name(target)}\" already exists")
        if (!fs.rename(path, target)) throw FileNotFoundException("Couldn't rename")
        notifyChange(parent)
        return target
    }

    override fun deleteDocument(documentId: String) {
        val path = guard(documentId)
        if (roots().any { it.path == path }) throw SecurityException("Can't delete a storage root")
        // Single files and empty folders only: a whole tree is never wiped from another app's file dialog.
        runCatching { fs.deleteSingle(path) }.getOrElse { throw FileNotFoundException(it.message) }
        PathUtils.parent(path)?.let { notifyChange(it) }
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String): Boolean = runCatching {
        // Compared after the same clean-up guard() does ("//" collapsed, trailing "/" dropped).
        val parent = guard(parentDocumentId)
        val doc = guard(documentId)
        doc.startsWith(parent.trimEnd('/') + "/")
    }.getOrDefault(false)

    override fun getDocumentType(documentId: String): String {
        val path = guard(documentId)
        val item = runCatching { fs.stat(path) }.getOrNull() ?: return mimeFor(PathUtils.name(path))
        return if (item.isDirectory) Document.MIME_TYPE_DIR else mimeFor(item.name)
    }

    private fun notifyChange(parentId: String) = runCatching {
        context!!.contentResolver.notifyChange(android.provider.DocumentsContract.buildChildDocumentsUri(AUTHORITY, parentId), null, false)
    }

    private fun addRow(c: MatrixCursor, item: FileItem, isRoot: Boolean) {
        val writableDir = item.isDirectory
        var flags = 0
        if (writableDir) flags = flags or Document.FLAG_DIR_SUPPORTS_CREATE
        if (!isRoot) flags = flags or Document.FLAG_SUPPORTS_RENAME or Document.FLAG_SUPPORTS_DELETE
        if (!item.isDirectory) flags = flags or Document.FLAG_SUPPORTS_WRITE
        val mime = if (item.isDirectory) Document.MIME_TYPE_DIR else mimeFor(item.name)
        if (mime.startsWith("image/") && File(item.path).canRead()) flags = flags or Document.FLAG_SUPPORTS_THUMBNAIL
        c.newRow().apply {
            add(Document.COLUMN_DOCUMENT_ID, item.path)
            add(Document.COLUMN_DISPLAY_NAME, item.name)
            add(Document.COLUMN_MIME_TYPE, mime)
            add(Document.COLUMN_SIZE, if (item.isDirectory) null else item.size.coerceAtLeast(0))
            add(Document.COLUMN_LAST_MODIFIED, item.lastModified.takeIf { it > 0 })
            add(Document.COLUMN_FLAGS, flags)
        }
    }

    private fun mimeFor(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: FileTypes.mimeOf(ext)
    }

    /** Only paths inside a storage root; never filex's own data or the vault. */
    private fun guard(documentId: String): String {
        val path = documentId.replace(Regex("/+"), "/").let { if (it.length > 1) it.trimEnd('/') else it }
        if (path.split('/').any { it == ".." || it == "." }) throw SecurityException("Bad path")
        if (!insideRoot(path)) throw FileNotFoundException(path)
        if (hidden(path)) throw SecurityException("Not available")
        return path
    }

    private fun insideRoot(path: String) = roots().any { path == it.path || path.startsWith(it.path.trimEnd('/') + "/") }

    private fun hidden(path: String): Boolean {
        val ctx = context!!
        if (com.filex.app.util.Intents.isPrivate(ctx, path)) return true
        // The vault and the recycle bin, like in filex's own browser.
        // In any spelling: phone storage doesn't care about capitals (".FILEX_VAULT" is the vault too).
        if (com.filex.app.core.fs.PrivatePlaces.isPrivate(path)) return true
        // filex's own folders in Android/data (TeleDrive files, caches): not another app's business. Case doesn't
        // matter on phone storage; the package folder must match exactly (not "<package>.backup").
        return com.filex.app.util.Intents.isOwnAppFolder(ctx, path)
    }

    companion object {
        val AUTHORITY = com.filex.app.BuildConfig.APPLICATION_ID + ".documents"
        private val ROOT_COLUMNS = arrayOf(
            Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_SUMMARY, Root.COLUMN_ICON,
            Root.COLUMN_FLAGS, Root.COLUMN_AVAILABLE_BYTES, Root.COLUMN_CAPACITY_BYTES,
        )
        private val DOC_COLUMNS = arrayOf(
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS,
        )
    }
}

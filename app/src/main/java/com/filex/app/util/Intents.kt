package com.filex.app.util

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.core.content.FileProvider
import com.filex.app.core.fs.FileTypes
import com.filex.app.core.fs.PrivatePlaces
import java.io.File

/** Hand-off to other apps. Built-in viewers (Phase 3+) will be tried before these. */
object Intents {
    private fun uri(context: Context, path: String): Uri {
        if (isPrivate(context, path)) throw SecurityException("filex's own private files can't be handed to other apps")
        return FileProvider.getUriForFile(context, context.packageName + ".fileprovider", File(path))
    }

    /**
     * filex's private data (settings, TeleDrive login, keys). Never opened for or sent to other apps.
     * Its cache is fine: copies of shared files and vault views live there on purpose.
     */
    fun isPrivate(context: Context, path: String): Boolean {
        // Where it really is can't be told: treated as private rather than guessed.
        val canon = runCatching { File(path).canonicalPath }.getOrNull() ?: return true
        val roots = listOfNotNull(
            runCatching { context.dataDir.canonicalPath }.getOrNull(),
            "/data/data/${context.packageName}", "/data/user/0/${context.packageName}",
            // Device-protected storage (readable before unlock) is private as well.
            "/data/user_de/0/${context.packageName}",
            runCatching { context.createDeviceProtectedStorageContext().dataDir.canonicalPath }.getOrNull(),
        )
        val cache = runCatching { context.cacheDir.canonicalPath }.getOrNull()
        val webViewCache = runCatching { File(context.cacheDir, "WebView").canonicalPath }.getOrNull()
        val inData = roots.any { canon == it || canon.startsWith("$it/") }
        val inCache = cache != null && (canon == cache || canon.startsWith("$cache/"))
        val inWebView = webViewCache != null && (canon == webViewCache || canon.startsWith("$webViewCache/"))
        return inData && (!inCache || inWebView)
    }

    /** filex's own folders on storage: Android/data|obb|media/<filex> (TeleDrive files, caches), any letter case. */
    fun isOwnAppFolder(context: Context, path: String): Boolean {
        val rx = Regex("/android/(?:data|obb|media)/" + Regex.escape(context.packageName.lowercase()) + "(?:/|$)")
        val canon = runCatching { File(path).canonicalPath }.getOrDefault(path)
        return rx.containsMatchIn(path.lowercase()) || rx.containsMatchIn(canon.lowercase())
    }

    /**
     * Strict check for paths that come FROM other apps (links handed to filex, "_data" columns, guessed real
     * paths): everything private, plus ALL of filex's cache (decrypted vault views, previews, downloads) and
     * filex's own Android/data|obb|media folders. Outgoing shares keep using [isPrivate], which allows the cache.
     */
    fun isPrivateIncoming(context: Context, path: String): Boolean {
        if (isPrivate(context, path)) return true
        val canon = runCatching { File(path).canonicalPath }.getOrNull() ?: return true
        // The vault and the recycle bin, and what the system says about filex itself (/proc/self/…).
        if (PrivatePlaces.isPrivate(path) || PrivatePlaces.isPrivate(canon)) return true
        if (listOf("/proc/", "/dev/", "/sys/").any { canon.startsWith(it) || path.startsWith(it) }) return true
        val caches = listOfNotNull(
            runCatching { context.cacheDir.canonicalPath }.getOrNull(),
            runCatching { context.codeCacheDir.canonicalPath }.getOrNull(),
        ) + runCatching { context.externalCacheDirs.filterNotNull().map { it.canonicalPath } }.getOrDefault(emptyList())
        if (caches.any { canon == it || canon.startsWith("$it/") }) return true
        return isOwnAppFolder(context, path)
    }

    /**
     * A link another app handed over that would make filex read its own private files for it: a file://
     * path into them, or filex's own file provider. (filex can read those, the other app can't.)
     */
    fun pointsToPrivate(context: Context, uri: Uri): Boolean {
        // "content://0@<pkg>.fileprovider/…" (a user id in front) reaches the same provider.
        val ours = uri.scheme == "content" && uri.authority?.substringAfterLast('@') == context.packageName + ".fileprovider"
        val path = when {
            uri.scheme == "file" -> uri.path
            ours -> uri.path?.let { p ->
                when {
                    p.startsWith("/root/") -> p.removePrefix("/root")
                    // <cache-path name="cache"> in file_paths.xml: /cache/<file> is a file in filex's own cache folder.
                    p.startsWith("/cache/") -> File(context.cacheDir, p.removePrefix("/cache/")).path
                    // <external-path name="external">: /external/<file> is on internal storage.
                    p.startsWith("/external/") -> File(com.filex.app.core.fs.StorageRoots.internal, p.removePrefix("/external/")).path
                    // Anything else of ours that can't be mapped: refused rather than guessed.
                    else -> return true
                }
            }
            else -> null
        } ?: return ours
        return isPrivateIncoming(context, path)
    }

    /** Another app can't reach into filex's connection to a server. The file list downloads the file first; a viewer can't. */
    private fun onServer(context: Context, paths: List<String>): Boolean {
        if (paths.none { com.filex.app.core.fs.RemotePaths.isInside(it) }) return false
        toast(context, "This file is on a server. Select it in the file list and share it there: filex downloads it first")
        return true
    }

    private fun isInCache(context: Context, path: String): Boolean = runCatching {
        val cache = context.cacheDir.canonicalPath
        File(path).canonicalPath.startsWith("$cache/")
    }.getOrDefault(true)

    fun open(context: Context, path: String, forceChooser: Boolean = false, mimeOverride: String? = null) {
        if (onServer(context, listOf(path))) return
        val ext = path.substringAfterLast('.', "").lowercase()
        val mime = mimeOverride ?: FileTypes.mimeOf(ext)
        try {
            // A copy in filex's cache (from the vault, a server, an archive) is only for looking at: changes to it would be lost.
            val copy = isInCache(context, path)
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri(context, path), mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK or if (copy) 0 else Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            context.startActivity(if (forceChooser || mime == "*/*") Intent.createChooser(intent, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else intent)
        } catch (e: ActivityNotFoundException) {
            if (!forceChooser) open(context, path, forceChooser = true, mimeOverride = "*/*")
            else toast(context, "No app can open this file")
        } catch (e: Exception) {
            toast(context, "Cannot open: ${e.message}")
        }
    }

    fun share(context: Context, paths: List<String>) {
        if (paths.isEmpty()) return
        if (onServer(context, paths)) return
        // Android hands the whole list over in one go, limited to about 1 MB (a few thousand files): past that
        // startActivity fails, and the catch below says so.
        try {
            val uris = ArrayList(paths.map { uri(context, it) })
            val intent = if (uris.size == 1) {
                Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
                    .setType(FileTypes.mimeOf(paths[0].substringAfterLast('.', "").lowercase()))
            } else {
                Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris).setType("*/*")
            }
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            intent.clipData = ClipData.newUri(context.contentResolver, "files", uris[0]).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            context.startActivity(Intent.createChooser(intent, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (e: Exception) {
            toast(context, if (tooLarge(e)) "Too many files to share at once. Share fewer, or compress them into one archive first." else "Cannot share: ${e.message}")
        }
    }

    /** Android's limit for what one call can carry (about 1 MB), however it is reported. */
    private fun tooLarge(e: Throwable): Boolean =
        generateSequence(e) { it.cause }.any { it is android.os.TransactionTooLargeException || it.message?.contains("Failure from system") == true }

    /** [secret]: a password. Android then hides it in the clipboard preview, and keyboards leave it out of their history. */
    fun copyText(context: Context, label: String, text: String, secret: Boolean = false) {
        // The clipboard takes about 1 MB at most (e.g. the paths of many thousand files): say so instead of crashing.
        val ok = runCatching { context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text).apply {
            if (secret) description.extras = android.os.PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
        }) }
        toast(context, if (ok.isSuccess) "Copied" else if (tooLarge(ok.exceptionOrNull()!!)) "Too much text to copy at once" else "Couldn't copy: ${ok.exceptionOrNull()?.message}")
    }

    /** Opens [intent]; when no app can, says so instead of silently doing nothing. */
    fun start(ctx: Context, intent: android.content.Intent, failure: String = "No app on this phone can open this"): Boolean =
        runCatching { ctx.startActivity(intent) }.onFailure { toast(ctx, failure) }.isSuccess

    /** Safe from any thread: a toast made off the main thread would close the app, so it's posted there. */
    fun toast(context: Context, msg: String) {
        val app = context.applicationContext ?: context
        val show = Runnable { runCatching { Toast.makeText(app, msg, Toast.LENGTH_SHORT).show() } }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) show.run()
        else android.os.Handler(android.os.Looper.getMainLooper()).post(show)
    }
}

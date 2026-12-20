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
        val canon = runCatching { File(path).canonicalPath }.getOrDefault(path)
        val roots = listOfNotNull(
            runCatching { context.dataDir.canonicalPath }.getOrNull(),
            "/data/data/${context.packageName}", "/data/user/0/${context.packageName}",
            // Device-protected storage (readable before unlock) is private as well.
            "/data/user_de/0/${context.packageName}",
            runCatching { context.createDeviceProtectedStorageContext().dataDir.canonicalPath }.getOrNull(),
        )
        val cache = runCatching { context.cacheDir.canonicalPath }.getOrNull()
        val inData = roots.any { canon == it || canon.startsWith("$it/") }
        val inCache = cache != null && (canon == cache || canon.startsWith("$cache/"))
        return inData && !inCache
    }

    /**
     * A link another app handed over that would make filex read its own private files for it: a file://
     * path into them, or filex's own file provider. (filex can read those, the other app can't.)
     */
    fun pointsToPrivate(context: Context, uri: Uri): Boolean {
        val path = when {
            uri.scheme == "file" -> uri.path
            uri.authority == context.packageName + ".fileprovider" -> uri.path?.let { p ->
                when {
                    p.startsWith("/root/") -> p.removePrefix("/root")
                    // <cache-path name="cache"> in file_paths.xml: /cache/<file> is a file in filex's own cache folder.
                    p.startsWith("/cache/") -> File(context.cacheDir, p.removePrefix("/cache/")).path
                    else -> null
                }
            }
            else -> null
        } ?: return false
        if (isPrivate(context, path)) return true
        // Decrypted copies of vault files (while it's unlocked) are filex's own business too.
        val canon = runCatching { File(path).canonicalPath }.getOrDefault(path)
        val view = runCatching { File(context.cacheDir, "vault-view").canonicalPath }.getOrNull()
        return view != null && (canon == view || canon.startsWith("$view/"))
    }

    fun open(context: Context, path: String, forceChooser: Boolean = false, mimeOverride: String? = null) {
        val ext = path.substringAfterLast('.', "").lowercase()
        val mime = mimeOverride ?: FileTypes.mimeOf(ext)
        try {
            val intent = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri(context, path), mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(if (forceChooser || mime == "*/*") Intent.createChooser(intent, "Open with").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) else intent)
        } catch (e: ActivityNotFoundException) {
            if (!forceChooser) open(context, path, forceChooser = true, mimeOverride = "*/*")
            else toast(context, "No app can open this file")
        } catch (e: Exception) {
            toast(context, "Cannot open: ${e.message}")
        }
    }

    fun share(context: Context, paths: List<String>) {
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
            toast(context, "Cannot share: ${e.message}")
        }
    }

    fun copyText(context: Context, label: String, text: String) {
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(label, text))
        toast(context, "Copied")
    }

    /** Opens [intent]; when no app can, says so instead of silently doing nothing. */
    fun start(ctx: Context, intent: android.content.Intent, failure: String = "No app on this phone can open this"): Boolean =
        runCatching { ctx.startActivity(intent) }.onFailure { toast(ctx, failure) }.isSuccess

    fun toast(context: Context, msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
}

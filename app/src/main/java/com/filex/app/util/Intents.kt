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
    private fun uri(context: Context, path: String): Uri =
        FileProvider.getUriForFile(context, context.packageName + ".fileprovider", File(path))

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

    fun toast(context: Context, msg: String) = Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
}

package com.filex.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.content.IntentCompat
import com.filex.app.data.Settings
import com.filex.app.ui.teledrive.DriveRequest
import com.filex.app.ui.teledrive.TeleDriveScreen
import com.filex.app.ui.theme.FilexTheme

/**
 * "Share → TeleDrive" from any app (gallery, browser downloads, WhatsApp files…). Runs in the
 * sharing app's task: pick a folder, tap Upload, and you're back where you were while the upload
 * continues in the background with a progress notification.
 */
class ShareToTeleDriveActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val request = parse(intent) ?: run { finish(); return }
        val graph = (application as FilexApp).graph
        setContent {
            val settings by graph.settings.settings.collectAsState(Settings())
            FilexTheme(
                settings.themeMode, settings.dynamicColor, settings.wallpaper.takeIf { settings.colorsFromPicture && it.isNotEmpty() }, settings.pureBlack, settings.accent,
                com.filex.app.ui.theme.Look(settings.trayStyle, settings.topStyle, settings.glass),
            ) {
                TeleDriveScreen(request, onClose = { finish() })
            }
        }
    }

    private fun parse(i: Intent): DriveRequest.UploadShared? {
        val uris = runCatching {
            when (i.action) {
                Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(i, Intent.EXTRA_STREAM, Uri::class.java))
                Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(i, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                else -> null
            }
        }.getOrDefault(emptyList()) ?: return null
        // Never filex's own private files (another app could pass a link to them).
        val safe = uris.filterNot { com.filex.app.util.Intents.pointsToPrivate(this, it) }
        val text = i.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
        if (safe.isEmpty() && text.isNullOrBlank()) return null
        // Keep read access to the shared files for the upload task, which outlives this screen.
        safe.forEach { u -> runCatching { grantUriPermission(packageName, u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        return DriveRequest.UploadShared(safe, text, i.getStringExtra(Intent.EXTRA_SUBJECT))
    }
}

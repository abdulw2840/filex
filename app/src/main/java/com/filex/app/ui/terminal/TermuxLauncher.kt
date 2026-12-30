package com.filex.app.ui.terminal

import com.filex.app.ui.common.scrolls
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.padding
import androidx.core.content.ContextCompat
import com.filex.app.util.Intents
import java.io.File

/** Talks to the official Termux app through its RUN_COMMAND service. */
object Termux {
    const val PKG = "com.termux"
    const val PERMISSION = "com.termux.permission.RUN_COMMAND"
    private const val BIN = "/data/data/com.termux/files/usr/bin"

    fun installed(ctx: Context) = runCatching { ctx.packageManager.getPackageInfo(PKG, 0); true }.getOrDefault(false)
    fun allowed(ctx: Context) = ContextCompat.checkSelfPermission(ctx, PERMISSION) == PackageManager.PERMISSION_GRANTED

    private const val HOME = "/data/data/com.termux/files/home"

    /** Termux has run termux-setup-storage (it can read /sdcard). */
    fun canReadStorage(ctx: Context) =
        ctx.packageManager.checkPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE, PKG) == PackageManager.PERMISSION_GRANTED ||
            ctx.packageManager.checkPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE, PKG) == PackageManager.PERMISSION_GRANTED

    private fun q(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /**
     * Opens a Termux session in [dir], running [script] if given. Without storage access Termux
     * can't open files in /sdcard, so the script's text is handed over instead (and the session
     * starts in Termux's home). [root]: runs through su, which can read storage anyway.
     */
    fun run(ctx: Context, dir: String, script: String?, root: Boolean = false, scriptText: String? = null) {
        fun inStorage(p: String) = p == "/storage" || p.startsWith("/storage/") || p == "/sdcard" || p.startsWith("/sdcard/") || p.startsWith("/data/")
        val canRead = canReadStorage(ctx)
        val dirOk = canRead || !inStorage(dir)
        // Termux can only run the script file itself if it can read where the script lives.
        val storageOk = canRead || script == null || !inStorage(script)
        val args: Array<String>? = when {
            script == null && root -> arrayOf("-c", "su -c " + q("cd ${q(dir)} 2>/dev/null; exec sh -i") + "; echo; echo '[finished]'; read -n 1 -s -r -p 'Press a key to close'")
            script == null -> null
            root -> arrayOf("-c", "su -c " + q("cd ${q(dir)} && sh ${q(script)}") + "; echo; echo '[finished]'; read -n 1 -s -r -p 'Press a key to close'")
            storageOk -> arrayOf(script)
            else -> {
                val text = scriptText ?: readScript(script)
                arrayOf("-c", text)
            }
        }
        val i = Intent("com.termux.RUN_COMMAND").setClassName(PKG, "com.termux.app.RunCommandService")
            .putExtra("com.termux.RUN_COMMAND_PATH", "$BIN/bash")
            .putExtra("com.termux.RUN_COMMAND_WORKDIR", if (dirOk || root) dir else HOME)
            .putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
            .putExtra("com.termux.RUN_COMMAND_SESSION_ACTION", "0")
        if (args != null) i.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", args)
        ContextCompat.startForegroundService(ctx, i)
        // Bring Termux to the front so the session is visible.
        ctx.packageManager.getLaunchIntentForPackage(PKG)?.let { com.filex.app.util.Intents.start(ctx, it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun needsScriptText(ctx: Context, script: String?, root: Boolean): Boolean {
        if (script == null || root || canReadStorage(ctx)) return false
        return script == "/storage" || script.startsWith("/storage/") || script == "/sdcard" || script.startsWith("/sdcard/") || script.startsWith("/data/")
    }

    fun readScript(script: String): String {
        val f = File(script)
        if (!f.isFile) throw IllegalStateException("Couldn't read the script")
        if (f.length() > 200_000L) throw IllegalStateException("Script too big to hand over; give Termux storage access (termux-setup-storage)")
        return runCatching { f.readText() }.getOrNull() ?: throw IllegalStateException("Couldn't read the script")
    }
}

/**
 * Returns "open in Termux" for a folder (and optional script). Handles every step: Termux missing
 * (offers to install), filex not yet allowed (asks), and the one-time setting inside Termux.
 */
@Composable
fun rememberTermuxLauncher(): (dir: String, script: String?, root: Boolean) -> Unit {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("termux", Context.MODE_PRIVATE) }
    var missing by remember { mutableStateOf(false) }
    var setup by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Triple<String, String?, Boolean>?>(null) }

    fun launch(dir: String, script: String?, root: Boolean) {
        scope.launch {
            val res = runCatching {
                val text = if (Termux.needsScriptText(ctx, script, root)) {
                    withContext(Dispatchers.IO) { Termux.readScript(script!!) }
                } else null
                Termux.run(ctx, dir, script, root, text)
            }
            res.onFailure { Intents.toast(ctx, "Termux didn't accept it: ${it.message}") }
            if (res.isSuccess) {
                val needSetup = !prefs.getBoolean("setupShown", false)
                val needStorage = !Termux.canReadStorage(ctx) && !prefs.getBoolean("storageShown", false)
                if (needSetup || needStorage) {
                    val ed = prefs.edit()
                    if (needSetup) ed.putBoolean("setupShown", true)
                    if (needStorage) ed.putBoolean("storageShown", true)
                    ed.apply()
                    setup = true
                }
            }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val p = pending; pending = null
        if (ok && p != null) launch(p.first, p.second, p.third) else if (!ok) Intents.toast(ctx, "filex needs Termux's permission to run commands")
    }

    if (missing) AlertDialog(
        onDismissRequest = { missing = false },
        title = { Text("Termux isn't installed") },
        text = { Text("Install Termux to run scripts there. Get it from F-Droid or GitHub (the Play Store version is outdated).") },
        confirmButton = {
            TextButton(onClick = {
                missing = false
                com.filex.app.util.Intents.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("https://f-droid.org/packages/com.termux/")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text("Get Termux") }
        },
        dismissButton = { TextButton(onClick = { missing = false }) { Text("Cancel") } },
    )
    if (setup) {
        val cmd = "mkdir -p ~/.termux && echo 'allow-external-apps=true' >> ~/.termux/termux.properties && termux-reload-settings"
        AlertDialog(
            onDismissRequest = { setup = false },
            title = { Text("One-time setup in Termux") },
            text = {
                Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("If nothing happened in Termux, it doesn't accept commands from other apps yet. Run this once in Termux:")
                    Surface(color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = MaterialTheme.shapes.medium) {
                        SelectionContainer { Text(cmd, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(10.dp)) }
                    }
                    Text(
                        if (Termux.canReadStorage(ctx)) "Termux can read your storage."
                        else "Termux can't read your storage yet, so filex hands it the script's text. To let scripts use files in your storage, also run termux-setup-storage in Termux once.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = { TextButton(onClick = { Intents.copyText(ctx, "termux", cmd); setup = false }) { Text("Copy command") } },
            dismissButton = { TextButton(onClick = { setup = false }) { Text("Close") } },
        )
    }
    return { dir, script, root ->
        when {
            !Termux.installed(ctx) -> missing = true
            !Termux.allowed(ctx) -> { pending = Triple(dir, script, root); permission.launch(Termux.PERMISSION) }
            else -> launch(dir, script, root)
        }
    }
}

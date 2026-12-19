package com.filex.app.ui.permission

import kotlinx.coroutines.launch
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.filex.app.FilexApp
import com.filex.app.core.apps.AppStorage

/** First run (once): every permission filex uses, explained, plus two choices. */
object Onboarding {
    fun done(ctx: Context) = ctx.getSharedPreferences("onboarding", Context.MODE_PRIVATE).getBoolean("done", false)
    fun finish(ctx: Context) = ctx.getSharedPreferences("onboarding", Context.MODE_PRIVATE).edit().putBoolean("done", true).apply()
}

private class Perm(val icon: ImageVector, val title: String, val why: String, val required: Boolean, val granted: () -> Boolean, val request: () -> Unit)

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val graph = (ctx.applicationContext as FilexApp).graph
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val runtime = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val legacyStorage = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    fun open(intent: Intent, fallback: Intent? = null) {
        runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { fallback?.let { f -> runCatching { ctx.startActivity(f.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } }
    }
    val pkg = Uri.parse("package:" + ctx.packageName)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val perms = buildList {
        add(Perm(Icons.Rounded.FolderOpen, "All files access", "Browse, copy, move and delete your files. filex can't work without it.", true,
            { StoragePermission.granted(ctx) }) {
            if (Build.VERSION.SDK_INT >= 30) open(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg), Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            else legacyStorage.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        })
        if (Build.VERSION.SDK_INT >= 33) add(Perm(Icons.Rounded.Notifications, "Notifications", "Progress of copies, downloads and transfers, with Pause and Cancel.", false,
            { ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED }) { runtime.launch(Manifest.permission.POST_NOTIFICATIONS) })
        add(Perm(Icons.Rounded.InstallMobile, "Install apps", "Install APK, APKS and APKM files from the file browser.", false,
            { Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls() }) {
            if (Build.VERSION.SDK_INT >= 26) open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkg))
        })
        add(Perm(Icons.Rounded.QueryStats, "Usage access", "Only needed without root or Shizuku: shows how much data and cache each app uses in App manager.", false,
            { AppStorage.granted(ctx) }) { open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, pkg), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) })
        add(Perm(Icons.Rounded.Mic, "Microphone", "Voice recorder.", false,
            { ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }) { runtime.launch(Manifest.permission.RECORD_AUDIO) })
        add(Perm(Icons.Rounded.BatteryChargingFull, "Run in background", "Lets long copies, downloads and LocalSend keep going with the screen off.", false,
            { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }) {
            @Suppress("BatteryLife")
            open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg), Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        })
    }
    /** Root or Shizuku grants it silently; without either, the usual Settings screen / system prompt. */
    fun request(p: Perm) {
        val key = com.filex.app.core.apps.AutoGrant.keyFor(p.title)
        scope.launch {
            val done = key != null && kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.filex.app.core.apps.AutoGrant.grant(ctx.packageName, key) } && p.granted()
            if (!done) p.request()
            tick++
        }
    }
    // With root or Shizuku there's nothing to tap: everything but the microphone is allowed straight away.
    androidx.compose.runtime.LaunchedEffect(Unit) {
        val granted = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            var any = false
            if (com.filex.app.core.apps.RootShell.privileged()) for (p in perms) {
                val k = com.filex.app.core.apps.AutoGrant.keyFor(p.title) ?: continue
                if (k == com.filex.app.core.apps.AutoGrant.Key.MICROPHONE || p.granted()) continue
                if (com.filex.app.core.apps.AutoGrant.grant(ctx.packageName, k)) any = true
            }
            any
        }
        if (granted) tick++
    }
    var bin by remember { mutableStateOf(graph.recycleBin.enabled ?: true) }
    var hardened by remember { mutableStateOf(graph.vault.hardenedDefault) }
    val cs = MaterialTheme.colorScheme
    val storageOk = remember(tick) { StoragePermission.granted(ctx) }

    Surface(Modifier.fillMaxSize(), color = cs.surface) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(64.dp).clip(RoundedCornerShape(20.dp)).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Folder, null, Modifier.size(34.dp), tint = cs.onPrimaryContainer)
                }
                Text("Welcome to filex", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                Text("A couple of things before you start. You can change all of this later in Settings.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)

                Section("Permissions")
                perms.forEach { p ->
                    val ok = remember(tick) { p.granted() }
                    Surface(shape = RoundedCornerShape(22.dp), color = if (ok) cs.surfaceContainerLow else cs.surfaceContainer, onClick = { if (!ok) request(p) }) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(42.dp).clip(CircleShape).background(if (ok) cs.primary else cs.secondaryContainer), contentAlignment = Alignment.Center) {
                                Icon(if (ok) Icons.Rounded.Check else p.icon, null, tint = if (ok) cs.onPrimary else cs.onSecondaryContainer)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(p.title, style = MaterialTheme.typography.titleSmall)
                                    if (p.required) Text("  Required", style = MaterialTheme.typography.labelSmall, color = cs.error)
                                }
                                Text(p.why, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                            Spacer(Modifier.width(8.dp))
                            if (ok) Text("Allowed", style = MaterialTheme.typography.labelMedium, color = cs.primary)
                            else FilledTonalButton(onClick = { request(p) }, contentPadding = PaddingValues(horizontal = 14.dp)) { Text("Allow") }
                        }
                    }
                }

                Section("Deleting files")
                Choice(
                    listOf(
                        Triple(true, "Recycle bin", "Deleted files can be restored for 30 days"),
                        Triple(false, "Delete right away", "Deleted files are gone immediately"),
                    ),
                    bin,
                ) { bin = it }

                Section("Vault security")
                Choice(
                    listOf(
                        Triple(false, "Standard", "Encrypted with your PIN. Survives reinstalling filex."),
                        Triple(true, "Hardened", "Also locked to this phone's security chip: copied vault files are useless elsewhere."),
                    ),
                    hardened,
                ) { hardened = it }
                if (hardened) Surface(shape = RoundedCornerShape(16.dp), color = cs.errorContainer) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Rounded.Warning, null, tint = cs.onErrorContainer)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            "Risky: if filex is uninstalled, its data cleared or the phone reset, a Hardened vault can never be opened again, not even with the right PIN.",
                            style = MaterialTheme.typography.bodySmall, color = cs.onErrorContainer,
                        )
                    }
                }
                Text("This is the default for new vaults; you'll be asked again when you create one.", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
            Surface(color = cs.surfaceContainer) {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    if (!storageOk) Text("Allow All files access to continue", style = MaterialTheme.typography.labelMedium, color = cs.error, modifier = Modifier.padding(bottom = 6.dp))
                    Button(
                        onClick = {
                            graph.recycleBin.enabled = bin
                            graph.vault.hardenedDefault = hardened
                            Onboarding.finish(ctx)
                            onDone()
                        },
                        enabled = storageOk,
                        modifier = Modifier.fillMaxWidth().height(54.dp),
                    ) { Text("Get started") }
                }
            }
        }
    }
}

@Composable
private fun Section(t: String) = Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp))

/** Two side-by-side option cards; the picked one is outlined. */
@Composable
private fun Choice(options: List<Triple<Boolean, String, String>>, value: Boolean, onPick: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.height(IntrinsicSize.Min)) {
        options.forEach { (v, title, sub) ->
            val on = v == value
            Surface(
                shape = RoundedCornerShape(20.dp), color = if (on) cs.secondaryContainer else cs.surfaceContainerLow, onClick = { onPick(v) },
                modifier = Modifier.weight(1f).fillMaxHeight().border(2.dp, if (on) cs.primary else cs.surfaceContainerLow, RoundedCornerShape(20.dp)),
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = on, onClick = { onPick(v) }, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(title, style = MaterialTheme.typography.titleSmall)
                    }
                    Text(sub, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
            }
        }
    }
}

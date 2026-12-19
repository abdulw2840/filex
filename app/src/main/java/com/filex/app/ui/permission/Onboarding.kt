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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloat
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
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

    val features = remember { featurePages() }
    val total = features.size + 2 // welcome, the features, permissions
    val last = total - 1
    val pager = androidx.compose.foundation.pager.rememberPagerState(pageCount = { total })
    val finish = {
        graph.recycleBin.enabled = bin
        graph.vault.hardenedDefault = hardened
        Onboarding.finish(ctx)
        onDone()
    }
    // The page colour washes over the top of the screen and changes as you swipe.
    val tone = when (val pg = pager.currentPage) { 0, last -> TileToneLike.PRIMARY; else -> features[pg - 1].tone }
    val wash by androidx.compose.animation.animateColorAsState(tone.container(cs), androidx.compose.animation.core.tween(500), label = "wash")

    Surface(Modifier.fillMaxSize(), color = cs.surface) {
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to wash.copy(alpha = 0.55f), 0.55f to cs.surface))) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (pager.currentPage == last) "Last step" else "${pager.currentPage + 1} of $total",
                        style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f),
                    )
                    androidx.compose.animation.AnimatedVisibility(pager.currentPage < last, enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
                        TextButton(onClick = { scope.launch { pager.animateScrollToPage(last) } }) { Text("Skip") }
                    }
                }
                androidx.compose.foundation.pager.HorizontalPager(pager, Modifier.weight(1f), beyondViewportPageCount = 1) { page ->
                    // -1…1: how far this page is from the middle while swiping (drives the fade and parallax).
                    val offset = (pager.currentPage - page) + pager.currentPageOffsetFraction
                    Box(
                        Modifier.fillMaxSize().graphicsLayer {
                            val o = kotlin.math.abs(offset).coerceIn(0f, 1f)
                            alpha = 1f - o * 0.7f
                            val sc = 1f - o * 0.06f
                            scaleX = sc; scaleY = sc
                        },
                    ) {
                        when (page) {
                            0 -> WelcomePage(offset)
                            last -> Column(
                                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Text("A few permissions", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    "With root or Shizuku, filex allows these by itself. Everything can be changed later in Settings.",
                                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                                )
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
                            else -> FeaturePageView(features[page - 1], offset)
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    PagerDots(total, pager.currentPage)
                    Spacer(Modifier.height(14.dp))
                    if (pager.currentPage == last && !storageOk) Text(
                        "Allow All files access to continue", style = MaterialTheme.typography.labelMedium, color = cs.error, modifier = Modifier.padding(bottom = 6.dp),
                    )
                    Button(
                        onClick = { if (pager.currentPage < last) scope.launch { pager.animateScrollToPage(pager.currentPage + 1) } else finish() },
                        enabled = pager.currentPage < last || storageOk,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                    ) {
                        androidx.compose.animation.AnimatedContent(
                            when (pager.currentPage) { 0 -> 0; last -> 2; else -> 1 }, label = "cta",
                        ) { k ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(when (k) { 0 -> "Take the tour"; 2 -> "Get started"; else -> "Next" }, style = MaterialTheme.typography.titleMedium)
                                if (k != 2) { Spacer(Modifier.width(8.dp)); Icon(Icons.AutoMirrored.Rounded.ArrowForward, null) }
                            }
                        }
                    }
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

// ------------------------------------------------------------------------------------------ tour pages

/** Which colour family a page uses (the screen's wash and its illustration follow it). */
private enum class TileToneLike {
    PRIMARY, SECONDARY, TERTIARY;

    fun container(cs: ColorScheme) = when (this) { PRIMARY -> cs.primaryContainer; SECONDARY -> cs.secondaryContainer; TERTIARY -> cs.tertiaryContainer }
    fun onContainer(cs: ColorScheme) = when (this) { PRIMARY -> cs.onPrimaryContainer; SECONDARY -> cs.onSecondaryContainer; TERTIARY -> cs.onTertiaryContainer }
    fun strong(cs: ColorScheme) = when (this) { PRIMARY -> cs.primary; SECONDARY -> cs.secondary; TERTIARY -> cs.tertiary }
    fun onStrong(cs: ColorScheme) = when (this) { PRIMARY -> cs.onPrimary; SECONDARY -> cs.onSecondary; TERTIARY -> cs.onTertiary }
}

private class FeaturePage(
    val eyebrow: String, val title: String, val tagline: String,
    val icon: ImageVector, val orbit: List<ImageVector>, val tone: TileToneLike,
    val points: List<Pair<ImageVector, String>>,
)

private fun featurePages() = listOf(
    FeaturePage(
        "ROOT FILE MANAGER", "Opens what others can't",
        "Android/data, /data, /system: every hidden folder, on internal storage, SD cards and USB.",
        Icons.Rounded.AdminPanelSettings, listOf(Icons.Rounded.Lock, Icons.Rounded.SdCard, Icons.Rounded.FolderZip, Icons.Rounded.Terminal), TileToneLike.PRIMARY,
        listOf(
            Icons.Rounded.ViewColumn to "Two panes side by side: copy and move between them",
            Icons.Rounded.FolderZip to "Look inside ZIP, RAR, 7z and ROM payload.bin without extracting",
            Icons.Rounded.Security to "Root or Shizuku used only where it's needed, like MT Manager",
        ),
    ),
    FeaturePage(
        "TELEDRIVE", "Telegram becomes your cloud",
        "Unlimited storage in your own Telegram account, with real folders, right inside filex.",
        Icons.Rounded.CloudUpload, listOf(Icons.Rounded.Cloud, Icons.Rounded.CreateNewFolder, Icons.Rounded.CloudDownload, Icons.Rounded.Share), TileToneLike.TERTIARY,
        listOf(
            Icons.Rounded.CloudUpload to "Up to 2 GB per file, 4 GB with Telegram Premium",
            Icons.Rounded.Folder to "Folders you can move and rename, like any drive",
            Icons.Rounded.Share to "Share from any app straight into TeleDrive",
        ),
    ),
    FeaturePage(
        "VAULT & RECYCLE BIN", "Private means private",
        "An encrypted vault that isn't even in the menu, and a recycle bin that forgives mistakes.",
        Icons.Rounded.Lock, listOf(Icons.Rounded.Key, Icons.Rounded.Shield, Icons.Rounded.VisibilityOff, Icons.Rounded.RestoreFromTrash), TileToneLike.SECONDARY,
        listOf(
            Icons.Rounded.Key to "Files encrypted with your PIN",
            Icons.Rounded.VisibilityOff to "Hidden: long-press \"filex\" in the side menu to open it",
            Icons.Rounded.RestoreFromTrash to "Deleted something by mistake? Restore it for 30 days",
        ),
    ),
    FeaturePage(
        "TOOLBOX", "Five apps' worth, built in",
        "The tools you'd normally install separately, working right on your files.",
        Icons.Rounded.AutoAwesome, listOf(Icons.Rounded.PictureAsPdf, Icons.Rounded.QrCode2, Icons.Rounded.Mic, Icons.Rounded.Download), TileToneLike.PRIMARY,
        listOf(
            Icons.Rounded.PictureAsPdf to "PDF tools: merge, split, sign, watermark and more",
            Icons.Rounded.Movie to "Media tools: trim, compress, convert, remove photo info",
            Icons.Rounded.Download to "Downloader, LocalSend sharing, voice recorder, QR studio",
        ),
    ),
    FeaturePage(
        "APPS & PRIVACY", "Take back control",
        "Manage apps like a pro, and switch off the trackers hiding inside them.",
        Icons.Rounded.PrivacyTip, listOf(Icons.Rounded.Apps, Icons.Rounded.Shield, Icons.Rounded.Dns, Icons.Rounded.Fingerprint), TileToneLike.TERTIARY,
        listOf(
            Icons.Rounded.Apps to "Freeze, hide, export or uninstall any app",
            Icons.Rounded.PrivacyTip to "Find and block trackers safely, with one-tap undo",
            Icons.Rounded.Dns to "Private DNS and saved Wi-Fi passwords in one place",
        ),
    ),
)

/** Page one: the logo inside a slowly turning colour ring, breathing gently. */
@Composable
private fun WelcomePage(offset: Float) {
    val cs = MaterialTheme.colorScheme
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "welcome")
    val spin by t.animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(9000, easing = androidx.compose.animation.core.LinearEasing)), label = "spin")
    val breathe by t.animateFloat(0.96f, 1.04f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1800), androidx.compose.animation.core.RepeatMode.Reverse), label = "breathe")
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    Column(
        Modifier.fillMaxSize().padding(horizontal = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(200.dp).graphicsLayer { translationX = offset * 120f; scaleX = breathe; scaleY = breathe }, contentAlignment = Alignment.Center) {
            Box(
                Modifier.fillMaxSize().graphicsLayer { rotationZ = spin }.clip(CircleShape)
                    .background(androidx.compose.ui.graphics.Brush.sweepGradient(listOf(cs.primary, cs.tertiary, cs.secondary, cs.primary))),
            )
            Box(Modifier.size(176.dp).clip(CircleShape).background(cs.surface))
            Box(Modifier.size(120.dp).clip(RoundedCornerShape(40.dp)).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Folder, null, Modifier.size(64.dp), tint = cs.onPrimaryContainer)
            }
        }
        Spacer(Modifier.height(36.dp))
        androidx.compose.animation.AnimatedVisibility(
            shown, enter = androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(600)) +
                androidx.compose.animation.slideInVertically(androidx.compose.animation.core.tween(600)) { it / 3 },
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("filex", style = MaterialTheme.typography.displayMedium, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Every file. Every folder. Full control.", style = MaterialTheme.typography.titleMedium,
                    color = cs.primary, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    "The root file manager that opens what others can't, with a cloud drive, a vault and a whole toolbox built in.",
                    style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Root · Shizuku", "Dual pane", "Material You").forEach { c ->
                        Surface(shape = RoundedCornerShape(50), color = cs.secondaryContainer) {
                            Text(c, style = MaterialTheme.typography.labelLarge, color = cs.onSecondaryContainer, maxLines = 1, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                        }
                    }
                }
            }
        }
    }
}

/** A feature page: orbiting illustration, eyebrow, headline, tagline and three highlights that slide in. */
@Composable
private fun FeaturePageView(p: FeaturePage, offset: Float) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(8.dp))
        // Moves a little faster than the page: a soft parallax while swiping.
        Box(Modifier.graphicsLayer { translationX = offset * 160f }) { Orbit(p) }
        Spacer(Modifier.height(20.dp))
        Text(p.eyebrow, style = MaterialTheme.typography.labelLarge, color = p.tone.strong(cs), fontWeight = FontWeight.Bold, letterSpacing = androidx.compose.ui.unit.TextUnit(2f, androidx.compose.ui.unit.TextUnitType.Sp))
        Spacer(Modifier.height(6.dp))
        Text(p.title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(p.tagline, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        Spacer(Modifier.height(20.dp))
        // Highlights arrive one after another.
        var shown by remember { mutableIntStateOf(0) }
        LaunchedEffect(Unit) { repeat(p.points.size) { kotlinx.coroutines.delay(140); shown = it + 1 } }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            p.points.forEachIndexed { i, (icon, text) ->
                androidx.compose.animation.AnimatedVisibility(
                    i < shown,
                    enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInHorizontally { it / 4 },
                ) {
                    Row(Modifier.fillMaxWidth().background(cs.surfaceContainerHigh).padding(horizontal = 14.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(p.tone.container(cs)), contentAlignment = Alignment.Center) {
                            Icon(icon, null, Modifier.size(22.dp), tint = p.tone.onContainer(cs))
                        }
                        Spacer(Modifier.width(14.dp))
                        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Big icon tile floating in a glowing circle, with four small icons circling it. */
@Composable
private fun Orbit(p: FeaturePage) {
    val cs = MaterialTheme.colorScheme
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "orbit")
    val angle by t.animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(16000, easing = androidx.compose.animation.core.LinearEasing)), label = "angle")
    val bob by t.animateFloat(-6f, 6f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1600), androidx.compose.animation.core.RepeatMode.Reverse), label = "bob")
    val density = androidx.compose.ui.platform.LocalDensity.current
    val radius = with(density) { 96.dp.toPx() }
    Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(220.dp).clip(CircleShape)
                .background(androidx.compose.ui.graphics.Brush.radialGradient(listOf(p.tone.container(cs), p.tone.container(cs).copy(alpha = 0f)))),
        )
        Box(Modifier.size(192.dp).clip(CircleShape).background(cs.outlineVariant.copy(alpha = 0.25f)).padding(1.dp).clip(CircleShape).background(cs.surface.copy(alpha = 0.35f)))
        p.orbit.forEachIndexed { i, ic ->
            val a = Math.toRadians((angle + i * 360f / p.orbit.size).toDouble())
            Box(
                Modifier.graphicsLayer {
                    translationX = (kotlin.math.cos(a) * radius).toFloat()
                    translationY = (kotlin.math.sin(a) * radius).toFloat()
                }.size(40.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) { Icon(ic, null, Modifier.size(20.dp), tint = p.tone.strong(cs)) }
        }
        Box(
            Modifier.graphicsLayer { translationY = bob }.size(104.dp).clip(RoundedCornerShape(34.dp)).background(p.tone.strong(cs)),
            contentAlignment = Alignment.Center,
        ) { Icon(p.icon, null, Modifier.size(52.dp), tint = p.tone.onStrong(cs)) }
    }
}

/** Dots under the pages; the current one stretches into a pill. */
@Composable
private fun PagerDots(count: Int, current: Int) {
    val cs = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { i ->
            val w by androidx.compose.animation.core.animateDpAsState(if (i == current) 28.dp else 8.dp, androidx.compose.animation.core.spring(androidx.compose.animation.core.Spring.DampingRatioMediumBouncy), label = "dot")
            val c by androidx.compose.animation.animateColorAsState(if (i == current) cs.primary else cs.outlineVariant, label = "dotc")
            Box(Modifier.size(w, 8.dp).clip(RoundedCornerShape(4.dp)).background(c))
        }
    }
}

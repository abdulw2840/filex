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
import com.filex.app.R
import androidx.compose.ui.res.stringResource
import com.filex.app.core.apps.AutoGrant
import com.filex.app.core.apps.AppStorage

/** First run (once): every permission filex uses, explained, plus two choices. */
object Onboarding {
    fun done(ctx: Context) = ctx.getSharedPreferences("onboarding", Context.MODE_PRIVATE).getBoolean("done", false)
    fun finish(ctx: Context) = ctx.getSharedPreferences("onboarding", Context.MODE_PRIVATE).edit().putBoolean("done", true).apply()
}

private class Perm(val icon: ImageVector, val title: String, val why: String, val required: Boolean, val key: AutoGrant.Key?, val granted: () -> Boolean, val request: () -> Unit)

@Composable
fun OnboardingScreen(onDone: () -> Unit) {
    val ctx = LocalContext.current
    val graph = (ctx.applicationContext as FilexApp).graph
    var tick by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { tick++ }
    val runtime = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val legacyStorage = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { tick++ }
    val noScreen = stringResource(R.string.onb_no_settings_screen)
    fun open(intent: Intent, fallback: Intent? = null) {
        runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure {
            if (fallback == null) com.filex.app.util.Intents.toast(ctx, noScreen)
            else com.filex.app.util.Intents.start(ctx, fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), noScreen)
        }
    }
    val pkg = Uri.parse("package:" + ctx.packageName)
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val perms = buildList {
        add(Perm(Icons.Rounded.FolderOpen, ctx.getString(R.string.onb_perm_files), ctx.getString(R.string.onb_perm_files_why), true, AutoGrant.Key.ALL_FILES,
            { StoragePermission.granted(ctx) }) {
            if (Build.VERSION.SDK_INT >= 30) open(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkg), Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            else legacyStorage.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        })
        if (Build.VERSION.SDK_INT >= 33) add(Perm(Icons.Rounded.Notifications, ctx.getString(R.string.onb_perm_notifications), ctx.getString(R.string.onb_perm_notifications_why), false, AutoGrant.Key.NOTIFICATIONS,
            { ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED }) { runtime.launch(Manifest.permission.POST_NOTIFICATIONS) })
        add(Perm(Icons.Rounded.InstallMobile, ctx.getString(R.string.onb_perm_install), ctx.getString(R.string.onb_perm_install_why), false, AutoGrant.Key.INSTALL_APPS,
            { Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls() }) {
            if (Build.VERSION.SDK_INT >= 26) open(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, pkg))
        })
        add(Perm(Icons.Rounded.QueryStats, ctx.getString(R.string.onb_perm_usage), ctx.getString(R.string.onb_perm_usage_why), false, AutoGrant.Key.USAGE_ACCESS,
            { AppStorage.granted(ctx) }) { open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, pkg), Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) })
        add(Perm(Icons.Rounded.Mic, ctx.getString(R.string.onb_perm_mic), ctx.getString(R.string.onb_perm_mic_why), false, AutoGrant.Key.MICROPHONE,
            { ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }) { runtime.launch(Manifest.permission.RECORD_AUDIO) })
        // A device without any camera has nothing to allow.
        if (ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) add(Perm(Icons.Rounded.PhotoCamera, ctx.getString(R.string.onb_perm_camera), ctx.getString(R.string.onb_perm_camera_why), false, AutoGrant.Key.CAMERA,
            { ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED }) { runtime.launch(Manifest.permission.CAMERA) })
        add(Perm(Icons.Rounded.BatteryChargingFull, ctx.getString(R.string.onb_perm_background), ctx.getString(R.string.onb_perm_background_why), false, AutoGrant.Key.BATTERY,
            { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }) {
            @Suppress("BatteryLife")
            open(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg), Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        })
    }
    // Set by the access card on the last page once root / Shizuku is really connected (never probed earlier).
    var rootOk by remember { mutableStateOf(false) }
    var privOk by remember { mutableStateOf(false) }
    /** Root or Shizuku grants it silently (only once connected); otherwise the usual Settings screen / system prompt. */
    fun request(p: Perm) {
        val key = p.key
        scope.launch {
            val done = privOk && key != null && kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.filex.app.core.apps.AutoGrant.grant(ctx.packageName, key) } && p.granted()
            if (!done) p.request()
            tick++
        }
    }
    // With root or Shizuku there's nothing to tap: everything but the microphone and the camera is allowed straight away.
    androidx.compose.runtime.LaunchedEffect(tick, privOk) {
        if (!privOk) return@LaunchedEffect
        val granted = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            var any = false
            for (p in perms) {
                val k = p.key ?: continue
                if (k == AutoGrant.Key.MICROPHONE || k == AutoGrant.Key.CAMERA || p.granted()) continue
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

    val features = featurePages()
    val total = features.size + 2 // welcome, the features, permissions
    val last = total - 1
    val pager = androidx.compose.foundation.pager.rememberPagerState(pageCount = { total })
    val finish = {
        graph.recycleBin.enabled = bin
        graph.vault.hardenedDefault = hardened
        // Root was verified on the access page: switch it on, so "Connected: full access" is true in the app too.
        if (rootOk) { graph.rootEnabled = true; graph.appScope.launch { graph.settings.setRootEnabled(true) } }
        Onboarding.finish(ctx)
        onDone()
    }
    // Back steps through the pages instead of leaving filex halfway through.
    androidx.activity.compose.BackHandler(enabled = pager.currentPage > 0) { scope.launch { pager.animateScrollToPage(pager.currentPage - 1) } }
    // The page colour washes over the top of the screen and changes as you swipe.
    val tone = when (val pg = pager.currentPage) { 0, last -> TileToneLike.PRIMARY; else -> features[pg - 1].tone }
    val wash by androidx.compose.animation.animateColorAsState(tone.container(cs), androidx.compose.animation.core.tween(500), label = "wash")

    Surface(Modifier.fillMaxSize(), color = cs.surface) {
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Brush.verticalGradient(0f to wash.copy(alpha = 0.55f), 0.55f to cs.surface))) {
            Column(Modifier.fillMaxSize().systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 4.dp).height(48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (pager.currentPage == last) stringResource(R.string.onb_last_step) else stringResource(R.string.onb_page_of, pager.currentPage + 1, total),
                        style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f),
                    )
                    androidx.compose.animation.AnimatedVisibility(pager.currentPage < last, enter = androidx.compose.animation.fadeIn(), exit = androidx.compose.animation.fadeOut()) {
                        TextButton(onClick = { scope.launch { pager.animateScrollToPage(last) } }) { Text(stringResource(R.string.onb_skip)) }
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
                                Text(stringResource(R.string.onb_access_title), style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                                Text(
                                    stringResource(R.string.onb_access_text),
                                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                                )
                                AccessCard(active = pager.currentPage == last) { r, priv ->
                                    rootOk = r; privOk = priv
                                    // Root was just given to filex here: the setting follows, so the permissions below can use it.
                                    if (r) graph.rootEnabled = true
                                    tick++
                                }
                val allowed = remember(tick) { perms.count { it.granted() } }
                Section(stringResource(R.string.onb_permissions_count, allowed, perms.size))
                perms.forEach { p ->
                    val ok = remember(tick) { p.granted() }
                    Surface(shape = RoundedCornerShape(24.dp), color = if (ok) cs.surfaceContainerLow else cs.surfaceContainer, onClick = { if (!ok) request(p) }) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(42.dp).clip(CircleShape).background(if (ok) cs.primary else cs.secondaryContainer), contentAlignment = Alignment.Center) {
                                Icon(if (ok) Icons.Rounded.Check else p.icon, null, tint = if (ok) cs.onPrimary else cs.onSecondaryContainer)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(p.title, style = MaterialTheme.typography.titleSmall)
                                    if (p.required) Text("  " + stringResource(R.string.onb_required), style = MaterialTheme.typography.labelSmall, color = if (ok) cs.onSurfaceVariant else cs.error)
                                }
                                Text(p.why, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                            }
                            Spacer(Modifier.width(8.dp))
                            if (ok) Text(stringResource(R.string.onb_allowed), style = MaterialTheme.typography.labelMedium, color = cs.primary)
                            else FilledTonalButton(onClick = { request(p) }, contentPadding = PaddingValues(horizontal = 14.dp)) { Text(stringResource(R.string.onb_allow)) }
                        }
                    }
                }

                Section(stringResource(R.string.onb_deleting))
                Choice(
                    listOf(
                        Triple(true, stringResource(R.string.onb_bin), stringResource(R.string.onb_bin_text)),
                        Triple(false, stringResource(R.string.onb_delete_now), stringResource(R.string.onb_delete_now_text)),
                    ),
                    bin,
                ) { bin = it }

                Section(stringResource(R.string.onb_vault_security))
                Choice(
                    listOf(
                        Triple(false, stringResource(R.string.onb_standard), stringResource(R.string.onb_standard_text)),
                        Triple(true, stringResource(R.string.onb_hardened), stringResource(R.string.onb_hardened_text)),
                    ),
                    hardened,
                ) { hardened = it }
                if (hardened) Surface(shape = RoundedCornerShape(24.dp), color = cs.errorContainer) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
                        Icon(Icons.Rounded.Warning, null, tint = cs.onErrorContainer)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            stringResource(R.string.onb_hardened_risk),
                            style = MaterialTheme.typography.bodySmall, color = cs.onErrorContainer,
                        )
                    }
                }
                Text(stringResource(R.string.onb_vault_default), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            }
                            else -> FeaturePageView(features[page - 1], offset)
                        }
                    }
                }
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    PagerDots(total, pager.currentPage)
                    Spacer(Modifier.height(14.dp))
                    if (pager.currentPage == last && !storageOk) Text(
                        stringResource(R.string.onb_need_files), style = MaterialTheme.typography.labelMedium, color = cs.error, modifier = Modifier.padding(bottom = 6.dp),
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
                                Text(stringResource(when (k) { 0 -> R.string.onb_take_tour; 2 -> R.string.onb_get_started; else -> R.string.onb_next }), style = MaterialTheme.typography.titleMedium)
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

@Composable
private fun featurePages() = listOf(
    FeaturePage(
        stringResource(R.string.onb_access_eyebrow), stringResource(R.string.onb_access_headline), stringResource(R.string.onb_access_tagline),
        Icons.Rounded.AdminPanelSettings, listOf(Icons.Rounded.Lock, Icons.Rounded.SdCard, Icons.Rounded.FolderZip, Icons.Rounded.Terminal), TileToneLike.PRIMARY,
        listOf(
            Icons.Rounded.ViewColumn to stringResource(R.string.onb_access_p1),
            Icons.Rounded.FolderZip to stringResource(R.string.onb_access_p2),
            Icons.Rounded.Terminal to stringResource(R.string.onb_access_p3),
        ),
    ),
    FeaturePage(
        stringResource(R.string.onb_vault_eyebrow), stringResource(R.string.onb_vault_headline), stringResource(R.string.onb_vault_tagline),
        Icons.Rounded.Lock, listOf(Icons.Rounded.Key, Icons.Rounded.Shield, Icons.Rounded.Memory, Icons.Rounded.VisibilityOff), TileToneLike.SECONDARY,
        listOf(
            Icons.Rounded.Key to stringResource(R.string.onb_vault_p1),
            Icons.Rounded.Password to stringResource(R.string.onb_vault_p2),
            Icons.Rounded.Memory to stringResource(R.string.onb_vault_p3),
        ),
    ),
    FeaturePage(
        stringResource(R.string.onb_cloud_eyebrow), stringResource(R.string.onb_cloud_headline), stringResource(R.string.onb_cloud_tagline),
        Icons.Rounded.CloudUpload, listOf(Icons.Rounded.Cloud, Icons.Rounded.Lan, Icons.Rounded.Speed, Icons.Rounded.Share), TileToneLike.TERTIARY,
        listOf(
            Icons.Rounded.CloudUpload to stringResource(R.string.onb_cloud_p1),
            Icons.Rounded.Lan to stringResource(R.string.onb_cloud_p2),
            Icons.Rounded.Speed to stringResource(R.string.onb_cloud_p3),
        ),
    ),
    FeaturePage(
        stringResource(R.string.onb_docs_eyebrow), stringResource(R.string.onb_docs_headline), stringResource(R.string.onb_docs_tagline),
        Icons.Rounded.Description, listOf(Icons.Rounded.PictureAsPdf, Icons.Rounded.Movie, Icons.Rounded.AutoStories, Icons.Rounded.QrCode2), TileToneLike.PRIMARY,
        listOf(
            Icons.Rounded.Description to stringResource(R.string.onb_docs_p1),
            Icons.Rounded.PictureAsPdf to stringResource(R.string.onb_docs_p2),
            Icons.Rounded.Movie to stringResource(R.string.onb_docs_p3),
        ),
    ),
    FeaturePage(
        stringResource(R.string.onb_clean_eyebrow), stringResource(R.string.onb_clean_headline), stringResource(R.string.onb_clean_tagline),
        Icons.Rounded.CleaningServices, listOf(Icons.Rounded.DonutLarge, Icons.Rounded.Apps, Icons.Rounded.Shield, Icons.Rounded.DeleteSweep), TileToneLike.TERTIARY,
        listOf(
            Icons.Rounded.DonutLarge to stringResource(R.string.onb_clean_p1),
            Icons.Rounded.ContentCopy to stringResource(R.string.onb_clean_p2),
            Icons.Rounded.Apps to stringResource(R.string.onb_clean_p3),
        ),
    ),
)

/** Page one: the logo inside a slowly turning colour ring, breathing gently. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WelcomePage(offset: Float) {
    val cs = MaterialTheme.colorScheme
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "welcome")
    val spin by t.animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(9000, easing = androidx.compose.animation.core.LinearEasing)), label = "spin")
    val breathe by t.animateFloat(0.96f, 1.04f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1800), androidx.compose.animation.core.RepeatMode.Reverse), label = "breathe")
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    // Centred on tall screens, scrollable on short ones.
    BoxWithConstraints(Modifier.fillMaxSize()) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(horizontal = 28.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(200.dp).graphicsLayer { translationX = offset * 120f; scaleX = breathe; scaleY = breathe }, contentAlignment = Alignment.Center) {
            Box(
                Modifier.fillMaxSize().graphicsLayer { rotationZ = spin }.clip(CircleShape)
                    .background(androidx.compose.ui.graphics.Brush.sweepGradient(listOf(cs.primary, cs.tertiary, cs.secondary, cs.primary))),
            )
            Box(Modifier.size(176.dp).clip(CircleShape).background(cs.surface))
            // The app's own icon in its Material You (themed) form, coloured from the wallpaper.
            Box(Modifier.size(120.dp).clip(RoundedCornerShape(40.dp)).background(cs.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(androidx.compose.ui.res.painterResource(com.filex.app.R.drawable.ic_launcher_monochrome), null, Modifier.size(150.dp), tint = cs.onPrimaryContainer)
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
                    stringResource(R.string.onb_welcome_tagline), style = MaterialTheme.typography.titleMedium,
                    color = cs.primary, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.onb_welcome_text),
                    style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
                Spacer(Modifier.height(20.dp))
                // Wraps to a second line on narrow screens instead of cutting a chip.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(stringResource(R.string.onb_chip_root), stringResource(R.string.onb_chip_open_source), stringResource(R.string.onb_chip_no_ads)).forEach { c ->
                        Surface(shape = RoundedCornerShape(50), color = cs.secondaryContainer) {
                            Text(c, style = MaterialTheme.typography.labelLarge, color = cs.onSecondaryContainer, maxLines = 1, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
                        }
                    }
                }
            }
        }
    }
    }
}

/**
 * A feature page: orbiting illustration, eyebrow, headline, tagline and three highlights that slide in.
 * Sized to fit without scrolling: on shorter screens the picture shrinks and the text steps down a size.
 */
@Composable
private fun FeaturePageView(p: FeaturePage, offset: Float) {
    val cs = MaterialTheme.colorScheme
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val art = (maxHeight * 0.32f).coerceIn(150.dp, 240.dp)
        val compact = maxHeight < 720.dp
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (!compact) Spacer(Modifier.height(8.dp))
            // Moves a little faster than the page: a soft parallax while swiping.
            Box(Modifier.graphicsLayer { translationX = offset * 160f }) { Orbit(p, art) }
            Spacer(Modifier.height(if (compact) 12.dp else 20.dp))
            Text(p.eyebrow, style = MaterialTheme.typography.labelLarge, color = p.tone.strong(cs), fontWeight = FontWeight.Bold, letterSpacing = androidx.compose.ui.unit.TextUnit(2f, androidx.compose.ui.unit.TextUnitType.Sp))
            Spacer(Modifier.height(6.dp))
            Text(
                p.title, style = if (compact) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                p.tagline, style = if (compact) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                color = cs.onSurfaceVariant, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
            Spacer(Modifier.height(if (compact) 14.dp else 20.dp))
            // Highlights arrive one after another.
            var shown by remember { mutableIntStateOf(0) }
            LaunchedEffect(Unit) { repeat(p.points.size) { kotlinx.coroutines.delay(140); shown = it + 1 } }
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                p.points.forEachIndexed { i, (icon, text) ->
                    androidx.compose.animation.AnimatedVisibility(
                        i < shown,
                        enter = androidx.compose.animation.fadeIn() + androidx.compose.animation.slideInHorizontally { it / 4 },
                    ) {
                        Row(
                            Modifier.fillMaxWidth().background(cs.surfaceContainerHigh).padding(horizontal = 14.dp, vertical = if (compact) 11.dp else 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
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
}

/** Big icon tile floating in a glowing circle, with four small icons circling it. Everything scales with [size]. */
@Composable
private fun Orbit(p: FeaturePage, size: androidx.compose.ui.unit.Dp) {
    val cs = MaterialTheme.colorScheme
    val k = size / 240.dp
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "orbit")
    val angle by t.animateFloat(0f, 360f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(16000, easing = androidx.compose.animation.core.LinearEasing)), label = "angle")
    val bob by t.animateFloat(-6f, 6f, androidx.compose.animation.core.infiniteRepeatable(androidx.compose.animation.core.tween(1600), androidx.compose.animation.core.RepeatMode.Reverse), label = "bob")
    val density = androidx.compose.ui.platform.LocalDensity.current
    val radius = with(density) { (96.dp * k).toPx() }
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(220.dp * k).clip(CircleShape)
                .background(androidx.compose.ui.graphics.Brush.radialGradient(listOf(p.tone.container(cs), p.tone.container(cs).copy(alpha = 0f)))),
        )
        Box(Modifier.size(192.dp * k).clip(CircleShape).background(cs.outlineVariant.copy(alpha = 0.25f)).padding(1.dp).clip(CircleShape).background(cs.surface.copy(alpha = 0.35f)))
        p.orbit.forEachIndexed { i, ic ->
            val a = Math.toRadians((angle + i * 360f / p.orbit.size).toDouble())
            Box(
                Modifier.graphicsLayer {
                    translationX = (kotlin.math.cos(a) * radius).toFloat()
                    translationY = (kotlin.math.sin(a) * radius).toFloat()
                }.size(40.dp * k).clip(RoundedCornerShape(14.dp * k)).background(cs.surfaceContainerHighest),
                contentAlignment = Alignment.Center,
            ) { Icon(ic, null, Modifier.size(20.dp * k), tint = p.tone.strong(cs)) }
        }
        Box(
            Modifier.graphicsLayer { translationY = bob }.size(104.dp * k).clip(RoundedCornerShape(34.dp * k)).background(p.tone.strong(cs)),
            contentAlignment = Alignment.Center,
        ) { Icon(p.icon, null, Modifier.size(52.dp * k), tint = p.tone.onStrong(cs)) }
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

/**
 * Root and Shizuku, checked live: what's connected, with a button to ask for it. [onChange] runs when
 * either becomes available, so the permissions below get granted by themselves.
 */
@Composable
private fun AccessCard(active: Boolean, onChange: (root: Boolean, privileged: Boolean) -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var checks by remember { mutableIntStateOf(0) }
    var root by remember { mutableStateOf<Boolean?>(null) }
    var shizuku by remember { mutableStateOf<String?>(null) } // "on", "ask", "off", "missing"
    var checkingRoot by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { checks++ }
    // Only probe once the user is on this page: asking for root pops the root manager's prompt.
    LaunchedEffect(checks, active) {
        if (!active) return@LaunchedEffect
        val (r, z) = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val rs = com.filex.app.core.apps.RootShell
            val installed = runCatching { ctx.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0); true }.getOrDefault(false)
            rs.present() to when {
                rs.hasShizuku() -> "on"
                rs.shizukuNeedsPermission() -> "ask"
                installed -> "off"
                else -> "missing"
            }
        }
        val changed = r != root || (z == "on") != (shizuku == "on")
        root = r; shizuku = z
        if (changed) onChange(r, r || z == "on")
    }
    Surface(shape = RoundedCornerShape(24.dp), color = cs.surfaceContainerHigh) {
        Column(Modifier.padding(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            AccessRow(
                Icons.Rounded.AdminPanelSettings, stringResource(R.string.onb_root),
                when { checkingRoot -> stringResource(R.string.onb_root_waiting); root == true -> stringResource(R.string.onb_root_connected); root == false -> stringResource(R.string.onb_not_connected); else -> stringResource(R.string.onb_checking) },
                ok = root == true,
            ) {
                if (root != true) TextButton(enabled = !checkingRoot, onClick = {
                    scope.launch {
                        checkingRoot = true
                        // A shell opened before root was allowed stays without root: start a fresh one.
                        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching { com.topjohnwu.superuser.Shell.getCachedShell()?.let { if (!it.isRoot) it.close() } }
                            com.filex.app.core.apps.RootShell.present()
                        }
                        checkingRoot = false
                        checks++
                    }
                }) { Text(stringResource(R.string.onb_verify)) }
            }
            AccessRow(
                Icons.Rounded.Security, stringResource(R.string.onb_shizuku),
                when (shizuku) {
                    "on" -> stringResource(R.string.onb_shizuku_on)
                    "ask" -> stringResource(R.string.onb_shizuku_ask)
                    "off" -> stringResource(R.string.onb_shizuku_off)
                    "missing" -> stringResource(R.string.onb_shizuku_missing)
                    else -> stringResource(R.string.onb_checking)
                },
                ok = shizuku == "on",
            ) {
                when (shizuku) {
                    "ask" -> TextButton(onClick = {
                        com.filex.app.core.apps.RootShell.requestShizuku()
                        // The answer comes back without leaving filex: look again for a few seconds.
                        scope.launch { repeat(12) { kotlinx.coroutines.delay(700); checks++ } }
                    }) { Text(stringResource(R.string.onb_allow)) }
                    "off" -> TextButton(onClick = {
                        ctx.packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")?.let { com.filex.app.util.Intents.start(ctx, it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }) { Text(stringResource(R.string.onb_open)) }
                    else -> if (shizuku != "on") TextButton(onClick = { checks++ }) { Text(stringResource(R.string.onb_verify)) }
                }
            }
            if (root == false && shizuku != "on") Text(
                stringResource(R.string.onb_access_optional),
                style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun AccessRow(icon: ImageVector, title: String, status: String, ok: Boolean, action: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cs.surfaceContainerHighest).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(if (ok) cs.primary else cs.secondaryContainer), contentAlignment = Alignment.Center) {
            Icon(if (ok) Icons.Rounded.Check else icon, null, tint = if (ok) cs.onPrimary else cs.onSecondaryContainer)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(status, style = MaterialTheme.typography.bodySmall, color = if (ok) cs.primary else cs.onSurfaceVariant)
        }
        action()
    }
}

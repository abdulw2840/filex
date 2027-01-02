package com.filex.app.ui.apps

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Shape
import com.filex.app.ui.common.DialogPane
import com.filex.app.ui.common.GridAction
import com.filex.app.ui.common.JoinedRow
import com.filex.app.ui.common.SheetActions
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.drawable.toBitmap
import com.filex.app.FilexApp
import com.filex.app.core.apps.ApkBundle
import com.filex.app.core.apps.ApkMeta
import com.filex.app.core.apps.ApksToApk
import com.filex.app.core.apps.BundlePart
import com.filex.app.core.apps.Installer
import com.filex.app.core.apps.RootShell
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.ops.OpKind
import com.filex.app.ui.common.fieldColor
import com.filex.app.ui.common.joinedShape
import com.filex.app.ui.common.scrolls
import com.filex.app.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Compact centred installer for .apk / .apks / .apkm / .xapk (like Android's own installer dialog). */
@Composable
fun InstallerDialog(path: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    var bundle by remember { mutableStateOf<ApkBundle?>(null) }
    var meta by remember { mutableStateOf<ApkMeta?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Set<BundlePart>>(emptySet()) }
    var root by remember { mutableStateOf(false) }
    var useRoot by remember { mutableStateOf(false) }
    var showParts by remember { mutableStateOf(false) }

    LaunchedEffect(path) {
        try {
            // Read everything off the main thread, then show it in one go (no frame with nothing selected).
            val (b, m, r) = withContext(Dispatchers.IO) {
                val b = ApkBundle.read(File(path))
                val m = b.readMeta(context) ?: throw IllegalStateException("Couldn't read the app inside this file")
                Triple(b, m, RootShell.privileged())
            }
            val sel = withContext(Dispatchers.IO) { b.defaultSelection() }
            selected = sel
            root = r
            useRoot = r
            meta = m
            bundle = b
        } catch (e: Exception) {
            error = e.message ?: "Can't read this file"
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        DialogPane(Modifier.fillMaxWidth(0.9f).widthIn(max = 440.dp)) {
            Column(Modifier.scrolls().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                val b = bundle
                val m = meta
                when {
                    error != null -> {
                        Text(PathUtils.name(path), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Text(error!!, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) { TextButton(onClick = onClose) { Text("Close") } }
                    }
                    b == null || m == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
                    else -> {
                        Header(m, b)
                        if (b.isBundle || root) Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            if (b.isBundle) {
                                JoinedRow(
                                    Icons.Rounded.Extension, "Parts", "${selected.size} of ${b.parts.size} · ${Format.size(selected.sumOf { it.size })}",
                                    first = true, last = !root && !showParts, open = showParts, onClick = { showParts = !showParts },
                                )
                                // Plain (non-animated) list: animating a dialog's height re-lays out the whole window every frame and stutters.
                                if (showParts) PartsList(b, selected, recommended = remember(b) { b.defaultSelection() }, joinedShape(first = false, last = !root)) { selected = it }
                            }
                            if (root) JoinedRow(
                                Icons.Rounded.AdminPanelSettings, "Install silently", "Uses root or Shizuku, no system prompts", first = !b.isBundle, last = true, on = useRoot,
                                onClick = { useRoot = !useRoot },
                            )
                        }
                        if (b.isBundle) GridAction("Save as one APK", {
                            val parts = b.parts.filter { it in selected && it.isApk }
                            // Next to the bundle, unless that's our cache (opened from an archive) or read-only.
                            val dir = File(path).parentFile?.takeIf { it.canWrite() && !it.path.startsWith(context.cacheDir.path) }
                                ?: File(com.filex.app.core.fs.StorageRoots.internal, "filex/apks").apply { mkdirs() }
                            val base = "${m.label}_${m.versionName}".replace(Regex("[\\\\/:*?\"<>|]"), "_")
                            var out = File(dir, "$base.apk"); var i = 1
                            while (out.exists()) out = File(dir, "$base (${i++}).apk")
                            val target = out
                            graph.operations.show(graph.operations.custom(OpKind.CONVERT, m.label, target.path) {
                                ApksToApk.convert(b, parts, File(context.cacheDir, "antisplit_${System.nanoTime()}"), target, this)
                                touched(dir.path)
                            })
                            onClose()
                        }, Modifier.fillMaxWidth(), icon = Icons.Rounded.SaveAlt)
                        SheetActions(m.step(), enabled = selected.any { it.kind == BundlePart.Kind.BASE }, onCancel = onClose) {
                            val parts = b.parts.filter { it in selected }
                            val r = useRoot && root
                            graph.operations.show(graph.operations.custom(OpKind.INSTALL, m.label, null) {
                                Installer.install(context.applicationContext, b, parts, m.pkg, m.label, r, this)
                            })
                            onClose()
                        }
                    }
                }
            }
        }
    }
}

/** What installing this file does to what's on the phone. */
private fun ApkMeta.step(): String = when {
    installedVersion == null -> "Install"
    installedCode == versionCode -> "Reinstall"
    (installedCode ?: 0) > versionCode -> "Downgrade"
    else -> "Update"
}

@Composable
private fun Header(m: ApkMeta, b: ApkBundle) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val icon = remember(m) { m.icon?.let { runCatching { it.toBitmap(144, 144).asImageBitmap() }.getOrNull() } }
        if (icon != null) Image(icon, null, Modifier.size(52.dp))
        else Icon(Icons.Rounded.Android, null, Modifier.size(52.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(m.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(m.pkg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val status = when {
                m.installedVersion == null -> "New install · ${m.versionName}"
                m.installedCode == m.versionCode -> "${m.step()} ${m.versionName}"
                else -> "${m.step()} ${m.installedVersion} → ${m.versionName}"
            }
            Text(
                status + if (b.isBundle) " · bundle" else " · ${Format.size(b.file.length())}",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private val kindLabels = linkedMapOf(
    BundlePart.Kind.BASE to "App",
    BundlePart.Kind.SPLIT_ABI to "Processor (CPU)",
    BundlePart.Kind.SPLIT_DENSITY to "Screen size",
    BundlePart.Kind.SPLIT_LANG to "Languages",
    BundlePart.Kind.SPLIT_FEATURE to "Extra features",
    BundlePart.Kind.OBB to "Game data",
)

/** "split_config.arm64_v8a.apk" → "arm64_v8a"; base → "Base app". */
private fun friendly(part: BundlePart): String =
    if (part.kind == BundlePart.Kind.BASE) "Base app (required)"
    else part.name.substringAfterLast('/').removeSuffix(".apk").removePrefix("split_config.").removePrefix("config.").removePrefix("split_")

@Composable
private fun PartsList(b: ApkBundle, selected: Set<BundlePart>, recommended: Set<BundlePart>, shape: Shape, onChange: (Set<BundlePart>) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val groups = remember(b) { b.parts.groupBy { it.kind }.toSortedMap(compareBy { kindLabels.keys.indexOf(it) }) }
    Column(Modifier.fillMaxWidth().clip(shape).background(fieldColor())) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = { onChange(recommended) }) { Text("Recommended") }
            TextButton(onClick = { onChange(b.parts.toSet()) }) { Text("All") }
        }
        Column(
            Modifier.fillMaxWidth().heightIn(max = 260.dp).verticalScroll(rememberScrollState()).padding(bottom = 8.dp),
        ) {
            groups.forEach { (kind, parts) ->
                Text(
                    kindLabels[kind] ?: kind.name, style = MaterialTheme.typography.labelMedium, color = cs.primary,
                    modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 2.dp),
                )
                parts.forEach { part ->
                    val locked = part.kind == BundlePart.Kind.BASE
                    val on = part in selected
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(enabled = !locked) { onChange(if (on) selected - part else selected + part) }
                            .padding(horizontal = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(on, onCheckedChange = null, enabled = !locked, modifier = Modifier.padding(8.dp))
                        Text(friendly(part), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
                        if (part in recommended && !locked && kind == BundlePart.Kind.SPLIT_ABI) {
                            Text("this phone", style = MaterialTheme.typography.labelSmall, color = cs.tertiary, modifier = Modifier.padding(end = 6.dp))
                        }
                        Text(Format.size(part.size), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
                    }
                }
            }
        }
    }
}

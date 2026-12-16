package com.filex.app.ui.apps

import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
            withContext(Dispatchers.IO) {
                val b = ApkBundle.read(File(path))
                val m = b.readMeta(context) ?: throw IllegalStateException("Couldn't read the app inside this file")
                val r = RootShell.available()
                bundle = b; meta = m; root = r
            }
            selected = bundle!!.defaultSelection()
            useRoot = root
        } catch (e: Exception) {
            error = e.message ?: "Can't read this file"
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(0.9f).widthIn(max = 440.dp),
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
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
                        if (b.isBundle) {
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                                    .clickable { showParts = !showParts }.padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    "${selected.size} of ${b.parts.size} parts · ${Format.size(selected.sumOf { it.size })}",
                                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f),
                                )
                                Icon(if (showParts) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, "Parts")
                            }
                            AnimatedVisibility(showParts) {
                                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp)) {
                                    items(b.parts, key = { it.entry ?: it.name }) { part ->
                                        val locked = part.kind == BundlePart.Kind.BASE
                                        Row(
                                            Modifier.fillMaxWidth()
                                                .clickable(enabled = !locked) { selected = if (part in selected) selected - part else selected + part },
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Checkbox(part in selected, onCheckedChange = null, enabled = !locked, modifier = Modifier.padding(6.dp))
                                            Text(part.name, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f))
                                            Text(Format.size(part.size), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                }
                            }
                        }
                        if (root) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text("Silent install (root)", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                Switch(useRoot, { useRoot = it })
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                            if (b.isBundle) {
                                TextButton(onClick = {
                                    val parts = b.parts.filter { it in selected && it.isApk }
                                    // Next to the bundle, unless that's our cache (opened from an archive) or read-only.
                                    val dir = File(path).parentFile?.takeIf { it.canWrite() && !it.path.startsWith(context.cacheDir.path) }
                                        ?: File(com.filex.app.core.fs.StorageRoots.internal, "filex/apks").apply { mkdirs() }
                                    val base = "${m.label}_${m.versionName}".replace(Regex("[\\\\/:*?\"<>|]"), "_")
                                    var out = File(dir, "$base.apk"); var i = 1
                                    while (out.exists()) out = File(dir, "$base (${i++}).apk")
                                    val target = out
                                    graph.operations.custom(OpKind.CONVERT, m.label, target.path) {
                                        ApksToApk.convert(b, parts, File(context.cacheDir, "antisplit_${System.nanoTime()}"), target, this)
                                        touched(dir.path)
                                    }
                                    onClose()
                                }) { Text("To APK") }
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = onClose) { Text("Cancel") }
                            Spacer(Modifier.width(4.dp))
                            Button(
                                onClick = {
                                    val parts = b.parts.filter { it in selected }
                                    val r = useRoot && root
                                    graph.operations.custom(OpKind.INSTALL, m.label, null) {
                                        Installer.install(context.applicationContext, b, parts, m.pkg, m.label, r, this)
                                    }
                                    onClose()
                                },
                                enabled = selected.any { it.kind == BundlePart.Kind.BASE },
                            ) { Text(if (m.installedVersion != null) "Update" else "Install") }
                        }
                    }
                }
            }
        }
    }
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
            val status = m.installedVersion?.let { iv ->
                when {
                    m.installedCode == m.versionCode -> "Reinstall ${m.versionName}"
                    (m.installedCode ?: 0) > m.versionCode -> "Downgrade $iv → ${m.versionName}"
                    else -> "Update $iv → ${m.versionName}"
                }
            } ?: "New install · ${m.versionName}"
            Text(
                status + if (b.isBundle) " · bundle" else " · ${Format.size(b.file.length())}",
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

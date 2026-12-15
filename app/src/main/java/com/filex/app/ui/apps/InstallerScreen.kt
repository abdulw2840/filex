package com.filex.app.ui.apps

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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

/** Install .apk / .apks / .apkm / .xapk (choose splits), or merge a bundle into one APK. */
@Composable
fun InstallerScreen(path: String, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    var bundle by remember { mutableStateOf<ApkBundle?>(null) }
    var meta by remember { mutableStateOf<ApkMeta?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Set<BundlePart>>(emptySet()) }
    var root by remember { mutableStateOf(false) }
    var useRoot by remember { mutableStateOf(false) }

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

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = { Text(PathUtils.name(path), maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
            )
        },
    ) { padding ->
        val b = bundle
        val m = meta
        when {
            error != null -> Box(Modifier.padding(padding).fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(error!!, color = MaterialTheme.colorScheme.error)
            }
            b == null || m == null -> Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) { LoadingIndicator() }
            else -> Column(Modifier.padding(padding).fillMaxSize()) {
                Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    val icon = remember(m) { m.icon?.let { runCatching { it.toBitmap(160, 160).asImageBitmap() }.getOrNull() } }
                    if (icon != null) Image(icon, null, Modifier.size(64.dp)) else Icon(Icons.Rounded.Android, null, Modifier.size(64.dp))
                    Spacer(Modifier.width(16.dp))
                    Column {
                        Text(m.label, style = MaterialTheme.typography.titleLarge)
                        Text(m.pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Version ${m.versionName} (${m.versionCode})", style = MaterialTheme.typography.bodySmall)
                        m.installedVersion?.let { iv ->
                            val note = when {
                                m.installedCode == m.versionCode -> "reinstall"
                                (m.installedCode ?: 0) > m.versionCode -> "DOWNGRADE"
                                else -> "update"
                            }
                            Text("Installed: $iv ($note)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                if (b.isBundle) {
                    Text(
                        "Parts — ${selected.size} of ${b.parts.size} selected · ${Format.size(selected.sumOf { it.size })}",
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(horizontal = 20.dp),
                    )
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        items(b.parts, key = { it.entry ?: it.name }) { part ->
                            val locked = part.kind == BundlePart.Kind.BASE
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable(enabled = !locked) { selected = if (part in selected) selected - part else selected + part }
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Checkbox(part in selected, onCheckedChange = null, enabled = !locked, modifier = Modifier.padding(8.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(part.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                                    Text(
                                        "${part.kind.name.lowercase().replace('_', ' ')} · ${Format.size(part.size)}",
                                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    Spacer(Modifier.weight(1f))
                }
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (root) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Install with root")
                                Text("Silent, no confirmation screens", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(useRoot, { useRoot = it })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (b.isBundle) {
                            OutlinedButton(
                                onClick = {
                                    val parts = b.parts.filter { it in selected && it.isApk }
                                    val dir = File(path).parentFile!!
                                    val base = "${m.label}_${m.versionName}".replace(Regex("[\\\\/:*?\"<>|]"), "_")
                                    var out = File(dir, "$base.apk"); var i = 1
                                    while (out.exists()) out = File(dir, "$base (${i++}).apk")
                                    val target = out
                                    graph.operations.custom(OpKind.CONVERT, m.label, target.path) {
                                        ApksToApk.convert(b, parts, File(context.cacheDir, "antisplit_${System.nanoTime()}"), target, this)
                                        touched(dir.path)
                                    }
                                    onClose()
                                },
                                modifier = Modifier.weight(1f),
                            ) { Text("Convert to APK") }
                        }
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
                            modifier = Modifier.weight(1f),
                        ) { Text(if (m.installedVersion != null) "Update" else "Install") }
                    }
                }
            }
        }
    }
}

package com.filex.app.ui.apps

import androidx.compose.animation.animateContentSize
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
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.filex.app.core.apps.Trackers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * One app's trackers: what was found, what's blocked, tick to block. Parts that may break something
 * (notifications, Facebook login, start-up providers) carry a warning and are never ticked for you.
 */
@Composable
fun TrackersDialog(pkg: String, label: String, onDismiss: () -> Unit, onChanged: (String) -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<Trackers.Report?>(null) }
    var canBlock by remember { mutableStateOf(false) }
    var ticked by remember { mutableStateOf<Set<String>>(emptySet()) } // tracker names
    var working by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        val (r, cb) = withContext(Dispatchers.IO) { Trackers.scan(ctx, pkg) to Trackers.canBlock() }
        report = r; canBlock = cb
        val blocked = r.byTracker.filter { (_, h) -> h.any { it.blocked } }.map { it.first }.toSet()
        // Nothing blocked yet: the safe ones come pre-ticked; risky ones never are.
        ticked = blocked.ifEmpty { r.byTracker.filter { (_, h) -> h.all { it.risk == null } }.map { it.first }.toSet() }
    }
    LaunchedEffect(pkg) { load() }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(shape = RoundedCornerShape(28.dp), color = cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth(0.92f).widthIn(max = 480.dp)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Trackers", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(label, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Close") }
                }
                val r = report
                when {
                    r == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
                    r.hits.isEmpty() -> Text(
                        "No known trackers found in this app.", Modifier.fillMaxWidth().padding(vertical = 16.dp),
                        textAlign = TextAlign.Center, color = cs.onSurfaceVariant,
                    )
                    else -> {
                        Text(
                            "${r.trackerCount} tracker${if (r.trackerCount == 1) "" else "s"} in ${r.hits.size} parts · ${r.blockedCount} blocked",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 380.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            items(r.byTracker, key = { it.first }) { (name, hits) ->
                                val risk = hits.firstNotNullOfOrNull { it.risk }
                                val on = name in ticked
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerHighest)
                                        .animateContentSize().padding(start = 4.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (canBlock) Checkbox(on, { ticked = if (on) ticked - name else ticked + name })
                                        else Spacer(Modifier.width(12.dp))
                                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                            Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                                            Text(
                                                "${hits.first().kind.label} · ${hits.size} part${if (hits.size == 1) "" else "s"}" +
                                                    if (hits.any { it.blocked }) " · blocked" else "",
                                                style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                                            )
                                        }
                                        IconButton(onClick = { expanded = if (expanded == name) null else name }) {
                                            Icon(if (expanded == name) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, "Parts")
                                        }
                                    }
                                    if (risk != null) Row(Modifier.padding(start = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Rounded.WarningAmber, null, Modifier.size(16.dp), tint = cs.error)
                                        Spacer(Modifier.width(6.dp))
                                        Text("May break: $risk", style = MaterialTheme.typography.labelSmall, color = cs.error)
                                    }
                                    if (expanded == name) Column(Modifier.padding(start = 12.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        hits.forEach { h ->
                                            Text(
                                                "${h.part.label}${if (h.blocked) " · blocked" else ""}\n${h.cls}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = if (h.risk != null) cs.error else cs.onSurfaceVariant,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        if (!canBlock) Text(
                            "Blocking needs root (or Shizuku started with root). Android doesn't let Shizuku through adb switch off parts of other apps.",
                            style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                        ) else {
                            Text(
                                "Blocking ads can also stop \"watch an ad for a reward\" features. Everything can be undone with Restore.",
                                style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                            )
                            fun act(block: (Trackers.Report) -> String) {
                                working = true
                                scope.launch {
                                    val msg = withContext(Dispatchers.IO) { runCatching { block(r) }.getOrElse { it.message ?: "Failed" } }
                                    load()
                                    working = false
                                    onChanged(msg)
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    enabled = !working && r.blockedCount > 0, modifier = Modifier.weight(1f),
                                    onClick = { act { Trackers.restore(ctx, pkg) } },
                                ) { Text("Restore all", maxLines = 1) }
                                Button(
                                    enabled = !working, modifier = Modifier.weight(1f),
                                    onClick = {
                                        val classes = r.hits.filter { it.tracker in ticked }.mapTo(HashSet()) { it.cls }
                                        act { Trackers.apply(ctx, it, classes) }
                                    },
                                ) { Text(if (working) "Working…" else "Apply", maxLines = 1) }
                            }
                        }
                    }
                }
            }
        }
    }
}

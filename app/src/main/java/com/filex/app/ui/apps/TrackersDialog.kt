package com.filex.app.ui.apps

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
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
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.apps.Trackers
import com.filex.app.ui.common.OptionGrid
import com.filex.app.ui.common.sheetSides
import com.filex.app.ui.theme.Unfold
import com.filex.app.ui.theme.motionSpatial
import com.filex.app.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Level(val label: String) { OFF("None"), SAFE("Safe ones"), ALL("All") }

/**
 * One app's trackers: how many are stopped, one choice for all of them (none, the safe ones, all), and below it a switch
 * for each, sorted by what they do. What may break something (notifications, logins, start-up) always says so.
 */
@Composable
fun TrackersDialog(pkg: String, label: String, onDismiss: () -> Unit, onChanged: (String) -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<Trackers.Report?>(null) }
    var canBlock by remember { mutableStateOf(false) }
    // Class names of the parts to block, and the ones that are blocked now.
    var want by remember { mutableStateOf<Set<String>>(emptySet()) }
    var current by remember { mutableStateOf<Set<String>>(emptySet()) }
    var working by remember { mutableStateOf(false) }
    var open by remember { mutableStateOf<String?>(null) }
    // What the last Apply did, shown in here (a message behind the sheet couldn't be seen).
    var result by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    suspend fun load() {
        val (r, cb) = withContext(Dispatchers.IO) { Trackers.scan(ctx, pkg) to Trackers.canBlock() }
        report = r; canBlock = cb
        current = r.hits.filter { it.blocked }.mapTo(HashSet()) { it.cls }
        // Nothing blocked yet: the safe ones are suggested; risky ones never are.
        want = current.ifEmpty { if (cb) r.hits.filter { it.risk == null }.mapTo(HashSet()) { it.cls } else emptySet() }
    }
    LaunchedEffect(pkg) { load() }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = cs.surfaceContainerLow) {
        Column(Modifier.sheetSides().padding(horizontal = 20.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            val r = report
            if (r == null) {
                Box(Modifier.fillMaxWidth().height(180.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
            } else {
                val stopped = r.byTracker.count { (_, h) -> h.any { it.cls in want } }
                Hero(label, stopped, r.trackerCount, applied = want == current)
                if (r.hits.isNotEmpty()) {
                    val all = r.hits.mapTo(HashSet()) { it.cls }
                    val safe = r.hits.filter { it.risk == null }.mapTo(HashSet()) { it.cls }
                    if (canBlock) {
                        val level = when (want) { emptySet<String>() -> Level.OFF; all -> Level.ALL; safe -> Level.SAFE; else -> null }
                        OptionGrid<Level?>(Level.entries.map { it to it.label }, level, columns = 3) { l ->
                            result = null
                            want = when (l) { Level.ALL -> all; Level.SAFE -> safe; else -> emptySet() }
                        }
                        val risks = r.hits.filter { it.cls in want }.mapNotNull { it.risk }.distinct()
                        if (risks.isNotEmpty()) Warning(risks.joinToString("\n"))
                    } else Text(
                        "Blocking needs root, or Shizuku started with root. Started through adb, Shizuku isn't allowed to switch off parts of other apps.",
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    )
                    LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        r.byTracker.groupBy { it.second.first().kind }.toSortedMap().forEach { (kind, list) ->
                            item(key = "kind:" + kind.name) {
                                Text(kind.label, style = MaterialTheme.typography.labelLarge, color = cs.primary, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
                            }
                            items(list, key = { it.first }) { (name, hits) ->
                                TrackerCard(
                                    name, hits, want, canBlock && !working, open == name, { open = if (open == name) null else name },
                                ) { parts, on -> result = null; want = if (on) want + parts else want - parts.toSet() }
                            }
                        }
                    }
                    result?.let { (ok, msg) -> Text(msg, style = MaterialTheme.typography.labelLarge, color = if (ok) cs.primary else cs.error) }
                    if (canBlock) Button(
                        enabled = !working && want != current, modifier = Modifier.fillMaxWidth().height(52.dp),
                        onClick = {
                            working = true
                            val block = want
                            // Goes on when the sheet is closed meanwhile, so the app list hears about it.
                            scope.launch(kotlinx.coroutines.NonCancellable) {
                                val msg = withContext(Dispatchers.IO) {
                                    runCatching { if (block.isEmpty()) Trackers.restore(ctx, pkg) else Trackers.apply(ctx, r, block) }.getOrElse { it.message ?: "That didn't work" }
                                }
                                val ok = msg.startsWith("Blocked") || msg == "Trackers unblocked"
                                load()
                                // Nothing was changed: what was chosen stays, to try it again.
                                if (!ok) want = block else if (block.isEmpty()) want = emptySet()
                                working = false
                                result = ok to msg
                                onChanged(msg)
                            }
                        },
                    ) {
                        Text(
                            when {
                                working -> "Working…"
                                want == current -> "Nothing to change"
                                stopped == 0 -> "Unblock all"
                                else -> "Block ${Format.count(stopped, "tracker")}"
                            }, maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** How many are stopped, as a ring that fills up; before Apply it says what is only chosen so far. */
@Composable
private fun Hero(app: String, stopped: Int, total: Int, applied: Boolean) {
    val cs = MaterialTheme.colorScheme
    val part by animateFloatAsState(if (total == 0) 1f else stopped.toFloat() / total, motionSpatial(), label = "part")
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(72.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { part.coerceIn(0f, 1f) }, modifier = Modifier.size(72.dp), strokeWidth = 7.dp,
                color = cs.primary, trackColor = cs.surfaceContainerHighest, strokeCap = StrokeCap.Round,
            )
            if (total == 0) Icon(Icons.Rounded.VerifiedUser, null, tint = cs.primary)
            else Text("$stopped/$total", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        Spacer(Modifier.width(18.dp))
        Column(Modifier.weight(1f)) {
            Text(
                when { total == 0 -> "No known trackers"; !applied -> "$stopped of $total chosen"; stopped == 0 -> "${Format.count(total, "tracker")} free to run"; stopped == total -> "All trackers stopped"; else -> "$stopped of $total stopped" },
                style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
            )
            Text(if (applied) app else "$app · not applied yet", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun Warning(text: String) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(cs.errorContainer).padding(14.dp)) {
        Icon(Icons.Rounded.WarningAmber, null, Modifier.size(20.dp), tint = cs.onErrorContainer)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodySmall, color = cs.onErrorContainer)
    }
}

@Composable
private fun TrackerCard(
    name: String, hits: List<Trackers.Hit>, want: Set<String>, enabled: Boolean, open: Boolean, onOpen: () -> Unit, onSet: (List<String>, Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val safe = hits.filter { it.risk == null }
    val risky = hits.filter { it.risk != null }
    // The switch is for the safe parts; a tracker made only of risky ones is switched as a whole.
    val main = safe.ifEmpty { risky }.map { it.cls }
    val turn by animateFloatAsState(if (open) 180f else 0f, motionSpatial(), label = "turn")
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(cs.surfaceContainerHigh)) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        Format.count(hits.size, "part") + if (hits.any { it.blocked }) " · blocked now" else "",
                        style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant,
                    )
                    Icon(Icons.Rounded.ExpandMore, if (open) "Hide the parts" else "Show the parts", Modifier.size(18.dp).graphicsLayer { rotationZ = turn }, tint = cs.onSurfaceVariant)
                }
                if (safe.isEmpty()) Text("May break: ${risky.first().risk}", style = MaterialTheme.typography.labelSmall, color = cs.error)
            }
            Spacer(Modifier.width(10.dp))
            Switch(main.all { it in want }, { onSet(main, it) }, enabled = enabled)
        }
        // The risky parts of a tracker that's otherwise safe have a switch of their own.
        if (safe.isNotEmpty()) risky.forEach { h ->
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Also ${h.cls.substringAfterLast('.')}", style = MaterialTheme.typography.labelLarge)
                    Text("May break: ${h.risk}", style = MaterialTheme.typography.labelSmall, color = cs.error)
                }
                Spacer(Modifier.width(10.dp))
                Switch(h.cls in want, { onSet(listOf(h.cls), it) }, enabled = enabled)
            }
        }
        Unfold(open) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                hits.forEach { h ->
                    Text("${h.part.label}${if (h.blocked) " · blocked" else ""}\n${h.cls}", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                }
            }
        }
    }
}

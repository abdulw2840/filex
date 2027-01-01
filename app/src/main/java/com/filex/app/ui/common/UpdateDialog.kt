package com.filex.app.ui.common

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.filex.app.BuildConfig
import com.filex.app.R
import com.filex.app.core.ops.TaskState
import com.filex.app.core.ops.TaskStatus
import com.filex.app.core.update.UpdateInstall
import com.filex.app.core.update.Updates
import com.filex.app.util.Format
import com.filex.app.util.Intents
import kotlinx.coroutines.flow.MutableStateFlow

/** Lets the side menu and Settings open the update dialog. */
object UpdateUi {
    val open = MutableStateFlow(false)
}

/**
 * Pops up once per new version (after "Later" it stays in the side menu and Settings instead), and whenever the
 * side menu or Settings asks for it. Never while the first-run "You're all set" prompt is still waiting.
 * The update is downloaded and installed right here, with its progress; hidden, it goes on in the background.
 */
@Composable
fun UpdatePrompt() {
    val ctx = LocalContext.current
    val release by Updates.available.collectAsState()
    val asked by UpdateUi.open.collectAsState()
    var closed by remember { mutableStateOf(false) }
    val r = release
    if (r == null) {
        LaunchedEffect(asked) { if (asked) UpdateUi.open.value = false }
        return
    }
    // Answered either way: it doesn't pop up again for this version.
    fun answered() { Updates.postpone(ctx, r.version); UpdateUi.open.value = false; closed = true }
    val auto = !closed && SetupDone.shown(ctx) && Updates.postponed(ctx) != r.version
    if (!asked && !auto) return
    UpdateDialog(
        r,
        onUpdate = {
            UpdateInstall.start(ctx, r)
            // It stays open for the progress, and doesn't come up by itself for this version again.
            Updates.postpone(ctx, r.version); closed = true; UpdateUi.open.value = true
        },
        onLater = ::answered,
    )
}

/** The task that's updating filex, or the last one that did; null = none yet. */
@Composable
private fun updateTask(): TaskState? {
    val ops = (LocalContext.current.applicationContext as com.filex.app.FilexApp).graph.operations
    val id by UpdateInstall.task.collectAsState()
    val tasks by ops.tasks.collectAsState()
    return tasks.firstOrNull { it.id == id }
}

/** "Downloading · 42%" while filex is being updated, else null. */
@Composable
fun updateProgress(): String? {
    val t = updateTask()?.takeIf { it.isActive } ?: return null
    return if (t.loading) stringResource(R.string.update_downloading, ((t.progress ?: 0f) * 100).toInt()) else t.currentName.ifEmpty { stringResource(R.string.update_installing) }
}

private val TaskState.loading get() = totalBytes == 0L || doneBytes < totalBytes

@Composable
private fun UpdateDialog(r: Updates.Release, onUpdate: () -> Unit, onLater: () -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val lines = remember(r.notes) { Updates.noteLines(r.notes) }
    val task = updateTask()
    val running = task?.takeIf { it.isActive }
    val failed = (task?.status as? TaskStatus.Failed)?.message
    val canForce by UpdateInstall.canForce.collectAsState()
    AlertDialog(
        onDismissRequest = onLater,
        icon = { Icon(Icons.Rounded.SystemUpdate, null) },
        title = { Text(stringResource(if (running != null) R.string.update_running_title else R.string.update_title, r.version)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (running != null) Progress(running)
                else if (failed != null) Text(stringResource(R.string.update_failed, failed), style = MaterialTheme.typography.bodyMedium, color = cs.error)
                if (running == null) Text(
                    if (r.apkSize > 0) stringResource(R.string.update_you_have_size, BuildConfig.VERSION_NAME, Format.size(r.apkSize))
                    else stringResource(R.string.update_you_have, BuildConfig.VERSION_NAME),
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                )
                if (lines.isNotEmpty()) Column(
                    Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerHighest)
                        .verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    lines.forEachIndexed { i, l ->
                        when (l.kind) {
                            Updates.NoteLine.Kind.HEADING -> Text(
                                l.text, style = MaterialTheme.typography.titleSmall, color = cs.primary,
                                modifier = Modifier.padding(top = if (i == 0) 0.dp else 8.dp),
                            )
                            // Wrapped lines stay under the text, not under the bullet.
                            Updates.NoteLine.Kind.BULLET -> androidx.compose.foundation.layout.Row {
                                Text("•", style = MaterialTheme.typography.bodySmall, color = cs.primary, modifier = Modifier.width(14.dp))
                                Text(l.text, style = MaterialTheme.typography.bodySmall, color = cs.onSurface, modifier = Modifier.weight(1f))
                            }
                            Updates.NoteLine.Kind.TEXT -> Text(l.text, style = MaterialTheme.typography.bodySmall, color = cs.onSurface)
                        }
                    }
                }
                TextButton(onClick = {
                    Intents.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(r.page)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) { Text(stringResource(R.string.update_release_page)) }
            }
        },
        confirmButton = {
            when {
                running != null && canForce -> Button(onClick = UpdateInstall::now) { Text(stringResource(R.string.update_now)) }
                running != null -> TextButton(onClick = onLater) { Text(stringResource(R.string.update_hide)) }
                else -> Button(onClick = {
                    if (r.apkUrl != null) onUpdate()
                    else { Intents.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(r.page)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); onLater() }
                }) { Text(stringResource(if (failed != null) R.string.update_again else R.string.update_start)) }
            }
        },
        dismissButton = {
            // Once it's being installed there's no way back.
            if (running == null) TextButton(onClick = onLater) { Text(stringResource(R.string.update_later)) }
            else if (running.loading || canForce) TextButton(onClick = {
                (ctx.applicationContext as com.filex.app.FilexApp).graph.operations.cancel(running.id)
            }) { Text(stringResource(R.string.update_cancel)) }
        },
    )
}

/** How far it is: a bar with what's there of it while downloading, then what it's doing or waiting for. */
@Composable
private fun Progress(t: TaskState) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        val p = t.progress
        if (t.loading && p != null) androidx.compose.material3.LinearWavyProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
        else androidx.compose.material3.LinearWavyProgressIndicator(Modifier.fillMaxWidth())
        if (t.loading) androidx.compose.foundation.layout.Row {
            Text(
                "${Format.size(t.doneBytes)} / ${Format.size(t.totalBytes)}" + if (t.speedText.isEmpty()) "" else " · ${t.speedText}",
                style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f),
            )
            Text("${((p ?: 0f) * 100).toInt()}%", style = MaterialTheme.typography.labelLarge, color = cs.primary)
        }
        if (t.currentName.isNotEmpty()) Text(t.currentName, style = MaterialTheme.typography.bodyMedium)
        else Text(stringResource(R.string.update_hint), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
}

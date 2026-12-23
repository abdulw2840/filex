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
 * [onDownload] hands the APK link to the filex downloader.
 */
@Composable
fun UpdatePrompt(onDownload: (String) -> Unit) {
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
    UpdateDialog(r, onDownload = { url -> answered(); onDownload(url) }, onLater = ::answered)
}

@Composable
private fun UpdateDialog(r: Updates.Release, onDownload: (String) -> Unit, onLater: () -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val lines = remember(r.notes) { Updates.noteLines(r.notes) }
    AlertDialog(
        onDismissRequest = onLater,
        icon = { Icon(Icons.Rounded.SystemUpdate, null) },
        title = { Text(stringResource(R.string.update_title, r.version)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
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
            Button(onClick = {
                val apk = r.apkUrl
                if (apk != null) onDownload(apk)
                else { Intents.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(r.page)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); onLater() }
            }) { Text(stringResource(R.string.update_download)) }
        },
        dismissButton = { TextButton(onClick = onLater) { Text(stringResource(R.string.update_later)) } },
    )
}

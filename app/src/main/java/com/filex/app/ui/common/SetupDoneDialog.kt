package com.filex.app.ui.common

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Celebration
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.R
import com.filex.app.core.update.Updates
import com.filex.app.util.Intents
import com.filex.app.util.Links
import kotlinx.coroutines.launch

/** The one prompt after the welcome tour: update reminders (on or off) and the Telegram channel. */
object SetupDone {
    private fun prefs(c: Context) = c.getSharedPreferences("onboarding", Context.MODE_PRIVATE)
    fun shown(c: Context) = prefs(c).getBoolean("setupDoneShown", false)
    fun markShown(c: Context) = prefs(c).edit().putBoolean("setupDoneShown", true).apply()
    /** Saw the older "join the channel" prompt: this one then introduces update reminders. */
    fun returning(c: Context) = prefs(c).getBoolean("joinShown", false)
}

/**
 * Shown once, after the welcome tour and permissions are done. People who already use filex see it once too,
 * as the introduction to update reminders. Any way of closing it keeps the switch as it is.
 */
@Composable
fun SetupDoneDialog() {
    val ctx = LocalContext.current
    var show by remember { mutableStateOf(!SetupDone.shown(ctx)) }
    if (!show) return
    val returning = remember { SetupDone.returning(ctx) }
    var reminders by remember { mutableStateOf(Updates.autoCheck(ctx)) }
    fun close() {
        Updates.setAutoCheck(ctx, reminders)
        Updates.markChoiceShown(ctx)
        SetupDone.markShown(ctx)
        show = false
        if (reminders) {
            val app = ctx.applicationContext
            (app as FilexApp).graph.appScope.launch { Updates.checkIfDue(app) }
        }
    }
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = ::close,
        icon = { Icon(if (returning) Icons.Rounded.NotificationsActive else Icons.Rounded.Celebration, null) },
        title = { Text(stringResource(if (returning) R.string.setup_title_returning else R.string.setup_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    stringResource(if (returning) R.string.setup_intro_returning else R.string.setup_intro),
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                )
                SetupRow(Icons.Rounded.NotificationsActive, stringResource(R.string.setup_reminders), stringResource(R.string.setup_reminders_text)) {
                    Switch(reminders, { reminders = it })
                }
                SetupRow(Icons.AutoMirrored.Rounded.Send, stringResource(R.string.setup_channel), stringResource(R.string.setup_channel_text)) {
                    FilledTonalButton(onClick = {
                        close()
                        Intents.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(Links.TELEGRAM)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text(stringResource(R.string.setup_join), maxLines = 1) }
                }
                Text(stringResource(R.string.setup_change_later), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            }
        },
        confirmButton = { Button(onClick = ::close) { Text(stringResource(if (returning) R.string.setup_done else R.string.setup_start)) } },
    )
}

@Composable
private fun SetupRow(icon: ImageVector, title: String, text: String, action: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(cs.secondaryContainer), contentAlignment = Alignment.Center) {
                    Icon(icon, null, Modifier.size(20.dp), tint = cs.onSecondaryContainer)
                }
                Spacer(Modifier.width(10.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                action()
            }
            Text(text, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}

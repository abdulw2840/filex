package com.filex.app.ui.common

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.filex.app.util.Intents
import com.filex.app.util.Links

/**
 * Shown once, after the welcome tour and permissions are done: invites people to the updates channel.
 * Either button closes it for good.
 */
@Composable
fun JoinChannelDialog() {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("onboarding", Context.MODE_PRIVATE) }
    var show by remember { mutableStateOf(!prefs.getBoolean("joinShown", false)) }
    if (!show) return
    fun close() { prefs.edit().putBoolean("joinShown", true).apply(); show = false }
    AlertDialog(
        onDismissRequest = { close() },
        title = { Text("Stay in the loop") },
        text = { Text("Join the filex channel on Telegram for new versions, tips and support.") },
        confirmButton = {
            TextButton(onClick = {
                close()
                Intents.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse(Links.TELEGRAM)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text("Join the channel") }
        },
        dismissButton = { TextButton(onClick = { close() }) { Text("Maybe later") } },
    )
}

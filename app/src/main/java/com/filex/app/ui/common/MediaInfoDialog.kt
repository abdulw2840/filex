package com.filex.app.ui.common

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material3.*
import com.filex.app.ui.common.AlertDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.filex.app.core.media.MediaInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** "ⓘ" details of a picture, video or any file: size, resolution, camera/EXIF, location. */
@Composable
fun MediaInfoDialog(path: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var sections by remember { mutableStateOf<List<MediaInfo.Section>?>(null) }
    var loc by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    LaunchedEffect(path) {
        // A new file: don't keep showing the previous file's details while this one loads.
        sections = null; loc = null
        sections = withContext(Dispatchers.IO) { MediaInfo.details(path) }
        loc = withContext(Dispatchers.IO) { MediaInfo.location(path) }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Info, null) },
        title = { Text("Details") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                val list = sections
                if (list == null) com.filex.app.ui.common.BusyIndicator(Modifier.fillMaxWidth())
                else list.forEach { s -> InfoSection(s) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
        dismissButton = {
            loc?.let { (la, lo) ->
                TextButton(onClick = {
                    com.filex.app.util.Intents.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("geo:$la,$lo?q=$la,$lo")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }) { Icon(Icons.Rounded.Map, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("Map") }
            }
        },
    )
}

/** One titled block of label/value rows (also used inside Properties). */
@Composable
fun InfoSection(s: MediaInfo.Section) {
    val cs = MaterialTheme.colorScheme
    Text(s.title, style = MaterialTheme.typography.labelLarge, color = cs.primary, modifier = Modifier.padding(top = 8.dp, bottom = 2.dp))
    s.rows.forEach { (k, v) ->
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
            Text(k, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, modifier = Modifier.width(96.dp))
            SelectionContainer(Modifier.weight(1f)) { Text(v, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

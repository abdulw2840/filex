package com.filex.app.ui.common

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Map
import androidx.compose.material3.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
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
    InfoSheet(onDismiss) {
        Text("Details", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        val list = sections
        if (list == null) BusyIndicator(Modifier.fillMaxWidth()) else list.forEach { s -> InfoSection(s) }
        loc?.let { (la, lo) ->
            FilledTonalButton(onClick = {
                com.filex.app.util.Intents.start(ctx, Intent(Intent.ACTION_VIEW, Uri.parse("geo:$la,$lo?q=$la,$lo")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Icon(Icons.Rounded.Map, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Show on the map") }
        }
    }
}

/** What a file says about itself under one title (also in the properties). */
@Composable
fun InfoSection(s: MediaInfo.Section) {
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(s.title, style = MaterialTheme.typography.labelLarge, color = cs.primary, modifier = Modifier.padding(start = 4.dp))
        com.filex.app.ui.common.Surface(shape = RoundedCornerShape(20.dp), color = fieldColor(), modifier = Modifier.fillMaxWidth()) {
            SelectionContainer {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    s.rows.forEach { (k, v) ->
                        Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                            Text(k, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, modifier = Modifier.width(104.dp).padding(end = 8.dp))
                            Text(v, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    }
}

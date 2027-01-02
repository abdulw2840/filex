package com.filex.app.ui.viewer

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.filex.app.ui.common.scrolls
import com.filex.app.ui.common.wallpaper
import android.content.ComponentName
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Speed
import com.filex.app.ui.common.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import com.filex.app.ui.common.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.media.PlaybackService
import com.filex.app.util.Intents
import kotlinx.coroutines.delay
import java.io.File

/**
 * Music player UI. Playback runs in [PlaybackService] (keeps playing in the background, with a
 * notification and lock-screen controls); this screen is only a remote control for it.
 * No paths = attach to whatever is already playing (opened from the notification). So does a page that comes back from
 * under another one: the music went on without it. If the player was shut down meanwhile, its list is ready but silent.
 */
@Composable
fun MusicPlayerScreen(page: com.filex.app.ui.Screen.Music, onClose: () -> Unit) {
    val paths = page.paths
    val context = LocalContext.current
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var failed by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val future = MediaController.Builder(context, token).buildAsync()
        var gone = false
        future.addListener({
            // Left before the player was ready: it's released already.
            if (gone) return@addListener
            runCatching { future.get() }
                .onSuccess { c ->
                    controller = c
                    if (paths.isNotEmpty() && (!page.done || c.mediaItemCount == 0)) {
                        val same = c.mediaItemCount == paths.size &&
                            (0 until c.mediaItemCount).all { c.getMediaItemAt(it).mediaId == paths[it] }
                        val idx = page.index.coerceIn(0, paths.size - 1)
                        if (!same) {
                            c.setMediaItems(paths.map(::mediaItem), idx, 0L)
                            c.prepare()
                        } else if (c.currentMediaItemIndex != idx) {
                            c.seekTo(idx, 0L)
                        }
                        if (c.playbackState == Player.STATE_IDLE) c.prepare()
                        if (!page.done) c.play()
                        page.done = true
                    }
                }
                .onFailure { failed = it.message ?: "Couldn't start the player" }
        }, ContextCompat.getMainExecutor(context))
        onDispose { gone = true; MediaController.releaseFuture(future); controller = null }
    }
    BackHandler(onBack = onClose)

    val cs = MaterialTheme.colorScheme
    val c = controller
    if (c == null) {
        Box(Modifier.fillMaxSize().background(cs.surface).wallpaper(), contentAlignment = Alignment.Center) {
            if (failed != null) Text(failed!!, color = cs.error, modifier = Modifier.padding(24.dp))
            else androidx.compose.material3.LoadingIndicator()
        }
        return
    }
    // Once only: "Stop and close" also empties the list, which closes this page too, and a second time would take the one below it.
    val close by androidx.compose.runtime.rememberUpdatedState(onClose)
    val once = remember { var closed = false; { if (!closed) { closed = true; close() } } }
    PlayerContent(c, once)
}

private fun mediaItem(path: String) = MediaItem.Builder()
    .setUri(Uri.fromFile(File(path)))
    .setMediaId(path)
    // displayTitle (not title) so the file's own tags still win once they're read.
    .setMediaMetadata(MediaMetadata.Builder().setDisplayTitle(PathUtils.name(path).substringBeforeLast('.')).build())
    .build()

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlayerContent(c: MediaController, onClose: () -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    // Re-read player state on every event.
    var tick by remember { mutableIntStateOf(0) }
    DisposableEffect(c) {
        val l = object : Player.Listener { override fun onEvents(player: Player, events: Player.Events) { tick++ } }
        c.addListener(l)
        onDispose { c.removeListener(l) }
    }
    var position by remember { mutableLongStateOf(c.currentPosition) }
    LaunchedEffect(c) { while (true) { position = c.currentPosition; delay(250) } }

    @Suppress("UNUSED_EXPRESSION") tick
    val meta = c.mediaMetadata
    val playing = c.isPlaying
    val duration = c.duration.takeIf { it > 0 } ?: 0L
    val count = c.mediaItemCount
    val index = c.currentMediaItemIndex
    val path = c.currentMediaItem?.mediaId
    val title = (meta.title ?: meta.displayTitle ?: path?.let(PathUtils::name) ?: "Nothing playing").toString()
    val subtitle = listOfNotNull(meta.artist ?: meta.albumArtist, meta.albumTitle).joinToString(" • ")

    val sleepAt by PlaybackService.sleepAt.collectAsState()
    val stopAfterTrack by PlaybackService.stopAfterTrack.collectAsState()
    var showQueue by remember { mutableStateOf(false) }
    var showSleep by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var speedMenu by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(count) { if (count == 0) onClose() }

    Column(Modifier.fillMaxSize().background(cs.surface).wallpaper().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back (keeps playing)") }
            Column(Modifier.weight(1f)) {
                Text("Now playing", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (count > 1) Text("${index + 1} of $count", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
            }
            com.filex.app.ui.common.MediaToolButton(path)
            com.filex.app.ui.common.LocateButton(path)
            // Sleep timer lives in the chip under the controls (it shows the time left), so the title has room here.
            IconButton(onClick = { showQueue = true }) { Icon(Icons.AutoMirrored.Rounded.QueueMusic, "Queue") }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (path != null) DropdownMenuItem(
                        text = { Text("Share") }, leadingIcon = { Icon(Icons.Rounded.Share, null) },
                        onClick = { menu = false; runCatching { Intents.share(context, listOf(path)) } },
                    )
                    DropdownMenuItem(
                        text = { Text("Equalizer") }, leadingIcon = { Icon(Icons.Rounded.Equalizer, null) },
                        onClick = {
                            menu = false
                            val i = android.content.Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
                                .putExtra(android.media.audiofx.AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
                                .putExtra(android.media.audiofx.AudioEffect.EXTRA_CONTENT_TYPE, android.media.audiofx.AudioEffect.CONTENT_TYPE_MUSIC)
                            runCatching { context.startActivity(i) }.onFailure {
                                android.widget.Toast.makeText(context, "No equalizer app on this phone", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                    HorizontalDivider()
                    DropdownMenuItem(
                        text = { Text("Stop and close") }, leadingIcon = { Icon(Icons.Rounded.Close, null) },
                        onClick = { menu = false; PlaybackService.sleepAt.value = null; PlaybackService.stopAfterTrack.value = false; c.stop(); c.clearMediaItems(); onClose() },
                    )
                }
            }
        }

        // Decoded off the main thread and scaled to ~1000 px: embedded covers can be 3000 px (36 MB), which
        // stuttered every song change.
        val artState = androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, meta.artworkData, meta.artworkUri) {
            value = meta.artworkData?.let { d ->
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    runCatching {
                        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(d, 0, d.size, o)
                        var sample = 1
                        while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= 1000) sample *= 2
                        BitmapFactory.decodeByteArray(d, 0, d.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
                    }.getOrNull()
                }
            }
        }
        val art = artState.value
        // As large as there's room for: on a short screen the height decides.
        val cover: @Composable (Modifier) -> Unit = { m ->
            androidx.compose.foundation.layout.BoxWithConstraints(m, contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(minOf(maxWidth, maxHeight, 360.dp)).clip(RoundedCornerShape(32.dp)).background(cs.tertiaryContainer),
                    contentAlignment = Alignment.Center,
                ) {
                    if (art != null) Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    else Icon(Icons.Rounded.MusicNote, null, Modifier.fillMaxSize(0.34f), tint = cs.onTertiaryContainer)
                }
            }
        }
        val controls: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            Column(Modifier.fillMaxWidth().padding(top = 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, modifier = Modifier.basicMarquee(),
                )
                Text(
                    subtitle.ifEmpty { path?.let { PathUtils.parent(it)?.let(PathUtils::name) } ?: "" },
                    style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
                )
            }

            Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                val frac = if (duration > 0) (position.toFloat() / duration).coerceIn(0f, 1f) else 0f
                Slider(
                    value = if (dragging) dragValue else frac,
                    onValueChange = { dragging = true; dragValue = it },
                    onValueChangeFinished = {
                        if (duration > 0) c.seekTo((dragValue * duration).toLong())
                        position = (dragValue * duration).toLong()
                        dragging = false
                    },
                    enabled = duration > 0,
                )
                Row(Modifier.fillMaxWidth()) {
                    Text(time(if (dragging) (dragValue * duration).toLong() else position), style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text(if (duration > 0) time(duration) else "--:--", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                }
            }

            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { c.shuffleModeEnabled = !c.shuffleModeEnabled }) {
                    Icon(Icons.Rounded.Shuffle, if (c.shuffleModeEnabled) "Shuffle on" else "Shuffle off", tint = if (c.shuffleModeEnabled) cs.primary else cs.onSurfaceVariant)
                }
                IconButton(onClick = { c.seekToPrevious() }, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Rounded.SkipPrevious, "Previous", Modifier.size(36.dp))
                }
                FilledIconButton(
                    onClick = { if (playing) c.pause() else { if (c.playbackState == Player.STATE_ENDED) c.seekTo(0); if (c.playbackState == Player.STATE_IDLE) c.prepare(); c.play() } },
                    modifier = Modifier.size(80.dp),
                    shape = if (playing) RoundedCornerShape(24.dp) else CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = cs.primaryContainer, contentColor = cs.onPrimaryContainer),
                ) {
                    Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play", Modifier.size(40.dp))
                }
                IconButton(onClick = { c.seekToNext() }, enabled = c.hasNextMediaItem() || duration > 0, modifier = Modifier.size(56.dp)) {
                    Icon(Icons.Rounded.SkipNext, "Next", Modifier.size(36.dp))
                }
                IconButton(onClick = {
                    c.repeatMode = when (c.repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                }) {
                    Icon(
                        if (c.repeatMode == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        when (c.repeatMode) { Player.REPEAT_MODE_ONE -> "Repeats this track"; Player.REPEAT_MODE_ALL -> "Repeats the queue"; else -> "Repeat off" },
                        tint = if (c.repeatMode != Player.REPEAT_MODE_OFF) cs.primary else cs.onSurfaceVariant,
                    )
                }
            }

            // Wraps to a second line on narrow (320-360 dp) screens instead of clipping the chips.
            androidx.compose.foundation.layout.FlowRow(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalArrangement = Arrangement.Center,
            ) {
                IconButton(onClick = { c.seekTo((c.currentPosition - 10_000).coerceAtLeast(0)) }) { Icon(Icons.Rounded.Replay10, "Back 10 seconds") }
                Box {
                    AssistChip(
                        onClick = { speedMenu = true },
                        label = { Text(speedLabel(c.playbackParameters.speed)) },
                        leadingIcon = { Icon(Icons.Rounded.Speed, null, Modifier.size(AssistChipDefaults.IconSize)) },
                    )
                    DropdownMenu(expanded = speedMenu, onDismissRequest = { speedMenu = false }) {
                        listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f).forEach { s ->
                            DropdownMenuItem(text = { Text(speedLabel(s)) }, onClick = { speedMenu = false; c.setPlaybackSpeed(s) })
                        }
                    }
                }
                AssistChip(
                    onClick = { showSleep = true },
                    label = {
                        Text(
                            when {
                                stopAfterTrack -> "End of track"
                                sleepAt != null -> time(((sleepAt ?: 0L) - System.currentTimeMillis()).coerceAtLeast(0) + position * 0)
                                else -> "Sleep"
                            }
                        )
                    },
                    leadingIcon = { Icon(Icons.Rounded.Bedtime, null, Modifier.size(AssistChipDefaults.IconSize)) },
                )
                IconButton(onClick = { c.seekTo(c.currentPosition + 10_000) }) { Icon(Icons.Rounded.Forward10, "Forward 10 seconds") }
            }
        }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 28.dp)) {
            if (maxWidth > maxHeight) Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                cover(Modifier.weight(0.8f).fillMaxHeight().padding(vertical = 12.dp))
                Column(Modifier.weight(1.2f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) { controls() }
            } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
                cover(Modifier.weight(1f, fill = false).fillMaxWidth())
                controls()
            }
        }
    }

    if (showQueue) QueueDialog(c, tick, onDismiss = { showQueue = false })
    if (showSleep) SleepDialog(sleepAt, stopAfterTrack, onDismiss = { showSleep = false })
}

@Composable
private fun QueueDialog(c: MediaController, tick: Int, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    @Suppress("UNUSED_EXPRESSION") tick
    val current = c.currentMediaItemIndex
    val items = (0 until c.mediaItemCount).map { c.getMediaItemAt(it) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (current - 2).coerceAtLeast(0))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Queue · ${items.size}") },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp), state = list) {
                itemsIndexed(items, key = { i, it -> "$i:${it.mediaId}" }) { i, item ->
                    val now = i == current
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                            .background(if (now) cs.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable { c.seekTo(i, 0L); c.play() }
                            .padding(start = 12.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${i + 1}", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant, modifier = Modifier.widthIn(min = 28.dp))
                        Text(
                            (item.mediaMetadata.title ?: item.mediaMetadata.displayTitle ?: PathUtils.name(item.mediaId)).toString(),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (now) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                        if (!now) IconButton(onClick = { c.removeMediaItem(i) }) { Icon(Icons.Rounded.Close, "Remove from queue", Modifier.size(18.dp)) }
                        else Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.MusicNote, null, Modifier.size(18.dp), tint = cs.primary) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun SleepDialog(sleepAt: Long?, stopAfterTrack: Boolean, onDismiss: () -> Unit) {
    val options = listOf(0, 5, 15, 30, 45, 60, 90, -1)
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.Bedtime, null) },
        title = { Text("Sleep timer") },
        text = {
            Column(Modifier.scrolls()) {
                if (sleepAt != null) Text(
                    "Pauses in ${time((sleepAt - System.currentTimeMillis()).coerceAtLeast(0))}",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                options.forEach { m ->
                    val selected = when (m) {
                        0 -> sleepAt == null && !stopAfterTrack
                        -1 -> stopAfterTrack
                        else -> false
                    }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable {
                            when (m) {
                                0 -> { PlaybackService.sleepAt.value = null; PlaybackService.stopAfterTrack.value = false }
                                -1 -> { PlaybackService.sleepAt.value = null; PlaybackService.stopAfterTrack.value = true }
                                else -> { PlaybackService.stopAfterTrack.value = false; PlaybackService.sleepAt.value = System.currentTimeMillis() + m * 60_000L }
                            }
                            onDismiss()
                        },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(12.dp))
                        Text(when (m) { 0 -> "Off"; -1 -> "End of current track"; else -> "$m minutes" })
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

private fun speedLabel(s: Float) = (if (s % 1f == 0f) "%.1f×" else "%s×").format(if (s % 1f == 0f) s else s.toString().trimEnd('0'))

private fun time(ms: Long): String {
    val t = ms / 1000
    val h = t / 3600; val m = (t % 3600) / 60; val s = t % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

package com.filex.app.ui.viewer

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.ui.graphics.vector.ImageVector
import com.filex.app.ui.common.OptionGrid
import com.filex.app.ui.common.Surface
import com.filex.app.ui.common.TaskSheet
import com.filex.app.ui.common.TopAppBar
import com.filex.app.ui.common.Tray
import com.filex.app.ui.common.TrayItem
import com.filex.app.ui.common.TrayTone
import com.filex.app.ui.common.fieldColor
import com.filex.app.ui.common.joinedShape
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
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
import com.filex.app.ui.common.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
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
import com.filex.app.ui.theme.motionFastSpatial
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
    var showSpeed by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }

    LaunchedEffect(count) { if (count == 0) onClose() }

    Column(Modifier.fillMaxSize().background(cs.surface).wallpaper().navigationBarsPadding()) {
        TopAppBar(
            navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back (keeps playing)") } },
            title = {
                Column {
                    Text("Now playing", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (count > 1) Text("${index + 1} of $count", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
                }
            },
            actions = {
                com.filex.app.ui.common.MediaToolButton(path)
                com.filex.app.ui.common.LocateButton(path)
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
            },
        )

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
        // Held sideways there's just enough height for all of it if every row is a little lower.
        val low = com.filex.app.ui.common.lowWindow()
        val tall = if (low) 56.dp else 72.dp
        val controls: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit = {
            Column(Modifier.fillMaxWidth().padding(top = if (low) 2.dp else 20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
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

            Column(Modifier.fillMaxWidth().padding(top = if (low) 2.dp else 12.dp)) {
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

            Row(Modifier.fillMaxWidth().padding(top = if (low) 4.dp else 8.dp, bottom = if (low) 4.dp else 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { c.seekTo((c.currentPosition - 10_000).coerceAtLeast(0)) }) { Icon(Icons.Rounded.Replay10, "Back 10 seconds") }
                Step(Icons.Rounded.SkipPrevious, "Previous", tall, Modifier.weight(1f)) { c.seekToPrevious() }
                // Round while it waits, squarer while it plays.
                val corner by animateDpAsState(if (playing) 22.dp else 36.dp, motionFastSpatial(), label = "corner")
                Surface(
                    onClick = { if (playing) c.pause() else { if (c.playbackState == Player.STATE_ENDED) c.seekTo(0); if (c.playbackState == Player.STATE_IDLE) c.prepare(); c.play() } },
                    shape = RoundedCornerShape(corner.coerceAtLeast(0.dp)), color = cs.primaryContainer, contentColor = cs.onPrimaryContainer, modifier = Modifier.weight(1.5f),
                ) {
                    Box(Modifier.fillMaxWidth().height(tall), contentAlignment = Alignment.Center) {
                        Icon(if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (playing) "Pause" else "Play", Modifier.size(40.dp))
                    }
                }
                Step(Icons.Rounded.SkipNext, "Next", tall, Modifier.weight(1f), enabled = c.hasNextMediaItem() || duration > 0) { c.seekToNext() }
                IconButton(onClick = { c.seekTo(c.currentPosition + 10_000) }) { Icon(Icons.Rounded.Forward10, "Forward 10 seconds") }
            }
        }
        // How it plays: shuffled, again, faster, until when, and what's next.
        val ways: @Composable () -> Unit = {
            fun lit(on: Boolean) = if (on) TrayTone.ON else TrayTone.PLAIN
            val speed = c.playbackParameters.speed
            val repeat = c.repeatMode
            Tray(
                listOf(
                    TrayItem(Icons.Rounded.Shuffle, if (c.shuffleModeEnabled) "Shuffle is on" else "Shuffle is off", "Shuffle", lit(c.shuffleModeEnabled)) { c.shuffleModeEnabled = !c.shuffleModeEnabled },
                    TrayItem(
                        if (repeat == Player.REPEAT_MODE_ONE) Icons.Rounded.RepeatOne else Icons.Rounded.Repeat,
                        when (repeat) { Player.REPEAT_MODE_ONE -> "Repeats this track"; Player.REPEAT_MODE_ALL -> "Repeats the queue"; else -> "Repeat is off" },
                        if (repeat == Player.REPEAT_MODE_ONE) "One track" else "Repeat", lit(repeat != Player.REPEAT_MODE_OFF),
                    ) {
                        c.repeatMode = when (c.repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF }
                    },
                    TrayItem(Icons.Rounded.Speed, "Speed, ${speedLabel(speed)}", speedLabel(speed), lit(speed != 1f)) { showSpeed = true },
                    TrayItem(
                        Icons.Rounded.Bedtime, "Sleep timer",
                        when {
                            stopAfterTrack -> "This track"
                            sleepAt != null -> time(((sleepAt ?: 0L) - System.currentTimeMillis()).coerceAtLeast(0) + position * 0)
                            else -> "Sleep"
                        }, lit(stopAfterTrack || sleepAt != null),
                    ) { showSleep = true },
                    TrayItem(Icons.AutoMirrored.Rounded.QueueMusic, "Queue") { showQueue = true },
                ), names = true,
            )
        }
        androidx.compose.foundation.layout.BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            if (maxWidth > maxHeight) Row(Modifier.fillMaxSize().padding(horizontal = 28.dp), horizontalArrangement = Arrangement.spacedBy(32.dp), verticalAlignment = Alignment.CenterVertically) {
                cover(Modifier.weight(0.8f).fillMaxHeight().padding(vertical = 12.dp))
                Column(Modifier.weight(1.2f).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) { controls(); ways() }
            } else Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                Column(Modifier.weight(1f).widthIn(max = 600.dp).padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
                    cover(Modifier.weight(1f, fill = false).fillMaxWidth())
                    controls()
                }
                ways()
            }
        }
    }

    if (showSpeed) TaskSheet("Speed", "Voices keep their pitch", { showSpeed = false }) {
        OptionGrid(listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f).map { it to speedLabel(it) }, c.playbackParameters.speed, columns = 4) { showSpeed = false; c.setPlaybackSpeed(it) }
    }
    if (showQueue) QueueSheet(c, tick, onDismiss = { showQueue = false })
    if (showSleep) SleepSheet(sleepAt, stopAfterTrack, onDismiss = { showSleep = false })
}

@Composable
private fun Step(icon: ImageVector, name: String, tall: androidx.compose.ui.unit.Dp, modifier: Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick, enabled = enabled, shape = RoundedCornerShape(22.dp), color = cs.surfaceContainerHigh,
        contentColor = if (enabled) cs.onSurface else cs.onSurface.copy(alpha = 0.38f), modifier = modifier,
    ) { Box(Modifier.fillMaxWidth().height(tall), contentAlignment = Alignment.Center) { Icon(icon, name, Modifier.size(32.dp)) } }
}

/** What's playing and what comes next. A tap plays it. */
@Composable
private fun QueueSheet(c: MediaController, tick: Int, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    @Suppress("UNUSED_EXPRESSION") tick
    val current = c.currentMediaItemIndex
    val items = (0 until c.mediaItemCount).map { c.getMediaItemAt(it) }
    val list = rememberLazyListState(initialFirstVisibleItemIndex = (current - 2).coerceAtLeast(0))
    TaskSheet("Queue", "${current + 1} of ${items.size} is playing", onDismiss) {
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), state = list, verticalArrangement = Arrangement.spacedBy(2.dp)) {
            itemsIndexed(items, key = { i, it -> "$i:${it.mediaId}" }) { i, item ->
                val now = i == current
                Surface(
                    onClick = { c.seekTo(i, 0L); c.play() }, shape = joinedShape(i == 0, i == items.lastIndex), color = if (now) cs.primaryContainer else fieldColor(),
                    contentColor = if (now) cs.onPrimaryContainer else cs.onSurface, modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(Modifier.heightIn(min = 56.dp).padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.widthIn(min = 32.dp)) {
                            if (now) Icon(Icons.Rounded.GraphicEq, "Playing now", Modifier.size(20.dp))
                            else Text("${i + 1}", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, maxLines = 1)
                        }
                        Text(
                            (item.mediaMetadata.title ?: item.mediaMetadata.displayTitle ?: PathUtils.name(item.mediaId)).toString(),
                            style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 4.dp, end = 12.dp),
                        )
                        if (!now) IconButton(onClick = { c.removeMediaItem(i) }) { Icon(Icons.Rounded.Close, "Remove from queue", Modifier.size(18.dp), tint = cs.onSurfaceVariant) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SleepSheet(sleepAt: Long?, stopAfterTrack: Boolean, onDismiss: () -> Unit) {
    val options = listOf(0, 5, 15, 30, 45, 60, 90, -1)
    val says = when {
        stopAfterTrack -> "Pauses when this track is over"
        sleepAt != null -> "Pauses in ${time((sleepAt - System.currentTimeMillis()).coerceAtLeast(0))}"
        else -> "Pauses the music by itself"
    }
    TaskSheet("Sleep timer", says, onDismiss) {
        Column(Modifier.weight(1f, fill = false).scrolls()) {
            OptionGrid<Int?>(
                options.map { m -> m to when (m) { 0 -> "Off"; -1 -> "After this track"; else -> "$m minutes" } },
                when { stopAfterTrack -> -1; sleepAt == null -> 0; else -> null },
            ) { m ->
                PlaybackService.stopAfterTrack.value = m == -1
                PlaybackService.sleepAt.value = if (m == null || m <= 0) null else System.currentTimeMillis() + m * 60_000L
                onDismiss()
            }
        }
    }
}

private fun speedLabel(s: Float) = (if (s % 1f == 0f) "%.1f×" else "%s×").format(if (s % 1f == 0f) s else s.toString().trimEnd('0'))

private fun time(ms: Long): String {
    val t = ms / 1000
    val h = t / 3600; val m = (t % 3600) / 60; val s = t % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}

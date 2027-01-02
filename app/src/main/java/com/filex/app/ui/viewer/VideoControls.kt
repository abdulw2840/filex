package com.filex.app.ui.viewer

import android.view.accessibility.AccessibilityManager
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.util.UnstableApi
import com.filex.app.ui.common.FxLabel
import com.filex.app.ui.common.OptionGrid
import com.filex.app.ui.common.Pick
import com.filex.app.ui.common.PickList
import com.filex.app.ui.common.TaskSheet
import com.filex.app.ui.common.scrolls
import com.filex.app.ui.theme.motionEffects
import com.filex.app.ui.theme.motionFastSpatial
import kotlinx.coroutines.delay
import java.util.Locale

/**
 * What a film is steered with, over its picture: the big button in the middle, where it is at the bottom. A tap shows or hides
 * it, two taps at a side jump ten seconds, two in the middle pause. While the film runs it goes away by itself.
 */
@OptIn(UnstableApi::class)
@Composable
internal fun VideoControls(
    player: Player, error: String?, shown: Boolean, onShown: (Boolean) -> Unit, full: Boolean, onFull: () -> Unit, top: @Composable () -> Unit,
) = CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    val context = LocalContext.current
    var changes by remember { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val listener = object : Player.Listener { override fun onEvents(player: Player, events: Player.Events) { changes++ } }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    @Suppress("UNUSED_EXPRESSION") changes
    val playing = player.isPlaying
    val length = player.duration.coerceAtLeast(0)
    var at by remember { mutableLongStateOf(0L) }
    /** Where the finger holds the slider. */
    var held by remember { mutableStateOf<Float?>(null) }
    /** Goes up with everything that's done here: it doesn't go away under the finger. */
    var used by remember { mutableIntStateOf(0) }
    var options by remember { mutableStateOf(false) }
    var jumped by remember { mutableIntStateOf(0) }
    var jumps by remember { mutableIntStateOf(0) }
    // Somebody who has the screen read out needs the buttons to stay.
    val readOut = remember { context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true }

    fun toggle() {
        when {
            // Also while it's still loading: what counts is that it's meant to play.
            player.playWhenReady && player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE -> player.pause()
            else -> {
                if (player.playbackState == Player.STATE_ENDED) player.seekTo(0)
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        }
        used++
    }
    fun jump(seconds: Int) {
        val end = player.duration
        var to = (player.currentPosition + seconds * 1000L).coerceAtLeast(0)
        if (end > 0) to = to.coerceAtMost(end)
        player.seekTo(to); at = to
        jumped = if (jumped != 0 && (jumped > 0) == (seconds > 0)) jumped + seconds else seconds
        jumps++; used++
    }
    LaunchedEffect(player, shown) { if (shown) while (true) { at = player.currentPosition; delay(200) } }
    LaunchedEffect(shown, playing, used, held, options) { if (shown && playing && held == null && !options && !readOut) { delay(3_500); onShown(false) } }
    LaunchedEffect(jumps) { if (jumped != 0) { delay(700); jumped = 0 } }

    val now by rememberUpdatedState(shown)
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().pointerInput(player) {
                detectTapGestures(
                    onDoubleTap = { p -> if (p.x < size.width / 3f) jump(-10) else if (p.x > size.width * 2 / 3f) jump(10) else toggle() },
                    onTap = { onShown(!now) },
                )
            }.semantics { contentDescription = "Video"; onClick("Show or hide the buttons") { onShown(!now); true } },
        )
        // How far two taps went, at the side they were made.
        if (jumped != 0) Text(
            if (jumped > 0) "+$jumped s" else "$jumped s".replace('-', '−'),
            Modifier.align(if (jumped > 0) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 40.dp)
                .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(24.dp)).padding(horizontal = 18.dp, vertical = 10.dp),
            color = Color.White, style = MaterialTheme.typography.titleMedium,
        )
        AnimatedVisibility(shown || error != null, enter = fadeIn(motionEffects()), exit = fadeOut(motionEffects())) {
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.66f), 0.25f to Color.Black.copy(alpha = 0.22f), 0.6f to Color.Black.copy(alpha = 0.22f), 1f to Color.Black.copy(alpha = 0.76f)),
                ),
            ) {
                top()
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    if (error != null) Text(error, Modifier.padding(horizontal = 32.dp), color = Color.White, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                    Row(horizontalArrangement = Arrangement.spacedBy(28.dp), verticalAlignment = Alignment.CenterVertically) {
                        val several = player.mediaItemCount > 1
                        if (several) Round(Icons.Rounded.SkipPrevious, "Previous", 56.dp) { player.seekToPrevious(); used++ }
                        // Round while it waits, squarer while it plays.
                        val corner by animateDpAsState(if (playing) 26.dp else 42.dp, motionFastSpatial(), label = "corner")
                        if (player.playbackState == Player.STATE_BUFFERING && error == null) Box(Modifier.size(84.dp), contentAlignment = Alignment.Center) { LoadingIndicator(Modifier.size(64.dp), color = Color.White) }
                        else Round(
                            if (playing) Icons.Rounded.Pause else if (player.playbackState == Player.STATE_ENDED || error != null) Icons.Rounded.Replay else Icons.Rounded.PlayArrow,
                            if (playing) "Pause" else if (error != null) "Try again" else if (player.playbackState == Player.STATE_ENDED) "Play again" else "Play",
                            84.dp, corner.coerceAtLeast(0.dp), strong = true,
                        ) { toggle() }
                        if (several) Round(Icons.Rounded.SkipNext, "Next", 56.dp, enabled = player.hasNextMediaItem()) { player.seekToNext(); used++ }
                    }
                }
                Column(
                    Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                        .widthIn(max = 960.dp).padding(start = 20.dp, end = 12.dp, bottom = 10.dp),
                ) {
                    val shownAt = held?.let { (it * length).toLong() } ?: at
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(clock(shownAt), color = Color.White, style = MaterialTheme.typography.labelLarge)
                        Slider(
                            if (length > 0) (shownAt.toFloat() / length).coerceIn(0f, 1f) else 0f, { held = it },
                            Modifier.weight(1f).padding(horizontal = 14.dp).semantics { contentDescription = "Where the video is" }, enabled = length > 0,
                            onValueChangeFinished = { held?.let { h -> val to = (h * length).toLong(); player.seekTo(to); at = to }; held = null; used++ },
                            colors = SliderDefaults.colors(
                                thumbColor = Color.White, activeTrackColor = Color.White, inactiveTrackColor = Color.White.copy(alpha = 0.3f),
                                disabledThumbColor = Color.White.copy(alpha = 0.3f), disabledActiveTrackColor = Color.White.copy(alpha = 0.3f), disabledInactiveTrackColor = Color.White.copy(alpha = 0.2f),
                            ),
                        )
                        Text(if (length > 0) clock(length) else "--:--", Modifier.padding(end = 8.dp), color = Color.White, style = MaterialTheme.typography.labelLarge)
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val speed = player.playbackParameters.speed
                        Row(
                            Modifier.clip(RoundedCornerShape(22.dp)).background(Color.White.copy(alpha = 0.14f)).clickable(role = Role.Button) { options = true }
                                .semantics(mergeDescendants = true) { contentDescription = "Playback options" }.heightIn(min = 44.dp).padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(Icons.Rounded.Tune, null, Modifier.size(20.dp), tint = Color.White); Spacer(Modifier.width(8.dp))
                            Text(if (speed == 1f) "Options" else pace(speed), color = Color.White, style = MaterialTheme.typography.labelLarge)
                        }
                        Spacer(Modifier.weight(1f))
                        Round(if (full) Icons.Rounded.FullscreenExit else Icons.Rounded.Fullscreen, if (full) "Upright again" else "Full screen", 48.dp) { onFull(); used++ }
                    }
                }
            }
        }
    }
    if (options) PlaybackSheet(player) { options = false; used++ }
}

/** A button over the picture: white on a breath of white, so it can be seen on every film. */
@Composable
private fun Round(icon: ImageVector, name: String, size: Dp, corner: Dp = size / 2, enabled: Boolean = true, strong: Boolean = false, onClick: () -> Unit) = Box(
    Modifier.size(size).clip(RoundedCornerShape(corner)).background(Color.White.copy(alpha = if (strong) 0.26f else 0.14f)).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
) { Icon(icon, name, Modifier.size(size * 0.52f), tint = Color.White.copy(alpha = if (enabled) 1f else 0.38f)) }

/** How fast, and with which sound and subtitles, if the film has several. */
@OptIn(UnstableApi::class)
@Composable
private fun PlaybackSheet(player: Player, onDismiss: () -> Unit) = TaskSheet("Playback", null, onDismiss) {
    var changes by remember { mutableIntStateOf(0) }
    DisposableEffect(player) {
        val listener = object : Player.Listener { override fun onEvents(player: Player, events: Player.Events) { changes++ } }
        player.addListener(listener)
        onDispose { player.removeListener(listener) }
    }
    @Suppress("UNUSED_EXPRESSION") changes
    val sounds = tracks(player, C.TRACK_TYPE_AUDIO); val texts = tracks(player, C.TRACK_TYPE_TEXT)
    Column(Modifier.weight(1f, fill = false).scrolls(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FxLabel("Speed")
        OptionGrid(listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 3f).map { it to pace(it) }, player.playbackParameters.speed, columns = 4) { player.setPlaybackSpeed(it) }
        if (sounds.size > 1) {
            FxLabel("Sound")
            PickList(sounds.mapIndexed { i, t -> Pick(i, t.name) }, sounds.indexOfFirst { it.on }) { player.choose(C.TRACK_TYPE_AUDIO, sounds[it]) }
        }
        if (texts.isNotEmpty()) {
            FxLabel("Subtitles")
            PickList(listOf(Pick(-1, "Off")) + texts.mapIndexed { i, t -> Pick(i, t.name) }, texts.indexOfFirst { it.on }) { player.choose(C.TRACK_TYPE_TEXT, texts.getOrNull(it)) }
        }
    }
}

private class Track(val group: TrackGroup, val index: Int, val name: String, val on: Boolean)

@OptIn(UnstableApi::class)
private fun tracks(player: Player, type: Int): List<Track> {
    val out = ArrayList<Track>()
    for (g in player.currentTracks.groups) if (g.type == type) for (i in 0 until g.length) if (g.isTrackSupported(i)) {
        val f = g.getTrackFormat(i)
        val language = f.language?.takeIf { it != "und" }?.let { Locale.forLanguageTag(it).displayLanguage.ifBlank { null } }
        out += Track(g.mediaTrackGroup, i, listOfNotNull(f.label?.ifBlank { null }, language).distinct().joinToString(" · ").ifEmpty { "Track ${out.size + 1}" }, g.isTrackSelected(i))
    }
    return out
}

/** [track] null: none of that kind. */
@OptIn(UnstableApi::class)
private fun Player.choose(type: Int, track: Track?) {
    val p = trackSelectionParameters.buildUpon().clearOverridesOfType(type).setTrackTypeDisabled(type, track == null)
    if (track != null) p.setOverrideForType(TrackSelectionOverride(track.group, track.index))
    trackSelectionParameters = p.build()
}

private fun pace(s: Float) = (if (s % 1f == 0f) "%.1f".format(Locale.US, s) else s.toString()) + "×"

private fun clock(ms: Long): String {
    val t = ms / 1000
    return if (t >= 3600) "%d:%02d:%02d".format(t / 3600, t / 60 % 60, t % 60) else "%d:%02d".format(t / 60, t % 60)
}

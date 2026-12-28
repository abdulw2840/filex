package com.filex.app.ui.viewer

import androidx.compose.ui.graphics.asImageBitmap

import android.content.pm.ActivityInfo
import android.net.Uri
import android.view.View
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import com.filex.app.core.fs.PathUtils
import java.io.File

/**
 * media3 video player, with a playlist of the folder's videos. (Music uses MusicPlayerScreen + PlaybackService.)
 * The player lives exactly as long as this screen (released in onDispose) — no leaked players.
 */
@OptIn(UnstableApi::class)
@Composable
fun MediaPlayerScreen(paths: List<String>, startIndex: Int, video: Boolean, onClose: () -> Unit) {
    com.filex.app.ui.common.OnBlack()
    val context = LocalContext.current
    val activity = LocalActivity.current
    var title by remember { mutableStateOf(PathUtils.name(paths.getOrElse(startIndex) { "" })) }
    var current by remember { mutableStateOf(paths.getOrElse(startIndex) { "" }) }
    var isPlaying by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(true) }
    var playError by remember { mutableStateOf<String?>(null) }

    val player = remember {
        ExoPlayer.Builder(context)
            // Takes audio focus, so background music pauses while a video plays.
            .setAudioAttributes(androidx.media3.common.AudioAttributes.Builder().setUsage(androidx.media3.common.C.USAGE_MEDIA).setContentType(androidx.media3.common.C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            // Pulling out headphones pauses instead of blasting the video through the speaker.
            .setHandleAudioBecomingNoisy(true)
            .build().apply {
            setMediaItems(
                paths.map { p -> MediaItem.Builder().setUri(Uri.fromFile(File(p))).setMediaId(p).build() },
                startIndex.coerceIn(0, (paths.size - 1).coerceAtLeast(0)), 0L,
            )
            prepare()
            playWhenReady = true
        }
    }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                title = PathUtils.name(mediaItem?.mediaId ?: "")
                mediaItem?.mediaId?.let { current = it }
                playError = null
            }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                playError = "Can't play ${PathUtils.name(player.currentMediaItem?.mediaId ?: "")}: ${error.errorCodeName.removePrefix("ERROR_CODE_").lowercase().replace('_', ' ')}"
            }
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing; if (playing) playError = null }
        }
        player.addListener(listener)
        onDispose {
            player.removeListener(listener)
            player.release()
        }
    }
    // Video: immersive while open; restore bars + orientation when leaving.
    DisposableEffect(video) {
        val window = activity?.window
        val ctrl = window?.let { WindowCompat.getInsetsController(it, it.decorView) }
        if (video && ctrl != null) {
            ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            ctrl.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            ctrl?.show(WindowInsetsCompat.Type.systemBars())
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (video) player.pause() }
    BackHandler(onBack = onClose)

    run {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    PlayerView(ctx).apply {
                        this.player = player
                        setShowNextButton(paths.size > 1)
                        setShowPreviousButton(paths.size > 1)
                        setControllerVisibilityListener(PlayerView.ControllerVisibilityListener { v -> controls = v == View.VISIBLE })
                        setFullscreenButtonClickListener { full ->
                            activity?.requestedOrientation =
                                if (full) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                        }
                    }
                },
                update = { it.keepScreenOn = isPlaying },
            )
            playError?.let {
                Text(it, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.align(Alignment.Center).padding(24.dp).background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(12.dp)).padding(16.dp))
            }
            AnimatedVisibility(controls, enter = fadeIn(com.filex.app.ui.theme.motionEffects()), exit = fadeOut(com.filex.app.ui.theme.motionEffects()), modifier = Modifier.align(Alignment.TopCenter)) {
                TopRow(title, current, onClose, { info = true }, Modifier.background(Color.Black.copy(alpha = 0.45f)).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)))
            }
            if (info && current.isNotEmpty()) com.filex.app.ui.common.MediaInfoDialog(current) { info = false }
        }
    }
}

@Composable
private fun TopRow(title: String, path: String, onClose: () -> Unit, onInfo: () -> Unit, modifier: Modifier, tint: Color = Color.White) {
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = tint) }
        Text(title, color = tint, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        IconButton(onClick = onInfo) { Icon(Icons.Rounded.Info, "Details", tint = tint) }
        com.filex.app.ui.common.MediaToolButton(path, tint = tint)
        com.filex.app.ui.common.LocateButton(path, tint = tint)
    }
}

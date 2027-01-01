package com.filex.app.core.media

import android.app.PendingIntent
import android.content.Intent
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.filex.app.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Background music playback: one ExoPlayer inside a media3 [MediaSession].
 * media3 provides the media notification, lock-screen / Bluetooth / headset controls,
 * audio focus and "becoming noisy" (headphones unplugged → pause). The UI talks to it through a MediaController.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.w("filex", "Playback failed", e) })

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player.addListener(object : Player.Listener {
            private var failed = 0
            override fun onIsPlayingChanged(isPlaying: Boolean) { if (isPlaying) failed = 0 }
            /** A new list starts without the last one's damaged songs. */
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) failed = 0
            }
            /** One damaged song doesn't end the music: the next one plays. Not without end, when none of them works. */
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                val name = com.filex.app.core.fs.PathUtils.name(player.currentMediaItem?.mediaId.orEmpty()).ifEmpty { "this file" }
                if (player.hasNextMediaItem() && ++failed < player.mediaItemCount) {
                    com.filex.app.util.Intents.toast(this@PlaybackService, "Couldn't play $name, so it was skipped")
                    player.seekToNextMediaItem()
                    player.prepare()
                } else com.filex.app.util.Intents.toast(this@PlaybackService, "Couldn't play $name")
            }
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) stopAfterTrack.value = false
            }
        })
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).putExtra(EXTRA_OPEN_PLAYER, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player).setSessionActivity(open)
            .setCallback(object : MediaSession.Callback {
                // Only filex itself and trusted system controllers (media notification, Bluetooth, Android Auto)
                // may connect; any other app is refused.
                override fun onConnect(
                    session: MediaSession,
                    controller: MediaSession.ControllerInfo,
                ): MediaSession.ConnectionResult =
                    if (controller.packageName == packageName || controller.isTrusted)
                        MediaSession.ConnectionResult.AcceptedResultBuilder(session).build()
                    else MediaSession.ConnectionResult.reject()
            })
            .build()
        // Show the file name in the notification when the file has no title tag.
        setMediaNotificationProvider(object : DefaultMediaNotificationProvider(this) {
            override fun getNotificationContentTitle(metadata: MediaMetadata): CharSequence? =
                metadata.title ?: metadata.displayTitle
        })

        scope.launch {
            sleepAt.collectLatest { at ->
                if (at != null) {
                    delay((at - System.currentTimeMillis()).coerceAtLeast(0))
                    player.pause()
                    sleepAt.value = null
                }
            }
        }
        scope.launch { stopAfterTrack.collect { player.pauseAtEndOfMediaItems = it } }
        active.value = true
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        scope.cancel()
        session?.run { player.release(); release() }
        session = null
        sleepAt.value = null
        stopAfterTrack.value = false
        active.value = false
        super.onDestroy()
    }

    companion object {
        const val EXTRA_OPEN_PLAYER = "com.filex.app.OPEN_PLAYER"
        /** Wall-clock time at which playback pauses (sleep timer), or null. */
        val sleepAt = MutableStateFlow<Long?>(null)
        /** Sleep timer "end of track": pause when the current item finishes. */
        val stopAfterTrack = MutableStateFlow(false)
        val active = MutableStateFlow(false)
    }
}

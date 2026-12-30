package com.filex.app.core.recorder

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.filex.app.MainActivity
import com.filex.app.core.fs.StorageRoots
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

enum class RecordFormat(val ext: String, val label: String) {
    M4A("m4a", "M4A"),
    MP3("mp3", "MP3"),
}

enum class RecordQuality(val label: String, val hint: String, val sampleRate: Int, val bitrate: Int, val stereo: Boolean) {
    VOICE("Voice", "Small files, clear speech", 22050, 64, false),
    STANDARD("Standard", "Good for most recordings", 44100, 128, false),
    HIGH("High", "Music and detail, stereo", 48000, 256, true),
}

data class RecorderState(
    val recording: Boolean = false,
    val paused: Boolean = false,
    val elapsedMs: Long = 0,
    /** Recent loudness levels 0..1, newest last (for the live waveform). */
    val levels: List<Float> = emptyList(),
    val file: String? = null,
    val error: String? = null,
    /** Last finished recording, for "Saved" feedback. */
    val saved: String? = null,
)

/**
 * Microphone recording in a foreground service, so it keeps going with the screen off or the app
 * closed. M4A uses Android's AAC encoder (MediaRecorder); MP3 uses AudioRecord + LAME (jump3r).
 * Writes to a hidden ".part" file and renames it when finished, so a crash never leaves a file
 * that looks complete but isn't.
 */
class RecorderService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.w("filex", "Recorder failed", e) })
    private var media: MediaRecorder? = null
    private var audio: AudioRecord? = null
    private var encodeJob: Job? = null
    private var tickJob: Job? = null
    private var notifJob: Job? = null
    /** Set while stop() is saving, so a second stop or onDestroy doesn't clobber it. */
    @Volatile private var stopping = false
    /** Why an MP3 recording had to end by itself (shown instead of "empty"). */
    @Volatile private var failure: String? = null
    @Volatile private var mp3Running = false
    @Volatile private var mp3Paused = false
    @Volatile private var mp3Level = 0
    private var part: File? = null
    private var target: File? = null
    private var format = RecordFormat.M4A
    private var startedAt = 0L
    private var accumulated = 0L
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val f = RecordFormat.entries.getOrElse(intent.getIntExtra(EXTRA_FORMAT, 0)) { RecordFormat.M4A }
                val q = RecordQuality.entries.getOrElse(intent.getIntExtra(EXTRA_QUALITY, 1)) { RecordQuality.STANDARD }
                start(f, q)
            }
            ACTION_PAUSE -> pause()
            ACTION_RESUME -> resume()
            ACTION_STOP -> stop(keep = true)
            ACTION_DISCARD -> stop(keep = false)
        }
        return START_NOT_STICKY
    }

    private fun start(f: RecordFormat, q: RecordQuality) {
        if (_state.value.recording) return
        createChannel()
        try {
            ServiceCompat.startForeground(
                this, NOTIF_ID, notification("Starting…", false),
                if (Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
            )
        } catch (e: Exception) {
            _state.value = RecorderState(error = "Android didn't allow recording in the background: ${e.message}")
            stopSelf(); return
        }
        val dir = recordingsDir().apply { mkdirs() }
        val stamp = "filex.rec ${SimpleDateFormat("yyyy-MM-dd h.mm.ss a", Locale.US).format(Date())}"
        var name = "$stamp.${f.ext}"
        var copy = 1
        while (File(dir, name).exists() || File(dir, ".$name.part").exists()) name = "$stamp (${copy++}).${f.ext}"
        stopping = false
        failure = null
        target = File(dir, name)
        part = File(dir, ".$name.part").also { it.delete() }
        format = f
        val ok = if (f == RecordFormat.M4A) startM4a(part!!, q) else startMp3(part!!, q)
        if (!ok) {
            part?.delete()
            _state.value = RecorderState(error = "Couldn't start the microphone (is another app recording?)")
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf(); return
        }
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "filex:recorder").apply { setReferenceCounted(false); acquire(12 * 60 * 60 * 1000L) }
        accumulated = 0
        startedAt = android.os.SystemClock.elapsedRealtime()
        _state.value = RecorderState(recording = true, file = target?.path)
        notifyNow()
        tickJob?.cancel(); notifJob?.cancel()
        tickJob = scope.launch {
            while (isActive) {
                val s = _state.value
                if (s.recording && !s.paused) {
                    val raw = if (format == RecordFormat.M4A) runCatching { media?.maxAmplitude ?: 0 }.getOrDefault(0) else mp3Level.also { mp3Level = 0 }
                    val level = (raw / 32767f).coerceIn(0f, 1f).let { kotlin.math.sqrt(it) }
                    _state.value = s.copy(elapsedMs = accumulated + android.os.SystemClock.elapsedRealtime() - startedAt, levels = (s.levels + level).takeLast(MAX_LEVELS))
                }
                delay(80)
            }
        }
        notifJob = scope.launch { while (isActive) { delay(1000); if (_state.value.recording) notifyNow() } }
    }

    @SuppressLint("MissingPermission")
    private fun startM4a(out: File, q: RecordQuality): Boolean = try {
        val mr = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
        mr.setAudioSource(MediaRecorder.AudioSource.MIC)
        mr.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        mr.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        mr.setAudioSamplingRate(q.sampleRate)
        mr.setAudioEncodingBitRate(q.bitrate * 1000)
        mr.setAudioChannels(if (q.stereo) 2 else 1)
        mr.setOutputFile(out.path)
        // The microphone taken away, or the storage full: end it and keep what's there, instead of counting on in silence.
        mr.setOnErrorListener { _, what, _ -> failure = "Recording stopped: Android reported a problem ($what)"; scope.launch { stop(keep = true) } }
        media = mr
        mr.prepare()
        mr.start()
        true
    } catch (e: Exception) {
        runCatching { media?.release() }; media = null
        false
    }

    @SuppressLint("MissingPermission")
    private fun startMp3(out: File, q: RecordQuality): Boolean {
        val channelMask = if (q.stereo) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val min = AudioRecord.getMinBufferSize(q.sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) return false
        val ar = runCatching { AudioRecord(MediaRecorder.AudioSource.MIC, q.sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT, min * 4) }.getOrNull() ?: return false
        if (ar.state != AudioRecord.STATE_INITIALIZED) { ar.release(); return false }
        // Another app can hold the microphone: starting then fails here, or quietly doesn't start at all.
        if (runCatching { ar.startRecording() }.isFailure || ar.recordingState != AudioRecord.RECORDSTATE_RECORDING) { runCatching { ar.release() }; return false }
        audio = ar
        mp3Running = true
        mp3Paused = false
        val channels = if (q.stereo) 2 else 1
        encodeJob = CoroutineScope(Dispatchers.IO).launch {
            try {
                Mp3Encoder(q.sampleRate, q.bitrate, channels).use { enc ->
                    val pcm = ShortArray(4096 * channels)
                    val mp3 = ByteArray((1.25 * pcm.size + 7200).toInt())
                    BufferedOutputStream(FileOutputStream(out), 64 * 1024).use { o ->
                        var bad = 0
                        while (mp3Running) {
                            val n = ar.read(pcm, 0, pcm.size)
                            if (n < 0) {
                                // Error code from the microphone: give up after a few in a row instead of spinning.
                                if (++bad >= 5 && mp3Running) throw java.io.IOException("the microphone stopped working (code $n)")
                                delay(20); continue
                            }
                            bad = 0
                            if (n == 0) { delay(10); continue }
                            if (mp3Paused) continue
                            var peak = 0
                            for (i in 0 until n) { val a = abs(pcm[i].toInt()); if (a > peak) peak = a }
                            if (peak > mp3Level) mp3Level = peak
                            val w = enc.encode(pcm, n, mp3)
                            if (w > 0) o.write(mp3, 0, w)
                        }
                        val w = enc.flush(mp3)
                        if (w > 0) o.write(mp3, 0, w)
                    }
                }
            } catch (e: Exception) {
                // Write/encode failed: stop everything cleanly (microphone, wake lock, notification) and keep what was saved.
                if (mp3Running) {
                    failure = "Recording stopped: ${e.message}"
                    scope.launch { stop(keep = true) }
                }
            }
        }
        return true
    }

    private fun pause() {
        val s = _state.value
        if (!s.recording || s.paused) return
        if (format == RecordFormat.MP3) mp3Paused = true else runCatching { media?.pause() }
        accumulated += android.os.SystemClock.elapsedRealtime() - startedAt
        _state.value = s.copy(paused = true, elapsedMs = accumulated)
        notifyNow()
    }

    private fun resume() {
        val s = _state.value
        if (!s.recording || !s.paused) return
        if (format == RecordFormat.MP3) mp3Paused = false else runCatching { media?.resume() }
        startedAt = android.os.SystemClock.elapsedRealtime()
        _state.value = s.copy(paused = false)
        notifyNow()
    }

    private fun stop(keep: Boolean) {
        if (stopping) return
        stopping = true
        tickJob?.cancel(); notifJob?.cancel()
        mp3Running = false
        val mr = media; media = null
        val ar = audio; audio = null
        val job = encodeJob; encodeJob = null
        val p = part; val t = target
        part = null; target = null
        val shortTake = _state.value.elapsedMs < 1_000
        // Not in the service's own scope: Android may take the service down while the file is being finished.
        saver.launch {
            var saved: String? = null
            try {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    // Stopped before anything was recorded: Android then leaves a file that can't be played.
                    val nothing = runCatching { mr?.stop() }.isFailure && shortTake
                    runCatching { mr?.release() }
                    runCatching { ar?.stop() }
                    job?.join()
                    runCatching { ar?.release() }
                    if (p != null && t != null && p.exists()) {
                        if (!keep || p.length() == 0L || nothing) p.delete()
                        else saved = finish(p, t)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // Never leave the screen saying "Recording" after a failed finish; the partial file stays where it was.
                if (failure == null) failure = "Couldn't finish the recording: ${e.message}"
            }
            runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
            wakeLock = null
            _state.value = RecorderState(saved = saved, error = failure ?: if (keep && saved == null && p != null) "The recording was empty" else null)
            failure = null
            stopping = false
            ServiceCompat.stopForeground(this@RecorderService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    /** Gives the finished recording its name. It's never deleted for want of one: another name, then a copy, then an honest message. */
    private fun finish(p: File, t: File): String? {
        if (!t.exists() && p.renameTo(t)) return t.path
        for (i in 1..50) {
            val other = File(t.parentFile, "${t.nameWithoutExtension} ($i).${t.extension}")
            if (!other.exists() && p.renameTo(other)) return other.path
        }
        val copy = File(t.parentFile, "${t.nameWithoutExtension} (saved).${t.extension}")
        if (!copy.exists() && runCatching { p.copyTo(copy); copy.length() == p.length() }.getOrDefault(false)) { p.delete(); return copy.path }
        failure = "The recording is complete but couldn't be renamed. It's here: ${p.path}"
        return null
    }

    override fun onDestroy() {
        // Process going away mid-recording: finish the file properly rather than lose it.
        if (_state.value.recording && !stopping) {
            mp3Running = false
            runCatching { media?.stop() }; runCatching { media?.release() }
            runCatching { audio?.stop() }
            // Let the encoder write its last frames before the file is renamed (else the MP3 is cut short).
            val job = encodeJob
            if (job != null) runBlocking { withTimeoutOrNull(3000) { job.join() } }
            runCatching { audio?.release() }
            val p = part; val t = target
            failure = null
            val saved = if (p != null && t != null && p.length() > 0) finish(p, t) else null
            _state.value = RecorderState(saved = saved, error = failure)
        }
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        scope.cancel()
        super.onDestroy()
    }

    private fun notifyNow() {
        val s = _state.value
        val t = formatElapsed(s.elapsedMs)
        getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, notification(if (s.paused) "Paused · $t" else "Recording · $t", s.paused))
    }

    private fun pending(action: String, code: Int) = PendingIntent.getService(
        this, code, Intent(this, RecorderService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun notification(text: String, paused: Boolean) = NotificationCompat.Builder(this, CHANNEL)
        .setSmallIcon(android.R.drawable.ic_btn_speak_now)
        .setContentTitle("Voice recorder")
        .setContentText(text)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setContentIntent(
            PendingIntent.getActivity(
                this, 7, Intent(this, MainActivity::class.java).putExtra(EXTRA_OPEN, true),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        .addAction(0, if (paused) "Resume" else "Pause", pending(if (paused) ACTION_RESUME else ACTION_PAUSE, 1))
        .addAction(0, "Stop & save", pending(ACTION_STOP, 2))
        .build()

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, "Voice recorder", NotificationManager.IMPORTANCE_LOW),
        )
    }

    companion object {
        /** Finishes files after a stop; outlives the service, which Android may end at once. */
        private val saver = CoroutineScope(SupervisorJob() + Dispatchers.Main + kotlinx.coroutines.CoroutineExceptionHandler { _, e -> android.util.Log.w("filex", "Recorder failed", e) })
        private const val CHANNEL = "recorder"
        private const val NOTIF_ID = 1201
        private const val MAX_LEVELS = 160
        const val ACTION_START = "com.filex.app.rec.START"
        const val ACTION_PAUSE = "com.filex.app.rec.PAUSE"
        const val ACTION_RESUME = "com.filex.app.rec.RESUME"
        const val ACTION_STOP = "com.filex.app.rec.STOP"
        const val ACTION_DISCARD = "com.filex.app.rec.DISCARD"
        const val EXTRA_FORMAT = "format"
        const val EXTRA_QUALITY = "quality"
        const val EXTRA_OPEN = "filex.openRecorder"

        private val _state = MutableStateFlow(RecorderState())
        val state: StateFlow<RecorderState> = _state.asStateFlow()

        fun clearMessages() { _state.value = _state.value.copy(saved = null, error = null) }

        /** Recordings live in the standard Recordings folder, visible to other apps and backups. */
        fun recordingsDir(): File = com.filex.app.util.Outputs.dir(com.filex.app.util.Outputs.RECORDINGS)
        /** Where recordings went before the FileX folder; still listed so none go missing. */
        fun oldRecordingsDir(): File = File(StorageRoots.internal, "Recordings/filex")

        fun start(context: Context, f: RecordFormat, q: RecordQuality) {
            // Android refuses when filex has just gone to the background: say so on the screen instead of crashing.
            runCatching {
                ContextCompat.startForegroundService(
                    context, Intent(context, RecorderService::class.java).setAction(ACTION_START)
                        .putExtra(EXTRA_FORMAT, f.ordinal).putExtra(EXTRA_QUALITY, q.ordinal),
                )
            }.onFailure { _state.value = RecorderState(error = "Android didn't let the recording start. Try again with filex open.") }
        }

        fun send(context: Context, action: String) {
            runCatching { context.startService(Intent(context, RecorderService::class.java).setAction(action)) }
        }

        fun formatElapsed(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60) else "%02d:%02d".format(s / 60, s % 60)
        }
    }
}

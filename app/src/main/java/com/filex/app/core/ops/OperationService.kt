package com.filex.app.core.ops

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.filex.app.FilexApp
import com.filex.app.MainActivity
import kotlinx.coroutines.launch

/**
 * Exists only to keep the process alive (and show progress) while file operations run.
 * It owns no logic: everything happens in [OperationManager]. Stops itself when idle.
 */
class OperationService : LifecycleService() {
    /** Keeps the CPU running while copying with the screen off (otherwise long USB copies stall). */
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    /** Set once the service is shutting down: no progress notification may be posted after that. */
    @Volatile private var stopped = false
    private var lastNotify = 0L
    /** Newest start request; stopping uses it so a start that arrived meanwhile isn't thrown away. */
    private var lastStartId = 0

    private fun postResult(t: TaskState) {
        val (title, text) = when (val s = t.status) {
            is TaskStatus.Failed -> "${t.kind.verb} failed: ${t.title}" to s.message
            is TaskStatus.Cancelled -> return
            // Plain successes of ordinary file work don't need a notification; uploads/downloads do.
            // Opening a file (no destination: downloaded only to view it) doesn't need a "done" notice either.
            else -> if (t.errors.isEmpty() && (t.destination == null || (t.kind != OpKind.UPLOAD && t.kind != OpKind.DOWNLOAD && t.kind != OpKind.SEND && t.kind != OpKind.RECEIVE))) return
            else if (t.errors.isEmpty()) "${t.kind.verb} done: ${t.title}" to (t.destination?.let { "to ${com.filex.app.core.fs.StorageRoots.shown(it)}" } ?: "Finished")
            else "${t.kind.verb} finished with ${t.errors.size} problem${if (t.errors.size == 1) "" else "s"}" to t.errors.first()
        }
        val n = NotificationCompat.Builder(this, RESULTS)
            .setSmallIcon(if (t.status is TaskStatus.Done && t.errors.isEmpty()) android.R.drawable.stat_sys_download_done else android.R.drawable.stat_notify_error)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setContentIntent(openTask(t.id, t.origin))
            .build()
        runCatching { getSystemService(NotificationManager::class.java)?.notify(RESULT_BASE + (t.id % 100_000).toInt(), n) }
    }

    override fun onDestroy() {
        stopped = true
        runCatching { clearProgressNotification(applicationContext) }
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        super.onDestroy()
    }

    // Android 15 limits dataSync foreground services to 6 hours per day; drop foreground mode cleanly instead of crashing.
    override fun onTimeout(startId: Int, fgsType: Int) {
        stopped = true
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        runCatching { clearProgressNotification(applicationContext) }
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        stopSelf()
    }

    override fun onCreate() {
        super.onCreate()
        wakeLock = runCatching {
            getSystemService(android.os.PowerManager::class.java)
                .newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "filex:operations")
                .apply { setReferenceCounted(false); acquire(6 * 60 * 60 * 1000L) }
        }.getOrNull()
        createChannel(this)
        try {
            ServiceCompat.startForeground(
                this, NOTIF_ID, build("filex", "Preparing…", null, null),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        } catch (e: Exception) {
            stopSelf()
            return
        }
        val manager = (application as FilexApp).graph.operations
        // Each ended task, exactly once (the conflated task list can skip a task that fails fast). Read from a
        // buffer the manager fills from the start, so a task that ended before this service was up isn't missed.
        lifecycleScope.launch { for (t in manager.results) postResult(t) }
        lifecycleScope.launch {
            manager.tasks.collect { tasks ->
                val active = tasks.filter { it.isActive }
                if (active.isEmpty()) {
                    stopIfIdle()
                    return@collect
                }
                if (stopped) return@collect
                // Android drops notification updates sent too fast, and a late one can land after
                // the "remove": keep updates to two per second.
                val now = android.os.SystemClock.elapsedRealtime()
                // A task waiting for an answer is shown at once, never dropped by the throttle.
                val asking = active.firstOrNull { it.status is TaskStatus.Conflict }
                if (asking == null && now - lastNotify < 500) return@collect
                lastNotify = now
                val t = asking ?: active.first()
                val title = "${t.kind.ing} ${t.title}"
                val text = buildString {
                    if (t.totalBytes > 0 && t.kind != OpKind.DELETE) {
                        append(com.filex.app.util.Format.size(t.doneBytes)).append(" of ").append(com.filex.app.util.Format.size(t.totalBytes))
                    } else if (t.totalItems > 0) append("${t.doneItems} of ${t.totalItems}")
                    t.progress?.let { append(" · ").append((it * 100).toInt()).append('%') }
                    if (t.speedText.isNotEmpty()) append(" · ").append(t.speedText)
                    if (t.currentName.isNotBlank() && t.currentName != t.title) append(" · ").append(t.currentName)
                    if (active.size > 1) append("  (+${active.size - 1} more)")
                }
                getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, build(title, text, t.progress, t.id, t.pausable, t.origin))
            }
        }
    }

    /**
     * Swiped away from recents. With work running the service (and so the process) carries on until it's
     * done — it stops by itself once idle. Idle: nothing is held. Some phones kill the app anyway on a swipe;
     * anything left over is offered again on the next start (see InterruptedWorkDialog).
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        val busy = (application as FilexApp).graph.operations.tasks.value.any { it.isActive }
        if (!busy) { stopped = true; stopSelf() }
        super.onTaskRemoved(rootIntent)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        lastStartId = startId
        val action = intent?.action
        // Task ids restart at 1 in a new process: a button from an older notification must not hit a new task.
        val current = intent?.getStringExtra(EXTRA_SESSION) == SESSION
        if (action == ACTION_PAUSE) {
            val id = intent?.getLongExtra(EXTRA_TASK, -1) ?: -1
            if (id >= 0 && current) (application as FilexApp).graph.operations.pause(id)
        } else if (action == ACTION_CANCEL) {
            val id = intent?.getLongExtra(EXTRA_TASK, -1) ?: -1
            if (id >= 0 && current) (application as FilexApp).graph.operations.cancel(id)
        } else {
            // A new task while this service was winding down: back to the foreground (startForegroundService
            // requires it) and notifications are allowed again.
            stopped = false
            runCatching {
                ServiceCompat.startForeground(
                    this, NOTIF_ID, build("filex", "Preparing…", null, null),
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
                )
            }
        }
        stopIfIdle()
        // Nothing to resume after the process dies: don't let Android restart an empty service.
        return START_NOT_STICKY
    }

    /** Stops the service when nothing runs; a start request newer than [lastStartId] keeps it alive. */
    private fun stopIfIdle() {
        val busy = (application as FilexApp).graph.operations.tasks.value.any { it.isActive }
        if (busy) return
        stopped = true
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        runCatching { clearProgressNotification(applicationContext) }
        stopSelfResult(lastStartId)
    }

    /** Tapping a task notification opens the screen that owns it (or the task's progress dialog). */
    private fun openTask(taskId: Long?, origin: String?) = PendingIntent.getActivity(
        this, (taskId ?: 0L).toInt() + 200_000,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .apply { if (taskId != null) putExtra(EXTRA_OPEN_TASK, taskId).putExtra(EXTRA_ORIGIN, origin) },
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun build(title: String, text: String, progress: Float?, taskId: Long?, pausable: Boolean = false, origin: String? = null) =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(text)
            .apply {
                if (taskId != null && pausable) addAction(
                    0, "Pause",
                    PendingIntent.getService(
                        this@OperationService, taskId.toInt() + 100_000,
                        Intent(this@OperationService, OperationService::class.java).setAction(ACTION_PAUSE).putExtra(EXTRA_TASK, taskId).putExtra(EXTRA_SESSION, SESSION),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
                if (taskId != null) addAction(
                    0, "Cancel",
                    PendingIntent.getService(
                        this@OperationService, taskId.toInt(),
                        Intent(this@OperationService, OperationService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_TASK, taskId).putExtra(EXTRA_SESSION, SESSION),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
            }
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, ((progress ?: 0f) * 100).toInt(), progress == null)
            .setContentIntent(openTask(taskId, origin))
            .build()

    companion object {
        private const val CHANNEL = "operations"
        private const val NOTIF_ID = 1001
        private const val RESULTS = "results"
        private const val RESULT_BASE = 3000
        private const val ACTION_CANCEL = "com.filex.app.CANCEL_TASK"
        private const val ACTION_PAUSE = "com.filex.app.PAUSE_TASK"
        const val EXTRA_OPEN_TASK = "filex.openTask"
        const val EXTRA_ORIGIN = "filex.origin"
        private const val EXTRA_TASK = "task"
        private const val EXTRA_SESSION = "session"
        /** Different in every process, so notification buttons from a previous run are ignored. */
        private val SESSION = java.util.UUID.randomUUID().toString()

        /** Removes the progress notification now and again shortly after (in case a late update lands). */
        fun clearProgressNotification(context: Context) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.cancel(NOTIF_ID)
            val h = android.os.Handler(android.os.Looper.getMainLooper())
            for (delay in longArrayOf(400, 1500, 4000)) h.postDelayed({
                val busy = (context.applicationContext as FilexApp).graph.operations.tasks.value.any { it.isActive }
                if (!busy) nm.cancel(NOTIF_ID)
            }, delay)
        }

        fun start(context: Context) {
            // Best effort: if the system refuses (background start limits), operations still run.
            runCatching { ContextCompat.startForegroundService(context, Intent(context, OperationService::class.java)) }
        }

        private fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "File operations", NotificationManager.IMPORTANCE_LOW),
            )
            nm.createNotificationChannel(
                NotificationChannel(RESULTS, "Finished operations", NotificationManager.IMPORTANCE_DEFAULT),
            )
        }
    }
}

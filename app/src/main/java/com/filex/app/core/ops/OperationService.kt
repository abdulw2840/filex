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
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Exists only to keep the process alive (and show progress) while file operations run.
 * It owns no logic: everything happens in [OperationManager]. Stops itself when idle.
 */
class OperationService : LifecycleService() {
    /** Keeps the CPU running while copying with the screen off (otherwise long USB copies stall). */
    private var wakeLock: android.os.PowerManager.WakeLock? = null

    override fun onDestroy() {
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        super.onDestroy()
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
        lifecycleScope.launch {
            manager.tasks.collectLatest { tasks ->
                val active = tasks.filter { it.isActive }
                if (active.isEmpty()) {
                    ServiceCompat.stopForeground(this@OperationService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return@collectLatest
                }
                val t = active.first()
                val title = "${t.kind.ing} ${t.title}"
                val text = buildString {
                    if (t.totalBytes > 0 && t.kind != OpKind.DELETE) {
                        append(com.filex.app.util.Format.size(t.doneBytes)).append(" of ").append(com.filex.app.util.Format.size(t.totalBytes))
                    } else if (t.totalItems > 0) append("${t.doneItems} of ${t.totalItems}")
                    t.progress?.let { append(" · ").append((it * 100).toInt()).append('%') }
                    if (t.currentName.isNotBlank() && t.currentName != t.title) append(" · ").append(t.currentName)
                    if (active.size > 1) append("  (+${active.size - 1} more)")
                }
                getSystemService(NotificationManager::class.java)?.notify(NOTIF_ID, build(title, text, t.progress, t.id))
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            val id = intent.getLongExtra(EXTRA_TASK, -1)
            if (id >= 0) (application as FilexApp).graph.operations.cancel(id)
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun build(title: String, text: String, progress: Float?, taskId: Long?) =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(title)
            .setContentText(text)
            .apply {
                if (taskId != null) addAction(
                    0, "Cancel",
                    PendingIntent.getService(
                        this@OperationService, taskId.toInt(),
                        Intent(this@OperationService, OperationService::class.java).setAction(ACTION_CANCEL).putExtra(EXTRA_TASK, taskId),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    ),
                )
            }
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setProgress(100, ((progress ?: 0f) * 100).toInt(), progress == null)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .build()

    companion object {
        private const val CHANNEL = "operations"
        private const val NOTIF_ID = 1001
        private const val ACTION_CANCEL = "com.filex.app.CANCEL_TASK"
        private const val EXTRA_TASK = "task"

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
        }
    }
}

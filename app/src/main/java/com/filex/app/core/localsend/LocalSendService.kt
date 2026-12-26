package com.filex.app.core.localsend

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.filex.app.FilexApp
import com.filex.app.MainActivity

/** Keeps filex reachable for LocalSend while "Receive" is on, also with the screen off. */
class LocalSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ls = (application as FilexApp).graph.localSend
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, "LocalSend", NotificationManager.IMPORTANCE_LOW),
        )
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("Ready to receive")
            .setContentText("Visible to LocalSend as \"${ls.settings.alias}\"")
            .setOngoing(true).setSilent(true)
            .setContentIntent(PendingIntent.getActivity(this, 31, Intent(this, MainActivity::class.java).putExtra(EXTRA_OPEN, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .addAction(0, "Stop", PendingIntent.getService(this, 32, Intent(this, LocalSendService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .build()
        runCatching {
            ServiceCompat.startForeground(this, 1301, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        }.onFailure { stopSelf(); return START_NOT_STICKY }
        ls.start()
        return START_NOT_STICKY
    }

    /** However it ends (the button, the notification, Android itself): nobody can reach this phone without the notification showing. */
    override fun onDestroy() {
        runCatching { (application as FilexApp).graph.localSend.stop() }
        super.onDestroy()
    }

    // Android 15 limits dataSync foreground services to 6 hours per day; stop cleanly instead of crashing.
    override fun onTimeout(startId: Int, fgsType: Int) {
        runCatching { (application as FilexApp).graph.localSend.stop() }
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    companion object {
        private const val CHANNEL = "localsend"
        private const val ACTION_STOP = "com.filex.app.localsend.STOP"
        const val EXTRA_OPEN = "filex.openLocalSend"
        fun start(c: Context) { runCatching { ContextCompat.startForegroundService(c, Intent(c, LocalSendService::class.java)) } }
        fun stop(c: Context) { runCatching { c.stopService(Intent(c, LocalSendService::class.java)) } }
    }
}

package com.filex.app.core.net.share

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.filex.app.FilexApp
import com.filex.app.MainActivity

/**
 * Runs "Share this phone" (FTP / SFTP servers) while it's on: a notification says where to connect and stops it.
 * Wi-Fi and the CPU stay awake meanwhile, so a transfer doesn't stall when the screen turns off.
 */
class ShareService : Service() {
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile private var worker: Thread? = null
    /** Stop was asked for: servers still starting are closed as soon as they're up. */
    @Volatile private var stopped = false

    override fun onBind(intent: Intent?): IBinder? = null

    private val share get() = (application as FilexApp).graph.share

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            shutDown()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, "Share this phone", NotificationManager.IMPORTANCE_LOW),
        )
        // Android requires the notification right away, before the servers are up.
        if (!foreground("Starting…")) {
            share.startFailed("Android didn't let filex start sharing just now. Open filex and try again.")
            stopSelf()
            return START_NOT_STICKY
        }
        stopped = false
        worker = Thread({
            try {
                share.startServers()
                if (stopped) { share.stopServers(); return@Thread }
                val st = share.state.value
                val where = st.addresses.firstOrNull()
                val text = if (where == null) "Connect this phone to Wi-Fi or turn on its hotspot"
                    else listOfNotNull(st.sftpPort?.let { "sftp://$where:$it" }, st.ftpPort?.let { "ftp://$where:$it" }).joinToString("  ·  ")
                foreground(text)
                hold()
            } catch (e: Exception) {
                shutDown()
            }
        }, "filex-share").apply { isDaemon = true; start() }
        return START_NOT_STICKY
    }

    private fun foreground(text: String): Boolean {
        val open = PendingIntent.getActivity(
            this, 41, Intent(this, MainActivity::class.java).putExtra(EXTRA_OPEN, true).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stop = PendingIntent.getService(this, 42, Intent(this, ShareService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle("Sharing this phone")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true).setSilent(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .build()
        return runCatching {
            ServiceCompat.startForeground(this, 1401, n, if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE else 0)
        }.isSuccess
    }

    private fun hold() {
        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm.createWifiLock(mode, "filex:share").apply { setReferenceCounted(false); acquire() }
        }
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "filex:share").apply { setReferenceCounted(false); acquire() }
        }
    }

    private fun shutDown() {
        stopped = true
        runCatching { share.stopServers() }
        runCatching { wifiLock?.release() }
        runCatching { wakeLock?.release() }
        wifiLock = null
        wakeLock = null
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    override fun onDestroy() {
        runCatching { share.stopServers() }
        runCatching { wifiLock?.release() }
        runCatching { wakeLock?.release() }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "share"
        private const val ACTION_STOP = "com.filex.app.share.STOP"
        const val EXTRA_OPEN = "filex.openShare"
        fun start(c: Context): Boolean = runCatching { ContextCompat.startForegroundService(c, Intent(c, ShareService::class.java)) }.isSuccess
        fun stop(c: Context) { runCatching { c.startService(Intent(c, ShareService::class.java).setAction(ACTION_STOP)) } }
    }
}

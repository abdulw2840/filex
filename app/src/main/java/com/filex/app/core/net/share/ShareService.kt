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
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.filex.app.FilexApp
import com.filex.app.MainActivity
import java.util.concurrent.Executors

/**
 * Runs "Share this phone" (FTP / SFTP servers) while it's on: a notification says where to connect and stops it.
 * Wi-Fi and the CPU stay awake meanwhile, so a transfer doesn't stall when the screen turns off.
 */
class ShareService : Service() {
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private val main = Handler(Looper.getMainLooper())
    /** Which start is the current one; 0 = stopped. Set on the main thread, so a stop always beats a start still under way. */
    @Volatile private var current = 0
    private var starts = 0

    override fun onBind(intent: Intent?): IBinder? = null

    private val share get() = (application as FilexApp).graph.share

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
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
        val me = ++starts
        current = me
        work.execute {
            if (current != me) return@execute
            val ok = runCatching { share.startServers() }.isSuccess
            main.post {
                // Stopped (or started again) meanwhile: onDestroy closes the servers, nothing is held.
                if (current != me) return@post
                if (!ok) { stopSelf(); return@post }
                told = where()
                foreground(told)
                hold()
                main.removeCallbacks(watch)
                main.postDelayed(watch, WATCH_MS)
            }
        }
        return START_NOT_STICKY
    }

    private var told = ""

    private fun where(): String {
        val st = share.state.value
        val at = st.addresses.firstOrNull() ?: return "Connect this phone to Wi-Fi or turn on its hotspot"
        return listOfNotNull(st.sftpPort?.let { "sftp://$at:$it" }, st.ftpPort?.let { "ftp://$at:$it" }).joinToString("  ·  ")
    }

    /** Another Wi-Fi, or the hotspot turned on: the notification says the address that works now. */
    private val watch = object : Runnable {
        override fun run() {
            val me = current
            if (me == 0) return
            work.execute {
                share.refreshAddresses()
                main.post {
                    if (current != me) return@post
                    where().let { if (it != told) { told = it; foreground(it) } }
                    main.postDelayed(this, WATCH_MS)
                }
            }
        }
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
        release()
        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            @Suppress("DEPRECATION")
            // Low latency only works with the screen on; full speed with it off is the older kind, until Android 14 dropped it.
            val mode = if (Build.VERSION.SDK_INT >= 34) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wm.createWifiLock(mode, "filex:share").apply { setReferenceCounted(false); acquire() }
        }
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "filex:share").apply { setReferenceCounted(false); acquire() }
        }
    }

    private fun release() {
        runCatching { wifiLock?.release() }
        runCatching { wakeLock?.release() }
        wifiLock = null
        wakeLock = null
    }

    /** Every way of stopping ends here (the button, the notification, Android itself). */
    override fun onDestroy() {
        current = 0
        main.removeCallbacks(watch)
        release()
        val share = share
        share.stopping()
        // After a start still under way, so its servers are closed too.
        work.execute { share.stopServers() }
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL = "share"
        private const val WATCH_MS = 15_000L
        /**
         * Servers start and stop here, one after the other: never on the main thread, never at the same time. One for all
         * instances of the service: stopped and started again quickly, the old one's stop must not hit the new servers.
         */
        private val work = Executors.newSingleThreadExecutor { Thread(it, "filex-share").apply { isDaemon = true } }
        private const val ACTION_STOP = "com.filex.app.share.STOP"
        const val EXTRA_OPEN = "filex.openShare"
        fun start(c: Context): Boolean = runCatching { ContextCompat.startForegroundService(c, Intent(c, ShareService::class.java)) }.isSuccess
        /** Allowed at any time, also with filex in the background. */
        fun stop(c: Context) { runCatching { c.stopService(Intent(c, ShareService::class.java)) } }
    }
}

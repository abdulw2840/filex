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
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.filex.app.FilexApp
import com.filex.app.MainActivity
import com.filex.app.util.Format
import com.filex.app.util.PlainText
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Keeps filex reachable for LocalSend while "Receive" is on, also with the screen off. */
class LocalSendService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val ls = (application as FilexApp).graph.localSend
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_ANSWER) {
            // Only the offer this notification was about: a newer one hasn't been read yet.
            Offers.open.value?.takeIf { it.id == intent.getStringExtra(EXTRA_OFFER) }?.let { Offers.answer(it, intent.getBooleanExtra(EXTRA_ACCEPT, false)) }
            if (!ls.running.value) stopSelf()
            return START_NOT_STICKY
        }
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)?.apply {
            createNotificationChannel(NotificationChannel(CHANNEL, "LocalSend", NotificationManager.IMPORTANCE_LOW))
            createNotificationChannel(NotificationChannel(CHANNEL_OFFERS, "LocalSend requests", NotificationManager.IMPORTANCE_HIGH))
        }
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
        // Someone wants to send something while filex isn't on the screen: the notification asks.
        if (asking == null) asking = scope.launch {
            combine(Offers.open, Offers.onScreen) { o, seen -> o.takeIf { !seen } }.collect(::ask)
        }
        return START_NOT_STICKY
    }

    private val scope = MainScope()
    private var asking: Job? = null

    private fun ask(o: Offer?) {
        val nm = NotificationManagerCompat.from(this)
        if (o == null) { nm.cancel(OFFER_ID); return }
        val open = PendingIntent.getActivity(
            this, 33, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        fun answer(accept: Boolean) = PendingIntent.getService(
            this, if (accept) 34 else 35,
            Intent(this, LocalSendService::class.java).setAction(ACTION_ANSWER).putExtra(EXTRA_OFFER, o.id).putExtra(EXTRA_ACCEPT, accept),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(this, CHANNEL_OFFERS)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(if (o.isText) "Message from ${o.sender.alias}" else "${o.sender.alias} wants to send you ${o.files.size} file${if (o.files.size == 1) "" else "s"}")
            .setContentText(
                when {
                    o.isText -> "Tap to read it"
                    o.doubtful -> "Couldn't prove which device it is. Tap to look."
                    else -> Format.size(o.files.sumOf { it.size }) + " · " + PlainText.line(o.files.first().name, 60)
                },
            )
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setContentIntent(open)
            // The sender gives up after about two minutes.
            .setTimeoutAfter(110_000)
            .apply {
                if (!o.isText) {
                    addAction(0, "Decline", answer(false))
                    if (!o.doubtful) addAction(0, "Accept", answer(true))
                }
            }
            .build()
        try { nm.notify(OFFER_ID, n) } catch (e: SecurityException) { android.util.Log.w("filex", "Notifications aren't allowed", e) }
    }

    /** However it ends (the button, the notification, Android itself): nobody can reach this phone without the notification showing. */
    override fun onDestroy() {
        scope.cancel()
        runCatching { (application as FilexApp).graph.localSend.stop() }
        runCatching { NotificationManagerCompat.from(this).cancel(OFFER_ID) }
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
        private const val CHANNEL_OFFERS = "localsend-requests"
        private const val OFFER_ID = 1302
        private const val ACTION_STOP = "com.filex.app.localsend.STOP"
        private const val ACTION_ANSWER = "com.filex.app.localsend.ANSWER"
        private const val EXTRA_OFFER = "offer"
        private const val EXTRA_ACCEPT = "accept"
        const val EXTRA_OPEN = "filex.openLocalSend"
        fun start(c: Context) { runCatching { ContextCompat.startForegroundService(c, Intent(c, LocalSendService::class.java)) } }
        fun stop(c: Context) { runCatching { c.stopService(Intent(c, LocalSendService::class.java)) } }
    }
}

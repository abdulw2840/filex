package com.filex.app.core.update

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import androidx.core.app.NotificationCompat
import com.filex.app.BuildConfig
import com.filex.app.FilexApp
import com.filex.app.MainActivity
import com.filex.app.R
import com.filex.app.core.apps.ApkBundle
import com.filex.app.core.apps.Installer
import com.filex.app.core.apps.RootShell
import com.filex.app.core.fs.SpaceGuard
import com.filex.app.core.ops.OpKind
import com.filex.app.core.ops.TaskContext
import com.filex.app.core.recorder.RecorderService
import com.filex.app.util.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest

/**
 * Downloads a new filex and installs it, all from the update pop-up. It runs as a normal background task, so it goes on
 * when the pop-up is hidden or filex is left. Installing closes filex (Android does that to every app it replaces), so it
 * waits for other tasks, a recording and unsaved work first. With root or Shizuku nothing is asked and filex opens again.
 */
object UpdateInstall {
    const val ORIGIN = "update"
    internal const val DIR = "update"
    private const val DAY = 24L * 60 * 60 * 1000

    private val _task = MutableStateFlow<Long?>(null)
    /** The task that updates filex; its progress is in the task list. */
    val task: StateFlow<Long?> = _task.asStateFlow()

    private val _canForce = MutableStateFlow(false)
    /** It waits for something only the user can decide about (unsaved text, an open terminal, shared files): [now] doesn't wait any longer. */
    val canForce: StateFlow<Boolean> = _canForce.asStateFlow()
    private val force = MutableStateFlow(false)
    fun now() { force.value = true }

    /** The title of a page with work that would be lost when filex closes; set by the open screen. */
    @Volatile var unsaved: () -> String? = { null }

    /** What the download can't do anything about: trying again wouldn't help. */
    private class Refused(message: String) : Exception(message)

    fun start(context: Context, r: Updates.Release) {
        val url = r.apkUrl ?: return
        val app = context.applicationContext as FilexApp
        if (app.graph.operations.tasks.value.any { it.origin == ORIGIN && it.isActive }) return
        // The last try that didn't work out.
        _task.value?.let(app.graph.operations::dismiss)
        force.value = false
        _canForce.value = false
        _task.value = app.graph.operations.custom(OpKind.UPDATE, "filex ${r.version}", null, origin = ORIGIN) {
            try {
                val apk = download(app, r, url, this)
                check(app, apk)
                waitForOthers(app, this)
                install(app, r, apk, this)
            } finally {
                _canForce.value = false
            }
        }
    }

    // ------------------------------------------------------------------------------------------ download

    private suspend fun download(app: Context, r: Updates.Release, url: String, task: TaskContext): File {
        val dir = File(app.cacheDir, DIR).apply { mkdirs() }
        val name = "filex-" + r.version.filter { it.isLetterOrDigit() || it == '.' || it == '-' }.take(40)
        val apk = File(dir, "$name.apk")
        val part = File(dir, "$name.part")
        dir.listFiles()?.filter { it != apk && it != part }?.forEach { it.delete() }
        // Once for the download, once more for the copy that Android installs from.
        val need = r.apkSize * 2 - part.length() - apk.length()
        if (dir.usableSpace < need + SpaceGuard.RESERVE) throw IOException("Not enough free space (${Format.size(need)} needed)")
        task.setTotals(1, r.apkSize)
        var shown = 0L
        fun show(total: Long) { task.progressBytes(total - shown); shown = total }
        fun startAt(total: Long) { task.alreadyThere(total - shown); shown = total }
        if (apk.isFile) {
            if (whole(apk, r)) { startAt(apk.length()); return apk }
            apk.delete()
        }
        var tries = 0
        while (true) {
            val before = part.length()
            try {
                fetch(url, part, r.apkSize, ::startAt, ::show)
                break
            } catch (e: IOException) {
                // Cancelling closes the connection, which looks like an error here.
                currentCoroutineContext().ensureActive()
                if (part.length() > before) tries = 0
                if (++tries > 5) throw IOException(reason(e))
                task.status("${reason(e)}. Trying again…")
                delay(1500L * tries)
                task.status("")
            }
        }
        if (!whole(part, r)) { part.delete(); throw IOException("The download came out damaged. Try again") }
        if (!part.renameTo(apk)) throw IOException("The download couldn't be stored")
        return apk
    }

    private fun reason(e: IOException) = when (e) {
        is UnknownHostException -> "No internet connection"
        is SocketTimeoutException -> "GitHub didn't answer in time"
        is javax.net.ssl.SSLException -> "The secure connection failed"
        else -> "The connection was lost"
    }

    /** Goes on where [part] ends; what's there already isn't fetched again. */
    private suspend fun fetch(url: String, part: File, size: Long, startAt: (Long) -> Unit, show: (Long) -> Unit) = coroutineScope {
        val conn = URL(url).openConnection() as HttpURLConnection
        // A read that hangs is ended at once when the update is cancelled.
        val guard = launch { try { awaitCancellation() } finally { runCatching { conn.disconnect() } } }
        try {
            var have = part.length()
            conn.connectTimeout = 15_000
            conn.readTimeout = 30_000
            conn.setRequestProperty("User-Agent", "filex-update")
            conn.setRequestProperty("Accept-Encoding", "identity")
            if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
            val code = conn.responseCode
            val goesOn = code == 206 && conn.getHeaderField("Content-Range").orEmpty().startsWith("bytes $have-")
            when {
                goesOn -> Unit
                code == 200 || code == 206 && have == 0L -> have = 0L
                // Nothing left to send, or another file than before: the check afterwards, or a fresh start, sorts it out.
                code == 416 -> { if (size > 0 && have == size) return@coroutineScope; part.delete(); throw IOException("starting over") }
                code == 206 -> { part.delete(); throw IOException("starting over") }
                code >= 500 || code == 429 -> throw IOException("error $code")
                else -> throw Refused("GitHub answered with error $code")
            }
            startAt(have)
            conn.inputStream.use { input ->
                FileOutputStream(part, goesOn).use { out ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        have += n
                        if (size in 1 until have) throw Refused("The download is bigger than it should be")
                        show(have)
                    }
                    out.fd.sync()
                }
            }
            if (size > 0 && have < size) throw IOException("cut short")
        } finally {
            guard.cancel()
            runCatching { conn.disconnect() }
        }
    }

    /** All of it, and exactly what GitHub says it is. */
    private fun whole(f: File, r: Updates.Release): Boolean {
        if (r.apkSize > 0 && f.length() != r.apkSize) return false
        val want = r.sha256 ?: return f.length() > 0
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val buf = ByteArray(256 * 1024); while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) } == want
    }

    /** It has to be filex, and newer. That it was signed by the same hand is checked by Android itself. */
    private fun check(app: Context, apk: File) {
        val info = app.packageManager.getPackageArchiveInfo(apk.path, 0)
        val code = info?.let { if (android.os.Build.VERSION.SDK_INT >= 28) it.longVersionCode else @Suppress("DEPRECATION") it.versionCode.toLong() } ?: 0L
        if (info?.packageName != app.packageName || code <= BuildConfig.VERSION_CODE) {
            apk.delete()
            throw IOException("The downloaded file isn't a newer filex, so it wasn't installed")
        }
    }

    // ------------------------------------------------------------------------------------------ install

    private suspend fun waitForOthers(app: FilexApp, task: TaskContext) {
        var said: String? = null
        while (true) {
            currentCoroutineContext().ensureActive()
            val other = app.graph.operations.tasks.value.firstOrNull { it.origin != ORIGIN && it.isActive }
            val page = unsaved()
            val (why, user) = when {
                other != null -> "Downloaded. Waiting for this to finish: ${other.headline}" to false
                RecorderService.state.value.recording -> "Downloaded. Waiting for your recording to end" to false
                force.value -> null to false
                page != null -> "Downloaded. \"$page\" isn't saved yet, and filex has to close to update" to true
                app.graph.terminals.sessions.toList().any { it.exit.value == null } -> "Downloaded. A terminal is still open, and filex has to close to update" to true
                runCatching { app.graph.share.state.value.running }.getOrDefault(false) -> "Downloaded. You're sharing files with other devices, and filex has to close to update" to true
                else -> null to false
            }
            _canForce.value = user
            if (why == null) return
            if (why != said) { task.status(why); said = why }
            delay(700)
        }
    }

    private suspend fun install(app: FilexApp, r: Updates.Release, apk: File, task: TaskContext) {
        task.status("Installing… filex closes for a moment")
        // The download filled the bar; installing isn't counted on top of it.
        val quiet = object : TaskContext by task {
            override fun setTotals(items: Int, bytes: Long) = Unit
            override fun progressBytes(n: Long) = Unit
            override fun step(name: String) = Unit
            override fun status(text: String) = Unit
        }
        val bundle = ApkBundle.read(apk)
        val helper = RootShell.mode()
        // What happens next is done by the new filex: this one is ended in the middle of installing.
        UpdatedReceiver.expect(app, r.version, reopen = visible(), helper)
        try {
            if (helper != RootShell.Mode.NONE) {
                try {
                    Installer.install(app, bundle, bundle.parts, app.packageName, "filex", useRoot = true, quiet)
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("filex", "Updating through $helper didn't work, asking Android", e)
                }
            }
            coroutineScope {
                val failed = async(start = CoroutineStart.UNDISPATCHED) { Installer.results.first { it.startsWith("Install failed") } }
                try {
                    Installer.install(app, bundle, bundle.parts, app.packageName, "filex", useRoot = false, quiet)
                    task.status("Android is installing it. Confirm if it asks")
                    throw IOException(withTimeoutOrNull(10 * 60_000L) { failed.await() } ?: "Android didn't finish the update. Try again")
                } finally {
                    failed.cancel()
                }
            }
        } catch (e: Throwable) {
            UpdatedReceiver.forget(app)
            throw e
        }
    }

    /** filex is on the screen right now. */
    private fun visible(): Boolean {
        val i = ActivityManager.RunningAppProcessInfo()
        ActivityManager.getMyMemoryState(i)
        return i.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
    }

    /** Downloads nobody went on with. */
    fun sweep(context: Context) {
        val now = System.currentTimeMillis()
        File(context.cacheDir, DIR).listFiles()?.filter { now - it.lastModified() > 3 * DAY }?.forEach { it.delete() }
    }
}

/** The first thing a freshly updated filex does: it opens again where it was open, or says that it's been updated. */
class UpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val p = prefs(context)
        val version = p.getString("installing", null) ?: return
        val reopen = p.getBoolean("reopen", false)
        val helper = p.getString("helper", null)
        forget(context)
        val app = context.applicationContext
        val pending = goAsync()
        Thread {
            try {
                File(app.cacheDir, UpdateInstall.DIR).deleteRecursively()
                if (version != BuildConfig.VERSION_NAME) return@Thread
                if (reopen && open(app, helper)) {
                    Handler(Looper.getMainLooper()).postDelayed({ Toast.makeText(app, app.getString(R.string.update_done, version), Toast.LENGTH_LONG).show() }, 1500)
                } else notify(app, version)
            } catch (e: Exception) {
                android.util.Log.w("filex", "After the update", e)
            } finally {
                pending.finish()
            }
        }.start()
    }

    /** Android doesn't let an app open itself from the background, but root and Shizuku can do it. */
    private fun open(app: Context, helper: String?): Boolean {
        val cmd = "am start -n ${app.packageName}/${MainActivity::class.java.name}"
        return when (helper) {
            // Asked directly: whether root is switched on in Settings isn't read yet this early, but it was a moment ago.
            RootShell.Mode.ROOT.name -> RootShell.present() && com.topjohnwu.superuser.Shell.cmd(cmd).exec().isSuccess
            RootShell.Mode.SHIZUKU.name -> {
                var n = 0
                while (!RootShell.hasShizuku() && n++ < 12) Thread.sleep(250)
                RootShell.hasShizuku() && RootShell.shizukuExec(cmd).isSuccess
            }
            else -> false
        }
    }

    private fun notify(app: Context, version: String) {
        val nm = app.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel("updates", "Updates", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            app, 0, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        runCatching {
            nm.notify(
                7001,
                NotificationCompat.Builder(app, "updates").setSmallIcon(android.R.drawable.stat_sys_download_done)
                    .setContentTitle(app.getString(R.string.update_done, version)).setContentText(app.getString(R.string.update_done_open))
                    .setAutoCancel(true).setContentIntent(open).build(),
            )
        }
    }

    companion object {
        private fun prefs(c: Context) = c.getSharedPreferences("update_install", Context.MODE_PRIVATE)
        /** Written down for certain before filex is ended. */
        internal fun expect(c: Context, version: String, reopen: Boolean, helper: RootShell.Mode) {
            prefs(c).edit().putString("installing", version).putBoolean("reopen", reopen).putString("helper", helper.name).commit()
        }
        internal fun forget(c: Context) { prefs(c).edit().clear().commit() }
    }
}

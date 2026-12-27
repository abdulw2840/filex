package com.filex.app.core.apps

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Environment
import com.filex.app.core.ops.TaskContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.io.File

/**
 * Installs an [ApkBundle] selection. Two paths:
 *  - PackageInstaller session (no root; Android shows its confirm dialog)
 *  - root: `pm install-create / install-write / install-commit` (silent)
 * OBB files from XAPKs are copied to Android/obb/<package>/.
 */
object Installer {
    private val _results = MutableSharedFlow<String>(extraBufferCapacity = 8)
    /** Final install outcomes ("Installed X", "Install failed: …") for the UI to show. */
    val results = _results.asSharedFlow()

    internal fun report(msg: String) { _results.tryEmit(msg) }

    suspend fun install(
        context: Context,
        bundle: ApkBundle,
        selection: List<BundlePart>,
        pkg: String,
        label: String,
        useRoot: Boolean,
        task: TaskContext,
    ) {
        val apks = selection.filter { it.isApk }
        val obbs = selection.filter { it.kind == BundlePart.Kind.OBB }
        task.setTotals(selection.size, selection.sumOf { it.size })
        require(pkg.matches(Regex("[A-Za-z0-9_.]+"))) { "Odd package name" }
        val here = runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
        if (useRoot) {
            // The game's data only once the app is really there: a failed install leaves nothing behind.
            installWithRoot(context, bundle, apks, pkg, label, task)
            if (obbs.isNotEmpty()) copyObbs(context, bundle, obbs, pkg, task)
        } else {
            // Android finishes this one later, on its own: the data has to be there before the app is first opened.
            val made = if (obbs.isNotEmpty()) copyObbs(context, bundle, obbs, pkg, task) else emptyList()
            try {
                installWithSession(context, bundle, apks, pkg, label, task, if (here) emptyList() else made)
            } catch (e: Throwable) {
                if (!here) dropObbs(made)
                throw e
            }
        }
    }

    /** Data files copied for an app that then wasn't installed. */
    internal fun dropObbs(paths: List<String>) {
        paths.forEach { runCatching { File(it).delete() } }
        // Only goes when nothing else is in it.
        paths.firstOrNull()?.let { File(it).parentFile?.delete() }
    }

    /** Through filex's file layer, so root or Shizuku helps where Android doesn't let filex into Android/obb. Returns the files made. */
    private suspend fun copyObbs(context: Context, bundle: ApkBundle, obbs: List<BundlePart>, pkg: String, task: TaskContext): List<String> {
        val fs = (context.applicationContext as com.filex.app.FilexApp).graph.fs
        val dir = "${com.filex.app.core.fs.StorageRoots.internal}/Android/obb/$pkg"
        val need = obbs.sumOf { it.size.coerceAtLeast(0) }
        val free = Environment.getExternalStorageDirectory().usableSpace
        if (free in 1 until need + com.filex.app.core.fs.SpaceGuard.RESERVE) {
            throw java.io.IOException("Not enough free space for the app's data (${com.filex.app.util.Format.size(need)} needed)")
        }
        fs.mkdirs(dir)
        val made = ArrayList<String>()
        for (o in obbs) {
            task.status("OBB: ${o.name}")
            val dest = "$dir/${o.name}"
            val part = "$dir/" + com.filex.app.util.FileNames.temp(o.name, "filex-part")
            try {
                copy(bundle, o, fs.openWrite(part), task)
                if (!fs.replace(part, dest)) throw java.io.IOException("Couldn't put ${o.name} in place")
            } catch (e: Throwable) {
                runCatching { fs.deleteSingle(part) }
                throw e
            }
            made += dest
            task.step(o.name)
        }
        task.touched(dir)
        return made
    }

    private suspend fun copy(bundle: ApkBundle, part: BundlePart, out: java.io.OutputStream, task: TaskContext, sync: ((java.io.OutputStream) -> Unit)? = null) {
        val buf = ByteArray(256 * 1024)
        bundle.open(part).use { input ->
            out.use { o ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n)
                    task.progressBytes(n.toLong())
                }
                sync?.invoke(o)
            }
        }
    }

    private suspend fun installWithSession(
        context: Context, bundle: ApkBundle, apks: List<BundlePart>, pkg: String, label: String, task: TaskContext, undo: List<String>,
    ) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(pkg)
            setSize(apks.sumOf { it.size })
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = installer.createSession(params)
        val session = installer.openSession(id)
        var committed = false
        try {
            for ((i, part) in apks.withIndex()) {
                task.status(part.name)
                val out = session.openWrite("${i}_${part.name}", 0, part.size)
                copy(bundle, part, out, task) { session.fsync(it) }
                task.step(part.name)
            }
            task.status("Waiting for Android to finish installing…")
            val intent = Intent(context, InstallResultReceiver::class.java)
                .setPackage(context.packageName)
                .putExtra(InstallResultReceiver.EXTRA_LABEL, label)
                .putExtra(InstallResultReceiver.EXTRA_UNDO, undo.toTypedArray())
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
            committed = true
        } finally {
            if (!committed) runCatching { session.abandon() }
            session.close()
        }
    }

    private suspend fun installWithRoot(context: Context, bundle: ApkBundle, apks: List<BundlePart>, pkg: String, label: String, task: TaskContext) {
        // Copied into filex's private cache first, a plain APK too: on shared storage another app could swap the file
        // between what was shown and what gets installed. Root reads it there; for Shizuku filex sends it over itself.
        val root = RootShell.available()
        val need = apks.sumOf { it.size.coerceAtLeast(0) }
        if (context.cacheDir.usableSpace < need + com.filex.app.core.fs.SpaceGuard.RESERVE) {
            throw java.io.IOException("Not enough free space to install (${com.filex.app.util.Format.size(need)} needed)")
        }
        val stage = File(context.cacheDir, "install_${System.nanoTime()}").apply { mkdirs() }
        try {
            val files = apks.mapIndexed { i, part ->
                task.status(part.name)
                val f = File(stage, "${i}_${part.name}")
                copy(bundle, part, f.outputStream(), task)
                task.step(part.name)
                f
            }
            // The base (or the only) APK must still be the app that was shown.
            val base = files[apks.indexOfFirst { it.kind == BundlePart.Kind.BASE }.coerceAtLeast(0)]
            val now = context.packageManager.getPackageArchiveInfo(base.path, 0)?.packageName
            if (now != null && now != pkg) error("The file changed since it was opened (it's $now now). Open it again")
            task.status(if (root) "Installing with root…" else "Installing with Shizuku…")
            val total = files.sumOf { it.length() }
            val create = RootShell.run("pm install-create -r -d -S $total")
            val sid = Regex("\\[(\\d+)]").find(create.out.joinToString(" "))?.groupValues?.get(1)
                ?: error("pm install-create failed: ${create.message}")
            var committed = false
            try {
                files.forEachIndexed { i, f ->
                    currentCoroutineContext().ensureActive()
                    // The system can't open filex's files itself, so the APK is streamed in ("-") instead of giving pm the path.
                    val write = "pm install-write -S ${f.length()} $sid ${i}_split.apk -"
                    val w = if (root) RootShell.run("cat ${RootShell.q(f.path)} | $write") else RootShell.shizukuFeed(write, f.inputStream())
                    if (!w.ok) error("pm install-write failed: ${w.message}")
                }
                val commit = RootShell.run("pm install-commit $sid")
                if (!commit.ok || !commit.out.joinToString(" ").contains("Success")) error("Install failed: ${commit.message}")
                committed = true
            } finally {
                if (!committed) RootShell.run("pm install-abandon $sid")
            }
            report("Installed $label")
        } finally {
            stage.deleteRecursively()
        }
    }
}

/** Receives PackageInstaller session results; launches the system confirm screen when needed. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val label = intent.getStringExtra(EXTRA_LABEL) ?: "app"
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { runCatching { context.startActivity(it) } }
            }
            PackageInstaller.STATUS_SUCCESS -> Installer.report("Installed $label")
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "error $status"
                intent.getStringArrayExtra(EXTRA_UNDO)?.takeIf { it.isNotEmpty() }?.let { undo ->
                    val pending = goAsync()
                    Thread { try { Installer.dropObbs(undo.toList()) } finally { pending.finish() } }.start()
                }
                Installer.report(
                    if (msg.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") || msg.contains("signatures do not match", true))
                        "Install failed: signature differs from the installed app — uninstall it first"
                    else "Install failed: $msg",
                )
            }
        }
    }

    companion object { const val EXTRA_LABEL = "label"; const val EXTRA_UNDO = "undo" }
}

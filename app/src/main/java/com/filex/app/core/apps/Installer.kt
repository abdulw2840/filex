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
        if (obbs.isNotEmpty()) copyObbs(bundle, obbs, pkg, task)
        if (useRoot) installWithRoot(context, bundle, apks, label, task) else installWithSession(context, bundle, apks, pkg, label, task)
    }

    private suspend fun copyObbs(bundle: ApkBundle, obbs: List<BundlePart>, pkg: String, task: TaskContext) {
        val dir = File(Environment.getExternalStorageDirectory(), "Android/obb/$pkg").apply { mkdirs() }
        for (o in obbs) {
            task.status("OBB: ${o.name}")
            copy(bundle, o, File(dir, o.name).outputStream(), task)
            task.step(o.name)
        }
        task.touched(dir.path)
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
        context: Context, bundle: ApkBundle, apks: List<BundlePart>, pkg: String, label: String, task: TaskContext,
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
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            session.commit(PendingIntent.getBroadcast(context, id, intent, flags).intentSender)
            committed = true
        } finally {
            if (!committed) runCatching { session.abandon() }
            session.close()
        }
    }

    private suspend fun installWithRoot(context: Context, bundle: ApkBundle, apks: List<BundlePart>, label: String, task: TaskContext) {
        // Stage parts where root's `pm` can read them, then stream them into a pm session.
        // Shizuku's shell user can't read filex's private cache, but it can read the app's folder on shared storage.
        // Real root can read filex's private cache, so nothing else can swap the files while they wait. Shizuku's shell
        // user can't, so there the shared app folder is still used.
        val stageBase = if (RootShell.available()) context.cacheDir else (context.externalCacheDir ?: context.cacheDir)
        val stage = File(stageBase, "install_${System.nanoTime()}").apply { mkdirs() }
        try {
            val files = apks.mapIndexed { i, part ->
                task.status(part.name)
                val f = File(stage, "${i}_${part.name}")
                if (!bundle.isBundle) {
                    // Plain APK: no need to copy, root can read it in place.
                    task.progressBytes(part.size)
                    task.step(part.name)
                    return@mapIndexed bundle.file
                }
                copy(bundle, part, f.outputStream(), task)
                task.step(part.name)
                f
            }
            task.status("Installing with root…")
            val total = files.sumOf { it.length() }
            val create = RootShell.run("pm install-create -r -d -S $total")
            val sid = Regex("\\[(\\d+)]").find(create.out.joinToString(" "))?.groupValues?.get(1)
                ?: error("pm install-create failed: ${create.message}")
            files.forEachIndexed { i, f ->
                // The system can't open files in shared storage (FUSE, SELinux), so stream the APK in
                // through stdin ("-") instead of giving pm the path.
                val w = RootShell.run("cat ${RootShell.q(f.path)} | pm install-write -S ${f.length()} $sid ${i}_split.apk -")
                if (!w.ok) { RootShell.run("pm install-abandon $sid"); error("pm install-write failed: ${w.message}") }
            }
            val commit = RootShell.run("pm install-commit $sid")
            val text = commit.out.joinToString(" ")
            if (!commit.ok || !text.contains("Success")) {
                RootShell.run("pm install-abandon $sid")
                error("Install failed: ${commit.message}")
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
                Installer.report(
                    if (msg.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") || msg.contains("signatures do not match", true))
                        "Install failed: signature differs from the installed app — uninstall it first"
                    else "Install failed: $msg",
                )
            }
        }
    }

    companion object { const val EXTRA_LABEL = "label" }
}

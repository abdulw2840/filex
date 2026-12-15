package com.filex.app.core.apps

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import java.io.File

enum class AppState { INSTALLED, HIDDEN, REMOVED }

data class AppEntry(
    val pkg: String,
    val label: String,
    val versionName: String,
    val versionCode: Long,
    val system: Boolean,
    val enabled: Boolean,
    val state: AppState,
    val apks: List<String>,
    val apkSize: Long,
    val installed: Long,
    val updated: Long,
    val targetSdk: Int,
    val dataDir: String?,
) {
    val frozen: Boolean get() = !enabled
    val isSplit: Boolean get() = apks.size > 1
}

/** Reads installed (and hidden / removed-for-user) packages. Blocking: call from IO. */
object AppRepository {
    @Suppress("DEPRECATION")
    fun load(context: Context): List<AppEntry> {
        val pm = context.packageManager
        val all = PackageManager.MATCH_UNINSTALLED_PACKAGES or PackageManager.MATCH_DISABLED_COMPONENTS or
            PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS
        val visible = pm.getInstalledPackages(0).mapTo(HashSet()) { it.packageName }
        return pm.getInstalledPackages(all).mapNotNull { pi ->
            val ai = pi.applicationInfo ?: return@mapNotNull null
            val installedForUser = (ai.flags and ApplicationInfo.FLAG_INSTALLED) != 0
            val state = when {
                !installedForUser -> AppState.REMOVED
                pi.packageName !in visible -> AppState.HIDDEN
                else -> AppState.INSTALLED
            }
            entry(pm, pi, ai, state)
        }
    }

    fun get(context: Context, pkg: String): AppEntry? = runCatching {
        val pm = context.packageManager
        val pi = pm.getPackageInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES or PackageManager.MATCH_DISABLED_COMPONENTS)
        entry(pm, pi, pi.applicationInfo!!, AppState.INSTALLED)
    }.getOrNull()

    @Suppress("DEPRECATION")
    private fun entry(pm: PackageManager, pi: PackageInfo, ai: ApplicationInfo, state: AppState): AppEntry {
        val apks = listOfNotNull(ai.sourceDir) + (ai.splitSourceDirs?.toList() ?: emptyList())
        return AppEntry(
            pkg = pi.packageName,
            label = runCatching { ai.loadLabel(pm).toString() }.getOrDefault(pi.packageName),
            versionName = pi.versionName ?: "",
            versionCode = if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong(),
            system = (ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0,
            enabled = ai.enabled,
            state = state,
            apks = apks,
            apkSize = apks.sumOf { runCatching { File(it).length() }.getOrDefault(0L) },
            installed = pi.firstInstallTime,
            updated = pi.lastUpdateTime,
            targetSdk = ai.targetSdkVersion,
            dataDir = ai.dataDir,
        )
    }
}

/** Root-backed package actions. Each returns a short user-facing result. Blocking: call from IO. */
object AppActions {
    private fun q(s: String) = RootShell.q(s)
    private fun cmd(c: String, ok: String): String {
        val r = RootShell.run(c)
        return if (r.ok && r.out.none { it.contains("Failure", true) || it.contains("Error", true) }) ok else r.message
    }

    fun freeze(pkg: String) = cmd("pm disable-user --user 0 ${q(pkg)}", "Frozen")
    fun unfreeze(pkg: String) = cmd("pm enable --user 0 ${q(pkg)}", "Unfrozen")
    fun hide(pkg: String) = cmd("pm hide --user 0 ${q(pkg)}", "Hidden")
    fun unhide(pkg: String) = cmd("pm unhide --user 0 ${q(pkg)}", "Unhidden")
    fun forceStop(pkg: String) = cmd("am force-stop ${q(pkg)}", "Stopped")
    fun clearData(pkg: String) = cmd("pm clear ${q(pkg)}", "Data cleared")

    fun clearCache(pkg: String): String {
        val p = q(pkg)
        val r = RootShell.run(
            "rm -rf /data/data/$p/cache/* /data/data/$p/code_cache/* " +
                "/data/user_de/0/$p/cache/* /data/user_de/0/$p/code_cache/* " +
                "/sdcard/Android/data/$p/cache/* 2>/dev/null; true",
        )
        return if (r.ok) "Cache cleared" else r.message
    }

    /** User app: full uninstall. System app: removed for user 0 only (restorable with [restore]). */
    fun uninstall(app: AppEntry, keepData: Boolean = false): String {
        val k = if (keepData) "-k " else ""
        return if (app.system) cmd("pm uninstall $k--user 0 ${q(app.pkg)}", "Removed for this user (restorable)")
        else cmd("pm uninstall $k${q(app.pkg)}", "Uninstalled")
    }

    /** Brings back a system app removed with "pm uninstall --user 0". */
    fun restore(pkg: String) = cmd("cmd package install-existing ${q(pkg)}", "Restored")
}

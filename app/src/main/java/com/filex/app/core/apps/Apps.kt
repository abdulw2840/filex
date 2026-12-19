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
        // Names and APK sizes are read for hundreds of apps: several at once (PackageManager is thread-safe).
        val list = pm.getInstalledPackages(all).parallelStream().map { pi ->
            val ai = pi.applicationInfo ?: return@map null
            val installedForUser = (ai.flags and ApplicationInfo.FLAG_INSTALLED) != 0
            val state = when {
                !installedForUser -> AppState.REMOVED
                pi.packageName !in visible -> AppState.HIDDEN
                else -> AppState.INSTALLED
            }
            entry(pm, pi, ai, state)
        }.collect(java.util.stream.Collectors.toList()).filterNotNull()
        return refineWithRoot(list)
    }

    /**
     * PackageManager gives ordinary apps a fuzzy view of hidden / removed-for-user packages
     * (and may report no APK paths, hence "0 B"). With root, ask the system directly for those.
     */
    private fun refineWithRoot(list: List<AppEntry>): List<AppEntry> {
        val odd = list.filter { it.state != AppState.INSTALLED || it.apkSize == 0L }
        if (odd.isEmpty() || !RootShell.privileged()) return list
        val script = odd.joinToString("; ") { a ->
            val p = RootShell.q(a.pkg)
            "echo '##${a.pkg}'; dumpsys package $p | grep -m1 -E '^ +User 0:'; " +
                "for f in ${'$'}(pm path $p 2>/dev/null | sed 's/^package://'); do echo \"@@${'$'}f ${'$'}(stat -c %s \"${'$'}f\" 2>/dev/null)\"; done"
        }
        val out = runCatching { RootShell.run(script).out }.getOrNull() ?: return list
        data class Info(var installed: Boolean? = null, var hidden: Boolean? = null, var enabled: Int? = null, val apks: MutableList<Pair<String, Long>> = ArrayList())
        val info = HashMap<String, Info>()
        var cur: Info? = null
        for (line in out) {
            when {
                line.startsWith("##") -> cur = Info().also { info[line.removePrefix("##").trim()] = it }
                line.trimStart().startsWith("User 0:") -> cur?.apply {
                    installed = Regex("installed=(true|false)").find(line)?.groupValues?.get(1)?.toBoolean()
                    hidden = Regex("hidden=(true|false)").find(line)?.groupValues?.get(1)?.toBoolean()
                    enabled = Regex("enabled=(\\d)").find(line)?.groupValues?.get(1)?.toIntOrNull()
                }
                line.startsWith("@@") -> cur?.apks?.add(line.removePrefix("@@").substringBeforeLast(' ') to (line.substringAfterLast(' ').toLongOrNull() ?: 0L))
            }
        }
        return list.map { a ->
            val i = info[a.pkg] ?: return@map a
            val state = when {
                i.installed == false -> AppState.REMOVED
                i.hidden == true -> AppState.HIDDEN
                i.installed == true -> AppState.INSTALLED
                else -> a.state
            }
            // enabled: 0 default, 1 enabled, 2 disabled, 3 disabled-user, 4 disabled-until-used
            val enabled = i.enabled?.let { it == 0 || it == 1 } ?: a.enabled
            val apks = if (i.apks.isNotEmpty()) i.apks.map { it.first } else a.apks
            val size = if (i.apks.isNotEmpty()) i.apks.sumOf { it.second } else a.apkSize
            a.copy(state = state, enabled = enabled, apks = apks, apkSize = size)
        }
    }

    /** One app with its current state (installed / hidden / removed for this user), or null if it's gone. */
    fun get(context: Context, pkg: String): AppEntry? = runCatching {
        val pm = context.packageManager
        val pi = pm.getPackageInfo(pkg, PackageManager.MATCH_UNINSTALLED_PACKAGES or PackageManager.MATCH_DISABLED_COMPONENTS)
        val ai = pi.applicationInfo!!
        val visible = runCatching { pm.getPackageInfo(pkg, 0); true }.getOrDefault(false)
        val state = when {
            (ai.flags and ApplicationInfo.FLAG_INSTALLED) == 0 -> AppState.REMOVED
            !visible -> AppState.HIDDEN
            else -> AppState.INSTALLED
        }
        entry(pm, pi, ai, state)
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

/** Package actions through root or Shizuku. Each returns a short user-facing result. Blocking: call from IO. */
object AppActions {
    private fun q(s: String) = RootShell.q(s)
    private fun cmd(c: String, ok: String): String {
        val r = RootShell.run(c)
        return if (r.ok && r.out.none { it.contains("Failure", true) || it.contains("Error", true) }) ok else r.message
    }

    fun freeze(pkg: String) = cmd("pm disable-user --user 0 ${q(pkg)}", "Frozen")
    fun unfreeze(pkg: String) = cmd("pm enable --user 0 ${q(pkg)}", "Unfrozen")
    /**
     * Hides an app the way Amarok does: disabled first (so it can't run, and Settings doesn't list it
     * among disabled apps once hidden), then hidden from the launcher, Settings and the app list.
     */
    fun hide(pkg: String): String {
        val p = q(pkg)
        val disable = if (RootShell.mode() == RootShell.Mode.ROOT) "pm disable $p 2>/dev/null || pm disable-user --user 0 $p" else "pm disable-user --user 0 $p"
        val d = RootShell.run(disable)
        val h = RootShell.run("pm hide --user 0 $p")
        val hidden = h.ok && (h.out + h.err).any { it.contains("hidden state: true", true) || it.contains("true") }
        return when {
            hidden -> "Hidden"
            d.ok -> "Disabled, but this phone didn't allow hiding it (${h.message})"
            else -> h.message
        }
    }

    /** Undoes [hide] (and a plain freeze): unhidden and enabled again. */
    fun unhide(pkg: String): String {
        val p = q(pkg)
        RootShell.run("pm unhide --user 0 $p")
        val e = RootShell.run("pm enable --user 0 $p")
        return if (e.ok) "Visible again" else e.message
    }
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

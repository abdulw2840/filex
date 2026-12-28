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
    /** The system leaves it out of the list apps get (a sandboxed or hidden app on some systems). */
    val concealed: Boolean = false,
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
        val left = if (RootShell.privileged()) runCatching { concealed(context) { p -> list.none { it.pkg == p } } }.getOrDefault(emptyList()) else emptyList()
        return refineWithRoot(list + left)
    }

    /** APKs of [concealed] apps: their icons can't be asked for by name. */
    private val concealedApks = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun concealedApk(pkg: String): String? = concealedApks[pkg]

    /** Apps `pm` knows that Android didn't tell filex about, those [wanted]; read from their APKs. */
    private fun concealed(context: Context, wanted: (String) -> Boolean): List<AppEntry> {
        val left = SystemPackages.listed().filterKeys(wanted)
        if (left.isEmpty()) return emptyList()
        val pm = context.packageManager
        val system = SystemPackages.ofSystem()
        return left.map { (pkg, apk) ->
            concealedApks[pkg] = apk
            val pi = runCatching { pm.getPackageArchiveInfo(apk, 0) }.getOrNull()?.takeIf { it.packageName == pkg }
            val ai = pi?.applicationInfo?.apply { sourceDir = apk; publicSourceDir = apk }
            if (pi != null && ai != null) entry(pm, pi, ai, AppState.INSTALLED).copy(system = pkg in system, installed = 0, updated = 0, dataDir = "/data/user/0/$pkg", concealed = true)
            else AppEntry(pkg, pkg, "", 0, pkg in system, true, AppState.INSTALLED, listOf(apk), runCatching { File(apk).length() }.getOrDefault(0L), 0, 0, 0, "/data/user/0/$pkg", concealed = true)
        }
    }

    /**
     * PackageManager gives ordinary apps a fuzzy view of hidden / removed-for-user packages
     * (and may report no APK paths, hence "0 B"). With root, ask the system directly for those.
     */
    private fun refineWithRoot(list: List<AppEntry>): List<AppEntry> {
        val odd = list.filter { it.state != AppState.INSTALLED || it.apkSize == 0L || it.concealed }
        if (odd.isEmpty() || !RootShell.privileged()) return list
        val script = odd.joinToString("; ") { a ->
            val p = RootShell.q(a.pkg)
            "echo ${RootShell.q("##" + a.pkg)}; dumpsys package $p | grep -m1 -E '^ +User 0:'; " +
                "pm path $p 2>/dev/null | sed 's/^package://' | while IFS= read -r f; do echo \"@@${'$'}f ${'$'}(stat -c %s \"${'$'}f\" 2>/dev/null)\"; done"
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
    }.getOrNull() ?: runCatching { if (RootShell.privileged()) refineWithRoot(concealed(context) { it == pkg }).firstOrNull() else null }.getOrNull()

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
        return if (r.ok && (r.out + r.err).none { it.contains("Failure", true) || it.contains("Error", true) }) ok else r.message
    }
    private const val ODD = "Odd package name"

    /** "Not frozen: …" when [pkg] is one the phone can't do without (see [CorePackages]). */
    private fun refused(pkg: String, action: CorePackages.Action, verb: String): String? =
        CorePackages.reason(pkg, action)?.let { "$verb: $it" }

    fun freeze(pkg: String) = if (!safe(pkg)) ODD
        else refused(pkg, CorePackages.Action.FREEZE, "Not frozen") ?: cmd("pm disable-user --user 0 ${q(pkg)}", "Frozen")
    fun unfreeze(pkg: String) = if (!safe(pkg)) ODD else cmd("pm enable --user 0 ${q(pkg)}", "Unfrozen")
    /**
     * Hides an app the way Amarok does: disabled first (so it can't run, and Settings doesn't list it
     * among disabled apps once hidden), then hidden from the launcher, Settings and the app list.
     */
    fun hide(pkg: String): String {
        if (!safe(pkg)) return ODD
        refused(pkg, CorePackages.Action.HIDE, "Not hidden")?.let { return it }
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
        if (!safe(pkg)) return ODD
        val p = q(pkg)
        val u = RootShell.run("pm unhide --user 0 $p")
        if (!u.ok) return u.message
        val e = RootShell.run("pm enable --user 0 $p")
        return if (e.ok) "Visible again" else e.message
    }
    fun forceStop(pkg: String) = if (!safe(pkg)) ODD else cmd("am force-stop ${q(pkg)}", "Stopped")
    fun clearData(pkg: String) = if (!safe(pkg)) ODD
        else refused(pkg, CorePackages.Action.CLEAR_DATA, "Data kept") ?: cmd("pm clear ${q(pkg)}", "Data cleared")

    fun clearCache(pkg: String): String = clearCacheChecked(null, pkg).text

    /** What an action really did, for the row that started it. [bytes]: space freed, -1 = unknown. */
    data class Outcome(val ok: Boolean, val text: String, val bytes: Long = -1)

    private fun safe(pkg: String) = pkg.isNotEmpty() && pkg.all { it.isLetterOrDigit() || it == '.' || it == '_' }
    private fun userId() = android.os.Process.myUid() / 100_000

    /**
     * Clears one app's cache and says how much was freed. Root: the cache folders are emptied (also
     * Android/data/<app>/cache, read at its real place) and measured before and after. Shizuku: Android's
     * own per-app cache clear (Android 14+). Without either nothing is claimed.
     */
    fun clearCacheChecked(ctx: android.content.Context?, pkg: String): Outcome {
        if (!safe(pkg)) return Outcome(false, "Odd package name")
        val u = userId()
        if (RootShell.available()) {
            val before = ctx?.let { AppStorage.sizes(it, pkg)?.cache }
            val dirs = listOf("/data/user/$u/$pkg/cache", "/data/user/$u/$pkg/code_cache", "/data/user_de/$u/$pkg/cache", "/data/user_de/$u/$pkg/code_cache", "/data/media/$u/Android/data/$pkg/cache")
            // A folder that doesn't exist is fine; an rm that fails is not.
            val r = RootShell.run("( ok=0; for d in ${dirs.joinToString(" ") { q(it) }}; do [ -d \"${'$'}d\" ] && [ ! -L \"${'$'}d\" ] || continue; rm -rf \"${'$'}d\"/* \"${'$'}d\"/.[!.]* \"${'$'}d\"/..?* || ok=1; done; exit ${'$'}ok )")
            if (!r.ok) return Outcome(false, r.message)
            val after = ctx?.let { AppStorage.sizes(it, pkg)?.cache }
            return when {
                before == null || after == null -> Outcome(true, "Cache cleared")
                before == 0L -> Outcome(true, "Cache was already empty", 0)
                else -> {
                    val freed = (before - after).coerceAtLeast(0)
                    Outcome(true, "Freed ${com.filex.app.util.Format.size(freed)}" + if (after > 64 * 1024) " · ${com.filex.app.util.Format.size(after)} is in use right now" else "", freed)
                }
            }
        }
        if (RootShell.hasShizuku()) {
            val before = ctx?.let { AppStorage.sizes(it, pkg)?.cache }
            val r = RootShell.run("pm clear --user $u --cache-only ${q(pkg)}")
            return if (r.ok && (r.out + r.err).any { it.contains("Success", true) })
                Outcome(true, before?.takeIf { it > 0 }?.let { "Freed about ${com.filex.app.util.Format.size(it)}" } ?: "Cache cleared", before ?: -1)
            else Outcome(false, "This Android version can't clear one app's cache through Shizuku. Use Info → Storage → Clear cache.")
        }
        return Outcome(false, "Needs root or Shizuku")
    }

    /** Running processes of [pkg] (its main one and ":service" ones). */
    private fun running(pkg: String): Boolean {
        val re = "^" + pkg.replace(".", "\\.") + "(:|$)"
        return RootShell.run("ps -A -o NAME 2>/dev/null | grep -cE '$re'").out.firstOrNull()?.trim()?.toIntOrNull()?.let { it > 0 } ?: false
    }

    /** Force stop that says whether there was anything to stop, and whether it came straight back. */
    fun forceStopChecked(pkg: String): Outcome {
        if (!safe(pkg)) return Outcome(false, "Odd package name")
        val was = running(pkg)
        val r = RootShell.run("am force-stop --user ${userId()} ${q(pkg)}")
        if (!r.ok) return Outcome(false, r.message)
        Thread.sleep(400)
        return when {
            running(pkg) -> Outcome(true, if (was) "Stopped, but Android started it again right away" else "Stopped (it's started again by the system)")
            was -> Outcome(true, "Stopped")
            else -> Outcome(true, "It wasn't running")
        }
    }

    /** Clear data that says how much was deleted. */
    fun clearDataChecked(ctx: android.content.Context, pkg: String): Outcome {
        if (!safe(pkg)) return Outcome(false, "Odd package name")
        val before = AppStorage.sizes(ctx, pkg)?.data
        val msg = clearData(pkg)
        return if (msg != "Data cleared") Outcome(false, msg)
        else Outcome(true, before?.takeIf { it > 0 }?.let { "Deleted ${com.filex.app.util.Format.size(it)} of app data" } ?: "Data cleared", before ?: -1)
    }

    /** The plain actions, as an [Outcome] (success = their usual success words). */
    fun outcome(msg: String, vararg okWords: String) = Outcome(okWords.any { msg == it }, msg)

    /** User app: full uninstall. System app: removed for user 0 only (restorable with [restore]). */
    fun uninstall(app: AppEntry, keepData: Boolean = false): String {
        if (!safe(app.pkg)) return ODD
        refused(app.pkg, CorePackages.Action.REMOVE, "Not removed")?.let { return it }
        val k = if (keepData) "-k " else ""
        return if (app.system) cmd("pm uninstall $k--user 0 ${q(app.pkg)}", "Removed for this user (restorable)")
        else cmd("pm uninstall $k${q(app.pkg)}", "Uninstalled")
    }

    /** Brings back a system app removed with "pm uninstall --user 0". */
    fun restore(pkg: String) = if (!safe(pkg)) ODD else cmd("cmd package install-existing ${q(pkg)}", "Restored")
}

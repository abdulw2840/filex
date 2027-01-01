package com.filex.app.core.apps

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ComponentInfo
import android.content.pm.PackageManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Finds tracker parts (analytics, ads, crash reporters, install tracking…) inside apps and blocks them.
 *
 * Trackers ship as separate parts of an app (services, receivers, screens, start-up providers) whose
 * class names start with the tracker's package (com.appsflyer., com.google.android.gms.measurement. …),
 * the same signature idea Exodus Privacy uses. Blocking:
 *  - Services, receivers and screens: Android's Intent Firewall. filex writes its own rule file
 *    /data/system/ifw/filex_<package>.xml; Android stops those parts from starting. The app isn't changed
 *    and the parts still look "enabled" to it, which is why this breaks far less than disabling them.
 *    Other tools' rule files in that folder are never touched. Undo = delete filex's file.
 *  - Start-up providers (the Intent Firewall can't block these): switched off with pm disable; undo puts
 *    them back to the app's own default state.
 * Needs root (or Shizuku started with root): Android doesn't let the adb shell switch off parts of other apps.
 */
object Trackers {
    enum class Kind(val label: String) {
        ANALYTICS("Analytics"), ADS("Ads"), CRASH("Crash reports"), ATTRIBUTION("Install tracking"),
        RECORDING("Screen recording"), PUSH("Push & marketing"), SOCIAL("Social login & sharing"),
    }

    enum class Part(val label: String) { ACTIVITY("Screen"), SERVICE("Service"), RECEIVER("Receiver"), PROVIDER("Start-up provider") }

    private class Sig(val prefix: String, val name: String, val kind: Kind, val risk: String?)

    data class Hit(
        val cls: String, val part: Part, val tracker: String, val kind: Kind,
        /** Null = safe to block. Otherwise what may stop working. */
        val risk: String?, val blocked: Boolean,
    )

    data class Report(val pkg: String, val hits: List<Hit>) {
        /** Tracker name → its parts, most parts first. */
        val byTracker: List<Pair<String, List<Hit>>> = hits.groupBy { it.tracker }.toList().sortedByDescending { it.second.size }
        val trackerCount: Int get() = byTracker.size
        val blockedCount: Int get() = byTracker.count { (_, h) -> h.any { it.blocked } }
    }

    data class Count(val trackers: Int, val blocked: Int)

    private const val PUSH_RISK = "Notifications from this app may stop"
    private const val SOCIAL_RISK = "Log in with Facebook or sharing to it may stop working"
    private const val PROVIDER_RISK = "Starts with the app: blocking it can make the app crash"
    private const val MESSAGING_RISK = "Delivers this app's notifications"

    // prefix | name | kind | R = risky (uses the kind's reason). Longest matching prefix wins.
    private val SIGS: List<Sig> = """
        com.google.android.gms.measurement.|Google Analytics for Firebase|ANALYTICS
        com.google.firebase.analytics.|Google Analytics for Firebase|ANALYTICS
        com.google.android.gms.analytics.|Google Analytics|ANALYTICS
        com.google.android.gms.tagmanager.|Google Tag Manager|ANALYTICS
        com.google.firebase.perf.|Firebase Performance|ANALYTICS
        com.google.android.datatransport.|Google data transport|ANALYTICS
        com.google.firebase.crashlytics.|Firebase Crashlytics|CRASH
        com.google.firebase.sessions.|Firebase Crashlytics|CRASH
        com.crashlytics.|Crashlytics|CRASH
        io.fabric.|Fabric|CRASH
        com.google.firebase.messaging.|Firebase Cloud Messaging|PUSH|R
        com.google.firebase.iid.|Firebase Cloud Messaging|PUSH|R
        com.google.firebase.inappmessaging.|Firebase In-App Messaging|PUSH
        com.google.android.gms.ads.|Google AdMob|ADS
        com.google.ads.|Google AdMob|ADS
        com.facebook.ads.|Facebook Audience Network|ADS
        com.facebook.appevents.|Facebook Analytics|ANALYTICS
        com.facebook.FacebookActivity|Facebook Login|SOCIAL|R
        com.facebook.CustomTab|Facebook Login|SOCIAL|R
        com.facebook.login.|Facebook Login|SOCIAL|R
        com.facebook.CurrentAccessToken|Facebook Login|SOCIAL|R
        com.facebook.AuthenticationToken|Facebook Login|SOCIAL|R
        com.facebook.share.|Facebook Share|SOCIAL|R
        com.facebook.FacebookContentProvider|Facebook Share|SOCIAL|R
        com.facebook.FacebookBroadcastReceiver|Facebook Share|SOCIAL|R
        com.facebook.internal.|Facebook SDK|SOCIAL|R
        com.facebook.gamingservices.|Facebook Gaming|SOCIAL|R
        com.appsflyer.|AppsFlyer|ATTRIBUTION
        com.adjust.sdk.|Adjust|ATTRIBUTION
        io.branch.|Branch|ATTRIBUTION
        com.kochava.|Kochava|ATTRIBUTION
        com.singular.sdk.|Singular|ATTRIBUTION
        com.tenjin.|Tenjin|ATTRIBUTION
        com.mixpanel.|Mixpanel|ANALYTICS
        com.amplitude.|Amplitude|ANALYTICS
        com.segment.analytics.|Segment|ANALYTICS
        com.flurry.|Flurry|ANALYTICS
        com.yandex.metrica.|AppMetrica|ANALYTICS
        io.appmetrica.|AppMetrica|ANALYTICS
        com.huawei.hms.analytics.|Huawei Analytics|ANALYTICS
        com.heapanalytics.|Heap|ANALYTICS
        io.heap.|Heap|ANALYTICS
        com.localytics.|Localytics|ANALYTICS
        com.newrelic.|New Relic|ANALYTICS
        com.datadog.|Datadog|ANALYTICS
        com.microsoft.appcenter.|App Center|ANALYTICS
        com.smartlook.|Smartlook|RECORDING
        com.uxcam.|UXCam|RECORDING
        com.appsee.|Appsee|RECORDING
        com.instabug.|Instabug|CRASH
        io.sentry.|Sentry|CRASH
        com.bugsnag.|Bugsnag|CRASH
        net.hockeyapp.|HockeyApp|CRASH
        com.clevertap.|CleverTap|PUSH|R
        com.braze.|Braze|PUSH|R
        com.appboy.|Braze|PUSH|R
        com.onesignal.|OneSignal|PUSH|R
        com.leanplum.|Leanplum|PUSH|R
        com.moengage.|MoEngage|PUSH|R
        com.batch.android.|Batch|PUSH|R
        com.pushwoosh.|Pushwoosh|PUSH|R
        com.urbanairship.|Airship|PUSH|R
        com.iterable.|Iterable|PUSH|R
        com.webengage.|WebEngage|PUSH|R
        com.applovin.|AppLovin|ADS
        com.unity3d.ads.|Unity Ads|ADS
        com.unity3d.services.|Unity Ads|ADS
        com.ironsource.|ironSource|ADS
        com.mopub.|MoPub|ADS
        com.vungle.|Vungle|ADS
        com.chartboost.|Chartboost|ADS
        com.inmobi.|InMobi|ADS
        com.startapp.|Start.io|ADS
        com.tapjoy.|Tapjoy|ADS
        com.adcolony.|AdColony|ADS
        com.bytedance.sdk.openadsdk.|Pangle|ADS
        com.my.target.|myTarget|ADS
        com.yandex.mobile.ads.|Yandex Ads|ADS
        com.mbridge.|Mintegral|ADS
        com.mintegral.|Mintegral|ADS
        com.fyber.|Fyber|ADS
        com.smaato.|Smaato|ADS
        com.ogury.|Ogury|ADS
        com.taboola.|Taboola|ADS
        com.outbrain.|Outbrain|ADS
        com.amazon.device.ads.|Amazon Ads|ADS
        com.criteo.|Criteo|ADS
        com.yahoo.ads.|Yahoo Ads|ADS
        com.verizon.ads.|Yahoo Ads|ADS
        com.huawei.hms.ads.|Huawei Ads|ADS
    """.trimIndent().lines().filter { it.isNotBlank() }.map { l ->
        val f = l.trim().split('|')
        val kind = Kind.valueOf(f[2])
        Sig(f[0], f[1], kind, if (f.getOrNull(3) == "R") (if (kind == Kind.SOCIAL) SOCIAL_RISK else PUSH_RISK) else null)
    }.sortedByDescending { it.prefix.length }

    private fun match(cls: String): Sig? = SIGS.firstOrNull { cls.startsWith(it.prefix) }

    private fun userId() = android.os.Process.myUid() / 100_000

    // ---- Scanning ---------------------------------------------------------------------------

    @Suppress("DEPRECATION")
    private fun components(pm: PackageManager, pkg: String): List<Pair<ComponentInfo, Part>> {
        val base = PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS
        val out = ArrayList<Pair<ComponentInfo, Part>>()
        // One part at a time: asking for all four at once fails on very big apps (too much for one call).
        for ((flag, part) in listOf(
            PackageManager.GET_SERVICES to Part.SERVICE, PackageManager.GET_RECEIVERS to Part.RECEIVER,
            PackageManager.GET_ACTIVITIES to Part.ACTIVITY, PackageManager.GET_PROVIDERS to Part.PROVIDER,
        )) {
            val pi = runCatching { pm.getPackageInfo(pkg, base or flag) }.getOrNull() ?: continue
            val arr: Array<out ComponentInfo>? = when (part) {
                Part.SERVICE -> pi.services; Part.RECEIVER -> pi.receivers; Part.ACTIVITY -> pi.activities; Part.PROVIDER -> pi.providers
            }
            arr?.forEach { out += it to part }
        }
        return out
    }

    /** Fast count for the app list (no root calls): trackers found, and how many filex has blocked. */
    fun count(context: Context, pkg: String, rec: Rec?): Count {
        val names = HashSet<String>()
        val blocked = HashSet<String>()
        for ((cls, tracker) in inside(context.packageManager, pkg)) {
            names += tracker
            if (rec != null && (cls in rec.ifw || cls in rec.pm)) blocked += tracker
        }
        return Count(names.size, blocked.size)
    }

    /** What's in an app only changes when it's updated: looked at once per version, not every time the list is opened. */
    private val known = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<Pair<String, String>>>>()

    /** Class name to tracker name, for every tracker part in [pkg]. */
    private fun inside(pm: PackageManager, pkg: String): List<Pair<String, String>> {
        val version = runCatching { pm.getPackageInfo(pkg, 0).lastUpdateTime }.getOrNull()
        known[pkg]?.takeIf { it.first == version }?.let { return it.second }
        val found = components(pm, pkg).mapNotNull { (ci, _) -> match(ci.name)?.let { ci.name to it.name } }
        if (version != null) known[pkg] = version to found
        return found
    }

    /** Full report for one app, with what's blocked right now (read from the real rule file when root allows). */
    fun scan(context: Context, pkg: String): Report {
        val pm = context.packageManager
        val rec = records(context)[pkg]
        val ifw = (if (canBlock()) readIfw(pkg) else null) ?: rec?.ifw ?: emptySet()
        // Parts that deliver the app's push messages: blocking them stops its notifications.
        val messaging = HashSet<String>()
        val flags = PackageManager.MATCH_DISABLED_COMPONENTS
        runCatching { pm.queryIntentServices(Intent("com.google.firebase.MESSAGING_EVENT").setPackage(pkg), flags).forEach { messaging += it.serviceInfo.name } }
        runCatching { pm.queryBroadcastReceivers(Intent("com.google.android.c2dm.intent.RECEIVE").setPackage(pkg), flags).forEach { messaging += it.activityInfo.name } }
        val hits = components(pm, pkg).mapNotNull { (ci, part) ->
            val s = match(ci.name) ?: return@mapNotNull null
            val pmOff = runCatching { pm.getComponentEnabledSetting(ComponentName(pkg, ci.name)) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED }.getOrDefault(false)
            val risk = when {
                ci.name in messaging -> MESSAGING_RISK
                s.risk != null -> s.risk
                part == Part.PROVIDER -> PROVIDER_RISK
                else -> null
            }
            Hit(ci.name, part, s.name, s.kind, risk, blocked = ci.name in ifw || (pmOff && rec?.pm?.contains(ci.name) == true))
        }
        return Report(pkg, hits.sortedBy { it.cls })
    }

    // ---- Blocking ---------------------------------------------------------------------------

    /** Root, or Shizuku started with root. (Shizuku through adb can't: Android refuses component changes from the shell.) */
    fun canBlock(): Boolean = RootShell.available() || RootShell.shizukuIsRoot()

    /** What filex blocked per app: rule-file parts and pm-disabled providers. */
    data class Rec(val ifw: Set<String>, val pm: Set<String>)

    private val lock = Any()
    private fun store(c: Context) = File(c.filesDir, "trackers.json")

    fun records(c: Context): Map<String, Rec> = synchronized(lock) {
        runCatching {
            val o = JSONObject(store(c).readText())
            o.keys().asSequence().associateWith { k ->
                val r = o.getJSONObject(k)
                fun set(n: String) = r.optJSONArray(n)?.let { a -> (0 until a.length()).mapTo(HashSet()) { a.getString(it) } }.orEmpty()
                Rec(set("ifw"), set("pm"))
            }
        }.getOrDefault(emptyMap())
    }

    private fun saveRecord(c: Context, pkg: String, rec: Rec?) = synchronized(lock) {
        val all = records(c).toMutableMap()
        if (rec == null || (rec.ifw.isEmpty() && rec.pm.isEmpty())) all.remove(pkg) else all[pkg] = rec
        val o = JSONObject()
        all.forEach { (k, r) -> o.put(k, JSONObject().put("ifw", JSONArray(r.ifw.toList())).put("pm", JSONArray(r.pm.toList()))) }
        val tmp = File(c.filesDir, "trackers.json.tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(store(c))
    }

    private const val IFW_DIR = "/data/system/ifw"
    private fun ifwFile(pkg: String) = "$IFW_DIR/filex_$pkg.xml"
    private fun checkPkg(pkg: String) = require(pkg.matches(Regex("[A-Za-z0-9_.]+"))) { "Odd package name" }

    /** Parts listed in filex's rule file for [pkg]; null when it can't be read. */
    private fun readIfw(pkg: String): Set<String>? {
        checkPkg(pkg)
        // No file = nothing blocked (an empty answer); a file that can't be read is an error, not "nothing blocked".
        val r = RootShell.run("( [ ! -e ${ifwFile(pkg)} ] || cat ${ifwFile(pkg)} )")
        if (!r.ok) return null
        val text = r.out.joinToString("\n")
        return Regex("""name="([^"]+)"""").findAll(text).map { it.groupValues[1] }
            .filter { it.startsWith("$pkg/") }.map { unescape(it.removePrefix("$pkg/")) }.toSet()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
    private fun unescape(s: String) = s.replace("&quot;", "\"").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    private fun ifwXml(pkg: String, parts: List<Hit>): String = buildString {
        append("<rules>\n")
        for ((tag, part) in listOf("service" to Part.SERVICE, "broadcast" to Part.RECEIVER, "activity" to Part.ACTIVITY)) {
            val list = parts.filter { it.part == part }
            if (list.isEmpty()) continue
            append("  <$tag block=\"true\" log=\"false\">\n")
            list.forEach { append("    <component-filter name=\"${esc("$pkg/${it.cls}")}\" />\n") }
            append("  </$tag>\n")
        }
        append("</rules>\n")
    }

    /**
     * Makes exactly [block] (class names from [report]) blocked and everything else of filex's unblocked.
     * Returns a short message for the user.
     */
    fun apply(context: Context, report: Report, block: Set<String>): String {
        val pkg = report.pkg
        checkPkg(pkg)
        if (!canBlock()) return "Blocking needs root"
        if (pkg == context.packageName) return "filex has no trackers, and doesn't block parts of itself"
        val prev = records(context)[pkg] ?: Rec(emptySet(), emptySet())
        val chosen = report.hits.filter { it.cls in block }
        val ifwParts = chosen.filter { it.part != Part.PROVIDER }
        val pmParts = chosen.filter { it.part == Part.PROVIDER }.mapTo(HashSet()) { it.cls }
        val u = userId()
        val file = ifwFile(pkg)
        val script = buildString {
            if (ifwParts.isEmpty()) append("rm -f $file\n")
            else {
                val b64 = android.util.Base64.encodeToString(ifwXml(pkg, ifwParts).toByteArray(), android.util.Base64.NO_WRAP)
                // Written beside it then renamed in: Android re-reads the folder on the rename, never a half file.
                // (Only names ending in .xml are read, so the temporary name is ignored.)
                append("( umask 022; tmp=$IFW_DIR/.filex_$pkg.tmp; " +
                    "{ echo '$b64' | base64 -d > \$tmp && chmod 644 \$tmp; } || { rm -f \$tmp; exit 1; }; " +
                    // Owner and label are nice to have: on a phone without SELinux or with a different layout they may fail.
                    "chown 1000:1000 \$tmp 2>/dev/null || true; restorecon \$tmp 2>/dev/null || true; " +
                    "mv -f \$tmp $file || { rm -f \$tmp; exit 1; } )\n")
            }
            for (cls in pmParts - prev.pm) append("pm disable --user $u ${RootShell.q("$pkg/$cls")} >/dev/null\n")
            for (cls in prev.pm - pmParts) append("pm default-state --user $u ${RootShell.q("$pkg/$cls")} >/dev/null\n")
        }
        // Any failing step stops the rest and fails the whole call, so the saved record never claims more than was done.
        val r = RootShell.run("( set -e\n$script)")
        if (!r.ok) return "Couldn't change: ${r.message}"
        saveRecord(context, pkg, Rec(ifwParts.mapTo(HashSet()) { it.cls }, pmParts))
        val n = chosen.map { it.tracker }.distinct().size
        return if (n == 0) "Trackers unblocked" else "Blocked $n tracker${if (n == 1) "" else "s"}. Fully applies after the app restarts."
    }

    /** Undoes everything filex blocked in [pkg]. */
    fun restore(context: Context, pkg: String): String {
        checkPkg(pkg)
        if (!canBlock()) return "Needs root"
        val rec = records(context)[pkg]
        val u = userId()
        val script = buildString {
            append("rm -f ${ifwFile(pkg)}\n")
            rec?.pm?.forEach { append("pm default-state --user $u ${RootShell.q("$pkg/$it")} >/dev/null\n") }
        }
        val r = RootShell.run(script)
        if (!r.ok) return "Couldn't restore: ${r.message}"
        saveRecord(context, pkg, null)
        return "Trackers unblocked"
    }

    /** What [blockEverywhere] newly blocked, and how many apps refused. */
    class Bulk(val apps: Int, val trackers: Int, val failed: Int)

    /** Every app in [pkgs]: blocks the trackers that are safe to block (nothing with a warning), or [all] of them. */
    fun blockEverywhere(context: Context, pkgs: List<String>, all: Boolean): Bulk {
        var apps = 0
        var trackers = 0
        var failed = 0
        pkgs.forEach { pkg ->
            // Apps the phone can't do without (home screen, keyboard, system, root manager) are left to be decided one by one.
            if (CorePackages.reason(pkg, CorePackages.Action.FREEZE) != null) return@forEach
            val rep = runCatching { scan(context, pkg) }.getOrNull() ?: return@forEach
            val more = rep.hits.filter { !it.blocked && (all || it.risk == null) }
            if (more.isEmpty()) return@forEach
            // Keeps whatever was already blocked (including risky parts the user chose).
            val want = rep.hits.filter { it.blocked }.mapTo(HashSet()) { it.cls } + more.map { it.cls }
            if (runCatching { apply(context, rep, want) }.getOrNull()?.startsWith("Blocked") == true) {
                apps++; trackers += more.map { it.tracker }.distinct().size
            } else failed++
        }
        return Bulk(apps, trackers, failed)
    }

    /**
     * Undoes filex's blocking in every app. Also removes rule files filex left without a record
     * (filex's data cleared, or the app uninstalled since).
     */
    fun restoreEverywhere(context: Context): Int {
        if (!canBlock()) return 0
        val n = records(context).keys.count { restore(context, it) == "Trackers unblocked" }
        RootShell.run("rm -f $IFW_DIR/filex_*.xml")
        return n
    }
}

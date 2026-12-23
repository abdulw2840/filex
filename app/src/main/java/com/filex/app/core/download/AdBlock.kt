package com.filex.app.core.download

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Ad blocker for the filex browser: blocks requests to ad, tracker and malware domains from
 * two well-known lists (StevenBlack hosts + AdGuard DNS filter), refreshed weekly. On by default.
 */
class AdBlock(private val context: Context) {
    private val prefs = context.getSharedPreferences("adblock", 0)
    private val file = File(context.filesDir, "adblock/domains.txt")
    @Volatile private var domains: Set<String> = BUILT_IN

    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(v) { prefs.edit().putBoolean("enabled", v).apply() }
    var autoUpdate: Boolean
        get() = prefs.getBoolean("auto", true)
        set(v) { prefs.edit().putBoolean("auto", v).apply() }
    val updatedAt: Long get() = prefs.getLong("updated", 0)
    val count: Int get() = domains.size
    private val allowed: MutableSet<String> get() = prefs.getStringSet("allow", emptySet())!!.toMutableSet()

    fun isAllowedSite(host: String?) = host != null && host.removePrefix("www.") in allowed
    fun setAllowedSite(host: String, allow: Boolean) {
        val s = allowed; val h = host.removePrefix("www.")
        if (allow) s += h else s -= h
        prefs.edit().putStringSet("allow", s).apply()
    }

    /** Loads the saved list, and downloads a fresh one when it's over a week old (if auto-update is on). */
    suspend fun prepare() = withContext(Dispatchers.IO) {
        if (domains === BUILT_IN && file.exists()) runCatching { domains = file.readLines().toHashSet().apply { addAll(BUILT_IN) } }
        if (autoUpdate && System.currentTimeMillis() - updatedAt > 7L * 86_400_000) runCatching { update() }
    }

    /** Downloads both lists; keeps the old one if the download fails. Returns the new domain count. */
    suspend fun update(): Int = withContext(Dispatchers.IO) {
        val set = HashSet<String>(200_000)
        var ok = 0
        for (src in SOURCES) runCatching {
            val part = HashSet<String>()
            val c = URL(src).openConnection() as HttpURLConnection
            try {
            c.connectTimeout = 15_000; c.readTimeout = 30_000
            if (c.responseCode != 200) throw java.io.IOException("Server answered ${c.responseCode}")
            var lineCount = 0
            var charCount = 0L
            c.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { raw ->
                    // A filter list is a few MB at most; refuse anything bigger instead of filling memory.
                    if (++lineCount > 400_000) throw java.io.IOException("Ad list is too long")
                    charCount += raw.length + 1
                    if (charCount > 10L * 1024 * 1024) throw java.io.IOException("Ad list is too big")
                    val l = raw.trim()
                    val d = when {
                        l.startsWith("0.0.0.0 ") || l.startsWith("127.0.0.1 ") -> l.substringAfter(' ').substringBefore('#').trim()
                        l.startsWith("||") && l.endsWith("^") -> l.substring(2, l.length - 1)
                        else -> null
                    }
                    if (d != null && '.' in d && '*' !in d && '/' !in d && d != "0.0.0.0" && !d.startsWith("localhost")) part += d.lowercase()
                }
            }
            } finally { c.disconnect() }
            set += part
            ok++
        }
        if (ok == 0 || set.size < 1000) throw java.io.IOException("Couldn't download the ad lists")
        file.parentFile?.mkdirs()
        // Temp file, then swap: a write cut short (filex closed mid-save) keeps the previous list whole.
        val tmp = java.io.File(file.path + ".tmp")
        tmp.writeText(set.joinToString("\n"))
        if (!tmp.renameTo(file)) { tmp.delete(); throw java.io.IOException("Couldn't save the ad list") }
        set.addAll(BUILT_IN)
        domains = set
        prefs.edit().putLong("updated", System.currentTimeMillis()).apply()
        set.size
    }

    /** True if [host] or any parent domain is on the list. */
    fun blocks(host: String?): Boolean {
        if (!enabled || host == null) return false
        var h = host.lowercase()
        val d = domains
        while (true) {
            if (h in d) return true
            val i = h.indexOf('.')
            if (i < 0 || h.indexOf('.', i + 1) < 0) return false
            h = h.substring(i + 1)
        }
    }

    companion object {
        private val SOURCES = listOf(
            "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts",
            "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt",
        )
        /** Works before the first download. */
        private val BUILT_IN = hashSetOf(
            "doubleclick.net", "googlesyndication.com", "googleadservices.com", "google-analytics.com", "adservice.google.com",
            "googletagservices.com", "pagead2.googlesyndication.com", "adnxs.com", "adsrvr.org", "taboola.com", "outbrain.com",
            "criteo.com", "criteo.net", "pubmatic.com", "rubiconproject.com", "openx.net", "advertising.com", "popads.net",
            "popcash.net", "propellerads.com", "exoclick.com", "adsterra.com", "juicyads.com", "trafficjunky.net", "mgid.com",
            "revcontent.com", "zedo.com", "amazon-adsystem.com", "moatads.com", "scorecardresearch.com", "hotjar.com",
            "onclickads.net", "adcash.com", "a-ads.com", "yllix.com", "hilltopads.net", "clickadu.com", "admaven.com",
        )
        /** Hides empty ad boxes left on the page. */
        const val HIDE_CSS = "ins.adsbygoogle,[id^=google_ads],[id^=div-gpt-ad],iframe[src*=doubleclick],[class*=ad-container],[class*=ad-slot],[class*=adsbox],[class*=sponsored-ad],div[data-ad],amp-ad,.adsbygoogle{display:none !important}"
    }
}

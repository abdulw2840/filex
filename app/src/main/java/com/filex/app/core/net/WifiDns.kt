package com.filex.app.core.net

import android.content.Context
import android.provider.Settings
import com.filex.app.core.apps.RootShell

/** A Wi-Fi network saved on this phone, with its password when it has one. */
data class SavedWifi(val ssid: String, val password: String?, val security: String)

/** A ready-made Private DNS server (Android 9+ "Private DNS", encrypted DNS-over-TLS). */
data class DnsPreset(val name: String, val host: String?, val note: String)

/**
 * Saved Wi-Fi passwords (root only: Android keeps them in a system file no app or Shizuku can read) and
 * Private DNS presets (root or Shizuku: the setting needs ADB-level permission to change).
 */
object WifiDns {
    val presets = listOf(
        DnsPreset("Off", null, "Your network's own DNS"),
        DnsPreset("Automatic", "", "Encrypted when the network supports it"),
        DnsPreset("Google", "dns.google", "Fast and reliable"),
        DnsPreset("Cloudflare", "one.one.one.one", "1.1.1.1, fast and private"),
        DnsPreset("Cloudflare Security", "security.cloudflare-dns.com", "1.1.1.2, blocks malware"),
        DnsPreset("Cloudflare Family", "family.cloudflare-dns.com", "1.1.1.3, blocks malware and adult sites"),
        DnsPreset("Quad9", "dns.quad9.net", "9.9.9.9, blocks malware, privacy-focused"),
        DnsPreset("AdGuard", "dns.adguard-dns.com", "Blocks ads and trackers"),
        DnsPreset("AdGuard Family", "family.adguard-dns.com", "Blocks ads, trackers and adult sites"),
        DnsPreset("Mullvad", "dns.mullvad.net", "No logging, privacy-focused"),
    )

    /** "off", "opportunistic" (Automatic) or the hostname in use. Readable without any permission. */
    fun currentDns(ctx: Context): Pair<String, String?> {
        val mode = runCatching { Settings.Global.getString(ctx.contentResolver, "private_dns_mode") }.getOrNull() ?: "opportunistic"
        val host = runCatching { Settings.Global.getString(ctx.contentResolver, "private_dns_specifier") }.getOrNull()
        return mode to host
    }

    /** Applies [p] through root or Shizuku. Returns an error message, or null when it worked. Blocking. */
    fun applyDns(p: DnsPreset): String? {
        if (!RootShell.privileged()) return "Needs root or Shizuku"
        val cmd = when (p.host) {
            null -> "settings put global private_dns_mode off"
            "" -> "settings put global private_dns_mode opportunistic"
            else -> "settings put global private_dns_specifier ${RootShell.q(p.host)} && settings put global private_dns_mode hostname"
        }
        val r = RootShell.run(cmd)
        return if (r.ok) null else "Couldn't change it: ${r.message}"
    }

    /** Every saved network, read from Android's Wi-Fi store (binary ABX on newer Android is converted). Root only. Blocking. */
    fun savedNetworks(): List<SavedWifi> {
        if (!RootShell.available()) throw IllegalStateException("Showing saved Wi-Fi passwords needs root")
        val tmp = "/data/local/tmp/filex_wifi_${System.nanoTime()}.xml"
        val r = RootShell.run(
            "f=/data/misc/apexdata/com.android.wifi/WifiConfigStore.xml; [ -f \"\$f\" ] || f=/data/misc/wifi/WifiConfigStore.xml; " +
                "[ -f \"\$f\" ] || exit 3; " +
                "if [ \"\$(head -c 3 \"\$f\")\" = ABX ]; then abx2xml \"\$f\" $tmp && cat $tmp; rm -f $tmp; else cat \"\$f\"; fi",
        )
        if (!r.ok) throw IllegalStateException("Couldn't read the saved networks")
        val xml = r.out.joinToString("\n")
        return xml.split("<WifiConfiguration>").drop(1).mapNotNull { block ->
            val ssid = str(block, "SSID") ?: return@mapNotNull null
            val psk = str(block, "PreSharedKey")
            val wep = Regex("name=\"WEPKeys\"[^>]*>.*?<item value=\"([^\"]*)\"", RegexOption.DOT_MATCHES_ALL).find(block)?.groupValues?.get(1)?.let(::unescape)
            val password = (psk ?: wep?.takeIf { it.isNotEmpty() })?.let(::unquote)
            SavedWifi(unquote(ssid), password, if (psk != null) "WPA" else if (wep != null) "WEP" else "nopass")
        }.distinctBy { it.ssid to it.password }.sortedBy { it.ssid.lowercase() }
    }

    private fun str(block: String, name: String) =
        Regex("<string name=\"$name\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL).find(block)?.groupValues?.get(1)?.let(::unescape)

    private fun unescape(s: String) = s.replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    /** Text values are stored in quotes; an unquoted 64-character value is a raw key, shown as it is. */
    private fun unquote(s: String) = if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) s.substring(1, s.length - 1) else s
}

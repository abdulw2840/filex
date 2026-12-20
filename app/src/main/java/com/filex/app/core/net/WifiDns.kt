package com.filex.app.core.net

import android.content.Context
import android.provider.Settings
import com.filex.app.core.apps.RootShell

/** A Wi-Fi network saved on this phone, with its password when it has one. */
data class SavedWifi(val ssid: String, val password: String?, val security: String)

/** A ready-made Private DNS server (Android 9+ "Private DNS", encrypted DNS-over-TLS). */
/** [ip]: a known address of the server, to test it even when DNS is currently broken. */
data class DnsPreset(val name: String, val host: String?, val note: String, val ip: String? = null)

/**
 * Saved Wi-Fi passwords (root only: Android keeps them in a system file no app or Shizuku can read) and
 * Private DNS presets (root or Shizuku: the setting needs ADB-level permission to change).
 */
object WifiDns {
    val presets = listOf(
        DnsPreset("Off", null, "Your network's own DNS"),
        DnsPreset("Automatic", "", "Encrypted when the network supports it"),
        DnsPreset("Google", "dns.google", "Fast and reliable", "8.8.8.8"),
        DnsPreset("Cloudflare", "one.one.one.one", "1.1.1.1, fast and private", "1.1.1.1"),
        DnsPreset("Cloudflare Security", "security.cloudflare-dns.com", "1.1.1.2, blocks malware", "1.1.1.2"),
        DnsPreset("Cloudflare Family", "family.cloudflare-dns.com", "1.1.1.3, blocks malware and adult sites", "1.1.1.3"),
        DnsPreset("Quad9", "dns.quad9.net", "9.9.9.9, blocks malware, privacy-focused", "9.9.9.9"),
        DnsPreset("AdGuard", "dns.adguard-dns.com", "Blocks ads and trackers", "94.140.14.14"),
        DnsPreset("AdGuard Family", "family.adguard-dns.com", "Blocks ads, trackers and adult sites", "94.140.15.15"),
        DnsPreset("Mullvad", "dns.mullvad.net", "No logging, privacy-focused", "194.242.2.2"),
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
        // Test first: a server the network blocks (some carriers block port 853 or certain servers) would
        // leave the whole phone without internet. Keep the current setting in that case.
        if (!p.host.isNullOrEmpty() && !reachable(p)) {
            return "${p.name} can't be reached from this network (it may be blocked here), so your current setting was kept"
        }
        val cmd = when (p.host) {
            null -> "settings put global private_dns_mode off"
            "" -> "settings put global private_dns_mode opportunistic"
            else -> "settings put global private_dns_specifier ${RootShell.q(p.host)} && settings put global private_dns_mode hostname"
        }
        val r = RootShell.run(cmd)
        return if (r.ok) null else "Couldn't change it: ${r.message}"
    }

    /** Can the server's encrypted-DNS port (853) be reached? Uses the known address if the name can't be looked up. */
    fun reachable(p: DnsPreset): Boolean {
        val addrs = buildList {
            p.ip?.let { add(it) }
            runCatching { java.net.InetAddress.getAllByName(p.host).take(2).forEach { a -> add(a.hostAddress ?: return@forEach) } }
        }.distinct()
        return addrs.any { ip ->
            runCatching { java.net.Socket().use { it.connect(java.net.InetSocketAddress(ip, 853), 5000) }; true }.getOrDefault(false)
        }
    }

    /** Every saved network, read from Android's Wi-Fi store (binary ABX on newer Android is converted). Root only. Blocking. */
    fun savedNetworks(): List<SavedWifi> {
        if (!RootShell.available()) throw IllegalStateException("Showing saved Wi-Fi passwords needs root")
        // Converted copy goes in filex's root-only folder: /data/local/tmp is readable by the ADB shell user
        // (and so by any app using Shizuku), and this file holds every Wi-Fi password in plain text.
        val tmp = "/data/adb/filex/wifi_${System.nanoTime()}.xml"
        val r = RootShell.run(
            // In a sub-shell ( … ): "exit" and "umask" must not touch filex's shared root shell.
            "( f=/data/misc/apexdata/com.android.wifi/WifiConfigStore.xml; [ -f \"\$f\" ] || f=/data/misc/wifi/WifiConfigStore.xml; " +
                "[ -f \"\$f\" ] || exit 3; " +
                "mkdir -p /data/adb/filex && chmod 700 /data/adb/filex; umask 077; " +
                "if [ \"\$(head -c 3 \"\$f\")\" = ABX ]; then abx2xml \"\$f\" $tmp && cat $tmp; rc=\$?; rm -f $tmp; exit \$rc; else cat \"\$f\"; fi )",
        )
        if (!r.ok) throw IllegalStateException("Couldn't read the saved networks")
        val xml = r.out.joinToString("\n")
        return xml.split("<WifiConfiguration>").drop(1).mapNotNull { block ->
            val ssid = str(block, "SSID") ?: return@mapNotNull null
            val psk = str(block, "PreSharedKey")
            // A self-closing <string-array name="WEPKeys" … /> has no items: don't read into the tags after it.
            val wep = Regex("name=\"WEPKeys\"[^>]*[^/>]>(.*?)</string-array>", RegexOption.DOT_MATCHES_ALL).find(block)?.groupValues?.get(1)
                ?.let { items -> Regex("<item value=\"([^\"]*)\"").findAll(items).map { unescape(it.groupValues[1]) }.firstOrNull { it.isNotEmpty() } }
            val password = (psk ?: wep)?.let(::unquote)
            SavedWifi(unquote(ssid), password, if (psk != null) "WPA" else if (wep != null) "WEP" else "nopass")
        }.distinctBy { it.ssid to it.password }.sortedBy { it.ssid.lowercase() }
    }

    private fun str(block: String, name: String) =
        Regex("<string name=\"$name\">(.*?)</string>", RegexOption.DOT_MATCHES_ALL).find(block)?.groupValues?.get(1)?.let(::unescape)

    private fun unescape(s: String) = s.replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    /** Text values are stored in quotes; an unquoted 64-character value is a raw key, shown as it is. */
    private fun unquote(s: String) = if (s.length >= 2 && s.startsWith("\"") && s.endsWith("\"")) s.substring(1, s.length - 1) else s
}

package com.filex.app.core.qr

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * The other way round from [QrPayload]: a scanned code's text taken apart into what it is and the form's fields, so it can
 * be used, changed and saved again. Knows the formats phones and code makers really write, not only filex's own.
 */
object QrParse {
    /**
     * [whole] false: the code says more than the form has fields for (a second phone number, a photo, a time zone).
     * Written again from the form, that part would be gone, so the caller keeps the text as it is.
     */
    class Result(val type: QrType, val fields: QrFields, val whole: Boolean)

    /** Never fails: what isn't recognised (or couldn't be written again) is plain text, exactly as scanned. */
    fun parse(text: String): Result {
        val r = runCatching { read(text.trim()) }.getOrNull()
        return r?.takeIf { QrPayload.build(it.type, it.fields) != null } ?: Result(QrType.TEXT, QrFields(text = text), true)
    }

    private val link = Regex("^[a-z][a-z0-9+.-]*://\\S+$", RegexOption.IGNORE_CASE)

    private fun read(t: String): Result? {
        fun starts(p: String) = t.startsWith(p, ignoreCase = true)
        return when {
            starts("WIFI:") -> wifi(t.substring(5))
            starts("BEGIN:VCARD") -> vcard(t)
            starts("MECARD:") -> mecard(t.substring(7))
            starts("BEGIN:VEVENT") || starts("BEGIN:VCALENDAR") -> event(t)
            starts("mailto:") -> mail(t.substring(7))
            starts("MATMSG:") -> pairs(t.substring(7)).let { p ->
                Result(QrType.EMAIL, QrFields(email = p.first("TO"), subject = p.first("SUB"), body = p.first("BODY")), p.all { it.first in setOf("TO", "SUB", "BODY") })
            }
            starts("SMTP:") -> t.substring(5).split(':', limit = 3).let { p ->
                Result(QrType.EMAIL, QrFields(email = p[0].trim(), subject = p.getOrElse(1) { "" }, body = p.getOrElse(2) { "" }), true)
            }
            starts("tel:") -> Result(QrType.PHONE, QrFields(phone = decode(t.substring(4)).trim()), true)
            starts("smsto:") || starts("sms:") || starts("mmsto:") || starts("mms:") -> sms(t.substringAfter(':'))
            starts("geo:") -> geo(t.substring(4))
            link.matches(t) -> Result(QrType.URL, QrFields(url = t), true)
            else -> null
        }
    }

    /** %20 and friends; a "+" stays a "+". */
    private fun decode(s: String) = runCatching { java.net.URLDecoder.decode(s.replace("+", "%2B"), "UTF-8") }.getOrDefault(s)

    private fun query(s: String): List<Pair<String, String>> =
        s.split('&').filter { it.isNotEmpty() }.map { it.substringBefore('=').lowercase() to decode(it.substringAfter('=', "")) }

    private fun List<Pair<String, String>>.first(key: String) = firstOrNull { it.first == key }?.second.orEmpty()

    /** "K:value;K:value;;" with "\;" and friends inside the values (Wi-Fi, MECARD, MATMSG). */
    private fun pairs(s: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        var i = 0
        while (i < s.length) {
            if (s[i] == ';' || s[i].isWhitespace()) { i++; continue }
            val c = s.indexOf(':', i)
            if (c < 0) break
            val v = StringBuilder()
            var j = c + 1
            while (j < s.length && s[j] != ';') {
                if (s[j] == '\\' && j + 1 < s.length) j++
                v.append(s[j]); j++
            }
            if (v.isNotEmpty()) out += s.substring(i, c).trim().uppercase() to v.toString()
            i = j + 1
        }
        return out
    }

    private fun wifi(s: String): Result? {
        val p = pairs(s)
        val pass = p.first("P")
        val t = p.first("T").uppercase()
        val sec = when {
            t.isEmpty() -> if (pass.isEmpty()) "nopass" else "WPA"
            t == "NOPASS" -> "nopass"
            t == "WEP" || t == "SAE" -> t
            // A company network with user names: nothing the form can hold.
            "EAP" in t -> return null
            t.startsWith("WPA") -> "WPA"
            else -> return null
        }
        return Result(
            QrType.WIFI,
            QrFields(ssid = p.first("S"), wifiPassword = if (sec == "nopass") "" else pass, wifiSecurity = sec, wifiHidden = p.first("H").equals("true", true)),
            // R only says which older kinds of security a phone may fall back to.
            p.all { it.first in setOf("T", "S", "P", "H", "R") },
        )
    }

    private fun mail(s: String): Result {
        val q = query(s.substringAfter('?', ""))
        return Result(QrType.EMAIL, QrFields(email = decode(s.substringBefore('?')).trim(), subject = q.first("subject"), body = q.first("body")), q.all { it.first == "subject" || it.first == "body" })
    }

    private fun sms(s: String): Result {
        val end = s.indexOfFirst { it == ':' || it == '?' }
        if (end < 0) return Result(QrType.SMS, QrFields(phone = decode(s).trim()), true)
        val phone = decode(s.substring(0, end)).trim()
        if (s[end] == ':') return Result(QrType.SMS, QrFields(phone = phone, body = s.substring(end + 1)), true)
        val q = query(s.substring(end + 1))
        return Result(QrType.SMS, QrFields(phone = phone, body = q.first("body")), q.all { it.first == "body" })
    }

    private val place = Regex("^([-+]?[0-9.]+),([-+]?[0-9.]+)(,[^;?]*)?(?:;[^?]*)?(?:\\?(.*))?$", RegexOption.DOT_MATCHES_ALL)
    private val pin = Regex("^\\s*([-+]?[0-9.]+),\\s*([-+]?[0-9.]+)\\s*(?:\\((.*)\\))?\\s*$", RegexOption.DOT_MATCHES_ALL)

    private fun geo(s: String): Result? {
        val m = place.find(s) ?: return null
        val q = query(m.groupValues[4])
        val said = q.first("q")
        // "geo:0,0?q=48.85,2.35(Paris)": the pin in the question is the real place.
        val p = pin.find(said)
        // An address to search for, with no coordinates of its own.
        if (p == null && said.isNotEmpty()) return null
        return Result(
            QrType.LOCATION,
            QrFields(lat = p?.groupValues?.get(1) ?: m.groupValues[1], lon = p?.groupValues?.get(2) ?: m.groupValues[2], place = p?.groupValues?.get(3).orEmpty()),
            // How far a map zooms in isn't worth keeping; a height or anything else is.
            m.groupValues[3].isEmpty() && q.all { it.first == "q" || it.first == "z" },
        )
    }

    // ------------------------------------------------------------------ vCard, calendar

    private class Line(val name: String, val params: List<String>, val value: String)

    /** The lines of a vCard or calendar entry: folded ones joined, old quoted-printable text decoded. */
    private fun lines(t: String): List<Line> {
        val joined = ArrayList<String>()
        for (l in t.replace("\r\n", "\n").replace('\r', '\n').split('\n')) {
            val last = joined.lastOrNull()
            when {
                last != null && (l.startsWith(" ") || l.startsWith("\t")) -> joined[joined.size - 1] = last + l.substring(1)
                last != null && last.endsWith("=") && last.contains("QUOTED-PRINTABLE", true) -> joined[joined.size - 1] = last.dropLast(1) + l
                l.isNotBlank() -> joined += l
            }
        }
        return joined.mapNotNull { l ->
            var quoted = false
            val colon = l.indices.firstOrNull { i -> if (l[i] == '"') quoted = !quoted; l[i] == ':' && !quoted } ?: return@mapNotNull null
            val head = l.substring(0, colon).split(';')
            val params = head.drop(1).map { it.trim() }
            var v = l.substring(colon + 1)
            if (params.any { it.contains("QUOTED-PRINTABLE", true) }) {
                val cs = params.firstOrNull { it.startsWith("CHARSET=", true) }?.substringAfter('=')?.trim('"')
                v = quotedPrintable(v, runCatching { charset(cs ?: "UTF-8") }.getOrDefault(Charsets.UTF_8))
            }
            // "item1.TEL" (a group in front) is a TEL.
            Line(head[0].substringAfterLast('.').trim().uppercase(), params, v)
        }
    }

    private fun quotedPrintable(s: String, cs: java.nio.charset.Charset): String {
        val out = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val hex = if (s[i] == '=' && i + 2 < s.length) s.substring(i + 1, i + 3).toIntOrNull(16) else null
            if (hex != null) { out.write(hex); i += 3; continue }
            val end = s.indexOf('=', i + 1).let { if (it < 0) s.length else it }
            out.write(s.substring(i, end).toByteArray(cs))
            i = end
        }
        return String(out.toByteArray(), cs)
    }

    /** One value split at [at] (not at an escaped one), with "\n", "\,", "\;" and "\\" resolved. */
    private fun split(v: String, at: Char?): List<String> {
        val out = ArrayList<String>()
        val b = StringBuilder()
        var i = 0
        while (i < v.length) {
            val c = v[i]
            when {
                c == '\\' && i + 1 < v.length -> { i++; b.append(if (v[i] == 'n' || v[i] == 'N') '\n' else v[i]) }
                c == at -> { out += b.toString(); b.setLength(0) }
                else -> b.append(c)
            }
            i++
        }
        return out + b.toString()
    }

    private fun one(v: String) = split(v, null).first().trim()

    /** Collects a card's fields; a second, different value for the same field doesn't fit the form. */
    private class Card {
        val got = HashMap<String, String>()
        var whole = true
        fun put(key: String, v: String) { if (v.isBlank()) return; val had = got.putIfAbsent(key, v); if (had != null && had != v) whole = false }
        fun result(): Result {
            fun g(k: String) = got[k].orEmpty()
            return Result(
                QrType.CONTACT,
                QrFields(
                    name = g("FN").ifEmpty { g("N") }.replace('\n', ' '), org = g("ORG"), title = g("TITLE"), phone = g("TEL"), email = g("EMAIL"),
                    website = g("URL"), address = g("ADR"), note = g("NOTE"),
                ),
                whole,
            )
        }
    }

    private val cardNoise = setOf("BEGIN", "END", "VERSION", "PRODID", "REV", "UID", "KIND")

    private fun vcard(t: String): Result {
        val c = Card()
        val all = lines(t)
        if (all.count { it.name == "BEGIN" } > 1) c.whole = false
        for (l in all) when (l.name) {
            "FN", "TITLE", "NOTE", "EMAIL", "URL" -> c.put(l.name, one(l.value))
            "TEL" -> c.put("TEL", one(l.value).let { if (it.startsWith("tel:", true)) it.substring(4) else it })
            // Last; First; Middle; Prefix; Suffix
            "N" -> split(l.value, ';').map { it.trim() }.let { p -> c.put("N", listOfNotNull(p.getOrNull(3), p.getOrNull(1), p.getOrNull(2), p.getOrNull(0), p.getOrNull(4)).filter { it.isNotEmpty() }.joinToString(" ")) }
            "ORG" -> c.put("ORG", split(l.value, ';').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", "))
            "ADR" -> c.put("ADR", split(l.value, ';').map { it.trim() }.filter { it.isNotEmpty() }.joinToString(", "))
            in cardNoise -> Unit
            else -> if (l.value.isNotBlank()) c.whole = false
        }
        return c.result()
    }

    private fun mecard(s: String): Result {
        val c = Card()
        for ((k, v) in pairs(s)) when (k) {
            // Last,First
            "N" -> c.put("FN", if (',' in v) v.split(',', limit = 2).let { (last, first) -> "${first.trim()} ${last.trim()}".trim() } else v.trim())
            "TEL", "EMAIL", "URL", "ADR", "NOTE", "ORG", "TITLE" -> c.put(k, v.trim())
            else -> c.whole = false
        }
        return c.result()
    }

    private val eventNoise = setOf("BEGIN", "END", "VERSION", "PRODID", "CALSCALE", "METHOD", "UID", "DTSTAMP", "CREATED", "LAST-MODIFIED", "SEQUENCE", "STATUS", "TRANSP", "CLASS")
    private val stamp = Regex("^(\\d{4})(\\d{2})(\\d{2})(?:T(\\d{2})(\\d{2})(\\d{2})?(Z)?)?$")

    private fun event(t: String): Result? {
        val all = lines(t)
        var whole = all.count { it.name == "BEGIN" && !it.value.trim().equals("VCALENDAR", true) } == 1
        val got = HashMap<String, String>()
        for (l in all) when (l.name) {
            "SUMMARY", "LOCATION", "DESCRIPTION" -> got[l.name] = one(l.value)
            "DTSTART", "DTEND" -> {
                val (shown, exact) = date(l) ?: return null
                got[l.name] = shown
                if (!exact) whole = false
            }
            in eventNoise -> Unit
            else -> if (l.value.isNotBlank()) whole = false
        }
        return Result(QrType.EVENT, QrFields(eventTitle = got["SUMMARY"].orEmpty(), eventStart = got["DTSTART"].orEmpty(), eventEnd = got["DTEND"].orEmpty(), eventLocation = got["LOCATION"].orEmpty(), eventNote = got["DESCRIPTION"].orEmpty()), whole)
    }

    /**
     * "20261231T183000" as the form writes it: "2026-12-31 18:30", and whether that says all of it. A time in another zone
     * is given as this phone's time, so it's the right moment. Null when it can't be told what moment is meant.
     */
    private fun date(l: Line): Pair<String, Boolean>? {
        val m = stamp.find(l.value.trim()) ?: return null
        val (y, mo, d, h, mi, s, z) = m.destructured
        if (h.isEmpty()) return "$y-$mo-$d" to true
        val zone = if (z.isNotEmpty()) "UTC" else l.params.firstOrNull { it.startsWith("TZID=", true) }?.substringAfter('=')?.trim('"')
        val plain = "$y-$mo-$d $h:$mi"
        if (zone == null) return plain to (s.isEmpty() || s == "00")
        if (zone != "UTC" && zone !in TimeZone.getAvailableIDs()) return null
        val f = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).apply { isLenient = false }
        val at = f.apply { timeZone = TimeZone.getTimeZone(zone) }.parse(plain) ?: return null
        return f.apply { timeZone = TimeZone.getDefault() }.format(at) to false
    }
}

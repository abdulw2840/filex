package com.filex.app.core.qr

/** What a QR code can carry, and how each type is encoded (the formats phone cameras understand). */
enum class QrType(val label: String) {
    TEXT("Text"), URL("Link"), WIFI("Wi-Fi"), CONTACT("Contact"), EMAIL("Email"),
    PHONE("Phone"), SMS("SMS"), LOCATION("Location"), EVENT("Event"),
}

/** All form fields; each type reads the ones it needs. */
data class QrFields(
    val text: String = "",
    val url: String = "",
    val ssid: String = "", val wifiPassword: String = "", val wifiSecurity: String = "WPA", val wifiHidden: Boolean = false,
    val name: String = "", val org: String = "", val title: String = "", val phone: String = "", val email: String = "",
    val website: String = "", val address: String = "", val note: String = "",
    val subject: String = "", val body: String = "",
    val lat: String = "", val lon: String = "", val place: String = "",
    val eventTitle: String = "", val eventStart: String = "", val eventEnd: String = "", val eventLocation: String = "", val eventNote: String = "",
)

object QrPayload {
    /** Escapes the characters MECARD / Wi-Fi strings treat specially. */
    private fun esc(s: String) = buildString { s.filterNot { it.isISOControl() }.forEach { c -> if (c in "\\;,:\"") append('\\'); append(c) } }
    /** vCard text escaping. */
    private fun vc(s: String) = s.replace("\r", "").replace("\\", "\\\\").replace("\n", "\\n").replace(",", "\\,").replace(";", "\\;")

    /** Percent-encoded for a link; letters, digits and _-!.~'()* stay readable. */
    private fun enc(s: String) = buildString {
        for (x in s.toByteArray(Charsets.UTF_8)) {
            val c = (x.toInt() and 0xff).toChar()
            if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c in "_-!.~'()*") append(c) else append('%').append("%02X".format(x.toInt() and 0xff))
        }
    }

    /** A coordinate as maps read it (never "1.0E-5"); 7 decimals are about a centimetre. */
    private fun degrees(d: Double) = "%.7f".format(java.util.Locale.US, d).trimEnd('0').trimEnd('.').let { if (it == "-0") "0" else it }

    /** One-line value: line breaks would let a field inject extra vCard / URL lines. */
    private fun line(s: String) = s.trim().replace(Regex("[\\r\\n]+"), " ")

    /** Why [build] refuses these fields (null when they are fine, or simply empty). */
    fun problem(type: QrType, f: QrFields): String? = when (type) {
        QrType.URL -> if (Regex("^(javascript|data|vbscript|file|content|intent|about):", RegexOption.IGNORE_CASE).containsMatchIn(f.url.trim())) "This isn't a web link" else null
        QrType.WIFI ->
            if (f.ssid.isNotEmpty() && f.wifiSecurity != "nopass" && f.wifiPassword.isEmpty()) "Enter the Wi-Fi password, or choose \"No password\""
            else null
        QrType.EVENT -> if (f.eventTitle.isBlank()) null else {
            val s = f.eventStart.isNotBlank(); val e = f.eventEnd.isNotBlank()
            val sd = icsDate(f.eventStart); val ed = icsDate(f.eventEnd)
            when {
                s && sd == null -> "Start date isn't valid. Use 2026-12-31 or 2026-12-31 18:30"
                e && ed == null -> "End date isn't valid. Use 2026-12-31 or 2026-12-31 18:30"
                sd != null && ed != null && sd.length == ed.length && ed < sd -> "The end is before the start"
                else -> null
            }
        }
        else -> null
    }

    /** Null when the required fields are empty or invalid (see [problem]). */
    fun build(type: QrType, f: QrFields): String? = if (problem(type, f) != null) null else when (type) {
        QrType.TEXT -> f.text.ifEmpty { null }
        QrType.URL -> line(f.url).ifEmpty { null }?.let { if ("://" in it || it.startsWith("mailto:")) it else "https://$it" }
        QrType.WIFI -> f.ssid.ifEmpty { null }?.let {
            val sec = f.wifiSecurity.takeIf { s -> s in setOf("nopass", "WPA", "WEP", "SAE") } ?: "WPA"
            "WIFI:T:$sec;S:${esc(it)};" + (if (sec != "nopass") "P:${esc(f.wifiPassword)};" else "") + (if (f.wifiHidden) "H:true;" else "") + ";"
        }
        QrType.CONTACT -> if (f.name.isBlank() && f.phone.isBlank() && f.email.isBlank()) null else buildString {
            append("BEGIN:VCARD\nVERSION:3.0\n")
            if (f.name.isNotBlank()) {
                val parts = f.name.trim().split(Regex("\\s+"))
                append("N:${vc(parts.last())};${vc(parts.dropLast(1).joinToString(" "))};;;\n")
                append("FN:${vc(f.name.trim())}\n")
            }
            if (f.org.isNotBlank()) append("ORG:${vc(f.org)}\n")
            if (f.title.isNotBlank()) append("TITLE:${vc(f.title)}\n")
            if (f.phone.isNotBlank()) append("TEL;TYPE=CELL:${line(f.phone)}\n")
            if (f.email.isNotBlank()) append("EMAIL:${line(f.email)}\n")
            if (f.website.isNotBlank()) append("URL:${line(f.website)}\n")
            if (f.address.isNotBlank()) append("ADR:;;${vc(f.address)};;;;\n")
            if (f.note.isNotBlank()) append("NOTE:${vc(f.note)}\n")
            append("END:VCARD")
        }
        QrType.EMAIL -> line(f.email).ifEmpty { null }?.let {
            val q = listOfNotNull(
                f.subject.takeIf { s -> s.isNotEmpty() }?.let { s -> "subject=${enc(s)}" },
                f.body.takeIf { s -> s.isNotEmpty() }?.let { s -> "body=${enc(s)}" },
            )
            "mailto:$it" + if (q.isEmpty()) "" else "?" + q.joinToString("&")
        }
        QrType.PHONE -> line(f.phone).ifEmpty { null }?.let { "tel:$it" }
        QrType.SMS -> line(f.phone).ifEmpty { null }?.let { "SMSTO:$it:${f.body}" }
        QrType.LOCATION -> {
            val lat = f.lat.trim().toDoubleOrNull(); val lon = f.lon.trim().toDoubleOrNull()
            if (lat == null || lon == null || lat !in -90.0..90.0 || lon !in -180.0..180.0) null
            else (degrees(lat) + "," + degrees(lon)).let { at -> "geo:$at" + if (f.place.isNotBlank()) "?q=$at(${enc(f.place)})" else "" }
        }
        QrType.EVENT -> f.eventTitle.ifBlank { null }?.let {
            buildString {
                append("BEGIN:VEVENT\nSUMMARY:${vc(it)}\n")
                icsDate(f.eventStart)?.let { d -> append("DTSTART:$d\n") }
                icsDate(f.eventEnd)?.let { d -> append("DTEND:$d\n") }
                if (f.eventLocation.isNotBlank()) append("LOCATION:${vc(f.eventLocation)}\n")
                if (f.eventNote.isNotBlank()) append("DESCRIPTION:${vc(f.eventNote)}\n")
                append("END:VEVENT")
            }
        }
    }

    /** "2026-12-31 18:30" or "2026-12-31" -> 20261231T183000 / 20261231. */
    fun icsDate(s: String): String? {
        val m = Regex("""^\s*(\d{4})-(\d{1,2})-(\d{1,2})(?:[ T](\d{1,2}):(\d{2}))?\s*$""").find(s) ?: return null
        val (y, mo, d, h, mi) = m.destructured
        val yi = y.toInt(); val moi = mo.toInt(); val di = d.toInt()
        if (moi !in 1..12) return null
        val maxDay = java.util.GregorianCalendar(yi, moi - 1, 1).getActualMaximum(java.util.Calendar.DAY_OF_MONTH)
        if (di !in 1..maxDay) return null
        if (h.isNotEmpty() && (h.toInt() !in 0..23 || mi.toInt() !in 0..59)) return null
        val date = y + mo.padStart(2, '0') + d.padStart(2, '0')
        return if (h.isEmpty()) date else date + "T" + h.padStart(2, '0') + mi + "00"
    }
}

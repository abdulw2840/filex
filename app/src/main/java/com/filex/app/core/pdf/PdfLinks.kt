package com.filex.app.core.pdf

/**
 * The address a web link in a PDF opens, or null when it's not one to follow. Links for the browser, mail, the phone
 * and maps are; "javascript:", "intent:", "file:", "content:" and any other kind could start other apps' screens or
 * run scripts. A bare "example.com/page" or "example.com:8080" becomes https.
 */
internal fun webLink(raw: String): String? {
    val t = raw.filterNot { it.isISOControl() }.trim()
    if (t.isEmpty()) return null
    val scheme = Regex("^([A-Za-z][A-Za-z0-9+.-]*):").find(t)?.groupValues?.get(1)?.lowercase()
    if (scheme in setOf("http", "https", "mailto", "tel")) return t
    // "example.com:8080/x" looks like it has a scheme; a real scheme has no dot and isn't followed by a port.
    val hostWithPort = scheme != null && '.' in scheme && Regex("^[^/:]+:\\d{1,5}(?:[/?#].*)?$").matches(t)
    if (scheme != null && !hostWithPort) return null
    val host = t.trimStart('/').substringBefore('/').substringBefore('?').substringBefore('#')
    if ('.' !in host || host.any { it.isWhitespace() }) return null
    return "https://" + t.trimStart('/')
}

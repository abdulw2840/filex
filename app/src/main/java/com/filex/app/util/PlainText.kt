package com.filex.app.util

/** Text from another device, made safe to show in one line. */
object PlainText {
    /**
     * [s] on one line of at most [max] characters: no line breaks or other control characters (a name can't fake a
     * second entry), and no marks that turn the reading direction around ("cod.exe" can't pose as "exe.doc").
     */
    fun line(s: String, max: Int): String {
        val clean = s.filterNot { it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' || it == '\u2028' || it == '\u2029' }.trim()
        if (clean.length <= max) return clean
        // Not through the middle of an emoji.
        val end = if (clean[max - 1].isHighSurrogate()) max - 1 else max
        return clean.substring(0, end) + "…"
    }
}

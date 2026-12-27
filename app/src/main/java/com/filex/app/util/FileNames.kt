package com.filex.app.util

/**
 * Android's file systems allow 255 *bytes* per name, not characters: a name in Chinese, Japanese or emoji
 * passes a 200-character check and is still refused ("File name too long"). Names that come from outside
 * (a server, another phone) are fitted here.
 */
object FileNames {
    /** [name] cut to at most [maxBytes] UTF-8 bytes, keeping its extension and never splitting a character. */
    fun fit(name: String, maxBytes: Int = 200): String {
        if (utf8Bytes(name) <= maxBytes) return name
        val dot = name.lastIndexOf('.')
        // An "extension" that takes up (nearly) the whole allowance isn't one worth keeping.
        val ext = if (dot > 0 && name.length - dot <= 16) name.substring(dot).takeIf { utf8Bytes(it) <= maxBytes / 2 }.orEmpty() else ""
        val base = if (ext.isEmpty()) name else name.substring(0, dot)
        val budget = (maxBytes - utf8Bytes(ext)).coerceAtLeast(1)
        val out = StringBuilder()
        var used = 0
        var i = 0
        while (i < base.length) {
            val cp = base.codePointAt(i)
            val n = bytesOf(cp)
            if (used + n > budget) break
            out.appendCodePoint(cp)
            used += n
            i += Character.charCount(cp)
        }
        // Cutting can leave nothing, "." or "..": those would mean a folder.
        val cut = out.toString().trimEnd() + ext
        return if (cut.isEmpty() || cut == "." || cut == "..") "_" else cut
    }

    /**
     * A hidden temporary name for writing [name] beside it: never too long (the name itself may already use all of
     * Android's 255 bytes, and then "name + .part" can't be created) and never one another job is using.
     */
    fun temp(name: String, tail: String): String =
        "." + fit(name.trimStart('.').ifEmpty { "file" }, 120) + "." + java.util.UUID.randomUUID().toString().take(8) + "." + tail

    private fun utf8Bytes(s: String): Int {
        var n = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            n += bytesOf(cp)
            i += Character.charCount(cp)
        }
        return n
    }

    private fun bytesOf(cp: Int) = when {
        cp < 0x80 -> 1
        cp < 0x800 -> 2
        cp < 0x10000 -> 3
        else -> 4
    }
}

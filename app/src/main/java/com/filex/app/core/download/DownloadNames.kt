package com.filex.app.core.download

import android.webkit.MimeTypeMap

/**
 * Picks a download's file name the way desktop browsers do: the server's name (Content-Disposition,
 * including the "filename*=UTF-8''…" form), else the last part of the link, and the extension it
 * already has is kept. Android's URLUtil.guessFileName swaps the extension for one matching the
 * reported type, and servers often report big files as "application/octet-stream": "os.zip" became
 * "os.bin".
 */
object DownloadNames {
    /** Types that only mean "some file": never a reason to change or add an extension. */
    private val generic = setOf(
        "application/octet-stream", "binary/octet-stream", "application/binary", "application/download",
        "application/force-download", "application/x-download", "application/unknown", "application/x-msdownload",
    )

    fun guess(url: String, disposition: String?, mime: String?): String {
        var name = disposition?.let(::fromDisposition) ?: fromUrl(url) ?: "download"
        name = clean(name).ifBlank { "download" }
        val type = mime?.substringBefore(';')?.trim()?.lowercase()
        if (!name.contains('.') && type != null && type !in generic) {
            MimeTypeMap.getSingleton().getExtensionFromMimeType(type)?.let { name += ".$it" }
        }
        // 255 bytes per name, and the .part file adds ~30: long Chinese or emoji names are fitted by bytes.
        return com.filex.app.util.FileNames.fit(name.take(200))
    }

    /** filename*=UTF-8''na%20me.zip (wins, it carries the real characters) or filename="name.zip". */
    fun fromDisposition(d: String): String? {
        Regex("filename\\*\\s*=\\s*([^';]*)'[^']*'([^;]+)", RegexOption.IGNORE_CASE).find(d)?.let { m ->
            val charset = m.groupValues[1].trim().ifEmpty { "UTF-8" }
            val raw = m.groupValues[2].trim().trim('"')
            runCatching { java.net.URLDecoder.decode(raw.replace("+", "%2B"), charset) }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        }
        Regex("filename\\s*=\\s*\"([^\"]*)\"", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { return it }
        return Regex("filename\\s*=\\s*([^;]+)", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
    }

    /** Last part of the link's path (decoded, without ?query or #fragment). */
    fun fromUrl(url: String): String? {
        val path = runCatching { java.net.URI(url).rawPath }.getOrNull()
            ?: url.substringBefore('#').substringBefore('?')
        val last = path.trimEnd('/').substringAfterLast('/')
        if (last.isBlank()) return null
        return runCatching { java.net.URLDecoder.decode(last.replace("+", "%2B"), "UTF-8") }.getOrDefault(last).takeIf { it.isNotBlank() }
    }

    /** No folders, characters Android/FAT refuse, control characters, or leading dots. */
    /** "bytes 100-199/5000" → (100, 5000); the total is -1 when the server doesn't say. Null: not a range at all. */
    fun contentRange(h: String?): Pair<Long, Long>? {
        val m = Regex("^\\s*bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)\\s*$", RegexOption.IGNORE_CASE).find(h ?: return null) ?: return null
        val start = m.groupValues[1].toLongOrNull() ?: return null
        val end = m.groupValues[2].toLongOrNull() ?: return null
        if (end < start) return null
        return start to (m.groupValues[3].toLongOrNull() ?: -1L)
    }

    /**
     * Whether a file is still the one a download started with. The ETag decides; when it differs but the date is the
     * same, it's one of several servers giving the same file (they often make up their own ETags). Nothing to compare = yes.
     */
    fun sameVersion(etag: String?, modified: String?, etagNow: String?, modifiedNow: String?): Boolean {
        fun tag(t: String) = t.trim().removePrefix("W/")
        if (etag != null && etagNow != null && tag(etag) == tag(etagNow)) return true
        if (modified != null && modifiedNow != null) return modified.trim() == modifiedNow.trim()
        return etag == null || etagNow == null
    }

    fun clean(name: String): String = name.substringAfterLast('/').substringAfterLast('\\')
        .replace(Regex("[\\u0000-\\u001f\\u007f:*?\"<>|]"), "_").trim().trimStart('.', ' ', '\t').trim()
        .let { if (it.isBlank() || it == "." || it == "..") "" else it }
}

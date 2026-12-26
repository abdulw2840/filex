package com.filex.app.core.teledrive

/**
 * TeleDrive keeps no index of its own on Telegram: every file is a message, and its place in the
 * folder tree lives in the caption. Compatible with the old Files app:
 *
 *     #td_path:/Photos/2024
 *     #td_name:holiday.jpg        (only when the name differs from the document's file name)
 *     optional note
 *
 * Empty folders are text messages "[TeleDrive Folder] #td_path:/Photos/2024".
 */
object DrivePaths {
    const val FOLDER_MARKER = "[TeleDrive Folder]"
    private val PATH_TAG = Regex("#td_path:([^\\n]*)")
    private val NAME_TAG = Regex("(?m)^\\s*#td_name:([^\\n]*)")

    fun normalize(raw: String): String {
        val parts = raw.trim().replace('\\', '/').split('/').filter { it.isNotBlank() && it != "." && it != ".." }
        return if (parts.isEmpty()) "/" else "/" + parts.joinToString("/")
    }

    fun parent(path: String): String? {
        val n = normalize(path)
        if (n == "/") return null
        val i = n.lastIndexOf('/')
        return if (i <= 0) "/" else n.substring(0, i)
    }

    fun name(path: String): String = normalize(path).substringAfterLast('/')

    fun join(folder: String, name: String): String {
        val n = normalize(folder)
        return if (n == "/") "/$name" else "$n/$name"
    }

    /** True if [path] is [folder] or anywhere below it. */
    fun isSameOrInside(path: String, folder: String): Boolean {
        val p = normalize(path); val f = normalize(folder)
        return f == "/" || p == f || p.startsWith("$f/")
    }

    /** The first path segment of [candidate] below [parent], or null if it isn't strictly inside. */
    fun directChild(parent: String, candidate: String): String? {
        val p = normalize(parent); val c = normalize(candidate)
        if (p == c) return null
        val rest = if (p == "/") c.removePrefix("/") else if (c.startsWith("$p/")) c.removePrefix("$p/") else return null
        return rest.substringBefore('/').takeIf { it.isNotEmpty() }
    }

    /** Moves [path] from under [oldPrefix] to under [newPrefix]. */
    fun rebase(path: String, oldPrefix: String, newPrefix: String): String {
        val p = normalize(path); val o = normalize(oldPrefix); val n = normalize(newPrefix)
        if (p == o) return n
        val rest = if (o == "/") p else p.removePrefix(o)
        return normalize(n + rest)
    }

    /** A name Telegram and every file system accept. */
    fun cleanName(raw: String): String {
        // Separators and control characters out; "." and ".." would mean the folder itself or its parent.
        val n = raw.trim().replace(Regex("[/\\\\\u0000-\u001f]"), "_")
        return if (n == "." || n == "..") "_" else n
    }

    data class Caption(val folder: String, val name: String?, val note: String?)

    fun parse(caption: String?): Caption {
        val raw = caption.orEmpty()
        val folder = PATH_TAG.find(raw)?.groupValues?.get(1)?.let(::normalize) ?: "/"
        val name = NAME_TAG.find(raw)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
        val note = raw.replace(PATH_TAG, "").replace(NAME_TAG, "").replace(FOLDER_MARKER, "").trim().takeIf { it.isNotEmpty() }
        return Caption(folder, name, note)
    }

    fun format(folder: String, name: String?, note: String?): String = buildString {
        append("#td_path:").append(normalize(folder))
        if (!name.isNullOrBlank()) append("\n#td_name:").append(name.trim())
        if (!note.isNullOrBlank()) append('\n').append(note.trim())
    }

    fun isFolderMarker(text: String?) = text?.contains(FOLDER_MARKER) == true
    fun folderMarker(folder: String) = "$FOLDER_MARKER " + format(folder, null, null)
}

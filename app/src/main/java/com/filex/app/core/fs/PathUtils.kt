package com.filex.app.core.fs

object PathUtils {
    fun parent(path: String): String? {
        if (path == "/" || path.isEmpty()) return null
        val p = path.trimEnd('/').substringBeforeLast('/', "")
        return p.ifEmpty { "/" }
    }

    fun name(path: String): String = if (path == "/") "/" else path.trimEnd('/').substringAfterLast('/')

    fun join(dir: String, name: String): String = if (dir.endsWith("/")) dir + name else "$dir/$name"

    /** True when [child] equals [ancestor] or lies anywhere beneath it. */
    fun isSameOrInside(child: String, ancestor: String): Boolean =
        child == ancestor || child.startsWith(ancestor.trimEnd('/') + "/")

    /** Rejects names that would escape the folder or that Android filesystems refuse. */
    fun validateName(name: String): String? = when {
        name.isBlank() -> "Name cannot be empty"
        name == "." || name == ".." -> "Invalid name"
        name.contains('/') -> "Name cannot contain /"
        name.contains('\u0000') -> "Invalid character"
        // Line breaks would split the name in two in shell listings (root / Shizuku).
        name.contains('\n') || name.contains('\r') -> "Name cannot contain a line break"
        name.toByteArray().size > 255 -> "Name is too long"
        else -> null
    }

    /** "file.txt" -> "file (1).txt", "folder" -> "folder (1)", skipping names that already exist. */
    fun uniqueName(dir: String, name: String, isDirectory: Boolean, exists: (String) -> Boolean): String {
        val dot = if (isDirectory) -1 else name.lastIndexOf('.').takeIf { it > 0 } ?: -1
        val base0 = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        var i = 1
        while (true) {
            // Names are capped at 255 bytes: the base is shortened (whole characters) so " (n)" still fits.
            var base = base0
            while (base.isNotEmpty() && "$base ($i)$ext".toByteArray().size > 255) {
                base = base.substring(0, base.offsetByCodePoints(base.length, -1))
            }
            val candidate = "$base ($i)$ext"
            if (!exists(join(dir, candidate))) return candidate
            i++
        }
    }
}

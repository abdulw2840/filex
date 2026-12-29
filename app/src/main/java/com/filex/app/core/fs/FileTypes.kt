package com.filex.app.core.fs

import android.webkit.MimeTypeMap

enum class FileKind { FOLDER, IMAGE, VIDEO, AUDIO, APK, ARCHIVE, PDF, DOCUMENT, TEXT, CODE, OTHER }

object FileTypes {
    private val archive = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "lz4", "zst", "apks", "apkm", "xapk", "jar")
    private val doc = setOf(
        "doc", "docx", "docm", "dotx", "dotm", "xls", "xlsx", "xlsm", "xltx", "xltm",
        "ppt", "pptx", "pptm", "ppsx", "ppsm", "potx", "potm", "odt", "ods", "odp", "rtf", "epub",
        "dot", "xlt", "pps", "pot", "ott", "ots", "otp",
    )
    private val text = setOf("txt", "md", "markdown", "csv", "tsv", "log", "ini", "conf", "cfg", "prop", "properties", "srt", "nfo")
    private val code = setOf(
        "kt", "kts", "java", "py", "js", "ts", "jsx", "tsx", "c", "h", "cpp", "hpp", "cs", "go", "rs", "rb", "php",
        "sh", "bash", "zsh", "html", "htm", "css", "scss", "xml", "json", "yaml", "yml", "toml", "gradle", "sql",
        "lua", "dart", "swift", "smali", "bat", "ps1",
    )

    fun mimeOf(item: FileItem): String = if (item.isDirectory) "inode/directory" else mimeOf(item.extension)

    fun mimeOf(ext: String): String = when (ext) {
        "apk" -> "application/vnd.android.package-archive"
        "" -> "*/*"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
            ?: if (ext in text || ext in code) "text/plain" else "*/*"
    }

    /** Ending → kind: asked for every file of every folder, and by the cleaner for all there are. */
    private val kinds = java.util.concurrent.ConcurrentHashMap<String, FileKind>()

    fun kindOf(item: FileItem): FileKind {
        if (item.isDirectory) return FileKind.FOLDER
        val e = item.extension
        kinds[e]?.let { return it }
        // Names can end in anything: only so many are remembered.
        return kindOf(e).also { if (kinds.size < 2000) kinds[e] = it }
    }

    private fun kindOf(e: String): FileKind {
        val mime = mimeOf(e)
        return when {
            e == "apk" -> FileKind.APK
            e in archive -> FileKind.ARCHIVE
            e == "pdf" -> FileKind.PDF
            mime.startsWith("image/") -> FileKind.IMAGE
            mime.startsWith("video/") -> FileKind.VIDEO
            mime.startsWith("audio/") -> FileKind.AUDIO
            e in doc -> FileKind.DOCUMENT
            e in code -> FileKind.CODE
            e in text || mime.startsWith("text/") -> FileKind.TEXT
            else -> FileKind.OTHER
        }
    }
}

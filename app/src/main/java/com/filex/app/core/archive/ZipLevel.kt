package com.filex.app.core.archive

import net.lingala.zip4j.model.enums.CompressionLevel

/** ZIP compression, in plain words. (Deflate levels 1 / 5 / 9, or stored.) */
enum class ZipLevel(val label: String, val hint: String, val deflate: CompressionLevel?) {
    FAST("Fast", "Finishes quickest, file is a bit bigger", CompressionLevel.FASTEST),
    BALANCED("Balanced", "Good size at good speed — best for most files", CompressionLevel.NORMAL),
    SMALLEST("Smallest", "Smallest file, takes longer", CompressionLevel.ULTRA),
    STORE("No compression", "Just bundles the files together, instantly", null);

    companion object {
        val DEFAULT = BALANCED

        /** Reads a saved choice, including names from older versions. */
        fun fromSaved(name: String?): ZipLevel = when (name) {
            null -> DEFAULT
            "FASTEST" -> FAST
            "NORMAL", "FAST" -> BALANCED
            "MAXIMUM", "ULTRA" -> SMALLEST
            else -> entries.firstOrNull { it.name == name } ?: DEFAULT
        }

        /** Formats that are already compressed: deflating them again only costs time. */
        private val precompressed = setOf(
            "jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "gif",
            "mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v", "ts",
            "mp3", "m4a", "aac", "ogg", "opus", "flac", "wma",
            "zip", "7z", "rar", "gz", "tgz", "bz2", "xz", "zst", "lz4", "apk", "apks", "apkm", "xapk", "jar", "aab",
            "docx", "xlsx", "pptx", "epub", "odt", "ods", "odp",
        )

        fun isPrecompressed(name: String) = name.substringAfterLast('.', "").lowercase() in precompressed
    }
}

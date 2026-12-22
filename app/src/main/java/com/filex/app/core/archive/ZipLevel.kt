package com.filex.app.core.archive

import net.lingala.zip4j.model.enums.CompressionLevel

/** ZIP compression, in plain words. (Deflate levels 1 / 5 / 9, or stored.) */
enum class ZipLevel(val label: String, val hint: String, val deflate: CompressionLevel?, /** gzip/bzip2 1–9 */ val gz: Int, /** xz/7z preset 0–6 */ val xz: Int, /** The same choice as a number 0–9 (what 7-Zip and the slider use) */ val value: Int) {
    FASTEST("Fastest", "Quickest of all; the file shrinks only a little", CompressionLevel.FASTEST, 1, 0, 1),
    FAST("Fast", "Quick, file is a bit bigger", CompressionLevel.FAST, 3, 1, 3),
    BALANCED("Balanced", "Good size at good speed — best for most files", CompressionLevel.NORMAL, 6, 3, 5),
    MAXIMUM("Maximum", "Smaller file, takes noticeably longer", CompressionLevel.MAXIMUM, 8, 5, 7),
    SMALLEST("Smallest", "Smallest file, slowest", CompressionLevel.MAXIMUM, 9, 6, 9),
    STORE("No compression", "Just bundles the files together, instantly", null, 0, 0, 0);

    companion object {
        val DEFAULT = BALANCED

        /** The preset closest to a slider value 0–9. */
        fun fromValue(v: Int): ZipLevel = when {
            v <= 0 -> STORE
            v <= 2 -> FASTEST
            v <= 4 -> FAST
            v <= 6 -> BALANCED
            v <= 8 -> MAXIMUM
            else -> SMALLEST
        }

        /** Reads a saved choice, including names from older versions. */
        fun fromSaved(name: String?): ZipLevel = when (name) {
            null -> DEFAULT
            "NORMAL" -> BALANCED
            "ULTRA" -> SMALLEST
            else -> entries.firstOrNull { it.name == name } ?: DEFAULT
        }

        /** Formats that are already compressed: deflating them again only costs time. */
        private val precompressed = setOf(
            "jpg", "jpeg", "png", "webp", "heic", "heif", "avif", "gif",
            "mp4", "mkv", "webm", "mov", "avi", "3gp", "m4v", "ts",
            "mp3", "m4a", "aac", "ogg", "opus", "flac", "wma",
            "zip", "7z", "rar", "gz", "tgz", "bz2", "xz", "zst", "lz4",
            "docx", "xlsx", "pptx", "epub", "odt", "ods", "odp",
        )

        fun isPrecompressed(name: String) = name.substringAfterLast('.', "").lowercase() in precompressed
    }
}

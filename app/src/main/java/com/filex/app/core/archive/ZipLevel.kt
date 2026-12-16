package com.filex.app.core.archive

import net.lingala.zip4j.model.enums.CompressionLevel

/** User-facing ZIP compression levels (deflate 0–9). */
enum class ZipLevel(val label: String, val hint: String, val deflate: CompressionLevel?) {
    STORE("Store", "No compression · fastest", null),
    FASTEST("Fastest", "Level 1", CompressionLevel.FASTEST),
    FAST("Fast", "Level 3", CompressionLevel.FAST),
    NORMAL("Normal", "Level 5", CompressionLevel.NORMAL),
    MAXIMUM("Maximum", "Level 7", CompressionLevel.MAXIMUM),
    ULTRA("Ultra", "Level 9 · smallest, slowest", CompressionLevel.ULTRA);

    companion object {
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

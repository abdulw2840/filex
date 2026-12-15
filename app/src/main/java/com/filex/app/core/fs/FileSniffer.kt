package com.filex.app.core.fs

/** Guesses a file's type from its first bytes, for files with no / unknown extension. */
object FileSniffer {
    fun kind(fs: FileSystem, path: String): FileKind? = runCatching {
        val b = ByteArray(32)
        val n = fs.openRead(path).use { s -> var r = 0; while (r < b.size) { val k = s.read(b, r, b.size - r); if (k <= 0) break; r += k }; r }
        kindOf(b, n)
    }.getOrNull()

    fun kindOf(b: ByteArray, n: Int): FileKind? {
        fun at(off: Int, vararg sig: Int) = n >= off + sig.size && sig.indices.all { (b[off + it].toInt() and 0xFF) == sig[it] }
        fun ascii(off: Int, s: String) = at(off, *s.map { it.code }.toIntArray())
        return when {
            ascii(0, "%PDF") -> FileKind.PDF
            at(0, 0xFF, 0xD8, 0xFF) || at(0, 0x89, 0x50, 0x4E, 0x47) || ascii(0, "GIF8") ||
                (ascii(0, "RIFF") && ascii(8, "WEBP")) || ascii(0, "BM") && n > 14 && b[6].toInt() == 0 -> FileKind.IMAGE
            ascii(4, "ftyp") && (ascii(8, "heic") || ascii(8, "heix") || ascii(8, "avif") || ascii(8, "mif1")) -> FileKind.IMAGE
            ascii(4, "ftyp") && (ascii(8, "M4A ") || ascii(8, "M4B ")) -> FileKind.AUDIO
            ascii(4, "ftyp") || at(0, 0x1A, 0x45, 0xDF, 0xA3) || (ascii(0, "RIFF") && ascii(8, "AVI ")) -> FileKind.VIDEO
            ascii(0, "ID3") || at(0, 0xFF, 0xFB) || at(0, 0xFF, 0xF3) || at(0, 0xFF, 0xF2) || ascii(0, "OggS") ||
                ascii(0, "fLaC") || (ascii(0, "RIFF") && ascii(8, "WAVE")) -> FileKind.AUDIO
            at(0, 0x50, 0x4B, 0x03, 0x04) || ascii(0, "7z") && at(2, 0xBC, 0xAF, 0x27, 0x1C) || ascii(0, "Rar!") || at(0, 0x1F, 0x8B) -> FileKind.ARCHIVE
            else -> null
        }
    }
}

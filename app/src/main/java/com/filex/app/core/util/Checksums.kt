package com.filex.app.core.util

import java.io.File
import java.security.MessageDigest
import java.util.zip.CRC32

/** All common checksums of a file, computed in one read. */
object Checksums {
    val ALGORITHMS = listOf("CRC32", "MD5", "SHA-1", "SHA-256", "SHA-512")

    fun compute(file: File, onProgress: (Long) -> Unit = {}, cancelled: () -> Boolean = { false }): Map<String, String> =
        compute(file.inputStream(), onProgress, cancelled)

    /** Same, from any stream (a file only root can read, one inside an archive or on a server); closes [input]. */
    fun compute(input: java.io.InputStream, onProgress: (Long) -> Unit = {}, cancelled: () -> Boolean = { false }): Map<String, String> {
        val digests = listOf("MD5", "SHA-1", "SHA-256", "SHA-512").associateWith { MessageDigest.getInstance(it) }
        val crc = CRC32()
        val buf = ByteArray(1024 * 1024)
        var done = 0L
        input.use { i ->
            while (true) {
                if (cancelled()) throw InterruptedException()
                val n = i.read(buf)
                if (n < 0) break
                crc.update(buf, 0, n)
                digests.values.forEach { it.update(buf, 0, n) }
                done += n
                onProgress(done)
            }
        }
        return linkedMapOf("CRC32" to "%08x".format(crc.value)) + digests.mapValues { (_, d) -> d.digest().joinToString("") { "%02x".format(it) } }
    }

    /** Which algorithm a pasted checksum matches, if any (case and spaces ignored). */
    fun match(results: Map<String, String>, pasted: String): String? {
        val p = pasted.lowercase().filter { it.isLetterOrDigit() }
        if (p.isEmpty()) return null
        return results.entries.firstOrNull { it.value == p }?.key
    }
}

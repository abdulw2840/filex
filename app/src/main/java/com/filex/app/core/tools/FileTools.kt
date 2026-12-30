package com.filex.app.core.tools

import com.filex.app.core.ops.TaskContext
import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/** The "Tools" menu of the browser: split, merge, encrypt, decrypt, swap names, links, file list. Originals are never changed. */
object FileTools {
    private const val BUF = 256 * 1024

    /** For one file of several: how many there are, and how big, is known already. */
    class OneOfMany(task: TaskContext) : TaskContext by task { override fun setTotals(items: Int, bytes: Long) {} }

    private suspend fun pump(input: InputStream, out: OutputStream, ctx: TaskContext, limit: Long = Long.MAX_VALUE): Long {
        val buf = ByteArray(BUF)
        var total = 0L
        while (total < limit) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buf, 0, minOf(buf.size.toLong(), limit - total).toInt())
            if (n < 0) break
            out.write(buf, 0, n); total += n; ctx.progressBytes(n.toLong())
        }
        return total
    }

    private fun free(f: File): File {
        // A link that leads nowhere counts as taken: writing to it would create a file wherever it points.
        fun taken(x: File) = x.exists() || java.nio.file.Files.isSymbolicLink(x.toPath())
        if (!taken(f)) return f
        val base = f.name.substringBeforeLast('.').ifEmpty { f.name }
        val ext = f.name.substringAfterLast('.', "").let { if (it.isEmpty() || it == f.name) "" else ".$it" }
        var i = 2
        while (true) { val c = File(f.parentFile, "$base ($i)$ext"); if (!taken(c)) return c; i++ }
    }

    /** Splits [file] into name.001, name.002, … next to it (or in [dir]); the original stays. */
    suspend fun split(file: File, partBytes: Long, dir: File, ctx: TaskContext): List<File> {
        require(partBytes > 0)
        val count = ((file.length() + partBytes - 1) / partBytes).toInt().coerceAtLeast(1)
        ctx.setTotals(count, file.length())
        val names = (1..count).map { File(dir, "${file.name}.${it.toString().padStart(3, '0')}") }
        names.firstOrNull { it.exists() || java.nio.file.Files.isSymbolicLink(it.toPath()) }?.let { throw IllegalStateException("\"${it.name}\" already exists") }
        val parts = ArrayList<File>()
        try {
            file.inputStream().buffered(BUF).use { input ->
                for (part in names) {
                    parts += part
                    FileOutputStream(part).use { pump(input, it, ctx, partBytes) }
                    ctx.step(part.name)
                }
            }
        } catch (e: Throwable) {
            // A cancelled or failed split used to leave half a set of parts behind.
            parts.forEach { it.delete() }
            throw e
        }
        return parts
    }

    /** Joins [parts] (in name order) into one file; for name.001 the result is "name". */
    suspend fun merge(parts: List<File>, dir: File, ctx: TaskContext): File {
        // Number order, not text order: after "x.999" comes "x.1000" (text order put it before "x.101",
        // which joined big files in the wrong order).
        val sorted = parts.sortedWith(compareBy(com.filex.app.core.fs.NaturalOrder) { it.name })
        val numbered = sorted.map { Regex("\\.(\\d{3,})$").find(it.name)?.groupValues?.get(1)?.toIntOrNull() }
        if (numbered.all { it != null } && sorted.size > 1) {
            numbered.forEachIndexed { i, n ->
                if (n != numbered.first()!! + i) throw IllegalStateException("Part ${"%03d".format(java.util.Locale.ROOT, numbered.first()!! + i)} is missing")
            }
        }
        val first = sorted.first().name
        val name = if (Regex("\\.\\d{3}$").containsMatchIn(first)) first.dropLast(4) else first.substringBeforeLast('.') + " (merged)." + first.substringAfterLast('.', "bin")
        val out = free(File(dir, name))
        ctx.setTotals(sorted.size, sorted.sumOf { it.length() })
        try {
            FileOutputStream(out).use { o -> sorted.forEach { p -> p.inputStream().use { pump(it, o, ctx) }; ctx.step(p.name) } }
        } catch (e: Throwable) { out.delete(); throw e }
        return out
    }

    private val MAGIC = "FILEXENC1".toByteArray()

    private fun key(password: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, 210_000, 256)
        return try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded } finally { spec.clearPassword() }
    }

    private fun aead(k: ByteArray) = AesGcmHkdfStreaming(k, "HmacSha256", 32, 1 shl 20, 0)

    /** Writes "name.enc": a small header (magic + salt) then AES-256-GCM segments. */
    suspend fun encrypt(file: File, password: String, dir: File, ctx: TaskContext): File {
        val out = free(File(dir, file.name + ".enc"))
        ctx.setTotals(1, file.length())
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        ctx.status("Preparing key")
        val k = key(password, salt)
        try {
            FileOutputStream(out).use { raw ->
                raw.write(MAGIC); raw.write(salt)
                aead(k).newEncryptingStream(raw, MAGIC).use { enc -> file.inputStream().use { pump(it, enc, ctx) } }
            }
        } catch (e: Throwable) { out.delete(); throw e }
        ctx.step(out.name)
        return out
    }

    fun isEncrypted(file: File): Boolean = runCatching {
        file.inputStream().use { i -> val b = ByteArray(MAGIC.size); i.read(b) == MAGIC.size && b.contentEquals(MAGIC) }
    }.getOrDefault(false)

    suspend fun decrypt(file: File, password: String, dir: File, ctx: TaskContext): File {
        val out = free(File(dir, if (file.name.endsWith(".enc")) file.name.removeSuffix(".enc") else file.name + ".dec"))
        ctx.setTotals(1, file.length())
        try {
            file.inputStream().use { raw ->
                val head = ByteArray(MAGIC.size).also { raw.readNBytesCompat(it) }
                if (!head.contentEquals(MAGIC)) throw IllegalStateException("This file wasn't encrypted by filex")
                val salt = ByteArray(16).also { raw.readNBytesCompat(it) }
                ctx.status("Preparing key")
                val k = key(password, salt)
                try {
                    FileOutputStream(out).use { o ->
                        // Tell write failures (disk full, no permission) apart from decrypt failures.
                        val w = object : java.io.FilterOutputStream(o) {
                            override fun write(b: Int) { try { o.write(b) } catch (e: java.io.IOException) { throw WriteFailure(e) } }
                            override fun write(b: ByteArray, off: Int, len: Int) { try { o.write(b, off, len) } catch (e: java.io.IOException) { throw WriteFailure(e) } }
                        }
                        aead(k).newDecryptingStream(raw, MAGIC).use { pump(it, w, ctx) }
                    }
                } catch (e: WriteFailure) {
                    throw IllegalStateException("Couldn't write \"${out.name}\": ${e.cause?.message ?: "write error"}")
                } catch (e: java.io.IOException) {
                    throw IllegalStateException("Wrong password or damaged file")
                } catch (e: java.security.GeneralSecurityException) {
                    throw IllegalStateException("Wrong password or damaged file")
                }
            }
        } catch (e: Throwable) { out.delete(); throw e }
        ctx.step(out.name)
        return out
    }

    private class WriteFailure(cause: java.io.IOException) : RuntimeException(cause)

    private fun InputStream.readNBytesCompat(b: ByteArray) {
        var off = 0
        while (off < b.size) { val n = read(b, off, b.size - off); if (n < 0) throw IllegalStateException("File is too short"); off += n }
    }

    /** Swaps the names of two items in the same or different folders. */
    fun swapNames(a: File, b: File) {
        val tmp = File(a.parentFile, ".filex_swap_${System.nanoTime()}")
        if (!a.renameTo(tmp)) throw IllegalStateException("Can't rename \"${a.name}\"")
        if (!b.renameTo(a)) { tmp.renameTo(a); throw IllegalStateException("Can't rename \"${b.name}\"") }
        if (!tmp.renameTo(b)) { a.renameTo(b); tmp.renameTo(a); throw IllegalStateException("Can't finish swapping") }
    }

    /** Creates a symbolic link "[name]" in [dir] pointing at [target]. Shared storage (FUSE) usually refuses; root is the fallback. */
    fun symlink(target: File, dir: File, name: String, root: Boolean): File {
        val link = File(dir, name)
        if (java.nio.file.Files.isSymbolicLink(link.toPath())) throw IllegalStateException("A link with that name already exists")
        if (link.exists()) throw IllegalStateException("\"$name\" already exists")
        val ok = runCatching { android.system.Os.symlink(target.path, link.path) }.isSuccess
        if (!ok) {
            if (!root) throw IllegalStateException("This storage doesn't allow links. Turn on root access to create one.")
            val r = com.filex.app.core.apps.RootShell.run("ln -s ${com.filex.app.core.apps.RootShell.q(target.path)} ${com.filex.app.core.apps.RootShell.q(link.path)}")
            if (!r.ok) throw IllegalStateException("Couldn't create the link")
        }
        return link
    }

    /** Writes a text list of [items] (name, size, date) into [dir]. */
    fun exportList(items: List<File>, dir: File): File {
        val fmt = SimpleDateFormat("yyyy-MM-dd h:mm a", Locale.getDefault())
        val out = free(File(dir, "file list ${SimpleDateFormat("yyyy-MM-dd h.mm a", Locale.US).format(Date())}.txt"))
        out.bufferedWriter().use { w ->
            w.write("${dir.path}\n${items.size} items\n\n")
            items.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() })).forEach { f ->
                val size = if (f.isDirectory) "folder" else com.filex.app.util.Format.size(f.length())
                w.write("${f.name}${if (f.isDirectory) "/" else ""}\t$size\t${fmt.format(Date(f.lastModified()))}\n")
            }
        }
        return out
    }
}

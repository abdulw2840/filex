package com.filex.app.core.fs

import com.filex.app.core.apps.RootShell
import java.io.FilterInputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/**
 * Files through Shizuku, for phones without root. Commands run as the ADB "shell" user: enough for
 * Android/data and Android/obb and the storage folders Android hides from apps, not for /data/data or
 * system folders (those need root). Same listing commands as the root backend.
 */
class ShizukuFileSystem : RootFileSystem() {
    override fun isAvailable(): Boolean = RootShell.hasShizuku()

    override fun sh(vararg cmd: String): ShellOut {
        if (!isAvailable()) throw FsException("Shizuku isn't running, or filex isn't allowed in it")
        return RootShell.shizukuExec(cmd.joinToString("\n"))
    }

    private fun process(script: String): Process =
        RootShell.shizukuProcess(script) ?: throw FsException("Shizuku isn't running, or filex isn't allowed in it")

    override fun openRead(path: String): InputStream {
        val p = process("cat -- ${q(path)}")
        runCatching { p.outputStream.close() } // cat reads the file, not stdin
        // At the end, check cat really succeeded: a refused read would otherwise look like an empty file and be
        // "copied" as one without any error.
        return object : FilterInputStream(p.inputStream) {
            private var checked = false
            private fun atEnd() {
                if (checked) return
                checked = true
                if (p.waitFor() != 0) {
                    val why = runCatching { p.errorStream.bufferedReader().readText().trim() }.getOrNull().orEmpty()
                    throw IOException("Couldn't read ${PathUtils.name(path)} through Shizuku" + if (why.isNotEmpty()) ": $why" else "")
                }
            }
            override fun read(): Int = super.read().also { if (it < 0) atEnd() }
            override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it < 0) atEnd() }
            override fun close() {
                try { super.close() } finally { runCatching { p.errorStream.close() }; runCatching { p.destroy() } }
            }
        }
    }

    /** The shell user writes through Android's storage layer, which sets owners itself. */
    override fun inheritOwner(path: String) = Unit

    override fun openWrite(path: String): OutputStream {
        // Never writes through a link (it could point anywhere) or onto a folder.
        val p = process("( t=${q(path)}; if [ -L \"\$t\" ] || [ -d \"\$t\" ]; then echo 'is a link or a folder' >&2; exit 1; fi; cat > \"\$t\" )")
        // stdout and stderr are drained on their own thread: a full pipe would block cat (and the write) forever.
        val err = java.util.Collections.synchronizedList(ArrayList<String>())
        val drain = Thread {
            runCatching { val buf = ByteArray(8192); p.inputStream.use { while (it.read(buf) >= 0) Unit } }
            runCatching { p.errorStream.bufferedReader().forEachLine { err += it } }
        }.apply { isDaemon = true; start() }
        return object : FilterOutputStream(p.outputStream) {
            private var closed = false
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() {
                if (closed) return
                closed = true
                val code = try {
                    try { super.close() } finally { runCatching { p.outputStream.close() } }
                    p.waitFor()
                } finally {
                    runCatching { drain.join(2000) }
                    runCatching { p.inputStream.close() }
                    runCatching { p.errorStream.close() }
                    runCatching { p.destroy() }
                }
                if (code != 0) {
                    val why = synchronized(err) { err.firstOrNull { it.isNotBlank() } }
                    throw IOException("Couldn't write ${PathUtils.name(path)} through Shizuku" + if (why != null) ": $why" else "")
                }
            }
        }
    }

    /** The shell user can't change owners or labels: a plain atomic rename over the old file (never onto a folder). */
    override fun replace(from: String, to: String): Boolean =
        if (!exists(to)) rename(from, to)
        else sh("( f=${q(from)}; t=${q(to)}; if [ -d \"\$t\" ]; then exit 2; fi; if [ -d \"\$f\" ] && [ ! -L \"\$f\" ]; then exit 2; fi; mv -f -- \"\$f\" \"\$t\" )").isSuccess
}

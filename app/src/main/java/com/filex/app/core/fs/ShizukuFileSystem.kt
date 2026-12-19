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
        return object : FilterInputStream(p.inputStream) {
            override fun close() { try { super.close() } finally { p.destroy() } }
        }
    }

    override fun openWrite(path: String): OutputStream {
        val p = process("cat > ${q(path)}")
        return object : FilterOutputStream(p.outputStream) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() {
                super.close()
                if (p.waitFor() != 0) throw IOException("Couldn't write ${PathUtils.name(path)} through Shizuku")
            }
        }
    }

    /** The shell user can't change owners or labels: a plain atomic rename over the old file. */
    override fun replace(from: String, to: String): Boolean =
        if (!exists(to)) rename(from, to) else sh("mv -f -- ${q(from)} ${q(to)}").isSuccess
}

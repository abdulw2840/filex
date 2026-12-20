package com.filex.app.core.fs

import android.os.StatFs
import com.topjohnwu.superuser.Shell
import com.topjohnwu.superuser.io.SuFile
import com.topjohnwu.superuser.io.SuFileInputStream
import com.topjohnwu.superuser.io.SuFileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Root backend on top of libsu. Directory listings use ONE shell command per folder
 * (toybox `stat` on every entry) instead of one command per file, so big folders stay fast.
 * Streams go through libsu's SuFileInputStream/SuFileOutputStream.
 */
/** Output of one shell command (root or Shizuku). */
data class ShellOut(val isSuccess: Boolean, val out: List<String>, val err: List<String>)

open class RootFileSystem : FileSystem {

    /** Blocking. Asks Magisk/KernelSU for root the first time. */
    open fun isAvailable(): Boolean = runCatching { Shell.getShell().isRoot }.getOrDefault(false)

    protected fun q(p: String) = "'" + p.replace("'", "'\\''") + "'"

    protected open fun sh(vararg cmd: String): ShellOut {
        if (!isAvailable()) throw FsException("Root access not granted")
        val r = Shell.cmd(*cmd).exec()
        return ShellOut(r.isSuccess, r.out, r.err)
    }

    override fun list(dir: String): List<FileItem> {
        val base = dir.trimEnd('/')
        // Runs in a subshell: `cd`/`exit` must never touch libsu's persistent shell.
        val res = sh(
            "( cd -- ${q(dir)} 2>/dev/null || { echo '__ERR__'; exit 0; }; " +
                // %F type | %s size | %Y mtime | %n name  (globs matching nothing just error to /dev/null)
                // find hands names to stat in batches: a folder with tens of thousands of entries no longer
                // overflows the command line (which used to show it as empty). The glob is the fallback.
                "find . -mindepth 1 -maxdepth 1 -exec stat -c '%F|%s|%Y|%n' -- {} + 2>/dev/null || " +
                "stat -c '%F|%s|%Y|%n' -- * .[!.]* ..?* 2>/dev/null; " +
                "echo '__LINKDIRS__'; " +
                "for f in * .[!.]* ..?*; do [ -L \"\$f\" ] && [ -d \"\$f\" ] && echo \"\$f\"; done 2>/dev/null; true )",
        )
        val out = res.out
        if (out.firstOrNull() == "__ERR__") throw FsException("Folder does not exist or cannot be opened")
        val split = out.indexOf("__LINKDIRS__").let { if (it < 0) out.size else it }
        val linkDirs = out.subList((split + 1).coerceAtMost(out.size), out.size).toHashSet()
        // find prints "./name"; if it stopped partway the fallback lists some names again: keep each once.
        return out.subList(0, split).mapNotNull { line -> parse(line, base, linkDirs) }.distinctBy { it.path }
    }

    private fun parse(line: String, base: String, linkDirs: Set<String>): FileItem? {
        val parts = line.split('|', limit = 4)
        if (parts.size < 4) return null
        val (type, size, mtime, raw) = parts
        val name = raw.removePrefix("./")
        if (name == "." || name == "..") return null
        val link = type == "symbolic link"
        val dir = type == "directory" || (link && name in linkDirs)
        return FileItem(
            path = "$base/$name",
            name = name,
            isDirectory = dir,
            size = if (dir) 0 else size.toLongOrNull() ?: 0,
            lastModified = (mtime.toLongOrNull() ?: 0) * 1000,
            isSymlink = link,
        )
    }

    override fun stat(path: String): FileItem? {
        val res = sh("( stat -c '%F|%s|%Y' -- ${q(path)} 2>/dev/null && { [ -d ${q(path)} ] && echo __DIR__ || true; } )")
        val parts = res.out.firstOrNull { it.contains('|') }?.split('|') ?: return null
        if (parts.size < 3) return null
        val dir = "__DIR__" in res.out
        return FileItem(
            path = path,
            name = PathUtils.name(path),
            isDirectory = dir,
            size = if (dir) 0 else parts[1].toLongOrNull() ?: 0,
            lastModified = (parts[2].toLongOrNull() ?: 0) * 1000,
            isSymlink = parts[0] == "symbolic link",
        )
    }

    private fun ok(res: ShellOut, msg: String) { if (!res.isSuccess) throw FsException(msg + (res.err.firstOrNull()?.let { ": $it" } ?: "")) }

    override fun mkdirs(path: String) = ok(sh("mkdir -p -- ${q(path)}"), "Cannot create folder \"${PathUtils.name(path)}\"")

    override fun createFile(path: String) {
        if (exists(path)) throw FsException("\"${PathUtils.name(path)}\" already exists")
        ok(sh("touch -- ${q(path)}"), "Cannot create \"${PathUtils.name(path)}\"")
    }

    override fun deleteSingle(path: String) = ok(
        sh("( if [ -d ${q(path)} ] && [ ! -L ${q(path)} ]; then rmdir -- ${q(path)}; else rm -f -- ${q(path)}; fi )"),
        "Cannot delete \"${PathUtils.name(path)}\"",
    )

    override fun rename(from: String, to: String): Boolean =
        sh("( if [ -e ${q(to)} ] || [ -L ${q(to)} ]; then exit 1; fi; mv -- ${q(from)} ${q(to)} )").isSuccess

    /**
     * Atomic rename over the old file, then its owner, permissions and SELinux label are put back: a
     * brand-new file gets default ones, which can break system and app files edited as root.
     */
    override fun replace(from: String, to: String): Boolean {
        if (!exists(to)) return rename(from, to)
        return sh(
            "( m=\$(stat -c '%a' -- ${q(to)}); o=\$(stat -c '%u:%g' -- ${q(to)}); c=\$(stat -c '%C' -- ${q(to)} 2>/dev/null); " +
                "mv -f -- ${q(from)} ${q(to)} || exit 1; " +
                "[ -n \"\$m\" ] && chmod \"\$m\" ${q(to)}; [ -n \"\$o\" ] && chown \"\$o\" ${q(to)}; " +
                "[ -n \"\$c\" ] && [ \"\$c\" != '?' ] && chcon \"\$c\" ${q(to)} 2>/dev/null; exit 0 )",
        ).isSuccess
    }

    /**
     * Reads a range of a file the way MT Manager previews big videos: jump to the spot with dd and carry the bytes
     * as text (base64), because the shell hands output over as lines. Whole 64 KB blocks, then trimmed. Works the
     * same through root and through Shizuku.
     */
    override fun readRange(path: String, offset: Long, length: Int): ByteArray? = runCatching {
        val block = 65536L
        val first = offset / block
        val count = (offset + length + block - 1) / block - first
        val r = sh("dd if=${q(path)} bs=$block skip=$first count=$count 2>/dev/null | base64")
        val all = android.util.Base64.decode(r.out.joinToString(""), android.util.Base64.DEFAULT)
        val skip = (offset - first * block).toInt()
        if (skip >= all.size) ByteArray(0) else all.copyOfRange(skip, minOf(all.size, skip + length))
    }.getOrNull()

    /**
     * Gives [path] the owner, group and SELinux label of its folder (files: read/write for owner and group;
     * folders: the folder's own mode). Used after writing into another app's folder. Errors are ignored
     * (SD cards formatted FAT have no owners).
     */
    open fun inheritOwner(path: String) {
        runCatching {
            sh(
                "( p=${q(path)}; d=\$(dirname \"\$p\"); o=\$(stat -c '%u:%g' \"\$d\"); c=\$(stat -c '%C' \"\$d\" 2>/dev/null); " +
                    "chown -h -- \"\$o\" \"\$p\" 2>/dev/null; [ -n \"\$c\" ] && [ \"\$c\" != '?' ] && chcon -h -- \"\$c\" \"\$p\" 2>/dev/null; " +
                    // chmod has no "don't follow links": a link is left alone so the folder it points to isn't changed.
                    "if [ -L \"\$p\" ]; then :; elif [ -d \"\$p\" ]; then chmod -- \$(stat -c '%a' \"\$d\") \"\$p\"; else chmod -- 660 \"\$p\"; fi; true )",
            )
        }
    }

    override fun openRead(path: String): InputStream = try {
        SuFileInputStream.open(SuFile(path))
    } catch (e: Exception) {
        throw FsException("Cannot read \"${PathUtils.name(path)}\": ${e.message}", e)
    }

    override fun openWrite(path: String): OutputStream = try {
        SuFileOutputStream.open(SuFile(path))
    } catch (e: Exception) {
        throw FsException("Cannot write \"${PathUtils.name(path)}\": ${e.message}", e)
    }

    override fun setLastModified(path: String, time: Long) {
        val stamp = SimpleDateFormat("yyyyMMddHHmm.ss", Locale.US).format(Date(time))
        runCatching { sh("touch -m -t $stamp -- ${q(path)}") }
    }

    override fun freeSpace(path: String): Long = runCatching { StatFs(path).availableBytes }.getOrDefault(0L)
    override fun totalSpace(path: String): Long = runCatching { StatFs(path).totalBytes }.getOrDefault(0L)
}

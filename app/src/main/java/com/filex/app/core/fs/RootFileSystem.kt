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
data class ShellOut(val isSuccess: Boolean, val out: List<String>, val err: List<String>, val code: Int = if (isSuccess) 0 else 1)

open class RootFileSystem : FileSystem {

    companion object {
        /**
         * Set (on the calling thread) when [replace] put the new file in place but couldn't give it the old file's
         * owner / permissions back. Callers that report results clear it before replace and read it after.
         */
        val replaceWarning = ThreadLocal<String?>()
    }

    /** Blocking. Asks Magisk/KernelSU for root the first time. */
    open fun isAvailable(): Boolean = runCatching { Shell.getShell().isRoot }.getOrDefault(false)

    protected fun q(p: String) = "'" + p.replace("'", "'\\''") + "'"

    protected open fun sh(vararg cmd: String): ShellOut {
        if (!isAvailable()) throw FsException("Root access not granted")
        val r = Shell.cmd(*cmd).exec()
        return ShellOut(r.isSuccess, r.out, r.err, r.code)
    }

    override fun list(dir: String): List<FileItem> {
        val base = dir.trimEnd('/')
        // Markers unique to this call: a file name (with a line break in it) can't fake them.
        val tag = java.util.UUID.randomUUID().toString().replace("-", "")
        val errMark = "__ERR_${tag}__"
        val linkMark = "__LINKDIRS_${tag}__"
        // Runs in a subshell: `cd`/`exit` must never touch libsu's persistent shell.
        val res = sh(
            "( cd -- ${q(dir)} 2>/dev/null || { echo '$errMark'; exit 0; }; " +
                // %F type | %s size | %Y mtime | %n name  (globs matching nothing just error to /dev/null)
                // find hands names to stat in batches: a folder with tens of thousands of entries no longer
                // overflows the command line (which used to show it as empty). The glob is the fallback.
                "find . -mindepth 1 -maxdepth 1 -exec stat -c '%F|%s|%Y|%n' -- {} + 2>/dev/null || " +
                "stat -c '%F|%s|%Y|%n' -- * .[!.]* ..?* 2>/dev/null; " +
                "echo '$linkMark'; " +
                // printf, not echo: a name like "-n" or one with backslashes must come out exactly as it is.
                "for f in * .[!.]* ..?*; do [ -L \"\$f\" ] && [ -d \"\$f\" ] && printf '%s\\n' \"\$f\"; done 2>/dev/null; true )",
        )
        val out = res.out
        if (out.firstOrNull() == errMark) throw FsException("Folder does not exist or cannot be opened")
        val split = out.indexOf(linkMark).let { if (it < 0) out.size else it }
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
        // Checked and created in one step: never truncates a file (or follows a link) that appeared meanwhile.
        ok(sh("( p=${q(path)}; if [ -e \"\$p\" ] || [ -L \"\$p\" ]; then exit 1; fi; set -C; : > \"\$p\" )"), "Cannot create \"${PathUtils.name(path)}\"")
    }

    override fun deleteSingle(path: String) = ok(
        sh("( if [ -d ${q(path)} ] && [ ! -L ${q(path)} ]; then rmdir -- ${q(path)}; else rm -f -- ${q(path)}; fi )"),
        "Cannot delete \"${PathUtils.name(path)}\"",
    )

    /**
     * Same-disk only: across disks mv would quietly copy (slow, can't be cancelled, half-done on failure), so
     * false is returned and the caller copies instead. Disks are told apart by the device number (stat %d).
     */
    override fun rename(from: String, to: String): Boolean {
        // "a.txt" -> "A.txt" on storage that ignores case: the "new" name is the same file, so it goes in two
        // steps through a temporary name (only when both names really are one file).
        if (from != to && from.equals(to, ignoreCase = true)) {
            val x = PathUtils.join(PathUtils.parent(to) ?: "/", ".fx-" + java.util.UUID.randomUUID().toString().take(8) + ".ren")
            return sh(
                "( f=${q(from)}; t=${q(to)}; x=${q(x)}; " +
                    // Case-sensitive disk and no such name yet: a plain rename in the same folder.
                    "if [ ! -e \"\$t\" ] && [ ! -L \"\$t\" ]; then mv -- \"\$f\" \"\$t\"; exit \$?; fi; " +
                    "[ \"\$f\" -ef \"\$t\" ] || exit 1; " +
                    "if [ -e \"\$x\" ] || [ -L \"\$x\" ]; then exit 1; fi; mv -- \"\$f\" \"\$x\" || exit 1; " +
                    "mv -- \"\$x\" \"\$t\" || { mv -- \"\$x\" \"\$f\"; exit 1; } )",
            ).isSuccess
        }
        return sh(
            "( f=${q(from)}; t=${q(to)}; if [ -e \"\$t\" ] || [ -L \"\$t\" ]; then exit 1; fi; " +
                "d=\"\${t%/*}\"; [ -n \"\$d\" ] || d=/; " +
                "a=\$(stat -c '%d' -- \"\$f\") || exit 1; b=\$(stat -c '%d' -- \"\$d\") || exit 1; " +
                "[ -n \"\$a\" ] && [ \"\$a\" = \"\$b\" ] || exit 1; mv -- \"\$f\" \"\$t\" )",
        ).isSuccess
    }

    /**
     * Atomic rename over the old file, then its owner, permissions and SELinux label are put back: a
     * brand-new file gets default ones, which can break system and app files edited as root.
     */
    override fun replace(from: String, to: String): Boolean {
        if (!exists(to)) return rename(from, to)
        val r = sh(
            "( f=${q(from)}; t=${q(to)}; " +
                // Never onto a folder (or a link to one): mv would move the file INTO it instead.
                "if [ -d \"\$t\" ]; then exit 2; fi; if [ -d \"\$f\" ] && [ ! -L \"\$f\" ]; then exit 2; fi; " +
                // Owner, mode and label are taken only from a real file, never through a link.
                "m=; o=; c=; if [ -f \"\$t\" ] && [ ! -L \"\$t\" ]; then " +
                "m=\$(stat -c '%a' -- \"\$t\"); o=\$(stat -c '%u:%g' -- \"\$t\"); c=\$(stat -c '%C' -- \"\$t\" 2>/dev/null); fi; " +
                "mv -f -- \"\$f\" \"\$t\" || exit 1; " +
                // chown before chmod (chown clears setuid/setgid); nothing is changed through a link.
                "if [ ! -L \"\$t\" ]; then " +
                "[ -n \"\$o\" ] && chown -h -- \"\$o\" \"\$t\" 2>/dev/null; [ -n \"\$m\" ] && chmod -- \"\$m\" \"\$t\" 2>/dev/null; " +
                "[ -n \"\$c\" ] && [ \"\$c\" != '?' ] && chcon -h -- \"\$c\" \"\$t\" 2>/dev/null; " +
                // Checked, not assumed (FAT drives refuse chown but already show the same owner, so they pass).
                "[ -z \"\$o\" ] || [ \"\$(stat -c '%u:%g' -- \"\$t\")\" = \"\$o\" ] || exit 3; " +
                "[ -z \"\$m\" ] || [ \"\$(stat -c '%a' -- \"\$t\")\" = \"\$m\" ] || exit 3; fi; exit 0 )",
        )
        if (r.isSuccess) return true
        // Exit 3: the new file IS in place (nothing lost); only the old owner/permissions couldn't be copied over.
        // Reported as done: an error here would make the caller try to "put back" a file that has already moved.
        // It isn't hidden though: the warning is picked up by the caller and shown with the task's result.
        if (r.code == 3) {
            replaceWarning.set("${PathUtils.name(to)}: replaced, but its owner/permissions couldn't be restored")
            return true
        }
        return false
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
        // dd's own failure is reported on stderr (the pipe's exit code is base64's): no garbage is shown as the file.
        val r = sh("{ dd if=${q(path)} bs=$block skip=$first count=$count 2>/dev/null || echo FX_DD_FAILED >&2; } | base64")
        if (!r.isSuccess || r.err.any { it.contains("FX_DD_FAILED") }) return@runCatching null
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
                "( p=${q(path)}; d=\$(dirname \"\$p\"); o=\$(stat -c '%u:%g' -- \"\$d\"); c=\$(stat -c '%C' -- \"\$d\" 2>/dev/null); " +
                    "chown -h -- \"\$o\" \"\$p\" 2>/dev/null; [ -n \"\$c\" ] && [ \"\$c\" != '?' ] && chcon -h -- \"\$c\" \"\$p\" 2>/dev/null; " +
                    // chmod has no "don't follow links": a link is left alone so the folder it points to isn't changed.
                    // A file that can run (any x bit) keeps that; others get read/write for owner and group.
                    "if [ -L \"\$p\" ]; then :; elif [ -d \"\$p\" ]; then chmod -- \$(stat -c '%a' -- \"\$d\") \"\$p\"; " +
                    "elif [ -x \"\$p\" ]; then chmod -- 770 \"\$p\"; else chmod -- 660 \"\$p\"; fi; true )",
            )
        }
    }

    override fun openRead(path: String): InputStream = try {
        SuFileInputStream.open(SuFile(path))
    } catch (e: Exception) {
        throw FsException("Cannot read \"${PathUtils.name(path)}\": ${e.message}", e)
    }

    override fun openWrite(path: String): OutputStream = try {
        // Never through a link: as root that could overwrite anything, wherever it points.
        val f = SuFile(path)
        if (f.isSymlink) throw java.io.IOException("it's a link")
        SuFileOutputStream.open(f)
    } catch (e: Exception) {
        throw FsException("Cannot write \"${PathUtils.name(path)}\": ${e.message}", e)
    }

    override fun setLastModified(path: String, time: Long) {
        val stamp = SimpleDateFormat("yyyyMMddHHmm.ss", Locale.US).apply {
            timeZone = java.util.TimeZone.getTimeZone("UTC")
        }.format(Date(time))
        // -c: never creates a file that isn't there.
        runCatching { sh("TZ=UTC touch -c -m -t $stamp -- ${q(path)}") }
    }

    override fun freeSpace(path: String): Long =
        runCatching { StatFs(path).availableBytes }.getOrNull()?.takeIf { it > 0L } ?: dfSpace(path, available = true)
    override fun totalSpace(path: String): Long =
        runCatching { StatFs(path).totalBytes }.getOrNull()?.takeIf { it > 0L } ?: dfSpace(path, available = false)

    private fun dfSpace(path: String, available: Boolean): Long = runCatching {
        // -P keeps each disk on one line (a long device name would otherwise wrap and shift the columns).
        val r = sh("{ df -kP -- ${q(path)} 2>/dev/null || df -k -- ${q(path)} 2>/dev/null; } | tail -n 1")
        if (!r.isSuccess) return@runCatching 0L
        val cols = r.out.lastOrNull()?.trim()?.split(Regex("\\s+")) ?: return@runCatching 0L
        // Filesystem, size, used, available, use%, mounted on: anything shorter is a wrapped or broken line.
        if (cols.size < 6) return@runCatching 0L
        val idx = if (available) 3 else 1
        (cols.getOrNull(idx)?.toLongOrNull() ?: 0L) * 1024L
    }.getOrDefault(0L)
}

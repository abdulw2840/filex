package com.filex.app.util

import java.io.File
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * Folder-tree helpers that never follow symbolic links. Kotlin's deleteRecursively() and walkTopDown()
 * step into a link to another folder, so deleting a folder that contains one also wiped the files the
 * link pointed to, and a link loop never ended.
 */
object FileTrees {
    /** Deletes [f] and everything inside it; a link is removed itself, never what it points to. */
    fun delete(f: File): Boolean {
        val root = f.toPath()
        if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return true
        runCatching {
            Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    runCatching { Files.deleteIfExists(file) }; return FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                    runCatching { Files.deleteIfExists(file) }; return FileVisitResult.CONTINUE
                }
                override fun postVisitDirectory(dir: Path, exc: IOException?): FileVisitResult {
                    runCatching { Files.deleteIfExists(dir) }; return FileVisitResult.CONTINUE
                }
            })
        }
        return !Files.exists(root, LinkOption.NOFOLLOW_LINKS)
    }

    /** Total size of the regular files in [f] (links not followed, so no double counting or loops). */
    fun size(f: File): Long = runCatching {
        var total = 0L
        Files.walkFileTree(f.toPath(), object : SimpleFileVisitor<Path>() {
            override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                if (attrs.isRegularFile) total += attrs.size()
                return FileVisitResult.CONTINUE
            }
            override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
        })
        total
    }.getOrDefault(0L)

    /**
     * [root] and everything under it, each folder before its contents. Symbolic links are left out and
     * never followed (Kotlin's walkTopDown follows them: a link to a big folder pulled all of it in,
     * and a link back to a parent never ended).
     */
    fun walk(root: File): List<File> {
        val out = ArrayList<File>()
        runCatching {
            Files.walkFileTree(root.toPath(), object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    out += dir.toFile(); return FileVisitResult.CONTINUE
                }
                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (!attrs.isSymbolicLink) out += file.toFile()
                    return FileVisitResult.CONTINUE
                }
                override fun visitFileFailed(file: Path, exc: IOException) = FileVisitResult.CONTINUE
            })
        }
        return out
    }

    /** True when [a] and [b] are the same file on disk, even if written differently (/sdcard vs /storage/emulated/0, or different letter case). */
    fun same(a: String, b: String): Boolean = a == b || runCatching {
        Files.isSameFile(File(a).toPath(), File(b).toPath())
    }.getOrDefault(false)
}

package com.filex.app

import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.LocalFileSystem
import com.filex.app.core.fs.PathUtils
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files

/** Replacing files must never lose or hide a folder, and leaves nothing behind when it works. */
class FsCoreAuditTest {
    private lateinit var dir: File
    private val fs = LocalFileSystem()

    /** Only the interface's own fallback replace (move aside, swap, delete), on top of the local backend. */
    private class FallbackOnly(private val l: LocalFileSystem) : FileSystem {
        override fun list(dir: String): List<FileItem> = l.list(dir)
        override fun stat(path: String): FileItem? = l.stat(path)
        override fun mkdirs(path: String) = l.mkdirs(path)
        override fun createFile(path: String) = l.createFile(path)
        override fun deleteSingle(path: String) = l.deleteSingle(path)
        override fun rename(from: String, to: String): Boolean = l.rename(from, to)
        override fun openRead(path: String): InputStream = l.openRead(path)
        override fun openWrite(path: String): OutputStream = l.openWrite(path)
        override fun setLastModified(path: String, time: Long) = l.setLastModified(path, time)
        override fun freeSpace(path: String): Long = l.freeSpace(path)
        override fun totalSpace(path: String): Long = l.totalSpace(path)
    }

    @Before fun setUp() { dir = Files.createTempDirectory("fx-audit").toFile() }
    @After fun tearDown() { dir.deleteRecursively() }

    private fun folderWithFile(): File {
        val target = File(dir, "target").apply { mkdirs() }
        File(target, "keep.txt").writeText("precious")
        return target
    }

    @Test fun replaceOntoFolderIsRefusedAndLeavesItIntact() {
        for (backend in listOf<FileSystem>(fs, FallbackOnly(fs))) {
            val target = folderWithFile()
            val tmp = File(dir, ".tmp").apply { writeText("new") }
            assertFalse(backend.replace(tmp.path, target.path))
            assertTrue(target.isDirectory)
            assertEquals("precious", File(target, "keep.txt").readText())
            assertEquals("new", tmp.readText())
            assertEquals(setOf("target", ".tmp"), dir.list()!!.toSet())
            target.deleteRecursively(); tmp.delete()
        }
    }

    @Test fun replaceSwapsFileAndLeavesNoLeftovers() {
        for (backend in listOf<FileSystem>(fs, FallbackOnly(fs))) {
            val target = File(dir, "a.txt").apply { writeText("old") }
            val tmp = File(dir, ".a.part").apply { writeBytes(byteArrayOf(1, 2, 3)) }
            assertTrue(backend.replace(tmp.path, target.path))
            assertArrayEquals(byteArrayOf(1, 2, 3), target.readBytes())
            assertEquals(listOf("a.txt"), dir.list()!!.toList())
            target.delete()
        }
    }

    @Test fun replaceOntoMissingTargetJustRenames() {
        val tmp = File(dir, ".n.part").apply { writeText("x") }
        assertTrue(FallbackOnly(fs).replace(tmp.path, File(dir, "n.txt").path))
        assertEquals("x", File(dir, "n.txt").readText())
        assertFalse(tmp.exists())
    }

    @Test fun renameNeverOverwritesABrokenLink() {
        val link = File(dir, "link")
        Files.createSymbolicLink(link.toPath(), File(dir, "nowhere").toPath())
        val src = File(dir, "src.txt").apply { writeText("s") }
        assertFalse(fs.rename(src.path, link.path))
        assertTrue(Files.isSymbolicLink(link.toPath()))
        assertEquals("s", src.readText())
    }

    @Test fun caseOnlyRenameNeverOverwritesADifferentFile() {
        // Case-sensitive disk (the test machine): "a.txt" and "A.txt" are two files; neither may be lost.
        val a = File(dir, "a.txt").apply { writeText("lower") }
        val b = File(dir, "A.txt").apply { writeText("upper") }
        assertFalse(fs.rename(a.path, b.path))
        assertEquals("lower", a.readText())
        assertEquals("upper", b.readText())
        b.delete()
        assertTrue(fs.rename(a.path, b.path))
        assertEquals("lower", b.readText())
    }

    @Test fun namesWithLineBreaksAreRejected() {
        assertNotNull(PathUtils.validateName("a\nb"))
        assertNotNull(PathUtils.validateName("a\rb"))
        assertEquals(null, PathUtils.validateName("ok name.txt"))
    }

    @Test fun uniqueNameStaysWithin255Bytes() {
        val long = "é".repeat(126) + ".txt" // 252 + 4 bytes
        val n = PathUtils.uniqueName(dir.path, long, false) { false }
        assertTrue(n.toByteArray().size <= 255)
        assertTrue(n.endsWith(" (1).txt"))
        assertEquals("f (1).txt", PathUtils.uniqueName(dir.path, "f.txt", false) { false })
    }
}

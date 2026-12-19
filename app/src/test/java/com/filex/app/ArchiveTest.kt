package com.filex.app

import com.filex.app.core.archive.ArchiveFileSystem
import com.filex.app.core.archive.ArchivePasswordException
import com.filex.app.core.archive.ArchivePaths
import com.filex.app.core.fs.LocalFileSystem
import com.filex.app.core.fs.RoutingFileSystem
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.ops.TaskState
import com.filex.app.core.ops.TaskStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ArchiveTest {
    private lateinit var root: File
    private lateinit var archives: ArchiveFileSystem
    private lateinit var fs: RoutingFileSystem
    private lateinit var ops: OperationManager

    @Before fun setUp() {
        root = Files.createTempDirectory("filex-arc").toFile()
        archives = ArchiveFileSystem { root }
        fs = RoutingFileSystem(LocalFileSystem(), LocalFileSystem(), archives, rootEnabled = { false })
        ops = OperationManager(fs, CoroutineScope(SupervisorJob() + Dispatchers.Default)) {}
    }

    @After fun tearDown() { root.deleteRecursively() }

    private fun file(rel: String, text: String) = File(root, rel).apply { parentFile!!.mkdirs(); writeText(text) }

    private fun run(block: () -> Long): TaskState = runBlocking {
        withTimeout(15_000) {
            val done = async { ops.finished.first() }
            yield()
            block()
            done.await()
        }
    }

    @Test fun pathScheme() {
        assertEquals("/a/b.zip" to "x/y", ArchivePaths.split("/a/b.zip!/x/y"))
        assertEquals("/a/b.zip" to "", ArchivePaths.split("/a/b.zip!"))
        assertEquals(null, ArchivePaths.split("/a/wow!/b"))
        assertEquals(null, ArchivePaths.split("/a/b.zip"))
    }

    @Test fun zipRoundTrip() {
        file("src/docs/a.txt", "alpha"); file("src/b.txt", "beta")
        val t = run { ops.compress(listOf(File(root, "src").path), File(root, "out.zip").path, null) }
        assertEquals(TaskStatus.Done, t.status)
        val zipRoot = ArchivePaths.root(File(root, "out.zip").path)
        assertEquals(listOf("src"), fs.list(zipRoot).map { it.name })
        assertEquals(setOf("docs", "b.txt"), fs.list("$zipRoot/src").map { it.name }.toSet())

        File(root, "dest").mkdirs()
        val x = run { ops.extract(zipRoot, File(root, "dest").path, "out") }
        assertEquals(TaskStatus.Done, x.status)
        assertEquals("alpha", File(root, "dest/out/src/docs/a.txt").readText())
        assertEquals("beta", File(root, "dest/out/src/b.txt").readText())
    }

    @Test fun encryptedZipNeedsPassword() {
        file("s.txt", "secret")
        run { ops.compress(listOf(File(root, "s.txt").path), File(root, "e.zip").path, "pw123") }
        val zipRoot = ArchivePaths.root(File(root, "e.zip").path)
        try {
            fs.list(zipRoot); fail("expected password prompt")
        } catch (e: ArchivePasswordException) { /* ok */ }
        archives.setPassword(File(root, "e.zip").path, "pw123")
        assertEquals("secret", fs.openRead("$zipRoot/s.txt").use { it.readBytes().decodeToString() })
    }

    @Test fun passwordIsVerifiedAndForgottenWhenFileChanges() {
        file("s.txt", "secret")
        val zip = File(root, "p.zip")
        run { ops.compress(listOf(File(root, "s.txt").path), zip.path, "right") }
        assertTrue(!archives.checkPassword(zip.path, "wrong"))
        assertTrue(archives.checkPassword(zip.path, "right"))
        archives.setPassword(zip.path, "right")
        assertTrue(!archives.needsPassword(zip.path))

        // Re-create the same file name with a different password: the old one must not be reused.
        zip.delete()
        run { ops.compress(listOf(File(root, "s.txt").path), zip.path, "other") }
        zip.setLastModified(zip.lastModified() + 5_000)
        assertTrue(archives.needsPassword(zip.path))
        assertTrue(archives.checkPassword(zip.path, "other"))
    }

    @Test fun textDecode() {
        val utf8 = com.filex.app.core.text.TextFiles.decode("héllo".toByteArray())
        assertEquals("héllo", utf8.text)
        val latin = com.filex.app.core.text.TextFiles.decode(byteArrayOf(0x63, 0x61, 0x66, 0xE9.toByte()))
        assertEquals("café", latin.text)
    }

    @Test fun tarGzRead() {
        val tgz = File(root, "t.tar.gz")
        TarArchiveOutputStream(GzipCompressorOutputStream(tgz.outputStream())).use { out ->
            val data = "inside tar".toByteArray()
            out.putArchiveEntry(TarArchiveEntry("dir/f.txt").apply { size = data.size.toLong() })
            out.write(data); out.closeArchiveEntry()
        }
        val r = ArchivePaths.root(tgz.path)
        assertEquals(listOf("dir"), fs.list(r).map { it.name })
        assertEquals("inside tar", fs.openRead("$r/dir/f.txt").use { it.readBytes().decodeToString() })
    }

    @Test fun sevenZRead() {
        val sz = File(root, "s.7z")
        SevenZOutputFile(sz).use { out ->
            val data = "seven".toByteArray()
            val e = out.createArchiveEntry(file("tmp.txt", "x"), "a/b.txt")
            out.putArchiveEntry(e); out.write(data); out.closeArchiveEntry()
        }
        val r = ArchivePaths.root(sz.path)
        assertTrue(fs.list("$r/a").any { it.name == "b.txt" })
        assertEquals("seven", fs.openRead("$r/a/b.txt").use { it.readBytes().decodeToString() })
    }
}

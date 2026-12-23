package com.filex.app

import com.filex.app.core.archive.*
import com.filex.app.core.ops.TaskContext
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.utils.MultiReadOnlySeekableByteChannel
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.util.Random

class SevenZipEngineTest {
    private lateinit var root: File
    private lateinit var src: File
    private val data = HashMap<String, ByteArray>()

    private class Ctx : TaskContext {
        var bytes = 0L
        override fun setTotals(items: Int, bytes: Long) {}
        override fun progressBytes(n: Long) { bytes += n }
        override fun step(name: String) {}
        override fun status(text: String) {}
        override fun warn(message: String) {}
        override fun touched(dir: String) {}
    }

    @Before fun setUp() {
        assertTrue("native 7-Zip engine must load in tests", SevenZipEngine.available())
        root = Files.createTempDirectory("sz").toFile()
        src = File(root, "in").also { it.mkdirs() }
        val r = Random(7)
        fun put(rel: String, size: Int) { File(src, rel).apply { parentFile.mkdirs() }.writeBytes(ByteArray(size).also { r.nextBytes(it) }.also { data["in/$rel"] = it }) }
        put("a.bin", 300_000); put("sub/b.txt", 1000); put("sub/ünï.dat", 5000); put("empty.txt", 0)
        File(src, "emptydir").mkdirs()
    }

    @After fun tearDown() { if (::root.isInitialized) root.deleteRecursively() }

    private fun write(name: String, o: SevenZOptions): File {
        val out = File(root, name)
        runBlocking { SevenZipWriter.write(listOf(src), out, o, Ctx()) }
        return out
    }

    private fun check(sz: SevenZFile) {
        val seen = HashMap<String, ByteArray>()
        var e = sz.nextEntry
        while (e != null) {
            if (!e.isDirectory) seen[e.name] = if (e.size == 0L) ByteArray(0) else ByteArray(e.size.toInt()).also { var o = 0; while (o < it.size) o += sz.read(it, o, it.size - o) }
            e = sz.nextEntry
        }
        assertEquals(data.keys, seen.keys)
        for ((k, v) in data) assertArrayEquals(k, v, seen[k])
    }

    @Test fun levelsSolidAndThreads() {
        for (lv in listOf(0, 1, 5, 9)) for (solid in listOf(true, false)) {
            val f = write("l$lv$solid.7z", SevenZOptions(level = lv, solid = solid, threads = if (lv == 5) 2 else 0))
            SevenZFile.builder().setFile(f).get().use { check(it) }
        }
        assertFalse(root.listFiles()!!.any { it.name.contains("filex-part") })
    }

    @Test fun passwordWorksAndWrongOneFails() {
        val f = write("p.7z", SevenZOptions(password = "s3cret"))
        SevenZFile.builder().setFile(f).setPassword("s3cret".toCharArray()).get().use { check(it) }
        val bad = runCatching { SevenZFile.builder().setFile(f).setPassword("nope".toCharArray()).get().use { check(it) } }
        assertTrue(bad.isFailure)
    }

    @Test fun headerEncryptionHidesNames() {
        val f = write("h.7z", SevenZOptions(password = "pw", headerEncryption = true))
        assertTrue(runCatching { SevenZFile.builder().setFile(f).get().use { it.nextEntry } }.isFailure)
        SevenZFile.builder().setFile(f).setPassword("pw".toCharArray()).get().use { check(it) }
    }

    @Test fun volumesReadBackAndSingleVolumeIsPlain() {
        val f = write("v.7z", SevenZOptions(level = 0, volumeBytes = 100_000))
        val parts = root.listFiles()!!.filter { it.name.startsWith("v.7z.") }.sortedBy { it.name }
        assertTrue("several parts: ${parts.map { it.name }}", parts.size >= 3)
        assertFalse(f.exists())
        val ch = parts.map { FileChannel.open(it.toPath(), StandardOpenOption.READ) }
        SevenZFile.builder().setSeekableByteChannel(MultiReadOnlySeekableByteChannel(ch)).get().use { check(it) }
        // through the app's archive reader, from the first part
        assertEquals(ArchivePaths.Format.SEVEN_Z, ArchivePaths.formatOf("v.7z.001"))
        val one = write("one.7z", SevenZOptions(volumeBytes = 50_000_000))
        assertTrue(one.isFile); assertFalse(File(root, "one.7z.001").exists())
    }

    @Test fun existingDestinationIsRefused() {
        val f = write("x.7z", SevenZOptions())
        val before = f.length()
        assertTrue(runCatching { write("x.7z", SevenZOptions()) }.isFailure)
        assertEquals(before, f.length())
    }

    @Test fun tarLzmaRoundTrip() {
        val out = File(root, "t.tar.lzma")
        runBlocking { ArchiveWriter.tar(listOf(src), out, ArchiveFormat.TAR_LZMA, ZipLevel.BALANCED, Ctx()) }
        assertEquals(ArchivePaths.Format.TAR_LZMA, ArchivePaths.formatOf(out.name))
        org.apache.commons.compress.archivers.tar.TarArchiveInputStream(
            org.apache.commons.compress.compressors.lzma.LZMACompressorInputStream(out.inputStream().buffered())).use { t ->
            var n = 0; var e = t.nextEntry
            while (e != null) { if (!e.isDirectory) n++; e = t.nextEntry }
            assertEquals(data.size, n)
        }
    }

    @Test fun zipEncryptionVariants() {
        for (k in ZipEncryption.entries) {
            val out = File(root, "z-${k.name}.zip")
            runBlocking { ArchiveWriter.splitZip(listOf(src), out, "pw", ZipLevel.BALANCED, 10_000_000, Ctx(), k) }
            val z = net.lingala.zip4j.ZipFile(out, "pw".toCharArray())
            assertTrue(z.isEncrypted)
            val dest = File(root, "ex-${k.name}").also { it.mkdirs() }
            z.extractAll(dest.path)
            assertArrayEquals(data["in/a.bin"], File(dest, "in/a.bin").readBytes())
        }
    }

    @Test fun compressibleFilesReallyShrink() {
        val text = File(root, "text").also { it.mkdirs() }
        File(text, "log.txt").writeText("hello filex compression test line\n".repeat(60_000)) // ~2 MB
        val raw = File(text, "log.txt").length()
        val sz = File(root, "t.7z"); runBlocking { SevenZipWriter.write(listOf(text), sz, SevenZOptions(level = 5), Ctx()) }
        assertTrue("7z ${sz.length()} vs $raw", sz.length() < raw / 20)
        val store = File(root, "s.7z"); runBlocking { SevenZipWriter.write(listOf(text), store, SevenZOptions(level = 0), Ctx()) }
        assertTrue("store keeps full size", store.length() > raw)
        val zip = File(root, "t.zip")
        runBlocking { ArchiveWriter.splitZip(listOf(text), zip, null, ZipLevel.BALANCED, 100_000_000, Ctx()) }
        assertTrue("zip ${zip.length()} vs $raw", zip.length() < raw / 20)
    }

    @Test fun staleTempFileFromACrashDoesNotCorruptTheNewArchive() {
        // A bigger leftover with the same temp name: its tail must not survive into the new archive.
        File(root, ".stale.7z.filex-part").writeBytes(ByteArray(3_000_000) { 0x55 })
        val f = write("stale.7z", SevenZOptions(level = 5))
        SevenZFile.builder().setFile(f).get().use { check(it) }
        assertTrue("archive is much smaller than the leftover", f.length() < 1_000_000)
    }
}

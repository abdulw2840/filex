package com.filex.app

import com.filex.app.core.archive.ArchiveFileSystem
import com.filex.app.core.archive.ArchiveFormat
import com.filex.app.core.archive.ArchivePaths
import com.filex.app.core.archive.ArchiveWriter
import com.filex.app.core.archive.SevenZipWriter
import com.filex.app.core.archive.ZipLevel
import com.filex.app.core.fs.LocalFileSystem
import com.filex.app.core.fs.RoutingFileSystem
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.ops.TaskContext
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
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Random
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Makes every kind of archive filex can create from a folder of awkward files, then reads it back and
 * extracts it again: every byte must come back, nothing may be lost, and hostile entry names must never
 * write outside the destination.
 */
class ArchiveRoundTripTest {
    private lateinit var root: File
    private lateinit var src: File
    private lateinit var archives: ArchiveFileSystem
    private lateinit var fs: RoutingFileSystem
    private lateinit var ops: OperationManager

    /** Counts what the writers report, so progress can be checked against the real sizes. */
    private class Ctx : TaskContext {
        var bytes = 0L
        var steps = 0
        val warnings = ArrayList<String>()
        override fun setTotals(items: Int, bytes: Long) {}
        override fun progressBytes(n: Long) { bytes += n }
        override fun step(name: String) { steps++ }
        override fun status(text: String) {}
        override fun warn(message: String) { warnings += message }
        override fun touched(dir: String) {}
    }

    @Before fun setUp() {
        root = Files.createTempDirectory("filex-rt").toFile()
        archives = ArchiveFileSystem { File(root, "cache").apply { mkdirs() } }
        fs = RoutingFileSystem(LocalFileSystem(), LocalFileSystem(), archives, rootEnabled = { false })
        ops = OperationManager(fs, CoroutineScope(SupervisorJob() + Dispatchers.Default)) {}
        src = File(root, "src").apply { mkdirs() }
        File(src, "readme.txt").writeText("line one\nline two\r\nline three")
        File(src, "data").mkdirs()
        File(src, "data/random.bin").writeBytes(ByteArray(3 * 1024 * 1024 + 17).also { Random(42).nextBytes(it) })
        File(src, "data/zeros.bin").writeBytes(ByteArray(1024 * 1024))
        File(src, "empty.txt").writeBytes(ByteArray(0))
        File(src, "emptydir").mkdirs()
        File(src, "docs/Sub Folder").mkdirs()
        File(src, "docs/Sub Folder/héllo wörld ✓ (1).txt").writeText("unicode name, spaces and brackets")
        File(src, "deep/a/b/c/d").mkdirs()
        File(src, "deep/a/b/c/d/e.txt").writeText("deep")
    }

    @After fun tearDown() { root.deleteRecursively() }

    private fun run(block: () -> Long): TaskState = runBlocking {
        withTimeout(120_000) {
            val done = async { ops.finished.first() }
            yield()
            block()
            done.await()
        }
    }

    private fun files(dir: File) = dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir.parentFile).path }.sorted().toList()

    /** Every file and folder of [expected] exists in [actual] with identical bytes, and nothing extra is there. */
    private fun assertSameTree(expected: File, actual: File) {
        assertTrue("missing ${actual.path}", actual.isDirectory)
        val want = expected.walkTopDown().map { it.relativeTo(expected).path }.sorted().toList()
        val got = actual.walkTopDown().map { it.relativeTo(actual).path }.sorted().toList()
        assertEquals("same entries", want, got)
        for (rel in want) {
            val e = File(expected, rel); val a = File(actual, rel)
            if (e.isDirectory) assertTrue("folder $rel", a.isDirectory)
            else assertArrayEquals("bytes of $rel", e.readBytes(), a.readBytes())
        }
    }

    /** Reads every file straight out of the archive (without extracting) and compares the bytes. */
    private fun assertReadableInPlace(archive: File) {
        val r = ArchivePaths.root(archive.path)
        for (rel in files(src)) {
            val expected = File(root, rel).readBytes()
            val actual = fs.openRead("$r/$rel").use { it.readBytes() }
            assertArrayEquals("in-place bytes of $rel", expected, actual)
        }
    }

    private fun extractAndCompare(archive: File) {
        val dest = File(root, "dest").apply { deleteRecursively(); mkdirs() }
        val t = run { ops.extract(ArchivePaths.root(archive.path), dest.path, "out") }
        assertEquals("extract ${archive.name}: ${t.errors}", TaskStatus.Done, t.status)
        assertTrue("no problems extracting ${archive.name}: ${t.errors}", t.errors.isEmpty())
        assertSameTree(src, File(dest, "out/src"))
    }

    private val sourceBytes get() = src.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    // ------------------------------------------------------------------ the TAR family

    @Test fun tarFamilyKeepsEveryByte() {
        for (format in listOf(ArchiveFormat.TAR, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_XZ, ArchiveFormat.TAR_BZ2, ArchiveFormat.TAR_LZ4)) {
            for (level in listOf(ZipLevel.STORE, ZipLevel.FASTEST)) {
                val out = File(root, "t-${format.ext}-${level.name}.${format.ext}")
                val ctx = Ctx()
                runBlocking { ArchiveWriter.tar(listOf(src), out, format, level, ctx) }
                assertTrue("${out.name} was written", out.isFile && out.length() > 0)
                assertEquals("progress reports every byte (${out.name})", sourceBytes, ctx.bytes)
                assertFalse("no leftover temp file", File(out.parentFile, ".${out.name}.filex-part").exists())
                if (level == ZipLevel.STORE && format == ArchiveFormat.TAR) {
                    // An uncompressed tar can't be smaller than its contents.
                    assertTrue("tar holds the data", out.length() >= sourceBytes)
                }
                assertReadableInPlace(out)
                extractAndCompare(out)
            }
        }
    }

    @Test fun compressedTarIsSmallerForCompressibleData() {
        val plain = File(root, "plain.tar"); val gz = File(root, "small.tar.gz")
        runBlocking {
            ArchiveWriter.tar(listOf(src), plain, ArchiveFormat.TAR, ZipLevel.STORE, Ctx())
            ArchiveWriter.tar(listOf(src), gz, ArchiveFormat.TAR_GZ, ZipLevel.BALANCED, Ctx())
        }
        assertTrue("gzip shrinks the 1 MB of zeros", gz.length() < plain.length() - 500_000)
    }

    // ------------------------------------------------------------------ 7z

    @Test fun sevenZKeepsEveryByte() {
        for (level in listOf(ZipLevel.STORE, ZipLevel.BALANCED)) {
            val out = File(root, "s-${level.name}.7z")
            val ctx = Ctx()
            runBlocking { SevenZipWriter.write(listOf(src), out, level, ctx) }
            assertTrue(out.isFile && out.length() > 0)
            assertEquals("progress reports every byte", sourceBytes, ctx.bytes)
            assertFalse(File(out.parentFile, ".${out.name}.filex-part").exists())
            assertReadableInPlace(out)
            extractAndCompare(out)
        }
    }

    // ------------------------------------------------------------------ ZIP

    @Test fun zipKeepsEveryByteAndEmptyThings() {
        val out = File(root, "z.zip")
        val t = run { ops.compress(listOf(src.path), out.path, null) }
        assertEquals("${t.errors}", TaskStatus.Done, t.status)
        assertReadableInPlace(out)
        extractAndCompare(out)
    }

    @Test fun zipAtEveryLevel() {
        for (level in ZipLevel.entries) {
            val out = File(root, "lv-${level.name}.zip")
            val t = run { ops.compress(listOf(src.path), out.path, null, level) }
            assertEquals("${level.name}: ${t.errors}", TaskStatus.Done, t.status)
            extractAndCompare(out)
        }
    }

    @Test fun encryptedZipRoundTrip() {
        val out = File(root, "enc.zip")
        val t = run { ops.compress(listOf(src.path), out.path, "pässword 123") }
        assertEquals("${t.errors}", TaskStatus.Done, t.status)
        assertTrue("a wrong password is refused", !archives.checkPassword(out.path, "nope"))
        assertTrue(archives.checkPassword(out.path, "pässword 123"))
        archives.setPassword(out.path, "pässword 123")
        assertReadableInPlace(out)
        extractAndCompare(out)
    }

    @Test fun existingArchiveIsNeverOverwritten() {
        val out = File(root, "keep.zip")
        out.writeText("precious")
        val t = run { ops.compress(listOf(src.path), out.path, null) }
        assertTrue("must refuse", t.status != TaskStatus.Done)
        assertEquals("the existing file is untouched", "precious", out.readText())
    }

    @Test fun splitZipComesBackWhole() {
        val out = File(root, "split.zip")
        runBlocking { ArchiveWriter.splitZip(listOf(src), out, null, ZipLevel.FASTEST, 700_000, Ctx()) }
        val parts = root.listFiles { f -> f.name.startsWith("split.z") }.orEmpty().map { it.name }.sorted()
        assertTrue("more than one part: $parts", parts.size > 1)
        assertTrue("the .zip itself exists: $parts", "split.zip" in parts)
        extractAndCompare(out)
    }

    /** A name with "%" (common in downloads: "My%20Archive.zip") once went through a format string and broke. */
    @Test fun splitZipWithPercentInNameComesBackWhole() {
        val out = File(root, "My%20Archive 50%off.zip")
        runBlocking { ArchiveWriter.splitZip(listOf(src), out, null, ZipLevel.FASTEST, 700_000, Ctx()) }
        val parts = root.listFiles { f -> f.name.startsWith("My%20Archive 50%off.z") }.orEmpty().map { it.name }.sorted()
        assertTrue("more than one part: $parts", parts.size > 1)
        assertTrue("first extra part is .z01: $parts", "My%20Archive 50%off.z01" in parts)
        extractAndCompare(out)
    }

    /** Part numbers are plain 0-9 whatever the phone's language (Arabic would write ٠٠١). */
    @Test fun splitPartsUseLatinDigitsInAnyLanguage() {
        val before = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG"))
            val big = File(root, "50%off.bin").apply { writeBytes(ByteArray(700_001).also { Random(3).nextBytes(it) }) }
            val parts = runBlocking { ArchiveWriter.splitFile(big, 300_000, Ctx()) }
            assertEquals(listOf("50%off.bin.001", "50%off.bin.002", "50%off.bin.003"), parts.map { it.name })
            val out = File(root, "arabic.zip")
            runBlocking { ArchiveWriter.splitZip(listOf(src), out, null, ZipLevel.FASTEST, 700_000, Ctx()) }
            assertTrue("zip volumes use 0-9", File(root, "arabic.z01").isFile)
            extractAndCompare(out)
        } finally {
            java.util.Locale.setDefault(before)
        }
    }

    @Test fun splitFileConcatenatesBack() {
        val big = File(root, "big.bin").apply { writeBytes(ByteArray(1_000_003).also { Random(7).nextBytes(it) }) }
        val original = big.readBytes()
        val parts = runBlocking { ArchiveWriter.splitFile(big, 300_000, Ctx()) }
        assertEquals(4, parts.size)
        assertEquals(listOf("big.bin.001", "big.bin.002", "big.bin.003", "big.bin.004"), parts.map { it.name })
        assertEquals("sizes add up", original.size.toLong(), parts.sumOf { it.length() })
        val joined = parts.flatMap { it.readBytes().toList() }.toByteArray()
        assertArrayEquals("joined parts equal the original", original, joined)
        assertFalse("the original is removed only after the parts exist", big.exists())
    }

    // ------------------------------------------------------------------ hostile archives

    private fun noEscape(dest: File) {
        val outside = root.walkTopDown().filter { it.isFile && it.name.startsWith("evil") }.filter { !it.path.startsWith(dest.path + File.separator) }.toList()
        assertTrue("nothing may be written outside the destination: $outside", outside.isEmpty())
        assertFalse(File("/evil-from-test.txt").exists())
    }

    @Test fun zipSlipCannotEscape() {
        val bad = File(root, "slip.zip")
        ZipOutputStream(bad.outputStream()).use { z ->
            for (name in listOf("../evil1.txt", "a/../../evil2.txt", "/evil-from-test.txt", "..\\evil3.txt", "ok/fine.txt")) {
                z.putNextEntry(ZipEntry(name)); z.write("x".toByteArray()); z.closeEntry()
            }
        }
        val dest = File(root, "dest/out").apply { mkdirs() }
        val t = run { ops.extract(ArchivePaths.root(bad.path), File(root, "dest").path, "out2") }
        assertEquals("${t.errors}", TaskStatus.Done, t.status)
        noEscape(File(root, "dest/out2"))
        assertEquals("the good entry is still extracted", "x", File(root, "dest/out2/ok/fine.txt").readText())
        dest.delete()
    }

    @Test fun tarSlipCannotEscape() {
        val bad = File(root, "slip.tar")
        TarArchiveOutputStream(bad.outputStream()).use { out ->
            for (name in listOf("../evil1.txt", "x/../../evil2.txt", "/evil-from-test.txt", "ok/fine.txt")) {
                val data = "x".toByteArray()
                out.putArchiveEntry(TarArchiveEntry(name).apply { size = data.size.toLong() })
                out.write(data); out.closeArchiveEntry()
            }
        }
        File(root, "dest").mkdirs()
        val t = run { ops.extract(ArchivePaths.root(bad.path), File(root, "dest").path, "out") }
        assertEquals("${t.errors}", TaskStatus.Done, t.status)
        noEscape(File(root, "dest/out"))
        assertEquals("x", File(root, "dest/out/ok/fine.txt").readText())
    }

    @Test fun extractingTwiceNeverOverwrites() {
        val out = File(root, "twice.zip")
        run { ops.compress(listOf(src.path), out.path, null) }
        File(root, "dest").mkdirs()
        run { ops.extract(ArchivePaths.root(out.path), File(root, "dest").path, "out") }
        File(root, "dest/out/src/readme.txt").writeText("edited by the user")
        run { ops.extract(ArchivePaths.root(out.path), File(root, "dest").path, "out") }
        assertEquals("the first extraction is untouched", "edited by the user", File(root, "dest/out/src/readme.txt").readText())
        assertTrue("the second went to a new folder", File(root, "dest/out (1)/src/readme.txt").isFile)
    }
}

/** Root switched on in Settings but not available on the phone: nothing may fail with "Root access not granted". */
class RootToggleWithoutRootTest {
    private class NoRoot : com.filex.app.core.fs.RootFileSystem() {
        override fun isAvailable() = false
        override fun sh(vararg cmd: String): com.filex.app.core.fs.ShellOut = throw com.filex.app.core.fs.FsException("Root access not granted")
    }

    @org.junit.Test fun textFileOutsideSharedStorageReadsWithoutRoot() {
        val dir = Files.createTempDirectory("filex-noroot").toFile()   // not under /storage: used to be sent to root
        try {
            val f = File(dir, "notes.txt").apply { writeText("hello\nworld") }
            val csv = File(dir, "t.csv").apply { writeText("a,b\n1,2\n") }
            val fs = RoutingFileSystem(LocalFileSystem(), NoRoot(), ArchiveFileSystem { dir }, rootEnabled = { true })
            assertEquals("hello\nworld", fs.openRead(f.path).use { it.readBytes().decodeToString() })
            assertEquals("a,b\n1,2\n", fs.openRead(csv.path).use { it.readBytes().decodeToString() })
            assertTrue(fs.stat(f.path) != null)
            assertTrue(fs.list(dir.path).any { it.name == "notes.txt" })
        } finally { dir.deleteRecursively() }
    }
}

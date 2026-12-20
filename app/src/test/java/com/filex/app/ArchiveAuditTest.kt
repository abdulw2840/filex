package com.filex.app

import com.filex.app.core.archive.ArchiveWriter
import com.filex.app.core.archive.PayloadFile
import com.filex.app.core.archive.ZipLevel
import com.filex.app.core.ops.TaskContext
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Random

/** Hostile inputs and existing files around archives: rejected cleanly, nothing of the user's is overwritten or deleted. */
class ArchiveAuditTest {
    private lateinit var root: File

    private class Ctx : TaskContext {
        val warnings = ArrayList<String>()
        override fun setTotals(items: Int, bytes: Long) {}
        override fun progressBytes(n: Long) {}
        override fun step(name: String) {}
        override fun status(text: String) {}
        override fun warn(message: String) { warnings += message }
        override fun touched(dir: String) {}
    }

    @Before fun setUp() { root = Files.createTempDirectory("filex-audit").toFile() }
    @After fun tearDown() { root.deleteRecursively() }

    /** "CrAU", version 2, [manifestSize], signature size 0, then [manifest]. */
    private fun payload(manifestSize: Long, manifest: ByteArray = ByteArray(0)): File {
        val head = ByteArray(24)
        "CrAU".toByteArray(Charsets.ISO_8859_1).copyInto(head)
        head[11] = 2
        for (i in 0 until 8) head[12 + i] = (manifestSize ushr (8 * (7 - i))).toByte()
        return File(root, "payload.bin").apply { writeBytes(head + manifest) }
    }

    private fun assertRejected(f: File) {
        try {
            PayloadFile.open(f)
            throw AssertionError("a crafted payload.bin must be rejected")
        } catch (e: IOException) {
            // expected: a clear error, not an OutOfMemoryError
        }
    }

    @Test fun tinyPayloadWithHugeManifestSizeIsRejected() {
        val f = payload(255L * 1024 * 1024)
        assertEquals(24L, f.length())
        assertRejected(f)
        // Under the size cap, but far more than the file holds: refused before anything is allocated.
        assertRejected(payload(60L * 1024 * 1024))
    }

    @Test fun payloadWithAbsurdManifestSizeIsRejected() {
        assertRejected(payload(Long.MAX_VALUE))
        assertRejected(payload(-1L))
    }

    @Test fun payloadWithBadBlockSizeIsRejected() {
        // Manifest: field 3 (block_size) = 1.
        assertRejected(payload(2, byteArrayOf(0x18, 0x01)))
    }

    @Test fun splitFileNeverOverwritesAnExistingPart() {
        val big = File(root, "big.bin").apply { writeBytes(ByteArray(200_000).also { Random(1).nextBytes(it) }) }
        val original = big.readBytes()
        val existing = File(root, "big.bin.001").apply { writeText("precious") }
        val failed = runCatching { runBlocking { ArchiveWriter.splitFile(big, 65_536, Ctx()) } }
        assertTrue("must refuse", failed.isFailure)
        assertEquals("the existing part is untouched", "precious", existing.readText())
        assertArrayEquals("the original is untouched", original, big.readBytes())
        assertFalse("nothing else was written", File(root, "big.bin.002").exists())
    }

    @Test fun splitFileRefusesTinyParts() {
        val big = File(root, "big.bin").apply { writeBytes(ByteArray(10_000)) }
        assertTrue(runCatching { runBlocking { ArchiveWriter.splitFile(big, 1_000, Ctx()) } }.isFailure)
        assertTrue("original kept", big.exists())
        assertFalse(File(root, "big.bin.001").exists())
    }

    @Test fun splitFileExactMultipleLeavesNeighboursAlone() {
        val big = File(root, "big.bin").apply { writeBytes(ByteArray(131_072).also { Random(2).nextBytes(it) }) }
        val original = big.readBytes()
        val unrelated = File(root, "big.bin.003").apply { writeText("keep me") }
        val parts = runBlocking { ArchiveWriter.splitFile(big, 65_536, Ctx()) }
        assertEquals(listOf("big.bin.001", "big.bin.002"), parts.map { it.name })
        assertArrayEquals(original, parts.flatMap { it.readBytes().toList() }.toByteArray())
        assertEquals("keep me", unrelated.readText())
        assertFalse(big.exists())
    }

    @Test fun splitZipKeepsAnUnrelatedExistingVolume() {
        val src = File(root, "src").apply { mkdirs() }
        File(src, "a.bin").writeBytes(ByteArray(300_000).also { Random(3).nextBytes(it) })
        val unrelated = File(root, "out.z05").apply { writeText("not ours") }
        val dest = File(root, "out.zip")
        val failed = runCatching { runBlocking { ArchiveWriter.splitZip(listOf(src), dest, null, ZipLevel.FASTEST, 65_536, Ctx()) } }
        assertTrue("must refuse", failed.isFailure)
        assertEquals("the existing file is untouched", "not ours", unrelated.readText())
        assertFalse("no new archive", dest.exists())
        assertFalse("no new volume", File(root, "out.z01").exists())
    }
}

package com.filex.app

import com.filex.app.core.archive.ArchiveFileSystem
import com.filex.app.core.archive.ArchiveWriter
import com.filex.app.core.fs.FsException
import com.filex.app.core.fs.LocalFileSystem
import com.filex.app.core.fs.RoutingFileSystem
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.ops.TaskContext
import com.filex.app.core.ops.TaskStatus
import com.filex.app.core.rename.BatchRename
import com.filex.app.core.rename.NameCase
import com.filex.app.core.rename.RenameRule
import com.filex.app.core.trash.RecycleBin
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Follow-up audit checks: link loops, empty splits, recycle bin path spellings, batch rename clashes, archive listing. */
class CoreFollowupTest {
    private lateinit var root: File

    private class Ctx : TaskContext {
        override fun setTotals(items: Int, bytes: Long) {}
        override fun progressBytes(n: Long) {}
        override fun step(name: String) {}
        override fun status(text: String) {}
        override fun warn(message: String) {}
        override fun touched(dir: String) {}
    }

    @Before fun setUp() { root = Files.createTempDirectory("filex-followup").toFile() }
    @After fun tearDown() { com.filex.app.util.FileTrees.delete(root) }

    @Test fun copyingAFolderWithALinkToItsParentEnds() {
        val a = File(root, "a").apply { mkdirs() }
        File(a, "x.txt").writeText("x")
        val linked = runCatching { Files.createSymbolicLink(File(a, "loop").toPath(), root.toPath()) }.isSuccess
        assumeTrue("symlinks not supported here", linked)
        val dest = File(root, "out").apply { mkdirs() }
        val archives = ArchiveFileSystem { File(root, "cache").apply { mkdirs() } }
        val fs = RoutingFileSystem(LocalFileSystem(), LocalFileSystem(), archives, rootEnabled = { false })
        val ops = OperationManager(fs, CoroutineScope(SupervisorJob() + Dispatchers.Default)) {}
        val t = runBlocking {
            withTimeout(15_000) {
                val done = async { ops.finished.first() }
                yield()
                ops.copy(listOf(a.path), dest.path)
                done.await()
            }
        }
        assertTrue(t.status !is TaskStatus.Running)
        assertEquals("x", File(dest, "a/x.txt").readText())
        // The link's target was never walked into.
        assertFalse(File(dest, "a/loop/a").exists())
    }

    @Test fun splittingAnEmptyFileKeepsTheOriginal() {
        val empty = File(root, "empty.bin").apply { writeBytes(ByteArray(0)) }
        assertTrue(runCatching { runBlocking { ArchiveWriter.splitFile(empty, 65_536, Ctx()) } }.isFailure)
        assertTrue("original kept", empty.exists())
        assertFalse(File(root, "empty.bin.001").exists())
    }

    @Test fun splittingAFileSmallerThanOnePartKeepsTheOriginal() {
        val small = File(root, "small.bin").apply { writeBytes(ByteArray(1000) { 7 }) }
        assertTrue(runCatching { runBlocking { ArchiveWriter.splitFile(small, 65_536, Ctx()) } }.isFailure)
        assertEquals(1000L, small.length())
        assertFalse(File(root, "small.bin.001").exists())
    }

    @Test fun recycleBinRefusesOddSpellingsOfAndroidData() {
        val vols = listOf("/storage/emulated/0")
        assertFalse(RecycleBin.binnable("/storage/emulated/0/Android//data/x", vols))
        assertFalse(RecycleBin.binnable("/storage/emulated/0/Download/../Android/data/x", vols))
        assertFalse(RecycleBin.binnable("/storage/emulated/0/./android/OBB/x", vols))
        assertFalse(RecycleBin.binnable("/storage/emulated/0/a.zip!/x", vols))
        assertTrue(RecycleBin.binnable("/storage/emulated/0/Download/x", vols))
        assertTrue(RecycleBin.binnable("/storage/emulated/0/Android/data/../../Download/x", vols))
        assertEquals("/storage/emulated/0/Download", RecycleBin.normalizePath("/sdcard//Download/./"))
    }

    @Test fun renameChainIntoABlockedNameIsBlockedToo() {
        val d = Files.createTempDirectory(root.toPath(), "br").toFile()
        val p = listOf("1.txt", "2.txt").map { File(d, it).apply { writeText(it) }.path }
        File(d, "3.txt").writeText("not selected")
        // 1 -> 2 and 2 -> 3; 3.txt stays, so 2.txt stays, so 1.txt can't take its name.
        val r = BatchRename.apply(p, RenameRule(template = "{2}{S}"))
        assertEquals(listOf("2.txt", "3.txt"), r.map { it.to })
        assertNotNull(r[1].error)
        assertNotNull(r[0].error)
    }

    @Test fun renameRejectsLineBreaksAndArchiveItems() {
        val d = Files.createTempDirectory(root.toPath(), "br").toFile()
        val f = File(d, "a.txt").apply { writeText("a") }
        assertNotNull(BatchRename.apply(listOf(f.path), RenameRule(newName = "a\nb"))[0].error)
        assertNotNull(BatchRename.apply(listOf(File(d, "x.zip").path + "!/b.txt"), RenameRule(newName = "c"))[0].error)
        val (done, errors) = BatchRename.run(listOf(com.filex.app.core.rename.RenamePreview(File(d, "x.zip").path + "!/b.txt", "c.txt", null)))
        assertTrue(done.isEmpty()); assertEquals(1, errors.size)
    }

    @Test fun caseOnlyRenameOntoAnotherFileIsAClashOnCaseSensitiveStorage() {
        val d = Files.createTempDirectory(root.toPath(), "br").toFile()
        File(d, "a.txt").writeText("small")
        File(d, "A.txt").writeText("BIG")
        assumeTrue("storage ignores case", d.list()!!.size == 2)
        val r = BatchRename.apply(listOf(File(d, "a.txt").path), RenameRule(case = NameCase.UPPER))
        assertEquals("A.txt", r[0].to)
        assertNotNull(r[0].error)
        // Without the other file it's a plain rename.
        File(d, "A.txt").delete()
        assertNull(BatchRename.apply(listOf(File(d, "a.txt").path), RenameRule(case = NameCase.UPPER))[0].error)
    }

    @Test fun archiveListingStopsWhenTheJobIsStopped() {
        val tar = File(root, "t.tar")
        TarArchiveOutputStream(tar.outputStream()).use { out ->
            val data = "hello".toByteArray()
            out.putArchiveEntry(TarArchiveEntry("x.txt").apply { size = data.size.toLong() })
            out.write(data); out.closeArchiveEntry()
        }
        val archives = ArchiveFileSystem { File(root, "cache").apply { mkdirs() } }
        Thread.currentThread().interrupt()
        val stopped = try { archives.list(tar.path + "!"); false } catch (e: FsException) { true } finally { Thread.interrupted() }
        assertTrue(stopped)
        assertEquals(listOf("x.txt"), archives.list(tar.path + "!").map { it.name })
    }
}

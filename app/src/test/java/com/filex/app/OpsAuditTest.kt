package com.filex.app

import com.filex.app.core.archive.ArchiveFileSystem
import com.filex.app.core.fs.LocalFileSystem
import com.filex.app.core.fs.RoutingFileSystem
import com.filex.app.core.ops.ConflictChoice
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.ops.SamePlace
import com.filex.app.core.ops.TaskState
import com.filex.app.core.ops.TaskStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.Collections

/** Data-safety checks for copy / move / compress (audit findings C4–C7, H10). */
class OpsAuditTest {
    private lateinit var root: File
    private lateinit var ops: OperationManager

    @Before fun setUp() {
        root = Files.createTempDirectory("filex-audit").toFile()
        val archives = ArchiveFileSystem { File(root, "cache").apply { mkdirs() } }
        val fs = RoutingFileSystem(LocalFileSystem(), LocalFileSystem(), archives, rootEnabled = { false })
        ops = OperationManager(fs, CoroutineScope(SupervisorJob() + Dispatchers.Default)) {}
    }

    @After fun tearDown() {
        root.walkBottomUp().forEach { it.setReadable(true); it.setWritable(true) }
        root.toPath().let { com.filex.app.util.FileTrees.delete(it.toFile()) }
    }

    private fun file(rel: String, text: String = rel): File =
        File(root, rel).apply { parentFile!!.mkdirs(); writeText(text) }

    private fun dir(rel: String) = File(root, rel).apply { mkdirs() }

    private fun run(onConflict: ((TaskState) -> Unit)? = null, block: () -> Long): TaskState = runBlocking {
        withTimeout(15_000) {
            val done = async { ops.finished.first() }
            val watcher = onConflict?.let { cb ->
                launch { ops.tasks.collect { list -> list.filter { it.status is TaskStatus.Conflict }.forEach(cb) } }
            }
            yield()
            block()
            done.await().also { watcher?.cancel() }
        }
    }

    @Test fun copyIntoOwnSubfolderIsRefusedEvenWhenWrittenDifferently() {
        file("a/x.txt"); dir("a/inner")
        // Trailing slash and "./" segments must not slip past the check.
        val t = run { ops.copy(listOf(File(root, "a").path), File(root, "a/./inner").path + "/") }
        assertTrue(t.status is TaskStatus.Failed)
        assertFalse(File(root, "a/inner/a").exists())
        assertEquals(listOf("inner", "x.txt"), File(root, "a").list()!!.sorted())
    }

    @Test fun compressIntoItselfIsRefused() {
        file("a/x.txt", "data")
        val zip = File(root, "a/sub/out.zip").also { it.parentFile!!.mkdirs() }
        val t = run { ops.compress(listOf(File(root, "a").path), zip.path, null) }
        assertTrue(t.status is TaskStatus.Failed)
        assertFalse(zip.exists())
    }

    @Test fun fileOverFolderKeepsTheFolderWhenTheCopyFails() {
        val src = file("src/b", "new")
        file("dst/b/keep.txt", "precious")
        src.setReadable(false)
        assumeFalse("running as root: can't make an unreadable file", src.canRead())
        val t = run(onConflict = { ops.answerConflict(it.id, ConflictChoice.OVERWRITE, false) }) {
            ops.copy(listOf(src.path), File(root, "dst").path)
        }
        assertTrue(t.errors.isNotEmpty())
        assertEquals("precious", File(root, "dst/b/keep.txt").readText())
        // No temporary leftovers beside it.
        assertEquals(listOf("b"), File(root, "dst").list()!!.toList())
    }

    @Test fun fileOverFolderReplacesItOnlyAfterACompleteCopy() {
        file("src/b", "new")
        file("dst/b/old.txt", "old")
        val t = run(onConflict = { ops.answerConflict(it.id, ConflictChoice.OVERWRITE, false) }) {
            ops.copy(listOf(File(root, "src/b").path), File(root, "dst").path)
        }
        assertEquals(TaskStatus.Done, t.status)
        assertTrue(File(root, "dst/b").isFile)
        assertEquals("new", File(root, "dst/b").readText())
        assertEquals(listOf("b"), File(root, "dst").list()!!.toList())
    }

    @Test fun usersOwnPartFileSurvivesAnOverwrite() {
        file("src/x", "new"); file("dst/x", "old")
        file("dst/.x.filex-part", "mine")
        val t = run(onConflict = { ops.answerConflict(it.id, ConflictChoice.OVERWRITE, false) }) {
            ops.copy(listOf(File(root, "src/x").path), File(root, "dst").path)
        }
        assertEquals(TaskStatus.Done, t.status)
        assertEquals("new", File(root, "dst/x").readText())
        assertEquals("mine", File(root, "dst/.x.filex-part").readText())
    }

    @Test fun overwriteAllForFilesStillAsksBeforeReplacingAFolder() {
        file("src/a.txt", "new"); file("src/b", "file")
        file("dst/a.txt", "old"); file("dst/b/keep.txt", "precious")
        val asked = Collections.synchronizedSet(HashSet<String>())
        val t = run(onConflict = { s ->
            val name = (s.status as TaskStatus.Conflict).request.name
            asked += name
            if (name == "a.txt") ops.answerConflict(s.id, ConflictChoice.OVERWRITE, true)
            else ops.answerConflict(s.id, ConflictChoice.SKIP, false)
        }) {
            ops.copy(listOf(File(root, "src/a.txt").path, File(root, "src/b").path), File(root, "dst").path)
        }
        assertEquals(TaskStatus.Done, t.status)
        assertEquals(setOf("a.txt", "b"), asked.toSet())
        assertEquals("new", File(root, "dst/a.txt").readText())
        assertEquals("precious", File(root, "dst/b/keep.txt").readText())
    }

    @Test fun folderOverALinkToAFolderNeverWritesIntoTheLinkTarget() {
        file("src/d/n.txt", "new")
        val elsewhere = dir("elsewhere")
        file("elsewhere/e.txt", "e")
        dir("dst")
        Files.createSymbolicLink(File(root, "dst/d").toPath(), elsewhere.toPath())
        run(onConflict = { ops.answerConflict(it.id, ConflictChoice.OVERWRITE, false) }) {
            ops.copy(listOf(File(root, "src/d").path), File(root, "dst").path)
        }
        assertEquals(listOf("e.txt"), elsewhere.list()!!.toList())
        assertFalse(Files.isSymbolicLink(File(root, "dst/d").toPath()))
        assertEquals("new", File(root, "dst/d/n.txt").readText())
    }

    @Test fun storageAliasesCompareAsTheSamePlace() {
        assertEquals("/storage/emulated/0/dcim", SamePlace.normalize("/sdcard/DCIM/"))
        assertEquals("/storage/emulated/0/x", SamePlace.normalize("/data/media/0/X"))
        assertEquals("/storage/abcd-1234/x", SamePlace.normalize("/mnt/media_rw/ABCD-1234/x"))
        assertTrue(SamePlace.inside("/storage/emulated/0/DCIM/sub", "/sdcard/dcim"))
        assertTrue(SamePlace.inside("/data/media/0/Music/a", "/storage/emulated/0/Music"))
        assertFalse(SamePlace.inside("/storage/emulated/0/Music2", "/storage/emulated/0/Music"))
    }
}

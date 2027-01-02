package com.filex.app

import com.filex.app.core.fs.LocalFileSystem
import com.filex.app.core.fs.NaturalOrder
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.ops.ConflictChoice
import com.filex.app.core.ops.OpKind
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.ops.TaskState
import com.filex.app.core.ops.TaskStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class OperationManagerTest {
    private lateinit var root: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val ops = OperationManager(LocalFileSystem(), scope) {}

    @Before fun setUp() { root = Files.createTempDirectory("filex").toFile() }
    @After fun tearDown() { root.deleteRecursively() }

    private fun file(rel: String, text: String = rel): File =
        File(root, rel).apply { parentFile!!.mkdirs(); writeText(text) }

    private fun dir(rel: String) = File(root, rel).apply { mkdirs() }

    /** Starts [block] and waits for the task it creates to finish. */
    private fun run(onConflict: ((TaskState) -> Unit)? = null, block: () -> Long): TaskState = runBlocking {
        withTimeout(10_000) {
            val done = async { ops.finished.first() }
            val watcher = onConflict?.let { cb ->
                launch {
                    ops.tasks.collect { list -> list.filter { it.status is TaskStatus.Conflict }.forEach(cb) }
                }
            }
            kotlinx.coroutines.yield()
            block()
            done.await().also { watcher?.cancel() }
        }
    }

    @Test fun copyTree() {
        file("a/x.txt", "hello"); file("a/sub/y.txt", "world"); dir("b")
        val t = run { ops.copy(listOf(File(root, "a").path), File(root, "b").path) }
        assertEquals(TaskStatus.Done, t.status)
        assertEquals("hello", File(root, "b/a/x.txt").readText())
        assertEquals("world", File(root, "b/a/sub/y.txt").readText())
        assertTrue(File(root, "a/x.txt").exists())
    }

    @Test fun moveTree() {
        file("a/x.txt"); dir("b")
        val t = run { ops.move(listOf(File(root, "a").path), File(root, "b").path) }
        assertEquals(TaskStatus.Done, t.status)
        assertTrue(File(root, "b/a/x.txt").exists())
        assertFalse(File(root, "a").exists())
    }

    @Test fun copyIntoItselfFails() {
        file("a/x.txt"); dir("a/inner")
        val t = run { ops.copy(listOf(File(root, "a").path), File(root, "a/inner").path) }
        assertTrue(t.status is TaskStatus.Failed)
        assertFalse(File(root, "a/inner/a").exists())
    }

    @Test fun copySameFolderMakesDuplicate() {
        file("x.txt", "1")
        val t = run { ops.copy(listOf(File(root, "x.txt").path), root.path) }
        assertEquals(TaskStatus.Done, t.status)
        assertEquals("1", File(root, "x (1).txt").readText())
    }

    @Test fun deleteTree() {
        file("a/b/c/d.txt"); file("a/e.txt")
        val t = run { ops.delete(listOf(File(root, "a").path)) }
        assertEquals(TaskStatus.Done, t.status)
        assertFalse(File(root, "a").exists())
        assertEquals(5, t.totalItems)
    }

    @Test fun conflictSkipKeepsExisting() {
        file("src/x.txt", "new"); file("dst/x.txt", "old")
        val t = run(onConflict = { ops.answerConflict(it.id, ConflictChoice.SKIP, false) }) {
            ops.copy(listOf(File(root, "src/x.txt").path), File(root, "dst").path)
        }
        assertEquals(TaskStatus.Done, t.status)
        assertEquals("old", File(root, "dst/x.txt").readText())
    }

    @Test fun conflictOverwriteReplaces() {
        file("src/x.txt", "new"); file("dst/x.txt", "old")
        run(onConflict = { ops.answerConflict(it.id, ConflictChoice.OVERWRITE, true) }) {
            ops.copy(listOf(File(root, "src/x.txt").path), File(root, "dst").path)
        }
        assertEquals("new", File(root, "dst/x.txt").readText())
    }

    @Test fun conflictKeepBoth() {
        file("src/x.txt", "new"); file("dst/x.txt", "old")
        run(onConflict = { ops.answerConflict(it.id, ConflictChoice.KEEP_BOTH, false) }) {
            ops.copy(listOf(File(root, "src/x.txt").path), File(root, "dst").path)
        }
        assertEquals("old", File(root, "dst/x.txt").readText())
        assertEquals("new", File(root, "dst/x (1).txt").readText())
    }

    @Test fun mergeFoldersOnOverwrite() {
        file("src/d/a.txt", "A"); file("dst/d/b.txt", "B")
        run(onConflict = { ops.answerConflict(it.id, ConflictChoice.OVERWRITE, true) }) {
            ops.move(listOf(File(root, "src/d").path), File(root, "dst").path)
        }
        assertEquals("A", File(root, "dst/d/a.txt").readText())
        assertEquals("B", File(root, "dst/d/b.txt").readText())
        assertFalse(File(root, "src/d").exists())
    }

    @Test fun resumedBytesAreNoSpeed() {
        val had = 1_000_000_000L
        var speed = -1L
        val t = run {
            ops.custom(OpKind.DOWNLOAD, "big.iso", null) {
                setTotals(1, had * 2)
                alreadyThere(had)
                repeat(15) { delay(100); progressBytes(10_000) }
                speed = ops.tasks.value.single().speed
            }
        }
        assertEquals(had + 150_000, t.doneBytes)
        assertTrue("$speed B/s", speed in 1..1_000_000)
    }

    @Test fun pathHelpers() {
        assertEquals("/a", PathUtils.parent("/a/b"))
        assertEquals("/", PathUtils.parent("/a"))
        assertEquals(null, PathUtils.parent("/"))
        assertTrue(PathUtils.isSameOrInside("/a/b", "/a"))
        assertFalse(PathUtils.isSameOrInside("/ab", "/a"))
        assertTrue(NaturalOrder.compare("file2", "file10") < 0)
        assertTrue(NaturalOrder.compare("B", "a") > 0)
    }
}

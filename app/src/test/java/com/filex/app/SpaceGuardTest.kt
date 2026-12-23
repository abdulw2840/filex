package com.filex.app

import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.LocalFileSystem
import com.filex.app.core.fs.SpaceGuard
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
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files

/** Writes of unknown size stop before the storage fills; known sizes are never stopped by the reserve. */
class SpaceGuardTest {

    // ---- the guard on its own

    @Test fun quietWhileThereIsRoom() {
        var looks = 0
        val g = SpaceGuard { looks++; 10_000 * MB }
        repeat(100) { g.wrote(MB) }
        assertEquals(100 / 16, looks) // every 16 MB, not on every write
    }

    @Test fun stopsWhileTheReserveIsStillFree() {
        val g = SpaceGuard { 50 * MB }
        repeat(15) { g.wrote(MB) } // under one step: it hasn't looked yet
        try {
            g.wrote(MB)
            fail("should have stopped")
        } catch (e: SpaceGuard.OutOfSpace) {
            assertTrue(e.message!!.contains("storage doesn't fill up"))
        }
    }

    @Test fun unknownFreeSpaceNeverStops() {
        val zero = SpaceGuard { 0L }
        val broken = SpaceGuard { throw IllegalStateException("statfs failed") }
        repeat(64) { zero.wrote(MB); broken.wrote(MB) }
    }

    @Test fun recognisesFullStorage() {
        assertTrue(SpaceGuard.isFull(IOException("write failed: ENOSPC (No space left on device)")))
        assertTrue(SpaceGuard.isFull(IOException("Couldn't save", IOException("No space left on device"))))
        assertFalse(SpaceGuard.isFull(IOException("Connection reset")))
        assertFalse(SpaceGuard.isFull(null))
    }

    // ---- copies and extractions whose size wasn't known

    private lateinit var root: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Before fun setUp() { root = Files.createTempDirectory("filex-space").toFile() }
    @After fun tearDown() { root.deleteRecursively() }

    /**
     * A source that isn't a real file (so it is streamed, like an archive entry) and says it holds [said] bytes
     * while it holds [real]. The destination reports [free] bytes free.
     */
    private class Lying(val said: Long, val real: Long, val free: Long, private val base: FileSystem = LocalFileSystem()) : FileSystem by base {
        override fun stat(path: String): FileItem? = if (path == SRC) FileItem(SRC, "big.bin", false, said, 0L) else base.stat(path)
        override fun freeSpace(path: String): Long = free
        override fun openRead(path: String): InputStream = if (path != SRC) base.openRead(path) else object : InputStream() {
            var left = real
            override fun read(): Int = if (left-- > 0) 0 else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (left <= 0) return -1
                val n = minOf(len.toLong(), left).toInt()
                java.util.Arrays.fill(b, off, off + n, 0)
                left -= n
                return n
            }
        }
    }

    private fun copy(fs: FileSystem): TaskState = runBlocking {
        val ops = OperationManager(fs, scope) {}
        withTimeout(60_000) {
            val done = async { ops.finished.first() }
            kotlinx.coroutines.yield()
            ops.copy(listOf(SRC), root.path)
            done.await()
        }
    }

    @Test fun unknownSizeStopsBeforeTheStorageFills() {
        val t = copy(Lying(said = 0, real = 24 * MB, free = 40 * MB))
        assertEquals(1, t.errors.size)
        assertTrue(t.errors.first(), t.errors.first().contains("storage doesn't fill up"))
        // Nothing half-written is left behind.
        assertEquals(emptyList<String>(), root.list()!!.toList())
    }

    @Test fun unknownSizeFinishesWithRoom() {
        val t = copy(Lying(said = 0, real = 24 * MB, free = 100_000 * MB))
        assertEquals(TaskStatus.Done, t.status)
        assertEquals(emptyList<String>(), t.errors)
        assertEquals(24 * MB, File(root, "big.bin").length())
    }

    @Test fun knownSizeIsNeverStoppedByTheReserve() {
        // 24 MB that says 24 MB, with 30 MB free: under the reserve, but the check before the copy counted it.
        val t = copy(Lying(said = 24 * MB, real = 24 * MB, free = 30 * MB))
        assertEquals(TaskStatus.Done, t.status)
        assertEquals(emptyList<String>(), t.errors)
        assertEquals(24 * MB, File(root, "big.bin").length())
    }

    private companion object {
        const val MB = 1024L * 1024
        const val SRC = "/filex-test-not-a-file/big.bin"
    }
}

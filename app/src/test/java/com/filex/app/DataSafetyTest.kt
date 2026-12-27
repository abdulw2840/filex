package com.filex.app

import com.filex.app.core.archive.ArchiveFileSystem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.LocalFileSystem
import com.filex.app.core.fs.RoutingFileSystem
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.ops.TaskState
import com.filex.app.core.ops.TaskStatus
import com.filex.app.core.text.TextFiles
import com.filex.app.util.FileNames
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.Charset
import java.nio.file.Files

/** Nothing the user has may go missing, whatever breaks halfway. */
class DataSafetyTest {
    private lateinit var dir: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Before fun setUp() { dir = Files.createTempDirectory("filex-safe").toFile() }
    @After fun tearDown() { scope.cancel(); dir.deleteRecursively() }

    /** Not plain local storage to the engine (so moves copy), with [read] standing in for how files are read. */
    private class Far(private val real: LocalFileSystem, private val read: (String) -> InputStream) : FileSystem by real {
        override fun rename(from: String, to: String): Boolean = if (File(from).parent == File(to).parent) real.rename(from, to) else false
        override fun openRead(path: String): InputStream = read(path)
        override fun replace(from: String, to: String): Boolean = super<FileSystem>.replace(from, to)
    }

    private fun move(fs: FileSystem, src: File, to: File): TaskState = runBlocking {
        val ops = OperationManager(fs, scope) {}
        withTimeout(60_000) { ops.awaitEnd(ops.move(listOf(src.path), to.path))!! }
    }

    @Test fun aMoveThatReadsOnlyPartOfAFileKeepsTheOriginal() {
        val src = File(dir, "from/big.bin").apply { parentFile!!.mkdirs(); writeBytes(ByteArray(50_000) { it.toByte() }) }
        // Unreadable the plain way, like a root-only file: the engine then reads through the file layer.
        src.setReadable(false)
        val to = File(dir, "to").apply { mkdirs() }
        val bytes = ByteArray(50_000) { it.toByte() }
        val t = move(Far(LocalFileSystem()) { ByteArrayInputStream(bytes, 0, 20_000) }, src, to)
        if (src.canRead()) return // Running as root (some build machines): the plain way always works there.
        assertTrue("said: ${t.errors} ${t.status}", t.errors.isNotEmpty())
        assertTrue("the original is still there", src.exists())
        assertEquals("no half file is left", emptyList<String>(), to.list()!!.toList())
        src.setReadable(true)
        assertArrayEquals(bytes, src.readBytes())
    }

    @Test fun aNormalMoveStillMoves() {
        val src = File(dir, "from/a.txt").apply { parentFile!!.mkdirs(); writeText("hello") }
        val to = File(dir, "to").apply { mkdirs() }
        val t = move(Far(LocalFileSystem()) { File(it).inputStream() }, src, to)
        assertEquals(TaskStatus.Done, t.status); assertTrue("${t.errors}", t.errors.isEmpty())
        assertFalse(src.exists()); assertEquals("hello", File(to, "a.txt").readText())
    }

    @Test fun textInAnyEncodingComesBackByteForByte() {
        val samples = listOf("Привет, мир", "你好，世界。这是一个测试文件", "こんにちは世界", "Grüße, café – “quoted”", "plain ascii")
        for (cs in listOf("windows-1251", "GBK", "Shift_JIS", "windows-1252", "KOI8-R", "Big5", "UTF-8", "UTF-16LE")) for (s in samples) {
            val bytes = s.toByteArray(Charset.forName(cs))
            val l = TextFiles.decode(bytes)
            assertArrayEquals("$cs: $s", bytes, l.text.toByteArray(l.charset))
        }
        val all = ByteArray(256) { it.toByte() }
        val l = TextFiles.decode(all)
        assertArrayEquals("every byte there is", all, l.text.toByteArray(l.charset))
        assertEquals("a real windows-1252 file is still read as one", "windows-1252", TextFiles.decode("café – “x”".toByteArray(Charset.forName("windows-1252"))).charset.name())
    }

    @Test fun savingAFileWithTheLongestPossibleName() {
        val f = File(dir, "n".repeat(251) + ".txt").apply { writeText("old") }
        TextFiles.write(LocalFileSystem(), f.path, "new")
        assertEquals("new", f.readText())
        assertEquals("nothing else left behind", listOf(f.name), dir.list()!!.toList())
        for (n in listOf("a", "x".repeat(255), "界".repeat(85), ".hidden", "...")) {
            val t = FileNames.temp(n, "filex-part")
            assertTrue(t, t.toByteArray().size in 10..200 && t.startsWith(".") && '/' !in t)
            assertTrue(t != FileNames.temp(n, "filex-part"))
        }
    }

    @Test fun tarLinksAreReadOrCountedNeverForgotten() {
        val tar = File(dir, "x.tar")
        TarArchiveOutputStream(tar.outputStream()).use { o ->
            fun file(name: String, text: String) { val e = TarArchiveEntry(name); e.size = text.length.toLong(); o.putArchiveEntry(e); o.write(text.toByteArray()); o.closeArchiveEntry() }
            fun link(name: String, to: String, type: Byte) { val e = TarArchiveEntry(name, type); e.linkName = to; o.putArchiveEntry(e); o.closeArchiveEntry() }
            file("a/one.txt", "first"); file("a/two.txt", "second")
            link("b/same.txt", "a/one.txt", TarConstants.LF_LINK)
            link("b/soft.txt", "../a/two.txt", TarConstants.LF_SYMLINK)
            link("b/nowhere.txt", "gone.txt", TarConstants.LF_LINK)
            file("z.txt", "last")
        }
        val fs = ArchiveFileSystem { dir }
        fun text(p: String) = fs.openRead("${tar.path}!/$p").use { String(it.readBytes()) }
        assertEquals("first", text("b/same.txt")); assertEquals("last", text("z.txt")); assertEquals("first", text("a/one.txt"))
        assertEquals(listOf("same.txt"), fs.list("${tar.path}!/b").map { it.name })
        assertEquals(5L, fs.stat("${tar.path}!/b/same.txt")!!.size)
        assertEquals(2, fs.leftOut(tar.path))
        // The normal way out of an archive takes the second name along too.
        val out = File(dir, "out").apply { mkdirs() }
        val t = runBlocking {
            val ops = OperationManager(RoutingFileSystem(LocalFileSystem(), LocalFileSystem(), fs, rootEnabled = { false }), scope) {}
            withTimeout(30_000) { ops.awaitEnd(ops.extract("${tar.path}!", out.path, null))!! }
        }
        assertTrue("${t.errors}", t.errors.isEmpty())
        assertEquals("first", File(out, "b/same.txt").readText()); assertEquals("second", File(out, "a/two.txt").readText())
    }

}

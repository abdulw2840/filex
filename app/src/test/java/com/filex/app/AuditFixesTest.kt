package com.filex.app

import com.filex.app.core.archive.ArchivePaths
import com.filex.app.core.cleaner.Cleaner
import com.filex.app.core.download.DownloadNames
import com.filex.app.core.fs.FsException
import com.filex.app.core.fs.LocalFileSystem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.RemotePaths
import com.filex.app.core.search.NameMatcher
import com.filex.app.core.teledrive.DrivePaths
import com.filex.app.util.CrashLog
import com.filex.app.util.FileNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class AuditFixesTest {
    private fun <T> temp(block: (File) -> T): T {
        val d = Files.createTempDirectory("filex-audit").toFile()
        try { return block(d) } finally { d.deleteRecursively() }
    }

    @Test fun wildcardsMatchWholeNamesAndNeverHang() {
        fun m(name: String, p: String) = NameMatcher.glob(name, p)
        assertTrue(m("IMG_1.jpg", "*.JPG") && m("a.b", "?.?") && m("", "*") && m("abc", "a*c") && m("abc", "***") && m("two\nlines.txt", "*.txt"))
        assertFalse(m("a.jpeg", "*.jpg") || m("", "?") || m("abc", "a?") || m("abc", "b*"))
        assertTrue("the last star is retried", m("aXbXb", "a*b"))
        val name = "a".repeat(4000) + "b.txt"
        val start = System.nanoTime()
        repeat(200) { assertFalse(m(name, "*a".repeat(40) + "*z")) }
        assertTrue("took ${(System.nanoTime() - start) / 1_000_000} ms", System.nanoTime() - start < 5_000_000_000)
        assertEquals(0, NameMatcher.compile("*.pdf", false).score("Bill.PDF"))
    }

    @Test fun rangesAreReadExactly() {
        assertEquals(100L to 5000L, DownloadNames.contentRange("bytes 100-199/5000"))
        assertEquals(0L to -1L, DownloadNames.contentRange("bytes 0-0/*"))
        for (bad in listOf(null, "", "bytes */5000", "bytes 200-100/5000", "items 0-1/2", "bytes 0-1")) assertNull(bad, DownloadNames.contentRange(bad))
    }

    @Test fun aResumeNeedsTheSameVersion() {
        fun same(a: String?, b: String?, c: String?, d: String?) = DownloadNames.sameVersion(a, b, c, d)
        assertTrue(same("\"x\"", null, "\"x\"", null) && same("W/\"x\"", null, "\"x\"", null))
        assertFalse(same("\"x\"", null, "\"y\"", null))
        assertFalse(same(null, "Mon", null, "Tue"))
        assertTrue("another mirror with its own tags", same("\"x\"", "Mon", "\"y\"", "Mon"))
        assertFalse(same("\"x\"", "Mon", "\"y\"", "Tue"))
        assertTrue("nothing to compare", same(null, null, "\"y\"", "Tue") && same("\"x\"", null, null, null))
    }

    @Test fun onlyReallyEmptyFoldersGo() = temp { d ->
        val empty = File(d, "a/b/c").apply { mkdirs() }.let { File(d, "a") }
        assertTrue(Cleaner.deleteEmptyTree(empty)); assertFalse(empty.exists())
        // Something arrived after the scan: it and the folders it's in stay.
        File(d, "x/y/z").mkdirs(); File(d, "x/y/photo.jpg").writeText("1")
        assertFalse(Cleaner.deleteEmptyTree(File(d, "x"))); assertTrue(File(d, "x/y/photo.jpg").exists())
        val target = File(d, "target").apply { mkdirs() }
        val holder = File(d, "holder").apply { mkdirs() }
        Files.createSymbolicLink(File(holder, "link").toPath(), target.toPath())
        assertFalse(Cleaner.deleteEmptyTree(holder)); assertTrue(target.exists())
    }

    @Test fun namesNeverBecomeFolders() {
        assertEquals(".pdf", FileNames.fit(".pdf"))
        for (n in listOf("x".repeat(300) + "." + "é".repeat(15), "." + "界".repeat(100), " ".repeat(300) + "a", "." + " ".repeat(300))) {
            val f = FileNames.fit(n, 30)
            assertTrue("\"$f\"", f.isNotEmpty() && f != "." && f != ".." && f.toByteArray().size <= 30)
        }
    }

    @Test fun captionsReadTheirOwnLinesOnly() {
        val c = DrivePaths.parse(DrivePaths.format("/A#td_name:evil", null, "hello"))
        assertEquals("/A#td_name:evil", c.folder); assertNull(c.name)
        val d = DrivePaths.parse(DrivePaths.format("/Photos", "a b.jpg", null))
        assertEquals("/Photos" to "a b.jpg", d.folder to d.name)
    }

    @Test fun crashReportsCarryNoLogins() {
        val r = CrashLog.redact("at sftp://me:hunter2@nas/x and https://a.b/c?id=5&access_token=abcdef&x=1\nCookie: sid=99\n123456789:AAabcdefghijklmnopqrstuvwxyz0123456789")
        for (secret in listOf("hunter2", "abcdef&", "sid=99", "AAabcdefgh")) assertFalse(secret, secret in r)
        assertTrue("id=5" in r && "x=1" in r && "nas/x" in r)
    }

    @Test fun serverPathsAreNeverArchivesAndCantClimbOut() {
        assertFalse(ArchivePaths.isInside("/~servers/abc/wow.zip!/x"))
        assertTrue(ArchivePaths.isInside("/storage/emulated/0/wow.zip!/x"))
        assertEquals("abc" to "/x", RemotePaths.split("/~servers/abc/a/.././x/"))
        // ".." stops at the server's own top: this is /data on the server, never this phone's.
        assertEquals("abc" to "/data", RemotePaths.split("/~servers/abc/../../../data"))
        assertTrue(RemotePaths.isInside("/~servers/abc/../../../data"))
        assertFalse(RemotePaths.isInside("/~servers/../data/system"))
        assertTrue(RemotePaths.isServerRoot("/~servers/abc/.") && RemotePaths.isServerRoot("/~servers/abc/x/.."))
    }

    /** The connection drops right in the middle of the swap: the old file must be back, not left under another name. */
    @Test fun aBrokenSwapPutsTheOldFileBack() = temp { d ->
        val local = LocalFileSystem()
        val a = File(d, "new").apply { writeText("new") }
        val b = File(d, "doc.txt").apply { writeText("old") }
        val dropping = object : FileSystem by local {
            override fun rename(from: String, to: String): Boolean = if (from == a.path) throw FsException("Lost the connection") else local.rename(from, to)
            override fun replace(from: String, to: String): Boolean = super<FileSystem>.replace(from, to)
        }
        assertTrue(runCatching { dropping.replace(a.path, b.path) }.isFailure)
        assertEquals("old", b.readText())
        assertEquals(setOf("new", "doc.txt"), d.list()!!.toSet())
        val late = object : FileSystem by local {
            override fun rename(from: String, to: String): Boolean = local.rename(from, to).also { if (from == a.path) throw FsException("Lost the connection") }
            override fun replace(from: String, to: String): Boolean = super<FileSystem>.replace(from, to)
        }
        assertTrue("it had been done before the connection dropped", late.replace(a.path, b.path))
        assertEquals("new", b.readText())
        assertEquals(setOf("doc.txt"), d.list()!!.toSet())
    }
}

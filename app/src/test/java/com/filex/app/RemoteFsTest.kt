package com.filex.app

import com.filex.app.core.archive.ArchiveFileSystem
import com.filex.app.core.fs.FsException
import com.filex.app.core.fs.LocalFileSystem
import com.filex.app.core.fs.RemotePaths
import com.filex.app.core.fs.RoutingFileSystem
import com.filex.app.core.net.RemoteFileSystem
import com.filex.app.core.net.RemoteProtocol
import com.filex.app.core.net.RemoteServer
import com.filex.app.core.net.ServerUrl
import com.filex.app.core.net.TrustAsk
import com.filex.app.core.net.share.FtpShare
import com.filex.app.core.net.share.ShareConfig
import com.filex.app.core.net.share.SftpShare
import com.filex.app.core.ops.ConflictChoice
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.ops.TaskState
import com.filex.app.core.ops.TaskStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * FTP and SFTP end to end on this machine: filex's own "Share this phone" servers on free ports, browsed through the
 * same file layer and copy engine the browser uses.
 */
class RemoteFsTest {
    private lateinit var root: File
    private lateinit var shared: File
    private lateinit var ftp: FtpShare
    private lateinit var sftp: SftpShare
    private lateinit var remote: RemoteFileSystem
    private lateinit var fs: RoutingFileSystem
    private lateinit var ops: OperationManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val servers = LinkedHashMap<String, RemoteServer>()

    private inner class Saved : RemoteFileSystem.Directory {
        override fun all() = servers.values.toList()
        override fun get(id: String) = servers[id]
        override fun trust(id: String, fingerprint: String) { servers[id] = servers[id]!!.copy(trusted = fingerprint) }
        override fun savePassword(id: String, password: String) { servers[id] = servers[id]!!.copy(password = password) }
        override fun key(server: RemoteServer): ByteArray? = null
    }

    private class Trusting : RemoteFileSystem.Asker {
        override fun trust(ask: TrustAsk) = true
        override fun password(server: RemoteServer, wrong: Boolean): String? = null
        override fun question(server: RemoteServer, prompt: String, echo: Boolean): String? = null
    }

    @Before fun setUp() {
        root = Files.createTempDirectory("filex-net").toFile()
        shared = File(root, "shared").apply { mkdirs() }
        val cfg = ShareConfig(folder = shared.path, user = "me", password = "secret123", ftpPort = 0, sftpPort = 0)
        ftp = FtpShare(cfg) {}
        sftp = SftpShare(cfg, File(root, "hostkey")) {}
        servers["f"] = RemoteServer("f", "FTP box", RemoteProtocol.FTP, "127.0.0.1", ftp.port, user = "me", password = "secret123")
        servers["s"] = RemoteServer("s", "SFTP box", RemoteProtocol.SFTP, "127.0.0.1", sftp.port, user = "me", password = "secret123")
        remote = RemoteFileSystem(Saved(), Trusting())
        fs = RoutingFileSystem(LocalFileSystem(), LocalFileSystem(), ArchiveFileSystem { root }, rootEnabled = { false }, remote = { remote })
        ops = OperationManager(fs, scope) {}
    }

    @After fun tearDown() {
        runCatching { remote.disconnectAll() }
        runCatching { ftp.close() }
        runCatching { sftp.close() }
        scope.cancel()
        root.deleteRecursively()
    }

    /** Starts [block] and waits for its task to end; name clashes are answered with [choice]. */
    private fun run(choice: ConflictChoice? = null, block: () -> Long): TaskState = runBlocking {
        withTimeout(60_000) {
            val done = async { ops.finished.first() }
            val answering = choice?.let { c ->
                launch { ops.tasks.collect { l -> l.filter { it.status is TaskStatus.Conflict }.forEach { ops.answerConflict(it.id, c, true) } } }
            }
            kotlinx.coroutines.yield()
            block()
            done.await().also { answering?.cancel() }
        }
    }

    private fun bytes(n: Int) = ByteArray(n) { (it * 31 + 7).toByte() }

    @Test fun copyBothWaysOnEveryKindOfServer() {
        for (id in listOf("f", "s")) {
            val top = remote.open(id)
            assertEquals(RemotePaths.of(id, "/"), top)
            val local = File(root, "local-$id").apply { mkdirs() }
            File(local, "pack/sub").mkdirs()
            File(local, "pack/a.txt").apply { writeText("hello $id"); setLastModified(1_600_000_000_000) }
            File(local, "pack/sub/b.bin").writeBytes(bytes(300_000))
            fs.mkdirs("$top/up-$id")

            val up = run { ops.copy(listOf(File(local, "pack").path), "$top/up-$id") }
            assertEquals("upload on $id: ${up.errors}", TaskStatus.Done, up.status)
            assertTrue(up.errors.isEmpty())
            assertEquals("hello $id", File(shared, "up-$id/pack/a.txt").readText())
            assertEquals("the file keeps its date on $id", 1_600_000_000_000, File(shared, "up-$id/pack/a.txt").lastModified())
            assertArrayEquals(bytes(300_000), File(shared, "up-$id/pack/sub/b.bin").readBytes())

            val back = File(root, "back-$id").apply { mkdirs() }
            val down = run { ops.copy(listOf("$top/up-$id/pack"), back.path) }
            assertEquals("download on $id: ${down.errors}", TaskStatus.Done, down.status)
            assertArrayEquals(bytes(300_000), File(back, "pack/sub/b.bin").readBytes())
            assertEquals("hello $id", File(back, "pack/a.txt").readText())

            // Moving from the server to the phone: copied, then removed on the server.
            val moved = run { ops.move(listOf("$top/up-$id/pack/a.txt"), back.path) }
            assertEquals(TaskStatus.Done, moved.status)
            assertFalse(File(shared, "up-$id/pack/a.txt").exists())
            assertEquals("hello $id", File(back, "a.txt").readText())

            // Moving inside one server is a rename there.
            fs.mkdirs("$top/up-$id/other")
            val inside = run { ops.move(listOf("$top/up-$id/pack/sub"), "$top/up-$id/other") }
            assertEquals(TaskStatus.Done, inside.status)
            assertTrue(File(shared, "up-$id/other/sub/b.bin").isFile)
            assertFalse(File(shared, "up-$id/pack/sub").exists())
        }
    }

    @Test fun overwriteOnAServerSwapsInTheNewFileOnlyWhenComplete() {
        for (id in listOf("f", "s")) {
            val top = remote.open(id)
            File(shared, "o-$id").mkdirs()
            File(shared, "o-$id/note.txt").writeText("old")
            val local = File(root, "n-$id").apply { mkdirs() }
            File(local, "note.txt").writeText("new version")
            val t = run(ConflictChoice.OVERWRITE) { ops.copy(listOf(File(local, "note.txt").path), "$top/o-$id") }
            assertEquals("$id: ${t.errors}", TaskStatus.Done, t.status)
            assertEquals("new version", File(shared, "o-$id/note.txt").readText())
            // No temporary or set-aside copies are left next to it.
            assertEquals(listOf("note.txt"), File(shared, "o-$id").list()!!.toList())
        }
    }

    @Test fun readOnlyShareRefusesChangesAndNothingIsWritten() {
        val cfg = ShareConfig(folder = shared.path, user = "me", password = "secret123", readOnly = true, ftpPort = 0, sftpPort = 0)
        val roFtp = FtpShare(cfg) {}
        val roSftp = SftpShare(cfg, File(root, "hostkey")) {}
        try {
            servers["rf"] = RemoteServer("rf", "RO FTP", RemoteProtocol.FTP, "127.0.0.1", roFtp.port, user = "me", password = "secret123")
            servers["rs"] = RemoteServer("rs", "RO SFTP", RemoteProtocol.SFTP, "127.0.0.1", roSftp.port, user = "me", password = "secret123")
            File(shared, "keep.txt").writeText("keep")
            val local = File(root, "ro").apply { mkdirs() }
            File(local, "x.txt").writeText("x")
            for (id in listOf("rf", "rs")) {
                val top = remote.open(id)
                val t = run { ops.copy(listOf(File(local, "x.txt").path), top) }
                assertTrue("$id should report the refusal", t.status is TaskStatus.Failed || t.errors.isNotEmpty())
                assertFalse(File(shared, "x.txt").exists())
                try { fs.deleteSingle("$top/keep.txt") } catch (_: FsException) {}
                assertTrue(File(shared, "keep.txt").exists())
            }
        } finally {
            runCatching { roFtp.close() }
            runCatching { roSftp.close() }
        }
    }

    @Test fun disconnectedStaysDisconnectedUntilOpenedAgain() {
        File(shared, "a.txt").writeText("a")
        for (id in listOf("f", "s")) {
            val top = remote.open(id)
            assertEquals(listOf("a.txt"), fs.list(top).map { it.name })
            remote.leave(id)
            // A list being refreshed, or the next file of a copy, must not log in again behind the user's back.
            assertTrue(id, runCatching { fs.list(top) }.exceptionOrNull() is FsException)
            assertTrue(id, runCatching { fs.openRead("$top/a.txt").close() }.isFailure)
            assertFalse(id, id in remote.connected())
            assertEquals(listOf("a.txt"), fs.list(remote.open(id)).map { it.name })
        }
    }

    @Test fun aStoppedServerIsNoticed() {
        val tops = listOf("f", "s").associateWith { remote.open(it) }
        for ((id, top) in tops) { fs.list(top); assertFalse(id, remote.lost(id, closedToo = false)); assertTrue(id, id in remote.connected()) }
        ftp.close(); sftp.close()
        for ((id, top) in tops) {
            val end = System.currentTimeMillis() + 15_000
            var gone = false
            while (!gone && System.currentTimeMillis() < end) { gone = remote.lost(id, closedToo = false); if (!gone) Thread.sleep(100) }
            assertTrue(id, gone)
            assertTrue(id, runCatching { fs.list(top) }.exceptionOrNull() is FsException)
            // Said once: the pane shows the error then, it isn't read again and again.
            assertFalse(id, remote.lost(id, closedToo = false))
        }
    }

    @Test fun aPaneGoesBackToThisPhoneWhenItsServerIsLeft() {
        val here = File(root, "here").apply { mkdirs() }.path
        val pane = com.filex.app.ui.browser.PaneController(fs, scope, "/") {}
        pane.navigate(here)
        pane.navigate(RemotePaths.ROOT); pane.navigate(remote.open("s"))
        pane.leaveServer("f", "/")
        assertEquals(RemotePaths.of("s", "/"), pane.path)
        pane.leaveServer("s", "/")
        assertEquals(here, pane.path)
    }

    @Test fun theListOfServersIsNotAPlaceForFiles() {
        assertEquals(listOf("FTP box", "SFTP box"), fs.list(RemotePaths.ROOT).map { it.name })
        // Seeing a server in the list doesn't connect to it.
        assertNotNull(fs.stat(RemotePaths.of("s", "/")))
        assertTrue(remote.connected().isEmpty())
        try { fs.mkdirs(RemotePaths.ROOT + "/newthing"); throw AssertionError("made a folder in the list of servers") } catch (_: FsException) {}
        try { fs.deleteSingle(RemotePaths.of("f", "/")); throw AssertionError("deleted a server") } catch (_: FsException) {}
        try { fs.openWrite(RemotePaths.ROOT + "/x.txt").close(); throw AssertionError("wrote into the list of servers") } catch (_: FsException) {}
    }

    @Test fun addressesRoundTrip() {
        val s = RemoteServer("x", "", RemoteProtocol.SFTP, "nas.local", 2222, user = "me")
        val u = ServerUrl.parse(s.baseUrl())!!
        assertTrue(u.matches(s))
        RemotePaths.urls = mapOf("x" to s.baseUrl())
        val url = RemotePaths.url(RemotePaths.of("x", "/home/me/My Files/a+b.txt"))!!
        assertEquals("sftp://me@nas.local:2222/home/me/My%20Files/a%2Bb.txt", url)
        assertEquals("/home/me/My Files/a+b.txt", ServerUrl.parse(url)!!.path)
        assertEquals(RemoteProtocol.FTPS_IMPLICIT, ServerUrl.parse("ftps://h")!!.protocol)
        assertEquals(RemoteProtocol.FTPS, ServerUrl.parse("ftpes://h")!!.protocol)
    }
}

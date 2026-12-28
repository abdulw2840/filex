package com.filex.app

import com.filex.app.core.archive.ArchiveFileSystem
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileSystem
import com.filex.app.core.fs.FsException
import com.filex.app.core.fs.LocalFileSystem
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.RoutingFileSystem
import com.filex.app.core.net.ClientPool
import com.filex.app.core.net.FtpConnection
import com.filex.app.core.net.RemoteFileSystem
import com.filex.app.core.net.RemoteProtocol
import com.filex.app.core.net.RemoteServer
import com.filex.app.core.net.ServerUrl
import com.filex.app.core.net.SftpConnection
import com.filex.app.core.net.TrustAsk
import com.filex.app.core.net.share.FtpShare
import com.filex.app.core.net.share.LoginGuard
import com.filex.app.core.net.share.Roomy
import com.filex.app.core.net.share.SftpShare
import com.filex.app.core.net.share.ShareConfig
import com.filex.app.core.ops.ConflictChoice
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.ops.TaskState
import com.filex.app.core.ops.TaskStatus
import com.filex.app.core.ops.TreeMeasure
import com.filex.app.core.ops.TreeStats
import com.filex.app.core.rename.BatchRename
import com.filex.app.core.rename.RenameRule
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.apache.commons.net.ftp.FTPClient
import org.apache.sshd.client.SshClient
import org.apache.sshd.client.keyverifier.AcceptAllServerKeyVerifier
import org.apache.sshd.sftp.client.SftpClient
import org.apache.sshd.sftp.client.SftpClientFactory
import org.apache.sshd.sftp.common.SftpException
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.time.Duration
import java.util.Locale

/** What must hold when a connection, a source or a login goes wrong: nothing half-done passes for complete, nothing leaks. */
class RemoteSafetyTest {
    private lateinit var root: File
    private lateinit var shared: File
    private lateinit var ftp: FtpShare
    private lateinit var sftp: SftpShare
    private lateinit var remote: RemoteFileSystem
    private lateinit var fs: RoutingFileSystem
    private lateinit var ops: OperationManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val servers = LinkedHashMap<String, RemoteServer>()
    private val clients = ArrayList<AutoCloseable>()

    /** This phone's storage, where "bad.bin" stops being readable halfway and "slow.bin" takes its time. */
    private class Flaky(private val base: LocalFileSystem = LocalFileSystem()) : FileSystem by base {
        override fun openRead(path: String): InputStream {
            val real = base.openRead(path)
            return when (PathUtils.name(path)) {
                "bad.bin" -> object : FilterInputStream(real) {
                    private var left = 200_000
                    override fun read(b: ByteArray, off: Int, len: Int): Int {
                        if (left <= 0) throw IOException("the card was pulled out")
                        return super.read(b, off, minOf(len, left)).also { left -= it }
                    }
                }
                "slow.bin" -> object : FilterInputStream(real) {
                    override fun read(b: ByteArray, off: Int, len: Int): Int { Thread.sleep(15); return super.read(b, off, minOf(len, 32 * 1024)) }
                }
                else -> real
            }
        }
    }

    @Before fun setUp() {
        root = Files.createTempDirectory("filex-safe").toFile().canonicalFile
        shared = File(root, "shared").apply { mkdirs() }
        val cfg = config()
        ftp = FtpShare(cfg) {}
        sftp = SftpShare(cfg, File(root, "hostkey")) {}
        servers["f"] = RemoteServer("f", "FTP box", RemoteProtocol.FTP, "127.0.0.1", ftp.port, user = "me", password = "secret123")
        servers["s"] = RemoteServer("s", "SFTP box", RemoteProtocol.SFTP, "127.0.0.1", sftp.port, user = "me", password = "secret123")
        remote = RemoteFileSystem(object : RemoteFileSystem.Directory {
            override fun all() = servers.values.toList()
            override fun get(id: String) = servers[id]
            override fun trust(id: String, fingerprint: String) { servers[id] = servers[id]!!.copy(trusted = fingerprint) }
            override fun savePassword(id: String, password: String) {}
            override fun key(server: RemoteServer): ByteArray? = null
        }, object : RemoteFileSystem.Asker {
            override fun trust(ask: TrustAsk) = true
            override fun password(server: RemoteServer, wrong: Boolean): String? = null
            override fun question(server: RemoteServer, prompt: String, echo: Boolean): String? = null
        })
        fs = RoutingFileSystem(Flaky(), LocalFileSystem(), ArchiveFileSystem { root }, rootEnabled = { false }, remote = { remote })
        ops = OperationManager(fs, scope) {}
    }

    private fun config() = ShareConfig(folder = shared.path, user = "me", password = "secret123", ftpPort = 0, sftpPort = 0)

    @After fun tearDown() {
        clients.asReversed().forEach { runCatching { it.close() } }
        runCatching { remote.disconnectAll() }
        runCatching { ftp.close() }
        runCatching { sftp.close() }
        scope.cancel()
        root.deleteRecursively()
    }

    private fun end(id: Long): TaskState = runBlocking { withTimeout(60_000) { ops.awaitEnd(id)!! } }

    private fun bytes(n: Int) = ByteArray(n) { (it * 31 + 7).toByte() }

    private fun ftpClient(port: Int = ftp.port): FTPClient {
        val c = FTPClient()
        c.connect("127.0.0.1", port)
        clients += AutoCloseable { c.disconnect() }
        return c
    }

    private fun sftpClient(port: Int = sftp.port): SftpClient {
        val ssh = SshClient.setUpDefaultClient().apply { serverKeyVerifier = AcceptAllServerKeyVerifier.INSTANCE; start() }
        clients += AutoCloseable { ssh.stop() }
        val s = ssh.connect("me", "127.0.0.1", port).verify(Duration.ofSeconds(10)).session
        s.addPasswordIdentity("secret123")
        s.auth().verify(Duration.ofSeconds(10))
        return SftpClientFactory.instance().createSftpClient(s)
    }

    // ------------------------------------------------------------------------------------------ uploads

    @Test fun anUploadWhoseSourceFailsLeavesNothingBehind() {
        val local = File(root, "local").apply { mkdirs() }
        File(local, "bad.bin").writeBytes(bytes(900_000))
        File(local, "good.bin").writeBytes(bytes(300_000))
        for (id in listOf("f", "s")) {
            val top = remote.open(id)
            fs.mkdirs("$top/in-$id")
            val t = end(ops.copy(listOf(File(local, "bad.bin").path, File(local, "good.bin").path), "$top/in-$id"))
            assertTrue("$id says that a file failed: ${t.status}", t.errors.isNotEmpty() || t.status is TaskStatus.Failed)
            assertFalse("$id: half a file under the real name", File(shared, "in-$id/bad.bin").exists())
            // The connection it broke on is replaced: the files after it still arrive whole.
            assertArrayEquals(id, bytes(300_000), File(shared, "in-$id/good.bin").readBytes())
            assertEquals(id, listOf("good.bin"), File(shared, "in-$id").list()!!.toList())
        }
    }

    @Test fun aFailedOverwriteKeepsTheOldFile() {
        val local = File(root, "local").apply { mkdirs() }
        File(local, "bad.bin").writeBytes(bytes(900_000))
        for (id in listOf("f", "s")) {
            val top = remote.open(id)
            File(shared, "o-$id").mkdirs()
            File(shared, "o-$id/bad.bin").writeText("the old one")
            val t = runBlocking {
                withTimeout(60_000) {
                    val answers = launch { ops.tasks.collect { l -> l.filter { it.status is TaskStatus.Conflict }.forEach { ops.answerConflict(it.id, ConflictChoice.OVERWRITE, true) } } }
                    ops.awaitEnd(ops.copy(listOf(File(local, "bad.bin").path), "$top/o-$id"))!!.also { answers.cancel() }
                }
            }
            assertTrue(id, t.errors.isNotEmpty() || t.status is TaskStatus.Failed)
            assertEquals(id, "the old one", File(shared, "o-$id/bad.bin").readText())
            assertEquals(id, listOf("bad.bin"), File(shared, "o-$id").list()!!.toList())
        }
    }

    @Test fun aCancelledUploadLeavesNothingBehindAndTheServerUsable() {
        val local = File(root, "local").apply { mkdirs() }
        File(local, "slow.bin").writeBytes(bytes(20_000_000))
        File(local, "next.txt").writeText("next")
        for (id in listOf("f", "s")) {
            val top = remote.open(id)
            fs.mkdirs("$top/c-$id")
            val task = ops.copy(listOf(File(local, "slow.bin").path), "$top/c-$id")
            runBlocking { withTimeout(30_000) { ops.tasks.first { l -> l.any { it.id == task && it.doneBytes > 200_000 } } } }
            ops.cancel(task)
            assertEquals(id, TaskStatus.Cancelled, end(task).status)
            assertEquals(id, emptyList<String>(), File(shared, "c-$id").list()!!.toList())
            val t = end(ops.copy(listOf(File(local, "next.txt").path), "$top/c-$id"))
            assertEquals("$id: ${t.errors}", TaskStatus.Done, t.status)
            assertEquals(id, "next", File(shared, "c-$id/next.txt").readText())
        }
    }

    @Test fun aNewFileNeverEmptiesOneThatIsThere() {
        for (id in listOf("f", "s")) {
            val top = remote.open(id)
            File(shared, "e.txt").writeText("full")
            assertTrue(id, runCatching { fs.createFile("$top/e.txt") }.exceptionOrNull() is FsException)
            assertEquals(id, "full", File(shared, "e.txt").readText())
            fs.createFile("$top/new-$id.txt")
            assertEquals(id, 0L, File(shared, "new-$id.txt").also { assertTrue(it.isFile) }.length())
        }
    }

    @Test fun anOverwrittenScriptStaysRunnable() {
        val top = remote.open("s")
        val there = File(shared, "run.sh").apply { writeText("old") }
        Files.setPosixFilePermissions(there.toPath(), PosixFilePermissions.fromString("rwxr-x---"))
        val local = File(root, "local").apply { mkdirs() }
        File(local, "run.sh").writeText("new")
        runBlocking {
            withTimeout(60_000) {
                val answers = launch { ops.tasks.collect { l -> l.filter { it.status is TaskStatus.Conflict }.forEach { ops.answerConflict(it.id, ConflictChoice.OVERWRITE, true) } } }
                ops.awaitEnd(ops.copy(listOf(File(local, "run.sh").path), top))
                answers.cancel()
            }
        }
        assertEquals("new", there.readText())
        assertEquals("rwxr-x---", PosixFilePermissions.toString(Files.getPosixFilePermissions(there.toPath())))
    }

    // ------------------------------------------------------------------------------------------ the sharing side

    @Test fun continuingAnUploadOnlyWorksUpToWhereTheFileEnds() {
        val f = File(shared, "a.txt").apply { writeText("fine") }
        val c = ftpClient()
        assertTrue(c.login("me", "secret123")); c.enterLocalPassiveMode(); c.setFileType(FTPClient.BINARY_FILE_TYPE)
        c.restartOffset = 4
        assertTrue(c.storeFile("/a.txt", ByteArrayInputStream("!!".toByteArray())))
        assertEquals("fine!!", f.readText())
        c.restartOffset = 50_000_000_000
        assertFalse(runCatching { c.storeFile("/a.txt", ByteArrayInputStream("x".toByteArray())) }.getOrDefault(false))
        assertEquals("fine!!", f.readText())
    }

    @Test fun sharingStopsBeforeTheStorageIsFull() {
        val mb = 1024 * 1024
        val written = ByteArrayOutputStream()
        val out = Roomy.stream(written) { 100L * mb - written.size() }
        assertTrue(runCatching { repeat(99) { out.write(ByteArray(mb)) } }.exceptionOrNull() is IOException)
        assertTrue("room is left for the phone", 100L * mb - written.size() >= 40L * mb)
        val f = File(root, "grow")
        FileChannel.open(f.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { ch ->
            val room = Roomy.Channel(ch) { 100L * mb }
            assertEquals(3, room.write(ByteBuffer.wrap("abc".toByteArray())))
            // One byte far behind the end would make a file of that size on an SD card.
            room.position(5_000L * mb)
            assertTrue(runCatching { room.write(ByteBuffer.wrap(byteArrayOf(1))) }.exceptionOrNull() is IOException)
        }
        assertEquals(3L, f.length())
        // In small steps it's the same: holes take no room now, but do when they're filled.
        val holes = File(root, "holes")
        FileChannel.open(holes.toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { ch ->
            val room = Roomy.Channel(ch) { 100L * mb }
            assertTrue(runCatching { for (i in 1..20) { room.position(i * 10L * mb); room.write(ByteBuffer.wrap(byteArrayOf(1))) } }.exceptionOrNull() is IOException)
        }
        assertTrue(holes.length() < 100L * mb)
        // Nothing known about the free space: not in the way.
        Roomy.need(Long.MAX_VALUE / 2) { 0L }
    }

    @Test fun hiddenPlacesDontSayWhatIsInThem() {
        File(shared, ".filex_vault").mkdirs(); File(shared, ".filex_vault/vault.key").writeText("KEY")
        val c = sftpClient()
        assertEquals(3, c.version)
        fun answer(block: () -> Any?) = runCatching { block() }.fold({ "ok" }, { (it as? SftpException)?.status?.toString() ?: it.javaClass.name })
        for (what in listOf<(String) -> Any?>({ p -> c.stat(p) }, { p -> c.lstat(p) }, { p -> c.canonicalPath(p) }, { p -> c.read(p).use { it.read() } }, { p -> c.readDir(p).toList() })) {
            assertEquals(answer { what("/.filex_vault/nothing") }, answer { what("/.filex_vault/vault.key") })
        }
    }

    @Test fun aFolderHoldingAHiddenPlaceCantBeCarriedOff() {
        File(shared, "box/.FileX_Vault").mkdirs(); File(shared, "box/.FileX_Vault/k").writeText("KEY")
        val c = ftpClient()
        assertTrue(c.login("me", "secret123"))
        assertFalse(c.rename("/box", "/mine"))
        assertTrue(runCatching { sftpClient().rename("/box", "/mine") }.isFailure)
        assertEquals("KEY", File(shared, "box/.FileX_Vault/k").readText())
    }

    @Test fun guessingOnFtpLocksSftpToo() {
        val guard = LoginGuard()
        val f = FtpShare(config(), guard) {}
        val s = SftpShare(config(), File(root, "hostkey"), guard) {}
        try {
            sftpClient(s.port)
            repeat(5) { val c = ftpClient(f.port); assertFalse(c.login("me", "guess$it")); c.disconnect() }
            assertFalse("even the right password waits now", ftpClient(f.port).login("me", "secret123"))
            assertTrue(runCatching { sftpClient(s.port) }.isFailure)
        } finally { f.close(); s.close() }
    }

    @Test fun thisPhonesKeyIsNeverSwappedQuietly() {
        val f = File(root, "id")
        val first = SftpShare.hostKey(f).public
        assertEquals(first, SftpShare.hostKey(f).public)
        // There but not readable right now: an error, not a new identity.
        val dir = File(root, "id2").apply { mkdirs() }
        assertTrue(runCatching { SftpShare.hostKey(dir) }.exceptionOrNull() is IOException)
        assertTrue(dir.isDirectory)
        f.writeText("garbage")
        assertNotEquals(first, SftpShare.hostKey(f).public)
        assertEquals("garbage", File(root, "id.damaged").readText())
    }

    // ------------------------------------------------------------------------------------------ the client side

    @Test fun onlyThePasswordQuestionGetsThePassword() {
        for (p in listOf("Password: ", "password:", "me@nas's password: ", "Password for me@nas:", "(me@nas) Password:", "Enter your password:")) assertTrue(p, SftpConnection.asksForPassword(p))
        for (p in listOf("Verification code: ", "One-time password: ", "One-time password (OATH) for `me': ", "Password token: ", "New password: ", "Passcode or option (1-3): ", "")) assertFalse(p, SftpConnection.asksForPassword(p))
    }

    @Test fun timesAreSentInPlainDigits() {
        val before = Locale.getDefault()
        try {
            for (l in listOf("ar-EG-u-nu-arab", "fa-IR-u-nu-arabext", "th-TH-u-ca-buddhist", "en-US")) {
                Locale.setDefault(Locale.forLanguageTag(l))
                assertEquals(l, "20260102030405", FtpConnection.formatTime(1_767_323_045_000))
            }
        } finally { Locale.setDefault(before) }
    }

    @Test fun onlyIdleConnectionsSayGoodbye() {
        val gone = LinkedHashMap<Int, Boolean>()
        var n = 0
        val pool = ClientPool(3, open = { ++n }, healthy = { _, _ -> true }, dispose = { c, politely -> gone[c] = politely }, intact = { it != 3 })
        val a = pool.borrow(); val b = pool.borrow(); val broken = pool.borrow()
        pool.giveBack(broken, true)
        assertEquals("one that turned out broken is cut off", mapOf(broken to false), gone.toMap())
        pool.giveBack(a, true)
        pool.close()
        assertEquals(mapOf(broken to false, a to true, b to false), gone.toMap())
        pool.giveBack(b, true)
    }

    @Test fun aServerThatWentAwayIsSaidNotHidden() {
        File(shared, "d").mkdirs(); File(shared, "d/a.txt").writeText("12345")
        val top = remote.open("f")
        val item = FileItem("$top/d", "d", true, 0, 0)
        var last = TreeStats()
        runBlocking { TreeMeasure.measure(fs, listOf(item)) { last = it } }
        assertEquals(TreeStats(files = 1, folders = 1, bytes = 5), last)
        val rule = RenameRule(prefix = "x-")
        assertNull(BatchRename.apply(listOf("$top/d/a.txt"), rule, BatchRename.Snapshot(listOf("$top/d/a.txt"), null, fs)).single().error)
        remote.leave("f")
        runBlocking { TreeMeasure.measure(fs, listOf(item)) { last = it } }
        assertEquals(1, last.unread)
        val r = BatchRename.apply(listOf("$top/d/a.txt"), rule, BatchRename.Snapshot(listOf("$top/d/a.txt"), null, fs)).single()
        assertTrue("a name clash couldn't be seen: ${r.error}", r.error!!.startsWith("Couldn't read the folder"))
    }

    @Test fun addressesSayWhereTheyGo() {
        fun path(u: String) = ServerUrl.parse(u)?.path
        assertEquals("/a#name=x/b", path("sftp://me@h/a#name=x/b"))
        assertEquals("p#key=1", ServerUrl.parse("sftp://me:p#key=1@h/x")!!.password)
        assertEquals("/b", path("sftp://h/a/%2e%2e/b"))
        assertEquals("/b", path("sftp://h/a/../../b"))
        for (bad in listOf("sftp://[::1]2222/", "sftp://[nas]/", "sftp://h:99999/", "sftp://h:+22/", "sftp://h:2 2/", "ftp://ho st/", "ftp://", "sftp://h\\evil.com/")) assertNull(bad, ServerUrl.parse(bad))
        assertEquals(2222, ServerUrl.parse("sftp://[fd00::1]:2222/")!!.port)
        // The part before the last "@" is the login; the place it goes to is what's after it.
        assertEquals("evil.com", ServerUrl.parse("sftp://mybank.com@evil.com/")!!.host)
        val u = ServerUrl(RemoteProtocol.SFTP, "h", 22, "me", "", "home/me")
        assertEquals("sftp://me@h:22/home/me", u.toLink())
    }
}

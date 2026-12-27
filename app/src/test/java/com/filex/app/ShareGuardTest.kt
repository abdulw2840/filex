package com.filex.app

import com.filex.app.core.fs.PrivatePlaces
import com.filex.app.core.net.ClientPool
import com.filex.app.core.net.RemoteFileSystem
import com.filex.app.core.net.RemoteProtocol
import com.filex.app.core.net.RemoteServer
import com.filex.app.core.net.ServerUrl
import com.filex.app.core.net.TrustAsk
import com.filex.app.core.net.share.FtpShare
import com.filex.app.core.net.share.ShareConfig
import com.filex.app.core.net.share.SftpShare
import org.apache.commons.net.ftp.FTPClient
import org.apache.sshd.client.SshClient
import org.apache.sshd.client.keyverifier.AcceptAllServerKeyVerifier
import org.apache.sshd.client.session.ClientSession
import org.apache.sshd.sftp.client.SftpClient
import org.apache.sshd.sftp.client.SftpClientFactory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import java.time.Duration

/** A hostile device on "Share this phone": every way out of the shared folder, or into filex's own places, must fail. */
class ShareGuardTest {
    private lateinit var base: File
    private lateinit var share: File
    private lateinit var secret: File
    private lateinit var ftp: FtpShare
    private lateinit var sftp: SftpShare
    private val clients = ArrayList<AutoCloseable>()

    @Before fun setUp() {
        base = Files.createTempDirectory("filex-guard").toFile().canonicalFile
        share = File(base, "share").apply { mkdirs() }
        File(share, "ok").mkdirs()
        File(share, "ok/a.txt").writeText("fine")
        File(share, ".filex_vault").mkdirs(); File(share, ".filex_vault/vault.key").writeText("KEY")
        File(share, ".filex_trash").mkdirs(); File(share, ".filex_trash/old").writeText("OLD")
        File(share, "Android/data/com.filex.app").mkdirs(); File(share, "Android/data/com.filex.app/x").writeText("X")
        File(share, "Android/data/com.other").mkdirs()
        secret = File(base, "secret").apply { mkdirs() }
        File(secret, "s.txt").writeText("SECRET")
        link("out", secret)
        link("dangling", File(base, "made-by-attacker.txt"))
        link("toVault", File(share, ".filex_vault"))
        start(readOnly = false)
    }

    private fun link(name: String, to: File) { Files.createSymbolicLink(File(share, name).toPath(), to.toPath()) }

    private fun start(readOnly: Boolean, guests: Boolean = false) {
        val cfg = ShareConfig(folder = share.path, user = "me", password = "secret123", ftpPort = 0, sftpPort = 0, readOnly = readOnly, anonymous = guests)
        ftp = FtpShare(cfg) {}
        sftp = SftpShare(cfg, File(base, "hostkey")) {}
    }

    private fun stop() { runCatching { ftp.close() }; runCatching { sftp.close() } }

    @After fun tearDown() {
        clients.asReversed().forEach { runCatching { it.close() } }
        stop()
        base.deleteRecursively()
    }

    private fun ftpClient(user: String = "me", pass: String = "secret123"): FTPClient {
        val c = FTPClient()
        c.connect("127.0.0.1", ftp.port)
        assertTrue(c.login(user, pass))
        c.enterLocalPassiveMode()
        clients += AutoCloseable { c.disconnect() }
        return c
    }

    private fun sftpClient(): SftpClient {
        val ssh = SshClient.setUpDefaultClient().apply { serverKeyVerifier = AcceptAllServerKeyVerifier.INSTANCE; start() }
        clients += AutoCloseable { ssh.stop() }
        val s: ClientSession = ssh.connect("me", "127.0.0.1", sftp.port).verify(Duration.ofSeconds(10)).session
        s.addPasswordIdentity("secret123")
        s.auth().verify(Duration.ofSeconds(10))
        return SftpClientFactory.instance().createSftpClient(s)
    }

    private fun refused(what: String, block: () -> Unit) {
        val r = runCatching(block)
        assertTrue("$what should be refused", r.isFailure)
    }

    private fun SftpClient.text(path: String) = read(path).use { String(it.readBytes()) }

    @Test fun sftpServesNormalFiles() {
        val c = sftpClient()
        assertEquals("fine", c.text("/ok/a.txt"))
        assertEquals("fine", c.text("/ok/../ok/a.txt"))
        c.write("/ok/new.txt").use { it.write("hi".toByteArray()) }
        assertEquals("hi", File(share, "ok/new.txt").readText())
        c.mkdir("/ok/dir"); c.rename("/ok/new.txt", "/ok/dir/n.txt"); c.remove("/ok/dir/n.txt"); c.rmdir("/ok/dir")
        assertFalse(File(share, "ok/dir").exists())
    }

    @Test fun sftpCannotLeaveTheFolder() {
        val c = sftpClient()
        // The way back out of a link must be judged by name, not by where the link leads.
        for (p in listOf("/out/s.txt", "/out/../secret/s.txt", "/out/../../secret/s.txt", "/../secret/s.txt", "/toVault/vault.key", "/ok/../toVault/vault.key")) {
            refused("reading $p") { c.text(p) }
            refused("writing $p") { c.write(p).use { it.write(1) } }
            refused("stat $p") { c.stat(p) }
        }
        refused("writing through a dangling link") { c.write("/dangling").use { it.write(1) } }
        assertFalse(File(base, "made-by-attacker.txt").exists())
        assertEquals("SECRET", File(secret, "s.txt").readText())
    }

    @Test fun sftpCannotReachFilexsPlaces() {
        val c = sftpClient()
        val names = c.readDir("/").map { it.filename }
        assertTrue("ok" in names)
        for (hidden in listOf(".filex_vault", ".filex_trash", "out", "toVault", "dangling")) assertFalse("$hidden is listed", hidden in names)
        assertFalse(c.readDir("/Android/data").any { it.filename == "com.filex.app" })
        assertTrue(c.readDir("/Android/data").any { it.filename == "com.other" })
        for (p in listOf("/.filex_vault/vault.key", "/.FILEX_VAULT/vault.key", "/.filex_trash/old", "/Android/data/com.filex.app/x", "/android/DATA/com.filex.app/x")) {
            refused("reading $p") { c.text(p) }
            refused("creating beside $p") { c.write("$p.new").use { it.write(1) } }
        }
        refused("listing the vault") { c.readDir("/.filex_vault").toList() }
        refused("deleting the vault key") { c.remove("/.filex_vault/vault.key") }
        refused("renaming the vault") { c.rename("/.filex_vault", "/v") }
        refused("renaming the folder it's in") { c.rename("/Android", "/A") }
        refused("renaming the folder it's in") { c.rename("/Android/data", "/d") }
        refused("a symbolic link to the vault") { c.symLink("/l", "/.filex_vault") }
        refused("a symbolic link out") { c.symLink("/l", secret.path) }
        refused("a hard link to the vault key") { c.link("/l", "/.filex_vault/vault.key", false) }
        assertEquals("KEY", File(share, ".filex_vault/vault.key").readText())
        assertTrue(File(share, "Android/data/com.filex.app/x").exists())
        assertFalse(File(share, "l").exists())
    }

    @Test fun ftpServesNormalFiles() {
        val c = ftpClient()
        assertTrue(c.storeFile("/ok/new.txt", ByteArrayInputStream("hi".toByteArray())))
        assertEquals("hi", File(share, "ok/new.txt").readText())
        assertTrue(c.listFiles("/ok").any { it.name == "new.txt" })
        assertTrue(c.changeWorkingDirectory("/ok"))
        // Names a command line would trip over.
        for (n in listOf("-dash.txt", "two  spaces.txt", "- x")) {
            assertTrue(n, c.storeFile(n, ByteArrayInputStream("1".toByteArray())))
            assertTrue(n, c.deleteFile(n))
        }
        assertTrue(c.rename("/ok/new.txt", "/ok/n2.txt"))
        assertTrue(c.deleteFile("/ok/n2.txt"))
    }

    @Test fun ftpCannotLeaveTheFolderOrReachFilexsPlaces() {
        val c = ftpClient()
        val root = c.listFiles("/").map { it.name } + c.mlistDir("/").map { it.name } + c.listNames("/").map { it.substringAfterLast('/') }
        assertTrue("ok" in root)
        for (hidden in listOf(".filex_vault", ".filex_trash", "out", "toVault", "dangling")) assertFalse("$hidden is listed", hidden in root)
        for (p in listOf("/out/s.txt", "/toVault/vault.key", "/.filex_vault/vault.key", "/.Filex_Vault/vault.key", "/.filex_trash/old", "/Android/data/com.filex.app/x", "/ANDROID/data/com.filex.app/x")) {
            assertNull(p, c.retrieveFileStream(p))
            assertFalse(p, c.deleteFile(p))
            assertFalse(p, c.storeFile("$p.new", ByteArrayInputStream(byteArrayOf(1))))
            assertFalse(p, c.rename(p, "/ok/stolen"))
            // Checksums and sizes say something about a file too.
            for (cmd in listOf("MD5", "MMD5", "SIZE", "MDTM", "MLST")) assertFalse("$cmd $p", c.sendCommand(cmd, p) in 200..299)
        }
        assertFalse(c.storeFile("/dangling", ByteArrayInputStream(byteArrayOf(1))))
        assertFalse(File(base, "made-by-attacker.txt").exists())
        assertFalse(c.changeWorkingDirectory("/out"))
        assertFalse(c.changeWorkingDirectory("/.filex_vault"))
        assertFalse(c.rename("/Android", "/A"))
        assertFalse(c.rename("/.filex_vault", "/v"))
        assertFalse(c.removeDirectory("/.filex_trash"))
        assertEquals("KEY", File(share, ".filex_vault/vault.key").readText())
        assertTrue(File(share, "Android/data/com.filex.app/x").exists())
        assertTrue("a normal command still works after all that", c.listFiles("/ok").isNotEmpty())
    }

    @Test fun guestsAndReadOnlyChangeNothing() {
        stop(); start(readOnly = true, guests = true)
        val g = ftpClient("anonymous", "x@y")
        assertTrue(g.listFiles("/ok").any { it.name == "a.txt" })
        assertFalse(g.deleteFile("/ok/a.txt"))
        assertFalse(g.storeFile("/ok/b.txt", ByteArrayInputStream(byteArrayOf(1))))
        assertFalse(g.makeDirectory("/ok/d"))
        assertFalse(g.rename("/ok/a.txt", "/ok/c.txt"))
        g.sendCommand("MFMT", "20200101000000 /ok/a.txt")
        assertFalse("MFMT", File(share, "ok/a.txt").lastModified() < 1_600_000_000_000)
        val c = sftpClient()
        assertEquals("fine", c.text("/ok/a.txt"))
        refused("write") { c.write("/ok/b.txt").use { it.write(1) } }
        refused("append") { c.write("/ok/a.txt", listOf(SftpClient.OpenMode.Append, SftpClient.OpenMode.Write)).use { it.write(1) } }
        refused("delete") { c.remove("/ok/a.txt") }
        refused("rename") { c.rename("/ok/a.txt", "/ok/c.txt") }
        refused("mkdir") { c.mkdir("/ok/d") }
        refused("times") { c.setStat("/ok/a.txt", SftpClient.Attributes().modifyTime(1000).accessTime(1000)) }
        refused("permissions") { c.setStat("/ok/a.txt", SftpClient.Attributes().perms(511)) }
        assertFalse("times", File(share, "ok/a.txt").lastModified() < 1_600_000_000_000)
        assertEquals("fine", File(share, "ok/a.txt").readText())
    }

    @Test fun otherSpellingsOfTheSameName() {
        for (n in listOf(".filex_vault", ".FILEX_VAULT", ".ﬁlex_vault", ".filex_vault.", ".fi\u200Blex_vault", ".filex_va\u00ADult", ".ｆilex_vault", ".filex_vau\uFE0Flt")) {
            assertTrue(n, PrivatePlaces.isPrivate("/storage/emulated/0/$n/x"))
        }
        assertTrue(PrivatePlaces.isPrivate("/storage/emulated/0/ANDROID/Data/com.filex.app"))
        assertTrue(PrivatePlaces.isPrivate("/storage/emulated/0/And\u200Broid/obb/com.filex.app/a"))
        for (n in listOf("/storage/emulated/0/Android/data/com.filex.app.backup/x", "/storage/emulated/0/filex_vault", "/storage/emulated/0/my .filex_vault notes.txt", "/a/data/com.filex.app/x", "/")) {
            assertFalse(n, PrivatePlaces.isPrivate(n))
        }
    }

    @Test fun addressesCannotCarryExtraCommands() {
        assertNull(ServerUrl.parse("ftp://me%0d%0aDELE%20x:pw@host/"))
        assertNull(ServerUrl.parse("ftp://me:p%0aw@host/"))
        assertNull(ServerUrl.parse("ftp://me:pw@host/a%00b"))
        assertNotNull(ServerUrl.parse("ftp://me:p%20w@host/a"))
        assertFalse("secret" in ServerUrl.parse("ftp://me:secret@host/")!!.toString())
        assertFalse("secret" in RemoteServer("a", "", RemoteProtocol.FTP, "h", 21, password = "secret").toString())
    }

    @Test fun closingThePoolHangsUpRunningTransfers() {
        val gone = ArrayList<Int>()
        var n = 0
        val pool = ClientPool(2, open = { ++n }, healthy = { _, _ -> true }, dispose = { c, _ -> gone += c })
        pool.adopt(100)
        assertFalse("the first login isn't in use", pool.busy)
        val a = pool.borrow(); val b = pool.borrow()
        assertEquals(setOf(100, 1), setOf(a, b))
        assertTrue(pool.busy)
        pool.close()
        assertEquals(setOf(100, 1), gone.toSet())
        assertTrue(runCatching { pool.borrow() }.isFailure)
        pool.giveBack(a, true); pool.giveBack(b, true)
        assertFalse(pool.busy)
    }

    /** A server removed while filex is still logging in must not come back, nor save anything. */
    @Test fun aLoginForARemovedServerIsDropped() {
        val saved = HashMap<String, RemoteServer>()
        saved["s"] = RemoteServer("s", "box", RemoteProtocol.SFTP, "127.0.0.1", sftp.port, user = "me", password = "secret123")
        var trusted = 0
        lateinit var fs: RemoteFileSystem
        fs = RemoteFileSystem(object : RemoteFileSystem.Directory {
            override fun all() = saved.values.toList()
            override fun get(id: String) = saved[id]
            override fun trust(id: String, fingerprint: String) { trusted++ }
            override fun savePassword(id: String, password: String) { trusted++ }
            override fun key(server: RemoteServer): ByteArray? = null
        }, object : RemoteFileSystem.Asker {
            // Removed while the question is on screen, then answered "yes".
            override fun trust(ask: TrustAsk): Boolean { saved.clear(); fs.disconnect("s"); return true }
            override fun password(server: RemoteServer, wrong: Boolean): String? = null
            override fun question(server: RemoteServer, prompt: String, echo: Boolean): String? = null
        })
        assertTrue(runCatching { fs.open("s") }.isFailure)
        assertEquals(0, trusted)
        assertTrue(fs.connected().isEmpty())
    }
}

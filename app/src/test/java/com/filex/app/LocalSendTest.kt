package com.filex.app

import com.filex.app.core.localsend.BadRequest
import com.filex.app.core.localsend.HttpRequest
import com.filex.app.core.localsend.Offer
import com.filex.app.core.localsend.OfferFile
import com.filex.app.core.localsend.Peer
import com.filex.app.core.localsend.PeerBook
import com.filex.app.core.localsend.ReplyGate
import com.filex.app.core.localsend.sameNetwork
import com.filex.app.core.net.share.LoginGuard
import com.filex.app.util.PlainText
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** What another device on the network can send to LocalSend: framing, made-up devices, floods and PIN guessing. */
class LocalSendTest {
    private fun request(text: String) = HttpRequest.read(text.toByteArray(Charsets.ISO_8859_1).inputStream())!!
    private fun post(headers: String, body: String) = request("POST /x HTTP/1.1\r\n$headers\r\n\r\n$body")
    private fun chunked(body: String) = post("Transfer-Encoding: chunked", body)
    private inline fun <reified T : Throwable> fails(what: String, block: () -> Unit) {
        try { block() } catch (e: Throwable) { assertTrue("$what: ${e.javaClass.name}: ${e.message}", e is T); return }
        throw AssertionError("$what should have failed")
    }

    // ---------------------------------------------------------------- framing

    @Test fun readsARequest() {
        val r = request("POST /api/upload?sessionId=a%20b&token=c%2Bd HTTP/1.1\r\nHost: x\r\nContent-Length: 5\r\n\r\nhello, and more")
        assertEquals("POST", r.method)
        assertEquals("/api/upload", r.path)
        assertEquals(mapOf("sessionId" to "a b", "token" to "c+d"), r.query)
        assertEquals(5L, r.length)
        assertEquals("hello", r.text())
        assertNull(HttpRequest.read(ByteArray(0).inputStream()))
    }

    @Test fun readsPieces() {
        assertEquals("hello world", chunked("5\r\nhello\r\n6;x=y\r\n world\r\n0\r\n\r\n").text())
        assertEquals("0123456789", chunked("A\r\n0123456789\r\n0\r\nSome: trailer\r\n\r\n").text())
        val bytes = ByteArray(300_000) { (it * 7).toByte() }
        val sb = StringBuilder()
        for (from in bytes.indices step 65_536) {
            val part = bytes.copyOfRange(from, minOf(bytes.size, from + 65_536))
            sb.append(part.size.toString(16)).append("\r\n").append(String(part, Charsets.ISO_8859_1)).append("\r\n")
        }
        assertArrayEquals(bytes, chunked("${sb}0\r\n\r\n").stream().readBytes())
    }

    /** A connection that drops is never a complete file. */
    @Test fun aCutOffBodyIsAnError() {
        for (cut in listOf("", "5", "5\r\n", "5\r\nhel", "5\r\nhello", "5\r\nhello\r\n", "5\r\nhello\r\n0\r\n"))
            fails<IOException>("cut after '$cut'") { chunked(cut).stream().readBytes() }
        fails<IOException>("short body") { post("Content-Length: 10", "hello").text() }
        fails<IOException>("cut in the headers") { request("POST /x HTTP/1.1\r\nHost: x\r\n") }
    }

    @Test fun nonsenseLengthsAreRefused() {
        for (n in listOf("-5", "-1", "+5", "0x5", "", " ", "zz", "FFFFFFFFFFFFFFFF", "7fffffffffffffff"))
            fails<BadRequest>("chunk '$n'") { chunked("$n\r\nhello\r\n0\r\n\r\n").stream().readBytes() }
        for (n in listOf("-1", "-2147483648", "+5", "5 5", "abc", "99999999999999999999"))
            fails<BadRequest>("length '$n'") { post("Content-Length: $n", "hello").text() }
        // Used to overflow to "no body at all".
        fails<BadRequest>("4 GB") { post("Content-Length: 4294967296", "hello").text() }
        fails<BadRequest>("data without its end") { chunked("5\r\nhelloXX\r\n0\r\n\r\n").stream().readBytes() }
    }

    @Test fun nothingIsReadWithoutEnd() {
        fails<BadRequest>("long line") { request("GET /" + "a".repeat(10_000)) }
        fails<BadRequest>("many headers") { request("GET / HTTP/1.1\r\n" + "A: b\r\n".repeat(200) + "\r\n") }
        fails<BadRequest>("endless trailers") { chunked("0\r\n" + "A: b\r\n".repeat(200) + "\r\n").text() }
        fails<BadRequest>("big body") { chunked("400\r\n${"x".repeat(1024)}\r\n".repeat(100) + "0\r\n\r\n").text(max = 10_000) }
        // One byte every 20 ms never times out by itself, only altogether.
        val drip = object : InputStream() {
            override fun read(): Int { Thread.sleep(20); return 'a'.code }
        }
        val start = System.nanoTime()
        fails<BadRequest>("slow caller") { HttpRequest.read(drip, within = 300) }
        assertTrue((System.nanoTime() - start) / 1_000_000 < 5_000)
    }

    @Test fun anOfferNeedsFiles() {
        val me = Peer("10.0.0.2", 53317, true, "a", null, null, "f")
        assertFalse(Offer(me, emptyList()).isText)
        assertTrue(Offer(me, listOf(OfferFile("1", "m", 2, "text/plain", "hi"))).isText)
        assertFalse(Offer(me, listOf(OfferFile("1", "m", 2, "text/plain", "hi"), OfferFile("2", "p", 2, "image/png", null))).isText)
    }

    // ---------------------------------------------------------------- the list of devices

    private val friend = "ab".repeat(32)
    private val other = "cd".repeat(32)
    private val book = PeerBook { it.equals(friend, ignoreCase = true) }
    private fun said(ip: String, fp: String, https: Boolean = true, alias: String = "x") = Peer(ip, 53317, https, alias, null, null, fp)
    private fun shown(ip: String, fp: String, alias: String = "x") = said(ip, fp, true, alias).copy(cert = fp.lowercase(), answered = true)

    @Test fun anAnnouncementCannotTakeOverADevice() {
        val list = book.add(emptyList(), shown("10.0.0.5", friend, "Mum"))!!
        // The same address, without a fingerprint, with a wrong one, or the friend's fingerprint from elsewhere.
        for (fake in listOf(said("10.0.0.5", ""), said("10.0.0.5", "zz"), said("10.0.0.5", other), said("10.0.0.66", friend), said("10.0.0.66", friend.uppercase()))) {
            val after = book.add(list, fake) ?: list
            val mum = after.single { it.fingerprint == friend }
            assertEquals("10.0.0.5", mum.ip)
            assertEquals("Mum", mum.alias)
            assertTrue(mum.verified)
        }
    }

    @Test fun aKnownDeviceNeverGoesWithoutEncryption() {
        assertNull(book.add(emptyList(), said("10.0.0.5", friend, https = false)))
        assertNull(book.add(emptyList(), said("10.0.0.5", friend.uppercase(), https = false)))
        // Encrypted, but with somebody else's certificate.
        assertNull(book.add(emptyList(), said("10.0.0.5", friend).copy(cert = other, answered = true)))
        // One filex doesn't know may: it's shown as not encrypted.
        assertNotNull(book.add(emptyList(), said("10.0.0.5", "random", https = false)))
    }

    @Test fun aDeviceThatMovedIsFollowedOnceItShowsItsCertificate() {
        var list = book.add(emptyList(), shown("10.0.0.5", friend))!!
        list = book.add(list, said("10.0.0.9", friend)) ?: list
        assertEquals("10.0.0.5", list.single().ip)
        list = book.add(list, shown("10.0.0.9", friend.uppercase()))!!
        assertEquals("10.0.0.9", list.single().ip)
        // Another device at the old friend's address now, with its own certificate: the friend isn't there any more.
        list = book.add(list, shown("10.0.0.9", other))!!
        assertEquals(other, list.single().fingerprint)
    }

    @Test fun madeUpDevicesPushOutEachOtherOnly() {
        var list = emptyList<Peer>()
        for (i in 1..5) list = book.add(list, shown("10.0.0.$i", "%064x".format(i)))!!
        for (i in 1..1000) list = book.add(list, said("10.0.${i / 250 + 1}.${i % 250}", "%064x".format(i + 100)).copy(seen = System.currentTimeMillis() + i)) ?: list
        assertTrue(list.size <= 5 + PeerBook.MAX_ANNOUNCED)
        assertEquals(5, list.count { it.verified })
        // From one address: one at a time.
        var one = emptyList<Peer>()
        for (i in 1..50) one = book.add(one, said("10.0.0.7", "%064x".format(i)))!!
        assertEquals(1, one.size)
    }

    @Test fun announcementsAreNotAnsweredWithoutEnd() {
        var now = -5_000L
        val g = ReplyGate(each = 1_000, max = 10, window = 10_000) { now }
        assertTrue(g.allow("a"))
        assertFalse(g.allow("a"))
        now += 1_001
        assertTrue(g.allow("a"))
        assertEquals(8, (1..500).count { g.allow("made-up-$it") })
        now += 10_001
        assertTrue(g.allow("b"))
    }

    @Test fun networks() {
        fun ip(s: String) = InetAddress.getByName(s).address
        assertTrue(sameNetwork(ip("192.168.1.7"), ip("192.168.1.200"), 24))
        assertFalse(sameNetwork(ip("192.168.1.7"), ip("192.168.2.7"), 24))
        assertTrue(sameNetwork(ip("192.168.0.7"), ip("192.168.1.7"), 23))
        assertFalse(sameNetwork(ip("192.168.1.7"), ip("8.8.8.8"), 0))
        assertFalse(sameNetwork(ip("192.168.1.7"), ip("fe80::1"), 24))
    }

    // ---------------------------------------------------------------- guessing PINs and passwords

    private var time = -1_000_000L
    private fun guard() = LoginGuard { time }
    private val a = InetAddress.getByName("192.168.1.5")
    private val b = InetAddress.getByName("192.168.1.6")

    @Test fun fiveWrongOnesLockOneAddress() {
        val g = guard()
        repeat(5) { assertEquals(LoginGuard.Verdict.WRONG, g.attempt(a) { false }) }
        assertEquals(LoginGuard.Verdict.LOCKED, g.attempt(a) { throw AssertionError("not even looked at") })
        assertEquals(LoginGuard.Verdict.OK, g.attempt(b) { true })
        time += 5 * 60_000L + 1
        assertEquals(LoginGuard.Verdict.OK, g.attempt(a) { true })
        // The right one starts the count again.
        repeat(4) { g.attempt(a) { false } }
        g.attempt(a) { true }
        repeat(4) { g.attempt(a) { false } }
        assertFalse(g.locked(a))
    }

    @Test fun guessesAtTheSameMomentAreAllCounted() {
        val g = guard()
        val looked = AtomicInteger()
        val go = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(32)
        repeat(200) { pool.execute { go.await(); g.attempt(a) { looked.incrementAndGet(); false } } }
        go.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(20, TimeUnit.SECONDS))
        assertEquals(5, looked.get())
    }

    @Test fun anIpv6NetworkCountsAsOne() {
        val g = guard()
        for (i in 1..5) g.attempt(InetAddress.getByName("fd00:1:2:3::$i")) { false }
        assertTrue(g.locked(InetAddress.getByName("fd00:1:2:3:aaaa::99")))
        assertFalse(g.locked(InetAddress.getByName("fd00:1:2:4::1")))
    }

    @Test fun manyAddressesDontUseUpTheMemoryOrGetFreeGuesses() {
        val g = guard()
        var looked = 0
        for (i in 0 until 5_000) g.attempt(InetAddress.getByAddress(byteArrayOf(10, (i shr 16).toByte(), (i shr 8).toByte(), i.toByte()))) { looked++; false }
        assertTrue("$looked guesses", looked <= 510)
    }

    // ---------------------------------------------------------------- names

    @Test fun namesStayOnOneLine() {
        assertEquals("ab", PlainText.line("a\r\nb", 10))
        assertEquals("exe.cod", PlainText.line("\u202Eexe.cod\u2069", 10))
        assertEquals("abc…", PlainText.line("abcdef", 3))
        assertEquals("ab…", PlainText.line("ab\uD83D\uDE00", 3))
    }
}

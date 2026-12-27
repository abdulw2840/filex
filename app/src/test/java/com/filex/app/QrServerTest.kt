package com.filex.app

import com.filex.app.core.archive.ArchiveFileSystem
import com.filex.app.core.fs.LocalFileSystem
import com.filex.app.core.fs.RoutingFileSystem
import com.filex.app.core.net.RemoteProtocol
import com.filex.app.core.net.ServerUrl
import com.filex.app.core.ops.OpKind
import com.filex.app.core.ops.OperationManager
import com.filex.app.core.ops.TaskStatus
import com.filex.app.core.qr.QrReader
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class QrServerTest {
    private val key = "SHA256:" + "aB3/+".repeat(8) + "xyz"
    private val phone = ServerUrl(RemoteProtocol.SFTP, "192.168.1.5", 2222, "filex", "p@s:s/w#rd &%+é", "", key, "Ann's Pixel #7 & co")

    /** A camera frame: [text] as a code of [cell]-pixel squares, off-centre, in rows with unused bytes at the end. */
    private fun frame(text: String, cell: Int, dark: Boolean = false, w: Int = 1280, h: Int = 720, pad: Int = 64): Pair<ByteArray, Int> {
        val m = Encoder.encode(text, ErrorCorrectionLevel.M, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")).matrix
        val stride = w + pad
        val ink = if (dark) 235 else 20
        val paper = if (dark) 20 else 235
        // The last row comes without its padding, as cameras deliver it.
        val out = ByteArray(stride * h - pad) { paper.toByte() }
        for (y in 0 until m.height) for (x in 0 until m.width) if (m.get(x, y).toInt() == 1)
            for (dy in 0 until cell) for (dx in 0 until cell) out[(90 + y * cell + dy) * stride + 200 + x * cell + dx] = ink.toByte()
        return out to stride
    }

    @Test fun aSharedPhonesCodeSurvivesTheTrip() {
        for (dark in listOf(false, true)) for (cell in listOf(4, 8)) {
            val (px, stride) = frame(phone.toLink(), cell, dark)
            val text = QrReader.fromFrame(px, stride, 1280, 720)
            assertEquals("dark=$dark cell=$cell", phone.toLink(), text)
            assertEquals(phone, ServerUrl.parse(text!!))
        }
        assertNull("nothing there", QrReader.fromFrame(ByteArray(1280 * 720) { 128.toByte() }, 1280, 1280, 720))
        assertNull("a frame cut short", QrReader.fromFrame(ByteArray(100), 1280, 1280, 720))
    }

    @Test fun picturesAreReadToo() {
        val (px, stride) = frame(phone.toLink(), 5, w = 700, h = 700, pad = 0)
        val argb = IntArray(700 * 700) { i -> val v = px[i / 700 * stride + i % 700].toInt() and 0xFF; (0xFF shl 24) or (v shl 16) or (v shl 8) or v }
        assertEquals(phone.toLink(), QrReader.fromPixels(argb, 700, 700))
    }

    @Test fun linksKeepWhatTheySayAndNothingElse() {
        for (u in listOf(
            phone, phone.copy(user = "", password = "", name = ""), phone.copy(password = ""), phone.copy(host = "fd00::1"), phone.copy(path = "/a b/c#d"),
            ServerUrl(RemoteProtocol.FTP, "10.0.0.2", 2121, "me", "pw", "", "", "Phone"),
        )) assertEquals(u, ServerUrl.parse(u.toLink()))
        assertEquals("a # in a typed path is part of the name", "/home/me/a#b", ServerUrl.parse("sftp://me@nas/home/me/a#b")!!.path)
        // A key that isn't one, or on a server that has none, is left out rather than trusted.
        assertEquals("", ServerUrl.parse("sftp://h/#key=SHA256:short")!!.key)
        assertEquals("", ServerUrl.parse("ftp://h/#key=$key")!!.key)
        assertNull(ServerUrl.parse("WIFI:T:WPA;S:x;;")); assertNull(ServerUrl.parse("https://a.b"))
        assertTrue(phone.password !in phone.toString())
    }

    /** What the browser does: clean tasks are taken off the list the moment they end. Their result must still be found. */
    @Test fun theEndOfATaskIsNeverMissed() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val dir = Files.createTempDirectory("filex-ops").toFile()
        try {
            val fs = RoutingFileSystem(LocalFileSystem(), LocalFileSystem(), ArchiveFileSystem { dir }, rootEnabled = { false })
            val ops = OperationManager(fs, scope) {}
            scope.launch { ops.finished.collect { if (it.status is TaskStatus.Done && it.errors.isEmpty()) ops.dismiss(it.id) } }
            withTimeout(20_000) {
                repeat(200) {
                    val t = ops.awaitEnd(ops.custom(OpKind.PDF, "x", null) { setTotals(1, 0); step("a") })
                    assertNotNull(t); assertEquals(TaskStatus.Done, t!!.status)
                }
                val warned = ops.awaitEnd(ops.custom(OpKind.PDF, "x", null) { warn("careful") })!!
                assertEquals(listOf("careful"), warned.errors)
                assertTrue(ops.awaitEnd(ops.custom(OpKind.PDF, "x", null) { error("no") })!!.status is TaskStatus.Failed)
            }
        } finally { scope.cancel(); dir.deleteRecursively() }
    }
}

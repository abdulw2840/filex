package com.filex.app

import com.filex.app.core.fs.FileKind
import com.filex.app.core.fs.FileSniffer
import org.junit.Assert.assertEquals
import org.junit.Test

class SnifferTest {
    private fun k(vararg b: Int) = FileSniffer.kindOf(ByteArray(32).also { a -> b.forEachIndexed { i, v -> a[i] = v.toByte() } }, 32)
    private fun s(t: String) = FileSniffer.kindOf(t.toByteArray().copyOf(32), 32)

    @Test fun pdf() = assertEquals(FileKind.PDF, s("%PDF-1.5\n"))
    @Test fun jpeg() = assertEquals(FileKind.IMAGE, k(0xFF, 0xD8, 0xFF, 0xE0))
    @Test fun png() = assertEquals(FileKind.IMAGE, k(0x89, 0x50, 0x4E, 0x47))
    @Test fun mp4() = assertEquals(FileKind.VIDEO, s("\u0000\u0000\u0000\u0018ftypmp42"))
    @Test fun mp3() = assertEquals(FileKind.AUDIO, s("ID3\u0004"))
    @Test fun zip() = assertEquals(FileKind.ARCHIVE, k(0x50, 0x4B, 0x03, 0x04))
    @Test fun text() = assertEquals(null, s("hello world, plain text"))
}

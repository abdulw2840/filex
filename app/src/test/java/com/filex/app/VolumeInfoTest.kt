package com.filex.app

import com.filex.app.core.fs.VolumeInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeInfoTest {
    @Test fun roots() {
        assertEquals("/storage/emulated/0", VolumeInfo.rootOf("/storage/emulated/0/Download/a.mp4"))
        assertEquals("/storage/1A2B-3C4D", VolumeInfo.rootOf("/storage/1A2B-3C4D/Movies"))
        assertEquals("/storage/emulated/0", VolumeInfo.rootOf("/sdcard/x"))
        assertEquals("/", VolumeInfo.rootOf("/data/local/tmp"))
    }
    @Test fun same() {
        assertTrue(VolumeInfo.sameVolume("/sdcard/a", "/storage/emulated/0/b"))
        assertFalse(VolumeInfo.sameVolume("/storage/emulated/0/a", "/storage/1A2B-3C4D/b"))
    }
    @Test fun names() {
        assertEquals("a_b_c.txt", VolumeInfo.safeName("a:b?c.txt"))
        assertEquals("name", VolumeInfo.safeName("name. "))
        assertEquals("ok.txt", VolumeInfo.safeName("ok.txt"))
    }
}

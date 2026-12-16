package com.filex.app

import com.filex.app.core.teledrive.DrivePaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DrivePathsTest {
    @Test fun normalize() {
        assertEquals("/", DrivePaths.normalize(""))
        assertEquals("/", DrivePaths.normalize(" / "))
        assertEquals("/a/b", DrivePaths.normalize("a//b/"))
        assertEquals("/a/b", DrivePaths.normalize("\\a\\.\\..\\b"))
    }

    @Test fun parentAndChild() {
        assertNull(DrivePaths.parent("/"))
        assertEquals("/", DrivePaths.parent("/a"))
        assertEquals("/a", DrivePaths.parent("/a/b"))
        assertEquals("a", DrivePaths.directChild("/", "/a/b/c"))
        assertEquals("b", DrivePaths.directChild("/a", "/a/b/c"))
        assertNull(DrivePaths.directChild("/a", "/a"))
        assertNull(DrivePaths.directChild("/a", "/ab/c"))
    }

    @Test fun insideAndRebase() {
        assertTrue(DrivePaths.isSameOrInside("/a/b", "/a"))
        assertTrue(DrivePaths.isSameOrInside("/a", "/a"))
        assertFalse(DrivePaths.isSameOrInside("/ab", "/a"))
        assertEquals("/x/b/c", DrivePaths.rebase("/a/b/c", "/a", "/x"))
        assertEquals("/x", DrivePaths.rebase("/a", "/a", "/x"))
        assertEquals("/x/a", DrivePaths.rebase("/a", "/", "/x"))
    }

    @Test fun captionRoundTrip() {
        val c = DrivePaths.format("/Photos/2024", "pic.jpg", "hello")
        val p = DrivePaths.parse(c)
        assertEquals("/Photos/2024", p.folder)
        assertEquals("pic.jpg", p.name)
        assertEquals("hello", p.note)
        val plain = DrivePaths.parse("just a caption")
        assertEquals("/", plain.folder)
        assertNull(plain.name)
        assertEquals("just a caption", plain.note)
    }

    @Test fun folderMarker() {
        val m = DrivePaths.folderMarker("/Docs/Work")
        assertTrue(DrivePaths.isFolderMarker(m))
        assertEquals("/Docs/Work", DrivePaths.parse(m).folder)
        assertNull(DrivePaths.parse(m).note)
    }

    @Test fun cleanName() {
        assertEquals("a_b_c", DrivePaths.cleanName(" a/b\\c "))
    }
}

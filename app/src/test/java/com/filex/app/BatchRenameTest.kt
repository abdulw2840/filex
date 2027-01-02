package com.filex.app

import com.filex.app.core.rename.BatchRename
import com.filex.app.core.rename.NameCase
import com.filex.app.core.rename.RenameRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.nio.file.Files

class BatchRenameTest {
    private fun dir(vararg names: String): List<String> {
        val d = Files.createTempDirectory("br").toFile()
        return names.map { File(d, it).apply { writeText("x") }.path }
    }

    @Test fun numberingAndCase() {
        val p = dir("IMG_001.JPG", "IMG_002.JPG")
        val r = BatchRename.apply(p, RenameRule(newName = "Trip", numbering = true, start = 1, digits = 3, case = NameCase.LOWER))
        assertEquals(listOf("trip_001.JPG", "trip_002.JPG"), r.map { it.to })
    }

    @Test fun findReplaceAndExtension() {
        val p = dir("a-b-c.txt")
        val r = BatchRename.apply(p, RenameRule(find = "-", replace = " ", extension = "md"))
        assertEquals("a b c.md", r[0].to)
    }

    @Test fun duplicateTargetsAreErrors() {
        val p = dir("one.txt", "two.txt")
        val r = BatchRename.apply(p, RenameRule(newName = "same"))
        assertNotNull(r[0].error)
    }

    @Test fun swapWorks() {
        val p = dir("a.txt", "b.txt")
        File(p[0]).writeText("A"); File(p[1]).writeText("B")
        val r = BatchRename.apply(p, RenameRule()).let { listOf(it[0].copy(to = "b.txt", error = null), it[1].copy(to = "a.txt", error = null)) }
        val (done, errors) = BatchRename.run(r)
        assertEquals(2, done.size); assertEquals(0, errors.size)
        assertEquals("A", File(File(p[0]).parent, "b.txt").readText())
    }

    @Test fun badRegexFlagged() {
        val r = BatchRename.apply(dir("x.txt"), RenameRule(find = "(", regex = true))
        assertNull(null); assertNotNull(r[0].error)
    }

    @Test fun aNameThatStaysIsNotCountedAsAChange() {
        val r = BatchRename.apply(dir("Music", "FileX"), RenameRule(find = "Music", replace = "w"))
        assertEquals(listOf(true, false), r.map { it.changed })
    }
}

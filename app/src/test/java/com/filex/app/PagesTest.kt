package com.filex.app

import com.filex.app.ui.PageWork
import com.filex.app.ui.Pages
import com.filex.app.ui.Screen
import com.filex.app.ui.Unfinished
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** The pages over the files: work that isn't saved is never closed because something else is opened. */
class PagesTest {
    private val pages = Pages()
    private fun text(name: String, unsaved: Boolean = false) = Screen.Editor("/d/$name", "/d").also { it.unsaved = unsaved }
    private fun pdf(name: String, state: Unfinished) = Screen.PdfLive(listOf("/d/$name"), "/d").also {
        it.session = object : PageWork { override val unfinished = state; override val title = name }
    }
    private fun shown() = pages.toList()

    @Test fun onePageOfAKind() {
        val a = Screen.Images(listOf("/d/a.jpg"), 0)
        pages.open(Screen.Settings); pages.open(a); pages.open(Screen.Settings)
        assertEquals("comes forward, no second one", listOf(a, Screen.Settings), shown())
        val b = Screen.Images(listOf("/d/b.jpg"), 0)
        pages.open(b)
        assertEquals(listOf(Screen.Settings, b), shown())
        pages.back(); pages.back(); pages.back()
        assertEquals(emptyList<Screen>(), shown())
    }

    @Test fun anotherAppOpensAFile() {
        val live = pdf("paper.pdf", Unfinished.DRAFT)
        val notes = text("notes.txt", unsaved = true)
        val other = text("other.txt")
        pages.open(Screen.Settings); pages.open(live); pages.open(notes)
        // What happens for a file from another app: room is made, then its page opens.
        pages.makeRoom(); pages.open(other)
        assertEquals("only what has nothing unsaved is gone", listOf(live, notes, other), shown())
        pages.back()
        assertSame(notes, pages.last())
        notes.unsaved = false
        pages.makeRoom()
        assertEquals(listOf<Screen>(live), shown())
        assertNull("nothing was put in front of it", pages.behind)
    }

    @Test fun theFilesInFront() {
        val notes = text("notes.txt", unsaved = true)
        pages.open(Screen.Settings); pages.open(notes); pages.open(Screen.Cleaner)
        pages.showFiles()
        assertEquals(listOf(notes, Screen.Files), shown())
        assertSame("to be mentioned there", notes, pages.behind)
        // From there on as always, and back again.
        val picture = Screen.Images(listOf("/d/a.jpg"), 0)
        pages.open(picture); pages.back()
        assertEquals(listOf(notes, Screen.Files), shown())
        pages.behind = null
        pages.showFiles()
        assertEquals("not twice", listOf(notes, Screen.Files), shown())
        assertNull("nor said twice", pages.behind)
        // The same file once more: that's the page, with what was typed.
        pages.open(text("notes.txt"))
        assertSame(notes, pages.single())
        // Without anything unsaved it's just the files.
        notes.unsaved = false
        pages.behind = null
        pages.showFiles()
        assertEquals(emptyList<Screen>(), shown())
        assertNull(pages.behind)
    }

    /** A covered document puts its work away the moment it's closed, and only then. */
    @Test fun itsWorkIsPutAwayOnce() {
        val a = pdf("a.pdf", Unfinished.DRAFT)
        val gone = ArrayList<String>()
        a.onGone = { gone += "a, with ${pages.size} left" }
        pages.open(a); pages.open(Screen.Settings); pages.makeRoom(); pages.showFiles()
        pages.open(pdf("a.pdf", Unfinished.NOTHING))
        assertEquals("it only came forward", emptyList<String>(), gone)
        pages.open(Screen.Settings)
        pages.open(pdf("b.pdf", Unfinished.NOTHING))
        assertEquals("before the next one is there", listOf("a, with 1 left"), gone)
        pages.back(); pages.back(); pages.back()
        assertEquals(1, gone.size)
    }

    @Test fun anotherPdf() {
        // One whose changes are written down makes room: it's offered again.
        pages.open(pdf("a.pdf", Unfinished.DRAFT))
        val b = pdf("b.pdf", Unfinished.ONLY_HERE)
        pages.open(b)
        assertEquals(listOf<Screen>(b), shown())
        // From the vault nothing is written down: it stays, whatever is opened.
        val c = pdf("c.pdf", Unfinished.NOTHING)
        pages.open(c)
        assertEquals(listOf<Screen>(b, c), shown())
        pages.open(pdf("b.pdf", Unfinished.NOTHING))
        assertSame("the same one again: its page comes forward", b, pages.single())
        // The first screen, without a file, is never mistaken for work that was begun there.
        val begun = Screen.PdfLive(emptyList(), "/d").also { it.session = b.session }
        val fresh = Screen.PdfLive(emptyList(), "/d")
        val more = Pages().apply { open(begun); open(fresh) }
        assertEquals(2, more.size)
        assertSame(fresh, more.last())
    }
}

package com.filex.app.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList

/** What comes to the front when something is opened from elsewhere, another app for example: a page, or the files. */
enum class Front { PAGE, FILES }

/** What the pages are asked to do from elsewhere, one after the other. */
sealed interface Step {
    class Open(val screen: Screen) : Step
    class To(val front: Front) : Step
}

/**
 * The pages over the files; the last one is on the screen, without any it's the files. They're opened and closed in here,
 * for the sake of one rule: work that isn't saved yet is only ever closed by the user, never because something else is
 * opened. Its page waits below, and Back leads to it.
 */
class Pages private constructor(private val list: SnapshotStateList<Screen>) : List<Screen> by list {
    constructor() : this(mutableStateListOf())

    /** The page with unsaved work that the files were just put in front of: to be mentioned there, once. */
    var behind by mutableStateOf<Screen?>(null)

    /**
     * [s] on top. One that's open already comes forward instead of a second one like it, so Back always leads to the page
     * one came from, never to a duplicate. So does the page with unsaved work on the same file.
     */
    fun open(s: Screen) {
        val page = list.lastOrNull { it.unfinished != Unfinished.NOTHING && it.isAbout(s) } ?: s
        list.removeAll { it === page }
        close { it::class == s::class && it.unfinished != Unfinished.ONLY_HERE }
        list.add(page)
        // Nothing waits below them any more, and at the very bottom the files are there anyway.
        if (list.first() === Screen.Files) list.removeAt(0)
    }

    private fun close(which: (Screen) -> Boolean) {
        val gone = list.filter(which)
        list.removeAll { p -> gone.any { it === p } }
        if (gone.any { it === behind }) behind = null
        // The work of a document that was covered is put away now, so that it can be offered again right after.
        gone.forEach { (it as? Screen.PdfLive)?.onGone?.invoke() }
    }

    private fun Screen.isAbout(s: Screen) = when {
        this is Screen.Editor && s is Screen.Editor -> s.path != null && s.path == file
        this is Screen.PdfLive && s is Screen.PdfLive -> s.paths.isNotEmpty() && s.paths == paths
        else -> false
    }

    fun back() { list.lastOrNull()?.let { top -> close { it === top } } }

    fun front(f: Front) { if (f == Front.FILES) showFiles() else makeRoom() }

    /** For a page that opens from elsewhere, not from the one that's shown: Back shouldn't lead through all of these. */
    fun makeRoom() = close { it.unfinished == Unfinished.NOTHING }

    /** The files to the front, for a folder or a file that's shown there. */
    fun showFiles() {
        val there = list.lastOrNull() === Screen.Files
        makeRoom()
        if (list.isEmpty()) return
        if (!there) behind = list.last()
        list.add(Screen.Files)
    }
}

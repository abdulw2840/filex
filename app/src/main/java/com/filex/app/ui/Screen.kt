package com.filex.app.ui

/** Work in a page that isn't saved yet. */
enum class Unfinished {
    NOTHING,
    /** It's written down: when the page is closed, it's offered again later. */
    DRAFT,
    /** Only in the page: closed, it's gone. */
    ONLY_HERE,
}

/** What a page is working on. */
interface PageWork {
    val unfinished: Unfinished
    /** Its file's name, to tell which work it is. */
    val title: String
}

/** Full-screen destinations stacked on top of the browser: see [Pages]. */
sealed interface Screen : PageWork {
    override val unfinished get() = Unfinished.NOTHING
    override val title get() = ""

    /**
     * A page that does something as soon as it opens: runs a script, plays a song, moves files into the vault. Kept with
     * the page, so it's done once, and not again when it comes back from under another page or in a new window.
     */
    abstract class Acts { var done = false }

    data object Settings : Screen
    /** The files, in front of a page with unsaved work. */
    data object Files : Screen
    /** [path] null = new, unsaved file that will be saved into [dir]. */
    data class Editor(val path: String?, val dir: String) : Screen {
        /** The text and how it was left, for as long as this page is open: kept here while another page covers it. */
        var work: Any? = null
        /** The file it's on now; another one than [path] after "Save as". */
        var file = path
        /** There are changes that aren't saved. */
        var unsaved = false
        override val unfinished get() = if (unsaved) Unfinished.ONLY_HERE else Unfinished.NOTHING
        override val title get() = file?.substringAfterLast('/') ?: "Your text"
    }
    data class Images(val paths: List<String>, val index: Int) : Screen
    data object AppManager : Screen
    data class Installer(val path: String) : Screen
    /** [dir] = real folder the PDF lives in (tools write output there even if [path] is a cache copy). */
    data class Pdf(val path: String, val dir: String) : Screen
    data class PdfTools(val paths: List<String>, val dir: String) : Screen
    /** One PDF, everything on one screen. [paths]: what to open (PDFs, pictures), empty = ask. [page]: where to begin. */
    data class PdfLive(val paths: List<String>, val dir: String, val page: Int = 0, val read: Boolean = false) : Screen {
        /** The unfinished work, for as long as this page is open: kept here while another page covers it. */
        var session: PageWork? = null
        var reading: Any? = null
        override val unfinished get() = session?.unfinished ?: Unfinished.NOTHING
        override val title get() = session?.title ?: ""
        /** Puts that work away. Only there while another page covers this one: closed from up there, nobody else would. */
        var onGone: (() -> Unit)? = null
    }
    /** QR studio, optionally reading the code in [picture] first. */
    data class Qr(val picture: String? = null) : Screen {
        /** The unfinished work, for as long as this page is open: kept here while another page covers it. */
        var draft: Any? = null
    }
    data object WifiDns : Screen
    data class Markdown(val path: String) : Screen
    data class Table(val path: String) : Screen
    /** Word / PowerPoint / Excel / EPUB built-in viewer. */
    data class Document(val path: String) : Screen
    data object Cleaner : Screen
    data object Recorder : Screen
    data object RecycleBin : Screen
    /** [launch]: tells apart two hand-overs of the same link, so each is offered exactly once. */
    data class Downloader(val url: String? = null, val launch: Long = System.nanoTime()) : Screen {
        companion object {
            /** Launches whose link was already offered; coming back to the screen mustn't offer it again. */
            val offered: MutableSet<Long> = java.util.Collections.synchronizedSet(HashSet())
        }
    }
    data object Browser : Screen
    data class LocalSend(val paths: List<String> = emptyList()) : Screen
    /** Terminal; [script] runs that file (as root when [root]). */
    data class Terminal(val cwd: String? = null, val script: String? = null, val root: Boolean = false) : Acts(), Screen
    /** Image & video tools, optionally started with files selected in the browser. */
    data class MediaTools(val paths: List<String> = emptyList()) : Screen
    /** [importPaths]: files to move in once unlocked ("Move to vault" from the browser). */
    data class Vault(val importPaths: List<String> = emptyList()) : Acts(), Screen
    data class TeleDrive(val request: com.filex.app.ui.teledrive.DriveRequest) : Screen
    /** Music: plays in the background service. Empty [paths] = show what is already playing. */
    data class Music(val paths: List<String>, val index: Int) : Acts(), Screen
    data class Media(val paths: List<String>, val index: Int, val video: Boolean) : Screen
    /** FTP & SFTP: saved servers, and sharing this phone. [share] opens the Share tab; [url] starts a new server from that address ([scanned]: it was read from a QR code). */
    data class Net(val share: Boolean = false, val url: String? = null, val scanned: Boolean = false) : Acts(), Screen {
        /** Never with the address: it can hold a password, and this can end up in a crash report. */
        override fun toString() = "Net(share=$share)"
    }
}

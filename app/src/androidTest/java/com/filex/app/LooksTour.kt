package com.filex.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.Environment
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.filex.app.core.ops.OpKind
import com.filex.app.core.teledrive.DriveAuth
import com.filex.app.core.teledrive.DriveChat
import com.filex.app.core.teledrive.DriveFile
import com.filex.app.core.teledrive.DriveIndex
import com.filex.app.core.teledrive.PendingUploads
import com.filex.app.data.ThemeMode
import com.filex.app.ui.Screen
import com.filex.app.ui.browser.BrowserViewModel
import com.filex.app.ui.teledrive.DriveRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread

/**
 * Pictures of every page, in the looks people can choose: for looking at, nothing is checked here. Only when it's asked for:
 * `-e looks dark,black-glass-fog`, and `-e pages main` for the few pages that say the most, or `-e pages video,music` for just those.
 */
@RunWith(AndroidJUnit4::class)
class LooksTour {
    private val args = InstrumentationRegistry.getArguments()
    private val ctx = Samples.ctx
    private val graph get() = (ctx.applicationContext as FilexApp).graph
    private val sd = Environment.getExternalStorageDirectory()
    private val home = File(sd, "Download/Holiday")
    private val deep = File(sd, "Android/media/com.example.chat/Chat/Media/Chat Images")

    @get:Rule(order = 0) val seen = object : ExternalResource() {
        override fun before() {
            assumeTrue("only when asked for", args.getString("looks") != null)
            ctx.getSharedPreferences("onboarding", 0).edit().putBoolean("done", true).putBoolean("setupDoneShown", true).commit()
            ctx.getSharedPreferences("filex_motion", 0).edit().putBoolean("opening", false).commit()
            ctx.getSharedPreferences("updates", 0).edit().putBoolean("auto", false).putBoolean("asked", true).commit()
            graph.recycleBin.enabled = true
            // What the look before this one left behind would be asked about over every page.
            graph.downloads.items.value.forEach { graph.downloads.remove(it.id, true) }
            graph.downloads.forgetInterrupted()
            PendingUploads.forget(ctx, PendingUploads.all(ctx))
            files()
        }
    }
    @get:Rule(order = 1) val rule = createAndroidComposeRule<MainActivity>()

    private val vm get() = ViewModelProvider(rule.activity)[BrowserViewModel::class.java]
    private val server = SlowServer()

    private fun settle(ms: Long = 900) { for (i in 0 until ms / 50) { Thread.sleep(50); rule.mainClock.advanceTimeBy(50) } }
    private fun ui(what: () -> Unit) = rule.runOnUiThread(what)

    private val only = args.getString("pages")?.takeIf { it != "all" && it != "main" }?.split(',')?.toSet()
    private var look = ""
    private var number = 0
    private fun shot(name: String) {
        // Pages and windows with secrets ask Android not to be photographed.
        ui {
            rule.activity.window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            for (v in android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                val p = v.layoutParams as? WindowManager.LayoutParams ?: continue
                if (p.flags and WindowManager.LayoutParams.FLAG_SECURE == 0) continue
                p.flags = p.flags and WindowManager.LayoutParams.FLAG_SECURE.inv()
                runCatching { rule.activity.windowManager.updateViewLayout(v, p) }
            }
        }
        settle(150)
        val b = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        val wide = if (b.width > b.height) 1280 else 720
        val small = Bitmap.createScaledBitmap(b.copy(Bitmap.Config.ARGB_8888, false), wide, b.height * wide / b.width, true)
        val dir = File(Samples.shots, look).apply { mkdirs() }
        File(dir, "%02d-%s.jpg".format(++number, name)).outputStream().use { small.compress(Bitmap.CompressFormat.JPEG, 90, it) }
    }

    /** Pages that were begun and finished in this look. An emulator that died goes on after them, and tries the one it died at once more. */
    private val log get() = File(Samples.shots, look).apply { mkdirs() }.let { File(it, "pages.txt") }

    /** One page that can't be shown doesn't keep the others from being shown. */
    private fun page(name: String, body: () -> Unit) {
        if (only != null && name !in only) return
        val lines = if (log.isFile) log.readLines() else emptyList()
        if ("$name done" in lines || lines.count { it == name } > 1) return
        log.appendText("$name\n")
        photograph(name, body)
        log.appendText("$name done\n")
    }

    private fun photograph(name: String, body: () -> Unit) {
        try { body() } catch (e: Throwable) { android.util.Log.w("LooksTour", "$look: $name", e); runCatching { shot("$name-stuck") } }
        home()
    }

    /** Back to the files, whatever was open. */
    private fun home() {
        runCatching {
            ui { vm.activePane.clearSelection(); while (vm.stack.isNotEmpty()) vm.stack.back() }
            settle(500)
        }
    }

    private fun back() { shell("input keyevent 4"); settle(700) }
    private fun shell(c: String) { InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(c).use { fd -> android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).readBytes() } }
    private fun open(s: Screen, ms: Long = 1400) { ui { vm.openScreen(s) }; settle(ms) }
    /** Scrolls the page, or the window over it: a finger drawn across a slow emulator can arrive as a tap. */
    private fun swipeUp() {
        val high = rule.activity.resources.displayMetrics.heightPixels
        val lists = rule.onAllNodes(SemanticsMatcher("scrolls up and down") { SemanticsActions.ScrollBy in it.config && SemanticsProperties.VerticalScrollAxisRange in it.config })
        val at = lists.fetchSemanticsNodes().indexOfLast { it.size.height > high / 5 }
        if (at >= 0) lists[at].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, high * 0.45f) }
        settle(900)
    }

    /** [over]: the one in the menu or window over the page, if the page has one of that name too. */
    private fun tap(label: String, ms: Long = 900, over: Boolean = false) {
        // A tab says its name and how many there are.
        val tab = SemanticsMatcher("is the tab $label") { n -> n.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() }.any { it.startsWith("$label, ") } }
        val m = (hasContentDescription(label) or hasText(label) or tab) and hasClickAction()
        val all = rule.onAllNodes(m).fetchSemanticsNodes()
        if (all.isEmpty()) {
            val inside = rule.onAllNodes(hasClickAction() and SemanticsMatcher("has $label in it") { n -> says(n, label) })
            inside.onFirst().performSemanticsAction(SemanticsActions.OnClick)
        } else {
            rule.onAllNodes(m)[if (over) all.lastIndex else 0].performSemanticsAction(SemanticsActions.OnClick)
        }
        settle(ms)
    }
    private fun says(n: androidx.compose.ui.semantics.SemanticsNode, label: String): Boolean =
        n.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text == label } || n.children.any { says(it, label) }
    /** Long lists only know what's on the screen. */
    private fun reach(label: String) { for (i in 1..6) { if (there(label)) return; swipeUp() } }
    private fun there(label: String) = rule.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()

    private fun go(pane: Int, f: File) { ui { vm.setActive(pane); vm.panes[pane].navigate(f.path) }; settle(900) }
    private fun pick(vararg names: String) {
        ui { val p = vm.activePane; p.clearSelection(); p.state.value.items.filter { it.name in names }.forEach { p.toggleSelect(it) } }
        settle(900)
    }

    @Test fun tour() {
        rule.mainClock.autoAdvance = false
        server.start()
        settle(2000)
        vaultAndDrive()
        val all = args.getString("pages") != "main"
        for (l in args.getString("looks")!!.split(',')) {
            look = l; number = File(Samples.shots, l).list().orEmpty().count { it.endsWith(".jpg") }
            dress(l)
            pages(all)
        }
    }

    private fun dress(l: String) {
        val p = l.split('-')
        runBlocking {
            graph.settings.setTheme(if ("light" in p) ThemeMode.LIGHT else ThemeMode.DARK)
            graph.settings.setPureBlack("black" in p)
            graph.settings.setGlass("glass" in p)
            val picture = listOf("fog", "sun", "night", "paper").firstOrNull { it in p }
            graph.settings.setWallpaper(picture?.let { File(ctx.filesDir, "tour-$it.jpg").apply { if (!isFile) backdrop(it, this) }.path } ?: "")
            graph.settings.setWallpaperAlpha(if ("strong" in p) 0.6f else 0.35f)
            graph.settings.setTopStyle(if ("floating" in p) com.filex.app.data.TopStyle.FLOATING else com.filex.app.data.TopStyle.FLAT)
            graph.settings.setDockNames("names" in p)
            graph.settings.setTrayStyle(com.filex.app.data.TrayStyle.PILL)
            graph.settings.setToolsLayout(com.filex.app.data.ToolsLayout.TILES)
            graph.settings.setFuzzySearch(true)
            graph.settings.setDualPane(true)
        }
        settle(1500)
    }

    private fun pages(all: Boolean) {
        go(1, deep); go(0, home)
        page("files-dual") { shot("files-dual") }
        page("menu-side") { tap("Menu"); shot("menu-side"); if (all) { swipeUp(); shot("menu-side-2") }; back() }
        runBlocking { graph.settings.setDualPane(false) }; settle(700)
        page("files") { shot("files") }
        page("selected") { pick("IMG_0001.jpg", "IMG_0002.jpg"); shot("selected"); tap("More"); shot("selected-more"); back() }
        page("rename") { pick("notes.txt"); tap("Rename"); shot("rename"); back(); back() }
        page("compress") { pick("IMG_0001.jpg", "notes.txt"); tap("Compress"); shot("compress"); back() }
        page("dock-edit") { open(Screen.Settings); tap("Quick actions dock", 1400); shot("dock-edit"); back() }
        page("menu-more") { tap("More"); shot("menu-more"); back() }
        if (all) {
            page("search") { tap("Filter"); rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("img"); settle(900); shot("search"); tap("Filter") }
            page("batch") { pick("IMG_0001.jpg", "IMG_0002.jpg", "IMG_0003.jpg"); tap("Batch rename"); shot("batch"); back() }
            page("delete") { pick("notes.txt"); tap("Delete"); shot("delete"); back() }
            page("extract") { pick("backup.zip"); tap("More"); tap("Extract…"); shot("extract"); back() }
            page("conflict") {
                File(home, "Documents/notes.txt").apply { writeText("Older.\n"); setLastModified(1_780_000_000_000L) }
                pick("notes.txt"); ui { vm.transferTo(false, File(home, "Documents").path) }; settle(1500); shot("conflict"); tap("Stop")
            }
            page("properties") { pick("IMG_0001.jpg"); tap("Properties"); shot("properties"); tap("Change"); shot("permissions"); back(); back() }
            page("properties-folder") { pick("Documents"); tap("More"); tap("Properties"); shot("properties-folder"); back() }
            page("checksum") { pick("notes.txt"); tap("More"); tap("Checksum"); shot("checksum"); back() }
            page("tools") { pick("notes.txt"); tap("More tools"); shot("tools"); tap("Encrypt"); shot("tools-encrypt"); back() }
            page("split") { pick("filex.apk"); tap("More tools"); tap("Split file"); shot("split"); back() }
            page("dock-names") { runBlocking { graph.settings.setDockNames(true) }; pick("Camera", "backup.zip"); shot("dock-names"); runBlocking { graph.settings.setDockNames(false) } }
            page("dock-dual") { runBlocking { graph.settings.setDualPane(true) }; settle(700); pick("IMG_0001.jpg"); shot("dock-dual"); runBlocking { graph.settings.setDualPane(false) } }
            page("bars-all") {
                for (t in com.filex.app.data.TrayStyle.entries) {
                    runBlocking { graph.settings.setTrayStyle(t) }; settle(500); shot("bar-${t.name.lowercase()}")
                    pick("Camera", "backup.zip"); shot("bar-${t.name.lowercase()}-picked"); ui { vm.activePane.clearSelection() }; settle(500)
                }
                runBlocking { graph.settings.setTrayStyle(com.filex.app.data.TrayStyle.PILL) }
            }
            page("menu-layouts") {
                for (t in listOf(com.filex.app.data.ToolsLayout.BOARD, com.filex.app.data.ToolsLayout.GROUPS)) {
                    runBlocking { graph.settings.setToolsLayout(t) }; settle(400); tap("Menu"); swipeUp(); shot("menu-${t.name.lowercase()}"); back()
                }
                runBlocking { graph.settings.setToolsLayout(com.filex.app.data.ToolsLayout.TILES) }
            }
            page("sort") { tap("More"); tap("Sort…"); shot("sort"); back() }
            page("new") { tap("New folder or file"); shot("new"); back() }
            page("copied") { pick("notes.txt"); ui { vm.clipSelection(false) }; settle(); shot("copied"); ui { vm.clearClip() }; settle(300) }
            page("empty") { go(0, File(home, "Empty")); shot("empty"); go(0, home) }
            page("servers") { ui { vm.openServers() }; settle(); shot("servers"); go(0, home) }
        }
        page("settings") {
            open(Screen.Settings); shot("settings")
            if (all) {
                for (i in 2..4) { swipeUp(); shot("settings-$i") }
                for (part in listOf("Files", "Safety", "About")) { tap(part); shot("settings-${part.lowercase()}"); swipeUp(); shot("settings-${part.lowercase()}-2") }
            }
        }
        if (all) page("bars") {
            open(Screen.Settings); tap("Look"); reach("Top bar")
            tap("Top bar"); shot("bars-top"); back(); tap("Button bar"); shot("bars-bottom"); back()
        }
        page("downloader") {
            downloads(); open(Screen.Downloader(), 3500); shot("downloader")
            if (all) { swipeUp(); shot("downloader-2"); tap("New download"); shot("downloader-add"); back() }
        }
        server.pause()
        page("cleaner") { open(Screen.Cleaner, 4500); shot("cleaner"); if (all) { swipeUp(); shot("cleaner-2") }; tap("Clean up"); shot("cleaner-clean") }
        // Opening it looks for an account: the pretended one is put back after that.
        page("teledrive") { open(Screen.TeleDrive(DriveRequest.Browse), 1200); drive(true); settle(1500); shot("teledrive") }
        page("vault") { graph.vault.unlock("123456"); open(Screen.Vault(), 2500); shot("vault") }
        page("qr") {
            open(Screen.Qr()); shot("qr")
            if (all) { tap("Colors"); shot("qr-colors"); tap("Shape"); shot("qr-shape"); tap("Save"); shot("qr-save") }
        }
        page("pdf-tools") { open(Screen.PdfTools(emptyList(), home.path)); shot("pdf-tools"); if (all) { swipeUp(); shot("pdf-tools-2") } }
        page("media-tools") { open(Screen.MediaTools()); shot("media-tools"); if (all) { swipeUp(); shot("media-tools-2") } }
        page("apps") { open(Screen.AppManager, 6000); shot("apps"); if (all) { tap("filex", 2500); shot("apps-one") } }
        page("music") {
            open(Screen.Music(listOf(File(home, "Slow morning.wav").path, File(home, "Music and recordings/Evening walk.wav").path), 0), 2500); shot("music")
            if (all) { tap("Queue"); shot("music-queue"); back(); tap("Sleep"); shot("music-sleep"); back() }
        }
        if (!all) return
        page("drive-sign-in") { drive(false); open(Screen.TeleDrive(DriveRequest.Browse)); shot("drive-sign-in"); swipeUp(); shot("drive-sign-in-2"); drive(true) }
        page("vault-pin") { graph.vault.lock(); open(Screen.Vault()); shot("vault-pin") }
        page("pdf") {
            open(Screen.Pdf(File(home, "Annual report 2026.pdf").path, home.path), 2500); shot("pdf")
            tap("Find in document"); rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("report"); settle(1500); shot("pdf-find")
        }
        page("pdf-live") {
            open(Screen.PdfLive(listOf(File(home, "Annual report 2026.pdf").path), home.path), 5000); shot("pdf-live")
            for (tool in listOf("Text", "Draw", "More")) runCatching { tap(tool, 1500); shot("pdf-live-${tool.lowercase()}"); back() }
        }
        page("pdf-live-start") { open(Screen.PdfLive(emptyList(), home.path)); shot("pdf-live-start") }
        page("media-tool") { open(Screen.MediaTools(listOf(File(home, "IMG_0001.jpg").path)), 2000); shot("media-tool") }
        page("editor") {
            open(Screen.Editor(File(home, "main.kt").path, home.path), 2500); shot("editor")
            tap("Find"); rule.onAllNodes(hasSetTextAction()).onFirst().performTextInput("day"); settle(900); shot("editor-find")
        }
        page("save-as") { open(Screen.Editor(File(home, "main.kt").path, home.path), 2500); tap("More"); tap("Save as…"); shot("save-as"); back() }
        page("book") {
            open(Screen.Document(File(home, "Documents/The quiet coast.epub").path), 3500); shot("book")
            tap("Contents"); shot("book-contents"); back(); tap("Text size & theme"); shot("book-look"); back()
        }
        page("vault-windows") {
            graph.vault.unlock("123456"); open(Screen.Vault(), 2500)
            tap("More"); tap("Change PIN"); shot("vault-change-pin"); back(); tap("More"); tap("Recovery question"); shot("vault-recovery"); back()
        }
        page("report") { open(Screen.Settings); tap("About"); tap("Report a problem", 1800); shot("report"); back() }
        page("image") { open(Screen.Images(listOf(File(home, "IMG_0001.jpg").path, File(home, "IMG_0002.jpg").path), 0), 1800); shot("image") }
        page("video") {
            val film = File(home, "Documents/By the sea.mp4")
            if (!film.isFile) runBlocking { com.filex.app.core.media.VideoTools.audioToVideo(ctx, File(home, "Slow morning.wav"), File(home, "IMG_0001.jpg"), film, 30_000) {} }
            open(Screen.Media(listOf(film.path, film.path), 0, true), 2500); tap("Pause"); shot("video")
            tap("Playback options"); shot("video-options"); back()
        }
        page("table") { open(Screen.Table(File(home, "prices.csv").path)); shot("table") }
        page("markdown") { open(Screen.Markdown(File(home, "README.md").path)); shot("markdown") }
        page("recorder") { open(Screen.Recorder); shot("recorder") }
        page("bin") { open(Screen.RecycleBin); shot("bin"); tap("old 1.txt"); shot("bin-picked") }
        page("pdf-tool") { open(Screen.PdfTools(listOf(File(home, "Annual report 2026.pdf").path), home.path)); reach("Watermark"); tap("Watermark", 1800); shot("pdf-tool") }
        page("pdf-smaller") { open(Screen.PdfTools(listOf(File(home, "Annual report 2026.pdf").path), home.path)); reach("Compress PDF"); tap("Compress PDF", 1800); shot("pdf-smaller") }
        page("net") { open(Screen.Net()); shot("net"); tap("Share"); shot("net-share"); tap("Servers"); tap("Add a server"); shot("net-add"); back() }
        page("wifi-dns") { open(Screen.WifiDns); shot("wifi-dns") }
        page("localsend") { open(Screen.LocalSend(listOf(File(home, "notes.txt").path)), 2000); shot("localsend"); tap("Text"); shot("localsend-text"); back(); tap("Settings"); shot("localsend-settings"); tap("Receive"); shot("localsend-receive") }
        page("terminal") { open(Screen.Terminal(home.path), 2500); shot("terminal") }
        page("browser") { open(Screen.Browser, 2500); shot("browser"); tap("Menu"); tap("Ad blocker: on · 0 blocked"); shot("ad-blocker"); back() }
        page("installer") { open(Screen.Installer(File(home, "filex.apk").path), 3500); shot("installer"); ui { vm.stack.back() } }
        page("choose-folder") { open(Screen.Qr()); tap("Save"); tap("Change"); shot("choose-folder"); back() }
        page("choose-file") { open(Screen.Qr()); tap("Read a picture"); shot("choose-file"); back() }
        page("tasks-none") { tap("More"); tap("Tasks"); shot("tasks-none"); back() }
        page("tasks") {
            val id = tasks(); settle(1500)
            tap("More"); tap("Tasks", over = true); shot("tasks"); back()
            ui { graph.operations.show(id) }; settle(1500); shot("task-window"); ui { graph.operations.show(null); graph.operations.cancel(id) }; settle(); ui { graph.operations.clearFinished() }
        }
        page("unfinished") {
            downloads(); settle(1500); unfinished()
            ui { rule.activity.recreate() }; settle(3500); shot("unfinished"); tap("Dismiss")
        }
    }

    // ------------------------------------------------------------------ something to look at

    private fun files() {
        home.deleteRecursively(); home.mkdirs(); deep.mkdirs()
        listOf("Camera", "Documents", "Music and recordings", "Projects", "Empty").forEach { File(home, it).mkdirs() }
        for (i in 1..4) File(home, "Documents/letter $i.txt").writeText("Dear reader,\n")
        listOf("sun", "fog", "night", "paper", "sun", "night").forEachIndexed { i, k ->
            backdrop(k, File(home, "IMG_000${i + 1}.jpg"), 900, 1200, i)
            if (i < 3) backdrop(k, File(deep, "IMG-2026081$i-WA000$i.jpg"), 600, 800, i)
        }
        Samples.report(File(home, "Annual report 2026.pdf"))
        File(home, "notes.txt").writeText("Pack the charger.\nCall the hotel.\n")
        File(home, "README.md").writeText("# Holiday plans\n\nThree days in the **mountains**, two at the sea.\n\n- [x] Book the train\n- [ ] Pack\n\n> Bring good shoes.\n\n| Day | Place |\n|---|---|\n| 1 | Lake |\n| 2 | Summit |\n\n```kotlin\nval days = 5\n```\n")
        File(home, "prices.csv").writeText("Item,Count,Price\n" + (1..30).joinToString("\n") { "Ticket $it,${it % 4 + 1},${it * 3}.50" })
        File(home, "main.kt").writeText("package holiday\n\n/** How long it takes. */\nfun main() {\n    val days = 5\n    repeat(days) { day ->\n        println(\"Day \${day + 1}: walk\")\n    }\n}\n")
        File(ctx.packageCodePath).copyTo(File(home, "filex.apk"), true)
        java.util.zip.ZipOutputStream(File(home, "backup.zip").outputStream()).use { z -> for (i in 1..3) { z.putNextEntry(java.util.zip.ZipEntry("photo $i.txt")); z.write(ByteArray(4000)); z.closeEntry() } }
        song(File(home, "Slow morning.wav")); song(File(home, "Music and recordings/Evening walk.wav"), 12)
        book(File(home, "Documents/The quiet coast.epub"))
        for (i in 1..3) { val f = File(sd, "Download/old $i.txt").apply { writeText("x".repeat(4000 * i)) }; runCatching { graph.recycleBin.moveOne(f.path) } }
    }

    private fun book(f: File) = java.util.zip.ZipOutputStream(f.outputStream()).use { z ->
        fun put(name: String, text: String) { z.putNextEntry(java.util.zip.ZipEntry(name)); z.write(("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n".takeIf { name != "mimetype" }.orEmpty() + text).toByteArray()); z.closeEntry() }
        val parts = listOf("The harbor", "A letter", "Northbound", "Snow", "The lighthouse", "Home again")
        put("mimetype", "application/epub+zip")
        put("META-INF/container.xml", "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"book.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>")
        put("book.opf", "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>The quiet coast</dc:title></metadata><manifest><item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>" +
            parts.indices.joinToString("") { "<item id=\"c$it\" href=\"c$it.xhtml\" media-type=\"application/xhtml+xml\"/>" } + "</manifest><spine toc=\"ncx\">" + parts.indices.joinToString("") { "<itemref idref=\"c$it\"/>" } + "</spine></package>")
        put("toc.ncx", "<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\"><navMap>" +
            parts.withIndex().joinToString("") { (i, t) -> "<navPoint id=\"n$i\" playOrder=\"${i + 1}\"><navLabel><text>$t</text></navLabel><content src=\"c$i.xhtml\"/></navPoint>" } + "</navMap></ncx>")
        parts.forEachIndexed { i, t ->
            put("c$i.xhtml", "<html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title>$t</title></head><body><h1>$t</h1>" + "<p>The boats came in early that morning, and nobody spoke until the last rope was tied. Gulls stood along the wall as if they were waiting for news.</p>".repeat(6) + "</body></html>")
        }
    }

    private fun song(f: File, seconds: Int = 30) = RandomAccessFile(f, "rw").use { r ->
        val rate = 22050; val n = rate * seconds
        val b = java.nio.ByteBuffer.allocate(44 + n * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(n * 2)
        for (i in 0 until n) b.putShort((Math.sin(i * 0.06) * 3000).toInt().toShort())
        r.write(b.array())
    }

    /** Pictures as people put them behind their files: bright above and dark below, warm, dark, nearly white. */
    private fun backdrop(kind: String, f: File, w: Int = 1080, h: Int = 2400, seed: Int = 0) {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val c = Canvas(b)
        fun fill(vararg colors: Int) { c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), colors, null, Shader.TileMode.CLAMP) }) }
        val r = java.util.Random(seed + 7L)
        fun trees(top: Float, size: Float, color: Int) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
            var x = -size
            while (x < w + size) {
                val t = h * top + r.nextFloat() * size * 0.8f; val s = size * (0.7f + r.nextFloat() * 0.6f)
                c.drawPath(Path().apply { moveTo(x, t); lineTo(x - s * 0.28f, t + s); lineTo(x + s * 0.28f, t + s); close() }, p)
                x += size * 0.24f
            }
            c.drawRect(0f, h * top + size, w.toFloat(), h.toFloat(), p)
        }
        when (kind) {
            "fog" -> {
                fill(Color.rgb(222, 227, 230), Color.rgb(196, 205, 208), Color.rgb(140, 152, 152))
                trees(0.38f, w * 0.34f, Color.rgb(168, 178, 178)); trees(0.52f, w * 0.42f, Color.rgb(112, 126, 124)); trees(0.68f, w * 0.52f, Color.rgb(48, 60, 57))
            }
            "sun" -> {
                fill(Color.rgb(255, 196, 120), Color.rgb(255, 122, 89), Color.rgb(126, 54, 120))
                c.drawCircle(w * 0.7f, h * 0.3f, w * 0.5f, Paint().apply { shader = RadialGradient(w * 0.7f, h * 0.3f, w * 0.5f, intArrayOf(Color.WHITE, Color.argb(160, 255, 236, 170), Color.TRANSPARENT), floatArrayOf(0f, 0.3f, 1f), Shader.TileMode.CLAMP) })
                trees(0.72f, w * 0.4f, Color.rgb(60, 26, 64))
            }
            "night" -> {
                fill(Color.rgb(6, 10, 26), Color.rgb(16, 26, 58), Color.rgb(34, 44, 84))
                repeat(160) { c.drawCircle(r.nextFloat() * w, r.nextFloat() * h * 0.7f, 1f + r.nextFloat() * 3f, Paint().apply { color = Color.argb(200, 255, 255, 255) }) }
                trees(0.74f, w * 0.44f, Color.rgb(4, 6, 14))
            }
            else -> {
                fill(Color.rgb(252, 251, 248), Color.rgb(240, 238, 232))
                repeat(14) { i -> c.drawLine(0f, h * i / 14f, w.toFloat(), h * (i + r.nextFloat()) / 14f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(214, 210, 200); strokeWidth = 6f }) }
            }
        }
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    }

    private fun vaultAndDrive() {
        runCatching {
            if (!graph.vault.exists()) graph.vault.create("123456") else graph.vault.unlock("123456")
            graph.vault.recoveryOffered = true
            if (graph.vault.items.value.isEmpty()) listOf("IMG_0001.jpg", "IMG_0002.jpg", "notes.txt", "Annual report 2026.pdf").forEach { n ->
                graph.vault.add(File(ctx.cacheDir, n).also { File(home, n).copyTo(it, true) }) {}
            }
        }
        drive(true)
    }

    /** TeleDrive as it looks to someone who's signed in, without an account. */
    private fun drive(signedIn: Boolean) = runCatching {
        val d = graph.teleDrive
        fun set(name: String, v: Any?) {
            @Suppress("UNCHECKED_CAST")
            (d.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(d) as MutableStateFlow<Any?>).value = v
        }
        set("_auth", if (signedIn) DriveAuth.Ready("Jane Example", "jane", false) else DriveAuth.NeedsKeys)
        set("_chat", if (signedIn) DriveChat(1, "Saved Messages", true) else null)
        fun f(id: Long, name: String, folder: String, size: Long, mime: String) = id to DriveFile(id, id.toInt(), name, folder, size, (1_790_000_000L - id * 90_000) * 1000, mime, null, name)
        set("_index", if (signedIn) DriveIndex(mapOf(
            f(1, "Family video.mp4", "/", 734_003_200, "video/mp4"), f(2, "Tax papers 2026.pdf", "/", 2_411_724, "application/pdf"),
            f(3, "Backup of the laptop.zip", "/", 1_610_612_736, "application/zip"), f(4, "Mountains.jpg", "/Photos", 4_194_304, "image/jpeg"),
            f(5, "Song.mp3", "/Music", 8_388_608, "audio/mpeg"), f(6, "Notes.txt", "/", 2_048, "text/plain"),
        ), local = setOf("/Photos", "/Music", "/Work")) else null)
    }

    private fun downloads() {
        val d = graph.downloads; val dir = File(sd, "Download").path; val at = "http://127.0.0.1:${server.port}"
        server.go()
        runBlocking {
            if (d.items.value.isEmpty()) {
                for (n in listOf("Trail map.pdf", "Songs for the road.zip")) d.add("$at/small/$n", n, dir, 4, d.probe("$at/small/x"))
                d.add("$at/missing/x", "Old guide.epub", dir, 4, null)
                settle(2500)
                val paused = d.add("$at/big/c", "Podcast, all episodes.zip", dir, 4, d.probe("$at/big/c"))
                settle(1500); d.pause(paused)
                for (n in listOf("Mountain film 1080p.mp4", "Linux image.iso")) d.add("$at/big/$n", n, dir, 6, d.probe("$at/big/x"))
            }
        }
        settle(1500)
    }

    /** One that's under way, and two that are over but not well. Returns the first. */
    private fun tasks(): Long {
        val o = graph.operations
        o.custom(OpKind.MOVE, "3 items", home.path) { throw java.io.IOException("Not enough free space: needs 2.10 GB, 1.40 GB free") }
        o.custom(OpKind.COPY, "Camera", home.path) { setTotals(5, 0); for (i in 1..5) warn("IMG_000$i.jpg: can't be read"); step("Camera") }
        return o.custom(OpKind.COPY, "24 items", File(sd, "Movies").path) {
            setTotals(24, 1_900_000_000)
            for (i in 1..7) { progressBytes(80_000_000); step("IMG_000$i.jpg") }
            status("Mountain film 1080p.mp4")
            while (true) { progressBytes(900_000); kotlinx.coroutines.delay(100) }
        }
    }

    /** As if filex had been closed in the middle of this: two uploads, and the downloads that are there. */
    private fun unfinished() {
        val d = graph.downloads
        d.items.value.filter { it.active }.forEach { d.pause(it.id) }
        settle(1500)
        @Suppress("UNCHECKED_CAST")
        val stopped = d.javaClass.getDeclaredField("stoppedEarlier").apply { isAccessible = true }.get(d) as MutableList<Long>
        stopped.clear(); stopped.addAll(d.items.value.filter { it.state == com.filex.app.core.download.DlState.PAUSED }.map { it.id })
        PendingUploads.add(ctx, listOf(PendingUploads.Item(1, "IMG_0001.jpg", File(home, "IMG_0001.jpg").path, "/Photos"), PendingUploads.Item(1, "Scan.pdf", null, "/")))
    }

    /** A web server on the phone itself: the first part of a big file comes quickly, the rest slowly. */
    private class SlowServer : Thread("slow-server") {
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val port get() = socket.localPort
        @Volatile private var still = false
        fun pause() { still = true }
        fun go() { still = false }
        init { isDaemon = true }
        override fun run() { while (!socket.isClosed) { val s = runCatching { socket.accept() }.getOrNull() ?: return; thread(isDaemon = true) { runCatching { s.use(::serve) } } } }
        private fun serve(s: Socket) {
            val r = s.getInputStream().bufferedReader()
            val first = r.readLine() ?: return
            val size = if ("/big/" in first) 180L * 1024 * 1024 else 2_500_000L
            var from = 0L; var to = size - 1; var part = false
            while (true) {
                val l = r.readLine() ?: break
                if (l.isEmpty()) break
                if (l.startsWith("Range:", true)) { part = true; val (a, b) = l.substringAfter("bytes=").trim().split('-'); from = a.toLong(); if (b.isNotEmpty()) to = minOf(b.toLong(), to) }
            }
            val out = s.getOutputStream()
            if ("/missing/" in first) { out.write("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()); return }
            val range = if (part) "Content-Range: bytes $from-$to/$size\r\n" else ""
            out.write(("HTTP/1.1 ${if (part) "206 Partial Content" else "200 OK"}\r\nContent-Type: application/octet-stream\r\nContent-Length: ${to - from + 1}\r\nAccept-Ranges: bytes\r\n${range}ETag: \"tour\"\r\nConnection: close\r\n\r\n").toByteArray())
            val block = ByteArray(16 * 1024); var left = to - from + 1; val slowFrom = left * (35 + from % 40) / 100
            while (left > 0) {
                val n = minOf(left, block.size.toLong()).toInt()
                out.write(block, 0, n); left -= n
                if (size > 10_000_000 && left < slowFrom) { sleep(50); while (still) sleep(200) }
            }
        }
    }
}

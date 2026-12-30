package com.filex.app.ui.pdf.live

import android.os.Build
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.media.RecentEdits
import com.filex.app.core.ops.OpKind
import com.filex.app.core.ops.TaskContext
import com.filex.app.core.ops.TaskState
import com.filex.app.core.ops.TaskStatus
import com.filex.app.core.pdf.CompressPreset
import com.filex.app.core.pdf.LiveDoc
import com.filex.app.core.pdf.LiveJob
import com.filex.app.core.pdf.LiveLock
import com.filex.app.core.pdf.LiveOutput
import com.filex.app.core.pdf.PdfJob
import com.filex.app.core.pdf.PdfTools
import com.filex.app.ui.common.BalancedGrid
import com.filex.app.ui.common.FolderPickerDialog
import com.filex.app.ui.common.FxSwitchRow
import com.filex.app.ui.common.GridAction
import com.filex.app.ui.common.LocalLocate
import com.filex.app.ui.common.sheetSides
import com.filex.app.ui.pdf.PasswordField
import com.filex.app.ui.theme.Unfold
import com.filex.app.ui.theme.motionSpatial
import com.filex.app.util.Format
import com.filex.app.util.Intents
import com.filex.app.util.Outputs
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

private enum class Size(val label: String) { SAME("As it is"), SMALLER("Smaller"), SMALLEST("Smallest") }
private enum class Kind(val label: String, /** Of the one file it becomes; empty: a folder of them. */ val ext: String, val hint: String) {
    PDF("PDF", ".pdf", ""), JPG("JPG", "", "A folder with a picture of every page"), PNG("PNG", "", "A folder with a picture of every page, without any loss"), TEXT("Text", ".txt", "Only the words, without pictures and layout")
}

/**
 * Saving: name and folder, how big it may be, a password, or as pictures or text. Runs as a filex task that goes on when this is
 * closed; what came of it is said right here, with what one wants to do next. [only]: just these pages.
 */
@Composable
internal fun LiveSaveSheet(s: LiveSession, only: Set<Long>?, onDismiss: () -> Unit, onOpen: (String) -> Unit, onLeave: () -> Unit) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val cs = MaterialTheme.colorScheme
    val doc: LiveDoc = remember(s.doc, only) { if (only == null) s.doc else s.doc.copy(pages = s.doc.pages.filter { it.id in only }, bookmarks = s.doc.bookmarks?.filter { it.page in only }) }
    val locked = remember { s.used.firstOrNull { !it.password.isNullOrEmpty() } }
    val locate = LocalLocate.current
    var name by remember { mutableStateOf(s.name + if (only != null) "_pages" else if (s.sources.isEmpty()) "" else "_edited") }
    var dir by remember { mutableStateOf(Outputs.dir(Outputs.PDF).path) }
    var kind by remember { mutableStateOf(Kind.PDF) }
    var size by remember { mutableStateOf(Size.SAME) }
    var gray by remember { mutableStateOf(false) }
    // A protected PDF stays protected unless that's switched off.
    var lock by remember { mutableStateOf(locked != null) }
    var password by remember { mutableStateOf(locked?.password.orEmpty()) }
    var again by remember { mutableStateOf(locked?.password.orEmpty()) }
    var print by remember { mutableStateOf(true) }
    var copy by remember { mutableStateOf(true) }
    var change by remember { mutableStateOf(true) }
    var folders by remember { mutableStateOf(false) }
    var options by remember { mutableStateOf(false) }
    val tasks by graph.operations.tasks.collectAsState()
    val run = s.saveRun
    val running = run?.let { id -> tasks.firstOrNull { it.id == id } }

    DisposableEffect(s) { s.saveShown = true; onDispose { s.saveShown = false; s.saveEnd = null } }

    val nameError = PathUtils.validateName(name.trim())
    val lockError = if (!lock || kind != Kind.PDF) null else if (password.isEmpty()) "Enter a password" else if (password != again) "The passwords don't match" else null

    fun save() {
        // As chosen now: this can be closed and opened again while it's still saving.
        val what = kind; val into = File(dir)
        val base = name.trim().without(".pdf").without(what.ext).ifEmpty { "document" }
        val out = PdfTools.unique(into, base + what.ext)
        val saving = s.doc
        val files = s.sources.associate { it.id to it.still(it.plain) }
        val output = LiveOutput(
            shrink = when (size) { Size.SAME -> null; Size.SMALLER -> CompressPreset.BALANCED; Size.SMALLEST -> CompressPreset.SMALL },
            flatten = size == Size.SMALLEST, gray = gray, lock = if (lock && what == Kind.PDF) LiveLock(password, print, copy, change) else null,
        )
        val used = s.used
        val original = used.firstOrNull()?.file
        val title = s.name
        s.made = emptyList()
        val id = graph.operations.custom(OpKind.PDF, "Save ${if (what.ext.isEmpty()) base else out.name}", into.path, origin = "pdf") {
            val result = runInterruptible {
                if (!into.isDirectory) throw IllegalArgumentException("The folder doesn't exist any more")
                used.firstOrNull { it.stale }?.let { throw IllegalStateException("${it.file.name} was changed by another app since you opened it. Open it again to work on the new version.") }
                if (what == Kind.PDF) PdfTools.run(LiveJob(doc, files, output, title, original, out), this)
                else throughPdf(doc, files, output, title, this) { pdf ->
                    if (what == Kind.TEXT) PdfJob.ToText(pdf, out, null) else PdfJob.ToImages(pdf, 200, what == Kind.JPG, zip = false, pages = "", outDir = into, baseName = base, password = null)
                }
            }
            withContext(Dispatchers.Main) {
                s.made = result
                if (only == null && what == Kind.PDF) s.saved(saving)
            }
            if (!s.fromVault) result.filter { it.isFile }.forEach { RecentEdits.add(context, it.path, "pdf") }
            touched(into.path)
        }
        s.saving(id, graph.operations::awaitEnd, locate)
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.animateContentSize(motionSpatial()).verticalScroll(rememberScrollState()).sheetSides().padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val end = s.saveEnd
            if (end != null) { Ended(end, s.made, s, all = only == null, onOpen, onAgain = { s.saveEnd = null }, onDismiss = onDismiss, onLeave = onLeave); return@Column }
            Text(if (only != null) "Save ${doc.pages.size} page${if (doc.pages.size == 1) "" else "s"}" else "Save", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            if (run != null) {
                Text(running?.currentName?.ifEmpty { null } ?: "Saving…", style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val p = running?.progress
                if (p == null) LinearWavyProgressIndicator(Modifier.fillMaxWidth()) else LinearWavyProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                Row { Spacer(Modifier.weight(1f)); TextButton(onClick = { graph.operations.cancel(run) }) { Text("Cancel") } }
                return@Column
            }
            OutlinedTextField(
                name, { name = it }, Modifier.fillMaxWidth().onlyWhenTapped(), singleLine = true, label = { Text("Name") }, suffix = { if (kind.ext.isNotEmpty()) Text(kind.ext) }, isError = nameError != null,
                supportingText = nameError?.let { { Text(it) } }, shape = MaterialTheme.shapes.large,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Folder, null, tint = cs.primary)
                Spacer(Modifier.width(10.dp))
                Text(dir.removePrefix(StorageRoots.internal).ifEmpty { "Internal storage" }.removePrefix("/"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                TextButton(onClick = { folders = true }) { Text("Change") }
            }
            if (s.fromVault) Hint("This comes from your vault. The saved file won't be in it: anyone who gets to that folder can open it" + (if (kind == Kind.PDF) ", unless you protect it with a password." else "."))
            // What it'll be, in a few words; the choices only for those who want something else.
            val turn by animateFloatAsState(if (options) 180f else 0f, motionSpatial(), label = "turn")
            Surface(shape = RoundedCornerShape(20.dp), color = cs.surfaceContainerHigh) {
                Column(Modifier.fillMaxWidth()) {
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { options = !options }.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Tune, null, tint = cs.primary)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Options", style = MaterialTheme.typography.titleSmall)
                            val pdf = kind == Kind.PDF
                            Text(
                                lockError?.takeIf { !options } ?: listOfNotNull(
                                    if (pdf) "PDF" else if (kind == Kind.TEXT) "Text" else "${kind.label} pictures", if (pdf) size.label.lowercase() else null, if (gray && kind != Kind.TEXT) "black and white" else null,
                                    if (!pdf || !lock) null else if (locked != null && password == locked.password) "same password as the original" else "with a password",
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall, color = if (lockError != null && !options) cs.error else cs.onSurfaceVariant,
                            )
                        }
                        Icon(Icons.Rounded.ExpandMore, null, Modifier.graphicsLayer { rotationZ = turn })
                    }
                    Unfold(options) {
                        Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Segments(Kind.entries.map { Part(it, it.label) }, kind) { kind = it }
                            if (kind == Kind.PDF) {
                                Segments(Size.entries.map { Part(it, it.label) }, size) { size = it }
                                if (size != Size.SAME) Hint(if (size == Size.SMALLER) "The pictures inside get smaller. Text stays sharp and can be selected." else "Every page becomes a picture: smallest file, but the text can't be selected any more.")
                            } else Hint(kind.hint)
                            if (kind != Kind.TEXT) FxSwitchRow("Black and white", null, gray) { gray = it }
                            if (kind == Kind.PDF) {
                                FxSwitchRow("Protect with a password", if (locked != null && lock) "The same as the original" else "Nobody opens it without", lock) { lock = it }
                                Unfold(lock) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        PasswordField(password, "Password", next = true) { password = it }
                                        PasswordField(again, "Repeat password") { again = it }
                                        lockError?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
                                        FxSwitchRow("Allow printing", null, print) { print = it }
                                        FxSwitchRow("Allow copying text", null, copy) { copy = it }
                                        FxSwitchRow("Allow changes", null, change) { change = it }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            if (kind == Kind.PDF && locked != null && !lock) Hint("The original has a password. This copy opens without one.")
            if (doc.hides) Hint(if (kind == Kind.TEXT) "Pages with something blacked out are left out: they become pictures." else "What you blacked out is removed for good. Those pages become pictures.")
            Button(onClick = ::save, enabled = nameError == null && lockError == null, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Save") }
        }
    }
    if (folders) FolderPickerDialog(graph.fs, dir, onDismiss = { folders = false }, memoryKey = "pdf.live") { dir = it; folders = false }
}

private fun String.without(end: String) = if (end.isNotEmpty() && endsWith(end, ignoreCase = true)) dropLast(end.length) else this

/** Android 8 gives the first field of a new sheet the keyboard by itself, and that would cover the choices below it. */
@Composable
private fun Modifier.onlyWhenTapped(): Modifier {
    if (Build.VERSION.SDK_INT >= 28) return this
    var open by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(700); open = true }
    return focusProperties { canFocus = open }
}

/** What came of it. [all]: it was the whole document. */
@Composable
private fun Ended(t: TaskState, made: List<File>, s: LiveSession, all: Boolean, onOpen: (String) -> Unit, onAgain: () -> Unit, onDismiss: () -> Unit, onLeave: () -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val locate = LocalLocate.current
    val failed = t.status as? TaskStatus.Failed
    val ok = t.status == TaskStatus.Done && made.isNotEmpty()
    val first = made.firstOrNull()
    // How big it is, and how big the original was: that only says something about a PDF.
    val facts by produceState<Pair<Long, Long>?>(null, made) { value = withContext(Dispatchers.IO) { (made.sumOf { f -> if (f.isDirectory) f.listFiles()?.sumOf { it.length() } ?: 0L else f.length() }) to (if (all && first?.extension == "pdf") s.used.sumOf { it.look.size } else 0L) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Error, null, Modifier.size(32.dp), tint = if (ok) cs.primary else cs.error)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(if (ok) "Saved ${first?.name}" else if (failed != null) "It wasn't saved" else "Cancelled, nothing was saved", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
            val where = first?.parent?.removePrefix(StorageRoots.internal)?.removePrefix("/")?.ifEmpty { "Internal storage" }
            val text = if (ok) listOfNotNull(facts?.let { (now, before) -> Format.size(now) + if (before > 0 && now < before * 0.95) " (was ${Format.size(before)})" else "" }, where).joinToString(" · ") else failed?.message
            if (!text.isNullOrEmpty()) Text(text, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
    t.errors.distinct().forEach { Text(it, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant) }
    if (ok && first != null) {
        BalancedGrid(columns = 3) {
            GridAction("Show", { onDismiss(); locate?.invoke(first.path) }, icon = Icons.Rounded.FolderOpen, enabled = locate != null)
            if (first.extension == "pdf") GridAction("Open", { onOpen(first.path) }, icon = Icons.AutoMirrored.Rounded.OpenInNew)
            GridAction("Share", { Intents.share(context, made.flatMap { f -> if (f.isDirectory) f.listFiles()?.sorted().orEmpty().map { it.path } else listOf(f.path) }) }, icon = Icons.Rounded.Share)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(onClick = onDismiss) { Text("Keep editing") }
            Spacer(Modifier.weight(1f))
            if (!s.changed) Button(onClick = onLeave) { Text("Done") }
        }
    } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = onDismiss) { Text("Keep editing") }
        Spacer(Modifier.weight(1f))
        Button(onClick = onAgain) { Text("Try again") }
    }
}

/** Pictures of the pages, or their text: the PDF is made first and [then] turned into it, so it's exactly what would be in there. */
private fun throughPdf(doc: LiveDoc, files: Map<Int, File>, output: LiveOutput, title: String, task: TaskContext, then: (File) -> PdfJob): List<File> {
    val pdf = File(System.getProperty("java.io.tmpdir") ?: throw java.io.IOException("No temporary folder"), "filex_pages_${System.nanoTime()}.pdf")
    try {
        val job = then(pdf)
        PdfTools.run(LiveJob(doc, files, LiveOutput(gray = output.gray && job !is PdfJob.ToText), title, null, pdf), task)
        return PdfTools.run(job, task)
    } finally {
        pdf.delete()
    }
}

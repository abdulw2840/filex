package com.filex.app.ui.pdf

import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.rounded.Add
import androidx.compose.animation.animateContentSize
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalButton
import com.filex.app.ui.common.FilledField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.pdf.PdfInfo
import com.filex.app.core.pdf.PdfJob
import com.filex.app.core.pdf.PdfRender
import com.filex.app.core.pdf.PdfTool
import com.filex.app.core.pdf.PdfTools
import com.filex.app.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Everything one open tool shares: inputs, the input's password / page info, a renderable preview copy,
 * and where the result is saved. Tool panels add their own options and provide [factory].
 */
class PdfWorkspace(val tool: PdfTool, initial: List<File>, private val fallbackDir: String) {
    var inputs by mutableStateOf(initial)
    var password by mutableStateOf("")
    var info by mutableStateOf<PdfInfo?>(null)
    var infoError by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    /** Decrypted copy (or the input itself) that PdfRenderer can draw. */
    var preview by mutableStateOf<File?>(null)
    /** The decrypted copy filex made for [preview], if it made one: the only file here that is ever deleted. */
    private var madeCopy: File? = null

    private fun show(f: File?, copy: File?) {
        val old = madeCopy
        madeCopy = copy
        preview = f
        if (old != null && old != copy) old.delete()
    }
    var outDir by mutableStateOf(defaultDir())
    var outName by mutableStateOf(defaultName())
    /** True when the tool writes several files (split every N, PDF → images): name is a base name. */
    var folderMode by mutableStateOf(tool.folderOutput)
    /** What the one file it makes ends with; empty: a folder. */
    var ext by mutableStateOf(tool.outputExt)
    /** Comparing: the password of the second PDF, and that another one is being chosen in its place. */
    var passwordB by mutableStateOf("")
    var replaceB = false
    /** Set by the tool panel: builds the job, or throws IllegalArgumentException with a message for the user. */
    var factory: ((outFile: File, outDir: File, baseName: String) -> PdfJob)? = null

    val primary: File? get() = inputs.firstOrNull()
    val needsPassword get() = infoError != null && infoError!!.contains("password", true)

    /** Internal storage/FileX/PDF unless another folder is picked for this job. */
    fun defaultDir(): String = com.filex.app.util.Outputs.dir(com.filex.app.util.Outputs.PDF).path
    fun defaultName(): String = (inputs.firstOrNull()?.nameWithoutExtension ?: "document") + if (tool.suffix.isEmpty()) "" else "_" + tool.suffix

    fun inputsChanged(list: List<File>) {
        inputs = list
        password = ""
        outDir = defaultDir()
        outName = defaultName()
    }

    /** Final output file (never overwrites: adds " (1)" etc. when the name exists). */
    fun outFile(): File {
        val name = baseName().ifEmpty { defaultName() }
        return PdfTools.unique(File(outDir), if (ext.isEmpty()) name else "$name.$ext")
    }

    /** What was typed, without the ending filex adds. */
    fun baseName(): String = outName.trim().let { if (ext.isNotEmpty() && it.endsWith(".$ext", ignoreCase = true)) it.dropLast(ext.length + 1) else it }

    fun nameError(): String? = PathUtils.validateName(outName.trim())

    /** Reloads page info whenever the primary PDF or password changes. */
    @Composable
    fun Observe() {
        val f = primary
        // Decrypted preview copies are temporary: remove the last one when the tool closes.
        androidx.compose.runtime.DisposableEffect(Unit) {
            onDispose { show(null, null) }
        }
        LaunchedEffect(f, password) {
            if (f == null || !tool.pdfInput) {
                show(null, null)
                info = null; infoError = null; return@LaunchedEffect
            }
            loading = true
            var made: File? = null
            val res = try {
                withContext(Dispatchers.IO) {
                    runCatching {
                        val i = PdfTools.inspect(f, password.ifEmpty { null })
                        i to (if (i.encrypted) PdfTools.decryptedCopy(f, password.ifEmpty { null }) else f).also { if (it != f) made = it }
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Closed, or another PDF was chosen meanwhile: nobody else knows about the readable copy.
                made?.delete()
                throw e
            }
            loading = false
            res.onSuccess { (i, p) -> info = i; infoError = null; show(p, p.takeIf { it != f }) }
                .onFailure { show(null, null); info = null; infoError = it.message ?: "Can't read this PDF" }
        }
    }
}

private val renderLock = Mutex()

@Composable
fun PageThumb(file: File?, page: Int, widthPx: Int, modifier: Modifier, rotation: Int = 0) {
    val bmp by produceState<Bitmap?>(null, file, page, widthPx) {
        value = if (file == null) null else withContext(Dispatchers.IO) { renderLock.withLock { PdfRender.thumbnail(file, page, widthPx) } }
    }
    Box(modifier.background(Color.White), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b == null) LoadingIndicator(Modifier.size(24.dp))
        else Image(b.asImageBitmap(), null, Modifier.fillMaxSize().rotate(rotation.toFloat()), contentScale = ContentScale.Fit)
    }
}

@Composable
fun SectionCard(title: String, content: @Composable () -> Unit) = com.filex.app.ui.common.FxCard(title) { content() }

/** The chosen PDF with page count / size, a Change button and (when needed) a password field. */
@Composable
fun SingleInputCard(ws: PdfWorkspace, onPick: () -> Unit) {
    val text = ws.tool.textInput
    SectionCard(if (text) "Text file" else "Input PDF") {
        val f = ws.primary
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.errorContainer), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.PictureAsPdf, null, tint = MaterialTheme.colorScheme.onErrorContainer)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(f?.name ?: if (text) "No file chosen" else "No PDF chosen", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                val i = ws.info
                Text(
                    when {
                        f == null -> if (text) "Pick the text or Markdown file" else "Pick the PDF to work on"
                        text -> Format.size(f.length())
                        ws.loading -> "Reading…"
                        i != null -> "${i.pages} pages · ${Format.size(f.length())}" + if (i.encrypted) " · password-protected" else ""
                        else -> ws.infoError ?: ""
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = if (ws.infoError != null && ws.info == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (f != null) FilledTonalButton(onClick = onPick) { Text("Change") }
        }
        if (f == null) androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            androidx.compose.material3.FilledTonalButton(onClick = onPick, modifier = Modifier.height(48.dp)) {
                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Add, null)
                Spacer(Modifier.width(8.dp)); Text(if (text) "Choose file" else "Choose PDF")
            }
        }
        if (ws.needsPassword || ws.info?.encrypted == true) PasswordField(ws.password, "PDF password") { ws.password = it }
    }
}

/** [next]: another field follows, and the keyboard goes on to it (it may well cover that one). */
@Composable
fun PasswordField(value: String, label: String, next: Boolean = false, onChange: (String) -> Unit) {
    FilledField(
        value, onChange, singleLine = true, label = { Text(label) },
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = if (next) ImeAction.Next else ImeAction.Done), modifier = Modifier.fillMaxWidth(),
    )
}

/** Output name + folder with Browse (used inside the Save-as dialog). */
@Composable
fun OutputFields(ws: PdfWorkspace, onBrowse: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        val ext = ws.ext
        val err = ws.nameError()
        FilledField(
            ws.outName, { ws.outName = it }, singleLine = true,
            label = { Text(if (ws.folderMode) "Base name" else "File name") },
            suffix = { if (!ws.folderMode && ext.isNotEmpty()) Text(".$ext") },
            isError = err != null, supportingText = err?.let { { Text(it) } },
            modifier = Modifier.fillMaxWidth(),
        )
        androidx.compose.material3.Surface(
            onClick = onBrowse, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.fillMaxWidth(),
        ) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.FolderOpen, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text("Save to", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        com.filex.app.core.fs.StorageRoots.shown(ws.outDir), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.MiddleEllipsis,
                    )
                }
                Spacer(Modifier.width(12.dp))
                Text("Change", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
        if (ws.folderMode) Text("Several files will be created, named after this.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun Thumb(file: File?, page: Int, width: Dp, height: Dp, rotation: Int = 0) =
    PageThumb(file, page, 220, Modifier.size(width, height).clip(RoundedCornerShape(8.dp)), rotation)

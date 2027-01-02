package com.filex.app.ui.pdf.live

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.InsertPageBreak
import androidx.compose.material.icons.rounded.PictureAsPdf
import com.filex.app.ui.common.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import com.filex.app.ui.common.ModalBottomSheet
import com.filex.app.ui.common.FilledField
import com.filex.app.ui.common.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.filex.app.core.pdf.Face
import com.filex.app.core.pdf.FieldKey
import com.filex.app.core.pdf.FieldKind
import com.filex.app.core.pdf.LiveFonts
import com.filex.app.core.pdf.LiveInfo
import com.filex.app.core.pdf.LivePicture
import com.filex.app.core.pdf.LiveSign
import com.filex.app.core.pdf.LiveText
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfEdits
import com.filex.app.core.pdf.PdfTools
import com.filex.app.core.pdf.Trail
import com.filex.app.ui.common.BalancedGrid
import com.filex.app.ui.common.FxSwitchRow
import com.filex.app.ui.common.GridAction
import com.filex.app.ui.common.OptionGrid
import com.filex.app.ui.common.sheetSides
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.roundToInt

/** Typing a text that's on the page: the letters appear there as they're typed. Sits right above the keyboard. [low]: there's hardly any room above that. */
@Composable
internal fun TypingBar(s: LiveSession, id: Long, low: Boolean, modifier: Modifier = Modifier) {
    val t = s.doc.mark(s.current, id) as? LiveText ?: return
    val focus = remember { FocusRequester() }
    var value by remember(id) { mutableStateOf(TextFieldValue(t.text, TextRange(t.text.length))) }
    val free = remember(id) { t.wrap == 0f }
    val fresh = remember(id) { t.text.isEmpty() }
    LaunchedEffect(id) { runCatching { focus.requestFocus() } }
    Surface(modifier, color = com.filex.app.ui.theme.LocalSolid.current.surfaceContainerHigh, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), shadowElevation = 8.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (!low) Dots(listOf(0xFF000000, 0xFF1565C0, 0xFFD32F2F, 0xFF2E7D32, 0xFF6A1B9A, 0xFFFFFFFF).map { it.toInt() }, t.color) { s.textColor = it; s.liveReplace(t.copy(color = it)) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilledField(
                    value, { value = it; s.type(t, it.text, free, fresh) }, Modifier.weight(1f).focusRequester(focus),
                    placeholder = { Text("Type your text") }, maxLines = if (low) 1 else 4, container = com.filex.app.ui.theme.LocalSolid.current.surfaceContainerHighest,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                )
                Spacer(Modifier.width(8.dp))
                FilledIconButton(onClick = { s.finishTyping() }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Check, "Done") }
            }
        }
    }
}

/** Answering a field of a form, with the way to the one before and after it. */
@Composable
internal fun AnswerBar(s: LiveSession, from: PageFrom.Pdf, spot: PdfEdits.Spot, low: Boolean, onSpot: (PageFrom.Pdf, PdfEdits.Spot) -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    val key = FieldKey(from.source, spot.field.name)
    val focus = remember { FocusRequester() }
    val now = s.answerOf(from.source, spot)
    var value by remember(key) { mutableStateOf(TextFieldValue(now, TextRange(now.length))) }
    LaunchedEffect(key) { if (spot.field.kind == FieldKind.TEXT) runCatching { focus.requestFocus() } }
    // Fields to type or choose in, in the order they are on the pages.
    val all = remember(s.doc.pages, s.spots.size) {
        s.doc.pages.mapNotNull { it.from as? PageFrom.Pdf }.flatMap { f -> s.spots[f].orEmpty().filter { it.field.kind == FieldKind.TEXT || it.field.kind == FieldKind.CHOICE }.map { f to it } }
    }
    val at = all.indexOfFirst { it.first == from && it.second.field.name == spot.field.name }
    fun go(to: Int) {
        s.settle()
        val (f, x) = all.getOrNull(to) ?: return onDone()
        s.doc.pages.firstOrNull { it.from == f }?.let { if (it.id != s.current) s.show(it.id) }
        onSpot(f, x)
    }
    val line = @Composable { m: Modifier ->
        FilledField(
            value, { value = it; s.answer(key, it.text) }, m.focusRequester(focus), label = { Text(spot.field.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            singleLine = !spot.field.multiline, maxLines = if (spot.field.multiline && !low) 4 else 1, container = com.filex.app.ui.theme.LocalSolid.current.surfaceContainerHighest,
            keyboardOptions = KeyboardOptions(imeAction = if (spot.field.multiline) ImeAction.Default else ImeAction.Next), keyboardActions = KeyboardActions(onNext = { go(at + 1) }),
        )
    }
    Surface(modifier, color = com.filex.app.ui.theme.LocalSolid.current.surfaceContainerHigh, shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp), shadowElevation = 8.dp) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 12.dp, vertical = if (low) 6.dp else 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (spot.field.kind == FieldKind.CHOICE) {
                Text(spot.field.label, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.titleSmall)
                Column(Modifier.heightIn(max = if (low) 130.dp else 220.dp).verticalScroll(rememberScrollState())) {
                    OptionGrid(listOf("" to "None") + spot.field.options.map { it to it }, now, columns = if (low) 4 else 2) { s.answer(key, it); s.settle() }
                }
            } else if (!low) line(Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { go(at - 1) }, enabled = at > 0) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, "Previous field") }
                Text(if (at >= 0) "${at + 1} of ${all.size}" else "", style = MaterialTheme.typography.labelMedium)
                IconButton(onClick = { go(at + 1) }, enabled = at in 0 until all.size - 1) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, "Next field") }
                if (low && spot.field.kind != FieldKind.CHOICE) line(Modifier.weight(1f).padding(horizontal = 8.dp)) else Spacer(Modifier.weight(1f))
                Button(onClick = { s.settle(); onDone() }) { Text("Done") }
            }
        }
    }
}

/** Where new pages come from. [where]: "after page 3". */
@Composable
internal fun AddSheet(where: String, onDismiss: () -> Unit, onPdf: () -> Unit, onPictures: () -> Unit, onBlank: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.sheetSides().padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Add pages $where", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            BalancedGrid {
                GridAction("Another PDF", onPdf, icon = Icons.Rounded.PictureAsPdf)
                GridAction("Pictures", onPictures, icon = Icons.Rounded.AddPhotoAlternate)
                GridAction("Empty page", onBlank, icon = Icons.Rounded.InsertPageBreak)
            }
        }
    }
}

/** Title, author and so on, as other apps and searches show them. */
@Composable
internal fun InfoDialog(s: LiveSession, onDismiss: () -> Unit) {
    val first = s.sources.firstOrNull()
    val file by produceState<LiveInfo?>(null, first) {
        value = first?.let { f -> withContext(Dispatchers.IO) { runCatching { PdfTools.inspect(f.still(f.plain)).let { LiveInfo(it.title, it.author, it.subject, it.keywords) } }.getOrNull() } } ?: LiveInfo("", "", "", "")
    }
    val start = s.doc.info ?: file
    var now by remember(start) { mutableStateOf(start) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Details") },
        text = {
            val n = now
            if (n == null) LoadingIndicator()
            else Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledField(n.title, { now = n.copy(title = it) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Title") })
                FilledField(n.author, { now = n.copy(author = it) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Author") })
                FilledField(n.subject, { now = n.copy(subject = it) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Subject") })
                FilledField(n.keywords, { now = n.copy(keywords = it) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Keywords") })
                Hint("Written into the PDF: anyone who gets it can read this.")
            }
        },
        confirmButton = { TextButton(onClick = { now?.let { n -> if (n != start) s.edit { it.copy(info = n) } }; onDismiss() }) { Text("Done") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

// ------------------------------------------------------------------------------------------------ signatures

/** A signature that was kept, as it was drawn. Only on this phone, in filex's own folder. */
internal data class KeptSign(val lines: List<Trail>, val ratio: Float, val pen: Float, val color: Int)

internal object KeptSigns {
    private const val MAX = 6
    private fun file(app: android.content.Context) = File(app.filesDir, "signatures.json")

    fun read(app: android.content.Context): List<KeptSign> = runCatching {
        val a = JSONArray(file(app).readText())
        List(a.length()) { i ->
            val o = a.getJSONObject(i)
            val l = o.getJSONArray("lines")
            KeptSign(
                List(l.length()) { k -> l.getJSONArray(k).let { x -> Trail(FloatArray(x.length()) { x.getDouble(it).toFloat() }) } },
                o.getDouble("ratio").toFloat(), o.getDouble("pen").toFloat(), o.getInt("color"),
            )
        }
    }.getOrDefault(emptyList())

    fun write(app: android.content.Context, all: List<KeptSign>) {
        val a = JSONArray()
        for (k in all.take(MAX)) a.put(JSONObject().put("ratio", k.ratio).put("pen", k.pen).put("color", k.color).put("lines", JSONArray().apply { k.lines.forEach { t -> put(JSONArray().apply { for (x in t.xy) put(x) }) } }))
        val f = file(app)
        val tmp = File(f.path + ".new")
        tmp.writeText(a.toString())
        tmp.renameTo(f)
    }
}

/** The lines drawn on a pad [w] × [h] pixels, as a signature of their own size; null when there's nothing. */
internal fun signOf(lines: List<List<Offset>>, penPx: Float, color: Int): KeptSign? {
    val all = lines.flatten()
    if (all.isEmpty()) return null
    val m = penPx
    val l = all.minOf { it.x } - m; val t = all.minOf { it.y } - m
    val w = (all.maxOf { it.x } + m - l).coerceAtLeast(1f); val h = (all.maxOf { it.y } + m - t).coerceAtLeast(1f)
    return KeptSign(lines.filter { it.isNotEmpty() }.map { p -> Trail(FloatArray(p.size * 2) { i -> if (i % 2 == 0) (p[i / 2].x - l) / w else (p[i / 2].y - t) / w }) }, h / w, penPx / w, color)
}

/** A signature cut out of a photo; [ink] null: there was none in it. */
private class CutOut(val ink: Bitmap?)

private enum class SignBy(val label: String) { DRAW("Draw"), TYPE("Type"), PHOTO("Photo") }

/** Making a signature, or taking one that was kept. [onPhoto] picks a picture of one; [photo] is what was picked. */
@Composable
internal fun SignSheet(s: LiveSession, photo: File?, onPhoto: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val kept = remember { mutableStateListOf<KeptSign>() }
    LaunchedEffect(Unit) { kept += withContext(Dispatchers.IO) { KeptSigns.read(context) } }
    val lines = remember { mutableStateListOf<List<Offset>>() }
    var line by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var pad by remember { mutableIntStateOf(1) }
    var color by remember { mutableIntStateOf(0xFF0D47A1.toInt()) }
    var pen by remember { mutableFloatStateOf(0.011f) }
    var keep by remember { mutableStateOf(true) }
    var by by remember { mutableStateOf(if (photo != null) SignBy.PHOTO else SignBy.DRAW) }
    var typed by remember { mutableStateOf("") }
    // Null: still at work. No ink in it: there was none to be found.
    val cut by produceState<CutOut?>(null, photo, color) { value = null; value = photo?.let { withContext(Dispatchers.IO) { CutOut(runCatching { cutOut(it, color) }.getOrNull()) } } }
    val hand = Face.HAND in LiveFonts.available
    val turn = -(s.page?.turn ?: 0).toFloat()

    fun place(k: KeptSign) {
        val at = s.middle()
        s.put(LiveSign(s.id(), at.x, at.y, turn, k.lines, k.ratio, minOf(0.35f, 0.25f / k.ratio.coerceAtLeast(0.01f)), k.color, k.pen))
        onDismiss()
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.verticalScroll(rememberScrollState()).sheetSides().padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Signature", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            if (kept.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                kept.forEach { k ->
                    Box {
                        Box(Modifier.size(132.dp, 72.dp).clip(RoundedCornerShape(16.dp)).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp)).clickable { place(k) }) {
                            Canvas(Modifier.fillMaxSize().padding(10.dp)) {
                                val w = minOf(size.width, size.height / k.ratio)
                                s.painter.draw(drawContext.canvas.nativeCanvas, LiveSign(0, size.width / 2 / w, size.height / 2 / w, 0f, k.lines, k.ratio, 1f, k.color, k.pen), w)
                            }
                        }
                        IconButton(onClick = { kept.remove(k); val left = kept.toList(); s.scope.launch(Dispatchers.IO) { KeptSigns.write(context, left) } }, modifier = Modifier.align(Alignment.TopEnd).size(32.dp)) {
                            Icon(Icons.Rounded.Close, "Forget this signature", Modifier.size(16.dp), tint = Color.DarkGray)
                        }
                    }
                }
            }
            OptionGrid(SignBy.entries.filter { it != SignBy.TYPE || hand }.map { it to it.label }, by, columns = 3) { by = it; if (it == SignBy.PHOTO && photo == null) onPhoto() }
            when (by) {
                SignBy.DRAW -> Box(
                    Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(20.dp)).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                        .onSizeChanged { pad = it.width.coerceAtLeast(1) },
                ) {
                    Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
                        // Every touch counts from its first point: a tap is the dot on an i. The sheet doesn't move with it.
                        awaitEachGesture {
                            val down = awaitFirstDown(); down.consume()
                            val pts = arrayListOf(down.position)
                            line = pts.toList()
                            while (true) {
                                val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                c.historical.forEach { pts += it.position }
                                if (c.pressed) pts += c.position
                                c.consume()
                                line = pts.toList()
                                if (!c.pressed) break
                            }
                            lines += pts.toList()
                            line = emptyList()
                        }
                    }) {
                        signOf(lines + listOf(line).filter { it.isNotEmpty() }, pen * size.width, color)?.let { k ->
                            // Drawn in place: back from the signature's own size to the pad's.
                            val all = (lines + listOf(line)).flatten()
                            val l = all.minOf { it.x } - pen * size.width; val t = all.minOf { it.y } - pen * size.width
                            val w = pen * size.width / k.pen
                            s.painter.draw(drawContext.canvas.nativeCanvas, LiveSign(0, (l + w / 2) / w, (t + w * k.ratio / 2) / w, 0f, k.lines, k.ratio, 1f, color, k.pen), w)
                        }
                    }
                    if (lines.isEmpty() && line.isEmpty()) Text("Sign here", Modifier.align(Alignment.Center), color = Color.LightGray, style = MaterialTheme.typography.titleMedium)
                }
                SignBy.TYPE -> FilledField(typed, { typed = it.replace("\n", "") }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Your name") }, shape = MaterialTheme.shapes.large,
                    textStyle = androidx.compose.ui.text.TextStyle(fontFamily = androidx.compose.ui.text.font.FontFamily(LiveFonts.typeface(Face.HAND)), fontSize = 30.sp, color = MaterialTheme.colorScheme.onSurface))
                SignBy.PHOTO -> Box(
                    Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(20.dp)).background(Color.White).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp)).clickable(onClick = onPhoto),
                    contentAlignment = Alignment.Center,
                ) {
                    val c = cut
                    when {
                        c?.ink != null -> Image(c.ink.asImageBitmap(), "Your signature, cut out", Modifier.fillMaxSize().padding(12.dp), contentScale = ContentScale.Fit)
                        c != null -> Text("No ink found in this photo. Take it closer, on plain paper and in good light.", Modifier.padding(24.dp), color = Color.Gray, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        photo != null -> LoadingIndicator()
                        else -> Text("Choose a photo of your signature on white paper", Modifier.padding(24.dp), color = Color.Gray, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
            Dots(listOf(0xFF0D47A1, 0xFF000000, 0xFFC62828).map { it.toInt() }, color) { color = it }
            if (by == SignBy.DRAW) FxSwitchRow("Keep it for next time", "Only on this phone", keep) { keep = it }
            if (by == SignBy.PHOTO) Hint("The paper is taken away, only the ink stays.")
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                if (by == SignBy.DRAW) {
                    TextButton(enabled = lines.isNotEmpty(), onClick = { lines.removeAt(lines.lastIndex) }) { Text("Undo") }
                    TextButton(enabled = lines.isNotEmpty(), onClick = { lines.clear() }) { Text("Clear") }
                } else if (by == SignBy.PHOTO) TextButton(onClick = onPhoto) { Text(if (photo == null) "Choose" else "Another photo") }
                Spacer(Modifier.weight(1f))
                Button(
                    enabled = when (by) { SignBy.DRAW -> lines.isNotEmpty(); SignBy.TYPE -> typed.isNotBlank(); SignBy.PHOTO -> cut?.ink != null },
                    onClick = {
                        val at = s.middle()
                        when (by) {
                            SignBy.DRAW -> signOf(lines.toList(), pen * pad, color)?.let { k ->
                                // Not this sheet's job to finish: it's closed in a moment.
                                if (keep) { val all = listOf(k) + kept; s.scope.launch(Dispatchers.IO) { KeptSigns.write(context, all) } }
                                place(k)
                            }
                            SignBy.TYPE -> { s.put(LiveText(s.id(), at.x, at.y, turn, typed.trim(), 0.075f, color, Face.HAND)); onDismiss() }
                            SignBy.PHOTO -> cut?.ink?.let { b ->
                                if (photo != null && com.filex.app.core.vault.Vault.isCopy(context, photo.path)) s.fromVaultNow()
                                s.scope.launch {
                                    val f = s.keepPicture(b)
                                    val ratio = b.height.toFloat() / b.width
                                    s.put(LivePicture(s.id(), at.x, at.y, turn, f.path, minOf(0.35f, 0.25f / ratio), ratio))
                                }
                                onDismiss()
                            }
                        }
                    },
                ) { Text("Put it on the page") }
            }
        }
    }
}

/**
 * Ink on paper, without the paper: what's clearly darker than the paper around it stays, in [color], the rest becomes
 * see-through. Compared with its surroundings, so a shadow across the photo doesn't matter. Null: no ink found.
 */
internal fun cutOut(photo: File, color: Int): Bitmap? {
    val src = PdfTools.decodeSampled(photo, 1200) ?: return null
    val w = src.width; val h = src.height
    val px = IntArray(w * h)
    (if (src.config == Bitmap.Config.ARGB_8888) src else src.copy(Bitmap.Config.ARGB_8888, false)).getPixels(px, 0, w, 0, 0, w, h)
    src.recycle()
    val out = inkOf(px, w, h, color)
    var l = w; var t = h; var r = -1; var b = -1
    for (y in 0 until h) for (x in 0 until w) if ((out[y * w + x] ushr 24) > 110) { if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y }
    if (r - l < 4 || b - t < 4) return null
    val m = maxOf(4, (r - l) / 40)
    l = maxOf(0, l - m); t = maxOf(0, t - m); r = minOf(w - 1, r + m); b = minOf(h - 1, b + m)
    return Bitmap.createBitmap(out, t * w + l, w, r - l + 1, b - t + 1, Bitmap.Config.ARGB_8888)
}

/** Each dot of [px] as ink of [color], as solid as it's darker than the paper around it. */
internal fun inkOf(px: IntArray, w: Int, h: Int, color: Int): IntArray {
    val lum = IntArray(w * h) { i -> val c = px[i]; ((c shr 16 and 0xFF) * 77 + (c shr 8 and 0xFF) * 151 + (c and 0xFF) * 28) shr 8 }
    // Sums over everything above and left of each dot: the average of any square is four look-ups.
    val sum = LongArray((w + 1) * (h + 1))
    for (y in 0 until h) { var row = 0L; for (x in 0 until w) { row += lum[y * w + x]; sum[(y + 1) * (w + 1) + x + 1] = sum[y * (w + 1) + x + 1] + row } }
    val reach = maxOf(8, minOf(w, h) / 9)
    val rgb = color and 0xFFFFFF
    return IntArray(w * h) { i ->
        val x = i % w; val y = i / w
        val x0 = maxOf(0, x - reach); val x1 = minOf(w, x + reach + 1); val y0 = maxOf(0, y - reach); val y1 = minOf(h, y + reach + 1)
        val total = sum[y1 * (w + 1) + x1] - sum[y0 * (w + 1) + x1] - sum[y1 * (w + 1) + x0] + sum[y0 * (w + 1) + x0]
        val around = total.toFloat() / ((x1 - x0) * (y1 - y0))
        val darker = 1f - lum[i] / around.coerceAtLeast(1f)
        val a = ((darker - 0.14f) / 0.22f).coerceIn(0f, 1f)
        ((a * 255).roundToInt() shl 24) or rgb
    }
}

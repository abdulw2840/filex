package com.filex.app.ui.pdf.live

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatAlignLeft
import androidx.compose.material.icons.automirrored.rounded.FormatAlignRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.FormatAlignCenter
import androidx.compose.material.icons.rounded.HorizontalRule
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import com.filex.app.ui.common.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.filex.app.core.pdf.Anchor
import com.filex.app.core.pdf.BandStyle
import com.filex.app.core.pdf.LiveBand
import com.filex.app.core.pdf.LiveDoc
import com.filex.app.core.pdf.LiveHide
import com.filex.app.core.pdf.LiveInk
import com.filex.app.core.pdf.LiveLayers
import com.filex.app.core.pdf.LiveLines
import com.filex.app.core.pdf.LiveNumbers
import com.filex.app.core.pdf.LiveShape
import com.filex.app.core.pdf.LiveTone
import com.filex.app.core.pdf.Margins
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfSearch
import com.filex.app.core.pdf.PdfTools
import com.filex.app.core.pdf.ShapeKind
import com.filex.app.core.pdf.Tone
import com.filex.app.core.pdf.WatermarkSpec
import com.filex.app.ui.theme.LocalMotion
import com.filex.app.ui.theme.motionSpatial
import kotlin.math.roundToInt

internal val inks = listOf(0xFF000000, 0xFF1565C0, 0xFFD32F2F, 0xFF2E7D32, 0xFF6A1B9A, 0xFFEF6C00, 0xFFFFFFFF).map { it.toInt() }
internal val markers = listOf(0xFFFFEB3B, 0xFFA5F26B, 0xFF7FD8FF, 0xFFFFA6C9, 0xFFFFC46B, 0xFFD0B3FF).map { it.toInt() }
internal val covers = listOf(0xFF000000, 0xFFFFFFFF).map { it.toInt() }

/**
 * Everything below the page, or beside it ([side]) where the screen is wider than high: the tools, the open tool's
 * options, or those of the thing that's selected.
 */
@Composable
internal fun LiveBottom(s: LiveSession, stage: LiveStage, does: LiveActions, side: Boolean = false) {
    // While a text is typed, everything about it is right above the keyboard.
    val what: Any = s.tool ?: if (s.selection != null && s.typing == null && s.focused) "thing" else "tools"
    // The keyboard only pushes this up for a field in here.
    var writing by remember { mutableStateOf(false) }
    val motion = LocalMotion.current
    // A card with the table around it, not a strip: it grows from the row of tools to a tool's options and back.
    Surface(
        Modifier.onFocusChanged { writing = it.hasFocus }.navigationBarsPadding().then(if (writing) Modifier.imePadding() else Modifier)
            .padding(start = if (side) 0.dp else 10.dp, end = 10.dp, top = if (side) 10.dp else 4.dp, bottom = 8.dp)
            .then(if (side) Modifier.width(340.dp).fillMaxHeight() else Modifier.fillMaxWidth()),
        shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        AnimatedContent(
            what,
            if (side) Modifier.fillMaxSize() else Modifier.fillMaxWidth().animateContentSize(motionSpatial()),
            transitionSpec = { fadeIn(if (motion) EnterFade else snap()) togetherWith fadeOut(if (motion) ExitFade else snap()) }, contentKey = { it }, label = "panel",
        ) { now ->
            when (now) {
                is LiveTool -> ToolPanel(s, stage, now, does, side)
                "thing" -> s.selection?.let { ThingPanel(s, it, side) } ?: Spacer(Modifier.fillMaxWidth().heightIn(min = 92.dp))
                else -> Tools(s, does, side)
            }
        }
    }
}

private val EnterFade = androidx.compose.animation.core.tween<Float>(180, 40)
private val ExitFade = androidx.compose.animation.core.tween<Float>(90)

/** Thickness feels even when it grows by the square: the thin end needs the finer steps. */
internal fun toSlider(v: Float) = kotlin.math.sqrt((v / 0.06f).coerceIn(0f, 1f))
internal fun fromSlider(v: Float) = (v * v * 0.06f).coerceAtLeast(0.0008f)
internal fun percent(v: Float) = "${(v * 100).roundToInt()}%"

/** The header of a tool: cancelling takes back what it did. */
@Composable
private fun ToolHead(s: LiveSession, does: LiveActions, tool: LiveTool, middle: @Composable () -> Unit) = PanelHead(
    tool.title, onCancel = { if (tool == LiveTool.CROP) does.finishCrop(false) else s.leaveTool(keep = false) },
    onDone = { if (tool == LiveTool.CROP) does.finishCrop(true) else s.leaveTool(keep = true) }, middle = middle,
)

@Composable
private fun ToolPanel(s: LiveSession, stage: LiveStage, tool: LiveTool, does: LiveActions, side: Boolean) {
    Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
        val head = @Composable { middle: @Composable () -> Unit -> ToolHead(s, does, tool, middle) }
        val body = @Composable { content: @Composable ColumnScope.() -> Unit -> PanelBody(side, content) }
        when (tool) {
            LiveTool.ENHANCE -> EnhancePanel(s, head, body)
            LiveTool.DRAW -> DrawPanel(s, head, body)
            LiveTool.MARK -> MarkPanel(s, head, body)
            LiveTool.SHAPE -> ShapePanel(s, head, body)
            LiveTool.HIDE -> HidePanel(s, head, body)
            LiveTool.CROP -> CropPanel(s, stage, head, body)
            LiveTool.WATERMARK -> WatermarkPanel(s, does, head, body)
            LiveTool.NUMBERS -> NumbersPanel(s, head, body)
            LiveTool.LINES -> LinesPanel(s, head, body)
            LiveTool.FORM -> head { PanelHint("Tap a field to fill it in") }
        }
    }
}

private typealias Head = @Composable (@Composable () -> Unit) -> Unit
private typealias Body = @Composable (@Composable ColumnScope.() -> Unit) -> Unit

/** For this page only or for all of them. */
private val scopes = listOf(Part(false, "This page"), Part(true, "All pages"))

// ------------------------------------------------------------------------------------------------ enhance

@Composable
private fun EnhancePanel(s: LiveSession, head: Head, body: Body) {
    val p = s.page ?: return
    val t = p.tone
    val pages = s.doc.pages.filter { it.from !is PageFrom.Blank }
    val same = pages.all { it.tone == t }
    // Asked for, and still so: after "Undo", or on a page that looks different, it's about one page again.
    var asked by remember { mutableStateOf(same && t != null) }
    // Asked for on a page without a look: the others keep theirs until one is chosen here.
    var waiting by remember(p.id, t) { mutableStateOf(false) }
    val all = asked && (same || waiting)
    fun LiveDoc.with(look: LiveTone?, everywhere: Boolean) = change(if (everywhere) pages.map { it.id }.toSet() else setOf(p.id)) { it.copy(tone = look) }
    head {
        if (pages.size > 1 && p.from !is PageFrom.Blank) Segments(scopes, all) { on -> asked = on; waiting = on && t == null; if (on && t != null) s.edit { it.with(t, true) } }
        else PanelHint(if (p.from is PageFrom.Blank) "This page is empty" else "Choose a look")
    }
    if (p.from is PageFrom.Blank) return
    body {
        // Nobody has looked yet: then there may be one.
        val none = s.renderer.photos(p.from)?.isEmpty() == true
        val photos = setOf(Tone.BRIGHT, Tone.PAPER)
        Looks(t?.kind, if (none && !all) photos else emptySet(), { k -> s.edit { it.with(k?.let { LiveTone(it) }, all) } }) { look, m ->
            SmallPage(s, p.copy(tone = look?.let { LiveTone(it) }), s.index, m)
        }
        if (t == null || none && !all && t.kind in photos) Box(Modifier.fillMaxWidth().heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
            PanelHint(if (t != null) "No photo on this page, so it stays as it is" else if (all) "Choose a look for all pages" else if (none) "No photo on this page: only Black & white changes it" else "Makes dim photos and scans easier to read")
        } else SlideRow("Strength", percent(t.strength), t.strength, 0.2f..1f, s::settle) { v ->
            val step = (v * 20).roundToInt() / 20f
            s.live { it.with(t.copy(strength = step), all) }
        }
    }
}

// ------------------------------------------------------------------------------------------------ drawing

@Composable
private fun DrawPanel(s: LiveSession, head: Head, body: Body) {
    head { Segments(listOf(Part(false, "Pen"), Part(true, "Eraser")), s.eraser) { s.eraser = it } }
    body {
        if (s.eraser) Box(Modifier.fillMaxWidth().height(100.dp), contentAlignment = Alignment.Center) { PanelHint("Wipe over a line to remove it. Two fingers zoom.") }
        else {
            Dots(inks, s.penColor) { s.penColor = it }
            SlideRow("Thickness", percent(toSlider(s.penWidth)), toSlider(s.penWidth), 0.06f..1f, {}) { s.penWidth = fromSlider(it) }
        }
    }
}

/** What was marked a moment ago changes along. */
@Composable
private fun MarkPanel(s: LiveSession, head: Head, body: Body) {
    val band = s.selection as? LiveBand
    val free = s.selection as? LiveInk
    val style = band?.style ?: s.markStyle
    head {
        Segments(BandStyle.entries.map { Part(it, it.label) }, style) { st ->
            // Each kind has colours that suit it: light to mark with, strong for a line.
            val other = (st == BandStyle.MARK) != (style == BandStyle.MARK)
            if (other) s.markColor = if (st == BandStyle.MARK) markers[0] else inks[2]
            s.markStyle = st
            if (band != null) s.replace(band.copy(style = st, color = if (other) s.markColor else band.color))
        }
    }
    body {
        Dots(if (style == BandStyle.MARK) markers else inks.dropLast(1), band?.color ?: free?.color ?: s.markColor) { c ->
            s.markColor = c
            if (band != null) s.replace(band.copy(color = c)) else if (free != null) s.replace(free.copy(color = c))
        }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Toggle("Freehand", s.freehand) { s.freehand = it }
            Hint(if (s.freehand) "Goes exactly where your finger goes" else "Follows the words of the text", Modifier.weight(1f).padding(start = 8.dp))
        }
    }
}

private fun icon(k: ShapeKind) = when (k) {
    ShapeKind.BOX -> Icons.Rounded.CropSquare; ShapeKind.CIRCLE -> Icons.Rounded.RadioButtonUnchecked; ShapeKind.LINE -> Icons.Rounded.HorizontalRule
    ShapeKind.ARROW -> Icons.Rounded.NorthEast; ShapeKind.TICK -> Icons.Rounded.Check; ShapeKind.CROSS -> Icons.Rounded.Close
}

/** Only these have an inside. */
internal fun fills(k: ShapeKind) = k == ShapeKind.BOX || k == ShapeKind.CIRCLE

/** What was drawn a moment ago changes along. */
@Composable
private fun ShapePanel(s: LiveSession, head: Head, body: Body) {
    val m = s.selection as? LiveShape
    head { Segments(ShapeKind.entries.map { Part(it, it.label, icon(it)) }, s.shape) { s.shape = it; s.selected = null } }
    body {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Hint("Drag on the page to draw it, or tap to place it", Modifier.weight(1f))
            Toggle("Filled", if (m != null) m.fill != null else s.shapeFilled, enabled = fills(m?.kind ?: s.shape)) { on -> s.shapeFilled = on; if (m != null) s.replace(m.copy(fill = if (on) m.color else null)) }
        }
        Dots(inks, m?.color ?: s.shapeColor) { c -> s.shapeColor = c; if (m != null) s.replace(m.copy(color = c, fill = m.fill?.let { c })) }
        val line = m?.line ?: s.shapeLine
        SlideRow("Thickness", percent(toSlider(line)), toSlider(line), 0.06f..1f, s::settle) { v -> s.shapeLine = fromSlider(v); if (m != null) s.liveReplace(m.copy(line = fromSlider(v))) }
    }
}

// ------------------------------------------------------------------------------------------------ redact, crop

@Composable
private fun HidePanel(s: LiveSession, head: Head, body: Body) {
    head { Segments(listOf(Part(false, "Areas"), Part(true, "Words")), s.hideWords) { s.hideWords = it; s.selected = null } }
    body {
        if (!s.hideWords) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Hint("Drag over what should be blacked out", Modifier.weight(1f))
                Box(Modifier.width(132.dp)) { Dots(covers, (s.selection as? LiveHide)?.color ?: s.hideColor) { c -> s.hideColor = c; (s.selection as? LiveHide)?.let { s.replace(it.copy(color = c)) } } }
            }
        } else {
            var word by remember { mutableStateOf("") }
            val clean = word.trim()
            val short = clean.isNotEmpty() && PdfSearch.squash(clean).length < 2
            val there = !short && clean.isNotEmpty() && s.doc.words.any { PdfSearch.squash(it) == PdfSearch.squash(clean) }
            fun add() { if (clean.isNotEmpty() && !short && !there) { s.edit { it.copy(words = it.words + clean) }; word = "" } }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    word, { word = it }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Word or phrase") }, isError = short,
                    supportingText = if (short) ({ Text("At least 2 letters") }) else if (there) ({ Text("Already in the list") }) else null, shape = MaterialTheme.shapes.large,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }),
                )
                Spacer(Modifier.width(8.dp))
                FilledTonalIconButton(onClick = ::add, enabled = clean.isNotEmpty() && !short && !there, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Add, "Black out this word") }
            }
            if (s.doc.words.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                s.doc.words.forEach { w ->
                    val n = s.count(w)
                    InputChip(
                        selected = false, onClick = { s.edit { d -> d.copy(words = d.words - w) } },
                        label = { Text(if (n == null) w else if (n == 0) "$w · not found" else "$w · $n") },
                        trailingIcon = { Icon(Icons.Rounded.Close, "Don't black out $w", Modifier.size(18.dp)) },
                    )
                }
            }
            s.searching?.let { Row(verticalAlignment = Alignment.CenterVertically) { LoadingIndicator(Modifier.size(24.dp)); Spacer(Modifier.width(8.dp)); Text(it, style = MaterialTheme.typography.bodySmall) } }
            Hint("Saving also takes them out of comments, answers and bookmarks. Capitals and accents don't matter. Words in scans and photos aren't found: cover those with an area.")
        }
        Hint("Saving removes it for good, and those pages become pictures.")
    }
}

@Composable
private fun CropPanel(s: LiveSession, stage: LiveStage, head: Head, body: Body) {
    val m = stage.crop
    head { if (s.doc.pages.size > 1) Segments(scopes, s.cropAll) { s.cropAll = it } else PanelHint("Drag the edges") }
    body {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Hint("Drag the edges. What's outside is hidden, not deleted.", Modifier.weight(1f))
            FilledTonalButton(onClick = { stage.crop = Margins(0f, 0f, 0f, 0f) }, enabled = m.top + m.bottom + m.left + m.right > 0.001f) { Text("Whole page", maxLines = 1) }
        }
    }
}

// ------------------------------------------------------------------------------------------------ on every page

@Composable
private fun WatermarkPanel(s: LiveSession, does: LiveActions, head: Head, body: Body) {
    val w = s.doc.watermark
    if (w == null) { head { FilledTonalButton(onClick = { s.edit { it.copy(watermark = WatermarkSpec()) } }) { Text("Add a watermark", maxLines = 1) } }; return }
    fun set(how: (WatermarkSpec) -> WatermarkSpec) = s.live { d -> d.copy(watermark = d.watermark?.let(how)) }
    fun now(how: (WatermarkSpec) -> WatermarkSpec) { s.edit { d -> d.copy(watermark = d.watermark?.let(how)) } }
    val n = s.doc.pages.size
    var tab by remember { mutableIntStateOf(0) }
    // Pages can go while it's open ("Undo").
    val shown = if (n > 1) tab else tab.coerceAtMost(1)
    head { Segments(listOfNotNull(Part(0, if (w.image == null) "Text" else "Picture"), Part(1, "Look"), if (n > 1) Part(2, "Pages") else null), shown) { s.settle(); tab = it } }
    body {
        when (shown) {
            0 -> if (w.image == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(w.text, { t -> set { it.copy(text = t) } }, Modifier.weight(1f), singleLine = true, placeholder = { Text("Your text") }, shape = MaterialTheme.shapes.large)
                    Spacer(Modifier.width(8.dp))
                    FilledTonalIconButton(onClick = does.watermarkPicture, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.AddPhotoAlternate, "A picture instead") }
                }
                Dots(inks, w.color) { c -> now { it.copy(color = c) } }
            } else Row(Modifier.fillMaxWidth().height(100.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(onClick = does.watermarkPicture, modifier = Modifier.weight(1f)) { Text("Another picture", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
                FilledTonalButton(onClick = { now { it.copy(image = null) } }, modifier = Modifier.weight(1f)) { Text("Text instead", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis) }
            }
            1 -> {
                SlideRow("Visible", percent(w.opacity), w.opacity, 0.05f..1f, s::settle) { v -> set { it.copy(opacity = v) } }
                SlideRow("Size", percent(w.scale), w.scale, 0.3f..3f, s::settle) { v -> set { it.copy(scale = v) } }
                SlideRow("Angle", "${-w.rotation.roundToInt()}°", w.rotation, -90f..90f, s::settle) { v -> set { it.copy(rotation = if (kotlin.math.abs(v) < 2.5f) 0f else v) } }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Toggle("Repeat", w.tiled) { on -> now { it.copy(tiled = on) } }
                    Hint(if (w.tiled) "Covers the whole page" else "Or drag it to where you want it", Modifier.weight(1f).padding(start = 8.dp))
                }
            }
            else -> WatermarkPages(s, w, n)
        }
    }
}

/** Which pages the watermark is on. */
@Composable
private fun WatermarkPages(s: LiveSession, w: WatermarkSpec, n: Int) {
    val here = "${s.index + 1}"
    var choosing by remember { mutableStateOf(false) }
    val how = if (choosing) 2 else if (w.pages.isBlank()) 0 else if (w.pages.trim() == here) 1 else 2
    Segments(listOf(Part(0, "All"), Part(1, "This one"), Part(2, "Choose")), how) { k ->
        choosing = k == 2
        s.edit { d -> d.copy(watermark = d.watermark?.copy(pages = when (k) { 0 -> ""; 1 -> here; else -> w.pages.ifBlank { here } })) }
    }
    if (how == 2) {
        val wrong = if (w.pages.split(',').any { it.trim() == "-" }) "Write a page before or after the \"-\"" else runCatching { PdfTools.parsePages(w.pages, n) }.exceptionOrNull()?.message
        OutlinedTextField(
            w.pages, { t -> s.live { d -> d.copy(watermark = d.watermark?.copy(pages = t)) } }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Pages, like 1, 3-5") }, isError = wrong != null,
            supportingText = { Text(wrong ?: if (w.pages.isBlank()) "Empty: all pages" else "Of $n pages") }, shape = MaterialTheme.shapes.large,
        )
    }
}

@Composable
private fun NumbersPanel(s: LiveSession, head: Head, body: Body) {
    val n = s.doc.numbers
    if (n == null) { head { FilledTonalButton(onClick = { s.edit { it.copy(numbers = LiveNumbers()) } }) { Text("Number the pages", maxLines = 1) } }; return }
    fun now(how: (LiveNumbers) -> LiveNumbers) { s.edit { d -> d.copy(numbers = d.numbers?.let(how)) } }
    var place by remember { mutableStateOf(true) }
    head { Segments(listOf(Part(true, "Place"), Part(false, "Style")), place) { place = it } }
    body {
        if (place) NumberPlace(s, n)
        else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (f in listOf("{n}", "{n} / {total}", "Page {n} of {total}", "- {n} -")) Toggle(f.replace("{n}", "${s.index + 1}").replace("{total}", "${s.doc.pages.size}"), n.format == f) { now { it.copy(format = f) } }
            }
            SlideRow("Size", "${n.size.roundToInt()}", n.size, 7f..LiveLayers.LARGEST, s::settle) { v -> s.live { d -> d.copy(numbers = d.numbers?.copy(size = v)) } }
            Toggle("Not on the first page", n.skipFirst) { on -> now { it.copy(skipFirst = on) } }
        }
    }
}

/** Where the numbers go: all of them together, or the one on this page where it's in the way of something. */
@Composable
private fun NumberPlace(s: LiveSession, n: LiveNumbers) {
    val page = s.page ?: return
    val own = page.numberAt != null
    // A page with a place of its own is moved by itself; going on to another page starts with all of them again.
    LaunchedEffect(page.id, own) { if (own || s.numberPage != page.id) s.numberHere = own; s.numberPage = page.id }
    if (n.skipFirst && s.index == 0) { Box(Modifier.fillMaxWidth().height(132.dp), contentAlignment = Alignment.Center) { PanelHint("No number on this page. Go to another one to move them.") }; return }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Joystick("Move the page number", onMove = { x, y -> s.moveNumber(x, y) }, onEnd = s::settle)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (s.doc.pages.size > 1) Segments(scopes, !s.numberHere) { all -> if (all) s.numberWithOthers() else s.numberHere = true }
            Spots("${s.index + 1}", s.numberSpot, s::placeNumber)
        }
    }
}

/** A little page with the usual places for a number. */
@Composable
private fun Spots(number: String, value: Anchor?, onPick: (Anchor) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerLowest).padding(3.dp).selectableGroup()) {
        for (row in listOf(listOf(Anchor.TOP_LEFT, Anchor.TOP_CENTER, Anchor.TOP_RIGHT), listOf(Anchor.BOTTOM_LEFT, Anchor.BOTTOM_CENTER, Anchor.BOTTOM_RIGHT))) Row {
            for (a in row) {
                val on = a == value
                Box(
                    Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(13.dp)).background(if (on) cs.secondaryContainer else Color.Transparent)
                        .selectable(on, role = Role.RadioButton) { onPick(a) }.semantics { contentDescription = a.label }.padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center,
                ) { OneLine(number, if (on) cs.onSecondaryContainer else cs.onSurfaceVariant, size = 13.sp, strong = on) }
            }
        }
    }
}

@Composable
private fun LinesPanel(s: LiveSession, head: Head, body: Body) {
    val l = s.doc.lines ?: LiveLines()
    fun set(new: LiveLines) = s.live { it.copy(lines = new.takeIf { x -> !x.empty }) }
    var tab by remember { mutableIntStateOf(0) }
    head { Segments(listOf(Part(0, "Top"), Part(1, "Bottom"), Part(2, "Look")), tab) { s.settle(); tab = it } }
    body {
        when (tab) {
            0 -> Line("At the top", l.header, l.headerAlign, onText = { set(l.copy(header = it)) }) { set(l.copy(headerAlign = it)); s.settle() }
            1 -> Line("At the bottom", l.footer, l.footerAlign, onText = { set(l.copy(footer = it)) }) { set(l.copy(footerAlign = it)); s.settle() }
            else -> if (l.empty) Hint("Write something at the top or at the bottom first.") else {
                SlideRow("Size", "${l.size.roundToInt()}", l.size, 7f..LiveLayers.LARGEST, s::settle) { set(l.copy(size = it)) }
                Toggle("Not on the first page", l.skipFirst) { set(l.copy(skipFirst = it)); s.settle() }
                Hint("A line that's too long for the page gets smaller letters.")
            }
        }
    }
}

/** What's written at the top or at the bottom, what filex can fill in there, and on which side it is. */
@Composable
private fun Line(label: String, text: String, side: Int, onText: (String) -> Unit, onSide: (Int) -> Unit) {
    var typed by remember(label) { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    // Undone, for example.
    if (typed.text != text) typed = TextFieldValue(text, TextRange(text.length))
    /** At the cursor, apart from the word before it. */
    fun insert(what: String) {
        val a = typed.selection.min; val b = typed.selection.max
        val new = if (a > 0 && typed.text[a - 1].isLetterOrDigit()) " $what" else what
        typed = TextFieldValue(typed.text.replaceRange(a, b, new), TextRange(a + new.length))
        onText(typed.text)
    }
    OutlinedTextField(typed, { typed = it; if (it.text != text) onText(it.text) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(label) }, shape = MaterialTheme.shapes.large)
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Segments(sides, side, Modifier.width(132.dp), onSide)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((name, what) in listOf("Page" to "{n}", "Pages" to "{total}", "Date" to "{date}", "File" to "{file}")) Surface(
                onClick = { insert(what) }, modifier = Modifier.weight(1f).height(48.dp), shape = CircleShape, color = Color.Transparent, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            ) { Box(Modifier.padding(horizontal = 6.dp), contentAlignment = Alignment.Center) { OneLine(name, MaterialTheme.colorScheme.onSurface, size = 13.sp) } }
        }
    }
}

internal val sides = listOf(Part(0, "Left", Icons.AutoMirrored.Rounded.FormatAlignLeft), Part(1, "Center", Icons.Rounded.FormatAlignCenter), Part(2, "Right", Icons.AutoMirrored.Rounded.FormatAlignRight))

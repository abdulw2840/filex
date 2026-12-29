package com.filex.app.ui.pdf.live

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatAlignLeft
import androidx.compose.material.icons.automirrored.rounded.FormatAlignRight
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.BorderColor
import androidx.compose.material.icons.rounded.BrandingWatermark
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.CropSquare
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FlipToBack
import androidx.compose.material.icons.rounded.FlipToFront
import androidx.compose.material.icons.rounded.FormatAlignCenter
import androidx.compose.material.icons.rounded.FormatBold
import androidx.compose.material.icons.rounded.FormatColorFill
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material.icons.rounded.HideSource
import androidx.compose.material.icons.rounded.HorizontalRule
import androidx.compose.material.icons.rounded.Interests
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.RadioButtonUnchecked
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush as Shade
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.pdf.Anchor
import com.filex.app.core.pdf.BandStyle
import com.filex.app.core.pdf.LiveBand
import com.filex.app.core.pdf.LiveFonts
import com.filex.app.core.pdf.LiveHide
import com.filex.app.core.pdf.LiveInk
import com.filex.app.core.pdf.LiveLayers
import com.filex.app.core.pdf.LiveLines
import com.filex.app.core.pdf.LiveMark
import com.filex.app.core.pdf.LiveNumbers
import com.filex.app.core.pdf.LivePicture
import com.filex.app.core.pdf.LiveShape
import com.filex.app.core.pdf.LiveSign
import com.filex.app.core.pdf.LiveText
import com.filex.app.core.pdf.LiveThing
import com.filex.app.core.pdf.LiveTone
import com.filex.app.core.pdf.PageFrom
import com.filex.app.core.pdf.PdfSearch
import com.filex.app.core.pdf.ShapeKind
import com.filex.app.core.pdf.Tone
import com.filex.app.core.pdf.WatermarkSpec
import com.filex.app.ui.common.BalancedGrid
import com.filex.app.ui.common.ColorPickerDialog
import com.filex.app.ui.common.FxLabel
import com.filex.app.ui.common.FxSwitchRow
import com.filex.app.ui.common.GridAction
import com.filex.app.ui.common.IconOption
import com.filex.app.ui.common.OptionGrid
import com.filex.app.ui.theme.LocalMotion
import com.filex.app.ui.theme.motionSpatial
import kotlin.math.roundToInt

/** What the strip can't do by itself: open pickers and dialogs of the screen. */
internal class LiveActions(
    val add: () -> Unit, val picture: () -> Unit, val sign: () -> Unit, val info: () -> Unit,
    val watermarkPicture: () -> Unit, val startCrop: () -> Unit, val finishCrop: (Boolean) -> Unit,
)

private val inks = listOf(0xFF000000, 0xFF1565C0, 0xFFD32F2F, 0xFF2E7D32, 0xFF6A1B9A, 0xFFEF6C00, 0xFFFFFFFF).map { it.toInt() }
private val markers = listOf(0xFFFFEB3B, 0xFFA5F26B, 0xFF7FD8FF, 0xFFFFA6C9, 0xFFFFC46B, 0xFFD0B3FF).map { it.toInt() }

/**
 * Everything below the page, or beside it ([side]) where the screen is wider than high: the tools, the open tool's
 * options, or those of the thing that's selected.
 */
@Composable
internal fun LiveBottom(s: LiveSession, stage: LiveStage, does: LiveActions, side: Boolean = false) {
    // While a text is typed, everything about it is right above the keyboard.
    val what: Any = s.tool ?: if (s.selection != null && s.typing == null && s.focused) "thing" else "strip"
    // The keyboard only pushes this up for a field in here.
    var writing by remember { mutableStateOf(false) }
    val motion = LocalMotion.current
    Surface(if (side) Modifier.width(340.dp).fillMaxHeight() else Modifier, color = MaterialTheme.colorScheme.surfaceContainer) {
        AnimatedContent(
            what,
            (if (side) Modifier.fillMaxSize() else Modifier.fillMaxWidth()).onFocusChanged { writing = it.hasFocus }.navigationBarsPadding()
                .then(if (writing) Modifier.imePadding() else Modifier).then(if (side) Modifier else Modifier.animateContentSize(motionSpatial())),
            transitionSpec = { fadeIn(if (motion) EnterFade else snap()) togetherWith fadeOut(if (motion) ExitFade else snap()) }, contentKey = { it }, label = "panel",
        ) { now ->
            when (now) {
                is LiveTool -> ToolPanel(s, stage, now, does, side)
                "thing" -> s.selection?.let { ThingPanel(s, it, side) } ?: Spacer(Modifier.fillMaxWidth().heightIn(min = 92.dp))
                else -> Strip(tools(s, does), side)
            }
        }
    }
}

private val EnterFade = androidx.compose.animation.core.tween<Float>(180, 40)
private val ExitFade = androidx.compose.animation.core.tween<Float>(90)

// ------------------------------------------------------------------------------------------------ the strip

/** A tool to choose; [strong]: the one that's most likely wanted. */
private class Tool(val icon: ImageVector, val label: String, val strong: Boolean = false, val run: () -> Unit)

private fun tools(s: LiveSession, does: LiveActions): List<Tool> = listOfNotNull(
    if (s.hasForm) Tool(Icons.Rounded.Checklist, "Fill form", strong = true) { s.start(LiveTool.FORM) } else null,
    Tool(Icons.Rounded.Add, "Add", strong = !s.hasForm) { does.add() },
    Tool(Icons.Rounded.TextFields, "Text") { s.addText() },
    Tool(Icons.Rounded.Draw, "Sign") { does.sign() },
    Tool(Icons.Rounded.BrandingWatermark, "Watermark") { s.start(LiveTool.WATERMARK); if (s.doc.watermark == null) s.edit { it.copy(watermark = WatermarkSpec()) } },
    Tool(Icons.Rounded.Brush, "Draw") { s.start(LiveTool.DRAW) },
    Tool(Icons.Rounded.BorderColor, "Highlight") { s.start(LiveTool.MARK) },
    Tool(Icons.Rounded.AddPhotoAlternate, "Picture") { does.picture() },
    Tool(Icons.Rounded.Interests, "Shapes") { s.start(LiveTool.SHAPE) },
    Tool(Icons.Rounded.HideSource, "Redact") { s.start(LiveTool.HIDE) },
    Tool(Icons.Rounded.Crop, "Crop") { does.startCrop() },
    Tool(Icons.AutoMirrored.Rounded.RotateRight, "Rotate") { s.page?.let { s.turnPages(setOf(it.id)) } },
    Tool(Icons.Rounded.LibraryAdd, "Copy page") { s.page?.let { s.duplicatePage(it.id) } },
    Tool(Icons.Rounded.FormatListNumbered, "Numbers") { s.start(LiveTool.NUMBERS); if (s.doc.numbers == null) s.edit { it.copy(numbers = LiveNumbers()) } },
    Tool(Icons.Rounded.VerticalAlignTop, "Header") { s.start(LiveTool.LINES) },
    Tool(Icons.Rounded.EditNote, "Details") { does.info() },
)

/** All tools: in a row below the page, or in rows of a few beside it. */
@Composable
private fun Strip(tools: List<Tool>, side: Boolean) {
    if (!side) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        tools.forEach { StripItem(it, Modifier.widthIn(min = 66.dp)) }
    } else Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // Large letters need wider places.
        val n = if (LocalDensity.current.fontScale > 1.35f) 2 else 3
        tools.chunked(n).forEach { row -> Row { row.forEach { StripItem(it, Modifier.weight(1f)) }; repeat(n - row.size) { Spacer(Modifier.weight(1f)) } } }
    }
}

@Composable
private fun StripItem(tool: Tool, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.clip(RoundedCornerShape(18.dp)).clickable(onClick = tool.run).then(modifier).padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(16.dp)).background(if (tool.strong) cs.primary else cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
            Icon(tool.icon, null, Modifier.size(24.dp), tint = if (tool.strong) cs.onPrimary else cs.onSurface)
        }
        Text(tool.label, style = MaterialTheme.typography.labelMedium, maxLines = 1, softWrap = false)
    }
}

// ------------------------------------------------------------------------------------------------ parts of the panels

/** Cancel (or, for a thing on the page, [onDelete]), what it is, done. */
@Composable
private fun PanelHead(title: String, onCancel: () -> Unit = {}, onDelete: (() -> Unit)? = null, onDone: () -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (onDelete != null) IconButton(onClick = onDelete) { Icon(Icons.Rounded.DeleteOutline, "Delete $title", tint = MaterialTheme.colorScheme.error) }
        else IconButton(onClick = onCancel) { Icon(Icons.Rounded.Close, "Cancel $title") }
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
        FilledIconButton(onClick = onDone, modifier = Modifier.size(44.dp)) { Icon(Icons.Rounded.Check, "Done") }
    }
}

@Composable
private fun ColumnScope.PanelBody(side: Boolean, content: @Composable () -> Unit) {
    val ime = WindowInsets.ime
    val density = LocalDensity.current
    val keyboard by remember(ime, density) { derivedStateOf { ime.getBottom(density) > 0 } }
    // Beside the page there's room for all of it. Below, the page has to stay in view, above the keyboard too.
    val high = if (side) Modifier.weight(1f) else Modifier.heightIn(max = if (keyboard) 160.dp else 300.dp)
    Column(high.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 8.dp, end = 8.dp, bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
}

/** Colours to tap, and the wheel for any other. */
@Composable
internal fun Dots(colors: List<Int>, value: Int, onPick: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    var wheel by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
        (if (value in colors) colors else listOf(value) + colors).forEach { c ->
            val on = c == value
            Box(Modifier.size(44.dp).clip(CircleShape).clickable { onPick(c) }.semantics { contentDescription = "Colour ${"%06X".format(c and 0xFFFFFF)}" + if (on) ", chosen" else "" }, contentAlignment = Alignment.Center) {
                Box(Modifier.size(if (on) 34.dp else 28.dp).clip(CircleShape).background(Color(c)).border(if (on) 3.dp else 1.dp, if (on) cs.primary else cs.outlineVariant, CircleShape))
            }
        }
        Box(Modifier.size(44.dp).clip(CircleShape).clickable { wheel = true }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(Shade.sweepGradient(listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red))), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Palette, "Another colour", Modifier.size(16.dp), tint = Color.White)
            }
        }
    }
    if (wheel) ColorPickerDialog(value, onDismiss = { wheel = false }) { wheel = false; onPick(it or 0xFF000000.toInt()) }
}

/** A slider whose whole move is one step to undo. */
@Composable
private fun Slide(label: String, value: Float, range: ClosedFloatingPointRange<Float>, onDone: () -> Unit, onChange: (Float) -> Unit) {
    Column {
        FxLabel(label)
        Slider(value.coerceIn(range), onChange, valueRange = range, onValueChangeFinished = onDone)
    }
}

/** Thickness feels even when it grows by the square: the thin end needs the finer steps. */
private fun toSlider(v: Float) = kotlin.math.sqrt((v / 0.06f).coerceIn(0f, 1f))
private fun fromSlider(v: Float) = (v * v * 0.06f).coerceAtLeast(0.0008f)

// ------------------------------------------------------------------------------------------------ the open tool

@Composable
private fun ToolPanel(s: LiveSession, stage: LiveStage, tool: LiveTool, does: LiveActions, side: Boolean) {
    Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
        PanelHead(
            tool.title,
            onCancel = { if (tool == LiveTool.CROP) does.finishCrop(false) else s.leaveTool(keep = false) },
            onDone = { if (tool == LiveTool.CROP) does.finishCrop(true) else s.leaveTool(keep = true) },
        )
        PanelBody(side) {
            // Something drawn a moment ago can be changed right here.
            val m = s.selection
            when (tool) {
                LiveTool.ENHANCE -> EnhancePanel(s)
                LiveTool.DRAW -> DrawPanel(s)
                LiveTool.MARK -> if (m is LiveBand || m is LiveInk) ThingOptions(s, m) else MarkPanel(s)
                LiveTool.SHAPE -> if (m != null) ThingOptions(s, m) else ShapePanel(s)
                LiveTool.HIDE -> HidePanel(s)
                LiveTool.CROP -> CropPanel(s, stage)
                LiveTool.WATERMARK -> WatermarkPanel(s, does)
                LiveTool.NUMBERS -> NumbersPanel(s)
                LiveTool.LINES -> LinesPanel(s)
                LiveTool.FORM -> Hint("Tap a field on the page to fill it in.")
            }
        }
    }
}

@Composable
internal fun Hint(text: String) = Text(text, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun DrawPanel(s: LiveSession) {
    OptionGrid(listOf(false to "Pen", true to "Eraser"), s.eraser) { s.eraser = it }
    // As high with the eraser as with the pen, so the page stays where it is when going from one to the other.
    var tall by remember { mutableIntStateOf(0) }
    if (s.eraser) Box(Modifier.fillMaxWidth().heightIn(min = with(LocalDensity.current) { tall.toDp() })) { Hint("Wipe over a line to remove it. Two fingers zoom.") }
    else Column(Modifier.onSizeChanged { tall = it.height }, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Dots(inks, s.penColor) { s.penColor = it }
        Slide("Thickness", toSlider(s.penWidth), 0.06f..1f, {}) { s.penWidth = fromSlider(it) }
    }
}

@Composable
private fun MarkPanel(s: LiveSession) {
    OptionGrid(BandStyle.entries.map { it to it.label }, s.markStyle, columns = 3) { st ->
        // Each kind has colours that suit it: light to mark with, strong for a line.
        if ((st == BandStyle.MARK) != (s.markStyle == BandStyle.MARK)) s.markColor = if (st == BandStyle.MARK) markers[0] else inks[2]
        s.markStyle = st
    }
    Dots(if (s.markStyle == BandStyle.MARK) markers else inks.dropLast(1), s.markColor) { s.markColor = it }
    FxSwitchRow("Draw freely", "Off: it follows the words of the text", s.freehand) { s.freehand = it }
}

private fun icon(k: ShapeKind) = when (k) {
    ShapeKind.BOX -> Icons.Rounded.CropSquare; ShapeKind.CIRCLE -> Icons.Rounded.RadioButtonUnchecked; ShapeKind.LINE -> Icons.Rounded.HorizontalRule
    ShapeKind.ARROW -> Icons.Rounded.NorthEast; ShapeKind.TICK -> Icons.Rounded.Check; ShapeKind.CROSS -> Icons.Rounded.Close
}

@Composable
private fun ShapePanel(s: LiveSession) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ShapeKind.entries.forEach { k -> IconOption(s.shape == k, icon(k), k.label, { s.shape = k }) }
    }
    Dots(inks, s.shapeColor) { s.shapeColor = it }
    Slide("Thickness", toSlider(s.shapeLine), 0.06f..1f, {}) { s.shapeLine = fromSlider(it) }
    if (s.shape == ShapeKind.BOX || s.shape == ShapeKind.CIRCLE) FxSwitchRow("Filled", null, s.shapeFilled) { s.shapeFilled = it }
    Hint("Drag on the page to draw it, or tap to place it.")
}

@Composable
private fun HidePanel(s: LiveSession) {
    OptionGrid(listOf(false to "Areas", true to "Words"), s.hideWords) { s.hideWords = it; s.selected = null }
    if (s.hideWords) {
        var word by remember { mutableStateOf("") }
        val clean = word.trim()
        val short = clean.isNotEmpty() && PdfSearch.squash(clean).length < 2
        fun add() { if (clean.isNotEmpty() && !short && clean !in s.doc.words) { s.edit { it.copy(words = it.words + clean) }; word = "" } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                word, { word = it }, Modifier.weight(1f), singleLine = true, label = { Text("Word or phrase") }, isError = short,
                supportingText = if (short) ({ Text("At least 2 letters") }) else null, shape = MaterialTheme.shapes.large,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { add() }),
            )
            Spacer(Modifier.width(8.dp))
            FilledIconButton(onClick = ::add, enabled = clean.isNotEmpty() && !short, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Add, "Black out this word") }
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
        Hint("Everywhere in the PDF: text, comments, answers and bookmarks. Capitals and accents don't matter.")
    } else {
        Dots(listOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), s.hideColor) { c ->
            s.hideColor = c
            (s.selection as? LiveHide)?.let { s.replace(it.copy(color = c)) }
        }
        Hint("Drag over what should be blacked out.")
    }
    Hint("When you save, what's covered is removed for good. Those pages become pictures.")
}

@Composable
private fun CropPanel(s: LiveSession, stage: LiveStage) {
    if (s.doc.pages.size > 1) OptionGrid(listOf(false to "This page", true to "All pages"), s.cropAll) { s.cropAll = it }
    val m = stage.crop
    val any = m.top + m.bottom + m.left + m.right > 0.001f
    BalancedGrid { GridAction("Whole page", { stage.crop = com.filex.app.core.pdf.Margins(0f, 0f, 0f, 0f) }, enabled = any) }
    Hint("Drag the edges. What's outside is hidden, not deleted.")
}

@Composable
private fun EnhancePanel(s: LiveSession) {
    val p = s.page ?: return
    if (p.from is PageFrom.Blank) { Hint("This page is empty. Go to one with a photo or a scan."); return }
    val t = p.tone
    OptionGrid(listOf<Pair<Tone?, String>>(null to "Original") + Tone.entries.map { it to it.label }, t?.kind) { k ->
        s.edit { it.change(p.id) { x -> x.copy(tone = k?.let { LiveTone(k) }) } }
    }
    if (t != null) Slide("Strength ${(t.strength * 100).roundToInt()}%", t.strength, 0.2f..1f, s::settle) { v ->
        val step = (v * 20).roundToInt() / 20f
        s.live { it.change(p.id) { x -> x.copy(tone = x.tone?.copy(strength = step)) } }
    }
    if (s.doc.pages.size > 1) BalancedGrid {
        GridAction(if (t == null) "Original on all pages" else "Use on all pages", {
            val done = s.edit { d -> d.change(d.pages.filter { it.from !is PageFrom.Blank }.map { it.id }.toSet()) { it.copy(tone = t) } }
            s.say(if (!done) "It's like that on all pages already" else if (t == null) "All photos are as they were" else "${t.kind.label}: on the photos of all pages", null)
        }, icon = Icons.Rounded.LibraryAdd)
    }
    val (ready, all) = s.enhancedSoFar
    if (ready < all) Row(verticalAlignment = Alignment.CenterVertically) {
        LoadingIndicator(Modifier.size(24.dp)); Spacer(Modifier.width(8.dp))
        Text(if (all == 1) "Enhancing…" else "$ready of $all pages done. You can go on working.", style = MaterialTheme.typography.bodySmall)
    }
    val why = s.renderer.whyPlain(p.from)
    Hint(if (t != null && why != null) why else when (t?.kind) {
        null -> "Makes dim photos and scans easier to see. Text in the PDF stays as it is."
        Tone.BRIGHT -> "Lifts dark photos and keeps their colours."
        Tone.PAPER -> "For photographed pages: no shadows, white paper."
        Tone.INK -> "For photographed pages: dark letters, white paper."
    })
}

/** Which pages the watermark is on. */
@Composable
private fun WatermarkPages(s: LiveSession, w: WatermarkSpec) {
    val n = s.doc.pages.size
    if (n < 2) return
    val here = "${s.index + 1}"
    var choosing by remember { mutableStateOf(false) }
    val how = if (choosing) 2 else if (w.pages.isBlank()) 0 else if (w.pages.trim() == here) 1 else 2
    FxLabel("Pages")
    OptionGrid(listOf(0 to "All", 1 to "This one", 2 to "Choose"), how, columns = 3) { k ->
        choosing = k == 2
        s.edit { d -> d.copy(watermark = d.watermark?.copy(pages = when (k) { 0 -> ""; 1 -> here; else -> w.pages.ifBlank { here } })) }
    }
    if (how == 2) {
        val wrong = runCatching { com.filex.app.core.pdf.PdfTools.parsePages(w.pages, n) }.exceptionOrNull()?.message
        OutlinedTextField(
            w.pages, { t -> s.live { d -> d.copy(watermark = d.watermark?.copy(pages = t)) } }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Pages, like 1, 3-5") }, isError = wrong != null,
            supportingText = { Text(wrong ?: if (w.pages.isBlank()) "Empty: all pages" else "Of $n pages") }, shape = MaterialTheme.shapes.large,
        )
    }
}

@Composable
private fun WatermarkPanel(s: LiveSession, does: LiveActions) {
    val w = s.doc.watermark
    if (w == null) { BalancedGrid { GridAction("Add a watermark", { s.edit { it.copy(watermark = WatermarkSpec()) } }, icon = Icons.Rounded.Add) }; return }
    fun set(how: (WatermarkSpec) -> WatermarkSpec) = s.live { d -> d.copy(watermark = d.watermark?.let(how)) }
    fun now(how: (WatermarkSpec) -> WatermarkSpec) { s.edit { d -> d.copy(watermark = d.watermark?.let(how)) } }
    OptionGrid(listOf(false to "Text", true to "Picture"), w.image != null) { if (it) does.watermarkPicture() else now { x -> x.copy(image = null) } }
    if (w.image == null) {
        OutlinedTextField(w.text, { t -> set { it.copy(text = t) } }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Text") }, shape = MaterialTheme.shapes.large)
        Dots(inks, w.color) { c -> now { it.copy(color = c) } }
    }
    WatermarkPages(s, w)
    Slide("Visible ${(w.opacity * 100).roundToInt()}%", w.opacity, 0.05f..1f, s::settle) { v -> set { it.copy(opacity = v) } }
    Slide("Size", w.scale, 0.3f..3f, s::settle) { v -> set { it.copy(scale = v) } }
    Slide("Angle ${-w.rotation.roundToInt()}°", w.rotation, -90f..90f, s::settle) { v -> set { it.copy(rotation = if (kotlin.math.abs(v) < 2.5f) 0f else v) } }
    FxSwitchRow("Repeat over the page", null, w.tiled) { on -> now { it.copy(tiled = on) } }
    BalancedGrid { GridAction("Remove watermark", { s.edit { it.copy(watermark = null) } }, icon = Icons.Rounded.DeleteOutline) }
    if (!w.tiled) Hint("Drag it to where you want it.")
}

@Composable
private fun NumbersPanel(s: LiveSession) {
    val n = s.doc.numbers
    if (n == null) { BalancedGrid { GridAction("Number the pages", { s.edit { it.copy(numbers = LiveNumbers()) } }, icon = Icons.Rounded.Add) }; return }
    fun now(how: (LiveNumbers) -> LiveNumbers) { s.edit { d -> d.copy(numbers = d.numbers?.let(how)) } }
    val total = s.doc.pages.size
    OptionGrid(listOf("{n}", "{n} / {total}", "Page {n} of {total}", "- {n} -").map { it to it.replace("{n}", "${s.index + 1}").replace("{total}", "$total") }, n.format) { f -> now { it.copy(format = f) } }
    OptionGrid(
        listOf(Anchor.TOP_LEFT, Anchor.TOP_CENTER, Anchor.TOP_RIGHT, Anchor.BOTTOM_LEFT, Anchor.BOTTOM_CENTER, Anchor.BOTTOM_RIGHT).map<Anchor, Pair<Anchor?, String>> { it to it.label },
        // Moved by hand, it's at none of them.
        if (n.at == null) n.anchor else null, columns = 3,
    ) { a -> now { it.copy(anchor = a ?: it.anchor, at = null) } }
    NumberPlace(s, n)
    Slide("Size ${n.size.roundToInt()}", n.size, 7f..LiveLayers.LARGEST, s::settle) { v -> s.live { d -> d.copy(numbers = d.numbers?.copy(size = v)) } }
    FxSwitchRow("Not on the first page", null, n.skipFirst) { on -> now { it.copy(skipFirst = on) } }
    BalancedGrid { GridAction("Remove numbers", { s.edit { d -> d.copy(numbers = null, pages = d.pages.map { if (it.numberAt == null) it else it.copy(numberAt = null) }) } }, icon = Icons.Rounded.DeleteOutline) }
}

/** Where exactly the numbers go: all of them together, or the one on this page where it's in the way of something. */
@Composable
private fun NumberPlace(s: LiveSession, n: LiveNumbers) {
    val page = s.page ?: return
    val many = s.doc.pages.size > 1
    val own = page.numberAt != null
    // A page with a place of its own is moved by itself; going on to another page starts with all of them again.
    LaunchedEffect(page.id, own) { s.numberHere = own }
    if (n.skipFirst && s.index == 0) { Hint("No number on this page. Go to another one to move them."); return }
    FxLabel("Move it")
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Joystick("Move the page number", onMove = { x, y -> s.moveNumber(x, y) }, onEnd = s::settle)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (many) OptionGrid(listOf(false to "All pages", true to "This page"), s.numberHere, columns = 1) { here -> if (here) s.numberHere = true else s.numberWithOthers() }
            Hint(
                if (own) "This page has its own place. \"All pages\" puts it back with the others."
                else if (s.numberHere) "Moves only the number on this page."
                else "Push to move, tap for a small step. Or drag the number.",
            )
        }
    }
}

@Composable
private fun LinesPanel(s: LiveSession) {
    val l = s.doc.lines ?: LiveLines()
    fun set(new: LiveLines) = s.live { it.copy(lines = new.takeIf { x -> !x.empty }) }
    val sides = listOf(0 to "Left", 1 to "Centre", 2 to "Right")
    OutlinedTextField(l.header, { set(l.copy(header = it)) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("At the top") }, shape = MaterialTheme.shapes.large)
    if (l.header.isNotBlank()) OptionGrid(sides, l.headerAlign, columns = 3) { set(l.copy(headerAlign = it)); s.settle() }
    OutlinedTextField(l.footer, { set(l.copy(footer = it)) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("At the bottom") }, shape = MaterialTheme.shapes.large)
    if (l.footer.isNotBlank()) OptionGrid(sides, l.footerAlign, columns = 3) { set(l.copy(footerAlign = it)); s.settle() }
    if (!l.empty) {
        Slide("Size ${l.size.roundToInt()}", l.size, 7f..LiveLayers.LARGEST, s::settle) { set(l.copy(size = it)) }
        FxSwitchRow("Not on the first page", null, l.skipFirst) { set(l.copy(skipFirst = it)); s.settle() }
    }
    Hint("{n} is the page number, {total} the number of pages, {date} today, {file} the file's name. A line that's too long gets smaller letters.")
}

// ------------------------------------------------------------------------------------------------ what's selected

private fun name(m: LiveMark) = when (m) {
    is LiveText -> "Text"; is LivePicture -> "Picture"; is LiveSign -> "Signature"; is LiveShape -> m.kind.label
    is LiveInk -> if (m.marker) "Highlighter" else "Drawing"; is LiveBand -> m.style.label; is LiveHide -> "Blacked-out area"
}

@Composable
private fun ThingPanel(s: LiveSession, m: LiveMark, side: Boolean) {
    Column(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
        PanelHead(name(m), onDelete = { s.removeMark(m.id) }, onDone = { s.finishTyping(); s.settle(); s.selected = null })
        PanelBody(side) { ThingOptions(s, m) }
    }
}

@Composable
private fun ThingOptions(s: LiveSession, m: LiveMark) {
    when (m) {
        is LiveText -> {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconOption(false, Icons.Rounded.Edit, "Change the text", { s.typing = m.id })
                IconOption(m.bold, Icons.Rounded.FormatBold, "Bold", { s.replace(m.copy(bold = !m.bold)) })
                val (icon, next) = when (m.align) { 0 -> Icons.AutoMirrored.Rounded.FormatAlignLeft to 1; 1 -> Icons.Rounded.FormatAlignCenter to 2; else -> Icons.AutoMirrored.Rounded.FormatAlignRight to 0 }
                IconOption(false, icon, "Alignment", { s.replace(m.copy(align = next)) })
                IconOption(m.back != null, Icons.Rounded.FormatColorFill, "Background", { s.replace(m.copy(back = if (m.back == null) 0xFFFFFFFF.toInt() else null)) })
            }
            Dots(inks, m.color) { s.textColor = it; s.replace(m.copy(color = it)) }
            if (m.back != null) { FxLabel("Behind the text"); Dots(markers + inks, m.back) { s.replace(m.copy(back = it)) } }
            Slide("Size", (m.size / 0.2f).coerceIn(0f, 1f).let { kotlin.math.sqrt(it) }, 0.2f..1f, s::settle) { v -> val z = v * v * 0.2f; s.liveReplace(m.copy(size = z, wrap = m.wrap * (z / m.size))) }
            if (LiveFonts.available.size > 1) OptionGrid(LiveFonts.available.map { it to it.label }, m.face) { s.textFace = it; s.replace(m.copy(face = it)) }
        }
        is LivePicture -> {
            Slide("Visible ${(m.alpha * 100).roundToInt()}%", m.alpha, 0.05f..1f, s::settle) { s.liveReplace(m.copy(alpha = it)) }
            FxLabel(if (s.enhancing) "Enhancing…" else "Enhance")
            OptionGrid(listOf<Pair<Tone?, String>>(null to "Original") + Tone.entries.map { it to it.label }, m.tone) { s.settle(); s.enhance(m, it) }
        }
        is LiveSign -> {
            Dots(inks, m.color) { s.replace(m.copy(color = it)) }
            Slide("Thickness", m.pen, 0.004f..0.05f, s::settle) { s.liveReplace(m.copy(pen = it)) }
        }
        is LiveShape -> {
            Dots(inks, m.color) { s.shapeColor = it; s.replace(m.copy(color = it, fill = m.fill?.let { _ -> it })) }
            Slide("Thickness", toSlider(m.line), 0.06f..1f, s::settle) { s.liveReplace(m.copy(line = fromSlider(it))) }
            if (m.kind == ShapeKind.BOX || m.kind == ShapeKind.CIRCLE) FxSwitchRow("Filled", null, m.fill != null) { on -> s.replace(m.copy(fill = if (on) m.color else null)) }
        }
        is LiveInk -> {
            Dots(if (m.marker) markers else inks, m.color) { s.replace(m.copy(color = it)) }
            Slide("Thickness", toSlider(m.width), 0.06f..1f, s::settle) { s.liveReplace(m.copy(width = fromSlider(it))) }
        }
        is LiveBand -> {
            OptionGrid(BandStyle.entries.map { it to it.label }, m.style, columns = 3) { s.replace(m.copy(style = it)) }
            Dots(if (m.style == BandStyle.MARK) markers else inks.dropLast(1), m.color) { s.replace(m.copy(color = it)) }
        }
        is LiveHide -> Dots(listOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt()), m.color) { s.replace(m.copy(color = it)) }
    }
    BalancedGrid(columns = 2) {
        if (m is LiveThing && s.doc.pages.size > 1) GridAction("On every page", { s.onEveryPage(m.id) }, icon = Icons.Rounded.LibraryAdd)
        if (m !is LiveBand) GridAction("Copy", { s.duplicateMark(m.id) }, icon = Icons.Rounded.ContentCopy)
        if ((s.page?.marks?.size ?: 0) > 1) {
            GridAction("To the front", { s.edit { it.reorder(s.current, m.id, front = true) } }, icon = Icons.Rounded.FlipToFront)
            GridAction("To the back", { s.edit { it.reorder(s.current, m.id, front = false) } }, icon = Icons.Rounded.FlipToBack)
        }
    }
}

package com.filex.app.ui.pdf.live

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.FlipToBack
import androidx.compose.material.icons.rounded.FlipToFront
import androidx.compose.material.icons.rounded.FormatBold
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.filex.app.core.pdf.BandStyle
import com.filex.app.core.pdf.LiveBand
import com.filex.app.core.pdf.LiveFonts
import com.filex.app.core.pdf.LiveHide
import com.filex.app.core.pdf.LiveInk
import com.filex.app.core.pdf.LiveMark
import com.filex.app.core.pdf.LivePicture
import com.filex.app.core.pdf.LiveShape
import com.filex.app.core.pdf.LiveSign
import com.filex.app.core.pdf.LiveText
import com.filex.app.core.pdf.LiveThing
import com.filex.app.core.pdf.LiveTone
import com.filex.app.core.pdf.PdfTools
import com.filex.app.core.pdf.PhotoTones
import com.filex.app.core.pdf.Tone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What it's called on the screen. */
internal fun nameOf(m: LiveMark) = when (m) {
    is LiveText -> "Text"; is LivePicture -> "Picture"; is LiveSign -> "Signature"; is LiveShape -> m.kind.label
    is LiveInk -> if (m.marker) "Highlighter" else "Drawing"; is LiveBand -> m.style.label; is LiveHide -> "Blacked-out area"
}

/** What can be changed about the thing that's selected: one group of it at a time, the most wanted first. */
@Composable
internal fun ThingPanel(s: LiveSession, m: LiveMark, side: Boolean) {
    var tab by remember(m.id) { mutableIntStateOf(0) }
    val tabs = when (m) { is LiveText -> listOf("Style", "Colour", "More"); is LivePicture -> listOf("Look", "Enhance", "More"); else -> listOf("Style", "More") }
    Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp)) {
        PanelHead(nameOf(m), onDelete = { s.removeMark(m.id) }, onDone = { s.finishTyping(); s.settle(); s.selected = null }) { Segments(tabs.mapIndexed { i, t -> Part(i, t) }, tab) { tab = it } }
        // As high as this thing needs, not the one before it.
        key(m.id) { PanelBody(side) {
            if (tab >= tabs.size - 1) Always(s, m)
            else when (m) {
                is LiveText -> if (tab == 0) TextStyle(s, m) else TextColours(s, m)
                is LivePicture -> if (tab == 0) SlideRow("Visible", percent(m.alpha), m.alpha, 0.05f..1f, s::settle) { s.liveReplace(m.copy(alpha = it)) } else PictureLooks(s, m)
                is LiveSign -> {
                    Dots(inks, m.color) { s.replace(m.copy(color = it)) }
                    SlideRow("Thickness", percent(m.pen / 0.05f), m.pen, 0.004f..0.05f, s::settle) { s.liveReplace(m.copy(pen = it)) }
                }
                is LiveShape -> {
                    Dots(inks, m.color) { s.shapeColor = it; s.replace(m.copy(color = it, fill = m.fill?.let { _ -> it })) }
                    SlideRow("Thickness", percent(toSlider(m.line)), toSlider(m.line), 0.06f..1f, s::settle) { s.liveReplace(m.copy(line = fromSlider(it))) }
                    if (fills(m.kind)) Toggle("Filled", m.fill != null) { on -> s.replace(m.copy(fill = if (on) m.color else null)) }
                }
                is LiveInk -> {
                    Dots(if (m.marker) markers else inks, m.color) { s.replace(m.copy(color = it)) }
                    SlideRow("Thickness", percent(toSlider(m.width)), toSlider(m.width), 0.06f..1f, s::settle) { s.liveReplace(m.copy(width = fromSlider(it))) }
                }
                is LiveBand -> {
                    Segments(BandStyle.entries.map { Part(it, it.label) }, m.style) { s.replace(m.copy(style = it)) }
                    Dots(if (m.style == BandStyle.MARK) markers else inks.dropLast(1), m.color) { s.replace(m.copy(color = it)) }
                }
                is LiveHide -> Dots(covers, m.color) { s.replace(m.copy(color = it)) }
            }
        } }
    }
}

@Composable
private fun ColumnScope.TextStyle(s: LiveSession, m: LiveText) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalIconButton(onClick = { s.typing = m.id }, modifier = Modifier.size(48.dp)) { Icon(Icons.Rounded.Edit, "Change the text") }
        FilledTonalIconToggleButton(m.bold, { s.replace(m.copy(bold = it)) }, Modifier.size(48.dp),
            // Filled only when it's on, like the choices next to it.
            colors = IconButtonDefaults.filledTonalIconToggleButtonColors(cs.surfaceContainerLowest, cs.onSurfaceVariant, checkedContainerColor = cs.secondaryContainer, checkedContentColor = cs.onSecondaryContainer)) { Icon(Icons.Rounded.FormatBold, "Bold") }
        Segments(sides, m.align, Modifier.weight(1f)) { s.replace(m.copy(align = it)) }
    }
    if (LiveFonts.available.size > 1) Segments(LiveFonts.available.map { Part(it, it.label) }, m.face) { s.textFace = it; s.replace(m.copy(face = it)) }
    // As large as two fingers can make it.
    val size = kotlin.math.sqrt((m.size / 0.6f).coerceIn(0f, 1f))
    SlideRow("Size", percent(size), size, 0.115f..1f, s::settle) { v -> val z = v * v * 0.6f; s.liveReplace(m.copy(size = z, wrap = m.wrap * (z / m.size))) }
}

@Composable
private fun ColumnScope.TextColours(s: LiveSession, m: LiveText) {
    val back = m.back
    Dots(inks, m.color) { s.textColor = it; s.replace(m.copy(color = it)) }
    Toggle("Background", back != null) { on -> s.replace(m.copy(back = if (on) covers[1] else null)) }
    if (back != null) Dots(covers.drop(1) + markers, back) { s.replace(m.copy(back = it)) }
}

@Composable
private fun PictureLooks(s: LiveSession, m: LivePicture) {
    val plain = m.plain ?: m.path
    val small by produceState<Map<Tone?, ImageBitmap>>(emptyMap(), plain) {
        value = withContext(Dispatchers.Default) {
            val b = runCatching { PdfTools.decodeSampled(File(plain), 240) }.getOrNull() ?: return@withContext emptyMap()
            buildMap { put(null, b.asImageBitmap()); for (t in Tone.entries) put(t, runCatching { PhotoTones.apply(b, LiveTone(t)) }.getOrDefault(b).asImageBitmap()) }
        }
    }
    Looks(m.tone, emptySet(), { s.settle(); s.enhance(m, it) }) { look, mod ->
        Box(mod, contentAlignment = Alignment.Center) {
            small[look]?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            if (look != null && s.enhancing == m.id to look) LoadingIndicator(Modifier.size(32.dp))
        }
    }
}

/** The same for everything on a page. */
@Composable
private fun Always(s: LiveSession, m: LiveMark) {
    val several = (s.page?.marks?.size ?: 0) > 1
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        LabelIcon(Icons.Rounded.LibraryAdd, "On every page", Modifier.weight(1f), tile = true, enabled = m is LiveThing && s.doc.pages.size > 1) { s.onEveryPage(m.id) }
        LabelIcon(Icons.Rounded.ContentCopy, "Copy", Modifier.weight(1f), tile = true, enabled = m !is LiveBand) { s.duplicateMark(m.id) }
        LabelIcon(Icons.Rounded.FlipToFront, "To the front", Modifier.weight(1f), tile = true, enabled = several) { s.edit { it.reorder(s.current, m.id, front = true) } }
        LabelIcon(Icons.Rounded.FlipToBack, "To the back", Modifier.weight(1f), tile = true, enabled = several) { s.edit { it.reorder(s.current, m.id, front = false) } }
    }
}

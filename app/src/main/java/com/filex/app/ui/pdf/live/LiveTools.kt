package com.filex.app.ui.pdf.live

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AddPhotoAlternate
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.BorderColor
import androidx.compose.material.icons.rounded.BrandingWatermark
import androidx.compose.material.icons.rounded.Brush
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.Crop
import androidx.compose.material.icons.rounded.Draw
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.FormatListNumbered
import androidx.compose.material.icons.rounded.HideSource
import androidx.compose.material.icons.rounded.Interests
import androidx.compose.material.icons.rounded.LibraryAdd
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.VerticalAlignTop
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import com.filex.app.core.pdf.LiveNumbers
import com.filex.app.core.pdf.WatermarkSpec
import com.filex.app.ui.common.FxLabel
import com.filex.app.ui.common.sheetSides
import kotlinx.coroutines.launch

/** What the tools can't do by themselves: open pickers, sheets and dialogs of the screen. */
internal class LiveActions(
    val add: () -> Unit, val picture: () -> Unit, val sign: () -> Unit, val info: () -> Unit, val more: (List<Tool>) -> Unit,
    val watermarkPicture: () -> Unit, val startCrop: () -> Unit, val finishCrop: (Boolean) -> Unit,
)

/** What a tool is about. */
internal enum class About(val title: String) { THINGS("On the page"), PAGE("This page"), ALL("The whole PDF") }

internal class Tool(val about: About, val icon: ImageVector, val label: String, val run: () -> Unit)

/** All of them, those that are wanted most come first. */
private fun tools(s: LiveSession, does: LiveActions): List<Tool> = listOfNotNull(
    if (s.hasForm) Tool(About.ALL, Icons.Rounded.Checklist, "Fill form") { s.start(LiveTool.FORM) } else null,
    Tool(About.ALL, Icons.Rounded.Add, "Add") { does.add() },
    Tool(About.THINGS, Icons.Rounded.TextFields, "Text") { s.addText() },
    Tool(About.THINGS, Icons.Rounded.Draw, "Sign") { does.sign() },
    Tool(About.THINGS, Icons.Rounded.Brush, "Draw") { s.start(LiveTool.DRAW) },
    Tool(About.THINGS, Icons.Rounded.BorderColor, "Highlight") { s.start(LiveTool.MARK) },
    Tool(About.THINGS, Icons.Rounded.AddPhotoAlternate, "Picture") { does.picture() },
    Tool(About.THINGS, Icons.Rounded.Interests, "Shapes") { s.start(LiveTool.SHAPE) },
    Tool(About.THINGS, Icons.Rounded.HideSource, "Redact") { s.start(LiveTool.HIDE) },
    Tool(About.PAGE, Icons.Rounded.AutoFixHigh, "Enhance") { s.start(LiveTool.ENHANCE) },
    Tool(About.PAGE, Icons.Rounded.Crop, "Crop") { does.startCrop() },
    Tool(About.PAGE, Icons.AutoMirrored.Rounded.RotateRight, "Rotate") { s.page?.let { s.turnPages(setOf(it.id)) } },
    Tool(About.PAGE, Icons.Rounded.LibraryAdd, "Copy page") { s.page?.let { s.duplicatePage(it.id) } },
    Tool(About.ALL, Icons.Rounded.BrandingWatermark, "Watermark") { s.start(LiveTool.WATERMARK); if (s.doc.watermark == null) s.edit { it.copy(watermark = WatermarkSpec()) } },
    Tool(About.ALL, Icons.Rounded.FormatListNumbered, "Numbers") { s.start(LiveTool.NUMBERS); if (s.doc.numbers == null) s.edit { it.copy(numbers = LiveNumbers()) } },
    Tool(About.ALL, Icons.Rounded.VerticalAlignTop, "Header") { s.start(LiveTool.LINES) },
    Tool(About.ALL, Icons.Rounded.EditNote, "Details") { does.info() },
)

/** The tools while none is open: the first few below the page and the others one tap away, or all of them beside it ([side]). */
@Composable
internal fun Tools(s: LiveSession, does: LiveActions, side: Boolean) {
    val all = tools(s, does)
    if (side) { ToolGrid(all, all.first(), Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp)) { it.run() }; return }
    val room = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    // A form is there to be filled in: that comes on top of the usual five.
    val n = (room / 84.dp).toInt().coerceAtLeast(if (s.hasForm) 6 else 5)
    val here = if (all.size <= n) all else all.take(n - 1)
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp)) {
        here.forEach { t -> LabelIcon(t.icon, t.label, Modifier.weight(1f), strong = t === all.first(), onClick = t.run) }
        if (here.size < all.size) LabelIcon(Icons.Rounded.MoreHoriz, "More", Modifier.weight(1f)) { does.more(all.drop(here.size)) }
    }
}

/** Tools in rows of four, by what they're about. */
@Composable
private fun ToolGrid(tools: List<Tool>, strong: Tool?, modifier: Modifier, onPick: (Tool) -> Unit) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        for (about in About.entries) {
            val some = tools.filter { it.about == about }
            if (some.isEmpty()) continue
            FxLabel(about.title, Modifier.padding(start = 6.dp, top = 6.dp))
            some.chunked(4).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    row.forEach { t -> LabelIcon(t.icon, t.label, Modifier.weight(1f), tile = true, strong = t === strong) { onPick(t) } }
                    repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** The tools there was no room for below the page. */
@Composable
internal fun MoreSheet(tools: List<Tool>, onDismiss: () -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state) {
        ToolGrid(tools, null, Modifier.verticalScroll(rememberScrollState()).sheetSides().padding(horizontal = 12.dp).padding(bottom = 16.dp)) { t ->
            t.run()
            scope.launch { state.hide() }.invokeOnCompletion { onDismiss() }
        }
    }
}

package com.filex.app.ui.settings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import com.filex.app.ui.common.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.filex.app.data.Settings
import com.filex.app.data.TopStyle
import com.filex.app.data.TrayStyle
import com.filex.app.ui.browser.BrowserViewModel
import com.filex.app.ui.common.TaskSheet
import com.filex.app.ui.common.canBlur
import com.filex.app.ui.common.joinedShape

/** Settings → Look: how the bars at the top and the bottom look, each picked from a sheet with small pictures, and what the dock holds. */
@Composable
internal fun BarStyles(s: Settings, vm: BrowserViewModel) {
    var open by rememberSaveable { mutableIntStateOf(0) }
    Choice("Top bar", s.topStyle.label, { top(s.topStyle, it) }) { open = 1 }
    Choice("Button bar", s.trayStyle.label, { tray(s.trayStyle, it) }) { open = 2 }
    Choice(
        "Quick actions dock", if (!s.dock || s.dockActions.isEmpty()) "Off" else "${com.filex.app.util.Format.count(s.dockActions.size, "button")} above the bar while files are selected",
        { dock(s.dock && s.dockActions.isNotEmpty(), it) },
    ) { open = 3 }
    when (open) {
        1 -> StyleSheet("Top bar", "At the top of every screen", TopStyle.entries, s.topStyle, { it.label }, { it.hint }, { t, ink -> top(t, ink) }, vm::setTopStyle) { open = 0 }
        2 -> StyleSheet(
            "Button bar", "In the file browser, TeleDrive, vault, bin and music player", TrayStyle.entries, s.trayStyle, { it.label },
            { if (it == TrayStyle.GLASS && !canBlur) "Slightly see-through. The blur needs Android 12." else it.hint }, { t, ink -> tray(t, ink) }, vm::setTrayStyle,
        ) { open = 0 }
        3 -> com.filex.app.ui.browser.DockSheet(s, vm) { open = 0 }
    }
}

/** What's chosen now, with its picture; a tap shows them all. */
@Composable
private fun Choice(title: String, now: String, picture: DrawScope.(Inks) -> Unit, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f).padding(end = 12.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(now, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    Picture(picture)
}

@Composable
private fun <T> StyleSheet(
    title: String, where: String, styles: List<T>, value: T, name: (T) -> String, hint: (T) -> String, picture: DrawScope.(T, Inks) -> Unit, onPick: (T) -> Unit, onDismiss: () -> Unit,
) = TaskSheet(title, where, onDismiss) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.weight(1f, fill = false).clip(RoundedCornerShape(20.dp)).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        styles.forEachIndexed { i, t ->
            val on = t == value
            Surface(shape = joinedShape(i == 0, i == styles.lastIndex), color = if (on) cs.primaryContainer else cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.selectable(on, role = Role.RadioButton) { onPick(t) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Picture { picture(t, it) }
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name(t), style = MaterialTheme.typography.titleSmall)
                        Text(hint(t), style = MaterialTheme.typography.bodySmall, color = if (on) cs.onPrimaryContainer else cs.onSurfaceVariant)
                    }
                    Spacer(Modifier.width(10.dp))
                    if (on) Icon(Icons.Rounded.CheckCircle, null, Modifier.size(22.dp), tint = cs.primary) else Spacer(Modifier.size(22.dp))
                }
            }
        }
    }
}

private class Inks(val page: Color, val line: Color, val bar: Color, val mark: Color, val main: Color)

@Composable
private fun Picture(draw: DrawScope.(Inks) -> Unit) {
    val cs = com.filex.app.ui.theme.LocalSolid.current
    val inks = Inks(cs.surface, cs.onSurface.copy(alpha = 0.14f), cs.surfaceContainerHighest, cs.onSurfaceVariant, cs.primary)
    Canvas(Modifier.size(92.dp, 60.dp).clip(RoundedCornerShape(12.dp))) {
        drawRect(inks.page)
        draw(inks)
    }
}

// The pictures are 92 x 60. Pieces are given by where they start and how big they are.
private fun DrawScope.piece(c: Color, x: Float, y: Float, w: Float, h: Float, round: Float) =
    drawRoundRect(c, Offset(x.dp.toPx(), y.dp.toPx()), Size(w.dp.toPx(), h.dp.toPx()), CornerRadius(round.dp.toPx()))

private fun DrawScope.dot(c: Color, x: Float, y: Float, r: Float = 1.8f) = drawCircle(c, r.dp.toPx(), Offset(x.dp.toPx(), y.dp.toPx()))

private fun DrawScope.files(ink: Inks, from: Float) {
    var y = from
    while (y < 60f) { piece(ink.line, 8f, y, 7f, 7f, 2.5f); piece(ink.line, 20f, y + 1f, if (y.toInt() % 2 == 0) 46f else 34f, 2.2f, 1f); piece(ink.line, 20f, y + 4.6f, 22f, 1.8f, 1f); y += 13f }
}

private fun DrawScope.tray(t: TrayStyle, ink: Inks) {
    files(ink, 5f)
    val y = 42f; val mid = y + 6.5f
    fun pill(x: Float, w: Float, c: Color = ink.bar) = piece(c, x, y, w, 13f, 6.5f)
    fun marks(vararg x: Float) = x.forEach { dot(ink.mark, it, mid) }
    when (t) {
        TrayStyle.PILL -> { pill(6f, 80f); marks(15f, 29f, 63f, 77f); piece(ink.main, 38f, y + 2f, 16f, 9f, 4.5f) }
        TrayStyle.NEW_BUTTON -> { pill(6f, 62f); marks(15f, 30f, 45f, 59f); piece(ink.main, 72f, y, 14f, 13f, 4.5f) }
        TrayStyle.SEPARATE -> { for (i in 0..4) if (i != 2) { pill(6f + i * 16.4f, 14f); marks(13f + i * 16.4f) }; piece(ink.main, 38.8f, y, 14f, 13f, 4.5f) }
        TrayStyle.SMALL -> { pill(20f, 52f); marks(26f, 35f, 57f, 66f); piece(ink.main, 40.5f, y + 2f, 11f, 9f, 4.5f) }
        TrayStyle.GLASS -> {
            pill(6f, 80f, ink.bar.copy(alpha = 0.55f)); marks(15f, 29f, 63f, 77f); piece(ink.main.copy(alpha = 0.7f), 38f, y + 2f, 16f, 9f, 4.5f)
            drawRoundRect(ink.mark.copy(alpha = 0.5f), Offset(6.dp.toPx(), y.dp.toPx()), Size(80.dp.toPx(), 13.dp.toPx()), CornerRadius(6.5.dp.toPx()), style = Stroke(1.dp.toPx()))
        }
        TrayStyle.FOLDING -> { pill(38f, 30f, ink.bar.copy(alpha = 0.45f)); dot(ink.mark.copy(alpha = 0.45f), 48f, mid); dot(ink.mark.copy(alpha = 0.45f), 59f, mid); piece(ink.main, 72f, y, 14f, 13f, 4.5f) }
    }
}

private fun DrawScope.dock(on: Boolean, ink: Inks) {
    files(ink, 5f)
    if (on) { piece(ink.bar, 18f, 27f, 56f, 12f, 6f); for (i in 0..4) dot(ink.main, 26f + i * 10f, 33f, 2.6f) }
    piece(ink.bar, 6f, 42f, 80f, 13f, 6.5f)
    for (i in 0..4) dot(ink.mark, 15f + i * 15.5f, 48.5f)
}

private fun DrawScope.top(t: TopStyle, ink: Inks) {
    fun name(x: Float, y: Float, w: Float, h: Float = 3f) = piece(ink.mark, x, y, w, h, h / 2f)
    when (t) {
        TopStyle.FLAT -> { piece(ink.bar, 0f, 0f, 92f, 16f, 0f); dot(ink.mark, 9f, 8f); name(17f, 6.5f, 30f); dot(ink.mark, 74f, 8f); dot(ink.mark, 83f, 8f); files(ink, 22f) }
        TopStyle.FLOATING -> { piece(ink.bar, 5f, 4f, 82f, 15f, 7.5f); dot(ink.mark, 13f, 11.5f); name(21f, 10f, 28f); dot(ink.mark, 70f, 11.5f); dot(ink.mark, 79f, 11.5f); files(ink, 24f) }
    }
}

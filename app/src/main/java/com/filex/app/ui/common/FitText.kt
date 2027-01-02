package com.filex.app.ui.common

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints

/** One line that says as much as there's room for: the first of [texts] that fits whole. If none does, the last one is cut. */
@Composable
fun FitText(texts: List<String>, style: TextStyle, color: Color, modifier: Modifier = Modifier) = Layout(
    { texts.forEach { Text(it, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis) } }, modifier,
) { all, room ->
    val one = all.firstOrNull { it.maxIntrinsicWidth(Constraints.Infinity) <= room.maxWidth } ?: all.last()
    val line = one.measure(room.copy(minWidth = 0, minHeight = 0))
    layout(line.width, line.height) { line.place(0, 0) }
}

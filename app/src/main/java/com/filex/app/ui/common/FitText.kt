package com.filex.app.ui.common

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.isSpecified

/** One line that says as much as there's room for: the first of [texts] that fits whole. If none does, the last one is cut. */
@Composable
fun FitText(texts: List<String>, style: TextStyle, color: Color, modifier: Modifier = Modifier) =
    FirstThatFits(texts.first(), texts.map { it to style }, color, modifier)

private val SMALLER = listOf(1f, 0.92f, 0.85f, 0.78f)

/** One line that stays whole: where there's little room for it, its letters get a bit smaller. */
@Composable
fun WholeText(text: String, style: TextStyle, modifier: Modifier = Modifier, color: Color = Color.Unspecified) =
    FirstThatFits(text, SMALLER.map { text to style.copy(fontSize = style.fontSize * it) }, color, modifier)

/** [WholeText] on a button, in the button's own letters. */
@Composable
fun ButtonText(text: String) = WholeText(text, LocalTextStyle.current.let { if (it.fontSize.isSpecified) it else MaterialTheme.typography.labelLarge })

@Composable
private fun FirstThatFits(said: String, choices: List<Pair<String, TextStyle>>, color: Color, modifier: Modifier) = Layout(
    { choices.forEach { (text, style) -> Text(text, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
    // All of them are there and only one shows: a screen reader must not read them out one after the other.
    modifier.clearAndSetSemantics { text = AnnotatedString(said) },
) { all, room ->
    val one = all.firstOrNull { it.maxIntrinsicWidth(Constraints.Infinity) <= room.maxWidth } ?: all.last()
    val line = one.measure(room.copy(minWidth = 0, minHeight = 0))
    layout(line.width, line.height) { line.place(0, 0) }
}

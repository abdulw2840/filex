package com.filex.app.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.filex.app.ui.theme.LocalLayers
import com.filex.app.ui.theme.LocalLook
import com.filex.app.ui.theme.LocalSolid
import androidx.compose.material3.Surface as PlainSurface

// Material's Surface for the whole app. In the glass theme a card on a page gets its light edge here, and whatever floats
// over other content (it has a shadow) is solid, so no screen has to think about it.

/** What's inside a pane already: one edge around a card is enough. */
internal val LocalInPane = compositionLocalOf { false }

/** The light edge of a pane of glass, brighter at the top; null without the glass theme. */
@Composable
fun glassEdge(): BorderStroke? {
    if (!LocalLook.current.glass) return null
    val cs = MaterialTheme.colorScheme
    return BorderStroke(
        1.dp,
        if (cs.background.luminance() < 0.5f) Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.20f), Color.White.copy(alpha = 0.06f)))
        else Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.95f), cs.onSurface.copy(alpha = 0.10f))),
    )
}

/** Clipped to [shape] and filled with [color]; in the glass theme with the edge every pane there has. For what isn't a [Surface]. */
@Composable
fun Modifier.pane(shape: Shape, color: Color): Modifier {
    val sees = LocalLook.current.glass && color.alpha > 0.02f && color.alpha < 1f && !LocalInPane.current
    val edge = if (sees) glassEdge() else null
    return clip(shape).background(here(color)).then(if (edge != null) Modifier.border(edge, shape) else Modifier)
}

/** [c] as it has to be where it's used: a color of the page that's taken into a pane becomes the one that can be seen there. */
@Composable
internal fun here(c: Color): Color {
    val layers = LocalLayers.current
    return if (layers == null || !LocalInPane.current) c else layers.pane.like(c, layers.page)
}

/** Text on [color], whichever of the two layers it comes from. */
@Composable
private fun inkOn(color: Color): Color {
    val layers = LocalLayers.current ?: return contentColorFor(color)
    return layers.page.contentColorFor(color).takeOrElse { layers.pane.contentColorFor(color) }.takeOrElse { LocalContentColor.current }
}

private class Pane(val color: Color, val edge: BorderStroke?)

@Composable
private fun pane(shape: Shape, color: Color, shadow: Dp, border: BorderStroke?): Pane {
    if (!LocalLook.current.glass) return Pane(color, border)
    val layers = LocalLayers.current
    val solid = when {
        shadow <= 0.dp -> here(color)
        layers == null -> LocalSolid.current.like(color, MaterialTheme.colorScheme)
        else -> LocalSolid.current.like(layers.page.like(color, layers.pane), layers.page)
    }
    val sees = color.alpha > 0.02f && color.alpha < 1f
    return Pane(solid, border ?: if (sees && shape != RectangleShape && !LocalInPane.current) glassEdge() else null)
}

/** The solid colour that stands for [c] of the see-through scheme [thin]; any other colour stays as it is. */
internal fun ColorScheme.like(c: Color, thin: ColorScheme): Color = when (c) {
    thin.surfaceContainerLowest -> surfaceContainerLowest
    thin.surfaceContainerLow -> surfaceContainerLow
    thin.surfaceContainer -> surfaceContainer
    thin.surfaceContainerHigh -> surfaceContainerHigh
    thin.surfaceContainerHighest -> surfaceContainerHighest
    thin.primaryContainer -> primaryContainer
    thin.secondaryContainer -> secondaryContainer
    thin.tertiaryContainer -> tertiaryContainer
    thin.errorContainer -> errorContainer
    else -> c
}

@Composable
fun Surface(
    modifier: Modifier = Modifier, shape: Shape = RectangleShape, color: Color = MaterialTheme.colorScheme.surface, contentColor: Color = inkOn(color),
    tonalElevation: Dp = 0.dp, shadowElevation: Dp = 0.dp, border: BorderStroke? = null, content: @Composable () -> Unit,
) {
    val p = pane(shape, color, shadowElevation, border)
    PlainSurface(modifier, shape, p.color, contentColor, tonalElevation, shadowElevation, p.edge) { Inside(p, content) }
}

@Composable
fun Surface(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = RectangleShape, color: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = inkOn(color), tonalElevation: Dp = 0.dp, shadowElevation: Dp = 0.dp, border: BorderStroke? = null,
    interactionSource: MutableInteractionSource? = null, content: @Composable () -> Unit,
) {
    val p = pane(shape, color, shadowElevation, border)
    PlainSurface(onClick, modifier, enabled, shape, p.color, contentColor, tonalElevation, shadowElevation, p.edge, interactionSource) { Inside(p, content) }
}

@Composable
private fun Inside(p: Pane, content: @Composable () -> Unit) {
    if (!LocalLook.current.glass) content() else OnPane(LocalInPane.current || p.edge != null, content)
}

/**
 * [content] with the colors for what lies on a pane, if it does ([inPane]). Built the same way in both cases: a card that
 * becomes a pane, being chosen, keeps what's in it.
 */
@Composable
internal fun OnPane(inPane: Boolean, content: @Composable () -> Unit) {
    val layers = LocalLayers.current
    CompositionLocalProvider(LocalInPane provides inPane) {
        if (layers == null) content()
        else {
            val style = LocalTextStyle.current
            MaterialTheme(colorScheme = if (inPane) layers.pane else layers.page) { ProvideTextStyle(style, content) }
        }
    }
}

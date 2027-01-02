package com.filex.app.ui.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
    return clip(shape).background(color).then(if (edge != null) Modifier.border(edge, shape) else Modifier)
}

private class Pane(val color: Color, val edge: BorderStroke?)

@Composable
private fun pane(shape: Shape, color: Color, shadow: Dp, border: BorderStroke?): Pane {
    if (!LocalLook.current.glass) return Pane(color, border)
    val solid = if (shadow > 0.dp) LocalSolid.current.like(color, MaterialTheme.colorScheme) else color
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
    modifier: Modifier = Modifier, shape: Shape = RectangleShape, color: Color = MaterialTheme.colorScheme.surface, contentColor: Color = contentColorFor(color),
    tonalElevation: Dp = 0.dp, shadowElevation: Dp = 0.dp, border: BorderStroke? = null, content: @Composable () -> Unit,
) {
    val p = pane(shape, color, shadowElevation, border)
    PlainSurface(modifier, shape, p.color, contentColor, tonalElevation, shadowElevation, p.edge) { Inside(p, content) }
}

@Composable
fun Surface(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, shape: Shape = RectangleShape, color: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = contentColorFor(color), tonalElevation: Dp = 0.dp, shadowElevation: Dp = 0.dp, border: BorderStroke? = null,
    interactionSource: MutableInteractionSource? = null, content: @Composable () -> Unit,
) {
    val p = pane(shape, color, shadowElevation, border)
    PlainSurface(onClick, modifier, enabled, shape, p.color, contentColor, tonalElevation, shadowElevation, p.edge, interactionSource) { Inside(p, content) }
}

@Composable
private fun Inside(p: Pane, content: @Composable () -> Unit) =
    if (p.edge != null && !LocalInPane.current) CompositionLocalProvider(LocalInPane provides true, content = content) else content()

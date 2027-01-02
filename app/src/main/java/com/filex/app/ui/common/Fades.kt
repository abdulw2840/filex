package com.filex.app.ui.common

import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** A row that runs on past its side fades out there, instead of being cut off in the middle of a letter. Goes after the background. */
fun Modifier.fadesAtEnds(state: ScrollableState, reach: Dp = 28.dp): Modifier =
    graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val w = reach.toPx().coerceAtMost(size.width / 2)
        val toRight = layoutDirection == LayoutDirection.Ltr
        fun fade(left: Boolean) {
            val from = if (left) 0f else size.width; val to = if (left) w else size.width - w
            drawRect(
                Brush.horizontalGradient(0f to Color.Transparent, 1f to Color.Black, startX = from, endX = to),
                Offset(if (left) 0f else size.width - w, 0f), Size(w, size.height), blendMode = BlendMode.DstIn,
            )
        }
        if (state.canScrollBackward) fade(left = toRight)
        if (state.canScrollForward) fade(left = !toRight)
    }

package com.filex.app.ui.common

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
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
import com.filex.app.ui.theme.motionFastEffects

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

/**
 * What has been scrolled up fades out under the title or the tabs, instead of being cut off by a line nobody sees. Goes before
 * the scrolling itself. Over a plain page it's the page's [color] laid over the edge, which costs nothing.
 */
@Composable
fun Modifier.softTop(state: ScrollableState, color: Color = MaterialTheme.colorScheme.background): Modifier {
    val page = if (WallpaperState.on) null else color
    val much by animateFloatAsState(if (state.canScrollBackward) 1f else 0f, motionFastEffects(), label = "top")
    if (page != null) return drawWithContent {
        drawContent()
        if (much > 0f) drawRect(Brush.verticalGradient(listOf(page, page.copy(alpha = 0f)), endY = SOFT_TOP.toPx()), size = Size(size.width, SOFT_TOP.toPx()), alpha = much.coerceIn(0f, 1f))
    }
    return graphicsLayer { compositingStrategy = if (much > 0f) CompositingStrategy.Offscreen else CompositingStrategy.Auto }.drawWithContent {
        drawContent()
        if (much > 0f) drawRect(
            Brush.verticalGradient(listOf(Color.Black.copy(alpha = 1f - much.coerceIn(0f, 1f)), Color.Black), endY = SOFT_TOP.toPx()),
            size = Size(size.width, SOFT_TOP.toPx()), blendMode = BlendMode.DstIn,
        )
    }
}

private val SOFT_TOP = 14.dp

/** A page's own column that scrolls, with [softTop]. */
@Composable
fun Modifier.pageScroll(): Modifier { val s = rememberScrollState(); return softTop(s).verticalScroll(s) }

/** A page's list, with [softTop]. */
@Composable
fun PageList(
    modifier: Modifier = Modifier, state: LazyListState = rememberLazyListState(), contentPadding: PaddingValues = PaddingValues(0.dp),
    verticalArrangement: Arrangement.Vertical = Arrangement.Top, horizontalAlignment: Alignment.Horizontal = Alignment.Start, content: LazyListScope.() -> Unit,
) = LazyColumn(modifier.softTop(state), state, contentPadding, verticalArrangement = verticalArrangement, horizontalAlignment = horizontalAlignment, content = content)

/** A page's grid, with [softTop]. */
@Composable
fun PageGrid(
    columns: GridCells, modifier: Modifier = Modifier, state: LazyGridState = rememberLazyGridState(), contentPadding: PaddingValues = PaddingValues(0.dp),
    horizontalArrangement: Arrangement.Horizontal = Arrangement.Start, verticalArrangement: Arrangement.Vertical = Arrangement.Top, content: LazyGridScope.() -> Unit,
) = LazyVerticalGrid(
    columns, modifier.softTop(state), state, contentPadding, horizontalArrangement = horizontalArrangement, verticalArrangement = verticalArrangement, content = content,
)

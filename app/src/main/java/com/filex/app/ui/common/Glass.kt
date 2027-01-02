package com.filex.app.ui.common

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.filex.app.ui.theme.LocalSolid
import kotlin.math.ceil

/** Blurring what's drawn needs Android 12. */
@get:androidx.annotation.ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
val canBlur: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

/** What the bar that floats over a screen knows about the content behind it. One for each screen. */
@Stable
class Behind {
    /** Scrolled down: a bar that folds is folded. */
    var folded by mutableStateOf(false)

    /** The content as it was last drawn, and where it is. */
    internal var layer by mutableStateOf<GraphicsLayer?>(null)
    internal var place: LayoutCoordinates? = null

    /** Changes when the content does, so glass over it is drawn again. Only ever written while drawing, never read there. */
    internal var stamp by mutableLongStateOf(0L)
    private var changes = 0L
    internal fun changed() { stamp = ++changes }

    internal val scroll = object : NestedScrollConnection {
        private var run = 0f
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (layer != null) changed()
            // Down counts only while the list really moves; up counts at its top too, so a folded bar can always be brought back.
            val step = if (consumed.y < 0f) consumed.y else if (available.y > 0f) consumed.y + available.y else consumed.y
            if ((step < 0f) != (run < 0f)) run = 0f
            run += step
            if (run < -FAR) folded = true else if (run > FAR) folded = false
            return Offset.Zero
        }
    }

    private companion object { const val FAR = 24f }
}

val LocalBehind = compositionLocalOf { Behind() }

/** Keeps what's drawn here for [glass] over it. */
internal fun Modifier.keptFor(behind: Behind, layer: GraphicsLayer): Modifier =
    // A layer of its own: glass that's drawn again must not draw this again, or the two would keep each other busy.
    graphicsLayer { }.onGloballyPositioned { behind.place = it }.drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        drawLayer(layer)
        behind.changed()
    }

/**
 * Glass: what's behind it shows through, blurred, under a thin tint that keeps the icons on it readable. Where Android
 * can't blur, the tint is nearly solid instead.
 */
@Composable
fun Modifier.glass(shape: Shape): Modifier {
    val cs = MaterialTheme.colorScheme
    val behind = LocalBehind.current
    val back = rememberBackdrop()
    val tint = LocalSolid.current.surfaceContainerHigh
    val edge = glassEdge() ?: BorderStroke(1.dp, cs.onSurface.copy(alpha = 0.14f))
    val soft = with(LocalDensity.current) { 20.dp.toPx() }
    val blurred = rememberGraphicsLayer()
    val effect = remember(soft) { BlurEffect(soft, soft, TileMode.Clamp) }
    val me = remember { arrayOfNulls<LayoutCoordinates>(1) }
    return clip(shape).onGloballyPositioned { me[0] = it }.drawBehind {
        behind.stamp
        val source = behind.layer
        val from = behind.place; val to = me[0]
        if (canBlur && source != null && !source.isReleased && from?.isAttached == true && to?.isAttached == true) {
            val at = from.localPositionOf(to, Offset.Zero)
            blurred.renderEffect = effect
            blurred.record(IntSize(ceil(size.width).toInt(), ceil(size.height).toInt())) {
                translate(-at.x, -at.y) { back(Size(from.size.width.toFloat(), from.size.height.toFloat())); drawLayer(source) }
            }
            drawLayer(blurred)
            drawRect(tint.copy(alpha = 0.60f))
        } else drawRect(tint.copy(alpha = 0.94f))
    }.border(edge, shape)
}

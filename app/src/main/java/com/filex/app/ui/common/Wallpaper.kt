package com.filex.app.ui.common

import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import com.filex.app.ui.theme.LocalLayers
import com.filex.app.ui.theme.LocalLook
import com.filex.app.ui.theme.pictureStrength
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp

/** The user's background picture (Settings → Look). Empty path = none: screens look as before. */
object WallpaperState {
    var path by mutableStateOf("")
    var alpha by mutableFloatStateOf(0.35f)

    /** The picture softened, and what it's like under text; null while it's being looked at, or without one. */
    var soft by mutableStateOf<SoftPicture?>(null)

    /** There is a path but no picture to be had from it: deleted, or damaged. */
    var unreadable by mutableStateOf(false)

    /** Something is drawn behind the pages: the picture, or the soft colours of the glass theme. */
    val on: Boolean
        @Composable get() = path.isNotEmpty() || LocalLook.current.glass
}

/** Draws the background picture (or the glass theme's soft colours) behind a screen; pair with [wallpaperContainer] as the Scaffold color. */
@Composable
fun Modifier.wallpaper(): Modifier {
    if (!WallpaperState.on) return this
    val back = rememberBackdrop()
    // Drawn behind the content only (never measured), so no picture can change a screen's or the side menu's size.
    return this.drawBehind { back(size) }
}

/** [wallpaper] for a page that's read or written on: in the glass theme only. A sharp picture right under a text is hard on the eyes. */
@Composable
fun Modifier.softWallpaper(): Modifier = if (LocalLook.current.glass) wallpaper() else this

/** The Scaffold color that goes with [softWallpaper]. */
@Composable
fun softWallpaperContainer(): Color = if (LocalLook.current.glass) Color.Transparent else MaterialTheme.colorScheme.background

/** The colors of the page, also inside a card, which has its own in the light glass theme. */
@Composable
private fun pageColors() = LocalLayers.current?.page ?: MaterialTheme.colorScheme

/** How strongly the picture shows right now: what the user chose ([wish]), or as much of it as still lets everything be read. */
@Composable
internal fun pictureStrength(wish: Float = WallpaperState.alpha): Float {
    val cs = pageColors()
    val tone = WallpaperState.soft?.tone(cs.background.luminance() < 0.5f); val glass = LocalLook.current.glass
    return remember(cs, tone, wish, glass) { cs.pictureStrength(wish, tone, glass) }
}

/**
 * What's behind a page of the given size. With a picture, the glass theme shows it softened, as through frosted glass: then
 * everything on the page is a pane over the same soft picture. Glass over a page draws this once more, to blur it.
 */
@Composable
internal fun rememberBackdrop(): DrawScope.(Size) -> Unit {
    val cs = pageColors()
    val p = WallpaperState.path
    val glass = LocalLook.current.glass
    val soft = WallpaperState.soft?.takeIf { it.path == p }
    val alpha = pictureStrength()
    val none = p.isEmpty() || WallpaperState.unreadable
    val painter = when {
        none || glass && soft == null -> null
        glass -> remember(soft) { BitmapPainter(soft!!.image, filterQuality = FilterQuality.Medium) }
        else -> rememberWallpaperPainter(p)
    }
    return { area ->
        drawRect(cs.background, size = area)
        if (painter != null) drawCropped(painter, alpha, area, if (glass && cs.background.luminance() >= 0.5f) soft?.lift else null)
        // True black stays true black: the panes alone are the glass there.
        else if (glass && none && cs.background != Color.Black) {
            // As strong as it can be with small text still easy to read right on it.
            val dark = cs.background.luminance() < 0.5f
            val far = maxOf(area.width, area.height * 0.62f)
            fun glow(c: Color, x: Float, y: Float, strength: Float, reach: Float) {
                val at = Offset(area.width * x, area.height * y); val r = (far * reach).coerceAtLeast(1f)
                drawRect(Brush.radialGradient(0f to c.copy(alpha = strength), 0.55f to c.copy(alpha = strength * 0.35f), 1f to c.copy(alpha = 0f), center = at, radius = r), size = area)
            }
            glow(cs.primary, 0.05f, 0.06f, if (dark) 0.32f else 0.24f, 0.95f)
            glow(cs.tertiary, 1.05f, 0.42f, if (dark) 0.28f else 0.20f, 0.85f)
            glow(cs.primary, 0.20f, 1.02f, if (dark) 0.24f else 0.18f, 0.80f)
        }
    }
}

/** Loads the picture scaled to about screen size (not the full camera resolution) to save memory. */
@Composable
fun rememberWallpaperPainter(path: String): androidx.compose.ui.graphics.painter.Painter {
    val ctx = coil3.compose.LocalPlatformContext.current
    val req = androidx.compose.runtime.remember(path) {
        coil3.request.ImageRequest.Builder(ctx).data(java.io.File(path)).size(1600, 1600).build()
    }
    return coil3.compose.rememberAsyncImagePainter(req)
}

/** Center-crops [painter] to fill the whole area, like ContentScale.Crop. */
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCropped(painter: androidx.compose.ui.graphics.painter.Painter, alpha: Float, area: Size = size, filter: ColorFilter? = null) {
    val s = painter.intrinsicSize
    if (s == androidx.compose.ui.geometry.Size.Unspecified || s.width <= 0f || s.height <= 0f) return
    val scale = maxOf(area.width / s.width, area.height / s.height)
    val w = s.width * scale; val h = s.height * scale
    clipRect(0f, 0f, area.width, area.height) {
        translate((area.width - w) / 2f, (area.height - h) / 2f) {
            with(painter) { draw(androidx.compose.ui.geometry.Size(w, h), alpha = alpha, colorFilter = filter) }
        }
    }
}

@Composable
fun wallpaperContainer(normal: Color = MaterialTheme.colorScheme.background): Color =
    if (WallpaperState.on) Color.Transparent else normal

/** The app's "working…" animation: Material 3 Expressive morphing shape, used instead of wavy lines. */
@androidx.compose.runtime.Composable
fun BusyIndicator(modifier: Modifier = Modifier) =
    androidx.compose.foundation.layout.Box(modifier, contentAlignment = androidx.compose.ui.Alignment.Center) {
        androidx.compose.material3.LoadingIndicator(androidx.compose.ui.Modifier.size(32.dp))
    }

/** Pull down to refresh, with the same morphing indicator. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@androidx.compose.runtime.Composable
fun FxPullToRefresh(
    isRefreshing: Boolean, onRefresh: () -> Unit, modifier: Modifier = Modifier,
    content: @androidx.compose.runtime.Composable androidx.compose.foundation.layout.BoxScope.() -> Unit,
) {
    val st = androidx.compose.material3.pulltorefresh.rememberPullToRefreshState()
    androidx.compose.material3.pulltorefresh.PullToRefreshBox(
        isRefreshing = isRefreshing, onRefresh = onRefresh, modifier = modifier, state = st,
        // A small bubble that slides down with the finger (the stock one is too big).
        indicator = {
            val f = if (isRefreshing) 1f else st.distanceFraction.coerceIn(0f, 1f)
            if (f > 0f) com.filex.app.ui.common.Surface(
                shape = androidx.compose.foundation.shape.CircleShape,
                color = com.filex.app.ui.theme.LocalSolid.current.surfaceContainerHigh, shadowElevation = 3.dp,
                modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter).graphicsLayer {
                    translationY = (f * 56.dp.toPx()) - 8.dp.toPx(); this.alpha = f; scaleX = 0.6f + 0.4f * f; scaleY = scaleX
                },
            ) {
                androidx.compose.material3.LoadingIndicator(Modifier.padding(3.dp).size(28.dp))
            }
        },
        content = content,
    )
}

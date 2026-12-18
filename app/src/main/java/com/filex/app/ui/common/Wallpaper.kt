package com.filex.app.ui.common

import androidx.compose.foundation.layout.padding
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp

/** The user's background picture (Settings → Browser). Empty path = none: screens look as before. */
object WallpaperState {
    var path by mutableStateOf("")
    var alpha by mutableFloatStateOf(0.35f)
    val on get() = path.isNotEmpty()
}

/** Draws the background picture behind a screen; pair with [wallpaperContainer] as the Scaffold color. */
@Composable
fun Modifier.wallpaper(): Modifier {
    val p = WallpaperState.path
    if (p.isEmpty()) return this
    val painter = rememberWallpaperPainter(p)
    val bg = MaterialTheme.colorScheme.background
    val alpha = WallpaperState.alpha
    // Drawn behind the content only (never measured), so no picture can change a screen's or the side menu's size.
    return this.drawBehind {
        drawRect(bg)
        drawCropped(painter, alpha)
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
fun androidx.compose.ui.graphics.drawscope.DrawScope.drawCropped(painter: androidx.compose.ui.graphics.painter.Painter, alpha: Float) {
    val s = painter.intrinsicSize
    if (s == androidx.compose.ui.geometry.Size.Unspecified || s.width <= 0f || s.height <= 0f) return
    val scale = maxOf(size.width / s.width, size.height / s.height)
    val w = s.width * scale; val h = s.height * scale
    clipRect {
        translate((size.width - w) / 2f, (size.height - h) / 2f) {
            with(painter) { draw(androidx.compose.ui.geometry.Size(w, h), alpha = alpha) }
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
            if (f > 0f) androidx.compose.material3.Surface(
                shape = androidx.compose.foundation.shape.CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 3.dp,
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

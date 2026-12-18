package com.filex.app.ui.common

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.paint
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
    val painter = coil3.compose.rememberAsyncImagePainter(java.io.File(p))
    return this.background(MaterialTheme.colorScheme.background).paint(painter, sizeToIntrinsics = false, contentScale = ContentScale.Crop, alpha = WallpaperState.alpha)
}

@Composable
fun wallpaperContainer(normal: Color = MaterialTheme.colorScheme.background): Color =
    if (WallpaperState.on) Color.Transparent else normal

/** The app's "working…" animation: Material 3 Expressive morphing shape, used instead of wavy lines. */
@androidx.compose.runtime.Composable
fun BusyIndicator(modifier: Modifier = Modifier) =
    androidx.compose.foundation.layout.Box(modifier, contentAlignment = androidx.compose.ui.Alignment.Center) {
        androidx.compose.material3.LoadingIndicator(androidx.compose.ui.Modifier.size(40.dp))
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
        indicator = {
            androidx.compose.material3.pulltorefresh.PullToRefreshDefaults.LoadingIndicator(
                state = st, isRefreshing = isRefreshing, modifier = Modifier.align(androidx.compose.ui.Alignment.TopCenter),
            )
        },
        content = content,
    )
}

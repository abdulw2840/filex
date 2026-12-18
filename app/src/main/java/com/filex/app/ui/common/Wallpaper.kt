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
    return this.background(MaterialTheme.colorScheme.background).paint(painter, contentScale = ContentScale.Crop, alpha = WallpaperState.alpha)
}

@Composable
fun wallpaperContainer(normal: Color = MaterialTheme.colorScheme.background): Color =
    if (WallpaperState.on) Color.Transparent else normal

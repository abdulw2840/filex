package com.filex.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import com.filex.app.data.TopStyle
import com.filex.app.data.TrayStyle

/** The shape of the bars, and whether everything is made of glass: Settings → Appearance. */
data class Look(val tray: TrayStyle = TrayStyle.PILL, val top: TopStyle = TopStyle.FLAT, val glass: Boolean = false)

val LocalLook = staticCompositionLocalOf { Look() }

/**
 * The theme's colours before glass thinned them. For whatever lies over other content and has to hide it: in the glass
 * theme the surfaceContainer colours of MaterialTheme are see-through.
 */
val LocalSolid = staticCompositionLocalOf { lightColorScheme() }

/** The surfaces as panes of glass over the soft colours of [com.filex.app.ui.common.wallpaper]. Pages themselves stay solid. */
internal fun ColorScheme.glass(dark: Boolean): ColorScheme {
    fun pane(c: Color, white: Float, alpha: Float) = lerp(c, Color.White, white).copy(alpha = alpha)
    return if (dark) copy(
        surfaceContainerLowest = pane(surfaceContainerLowest, 0.02f, 0.40f), surfaceContainerLow = pane(surfaceContainerLow, 0.05f, 0.50f),
        surfaceContainer = pane(surfaceContainer, 0.06f, 0.54f), surfaceContainerHigh = pane(surfaceContainerHigh, 0.08f, 0.58f),
        surfaceContainerHighest = pane(surfaceContainerHighest, 0.10f, 0.62f),
    ) else copy(
        surfaceContainerLowest = pane(surfaceContainerLowest, 0.7f, 0.50f), surfaceContainerLow = pane(surfaceContainerLow, 0.6f, 0.55f),
        surfaceContainer = pane(surfaceContainer, 0.4f, 0.58f), surfaceContainerHigh = pane(surfaceContainerHigh, 0.15f, 0.62f),
        surfaceContainerHighest = pane(surfaceContainerHighest, 0f, 0.66f),
    )
}

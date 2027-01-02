package com.filex.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.filex.app.data.TopStyle
import com.filex.app.data.TrayStyle

/** The shape of the bars, and whether everything is made of glass: Settings → Look. */
data class Look(val tray: TrayStyle = TrayStyle.PILL, val top: TopStyle = TopStyle.FLAT, val glass: Boolean = false)

val LocalLook = staticCompositionLocalOf { Look() }

/**
 * The colours for whatever lies over other content and has to hide it: in the glass theme those of MaterialTheme are
 * see-through. Without that theme they're the same.
 */
val LocalSolid = staticCompositionLocalOf { lightColorScheme() }

/**
 * The surfaces as panes of glass over [com.filex.app.ui.common.wallpaper]. In the dark a pane only ever lightens what it
 * lies on, the higher the more, so a card never becomes a dark box on a bright picture. Coloured containers are tinted
 * glass. Text is a little stronger than usual: what's behind it isn't one plain colour.
 */
internal fun ColorScheme.glass(dark: Boolean): ColorScheme {
    fun pane(alpha: Float) = lerp(Color.White, primary, 0.14f).copy(alpha = alpha)
    fun tinted(c: Color, alpha: Float) = c.copy(alpha = alpha)
    // A page is never brighter or darker than this: its own text couldn't be read on it.
    val pages = if (dark) listOf(Color.Black, Color(0.47f, 0.47f, 0.47f)) else listOf(Color.White, Color(0.45f, 0.45f, 0.45f))
    // Some colours carry light text on a light page, or the other way round: those let less through.
    fun tinted(c: Color, text: Color, least: Float): Color {
        var a = least
        while (a < 1f && pages.any { contrast(text, c.copy(alpha = a).compositeOver(it)) < READABLE }) a += 0.02f
        return c.copy(alpha = a.coerceAtMost(1f))
    }
    if (dark) {
        // On true black there's nothing behind a pane to lighten: it has to be seen by itself there.
        val more = if (background == Color.Black) 0.02f else 0f
        return copy(
            onSurface = lerp(onSurface, Color.White, 0.5f), onSurfaceVariant = lerp(onSurfaceVariant, Color.White, 0.45f),
            surfaceContainerLowest = pane(0.045f), surfaceContainerLow = pane(0.08f + more), surfaceContainer = pane(0.10f + more),
            surfaceContainerHigh = pane(0.13f + more), surfaceContainerHighest = pane(0.18f + more), surfaceVariant = pane(0.18f + more),
            primaryContainer = tinted(primaryContainer, onPrimaryContainer, 0.62f),
            secondaryContainer = tinted(lerp(secondaryContainer, secondary, 0.12f), onSecondaryContainer, 0.58f),
            tertiaryContainer = tinted(tertiaryContainer, onTertiaryContainer, 0.62f), errorContainer = tinted(errorContainer, onErrorContainer, 0.66f),
        )
    }
    return copy(
        onSurface = lerp(onSurface, Color.Black, 0.3f), onSurfaceVariant = lerp(onSurfaceVariant, Color.Black, 0.3f),
        surfaceContainerLowest = tinted(Color.White, 0.74f), surfaceContainerLow = tinted(Color.White, 0.58f), surfaceContainer = tinted(Color.White, 0.50f),
        surfaceContainerHigh = tinted(lerp(surfaceContainerHigh, primary, 0.05f), 0.62f), surfaceContainerHighest = tinted(lerp(surfaceContainerHighest, primary, 0.09f), 0.68f),
        surfaceVariant = tinted(lerp(surfaceContainerHighest, primary, 0.09f), 0.68f),
        primaryContainer = tinted(primaryContainer, onPrimaryContainer, 0.72f), secondaryContainer = tinted(secondaryContainer, onSecondaryContainer, 0.72f),
        tertiaryContainer = tinted(tertiaryContainer, onTertiaryContainer, 0.70f), errorContainer = tinted(errorContainer, onErrorContainer, 0.74f),
    )
}

/**
 * What lies on a pane. In the dark a second layer lightens once more; only second buttons and small icon tiles need a color that does
 * so too, their own is darker than most panes. A light pane is white already, and white on white can't be seen: there, fields and
 * tiles are a breath of ink instead, and tinted glass is stronger.
 */
internal fun ColorScheme.onPane(dark: Boolean): ColorScheme {
    if (dark) return copy(secondaryContainer = lerp(Color.White, secondary, 0.4f).copy(alpha = 0.21f), onSecondaryContainer = lerp(onSecondaryContainer, Color.White, 0.5f))
    val ink = lerp(onSurface, primary, 0.45f)
    fun Color.stronger() = copy(alpha = maxOf(alpha, 0.92f))
    return copy(
        surfaceContainerLow = ink.copy(alpha = 0.045f), surfaceContainer = ink.copy(alpha = 0.06f), surfaceContainerHigh = ink.copy(alpha = 0.08f),
        surfaceContainerHighest = ink.copy(alpha = 0.115f), surfaceVariant = ink.copy(alpha = 0.115f),
        primaryContainer = primaryContainer.stronger(), secondaryContainer = secondaryContainer.stronger(),
        tertiaryContainer = tertiaryContainer.stronger(), errorContainer = errorContainer.stronger(),
    )
}

/** The colors of a page and those of what lies on a pane there ([onPane]); only given where the two differ. */
internal class Layers(val page: ColorScheme, val pane: ColorScheme)

internal val LocalLayers = staticCompositionLocalOf<Layers?> { null }

/** [glass] as solid colours: what each pane looks like on [ground], the page on the whole. So a window has the colour of the cards. */
internal fun ColorScheme.solidOn(ground: Color): ColorScheme = copy(
    surfaceContainerLowest = surfaceContainerLowest.compositeOver(ground), surfaceContainerLow = surfaceContainerLow.compositeOver(ground),
    surfaceContainer = surfaceContainer.compositeOver(ground), surfaceContainerHigh = surfaceContainerHigh.compositeOver(ground),
    surfaceContainerHighest = surfaceContainerHighest.compositeOver(ground), surfaceVariant = surfaceVariant.compositeOver(ground),
    primaryContainer = primaryContainer.compositeOver(ground), secondaryContainer = secondaryContainer.compositeOver(ground),
    tertiaryContainer = tertiaryContainer.compositeOver(ground), errorContainer = errorContainer.compositeOver(ground),
)

/** What a picture is like under text: its brightest and its darkest part (single sparks don't count), and its colour on the whole. */
data class PictureTone(val bright: Color, val dark: Color, val average: Color) {
    /** How much brighter a dark picture is shown on a light page: so much that its brightest part is nearly white there. */
    val lift: Float get() = (0.92f / maxOf(bright.red, bright.green, bright.blue, 0.01f)).coerceIn(1f, 2.6f)

    fun lifted(): PictureTone {
        val by = lift
        fun more(c: Color) = Color((c.red * by).coerceAtMost(1f), (c.green * by).coerceAtMost(1f), (c.blue * by).coerceAtMost(1f))
        return PictureTone(more(bright), more(dark), more(average))
    }
}

/** How well one of the two can be read on the other: from 1, not at all, to 21. */
internal fun contrast(a: Color, b: Color): Float {
    val x = a.luminance() + 0.05f; val y = b.luminance() + 0.05f
    return if (x > y) x / y else y / x
}

/**
 * How strongly the background picture shows: as much as the user wants ([wish]). In the glass theme never so much that
 * text can't be read, wherever it lies and whatever the picture is: there the cards let it through too.
 */
internal fun ColorScheme.pictureStrength(wish: Float, tone: PictureTone?, glass: Boolean): Float {
    if (tone == null || !glass) return wish
    val panes = listOf(surfaceContainerLow, surfaceContainerHigh, surfaceContainerHighest)
    val light = background.luminance() >= 0.5f
    // Ink on a light card darkens it once more. In the dark that's a matter of the picture's very brightest spots only.
    val tile = if (light) onPane(dark = false).surfaceContainerHighest else Color.Transparent
    var a = wish
    while (a > FAINTEST) {
        val fits = listOf(tone.bright, tone.dark).all { part ->
            val page = part.copy(alpha = a).compositeOver(background)
            (!light || page.luminance() >= LIGHT) && (panes.map { it.compositeOver(page) } + page + tile.compositeOver(surfaceContainerLow.compositeOver(page))).all {
                contrast(onSurface, it) >= READABLE && contrast(onSurfaceVariant, it) >= READABLE && contrast(primary, it) >= STRONG
            }
        }
        if (fits) return a
        a -= 0.01f
    }
    return minOf(wish, FAINTEST)
}

/** What text needs at least, by the accessibility rules; and what headings and icons need. */
internal const val READABLE = 4.5f
internal const val STRONG = 3f
private const val FAINTEST = 0.08f

/** A light page never gets darker than this: a dark picture would only turn it grey. */
internal const val LIGHT = 0.52f

/** The page's colour on the whole: the theme's own, with as much of the picture as shows. */
internal fun ColorScheme.ground(tone: PictureTone?, strength: Float): Color = if (tone == null) background else tone.average.copy(alpha = strength).compositeOver(background)

package com.filex.app.ui.theme

import androidx.compose.runtime.getValue
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.filex.app.data.ThemeMode
import com.filex.app.ui.common.WallpaperState
import com.filex.app.ui.common.softPicture

internal val Dark = darkColorScheme(
    primary = Color(0xFFA8C7FA), onPrimary = Color(0xFF062E6F),
    primaryContainer = Color(0xFF0842A0), onPrimaryContainer = Color(0xFFD3E3FD),
    secondary = Color(0xFFBFC6DC), secondaryContainer = Color(0xFF3F4759),
    tertiary = Color(0xFFDEBCDF), tertiaryContainer = Color(0xFF583E5B),
    background = Color(0xFF111318), surface = Color(0xFF111318),
    surfaceContainerLowest = Color(0xFF0C0E13), surfaceContainerLow = Color(0xFF191C20),
    surfaceContainer = Color(0xFF1D2024), surfaceContainerHigh = Color(0xFF282A2F),
    surfaceContainerHighest = Color(0xFF33353A),
)

internal val Light = lightColorScheme(
    primary = Color(0xFF0B57D0), onPrimary = Color.White,
    primaryContainer = Color(0xFFD3E3FD), onPrimaryContainer = Color(0xFF041E49),
    secondary = Color(0xFF565F71), secondaryContainer = Color(0xFFDAE2F9),
    tertiary = Color(0xFF715573), tertiaryContainer = Color(0xFFFBD7FC),
    background = Color(0xFFF9F9FF), surface = Color(0xFFF9F9FF),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF3F3FA),
    surfaceContainer = Color(0xFFEDEDF4), surfaceContainerHigh = Color(0xFFE7E8EE),
    surfaceContainerHighest = Color(0xFFE2E2E9),
)

private val ExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp),
)

@Composable
fun FilexTheme(themeMode: ThemeMode, dynamicColor: Boolean, picture: String? = null, pureBlack: Boolean = false, accent: String = "", look: Look = Look(), content: @Composable () -> Unit) {
    val dark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val ctx = LocalContext.current
    // The clock and the icons next to it have to be readable on filex's theme, which needn't be the phone's, and which can
    // change while filex is open. The colours are the ones androidx puts behind the bar at the bottom on older phones.
    (ctx as? ComponentActivity)?.let { window ->
        DisposableEffect(window, dark) {
            window.enableEdgeToEdge(
                SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT) { dark },
                SystemBarStyle.auto(android.graphics.Color.argb(0xe6, 0xFF, 0xFF, 0xFF), android.graphics.Color.argb(0x80, 0x1b, 0x1b, 0x1b)) { dark },
            )
            onDispose { }
        }
    }
    // Seed color picked from the background picture (vibrant first), then a full Material You scheme from it.
    val seed by androidx.compose.runtime.produceState<Int?>(null, picture) {
        value = picture?.let { pictureSeed(it) }
    }
    val own = androidx.compose.runtime.remember(accent, dark) { accentScheme(accent, dark) } ?: if (dark) Dark else Light
    val fromPicture = androidx.compose.runtime.remember(seed, dark) { seed?.let { com.materialkolor.dynamicColorScheme(seedColor = Color(it), isDark = dark) } }
    // Kept while nothing about them changes: new colours have every page built again.
    val phone = androidx.compose.runtime.remember(ctx, androidx.compose.ui.platform.LocalConfiguration.current, dynamicColor, dark) {
        if (!dynamicColor || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) null else if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
    }
    val base = if (picture != null && fromPicture != null) fromPicture else phone ?: own
    val plain = androidx.compose.runtime.remember(base, dark, pureBlack) { if (dark && pureBlack) base.pureBlack() else base }
    // The background picture is looked at once: how it reads under text, and softened for the glass theme.
    val path = WallpaperState.path
    androidx.compose.runtime.LaunchedEffect(path) {
        WallpaperState.unreadable = false
        WallpaperState.soft = if (path.isEmpty()) null else softPicture(ctx.applicationContext, path)
        WallpaperState.unreadable = path.isNotEmpty() && WallpaperState.soft == null
    }
    val tone = WallpaperState.soft?.takeIf { it.path == path }?.tone(dark)
    val scheme = androidx.compose.runtime.remember(plain, look.glass, dark) { if (look.glass) plain.glass(dark) else plain }
    val wish = if (look.glass && tone != null) WallpaperState.alpha else 0f
    val solid = androidx.compose.runtime.remember(scheme, tone, wish) {
        if (look.glass) scheme.solidOn(scheme.ground(tone, scheme.pictureStrength(wish, tone, glass = true))) else plain
    }
    val layers = androidx.compose.runtime.remember(scheme, look.glass, dark) { if (look.glass && !dark) Layers(scheme, scheme.onPane(dark)) else null }
    MaterialExpressiveTheme(
        colorScheme = scheme,
        motionScheme = MotionScheme.expressive(),
        shapes = ExpressiveShapes,
    ) {
        // Screens drawn without a Surface (players, viewers) still get readable text in dark mode.
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides scheme.onSurface, LocalLook provides look, LocalSolid provides solid, LocalLayers provides layers,
            content = content,
        )
    }
}

/**
 * True black behind everything (AMOLED pixels switch off). Cards and sheets keep a faint tint of the theme's
 * own colour, so the layering stays visible and dynamic / picture colours still show through.
 */
internal fun androidx.compose.material3.ColorScheme.pureBlack(): androidx.compose.material3.ColorScheme {
    fun dim(c: Color, keep: Float) = androidx.compose.ui.graphics.lerp(Color.Black, c, keep)
    return copy(
        background = Color.Black, surface = Color.Black, surfaceDim = Color.Black,
        surfaceContainerLowest = Color.Black,
        surfaceContainerLow = dim(surfaceContainerLow, 0.45f),
        surfaceContainer = dim(surfaceContainer, 0.55f),
        surfaceContainerHigh = dim(surfaceContainerHigh, 0.65f),
        surfaceContainerHighest = dim(surfaceContainerHighest, 0.72f),
        surfaceBright = dim(surfaceBright, 0.75f),
        surfaceVariant = dim(surfaceVariant, 0.7f),
    )
}

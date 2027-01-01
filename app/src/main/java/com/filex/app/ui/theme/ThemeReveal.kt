package com.filex.app.ui.theme

import android.app.Activity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.ClipOp
import androidx.core.view.drawToBitmap
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Switches light/dark with the reveal animation; the argument is where it starts (the button). */
val LocalThemeSwitch = staticCompositionLocalOf<(Offset) -> Unit> { {} }

private class Reveal(val bitmap: android.graphics.Bitmap, val center: Offset) { val old: ImageBitmap = bitmap.asImageBitmap() }

/**
 * Wraps the app. [switch] flips the theme; the old look is kept as a picture and wiped away by a
 * growing circle from the button, with a soft glowing, sparkling edge.
 */
@Composable
fun ThemeRevealHost(activity: Activity, accent: Color, switch: () -> Unit, content: @Composable () -> Unit) {
    var reveal by remember { mutableStateOf<Reveal?>(null) }
    // A new one each time: the last one still has its full size for a frame, and the new look would flash.
    val radius = remember(reveal) { Animatable(0f) }
    val currentSwitch by rememberUpdatedState(switch)
    val currentActivity by rememberUpdatedState(activity)
    // Settings → Animations off: the theme just changes.
    val motion by rememberUpdatedState(LocalMotion.current)
    val onSwitch: (Offset) -> Unit = remember {
        { center ->
            // A reveal is still running: ignore the extra toggle so no half-drawn frame gets captured.
            if (reveal == null) {
                val shot = if (!motion) null else runCatching { currentActivity.window.decorView.drawToBitmap() }.getOrNull()
                if (shot != null) reveal = Reveal(shot, center)
                currentSwitch()
            }
        }
    }
    // No manual recycle(): the RenderThread may still draw the old picture for a frame after the
    // reveal ends ("trying to use a recycled bitmap"). The GC frees it once nothing refers to it.
    LaunchedEffect(reveal) {
        val r = reveal ?: return@LaunchedEffect
        try {
        radius.snapTo(0f)
        val max = listOf(Offset.Zero, Offset(r.old.width.toFloat(), 0f), Offset(0f, r.old.height.toFloat()), Offset(r.old.width.toFloat(), r.old.height.toFloat()))
            .maxOf { hypot(it.x - r.center.x, it.y - r.center.y) }
        radius.animateTo(max * 1.05f, tween(850, easing = FastOutSlowInEasing))
        } finally {
            // Whatever happens: the picture of the old theme must not stay over the app.
            reveal = null
        }
    }
    CompositionLocalProvider(LocalThemeSwitch provides onSwitch) {
        Box(Modifier.fillMaxSize()) {
            content()
            reveal?.let { r ->
                Canvas(Modifier.fillMaxSize()) {
                    val rad = radius.value
                    val hole = Path().apply { addOval(androidx.compose.ui.geometry.Rect(r.center, rad)) }
                    // Old theme everywhere except inside the growing circle.
                    clipPath(hole, ClipOp.Difference) { drawImage(r.old) }
                    if (rad > 1f) {
                        // Glowing wave on the edge…
                        val glow = 46f
                        drawCircle(
                            Brush.radialGradient(
                                0f to Color.Transparent, ((rad - glow) / (rad + glow)).coerceIn(0f, 1f) to Color.Transparent,
                                (rad / (rad + glow)).coerceIn(0f, 1f) to accent.copy(alpha = 0.55f), 1f to Color.Transparent,
                                center = r.center, radius = rad + glow,
                            ),
                            radius = rad + glow, center = r.center,
                        )
                        drawCircle(accent.copy(alpha = 0.8f), rad, r.center, style = Stroke(3f))
                        // …with a few sparkles riding it.
                        val t = rad / 90f
                        repeat(14) { i ->
                            val a = i * (Math.PI * 2 / 14) + t * 0.35
                            val wobble = sin(t + i) * 10f
                            val p = Offset(r.center.x + cos(a).toFloat() * (rad + wobble.toFloat()), r.center.y + sin(a).toFloat() * (rad + wobble.toFloat()))
                            drawCircle(Color.White.copy(alpha = 0.85f), 3.5f + (i % 3), p)
                        }
                    }
                }
            }
        }
    }
}

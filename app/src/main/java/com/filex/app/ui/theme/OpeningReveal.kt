package com.filex.app.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln

/** The splash background, also set as Android's own splash colour so the hand-over is seamless. */
val OpeningNavy = Color(0xFF0A1428)

private object Icon {
    // The launcher icon's own shapes (drawable/ic_launcher_foreground.xml), in its 108-unit grid.
    val shadow = PathParser().parsePathString("M29,43 L80,43 C84.4,43 87.2,46.8 86.2,51.2 L81.8,74.2 C81,78.1 77.6,81 73.6,81 L32.2,81 C27.8,81 24.4,77.6 24.4,73.2 L24.4,48 C24.4,45.2 26.5,43 29,43 Z").toPath()
    val back = PathParser().parsePathString("M24.5,35.5 C24.5,30.8 28.3,27 33,27 L46.2,27 C49.1,27 51.8,28.5 53.3,31 L54.6,33 C55.6,34.7 57.4,35.7 59.4,35.7 L75.2,35.7 C79.5,35.7 83,39.2 83,43.5 L83,70 C83,74.4 79.4,78 75,78 L31.5,78 C27.6,78 24.5,74.9 24.5,71 Z").toPath()
    val flap = PathParser().parsePathString("M25.5,46 C25.5,41.6 29.1,38 33.5,38 L47.5,38 C49.6,38 51.6,39 52.8,40.8 L53.4,41.7 C54.3,43.1 55.9,44 57.6,44 L77.8,44 C82.4,44 85.7,48.3 84.6,52.8 L80.1,72.3 C79.2,76.2 75.7,79 71.7,79 L32.2,79 C27.8,79 24.2,75.4 24.2,71 L24.2,49.5 C24.2,47.5 24.8,46.6 25.5,46 Z").toPath()
    val fLow = PathParser().parsePathString("M43.2,73.5 L49.4,73.5 C51.2,73.5 52.8,72.4 53.5,70.7 L55.4,66.2 L62.0,66.2 C64.2,66.2 66.2,64.8 67.0,62.7 L68.6,58.6 L50.4,58.6 C48.2,58.6 46.2,60.0 45.4,62.1 L41.5,71.8 C41.1,72.8 41.9,73.5 43.2,73.5 Z").toPath()
    val fWing = PathParser().parsePathString("M47.4,58.6 C48.4,53.2 52.8,49.5 58.3,49.5 L71.8,49.5 C72.9,49.5 73.7,50.5 73.3,51.6 L71.9,55.2 C71.1,57.3 69.1,58.6 66.9,58.6 L47.4,58.6 Z").toPath()
    val backBrush = Brush.linearGradient(0f to Color(0xFF2AB4FF), 0.48f to Color(0xFF0E74FF), 1f to Color(0xFF0648C4), start = Offset(28f, 27f), end = Offset(74f, 75f))
    val flapBrush = Brush.linearGradient(0f to Color.White, 0.58f to Color(0xFFF0F7FF), 1f to Color(0xFFCFE5FF), start = Offset(32f, 38f), end = Offset(78f, 79f))
    val fLowBrush = Brush.linearGradient(listOf(Color(0xFF003CB8), Color(0xFF0077FF)), start = Offset(42f, 73f), end = Offset(68f, 58f))
    val fWingBrush = Brush.linearGradient(listOf(Color(0xFF0064F0), Color(0xFF00C8FF)), start = Offset(47f, 59f), end = Offset(73f, 50f))
    /** The folder's middle, where the zoom heads. */
    val pivot = Offset(54f, 57f)
}

private fun seg(p: Float, from: Float, to: Float) = ((p - from) / (to - from)).coerceIn(0f, 1f)

/**
 * Opening animation, drawn over the first screen: the folder's front flap swings open towards you, the folder
 * draws back for a breath, then rushes at the screen and filex shows through it as through a window.
 * Starts exactly where Android's splash icon sits (240 dp box, centred), so the hand-over can't be seen.
 */
@Composable
fun OpeningReveal(onDone: () -> Unit) {
    val p = remember { Animatable(0f) }
    val done by rememberUpdatedState(onDone)
    LaunchedEffect(Unit) {
        p.animateTo(1f, tween(1150, easing = LinearEasing))
        done()
    }
    Canvas(Modifier.fillMaxSize()) { reveal(p.value) }
}

private fun DrawScope.reveal(p: Float) {
    val unit = 240.dp.toPx() / 108f
    val c = Offset(size.width / 2f, size.height / 2f)
    val pivotScreen = c + (Icon.pivot - Offset(54f, 54f)) * unit
    // 1. The flap swings open (tips forward around its bottom edge).
    val open = Motion.Standard.transform(seg(p, 0.06f, 0.42f))
    // 2. A small draw-back before the rush.
    val breath = seg(p, 0.30f, 0.44f)
    val back = 1f - 0.07f * kotlin.math.sin(breath * Math.PI.toFloat())
    // 3. The rush: speeds up the whole way, until the folder is far bigger than the screen.
    val z = Motion.Accelerate.transform(seg(p, 0.42f, 1f))
    val maxZoom = 2.6f * hypot(size.width, size.height) / (58f * unit)
    val zoom = back * exp(ln(maxZoom) * z)
    val k = unit * zoom
    val windowOpen = p >= 0.42f

    // Background with a folder-shaped window cut into it once the rush starts.
    val bg = android.graphics.Path()
    bg.addRect(0f, 0f, size.width, size.height, android.graphics.Path.Direction.CW)
    if (windowOpen) {
        val hole = android.graphics.Path(Icon.back.asAndroidPath())
        val m = android.graphics.Matrix()
        m.setTranslate(-Icon.pivot.x, -Icon.pivot.y); m.postScale(k, k); m.postTranslate(pivotScreen.x, pivotScreen.y)
        hole.transform(m)
        bg.addPath(hole)
        bg.fillType = android.graphics.Path.FillType.EVEN_ODD
    }
    drawPath(bg.asComposePath(), OpeningNavy)

    withTransform({
        translate(pivotScreen.x, pivotScreen.y)
        scale(k, k, pivot = Offset.Zero)
        translate(-Icon.pivot.x, -Icon.pivot.y)
    }) {
        // The folder itself fades as it turns into the window onto filex.
        val folderAlpha = 1f - seg(z, 0f, 0.3f)
        if (folderAlpha > 0f) {
            drawPath(Icon.shadow, Color(0xFF020814), alpha = 0.28f * (1f - open))
            drawPath(Icon.back, Icon.backBrush, alpha = folderAlpha)
        }
        // The flap with its F, tipping towards you and fading as the folder rushes in.
        val flapAlpha = 1f - seg(z, 0f, 0.18f)
        if (flapAlpha > 0f) {
            val angle = open * 1.35f // ~77°
            withTransform({ scale(1f, cos(angle), pivot = Offset(54f, 79f)) }) {
                drawPath(Icon.flap, Icon.flapBrush, alpha = flapAlpha)
                drawPath(Icon.fLow, Icon.fLowBrush, alpha = flapAlpha)
                drawPath(Icon.fWing, Icon.fWingBrush, alpha = flapAlpha)
            }
        }
    }
}

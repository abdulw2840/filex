package com.filex.app.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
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
import kotlin.math.ln

/** The splash background, also set as Android's own splash colour so the hand-over is seamless. */
val OpeningNavy = Color(0xFF0F183E)

private object Icon {
    // The launcher icon's own shapes (drawable/ic_launcher_foreground.xml), in its 108-unit grid.
    val back = PathParser().parsePathString("M29.82,37.73 A6.04,6.04 0 0 1 35.87,31.68 L46.13,31.68 A4.19,4.19 0 0 1 49.30,33.13 L52.00,36.27 A4.19,4.19 0 0 0 55.17,37.72 L72.14,37.72 A6.04,6.04 0 0 1 78.18,43.77 L78.18,68.88 A6.51,6.51 0 0 1 71.67,75.39 L36.33,75.39 A6.51,6.51 0 0 1 29.82,68.88 Z").toPath()
    val flap = PathParser().parsePathString("M26.56,54.00 A6.51,6.51 0 0 1 33.08,47.49 L74.92,47.49 A6.51,6.51 0 0 1 81.44,54.00 L81.44,69.81 A7.44,7.44 0 0 1 74.00,77.25 L34.00,77.25 A7.44,7.44 0 0 1 26.56,69.81 Z").toPath()
    val letter = PathParser().parsePathString("M44.61,58.28 A6.70,6.70 0 0 1 51.30,51.58 L62.46,51.58 A2.60,2.60 0 0 1 65.07,54.19 L65.07,54.19 A2.60,2.60 0 0 1 62.46,56.79 L51.30,56.79 A1.49,1.49 0 0 0 49.81,58.28 L49.81,60.70 L59.21,60.70 A2.60,2.60 0 0 1 61.81,63.30 L61.81,63.30 A2.60,2.60 0 0 1 59.21,65.90 L49.81,65.90 L49.81,71.30 A2.60,2.60 0 0 1 47.21,73.90 L47.21,73.90 A2.60,2.60 0 0 1 44.61,71.30 Z").toPath()
    val backBrush = Brush.linearGradient(0f to Color(0xFF38E1FF), 0.5f to Color(0xFF2C83FF), 1f to Color(0xFF7A4DFF), start = Offset(31.68f, 31.68f), end = Offset(78.18f, 68.88f))
    val flapBase = Color(0xFF16245C)
    private val sheenFrom = Offset(27.03f, 47.49f)
    private val sheenTo = Offset(80.97f, 77.25f)
    val sheen = Brush.linearGradient(listOf(Color.White.copy(alpha = 0.62f), Color(0xFFBFD3FF).copy(alpha = 0.24f)), start = sheenFrom, end = sheenTo)
    val edge = Brush.linearGradient(0f to Color.White.copy(alpha = 0.95f), 0.5f to Color.White.copy(alpha = 0.18f), 1f to Color.White.copy(alpha = 0.55f), start = sheenFrom, end = sheenTo)
    val letterBrush = Brush.linearGradient(listOf(Color.White, Color(0xFFEEF4FF)), start = Offset(44.7f, 51.21f), end = Offset(63.3f, 73.53f))

    /** The folder seen through the frosted front, out of focus: layers that each reach a little less far, and how strong each is. */
    val frost: List<Pair<androidx.compose.ui.graphics.Path, Float>> = floatArrayOf(
        0.092f, 0.031f, 0.039f, 0.048f, 0.057f, 0.068f, 0.079f, 0.091f, 0.104f, 0.117f, 0.131f,
        0.146f, 0.16f, 0.175f, 0.191f, 0.206f, 0.221f, 0.237f, 0.252f, 0.267f, 0.283f, 1f,
    ).let { strength ->
        fun at(v: Float) = 54f + (v - 54f) * 0.93f
        strength.mapIndexed { k, a ->
            val e = 4.5f - 11f * (k + 0.5f) / strength.size
            val top = androidx.compose.ui.geometry.CornerRadius(maxOf(1.5f, 7f - (4.5f - e) * 0.5f) * 0.93f)
            val bottom = androidx.compose.ui.geometry.CornerRadius(maxOf(1.5f, 4f + e) * 0.93f)
            androidx.compose.ui.graphics.Path().apply {
                addRoundRect(androidx.compose.ui.geometry.RoundRect(at(29f - e), at(47f), at(79f + e), at(70f + e), top, top, bottom, bottom))
            } to a
        }
    }
    /** The folder's middle, where the zoom heads. */
    val pivot = Offset(54f, 56.6f)
}

private fun seg(p: Float, from: Float, to: Float) = ((p - from) / (to - from)).coerceIn(0f, 1f)

/**
 * Opening animation, drawn over the first screen, on the theme's Material 3 Expressive springs: the folder's front
 * flap swings open towards you (fast spatial spring: it swings a touch past and settles back), the folder draws back
 * for a breath, then rushes at the screen on the slow spatial spring and filex shows through it as through a window.
 * Starts exactly where Android's splash icon sits (288 dp box, centred), so the hand-over can't be seen. Taps wait
 * until it's done (well under a second); it ends itself after 2.5 s whatever happens.
 */
@Composable
fun OpeningReveal(onDone: () -> Unit) {
    val scheme = MaterialTheme.motionScheme
    val flap = remember { Animatable(0f) }
    val breath = remember { Animatable(0f) }
    val rush = remember { Animatable(0f) }
    var area by remember { mutableStateOf(IntSize.Zero) }
    val done by rememberUpdatedState(onDone)
    val unit = with(LocalDensity.current) { 288.dp.toPx() } / 108f
    LaunchedEffect(Unit) {
        var finished = false
        fun finish() { if (!finished) { finished = true; done() } }
        try {
            withTimeoutOrNull(2500) {
                val cover = Window.of(snapshotFlow { area }.first { it.width > 0 && it.height > 0 }, unit)
                delay(60)
                launch { flap.animateTo(1f, scheme.fastSpatialSpec()) }
                delay(200)
                breath.animateTo(1f, scheme.defaultEffectsSpec())
                // The window holds the whole screen long before the spring settles: done from that moment.
                rush.animateTo(1f, scheme.slowSpatialSpec()) { if (cover.zoom(breath.value, value) >= cover.needed) finish() }
            }
        } finally {
            finish()
        }
    }
    Canvas(
        Modifier.fillMaxSize().onSizeChanged { area = it }
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent().changes.forEach { it.consume() } } },
    ) { reveal(flap.value, breath.value, rush.value, unit) }
}

/** How far the folder has to grow before its window holds the whole screen. */
private class Window(val needed: Float) {
    /** Where the rush ends: a little past [needed], so the spring's last stretch happens off screen. */
    private val end = needed * 1.3f

    /** The folder's size (1 = the splash icon): the breath pulls it back 7%, the rush grows it to [end]. */
    fun zoom(breath: Float, rush: Float): Float = (1f - 0.07f * breath) * exp(ln(end / 0.93f) * rush)

    companion object {
        fun of(size: IntSize, unit: Float): Window {
            // The folder body reaches ~24 units across and ~19 up and down from its middle; rounded corners take a little.
            val acrossX = (size.width / 2f) / (21.8f * unit)
            val acrossY = (size.height / 2f + 2.6f * unit) / (16.7f * unit)
            return Window(maxOf(acrossX, acrossY))
        }
    }
}

private fun DrawScope.reveal(flap: Float, breath: Float, rush: Float, unit: Float) {
    val c = Offset(size.width / 2f, size.height / 2f)
    val pivotScreen = c + (Icon.pivot - Offset(54f, 54f)) * unit
    val window = Window.of(IntSize(size.width.toInt(), size.height.toInt()), unit)
    val k = unit * window.zoom(breath, rush)
    val open = flap.coerceAtLeast(0f)

    // Background with a folder-shaped window cut into it once the rush starts.
    val bg = android.graphics.Path()
    bg.addRect(0f, 0f, size.width, size.height, android.graphics.Path.Direction.CW)
    if (rush > 0f) {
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
        val folderAlpha = 1f - seg(rush, 0f, 0.3f)
        if (folderAlpha > 0f) drawPath(Icon.back, Icon.backBrush, alpha = folderAlpha)
        // The flap with its F, tipping towards you (~77°, a little more at the spring's swing) and fading in the rush.
        val flapAlpha = 1f - seg(rush, 0f, 0.18f)
        if (flapAlpha > 0f) {
            val angle = (open * 1.35f).coerceAtMost(1.52f)
            withTransform({ scale(1f, cos(angle), pivot = Offset(54f, 77.25f)) }) {
                drawPath(Icon.flap, Icon.flapBase, alpha = flapAlpha)
                Icon.frost.forEach { (layer, strength) -> drawPath(layer, Icon.backBrush, alpha = strength * flapAlpha) }
                drawPath(Icon.flap, Icon.sheen, alpha = flapAlpha)
                drawPath(Icon.flap, Icon.edge, alpha = flapAlpha, style = androidx.compose.ui.graphics.drawscope.Stroke(0.93f))
                drawPath(Icon.letter, Icon.letterBrush, alpha = flapAlpha)
            }
        }
    }
}

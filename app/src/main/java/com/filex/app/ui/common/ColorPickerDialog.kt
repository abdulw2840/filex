package com.filex.app.ui.common

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.layout.onSizeChanged
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Colour wheel picker: hue on the outer ring, shade (saturation / brightness) in the inner circle,
 * an optional transparency bar, and hex + R / G / B boxes for typing exact values.
 */
@Composable
fun ColorPickerDialog(initial: Int, showAlpha: Boolean = false, presets: List<Int> = CLASSIC_COLORS, onDismiss: () -> Unit, onPick: (Int) -> Unit) {
    val start = remember { FloatArray(3).also { android.graphics.Color.colorToHSV(initial, it) } }
    var hue by remember { mutableFloatStateOf(start[0]) }
    var sat by remember { mutableFloatStateOf(start[1]) }
    var value by remember { mutableFloatStateOf(start[2]) }
    var alpha by remember { mutableFloatStateOf(if (showAlpha) android.graphics.Color.alpha(initial) / 255f else 1f) }
    val rgb = android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))
    val argb = (rgb and 0xFFFFFF) or ((alpha * 255).toInt().coerceIn(0, 255) shl 24)

    fun setRgb(c: Int) {
        val hsv = FloatArray(3)
        android.graphics.Color.colorToHSV(c, hsv)
        // Greys have no hue: keep the ring where it was instead of jumping to red.
        if (hsv[1] > 0f && hsv[2] > 0f) hue = hsv[0]
        sat = hsv[1]; value = hsv[2]
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Colour") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (presets.isNotEmpty()) {
                    // Two even rows; one tap picks and closes.
                    BalancedGrid(columns = (presets.size + 1) / 2, gap = 6.dp) {
                        presets.forEach { c ->
                            val sel = (c and 0xFFFFFF) == (argb and 0xFFFFFF)
                            // 48 dp touch target around the 28 dp swatch.
                            Box(
                                Modifier.size(48.dp).clip(CircleShape).clickable { onPick(if (showAlpha) (c and 0xFFFFFF) or (argb and 0xFF000000.toInt()) else c) },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(
                                    Modifier.size(28.dp).clip(CircleShape).background(Color(c))
                                        .border(if (sel) 3.dp else 1.dp, if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, CircleShape),
                                )
                            }
                        }
                    }
                }
                HueRingWithShade(hue, sat, value, { hue = it }) { s, v -> sat = s; value = v }
                if (showAlpha) AlphaBar(rgb, alpha) { alpha = it }
                ValueBoxes(argb, showAlpha, onRgb = { setRgb(it) }, onAlpha = { alpha = it })
            }
        },
        confirmButton = { TextButton(onClick = { onPick(argb) }) { Text("Use") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** The classic quick colours offered at the top of the picker. */
val CLASSIC_COLORS: List<Int> = listOf(
    0xFF000000, 0xFF475569, 0xFF9E9E9E, 0xFFFFFFFF, 0xFFDC2626, 0xFFEA580C, 0xFFF59E0B, 0xFFFACC15,
    0xFF16A34A, 0xFF0D9488, 0xFF0284C7, 0xFF1E3A8A, 0xFF4F46E5, 0xFF7C3AED, 0xFFDB2777, 0xFF881337,
).map { it.toInt() }

/**
 * A button with a small preview of the chosen colour; tapping it opens [ColorPickerDialog].
 * Tapping a preset there picks it and closes at once; the wheel needs "Use".
 */
@Composable
fun ColorButton(label: String, color: Int, modifier: Modifier = Modifier, showAlpha: Boolean = false, presets: List<Int> = CLASSIC_COLORS, onPick: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    androidx.compose.material3.OutlinedButton(
        onClick = { open = true }, modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 10.dp),
    ) {
        Box(
            Modifier.size(22.dp).clip(CircleShape).background(Color(color))
                .border(1.dp, MaterialTheme.colorScheme.outline, CircleShape),
        )
        androidx.compose.foundation.layout.Spacer(Modifier.size(8.dp))
        Text(label, maxLines = 2, textAlign = TextAlign.Center)
    }
    if (open) ColorPickerDialog(color, showAlpha, presets, onDismiss = { open = false }) { open = false; onPick(it) }
}

private val RAINBOW = listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)

@Composable
private fun HueRingWithShade(hue: Float, sat: Float, value: Float, onHue: (Float) -> Unit, onShade: (Float, Float) -> Unit) {
    var box by remember { mutableStateOf(IntSize.Zero) }
    // Which part a drag started on, so sliding off the ring doesn't suddenly change the shade.
    var dragging by remember { mutableStateOf(0) }
    // The disc only depends on the hue: build it once per 2 degrees (not per drag frame); the eye can't tell the difference.
    val hueKey = (hue / 2f).roundToInt() * 2 % 360
    val shade = remember(hueKey) { shadeDisc(hueKey.toFloat(), 192).asImageBitmap() }
    val ringFrac = 0.16f
    val gapFrac = 0.05f

    fun handle(p: Offset, first: Boolean) {
        val r = minOf(box.width, box.height) / 2f
        if (r <= 0f) return
        val dx = p.x - box.width / 2f
        val dy = p.y - box.height / 2f
        val d = hypot(dx, dy)
        val inner = r * (1 - ringFrac - gapFrac)
        if (first) dragging = if (d > inner + r * gapFrac / 2) 1 else 2
        if (dragging == 1) {
            // 0° (red) at the right, going round the same way as the drawn sweep gradient.
            var deg = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat()
            if (deg < 0) deg += 360f
            onHue(deg)
        } else {
            var u = dx / inner
            var v = dy / inner
            val len = hypot(u, v)
            if (len > 1f) { u /= len; v /= len }
            val (x, y) = discToSquare(u, v)
            onShade(((x + 1) / 2).coerceIn(0f, 1f), (1 - (y + 1) / 2).coerceIn(0f, 1f))
        }
    }

    Canvas(
        Modifier.fillMaxWidth().aspectRatio(1f).padding(4.dp)
            .onSizeChanged { box = it }
            .pointerInput(Unit) { detectTapGestures { handle(it, true) } }
            .pointerInput(Unit) { detectDragGestures(onDragStart = { handle(it, true) }) { c, _ -> handle(c.position, false) } },
    ) {
        val r = size.minDimension / 2f
        val c = center
        val ringW = r * ringFrac
        drawCircle(Brush.sweepGradient(RAINBOW, c), radius = r - ringW / 2, center = c, style = Stroke(ringW))
        val inner = r * (1 - ringFrac - gapFrac)
        drawImage(
            shade,
            dstOffset = androidx.compose.ui.unit.IntOffset((c.x - inner).toInt(), (c.y - inner).toInt()),
            dstSize = IntSize((inner * 2).toInt(), (inner * 2).toInt()),
        )
        // Hue knob on the ring, filled with the pure hue.
        val a = Math.toRadians(hue.toDouble())
        val hk = Offset(c.x + (r - ringW / 2) * kotlin.math.cos(a).toFloat(), c.y + (r - ringW / 2) * kotlin.math.sin(a).toFloat())
        val knob = ringW * 0.72f
        drawCircle(Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, 1f, 1f))), knob, hk)
        drawCircle(Color.White, knob, hk, style = Stroke(4.dp.toPx()))
        // Shade knob inside the circle.
        val (u, v) = squareToDisc(sat * 2 - 1, (1 - value) * 2 - 1)
        val sk = Offset(c.x + u * inner, c.y + v * inner)
        drawCircle(Color(android.graphics.Color.HSVToColor(floatArrayOf(hue, sat, value))), 9.dp.toPx(), sk)
        drawCircle(Color.White, 9.dp.toPx(), sk, style = Stroke(2.5.dp.toPx()))
        drawCircle(Color.Black.copy(alpha = 0.35f), 10.5.dp.toPx(), sk, style = Stroke(1.dp.toPx()))
    }
}

/**
 * The inner circle: the saturation (left → right) × brightness (top → bottom) square stretched to
 * fill a disc, so every shade — including the pure, bright colour — can be reached.
 */
private fun shadeDisc(hue: Float, n: Int): Bitmap {
    val px = IntArray(n * n)
    val hsv = floatArrayOf(hue, 0f, 0f)
    for (j in 0 until n) for (i in 0 until n) {
        val u = (i + 0.5f) / n * 2 - 1
        val v = (j + 0.5f) / n * 2 - 1
        val d = u * u + v * v
        if (d > 1f) continue
        val (x, y) = discToSquare(u, v)
        hsv[1] = ((x + 1) / 2).coerceIn(0f, 1f)
        hsv[2] = (1 - (y + 1) / 2).coerceIn(0f, 1f)
        var c = android.graphics.Color.HSVToColor(hsv)
        // Soft edge: a one-pixel fade instead of jagged steps.
        val edge = ((1f - sqrt(d)) * n / 2).coerceIn(0f, 1f)
        if (edge < 1f) c = (c and 0xFFFFFF) or ((edge * 255).toInt() shl 24)
        px[j * n + i] = c
    }
    return Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
}

/** Elliptical grid mapping (disc ↔ square), both in −1..1. */
private fun discToSquare(u: Float, v: Float): Pair<Float, Float> {
    val s2 = 2 * sqrt(2f)
    val uu = u * u
    val vv = v * v
    val x = 0.5f * sqrt((2 + uu - vv + s2 * u).coerceAtLeast(0f)) - 0.5f * sqrt((2 + uu - vv - s2 * u).coerceAtLeast(0f))
    val y = 0.5f * sqrt((2 - uu + vv + s2 * v).coerceAtLeast(0f)) - 0.5f * sqrt((2 - uu + vv - s2 * v).coerceAtLeast(0f))
    return x.coerceIn(-1f, 1f) to y.coerceIn(-1f, 1f)
}

private fun squareToDisc(x: Float, y: Float): Pair<Float, Float> =
    x * sqrt((1 - y * y / 2).coerceAtLeast(0f)) to y * sqrt((1 - x * x / 2).coerceAtLeast(0f))

@Composable
private fun AlphaBar(rgb: Int, alpha: Float, onAlpha: (Float) -> Unit) {
    var w by remember { mutableFloatStateOf(1f) }
    val solid = Color(rgb or 0xFF000000.toInt())
    Canvas(
        Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(14.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
            .onSizeChanged { w = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(Unit) { detectTapGestures { onAlpha((it.x / w).coerceIn(0f, 1f)) } }
            .pointerInput(Unit) { detectDragGestures { c, _ -> onAlpha((c.position.x / w).coerceIn(0f, 1f)) } },
    ) {
        // Checkerboard under the colour shows how see-through it is.
        val sq = size.height / 2
        var x = 0f
        var col = 0
        while (x < size.width) {
            for (row in 0..1) drawRect(if ((col + row) % 2 == 0) Color(0xFFBDBDBD) else Color.White, Offset(x, row * sq), Size(sq, sq))
            x += sq; col++
        }
        drawRect(Brush.horizontalGradient(listOf(solid.copy(alpha = 0f), solid)))
        val kx = (alpha * size.width).coerceIn(size.height / 2, size.width - size.height / 2)
        drawCircle(Color.White, size.height / 2 - 3.dp.toPx(), Offset(kx, size.height / 2), style = Stroke(3.dp.toPx()))
    }
}

@Composable
private fun ValueBoxes(argb: Int, showAlpha: Boolean, onRgb: (Int) -> Unit, onAlpha: (Float) -> Unit) {
    val r = android.graphics.Color.red(argb)
    val g = android.graphics.Color.green(argb)
    val b = android.graphics.Color.blue(argb)
    val hexNow = if (showAlpha) "%08X".format(argb) else "%06X".format(argb and 0xFFFFFF)
    // What's typed stays as typed until it's a valid colour; dragging the wheel overwrites it.
    var hexText by remember { mutableStateOf(hexNow) }
    var lastHex by remember { mutableStateOf(hexNow) }
    if (hexNow != lastHex) { lastHex = hexNow; if (parseHex(hexText, showAlpha) != argb) hexText = hexNow }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Color(argb)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp)))
        OutlinedTextField(
            hexText,
            { t ->
                hexText = t.removePrefix("#").filter { it.isLetterOrDigit() }.take(if (showAlpha) 8 else 6).uppercase()
                // A 6-digit prefix of an 8-digit value (while backspacing) must not reset the alpha.
                parseHex(hexText, showAlpha)?.let { c -> onRgb(c); if (showAlpha && hexText.length == 8) onAlpha(android.graphics.Color.alpha(c) / 255f) }
            },
            Modifier.weight(1f), singleLine = true, prefix = { Text("#") }, label = { Text("Hex") },
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf("R" to r, "G" to g, "B" to b).forEachIndexed { i, (name, v) ->
            ChannelBox(name, v, Modifier.weight(1f)) { n ->
                val parts = intArrayOf(r, g, b).also { it[i] = n }
                onRgb(android.graphics.Color.rgb(parts[0], parts[1], parts[2]))
            }
        }
    }
}

@Composable
private fun ChannelBox(name: String, v: Int, modifier: Modifier, onValue: (Int) -> Unit) {
    var text by remember { mutableStateOf(v.toString()) }
    if (text.toIntOrNull() != v && text.isNotEmpty()) text = v.toString()
    OutlinedTextField(
        text,
        { t -> text = t.filter { it.isDigit() }.take(3); text.toIntOrNull()?.let { onValue(it.coerceIn(0, 255)) } },
        modifier, singleLine = true, label = { Text(name, Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        textStyle = MaterialTheme.typography.bodyLarge.copy(textAlign = TextAlign.Center),
    )
}

private fun parseHex(s: String, alpha: Boolean): Int? = when {
    s.length == 6 && s.all { it.isDigit() || it in 'A'..'F' } -> (0xFF000000 or s.toLong(16)).toInt()
    alpha && s.length == 8 && s.all { it.isDigit() || it in 'A'..'F' } -> s.toLong(16).toInt()
    else -> null
}

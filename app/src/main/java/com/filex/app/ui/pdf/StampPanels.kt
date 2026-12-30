package com.filex.app.ui.pdf

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.filex.app.core.pdf.Anchor
import com.filex.app.core.pdf.PdfJob
import com.filex.app.core.pdf.PdfRender
import com.filex.app.core.pdf.PdfTools
import com.filex.app.core.pdf.WatermarkSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt


/** State the watermark panel shares with the image picker in the host screen. */
object StampPick { var image by mutableStateOf<File?>(null) }

@Composable
private fun PagePreview(file: File?, page: Int): Bitmap? {
    val b by produceState<Bitmap?>(null, file, page) { value = file?.let { withContext(Dispatchers.IO) { PdfRender.thumbnail(it, page, 700) } } }
    return b
}

@Composable
fun WatermarkPanel(ws: PdfWorkspace, onPickImage: () -> Unit) {
    var imageMode by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("CONFIDENTIAL") }
    var nx by remember { mutableFloatStateOf(0.5f) }
    var ny by remember { mutableFloatStateOf(0.5f) }
    var scale by remember { mutableFloatStateOf(1f) }
    var rotation by remember { mutableFloatStateOf(-45f) }
    var opacity by remember { mutableFloatStateOf(0.3f) }
    var color by remember { mutableStateOf(Color.Black) }
    var tiled by remember { mutableStateOf(false) }
    var pages by remember { mutableStateOf("") }
    var page by remember(ws.preview) { mutableIntStateOf(0) }
    val count = ws.info?.pages ?: 0
    val image = StampPick.image

    SectionCard("Preview — drag the stamp to move it") {
        val bmp = PagePreview(ws.preview, page)
        val stampBmp by produceState<Bitmap?>(null, image) { value = image?.let { withContext(Dispatchers.IO) { PdfTools.decodeSampled(it, 800) } } }
        BoxWithConstraints(
            Modifier.fillMaxWidth().aspectRatio(bmp?.let { it.width.toFloat() / it.height } ?: 0.72f)
                .clip(RoundedCornerShape(10.dp)).background(Color.White)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                .pointerInput(tiled) {
                    if (tiled) return@pointerInput
                    detectDragGestures { ch, d ->
                        ch.consume()
                        nx = (nx + d.x / size.width).coerceIn(0.05f, 0.95f)
                        ny = (ny + d.y / size.height).coerceIn(0.05f, 0.95f)
                    }
                },
        ) {
            if (bmp != null) androidx.compose.foundation.Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize())
            val wPx = constraints.maxWidth.toFloat(); val hPx = constraints.maxHeight.toFloat()
            val anchors = if (tiled) listOf(0.2f, 0.5f, 0.8f).flatMap { x -> listOf(0.2f, 0.5f, 0.8f).map { y -> x to y } } else listOf(nx to ny)
            val density = LocalDensity.current
            anchors.forEach { (ax, ay) ->
                CenteredAt(ax * wPx, ay * hPx) {
                    val m = Modifier.rotate(-rotation).alpha(opacity.coerceIn(0.05f, 1f))
                    val sb = stampBmp
                    if (imageMode && sb != null) {
                        val w = minOf(wPx, hPx) * 0.3f * scale * (if (tiled) 0.55f else 1f)
                        with(density) {
                            androidx.compose.foundation.Image(sb.asImageBitmap(), null, m.size(w.toDp(), (w * sb.height / sb.width).toDp()))
                        }
                    } else if (!imageMode) {
                        val fs = (minOf(wPx, hPx) / 14f * scale * (if (tiled) 0.65f else 1f))
                        Text(text, m, color = color, fontWeight = FontWeight.Bold, fontSize = with(density) { fs.toSp() }, maxLines = 1, softWrap = false)
                    }
                }
            }
        }
        if (count > 1) Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = page > 0, onClick = { page-- }) { Text("‹ Prev") }
            Text("Page ${page + 1} / $count", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            TextButton(enabled = page < count - 1, onClick = { page++ }) { Text("Next ›") }
        }
    }
    SectionCard("Stamp") {
        com.filex.app.ui.common.OptionGrid(listOf(false to "Text", true to "Image / logo"), imageMode) { imageMode = it; if (it && StampPick.image == null) onPickImage() }
        if (imageMode) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(image?.name ?: "No image chosen", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onPickImage) { Text(if (image == null) "Choose" else "Change") }
        } else {
            OutlinedTextField(text, { text = it }, singleLine = true, label = { Text("Watermark text") }, modifier = Modifier.fillMaxWidth())
            com.filex.app.ui.common.ColorButton("Text colour", color.toArgb(), Modifier.fillMaxWidth()) { color = Color(it) }
        }
        Text("Quick positions", style = MaterialTheme.typography.labelMedium)
        com.filex.app.ui.common.BalancedGrid {
            com.filex.app.ui.common.GridAction("Diagonal", { nx = 0.5f; ny = 0.5f; rotation = -45f; tiled = false })
            com.filex.app.ui.common.GridAction("Centre", { nx = 0.5f; ny = 0.5f; rotation = 0f; tiled = false })
            com.filex.app.ui.common.GridAction("Header", { nx = 0.5f; ny = 0.08f; rotation = 0f; tiled = false })
            com.filex.app.ui.common.GridAction("Footer", { nx = 0.5f; ny = 0.92f; rotation = 0f; tiled = false })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Tile across page (3×3)", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium); Switch(tiled, { tiled = it })
        }
        Text("Opacity ${(opacity * 100).roundToInt()}%", style = MaterialTheme.typography.labelMedium)
        Slider(opacity, { opacity = it }, valueRange = 0.05f..1f)
        Text("Rotation ${rotation.roundToInt()}°", style = MaterialTheme.typography.labelMedium)
        Slider(rotation, { rotation = it }, valueRange = -90f..90f)
        Text("Size ${"%.1f".format(scale)}×", style = MaterialTheme.typography.labelMedium)
        Slider(scale, { scale = it }, valueRange = 0.3f..3f)
        val err = if (count > 0 && pages.isNotBlank()) runCatching { PdfTools.parsePages(pages, count); null }.getOrElse { it.message } else null
        OutlinedTextField(pages, { pages = it }, singleLine = true, label = { Text("Pages (empty = all)") }, isError = err != null,
            supportingText = err?.let { { Text(it) } }, modifier = Modifier.fillMaxWidth())
    }
    SideEffect {
        ws.factory = { o, _, _ ->
            if (imageMode && image == null) throw IllegalArgumentException("Choose a stamp image")
            if (!imageMode && text.isBlank()) throw IllegalArgumentException("Enter watermark text")
            // Preview rotates clockwise for negative degrees on screen; PDF space is y-up, so the angle carries over as-is.
            PdfJob.Watermark(req(ws), WatermarkSpec(text, if (imageMode) image else null, nx, ny, scale, rotation, opacity, color.toArgb(), tiled, pages), o, ws.password.ifEmpty { null })
        }
    }
}

/** Places [content] so its centre sits at (x, y) px inside the parent. */
@Composable
private fun CenteredAt(x: Float, y: Float, content: @Composable () -> Unit) {
    Layout(content) { measurables, c ->
        val first = measurables.firstOrNull() ?: return@Layout layout(c.maxWidth, c.maxHeight) {}
        val p = first.measure(androidx.compose.ui.unit.Constraints())
        layout(c.maxWidth, c.maxHeight) { p.place(IntOffset((x - p.width / 2f).roundToInt(), (y - p.height / 2f).roundToInt())) }
    }
}

// ------------------------------------------------------------------ signature

@Composable
fun SignPanel(ws: PdfWorkspace) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var current by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var pageText by remember(ws.primary) { mutableStateOf("1") }
    var anchor by remember { mutableStateOf(Anchor.BOTTOM_RIGHT) }
    var scale by remember { mutableFloatStateOf(1f) }
    val count = ws.info?.pages ?: 0

    SectionCard("Draw your signature") {
        Box(
            Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(14.dp)).background(Color.White)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp)),
        ) {
            Canvas(
                // Every touch is taken at once (no slop): drawing never scrolls the page behind it, and
                // a tap leaves a dot (the dot over an "i", a full stop) instead of being dropped.
                Modifier.fillMaxSize().pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        var pts = listOf(down.position)
                        current = pts
                        while (true) {
                            val ch = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            if (!ch.pressed) { ch.consume(); break }
                            ch.consume()
                            pts = pts + ch.position
                            current = pts
                        }
                        strokes += if (pts.size > 1) pts else listOf(pts[0], pts[0] + Offset(0.5f, 0.5f))
                        current = emptyList()
                    }
                },
            ) {
                (strokes + listOf(current)).forEach { pts ->
                    if (pts.size < 2) return@forEach
                    val path = Path().apply { moveTo(pts[0].x, pts[0].y); pts.drop(1).forEach { lineTo(it.x, it.y) } }
                    drawPath(path, Color(0xFF0D47A1), style = Stroke(5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                }
            }
            if (strokes.isEmpty() && current.isEmpty()) Text("Sign here", Modifier.align(Alignment.Center), color = Color.LightGray)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { strokes.clear(); current = emptyList() }) { Text("Clear") }
            TextButton(enabled = strokes.isNotEmpty(), onClick = { strokes.removeAt(strokes.lastIndex) }) { Text("Undo") }
            Spacer(Modifier.width(8.dp))
            val pageNum = pageText.toIntOrNull()
            OutlinedTextField(pageText, { pageText = it.filter(Char::isDigit).take(5) }, singleLine = true,
                isError = pageNum == null || pageNum < 1 || (count > 0 && pageNum > count),
                label = { Text(if (count > 0) "Page (1-$count)" else "Page") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f))
        }
        Text("Position", style = MaterialTheme.typography.labelMedium)
        AnchorPicker(anchor) { anchor = it }
        Text("Size ${"%.1f".format(scale)}×", style = MaterialTheme.typography.labelMedium)
        Slider(scale, { scale = it }, valueRange = 0.4f..2.5f)
    }
    SideEffect {
        ws.factory = { o, _, _ ->
            val f = req(ws)
            if (strokes.isEmpty()) throw IllegalArgumentException("Draw a signature first")
            // An empty field is an error, not a silent "page 1".
            val p = pageText.toIntOrNull() ?: throw IllegalArgumentException("Enter the page to sign")
            if (p < 1 || (count > 0 && p > count)) throw IllegalArgumentException("Page must be between 1 and $count")
            PdfJob.Sign(f, signatureBitmap(strokes.toList()), p - 1, anchor, scale, o, ws.password.ifEmpty { null })
        }
    }
}

/** Crops the strokes to their bounds and draws them on a transparent bitmap. */
private fun signatureBitmap(strokes: List<List<Offset>>): Bitmap {
    val all = strokes.flatten()
    val minX = all.minOf { it.x } - 8; val minY = all.minOf { it.y } - 8
    val w = (all.maxOf { it.x } - minX + 8).roundToInt().coerceAtLeast(16)
    val h = (all.maxOf { it.y } - minY + 8).roundToInt().coerceAtLeast(16)
    val bmp = Bitmap.createBitmap(w * 2, h * 2, Bitmap.Config.ARGB_8888)
    val c = android.graphics.Canvas(bmp)
    val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF0D47A1.toInt(); style = android.graphics.Paint.Style.STROKE; strokeWidth = 10f
        strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
    }
    strokes.forEach { pts ->
        val p = android.graphics.Path()
        pts.forEachIndexed { i, o -> val x = (o.x - minX) * 2; val y = (o.y - minY) * 2; if (i == 0) p.moveTo(x, y) else p.lineTo(x, y) }
        c.drawPath(p, paint)
    }
    return bmp
}

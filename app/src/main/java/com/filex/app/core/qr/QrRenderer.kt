package com.filex.app.core.qr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.ByteMatrix
import com.google.zxing.qrcode.encoder.Encoder

enum class ModuleShape(val label: String) { SQUARE("Square"), ROUNDED("Rounded"), DOTS("Dots"), DIAMOND("Diamond"), CONNECTED("Liquid") }
enum class EyeShape(val label: String) { SQUARE("Square"), ROUNDED("Rounded"), CIRCLE("Circle"), LEAF("Leaf") }

data class QrStyle(
    val fg: Int = 0xFF111111.toInt(),
    val bg: Int = 0xFFFFFFFF.toInt(),
    /** Colour of the three corner eyes; null = same as [fg]. */
    val eye: Int? = null,
    val module: ModuleShape = ModuleShape.ROUNDED,
    val eyeShape: EyeShape = EyeShape.ROUNDED,
    val ecc: ErrorCorrectionLevel = ErrorCorrectionLevel.M,
    val quiet: Int = 2,
    val caption: String = "",
    val transparentBg: Boolean = false,
)

/** Styled QR codes as a bitmap or as SVG (same geometry in both). */
object QrRenderer {
    private fun matrix(payload: String, ecc: ErrorCorrectionLevel): ByteMatrix =
        Encoder.encode(payload, ecc, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8")).matrix

    private fun inEye(x: Int, y: Int, n: Int) = (x < 7 && y < 7) || (x >= n - 7 && y < 7) || (x < 7 && y >= n - 7)

    fun bitmap(payload: String, style: QrStyle, sizePx: Int, logo: Bitmap? = null): Bitmap {
        val m = matrix(payload, if (logo != null) ErrorCorrectionLevel.H else style.ecc)
        val n = m.width
        val cell = sizePx.toFloat() / (n + style.quiet * 2)
        val captionH = if (style.caption.isNotBlank()) (sizePx * 0.1f).toInt() else 0
        val bmp = Bitmap.createBitmap(sizePx, sizePx + captionH, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        if (!style.transparentBg) c.drawColor(style.bg)
        val fg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.fg }
        val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.eye ?: style.fg }
        val clear = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = style.bg
            if (style.transparentBg) xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.CLEAR)
        }
        fun on(x: Int, y: Int) = x in 0 until n && y in 0 until n && m.get(x, y).toInt() == 1 && !inEye(x, y, n)
        for (y in 0 until n) for (x in 0 until n) {
            if (!on(x, y)) continue
            val l = (x + style.quiet) * cell; val t = (y + style.quiet) * cell
            when (style.module) {
                ModuleShape.SQUARE -> c.drawRect(l, t, l + cell + 0.5f, t + cell + 0.5f, fg)
                ModuleShape.ROUNDED -> c.drawRoundRect(RectF(l + cell * .06f, t + cell * .06f, l + cell * .94f, t + cell * .94f), cell * .3f, cell * .3f, fg)
                ModuleShape.DOTS -> c.drawCircle(l + cell / 2, t + cell / 2, cell * .42f, fg)
                ModuleShape.DIAMOND -> c.drawPath(Path().apply {
                    moveTo(l + cell / 2, t); lineTo(l + cell, t + cell / 2); lineTo(l + cell / 2, t + cell); lineTo(l, t + cell / 2); close()
                }, fg)
                ModuleShape.CONNECTED -> {
                    // A dot, joined to right / lower neighbours: reads as flowing blobs.
                    val r = cell * .45f
                    c.drawCircle(l + cell / 2, t + cell / 2, r, fg)
                    if (on(x + 1, y)) c.drawRect(l + cell / 2, t + cell / 2 - r, l + cell * 1.5f, t + cell / 2 + r, fg)
                    if (on(x, y + 1)) c.drawRect(l + cell / 2 - r, t + cell / 2, l + cell / 2 + r, t + cell * 1.5f, fg)
                }
            }
        }
        for ((ex, ey) in listOf(0 to 0, n - 7 to 0, 0 to n - 7)) drawEye(c, (ex + style.quiet) * cell, (ey + style.quiet) * cell, cell, style.eyeShape, eyePaint, clear)
        if (logo != null) {
            val s = sizePx * 0.2f; val cx = sizePx / 2f; val pad = s * 0.12f
            val box = RectF(cx - s / 2 - pad, cx - s / 2 - pad, cx + s / 2 + pad, cx + s / 2 + pad)
            c.drawRoundRect(box, pad * 1.5f, pad * 1.5f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (style.transparentBg) 0xFFFFFFFF.toInt() else style.bg })
            val scale = minOf(s / logo.width, s / logo.height)
            val w = logo.width * scale; val h = logo.height * scale
            c.drawBitmap(logo, null, RectF(cx - w / 2, cx - h / 2, cx + w / 2, cx + h / 2), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
        if (captionH > 0) {
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = style.eye ?: style.fg; textSize = captionH * 0.55f; textAlign = Paint.Align.CENTER; isFakeBoldText = true }
            // Long captions shrink to fit the width instead of being cut off.
            val text = style.caption.trim()
            val avail = sizePx * 0.94f
            val wide = p.measureText(text)
            if (wide > avail) p.textSize = (p.textSize * avail / wide).coerceAtLeast(8f)
            c.drawText(text, sizePx / 2f, sizePx + captionH * 0.45f, p)
        }
        return bmp
    }

    private fun drawEye(c: Canvas, x: Float, y: Float, cell: Float, shape: EyeShape, fg: Paint, clear: Paint) {
        val outer = RectF(x, y, x + cell * 7, y + cell * 7)
        val mid = RectF(x + cell, y + cell, x + cell * 6, y + cell * 6)
        val inner = RectF(x + cell * 2, y + cell * 2, x + cell * 5, y + cell * 5)
        when (shape) {
            EyeShape.SQUARE -> { c.drawRect(outer, fg); c.drawRect(mid, clear); c.drawRect(inner, fg) }
            EyeShape.ROUNDED -> { c.drawRoundRect(outer, cell * 1.8f, cell * 1.8f, fg); c.drawRoundRect(mid, cell * 1.2f, cell * 1.2f, clear); c.drawRoundRect(inner, cell * .8f, cell * .8f, fg) }
            EyeShape.CIRCLE -> { c.drawOval(outer, fg); c.drawOval(mid, clear); c.drawOval(inner, fg) }
            EyeShape.LEAF -> {
                fun leaf(r: RectF, rad: Float, p: Paint) = c.drawPath(Path().apply {
                    addRoundRect(r, floatArrayOf(rad, rad, 0f, 0f, rad, rad, 0f, 0f), Path.Direction.CW)
                }, p)
                leaf(outer, cell * 3f, fg); leaf(mid, cell * 2.2f, clear); leaf(inner, cell * 1.4f, fg)
            }
        }
    }

    /** Vector version: modules as one path, eyes as shapes. */
    fun svg(payload: String, style: QrStyle): String {
        val m = matrix(payload, style.ecc)
        val n = m.width; val q = style.quiet; val total = n + q * 2
        fun hex(c: Int) = String.format("#%06X", 0xFFFFFF and c)
        val fill = hex(style.fg)
        val eyeFill = style.eye?.let(::hex) ?: fill
        val capH = if (style.caption.isNotBlank()) total * 0.1 else 0.0
        return buildString {
            append("<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 $total ${total + capH}\" width=\"1024\" height=\"${(1024 * (total + capH) / total).toInt()}\">\n")
            if (!style.transparentBg) append("<rect width=\"$total\" height=\"${total + capH}\" fill=\"${hex(style.bg)}\"/>\n")
            append("<g fill=\"$fill\">\n")
            for (y in 0 until n) for (x in 0 until n) {
                if (m.get(x, y).toInt() != 1 || inEye(x, y, n)) continue
                val l = x + q; val t = y + q
                append(when (style.module) {
                    ModuleShape.SQUARE -> "<rect x=\"$l\" y=\"$t\" width=\"1.02\" height=\"1.02\"/>"
                    ModuleShape.ROUNDED -> "<rect x=\"${l + .06}\" y=\"${t + .06}\" width=\".88\" height=\".88\" rx=\".3\"/>"
                    ModuleShape.DOTS, ModuleShape.CONNECTED -> "<circle cx=\"${l + .5}\" cy=\"${t + .5}\" r=\".44\"/>"
                    ModuleShape.DIAMOND -> "<path d=\"M${l + .5} ${t}L${l + 1} ${t + .5}L${l + .5} ${t + 1}L$l ${t + .5}Z\"/>"
                }).append('\n')
            }
            append("</g>\n")
            val bgFill = if (style.transparentBg) "#FFFFFF" else hex(style.bg)
            for ((ex, ey) in listOf(0 to 0, n - 7 to 0, 0 to n - 7)) {
                val x = ex + q; val y = ey + q
                val (r1, r2, r3) = when (style.eyeShape) { EyeShape.SQUARE -> Triple(0.0, 0.0, 0.0); EyeShape.ROUNDED, EyeShape.LEAF -> Triple(1.8, 1.2, 0.8); EyeShape.CIRCLE -> Triple(3.5, 2.5, 1.5) }
                append("<rect x=\"$x\" y=\"$y\" width=\"7\" height=\"7\" rx=\"$r1\" fill=\"$eyeFill\"/>")
                append("<rect x=\"${x + 1}\" y=\"${y + 1}\" width=\"5\" height=\"5\" rx=\"$r2\" fill=\"$bgFill\"/>")
                append("<rect x=\"${x + 2}\" y=\"${y + 2}\" width=\"3\" height=\"3\" rx=\"$r3\" fill=\"$eyeFill\"/>\n")
            }
            if (capH > 0.0) {
                val cap = style.caption.trim().replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
                val fs = capH * 0.55
                // Long captions are squeezed to fit the width.
                val fit = if (style.caption.trim().length * fs * 0.6 > total * 0.94) " textLength=\"${total * 0.94}\" lengthAdjust=\"spacingAndGlyphs\"" else ""
                append("<text x=\"${total / 2.0}\" y=\"${total + capH * 0.7}\" font-family=\"sans-serif\" font-weight=\"bold\" font-size=\"$fs\" text-anchor=\"middle\" fill=\"$eyeFill\"$fit>$cap</text>\n")
            }
            append("</svg>\n")
        }
    }
}

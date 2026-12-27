package com.filex.app.core.pdf

import android.graphics.Paint
import android.graphics.Typeface
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** A text broken into lines, measured in the same units as its size (page widths). */
class TextBlock(val lines: List<String>, val widths: List<Float>, val width: Float, val height: Float)

/**
 * How text is laid out: once for the screen and the saved PDF, so a line never breaks in another place than it did
 * while editing. All in multiples of the text's size.
 */
object LiveTexts {
    /** From one line to the next. */
    const val LINE = 1.22f
    /** From the top of a line to where its letters stand. */
    const val BASE = 0.97f
    /** Around the text when it has a background. */
    const val PAD = 0.22f
    /** Extra thickness of bold letters (they're drawn with an outline: phones have no separate bold font any more). */
    const val BOLD = 1f / 32f

    /** [measure]: how wide a text of size 1 is. */
    fun block(t: LiveText, measure: (String) -> Float): TextBlock {
        val room = if (t.wrap > 0f) t.wrap / t.size else 0f
        val lines = ArrayList<String>()
        for (p in t.text.replace("\r", "").replace("\t", "    ").split('\n')) if (room <= 0f) lines += p else wrap(p, room, measure, lines)
        val widths = lines.map { measure(it) * t.size }
        val width = if (t.wrap > 0f) t.wrap else (widths.maxOrNull() ?: 0f).coerceAtLeast(t.size * 0.3f)
        return TextBlock(lines, widths, width, lines.size * LINE * t.size)
    }

    private fun wrap(p: String, room: Float, measure: (String) -> Float, out: MutableList<String>) {
        var line = ""
        for (word in p.split(' ')) {
            val more = if (line.isEmpty()) word else "$line $word"
            if (measure(more) <= room) { line = more; continue }
            if (line.isNotEmpty()) out += line
            // A word that's wider than the box is cut where it no longer fits.
            var w = word
            while (measure(w) > room && w.length > 1) {
                var k = w.length - 1
                while (k > 1 && measure(w.substring(0, k)) > room) k--
                // Not through the middle of an emoji.
                if (k > 1 && w[k - 1].isHighSurrogate()) k--
                out += w.substring(0, k)
                w = w.substring(k)
            }
            line = w
        }
        out += line
    }

    /** Where line [i] of [b] starts, from the left edge of the block. */
    fun start(t: LiveText, b: TextBlock, i: Int): Float = when (t.align) { 0 -> 0f; 1 -> (b.width - b.widths[i]) / 2; else -> b.width - b.widths[i] }
}

/** The phone's own fonts, for the screen and for the PDF alike. */
object LiveFonts {
    private val dir = File("/system/fonts")
    private val files = ConcurrentHashMap<Face, File>()
    private val types = ConcurrentHashMap<Face, Typeface>()

    /** The font's file, or null when this phone doesn't have it. */
    fun file(face: Face): File? = files[face] ?: face.files.map { File(dir, it) }.firstOrNull { it.canRead() }?.also { files[face] = it }

    /** The ones this phone has; the plain one always works. */
    val available: List<Face> by lazy { Face.entries.filter { it == Face.SANS || file(it) != null } }

    fun typeface(face: Face): Typeface = types.getOrPut(face) {
        file(face)?.let { runCatching { Typeface.createFromFile(it) }.getOrNull() } ?: when (face) {
            Face.SERIF -> Typeface.SERIF; Face.MONO -> Typeface.MONOSPACE; Face.HAND -> Typeface.create("cursive", Typeface.NORMAL); else -> Typeface.SANS_SERIF
        }
    }

    /** Letters set side by side with their plain widths, as a PDF sets them: no kerning, no joined "fi", and no widths rounded to whole pixels. */
    fun paint(face: Face, size: Float, bold: Boolean): Paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG or Paint.LINEAR_TEXT_FLAG).apply {
        typeface = typeface(face)
        textSize = size
        fontFeatureSettings = "'kern' 0, 'liga' 0, 'clig' 0"
        hinting = Paint.HINTING_OFF
        isFakeBoldText = bold
    }

    /** The size letters are measured at. */
    internal const val AT = 200f
    private val rulers = ConcurrentHashMap<Face, Paint>()

    /** Width of [s] at size 1. */
    fun width(s: String, face: Face): Float {
        val p = rulers.getOrPut(face) { paint(face, AT, false) }
        return synchronized(p) { p.measureText(s) } / AT
    }

    fun block(t: LiveText): TextBlock = LiveTexts.block(t) { width(it, t.face) }

    /** Width and height of [t] on the page. */
    val size: (LiveText) -> Pair<Float, Float> = { t -> block(t).let { it.width to it.height } }
}

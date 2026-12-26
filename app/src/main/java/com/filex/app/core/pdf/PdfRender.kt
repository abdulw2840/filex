package com.filex.app.core.pdf

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File

/** Small page previews for the tool screens (organize grid, watermark / sign preview). */
object PdfRender {
    /**
     * A page [w] × [h] scaled to [width] pixels across, made narrower when it would be too tall to hold in memory or to
     * draw (a receipt or web page printed as one very long page).
     */
    fun fit(w: Int, h: Int, width: Int): Pair<Int, Int> {
        val ratio = h.coerceAtLeast(1).toFloat() / w.coerceAtLeast(1)
        val across = minOf(width.toFloat(), kotlin.math.sqrt(16_000_000f / ratio), 8000f / ratio)
        return across.toInt().coerceAtLeast(1) to (across * ratio).toInt().coerceIn(1, 8000)
    }

    /** Null when the file can't be rendered (e.g. encrypted). */
    fun thumbnail(file: File, page: Int, width: Int): Bitmap? = runCatching {
        ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
            PdfRenderer(pfd).use { r ->
                if (page !in 0 until r.pageCount) return null
                r.openPage(page).use { p ->
                    val (across, h) = fit(p.width, p.height, width)
                    Bitmap.createBitmap(across, h, Bitmap.Config.ARGB_8888).also {
                        it.eraseColor(android.graphics.Color.WHITE)
                        p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    }
                }
            }
        }
    }.getOrNull()
}

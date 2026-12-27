package com.filex.app.core.qr

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** Finds a QR code in a camera frame or a picture and returns its text. All on this phone. */
object QrReader {
    /** A camera frame's brightness plane: [height] rows of [width] pixels, each row [rowStride] bytes long. */
    fun fromFrame(luma: ByteArray, rowStride: Int, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || rowStride < width || luma.size < rowStride * (height - 1) + width) return null
        return read(PlanarYUVLuminanceSource(luma, rowStride, height, 0, 0, width, height, false), hard = false)
    }

    /** ARGB pixels of a picture (a screenshot, a photo). */
    fun fromPixels(argb: IntArray, width: Int, height: Int): String? =
        if (width <= 0 || height <= 0 || argb.size < width * height) null else read(RGBLuminanceSource(width, height, argb), hard = true)

    /** As it is, then light on dark (codes made for dark backgrounds). */
    private fun read(src: LuminanceSource, hard: Boolean): String? = one(src, hard) ?: one(src.invert(), hard)

    private fun one(src: LuminanceSource, hard: Boolean): String? = try {
        val hints = HashMap<DecodeHintType, Any>()
        hints[DecodeHintType.CHARACTER_SET] = "UTF-8"
        if (hard) hints[DecodeHintType.TRY_HARDER] = true
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(src)), hints).text?.takeIf { it.isNotEmpty() }
    } catch (e: com.google.zxing.ReaderException) {
        null
    } catch (e: RuntimeException) {
        // The decoder can trip over a frame that only half shows a code: the next one is tried instead.
        null
    }
}

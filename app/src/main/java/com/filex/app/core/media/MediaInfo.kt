package com.filex.app.core.media

import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.exifinterface.media.ExifInterface
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileKind
import com.filex.app.core.fs.FileTypes
import com.filex.app.util.Format
import java.io.File

/** Sections of facts about a file: general, then picture (EXIF) or video details. */
object MediaInfo {
    data class Section(val title: String, val rows: List<Pair<String, String>>)

    /** Latitude/longitude when the file records where it was taken. */
    fun location(path: String): Pair<Double, Double>? = runCatching {
        when (kind(path)) {
            FileKind.IMAGE -> ExifInterface(path).latLong?.let { it[0] to it[1] }
            FileKind.VIDEO -> {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(path)
                    // ISO-6709, e.g. "+37.4219-122.0840/"
                    r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_LOCATION)?.let { s ->
                        Regex("([+-]\\d+(?:\\.\\d+)?)([+-]\\d+(?:\\.\\d+)?)").find(s)?.let { m -> m.groupValues[1].toDouble() to m.groupValues[2].toDouble() }
                    }
                } finally { r.release() }
            }
            else -> null
        }
    }.getOrNull()

    private fun kind(path: String) = FileTypes.kindOf(FileItem(path, File(path).name, false, 0, 0))

    fun details(path: String): List<Section> {
        val f = File(path)
        val out = ArrayList<Section>()
        out += Section("File", listOfNotNull(
            "Name" to f.name,
            "Type" to (android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.extension.lowercase()) ?: f.extension.uppercase().ifEmpty { "Unknown" }),
            "Size" to "${Format.size(f.length())} (${"%,d".format(f.length())} bytes)",
            "Modified" to Format.date(f.lastModified()),
            "Folder" to (f.parent ?: "/"),
        ))
        when (kind(path)) {
            FileKind.IMAGE -> runCatching {
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, o)
                val e = ExifInterface(path)
                fun a(tag: String) = e.getAttribute(tag)?.takeIf { it.isNotBlank() }
                val rows = ArrayList<Pair<String, String>>()
                if (o.outWidth > 0 && o.outHeight > 0) rows += "Resolution" to "${o.outWidth} × ${o.outHeight} (${"%.1f".format(o.outWidth.toLong() * o.outHeight.toLong() / 1_000_000f)} MP)"
                a(ExifInterface.TAG_DATETIME_ORIGINAL)?.let { rows += "Taken" to it }
                listOfNotNull(a(ExifInterface.TAG_MAKE), a(ExifInterface.TAG_MODEL)).joinToString(" ").takeIf { it.isNotBlank() }?.let { rows += "Camera" to it }
                a(ExifInterface.TAG_F_NUMBER)?.let { rows += "Aperture" to "f/$it" }
                e.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0).takeIf { it > 0 }?.let { rows += "Exposure" to if (it < 1) "1/${(1 / it).toInt()} s" else "$it s" }
                a(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY)?.let { rows += "ISO" to it }
                e.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0).takeIf { it > 0 }?.let { rows += "Focal length" to "%.1f mm".format(it) }
                a(ExifInterface.TAG_FLASH)?.let { rows += "Flash" to if ((it.toIntOrNull() ?: 0) and 1 == 1) "Fired" else "Off" }
                if (e.rotationDegrees != 0) rows += "Rotation" to "${e.rotationDegrees}°"
                a(ExifInterface.TAG_SOFTWARE)?.let { rows += "Software" to it }
                e.latLong?.let { rows += "Location" to "%.6f, %.6f".format(it[0], it[1]) }
                if (rows.isNotEmpty()) out += Section("Picture", rows)
            }
            FileKind.VIDEO, FileKind.AUDIO -> runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(path)
                    fun m(k: Int) = r.extractMetadata(k)?.takeIf { it.isNotBlank() }
                    val rows = ArrayList<Pair<String, String>>()
                    m(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { ms ->
                        val s = ms / 1000
                        rows += "Duration" to if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
                    }
                    val w = m(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH); val h = m(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    if (w != null && h != null) rows += "Resolution" to "$w × $h"
                    m(MediaMetadataRetriever.METADATA_KEY_CAPTURE_FRAMERATE)?.toFloatOrNull()?.let { rows += "Frame rate" to "%.0f fps".format(it) }
                    m(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { rows += "Bitrate" to "${it / 1000} kbit/s" }
                    m(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.takeIf { it != "0" }?.let { rows += "Rotation" to "$it°" }
                    m(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)?.let { rows += "Format" to it }
                    m(MediaMetadataRetriever.METADATA_KEY_TITLE)?.let { rows += "Title" to it }
                    m(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.let { rows += "Artist" to it }
                    m(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.let { rows += "Album" to it }
                    m(MediaMetadataRetriever.METADATA_KEY_DATE)?.let { rows += "Recorded" to it }
                    m(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)?.let { if (w != null) rows += "Sound" to if (it == "yes") "Yes" else "No" }
                    m(MediaMetadataRetriever.METADATA_KEY_LOCATION)?.let { rows += "Location" to it.trimEnd('/') }
                    if (rows.isNotEmpty()) out += Section(if (w != null) "Video" else "Audio", rows)
                } finally { r.release() }
            }
            else -> Unit
        }
        return out
    }
}

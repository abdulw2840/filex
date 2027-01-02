package com.filex.app.ui.theme

import android.graphics.BitmapFactory
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A ready-made app colour. [id] is what's saved: "" = filex's own blue, "mono" = greys only, else "#RRGGBB". */
class Accent(val id: String, val name: String)

const val MONO = "mono"

val ACCENTS = listOf(
    Accent("", "filex blue"), Accent(MONO, "Black and white"), Accent("#E4604E", "Coral"), Accent("#7C8F5A", "Olive"), Accent("#6674C4", "Periwinkle"),
    Accent("#8B5CC7", "Violet"), Accent("#C2528B", "Orchid"), Accent("#D98324", "Amber"), Accent("#B59A1B", "Gold"), Accent("#3F9A57", "Green"),
    Accent("#16938A", "Teal"), Accent("#2391C4", "Sky"),
)

/** "#RRGGBB" as a colour; null for anything else (also for a damaged setting). */
fun accentColor(id: String): Color? =
    if (!Regex("#[0-9A-Fa-f]{6}").matches(id)) null else Color(id.substring(1).toLong(16) or 0xFF000000)

fun accentId(color: Int): String = "#%06X".format(color and 0xFFFFFF)

/** The whole set of colours made from one; null = filex's own. */
fun accentScheme(id: String, dark: Boolean): ColorScheme? {
    if (id == MONO) return dynamicColorScheme(seedColor = Color.Gray, isDark = dark, style = PaletteStyle.Monochrome)
    val seed = accentColor(id) ?: return null
    // A grey has no hue to build on, and would come out tinted in some random one.
    val grey = FloatArray(3).also { android.graphics.Color.colorToHSV(seed.toArgb(), it) }.let { it[1] < 0.08f || it[2] < 0.06f }
    return dynamicColorScheme(seedColor = seed, isDark = dark, style = if (grey) PaletteStyle.Monochrome else PaletteStyle.TonalSpot)
}

/** The colour that stands for a picture: a vivid one first. */
suspend fun pictureSeed(path: String): Int? = withContext(Dispatchers.IO) {
    runCatching {
        val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = 8 }) ?: return@runCatching null
        val pal = androidx.palette.graphics.Palette.from(bmp).maximumColorCount(24).generate()
        bmp.recycle()
        (pal.vibrantSwatch ?: pal.dominantSwatch ?: pal.mutedSwatch)?.rgb
    }.getOrNull()
}

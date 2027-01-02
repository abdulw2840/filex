package com.filex.app.ui.settings

import android.os.Build
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.filex.app.data.Settings
import com.filex.app.ui.browser.BrowserViewModel
import com.filex.app.ui.common.ColorPickerDialog
import com.filex.app.ui.theme.ACCENTS
import com.filex.app.ui.theme.accentColor
import com.filex.app.ui.theme.accentId
import com.filex.app.ui.theme.accentScheme
import com.filex.app.ui.theme.motionFastSpatial
import com.filex.app.ui.theme.pictureSeed

/** filex's own blue, for its swatch: that set of colours isn't made from one. */
private val OWN_DARK = Triple(Color(0xFFA8C7FA), Color(0xFF3F4759), Color(0xFFDEBCDF))
private val OWN_LIGHT = Triple(Color(0xFF0B57D0), Color(0xFFDAE2F9), Color(0xFF715573))

private class Swatch(val name: String, val colors: Triple<Color, Color, Color>, val on: Boolean, val pick: () -> Unit)

/** Where the app's colours come from: the pictures on the phone first, then ready-made ones, then one of your own (the palette button). */
@Composable
internal fun ColorChoice(s: Settings, vm: BrowserViewModel) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val dark = cs.background.luminance() < 0.5f
    var mixing by remember { mutableStateOf(false) }
    fun three(c: ColorScheme) = Triple(c.primary, c.secondaryContainer, c.tertiary)

    val fromPicture = s.colorsFromPicture && s.wallpaper.isNotEmpty()
    val fromPhone = !fromPicture && s.dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val own = !fromPicture && !fromPhone
    // An unreadable setting shows as what it looks like: filex blue.
    val accent = s.accent.takeIf { id -> ACCENTS.any { it.id == id } || accentColor(id) != null } ?: ""
    val picture by produceState<Int?>(null, s.wallpaper) { value = if (s.wallpaper.isEmpty()) null else pictureSeed(s.wallpaper) }

    val presets = remember(dark) { ACCENTS.map { a -> a to (accentScheme(a.id, dark)?.let(::three) ?: if (dark) OWN_DARK else OWN_LIGHT) } }
    val mine = remember(accent, dark) { if (ACCENTS.any { it.id == accent }) null else accentScheme(accent, dark)?.let(::three) }
    val pictureColors = remember(picture, dark) { picture?.let { accentScheme(accentId(it), dark) }?.let(::three) }
    val phone = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) three(if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)) else null

    val live = listOfNotNull(
        phone?.let { Swatch("From your phone's wallpaper", it, fromPhone, vm::setColorsFromPhone) },
        pictureColors?.let { Swatch("From your background picture", it, fromPicture, vm::setColorsFromPicture) },
    )
    val ready = listOfNotNull(mine?.let { Swatch("Your own, $accent", it, own) { vm.setAccent(accent) } }) +
        presets.map { (a, c) -> Swatch(a.name, c, own && a.id == accent) { vm.setAccent(a.id) } }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text((live + ready).firstOrNull { it.on }?.name ?: "From your background picture", style = MaterialTheme.typography.bodyLarge)
                Text("The color everything else follows", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            FilledTonalIconButton(onClick = { mixing = true }) { Icon(Icons.Rounded.Palette, "Mix your own color") }
        }
        val first = (live + ready).indexOfFirst { it.on }
        // Starts where the chosen one is, with the one before it still in view.
        val state = rememberLazyListState(initialFirstVisibleItemIndex = if (first < 4) 0 else first - 1)
        LazyRow(Modifier.fillMaxWidth(), state, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            itemsIndexed(live) { _, w -> SwatchButton(w) }
            if (live.isNotEmpty()) item { VerticalDivider(Modifier.height(36.dp).padding(horizontal = 2.dp), thickness = 2.dp) }
            itemsIndexed(ready) { _, w -> SwatchButton(w) }
        }
    }
    if (mixing) ColorPickerDialog(
        (accentColor(accent) ?: cs.primary).toArgb(), presets = ACCENTS.mapNotNull { accentColor(it.id)?.toArgb() }, onDismiss = { mixing = false },
    ) { mixing = false; vm.setAccent(accentId(it)) }
}

/** A circle in its main colour; the chosen one squares off, shows its three colours and gets a frame. */
@Composable
private fun SwatchButton(w: Swatch) {
    val cs = MaterialTheme.colorScheme
    val corner by animateDpAsState(if (w.on) 17.dp else 24.dp, motionFastSpatial(), label = "corner")
    Box(
        Modifier.size(64.dp).clip(RoundedCornerShape(24.dp)).selectable(w.on, role = Role.RadioButton, onClick = w.pick).semantics { contentDescription = w.name }
            .then(if (w.on) Modifier.border(3.dp, cs.onSurface, RoundedCornerShape(24.dp)) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        val (a, b, c) = w.colors
        Canvas(Modifier.size(48.dp).clip(RoundedCornerShape(corner.coerceAtLeast(0.dp)))) {
            drawRect(a)
            if (w.on) {
                val half = Size(size.width / 2, size.height / 2)
                drawRect(b, Offset(0f, half.height), half)
                drawRect(c, Offset(half.width, half.height), half)
            }
        }
    }
}

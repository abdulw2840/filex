package com.filex.app

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import com.filex.app.ui.common.blur
import com.filex.app.ui.common.toneOf
import com.filex.app.ui.common.vivid
import com.filex.app.ui.theme.ACCENTS
import com.filex.app.ui.theme.Dark
import com.filex.app.ui.theme.LIGHT
import com.filex.app.ui.theme.Light
import com.filex.app.ui.theme.PictureTone
import com.filex.app.ui.theme.READABLE
import com.filex.app.ui.theme.STRONG
import com.filex.app.ui.theme.MONO
import com.filex.app.ui.theme.accentColor
import com.filex.app.ui.theme.contrast
import com.filex.app.ui.theme.glass
import com.filex.app.ui.theme.ground
import com.filex.app.ui.theme.onPane
import com.filex.app.ui.theme.pictureStrength
import com.filex.app.ui.theme.pureBlack
import com.filex.app.ui.theme.solidOn
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamicColorScheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Everything in the glass theme can be read, whatever it's put together with. */
class GlassTest {
    private class Theme(val name: String, val scheme: ColorScheme, val dark: Boolean)

    private val themes = buildList {
        add(Theme("light", Light, false)); add(Theme("dark", Dark, true)); add(Theme("black", Dark.pureBlack(), true))
        for (a in ACCENTS) {
            made(a.id, false)?.let { add(Theme("light ${a.id}", it, false)) }
            made(a.id, true)?.let { add(Theme("dark ${a.id}", it, true)); add(Theme("black ${a.id}", it.pureBlack(), true)) }
        }
    }

    /** As accentScheme does it, without Android's own colour functions. */
    private fun made(id: String, dark: Boolean): ColorScheme? =
        if (id == MONO) dynamicColorScheme(seedColor = Color.Gray, isDark = dark, style = PaletteStyle.Monochrome)
        else accentColor(id)?.let { dynamicColorScheme(seedColor = it, isDark = dark, style = PaletteStyle.TonalSpot) }

    private val pictures = mapOf(
        "none" to null,
        "fog" to PictureTone(Color(0xFFDADFE2), Color(0xFF2E3A3F), Color(0xFF8C979B)),
        "sunset" to PictureTone(Color(0xFFFFE9B0), Color(0xFF3A1C10), Color(0xFFD98A4B)),
        "night" to PictureTone(Color(0xFF3B4A6B), Color(0xFF05070D), Color(0xFF141B2C)),
        "paper" to PictureTone(Color(0xFFFFFFFF), Color(0xFFE9E4DA), Color(0xFFF6F2EA)),
        "black and white" to PictureTone(Color.White, Color.Black, Color(0xFF808080)),
    )

    private fun each(check: (String, ColorScheme, List<Color>) -> Unit) {
        for (t in themes) for ((name, tone) in pictures) for (wish in listOf(0.1f, 0.35f, 1f)) {
            val cs = t.scheme.glass(t.dark)
            val a = cs.pictureStrength(wish, tone, glass = true)
            assertTrue(a <= wish)
            val pages = if (tone == null) listOf(cs.background) else listOf(tone.bright, tone.dark, tone.average).map { it.copy(alpha = a).compositeOver(cs.background) }
            check("${t.name}, $name at $wish", cs, pages)
        }
    }

    private fun assertReads(what: String, text: Color, on: Color, least: Float) =
        assertTrue("$what: ${contrast(text, on)}", contrast(text, on) >= least - 0.05f)

    @Test fun text_is_readable_on_the_page_and_on_every_pane() = each { what, cs, pages ->
        for (page in pages) for (on in listOf(page, cs.surfaceContainerLow.compositeOver(page), cs.surfaceContainerHigh.compositeOver(page), cs.surfaceContainerHighest.compositeOver(page))) {
            assertReads("$what, names", cs.onSurface, on, READABLE)
            assertReads("$what, small print", cs.onSurfaceVariant, on, READABLE)
            assertReads("$what, headings", cs.primary, on, STRONG)
        }
    }

    @Test fun what_lies_on_a_card_can_be_read_and_seen() {
        for (t in themes) for ((name, tone) in pictures) for (wish in listOf(0.1f, 0.35f, 1f)) {
            val cs = t.scheme.glass(t.dark); val inner = cs.onPane(t.dark); val what = "${t.name}, $name at $wish"
            val a = cs.pictureStrength(wish, tone, glass = true)
            val pages = if (tone == null) listOf(cs.background) else listOf(tone.bright, tone.dark, tone.average).map { it.copy(alpha = a).compositeOver(cs.background) }
            for (page in pages) {
                val card = cs.surfaceContainerLow.compositeOver(page)
                for (c in listOf(inner.surfaceContainerHigh, inner.surfaceContainerHighest)) {
                    val tile = c.compositeOver(card)
                    // In the dark the worst case is a tile on a card on the brightest spot of a picture.
                    assertReads("$what, names on a tile", cs.onSurface, tile, if (t.dark) STRONG else READABLE)
                    assertReads("$what, small print on a tile", cs.onSurfaceVariant, tile, if (t.dark) STRONG else READABLE)
                    assertTrue("$what: a tile looks like its card, ${contrast(tile, card)}", contrast(tile, card) >= 1.07f)
                }
                assertReads("$what, the chosen one", cs.onPrimaryContainer, inner.primaryContainer.compositeOver(card), READABLE)
                val button = inner.secondaryContainer.compositeOver(card)
                assertReads("$what, a button", inner.onSecondaryContainer, button, if (t.dark) STRONG else READABLE)
                // In the dark nothing on a card may be darker than the card.
                if (t.dark) assertTrue("$what: a button is darker than its card", button.luminance() > card.luminance() && contrast(button, card) >= 1.2f)
            }
        }
    }

    @Test fun a_light_page_stays_light() {
        for (t in themes.filter { !it.dark }) for ((name, tone) in pictures) {
            val cs = t.scheme.glass(false); val shown = tone?.lifted() ?: continue
            val a = cs.pictureStrength(1f, shown, glass = true)
            val darkest = shown.dark.copy(alpha = a).compositeOver(cs.background)
            assertTrue("${t.name}, $name: ${darkest.luminance()} at $a", darkest.luminance() >= LIGHT - 0.01f)
        }
    }

    @Test fun a_dark_picture_is_brought_out_on_a_light_page() {
        val night = pictures["night"]!!
        assertTrue(night.lift > 2f)
        assertTrue(night.lifted().bright.luminance() > night.bright.luminance() * 2)
        assertEquals(1f, pictures["paper"]!!.lift, 0f)
    }

    @Test fun text_is_readable_on_tinted_glass() = each { what, cs, pages ->
        for (page in pages) {
            assertReads("$what, primary", cs.onPrimaryContainer, cs.primaryContainer.compositeOver(page), READABLE)
            assertReads("$what, secondary", cs.onSecondaryContainer, cs.secondaryContainer.compositeOver(page), READABLE)
            assertReads("$what, tertiary", cs.onTertiaryContainer, cs.tertiaryContainer.compositeOver(page), READABLE)
            assertReads("$what, error", cs.onErrorContainer, cs.errorContainer.compositeOver(page), READABLE)
        }
    }

    @Test fun whatever_covers_something_is_solid() {
        for (t in themes) for (tone in pictures.values) {
            val cs = t.scheme.glass(t.dark)
            val solid = cs.solidOn(cs.ground(tone, cs.pictureStrength(0.35f, tone, glass = true)))
            for (c in listOf(solid.surfaceContainerLowest, solid.surfaceContainerLow, solid.surfaceContainer, solid.surfaceContainerHigh, solid.surfaceContainerHighest,
                solid.primaryContainer, solid.secondaryContainer, solid.tertiaryContainer, solid.errorContainer)) assertEquals(t.name, 1f, c.alpha, 0f)
            assertReads(t.name, cs.onSurface, solid.surfaceContainerHighest, READABLE)
        }
    }

    @Test fun true_black_stays_true_black() = assertEquals(Color.Black, Dark.pureBlack().glass(true).let { it.ground(null, it.pictureStrength(0.35f, null, glass = true)) })

    @Test fun without_glass_the_picture_shows_as_chosen() {
        for (t in themes) for (tone in pictures.values) assertEquals(0.8f, t.scheme.pictureStrength(0.8f, tone, glass = false), 0f)
    }

    @Test fun a_blurred_picture_keeps_its_brightness() {
        // Left half white, right half black: still grey on the whole, and the edge between them has become soft.
        val w = 40; val h = 20
        val px = IntArray(w * h) { if (it % w < w / 2) -1 else -0x1000000 }
        repeat(3) { blur(px, w, h, 3) }
        assertEquals(-1, px[0]); assertEquals(-0x1000000, px[w - 1])
        val middle = px[w / 2] and 255
        assertTrue("$middle", middle in 60..195)
        assertEquals(127.5, px.map { it and 255 }.average(), 3.0)
    }

    @Test fun stronger_colours_leave_grey_alone() {
        val px = intArrayOf(-0x7f7f80, -0x1000000, -1, 0xFFB08060.toInt())
        vivid(px)
        assertEquals(-0x7f7f80, px[0]); assertEquals(-0x1000000, px[1]); assertEquals(-1, px[2])
        assertTrue((px[3] shr 16 and 255) > 0xB0 && (px[3] and 255) < 0x60)
    }

    @Test fun single_sparks_do_not_count_as_the_brightest() {
        val px = IntArray(1000) { -0xdfdfe0 }
        px[7] = -1
        val tone = toneOf(px)
        assertEquals(Color(-0xdfdfe0), tone.bright); assertEquals(Color(-0xdfdfe0), tone.dark)
    }
}

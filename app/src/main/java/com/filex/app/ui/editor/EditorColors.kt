package com.filex.app.ui.editor

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import io.github.rosemoe.sora.langs.textmate.TextMateColorScheme
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel

/**
 * The colours of an open text: the words as the editor's own theme has them, and everything around them (the page, line
 * numbers, cursor, what's selected) as the rest of filex. So the page is true black where filex is.
 * [solid]: for the small windows the editor opens over the text.
 */
internal class EditorColors(theme: ThemeModel, private val page: Color, private val cs: ColorScheme?, private val solid: ColorScheme?) :
    TextMateColorScheme(ThemeRegistry.getInstance(), theme) {

    // Called again whenever the theme is applied; and once by the parent's constructor, when nothing of this class is there yet.
    override fun applyDefault() {
        super.applyDefault()
        val c = cs ?: return
        val s = solid ?: return
        fun set(color: Color, vararg types: Int) = types.forEach { setColor(it, color.toArgb()) }
        set(page, WHOLE_BACKGROUND, LINE_NUMBER_BACKGROUND)
        set(c.onSurface, TEXT_NORMAL)
        set(c.onSurface.copy(alpha = 0.06f), CURRENT_LINE)
        set(c.onSurfaceVariant.copy(alpha = 0.7f), LINE_NUMBER)
        set(c.primary, LINE_NUMBER_CURRENT, SELECTION_INSERT, SELECTION_HANDLE, SCROLL_BAR_THUMB_PRESSED)
        set(c.primary.copy(alpha = 0.28f), SELECTED_TEXT_BACKGROUND)
        set(c.tertiary.copy(alpha = 0.34f), MATCHED_TEXT_BACKGROUND)
        set(c.onSurfaceVariant.copy(alpha = 0.4f), SCROLL_BAR_THUMB)
        set(Color.Transparent, SCROLL_BAR_TRACK, LINE_DIVIDER)
        set(s.surfaceContainerHigh, COMPLETION_WND_BACKGROUND, TEXT_ACTION_WINDOW_BACKGROUND)
        set(s.surfaceContainerHighest, LINE_NUMBER_PANEL)
        set(c.outlineVariant, COMPLETION_WND_CORNER)
        set(c.primary.copy(alpha = 0.16f), COMPLETION_WND_ITEM_CURRENT)
        set(c.onSurface, COMPLETION_WND_TEXT_PRIMARY, TEXT_ACTION_WINDOW_ICON_COLOR, LINE_NUMBER_PANEL_TEXT)
        set(c.onSurfaceVariant, COMPLETION_WND_TEXT_SECONDARY)
    }
}

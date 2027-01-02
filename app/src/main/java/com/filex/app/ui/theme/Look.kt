package com.filex.app.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import com.filex.app.data.TopStyle
import com.filex.app.data.TrayStyle

/** The shape of the bars on every screen: Settings → Appearance. */
data class Look(val tray: TrayStyle = TrayStyle.PILL, val top: TopStyle = TopStyle.FLAT)

val LocalLook = staticCompositionLocalOf { Look() }

package com.filex.app.ui.common

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** How many things on the screen stay out of screenshots and the recent apps. The window follows this and the vault together. */
object PrivateScreens { val shown = MutableStateFlow(0) }

/** For as long as this is on the screen: no screenshots of it, and nothing of it in the recent apps. */
@Composable
fun KeepPrivate() = DisposableEffect(Unit) {
    PrivateScreens.shown.update { it + 1 }
    onDispose { PrivateScreens.shown.update { it - 1 } }
}

/** A black page (pictures, videos): the clock is light on it, whatever the theme. */
@Composable
fun OnBlack() {
    val window = (LocalContext.current as? ComponentActivity)?.window ?: return
    DisposableEffect(window) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        val before = bars.isAppearanceLightStatusBars
        bars.isAppearanceLightStatusBars = false
        onDispose { bars.isAppearanceLightStatusBars = before }
    }
}

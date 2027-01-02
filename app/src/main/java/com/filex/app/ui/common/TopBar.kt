package com.filex.app.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.filex.app.data.TopStyle
import com.filex.app.ui.theme.LocalLook
import androidx.compose.material3.TopAppBar as FlatTopAppBar

/** The bar at the top of every screen, in the style the user chose ([TopStyle]). Takes what Material's own bar takes. */
@Composable
fun TopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    colors: TopAppBarColors = TopAppBarDefaults.topAppBarColors(),
) {
    val cs = MaterialTheme.colorScheme
    val own = colors.containerColor
    when (LocalLook.current.top) {
        TopStyle.FLAT -> {
            // What's behind the page goes on behind its bar: a picture, or the colors of the glass theme. The bar of the files has a
            // color of its own without glass, and one that says files are selected keeps it always.
            val clear = own == cs.surface && WallpaperState.on || own == cs.surfaceContainer && LocalLook.current.glass
            FlatTopAppBar(
                title = title, modifier = modifier, navigationIcon = navigationIcon, actions = actions,
                expandedHeight = if (lowWindow() && LocalDensity.current.fontScale <= 1.15f) 54.dp else TopAppBarDefaults.TopAppBarExpandedHeight,
                colors = if (clear) colors.copy(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent) else colors,
            )
        }
        TopStyle.FLOATING -> Box(modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets).padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 6.dp)) {
            // It stands out from the page; while files are selected it keeps the colour that says so.
            Surface(shape = RoundedCornerShape(28.dp), color = if (own == cs.secondaryContainer) own else cs.surfaceContainerHigh, modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Ink(colors.navigationIconContentColor) { navigationIcon() }
                    Box(Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 4.dp), contentAlignment = Alignment.CenterStart) {
                        CompositionLocalProvider(LocalContentColor provides colors.titleContentColor) { ProvideTextStyle(MaterialTheme.typography.titleLarge, title) }
                    }
                    Ink(colors.actionIconContentColor) { Row(verticalAlignment = Alignment.CenterVertically, content = actions) }
                }
            }
        }
    }
}

/** The bar's icons: a little closer together than usual, since a floating bar has less room for the title. */
@Composable
private fun Ink(color: Color, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalContentColor provides color, LocalMinimumInteractiveComponentSize provides 42.dp, content = content)

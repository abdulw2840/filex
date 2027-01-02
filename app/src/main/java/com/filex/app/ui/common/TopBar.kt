package com.filex.app.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import com.filex.app.data.TopStyle
import com.filex.app.ui.theme.LocalLook
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TopAppBar as FlatTopAppBar

/** The name of a file or folder in a bar that also holds a smaller line below it. */
@Composable
fun barTitle(): TextStyle = if (LocalLook.current.top == TopStyle.BIG) MaterialTheme.typography.headlineSmall else MaterialTheme.typography.titleMedium

/** Where the lines of a title stand that has more than one. */
@Composable
fun barSide(): Alignment.Horizontal = if (LocalLook.current.top == TopStyle.CENTERED) Alignment.CenterHorizontally else Alignment.Start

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
    // The page shows through the bar in the glass theme.
    val clear = LocalLook.current.glass && colors.containerColor == cs.surface
    val own = if (clear) Color.Transparent else colors.containerColor
    val flat = if (clear) colors.copy(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent) else colors
    // A floating piece stands out from the page; while files are selected it keeps the colour that says so.
    val fill = if (own == cs.secondaryContainer) own else cs.surfaceContainerHigh
    when (LocalLook.current.top) {
        TopStyle.FLAT -> FlatTopAppBar(title = title, modifier = modifier, navigationIcon = navigationIcon, actions = actions, colors = flat)
        TopStyle.CENTERED -> CenterAlignedTopAppBar(title = title, modifier = modifier, navigationIcon = navigationIcon, actions = actions, colors = flat)
        TopStyle.FLOATING -> Box(modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets).padding(start = 10.dp, end = 10.dp, top = 4.dp, bottom = 6.dp)) {
            Piece(fill, RoundedCornerShape(28.dp), Modifier.fillMaxWidth()) {
                Row(Modifier.heightIn(min = 58.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Ink(colors.navigationIconContentColor) { navigationIcon() }
                    Title(title, colors, MaterialTheme.typography.titleLarge, Modifier.weight(1f).padding(horizontal = 6.dp, vertical = 3.dp))
                    Ink(colors.actionIconContentColor) { Row(verticalAlignment = Alignment.CenterVertically, content = actions) }
                }
            }
        }
        TopStyle.PIECES -> Row(
            modifier.fillMaxWidth().windowInsetsPadding(TopAppBarDefaults.windowInsets).padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            Piece(fill, CircleShape) { Box(Modifier.heightIn(min = 50.dp).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) { Ink(colors.navigationIconContentColor) { navigationIcon() } } }
            Piece(fill, RoundedCornerShape(25.dp), Modifier.weight(1f)) {
                Box(Modifier.heightIn(min = 50.dp).padding(horizontal = 16.dp, vertical = 4.dp), contentAlignment = Alignment.CenterStart) {
                    Title(title, colors, MaterialTheme.typography.titleMedium, Modifier)
                }
            }
            // No room is added around the buttons: without any, nothing of this piece is seen.
            Piece(fill, RoundedCornerShape(25.dp)) {
                Ink(colors.actionIconContentColor) { Row(Modifier.heightIn(min = 50.dp), verticalAlignment = Alignment.CenterVertically, content = actions) }
            }
        }
        TopStyle.BIG -> Surface(color = own, contentColor = colors.titleContentColor, modifier = modifier.fillMaxWidth()) {
            Column(Modifier.windowInsetsPadding(TopAppBarDefaults.windowInsets)) {
                Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    CompositionLocalProvider(LocalContentColor provides colors.navigationIconContentColor) { navigationIcon() }
                    Spacer(Modifier.weight(1f))
                    CompositionLocalProvider(LocalContentColor provides colors.actionIconContentColor) { Row(verticalAlignment = Alignment.CenterVertically, content = actions) }
                }
                Title(title, colors, MaterialTheme.typography.headlineMedium, Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, bottom = 12.dp))
            }
        }
    }
}

@Composable
private fun Piece(fill: Color, shape: androidx.compose.ui.graphics.Shape, modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Surface(shape = shape, color = fill, border = glassEdge(), modifier = modifier, content = content)

/** The bar's icons: a little closer together than usual, since a floating bar has less room for the title. */
@Composable
private fun Ink(color: Color, content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalContentColor provides color, LocalMinimumInteractiveComponentSize provides 42.dp, content = content)

@Composable
private fun Title(title: @Composable () -> Unit, colors: TopAppBarColors, style: TextStyle, modifier: Modifier) = Box(modifier, contentAlignment = Alignment.CenterStart) {
    CompositionLocalProvider(LocalContentColor provides colors.titleContentColor) { ProvideTextStyle(style, title) }
}

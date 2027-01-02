package com.filex.app.ui.common

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.ui.theme.LocalLook
import com.filex.app.ui.theme.LocalSolid
import com.filex.app.ui.theme.motionFastSpatial

// What can be done on a page, floating over its end like the button bar does: never on a strip of its own.

/**
 * The buttons of a page, side by side, and [above] them what there is to say about them (progress, how it went) in cards
 * of their own. They keep clear of the keyboard. Goes into a Scaffold's bottomBar, with [UnderTray] around the page.
 */
@Composable
fun FloatingActions(modifier: Modifier = Modifier, above: (@Composable ColumnScope.() -> Unit)? = null, buttons: @Composable RowScope.() -> Unit) {
    // A phone held sideways shows little of the page as it is: the buttons leave its start free.
    val low = lowWindow()
    Box(
        modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 10.dp),
        contentAlignment = if (low) Alignment.CenterEnd else Alignment.Center,
    ) {
        Column(Modifier.widthIn(max = if (low) 420.dp else 560.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            above?.invoke(this)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), content = buttons)
        }
    }
}

/** One of the [FloatingActions]. [main]: the one thing the page is for. */
@Composable
fun FloatingButton(label: String, modifier: Modifier = Modifier, icon: ImageVector? = null, main: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val solid = LocalSolid.current
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    // Squares off under the finger, like the buttons of the bar.
    val corner by animateDpAsState(if (pressed) 12.dp else 20.dp, motionFastSpatial(), label = "corner")
    val shape = RoundedCornerShape(corner.coerceAtLeast(0.dp))
    val face = @Composable { ink: Color ->
        Row(
            Modifier.fillMaxWidth().height(56.dp).clickable(source, ripple(), enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) { Icon(icon, null, Modifier.size(22.dp), tint = ink); Spacer(Modifier.width(8.dp)) }
            Text(label, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
    when {
        // Still solid: the list it floats over must not run through its words.
        !enabled -> Surface(shape = shape, color = solid.surfaceContainerHigh, shadowElevation = 3.dp, modifier = modifier) { face(cs.onSurface.copy(alpha = 0.45f)) }
        main -> Surface(shape = shape, color = cs.primary, shadowElevation = 6.dp, modifier = modifier) { face(cs.onPrimary) }
        LocalLook.current.glass -> Box(modifier.glass(shape)) { face(cs.onSurface) }
        else -> Surface(shape = shape, color = cs.secondaryContainer, shadowElevation = 6.dp, modifier = modifier) { face(cs.onSecondaryContainer) }
    }
}

/**
 * The tools of a page that has to end above them: a text that's typed in, a terminal, a book. The same pill as the button
 * bar, with the page's own colour around it instead of a strip from edge to edge.
 */
@Composable
fun ToolPill(modifier: Modifier = Modifier, widest: androidx.compose.ui.unit.Dp = 560.dp, content: @Composable () -> Unit) {
    Box(modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 8.dp), contentAlignment = Alignment.Center) {
        Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.widthIn(max = widest).fillMaxWidth(), content = content)
    }
}

/** A card over the end of a page, above its buttons. */
@Composable
fun FloatingCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    Surface(shape = RoundedCornerShape(24.dp), color = LocalSolid.current.surfaceContainerHigh, shadowElevation = 6.dp, modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), content = content)
    }

/** The main thing to do on a page with a list, in the corner over it. */
@Composable
fun MainButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    ExtendedFloatingActionButton(
        onClick = onClick, icon = { Icon(icon, null) }, text = { Text(label) }, modifier = modifier,
        shape = RoundedCornerShape(20.dp), containerColor = cs.primary, contentColor = cs.onPrimary,
    )
}

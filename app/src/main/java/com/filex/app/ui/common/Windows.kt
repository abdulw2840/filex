package com.filex.app.ui.common

import android.view.View
import android.view.WindowManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SheetState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import com.filex.app.ui.theme.LocalLook
import com.filex.app.ui.theme.LocalSolid
import androidx.compose.material3.AlertDialog as PlainAlertDialog
import androidx.compose.material3.DropdownMenu as PlainDropdownMenu
import androidx.compose.material3.ModalBottomSheet as PlainModalBottomSheet

// Windows over a page. They take what Material's own take; in the glass theme they let the page through, blurred.

/** [solid] for a window: see-through only where Android blurs the page behind it, or text over text couldn't be read. */
@Composable
fun windowColor(solid: Color): Color {
    if (!LocalLook.current.glass) return solid
    val context = LocalContext.current
    val blurs = remember(context) { canBlur && context.getSystemService(WindowManager::class.java)?.isCrossWindowBlurEnabled == true }
    // Android also darkens the page behind a window. A light one lets less of that through, or it would look dirty.
    return solid.copy(alpha = if (!blurs) 0.97f else if (solid.luminance() < 0.5f) 0.76f else 0.90f)
}

/** Light colors without glass. The usual color of a dialog is so close to what lies in it there that a text field hardly shows. */
@Composable
private fun plainLight() = !LocalLook.current.glass && MaterialTheme.colorScheme.surface.luminance() >= 0.5f

/** What a dialog is filled with. */
@Composable
internal fun dialogColor(): Color = LocalSolid.current.let { windowColor(if (plainLight()) it.surfaceContainerLow else it.surfaceContainerHigh) }

/** What lies in a dialog: its text fields, rows and buttons are a step further than the dialog itself. */
@Composable
internal fun InDialog(content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    CompositionLocalProvider(LocalFieldColor provides if (plainLight()) cs.surfaceContainerHigh else cs.surfaceContainerHighest, content = content)
}

/** The face of a dialog that's put together by hand. */
@Composable
fun DialogPane(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    Surface(shape = RoundedCornerShape(28.dp), color = dialogColor(), contentColor = MaterialTheme.colorScheme.onSurface, modifier = modifier) {
        BlurBehindWindow()
        OwnWindow { InDialog(content) }
    }

/** Inside a dialog or a sheet: has Android blur what's behind that window. Does nothing without the glass theme. */
@Composable
fun BlurBehindWindow() {
    if (!LocalLook.current.glass || !canBlur) return
    val view = LocalView.current
    val reach = with(androidx.compose.ui.platform.LocalDensity.current) { 24.dp.roundToPx() }
    DisposableEffect(view, reach) {
        val window = generateSequence(view.parent) { (it as? View)?.parent }.firstNotNullOfOrNull { (it as? DialogWindowProvider)?.window }
        if (window != null) {
            window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            window.attributes = window.attributes.apply { blurBehindRadius = reach }
        }
        onDispose { }
    }
}

/** The title of a dialog, in the letters a sheet has, with what it's about on a tile beside it. */
@Composable
private fun WindowTitle(icon: (@Composable () -> Unit)?, title: @Composable () -> Unit) = ProvideTextStyle(MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold)) {
    if (icon == null) title()
    else Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(44.dp).pane(RoundedCornerShape(16.dp), fieldColor()), contentAlignment = Alignment.Center) {
            CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.primary) { icon() }
        }
        Spacer(Modifier.width(14.dp))
        Box(Modifier.weight(1f, fill = false)) { title() }
    }
}

@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    properties: DialogProperties = DialogProperties(),
) = PlainAlertDialog(
    onDismissRequest = onDismissRequest, confirmButton = { BlurBehindWindow(); OwnWindow { InDialog(confirmButton) } }, modifier = modifier, dismissButton = dismissButton?.let { { OwnWindow { InDialog(it) } } },
    icon = icon.takeIf { title == null }, title = title?.let { { OwnWindow { InDialog { WindowTitle(icon, it) } } } },
    text = text?.let { { OwnWindow { InDialog(it) } } }, containerColor = dialogColor(), properties = properties,
)

/**
 * [behindBar]: what scrolls in it runs on behind the navigation bar, and leaves room for that at its own end.
 * [swipes]: off for a window in which a lot can be lost by a swipe that was meant for the list in it.
 */
@Composable
fun ModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: SheetState = rememberModalBottomSheetState(),
    behindBar: Boolean = false,
    swipes: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) = PlainModalBottomSheet(
    onDismissRequest = onDismissRequest, modifier = modifier, sheetState = sheetState, sheetGesturesEnabled = swipes, dragHandle = if (swipes) ({ BottomSheetDefaults.DragHandle() }) else null,
    contentWindowInsets = { BottomSheetDefaults.modalWindowInsets.let { if (behindBar) it.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal) else it } },
    containerColor = windowColor(LocalSolid.current.surfaceContainerLow), contentColor = MaterialTheme.colorScheme.onSurface,
) { BlurBehindWindow(); OwnWindow { content() } }

/** A window of its own knows nothing of the page behind it: glass in it has nothing to blur. And it's a pane itself, so what's in it needs no edges. */
@Composable
internal fun OwnWindow(content: @Composable () -> Unit) = CompositionLocalProvider(LocalBehind provides remember { Behind() }) { OnPane(inPane = true, content) }

/** A menu is small and lies right on a list, so it stays solid. */
@Composable
fun DropdownMenu(expanded: Boolean, onDismissRequest: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = PlainDropdownMenu(
    expanded = expanded, onDismissRequest = onDismissRequest, modifier = modifier, containerColor = LocalSolid.current.surfaceContainer, border = glassEdge(), content = content,
)

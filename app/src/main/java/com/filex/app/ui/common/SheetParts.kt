package com.filex.app.ui.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import com.filex.app.ui.common.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.TextStyle
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.ui.theme.Unfold
import com.filex.app.ui.theme.motionFastEffects
import com.filex.app.ui.theme.motionFastSpatial
import com.filex.app.ui.theme.motionSpatial

/**
 * A task with a few choices, as a sheet no taller than what's in it: [content] may scroll (give it weight(1f, fill = false)),
 * the buttons stay below it. Everything inside is lighter than the sheet, never darker.
 */
@Composable
fun TaskSheet(title: String, subtitle: String?, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.sheetSides().padding(horizontal = 20.dp).padding(bottom = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            Spacer(Modifier.size(14.dp))
            content()
        }
    }
}

/** A sheet that only tells: nothing to press at its end, so it runs on behind the navigation bar. */
@Composable
fun InfoSheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), behindBar = true) {
        Column(
            Modifier.sheetSides().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp), content = content,
        )
    }
}

/** Cancel and the one thing the sheet is for. */
@Composable
fun SheetActions(action: String, enabled: Boolean, onCancel: () -> Unit, cancel: String = "Cancel", onAction: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = onCancel, modifier = Modifier.weight(1f).heightIn(min = 52.dp)) { Text(cancel, maxLines = 1) }
        Button(onClick = onAction, enabled = enabled, modifier = Modifier.weight(2f).heightIn(min = 52.dp)) { Text(action, maxLines = 1) }
    }
}

/** A filled text field without an outline. */
@Composable
fun FxField(
    value: String, label: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, hint: String? = null, placeholder: String? = null,
    suffix: String? = null, error: Boolean = false, enabled: Boolean = true, keyboard: KeyboardType = KeyboardType.Text,
    hidden: VisualTransformation = VisualTransformation.None, trailing: (@Composable () -> Unit)? = null,
) = FilledField(
    value, onChange, modifier.fillMaxWidth(), singleLine = true, enabled = enabled, isError = error,
    label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, placeholder = placeholder?.let { { Text(it) } },
    suffix = suffix?.let { { Text(it, color = MaterialTheme.colorScheme.primary) } }, supportingText = hint?.let { { Text(it) } }, trailingIcon = trailing,
    visualTransformation = hidden, keyboardOptions = KeyboardOptions(keyboardType = keyboard),
)

/** A password: hidden, until the eye beside it is tapped. [onAction]: what the keyboard's own button does. */
@Composable
fun SecretField(
    value: String, label: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, hint: String? = null, error: Boolean = false, enabled: Boolean = true,
    action: ImeAction = ImeAction.Done, onAction: (() -> Unit)? = null,
) {
    var shown by remember { mutableStateOf(false) }
    FilledField(
        value, onChange, modifier.fillMaxWidth(), enabled = enabled, singleLine = true, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        isError = error, supportingText = hint?.let { { Text(it) } }, visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = action),
        keyboardActions = if (onAction == null) KeyboardActions.Default else KeyboardActions(onAny = { onAction() }),
        trailingIcon = {
            IconButton(onClick = { shown = !shown }) { Icon(if (shown) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (shown) "Hide the password" else "Show the password") }
        },
    )
}

/** What a text field is filled with in a window that has the usual color itself: a step further. */
internal val LocalFieldColor = compositionLocalOf<Color?> { null }

/** A step further than what it lies on: text fields and everything else that's picked or pressed there. */
@Composable
internal fun fieldColor(): Color = LocalFieldColor.current ?: MaterialTheme.colorScheme.surfaceContainerHigh

@Composable
private fun fieldColors(container: Color) = TextFieldDefaults.colors(
    focusedContainerColor = container, unfocusedContainerColor = container, disabledContainerColor = container, errorContainerColor = container,
    focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
    disabledIndicatorColor = Color.Transparent, errorIndicatorColor = Color.Transparent,
)

/** On a page of the glass theme a field has the edge that everything there has. [alone]: nothing is written below it, the edge would go around that too. */
@Composable
private fun Modifier.fieldEdge(shape: Shape, alone: Boolean): Modifier {
    val edge = if (alone && !LocalInPane.current) glassEdge() else null
    return if (edge != null) border(edge, shape) else this
}

/** The look of [FxField] with everything a text field can do. [container]: a step lighter than what it lies on. */
@Composable
fun FilledField(
    value: String, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, singleLine: Boolean = false,
    label: (@Composable () -> Unit)? = null, placeholder: (@Composable () -> Unit)? = null, leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null, suffix: (@Composable () -> Unit)? = null, supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false, visualTransformation: VisualTransformation = VisualTransformation.None, keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default, minLines: Int = 1, maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    shape: Shape = RoundedCornerShape(18.dp), container: Color = fieldColor(), textStyle: TextStyle = LocalTextStyle.current, prefix: (@Composable () -> Unit)? = null,
) = TextField(
    value, onValueChange, modifier = modifier.fieldEdge(shape, alone = supportingText == null), enabled = enabled, singleLine = singleLine, label = label, placeholder = placeholder, leadingIcon = leadingIcon,
    trailingIcon = trailingIcon, suffix = suffix, supportingText = supportingText, isError = isError, visualTransformation = visualTransformation,
    keyboardOptions = keyboardOptions, keyboardActions = keyboardActions, minLines = minLines, maxLines = maxLines, shape = shape, colors = fieldColors(container),
    textStyle = textStyle, prefix = prefix,
)

/** The same for a text whose cursor or selection matters too. */
@Composable
fun FilledField(
    value: TextFieldValue, onValueChange: (TextFieldValue) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, singleLine: Boolean = false,
    label: (@Composable () -> Unit)? = null, placeholder: (@Composable () -> Unit)? = null, leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null, suffix: (@Composable () -> Unit)? = null, supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false, visualTransformation: VisualTransformation = VisualTransformation.None, keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default, minLines: Int = 1, maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    shape: Shape = RoundedCornerShape(18.dp), container: Color = fieldColor(), textStyle: TextStyle = LocalTextStyle.current,
) = TextField(
    value, onValueChange, modifier = modifier.fieldEdge(shape, alone = supportingText == null), enabled = enabled, singleLine = singleLine, label = label, placeholder = placeholder, leadingIcon = leadingIcon,
    trailingIcon = trailingIcon, suffix = suffix, supportingText = supportingText, isError = isError, visualTransformation = visualTransformation,
    keyboardOptions = keyboardOptions, keyboardActions = keyboardActions, minLines = minLines, maxLines = maxLines, shape = shape, colors = fieldColors(container),
    textStyle = textStyle,
)

/** A small button for one of several: filled, without an outline. The chosen one takes color and rounds off. */
@Composable
fun FxChip(
    label: String, selected: Boolean = false, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null, trailing: (@Composable () -> Unit)? = null,
    enabled: Boolean = true, onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val corner by animateDpAsState(if (selected) 18.dp else 12.dp, motionFastSpatial(), label = "corner")
    FilterChip(
        selected, onClick, label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }, modifier = modifier, enabled = enabled, leadingIcon = leading, trailingIcon = trailing,
        shape = RoundedCornerShape(corner.coerceAtLeast(0.dp)), border = null,
        colors = FilterChipDefaults.filterChipColors(
            containerColor = fieldColor(), labelColor = cs.onSurface, iconColor = cs.onSurfaceVariant, selectedContainerColor = cs.primaryContainer,
            selectedLabelColor = cs.onPrimaryContainer, selectedLeadingIconColor = cs.onPrimaryContainer, selectedTrailingIconColor = cs.onPrimaryContainer,
            disabledContainerColor = fieldColor(), disabledSelectedContainerColor = fieldColor(),
        ),
    )
}

/** One choice out of a few, as chips in a row that scrolls sideways when they don't fit. */
@Composable
fun <T> ChipRow(options: List<Pair<T, String>>, value: T, onPick: (T) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (v, label) ->
            FxChip(label, v == value) { onPick(v) }
        }
    }
}

/** One of two to four that belong together, as joined buttons. The chosen one takes color and rounds off all around. */
@Composable
fun <T> JoinedChoice(options: List<Pair<T, String>>, value: T, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        options.forEachIndexed { i, (v, label) ->
            val on = v == value
            val bg by animateColorAsState(if (on) cs.primaryContainer else fieldColor(), motionFastEffects(), label = "bg")
            val ink by animateColorAsState(if (on) cs.onPrimaryContainer else cs.onSurfaceVariant, motionFastEffects(), label = "ink")
            val start by animateDpAsState(if (on || i == 0) 22.dp else 8.dp, motionFastSpatial(), label = "start")
            val end by animateDpAsState(if (on || i == options.lastIndex) 22.dp else 8.dp, motionFastSpatial(), label = "end")
            val s = start.coerceAtLeast(0.dp); val e = end.coerceAtLeast(0.dp)
            Box(
                Modifier.weight(1f).clip(RoundedCornerShape(topStart = s, bottomStart = s, topEnd = e, bottomEnd = e)).background(bg)
                    .selectable(on, role = Role.RadioButton) { if (!on) onPick(v) }.heightIn(min = 44.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) { Text(label, color = ink, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/** Where files are saved; a tap picks another folder. */
@Composable
fun FolderRow(path: String, onPick: () -> Unit, modifier: Modifier = Modifier, title: String = "Save to", shape: Shape = RoundedCornerShape(18.dp)) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onPick, shape = shape, color = fieldColor(), modifier = modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = 60.dp).padding(start = 16.dp, end = 14.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Folder, null, Modifier.size(22.dp), tint = cs.onSurfaceVariant)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(path, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
            }
            Spacer(Modifier.width(12.dp))
            Text("Change", style = MaterialTheme.typography.labelLarge, color = cs.primary, maxLines = 1)
        }
    }
}

/** One of several that take more than a word to explain. */
class Pick<T>(val value: T, val title: String, val hint: String? = null, val icon: ImageVector? = null)

/** Choices with a line of explanation each, as a joined list. The chosen one takes color, rounds off all around and gets a tick. */
@Composable
fun <T> PickList(options: List<Pick<T>>, value: T?, modifier: Modifier = Modifier, hintLines: Int = Int.MAX_VALUE, onPick: (T) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().selectableGroup(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        options.forEachIndexed { i, o ->
            val on = o.value == value
            val bg by animateColorAsState(if (on) cs.primaryContainer else fieldColor(), motionFastEffects(), label = "bg")
            val ink by animateColorAsState(if (on) cs.onPrimaryContainer else cs.onSurface, motionFastEffects(), label = "ink")
            val soft by animateColorAsState(if (on) cs.onPrimaryContainer else cs.onSurfaceVariant, motionFastEffects(), label = "soft")
            val top by animateDpAsState(if (on || i == 0) 20.dp else 5.dp, motionFastSpatial(), label = "top")
            val bottom by animateDpAsState(if (on || i == options.lastIndex) 20.dp else 5.dp, motionFastSpatial(), label = "bottom")
            val t = top.coerceAtLeast(0.dp); val b = bottom.coerceAtLeast(0.dp)
            Surface(shape = RoundedCornerShape(t, t, b, b), color = bg, contentColor = ink, modifier = Modifier.fillMaxWidth()) {
                Row(
                    Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton) { onPick(o.value) }.heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (o.icon != null) { Icon(o.icon, null, Modifier.size(22.dp), tint = soft); Spacer(Modifier.width(16.dp)) }
                    Column(Modifier.weight(1f)) {
                        Text(o.title, style = MaterialTheme.typography.bodyLarge)
                        if (o.hint != null) Text(
                            o.hint, style = MaterialTheme.typography.bodySmall, color = soft, maxLines = hintLines,
                            overflow = if (hintLines == Int.MAX_VALUE) TextOverflow.Clip else TextOverflow.MiddleEllipsis,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    // Its room is always there: the text doesn't wrap anew once it's chosen.
                    Box(Modifier.size(22.dp)) { if (on) Icon(Icons.Rounded.Check, null) }
                }
            }
        }
    }
}

/** The corners of a row in a joined list: round at the two ends, nearly square in between. Rows sit 2 dp apart. */
fun joinedShape(first: Boolean, last: Boolean): Shape {
    val top = if (first) 20.dp else 5.dp; val bottom = if (last) 20.dp else 5.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

/**
 * A row of a joined list: icon, title, a line that explains it, and a switch ([on] given) or an arrow. What belongs to it
 * ([content]) opens right below while [open].
 */
@Composable
fun JoinedRow(
    icon: ImageVector, title: String, hint: String?, first: Boolean, last: Boolean, on: Boolean? = null, open: Boolean = on == true, enabled: Boolean = true,
    onClick: () -> Unit, content: (@Composable ColumnScope.() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = joinedShape(first, last), color = fieldColor(), modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).heightIn(min = 60.dp).padding(start = 16.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(icon, null, Modifier.size(22.dp), tint = if (on == true) cs.primary else cs.onSurfaceVariant)
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) Color.Unspecified else cs.onSurfaceVariant)
                    if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                Spacer(Modifier.width(12.dp))
                if (on != null) Switch(on, { onClick() }, enabled = enabled)
                else {
                    val turn by androidx.compose.animation.core.animateFloatAsState(if (open) 180f else 0f, motionSpatial(), label = "turn")
                    Icon(Icons.Rounded.ExpandMore, null, Modifier.graphicsLayer { rotationZ = turn }, tint = cs.onSurfaceVariant)
                }
            }
            if (content != null) Unfold(open) {
                Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 2.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
            }
        }
    }
}

/** A row of a joined list that does something or leads on. While it can't ([enabled] off), [hint] says what it needs. */
@Composable
fun JoinedAction(icon: ImageVector, title: String, hint: String?, first: Boolean, last: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onClick, enabled = enabled, shape = joinedShape(first, last), color = fieldColor(), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.heightIn(min = 60.dp).padding(start = 16.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(22.dp), tint = if (enabled) cs.primary else cs.onSurface.copy(alpha = 0.38f))
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, color = if (enabled) cs.onSurface else cs.onSurface.copy(alpha = 0.5f))
                if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            if (enabled) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = cs.onSurfaceVariant)
        }
    }
}

/** A row of a joined list that's ticked or not. [icon]: what stands at its start. */
@Composable
fun JoinedTick(
    title: String, hint: String?, on: Boolean, first: Boolean, last: Boolean, enabled: Boolean = true, icon: (@Composable () -> Unit)? = null, onChange: (Boolean) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = joinedShape(first, last), color = fieldColor(), modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().toggleable(on, enabled = enabled, role = Role.Checkbox, onValueChange = onChange).heightIn(min = 60.dp)
                .padding(start = 12.dp, end = 14.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) { icon(); Spacer(Modifier.width(14.dp)) }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, color = if (enabled) cs.onSurface else cs.onSurfaceVariant)
                if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            }
            Spacer(Modifier.width(12.dp))
            Checkbox(on, onCheckedChange = null, enabled = enabled)
        }
    }
}

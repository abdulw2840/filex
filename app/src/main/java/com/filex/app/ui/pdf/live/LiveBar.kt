package com.filex.app.ui.pdf.live

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Deselect
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import com.filex.app.ui.common.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.ui.theme.motionEffects
import com.filex.app.ui.theme.motionFastEffects
import com.filex.app.ui.theme.motionFastSpatial

/**
 * The one line at the top. It says where one is, and has only what's needed there: the whole document, a tool or a thing
 * that's worked on, all pages, or reading. [onBack] does the same as the phone's own way back.
 */
@Composable
internal fun LiveBar(s: LiveSession, r: LiveReading, onBack: () -> Unit, onSave: () -> Unit) {
    val n = s.doc.pages.size
    val chosen = s.chosen.size
    val editing = s.view == LiveView.EDIT
    val working = editing && s.focused
    val title = when {
        s.view == LiveView.PAGES -> if (chosen > 0) "$chosen of $n chosen" else "Pages"
        working -> s.tool?.title ?: s.selection?.let(::nameOf) ?: "Text"
        else -> s.name
    }
    val under = when {
        s.view == LiveView.PAGES -> "Hold a page to move it"
        working -> "Page ${s.index + 1} of $n"
        s.changed -> "Not saved"
        else -> "$n page${if (n == 1) "" else "s"}"
    }
    TopAppBar(
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
        title = {
            val fade = motionFastEffects<Float>()
            Column(horizontalAlignment = com.filex.app.ui.common.barSide()) {
                AnimatedContent(title, transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) }, label = "title") { Text(it, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = com.filex.app.ui.common.barTitle()) }
                Text(under, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        actions = {
            Now(working && s.removable) { IconButton(onClick = { s.removeFromAll() }) { Icon(Icons.Rounded.DeleteOutline, "Remove from all pages", tint = MaterialTheme.colorScheme.error) } }
            // Both together, so "Undo" stays under the finger. A crop has no steps of its own.
            Now(s.view != LiveView.READ && s.tool != LiveTool.CROP && (s.canUndo || s.canRedo)) {
                Row {
                    IconButton(onClick = { s.undo() }, enabled = s.canUndo) { Icon(Icons.AutoMirrored.Rounded.Undo, "Undo") }
                    IconButton(onClick = { s.redo() }, enabled = s.canRedo) { Icon(Icons.AutoMirrored.Rounded.Redo, "Redo") }
                }
            }
            Now(s.view == LiveView.PAGES) {
                val all = chosen == n
                IconButton(onClick = { s.choose(if (all) emptySet() else s.doc.pages.map { it.id }.toSet()) }) { Icon(if (all) Icons.Rounded.Deselect else Icons.Rounded.SelectAll, if (all) "Choose none" else "Choose all pages") }
            }
            Now(s.view == LiveView.READ) { IconButton(onClick = { r.finding = !r.finding; if (!r.finding) r.query = "" }) { Icon(Icons.Rounded.Search, "Find in document") } }
            Now(!working && s.view != LiveView.PAGES) {
                Row {
                    IconButton(onClick = { s.see(if (editing) LiveView.READ else LiveView.EDIT) }) { if (editing) Icon(Icons.AutoMirrored.Rounded.MenuBook, "Read") else Icon(Icons.Rounded.Edit, "Edit") }
                    SaveButton(s.changed, onSave)
                }
            }
        },
    )
}

/** Stands out once there's something to save. */
@Composable
private fun SaveButton(changed: Boolean, onSave: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val back by animateColorAsState(if (changed) cs.primary else cs.secondaryContainer, motionEffects(), label = "back")
    val ink by animateColorAsState(if (changed) cs.onPrimary else cs.onSecondaryContainer, motionEffects(), label = "ink")
    Button(onSave, Modifier.padding(start = 4.dp, end = 8.dp), colors = ButtonDefaults.buttonColors(containerColor = back, contentColor = ink), contentPadding = PaddingValues(horizontal = 16.dp)) { Text("Save", maxLines = 1, softWrap = false) }
}

/** Slides in when it's needed and out again. */
@Composable
private fun RowScope.Now(needed: Boolean, content: @Composable () -> Unit) =
    AnimatedVisibility(needed, enter = expandHorizontally(motionFastSpatial()) + fadeIn(motionFastEffects()), exit = shrinkHorizontally(motionFastSpatial()) + fadeOut(motionFastEffects())) { content() }

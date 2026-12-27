package com.filex.app.ui.common

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import java.io.File

/** "Show in folder": closes the viewer and highlights the file in the browser. Null where unavailable. */
val LocalLocate = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** True for real files the browser can show (not temporary copies made for viewing). */
@Composable
fun rememberLocatable(path: String?): Boolean {
    val cache = LocalContext.current.cacheDir.path
    return remember(path) { path != null && !path.startsWith(cache) && !path.contains("!/") && File(path).exists() }
}

/** Top-bar action shown by every viewer. */
@Composable
fun LocateButton(path: String?, tint: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified) {
    val locate = LocalLocate.current ?: return
    if (path == null || !rememberLocatable(path)) return
    IconButton(onClick = { locate(path) }) {
        if (tint == androidx.compose.ui.graphics.Color.Unspecified) Icon(Icons.Rounded.FolderOpen, "Show in folder")
        else Icon(Icons.Rounded.FolderOpen, "Show in folder", tint = tint)
    }
}

/** Opens a file in the matching tool: pictures/videos/audio → Media tools, PDFs → PDF tools. */
val LocalOpenInTool = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** Reads the QR code in a picture and opens it in the QR studio. */
val LocalReadQr = staticCompositionLocalOf<((String) -> Unit)?> { null }

/** Top-bar button "Edit in Media tools" for viewers and players. */
@Composable
fun MediaToolButton(path: String?, tint: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified) {
    val open = LocalOpenInTool.current ?: return
    if (path.isNullOrEmpty()) return
    IconButton(onClick = { open(path) }) {
        if (tint == androidx.compose.ui.graphics.Color.Unspecified) Icon(androidx.compose.material.icons.Icons.Rounded.AutoFixHigh, "Edit in Media tools")
        else Icon(androidx.compose.material.icons.Icons.Rounded.AutoFixHigh, "Edit in Media tools", tint = tint)
    }
}

/** One entry of a top-bar overflow menu. */
data class MoreItem(val label: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val onClick: () -> Unit)

/**
 * The "More" (⋮) button for viewer top bars, so the file name keeps its room. Adds
 * "Show in folder" first when the file can be located.
 */
@Composable
fun MoreMenu(path: String?, items: List<MoreItem>) {
    val locate = LocalLocate.current
    val locatable = rememberLocatable(path)
    var open by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val all = buildList {
        if (locate != null && locatable && path != null) add(MoreItem("Show in folder", Icons.Rounded.FolderOpen) { locate(path) })
        addAll(items)
    }
    if (all.isEmpty()) return
    androidx.compose.foundation.layout.Box {
        IconButton(onClick = { open = true }) { Icon(androidx.compose.material.icons.Icons.Rounded.MoreVert, "More") }
        androidx.compose.material3.DropdownMenu(open, { open = false }) {
            all.forEach { m ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { androidx.compose.material3.Text(m.label) },
                    leadingIcon = { Icon(m.icon, null) },
                    onClick = { open = false; m.onClick() },
                )
            }
        }
    }
}

/**
 * "Saved …" message with a Show button that jumps to [target] in the browser (the file is highlighted).
 * Without a target or a way to show it, it is a plain message.
 */
suspend fun androidx.compose.material3.SnackbarHostState.showSaved(message: String, target: String?, show: ((String) -> Unit)?) {
    val can = target != null && show != null
    val r = showSnackbar(message, actionLabel = if (can) "Show" else null, duration = androidx.compose.material3.SnackbarDuration.Long)
    if (r == androidx.compose.material3.SnackbarResult.ActionPerformed && can) show!!(target!!)
}

package com.filex.app.ui.common

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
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

package com.filex.app.ui.viewer

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.PathUtils
import com.filex.app.util.Intents
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import java.io.File

/** Pinch/double-tap zoom (Telephoto), swipe between the images of the folder. Tap toggles the toolbar. */
@Composable
fun ImageViewerScreen(paths: List<String>, startIndex: Int, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    com.filex.app.ui.common.OnBlack()
    val context = LocalContext.current
    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, (paths.size - 1).coerceAtLeast(0))) { paths.size }
    var chrome by remember { mutableStateOf(true) }
    // Outside the fading toolbar, so the dialog doesn't vanish (or fade) with it.
    var info by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        HorizontalPager(state = pager, beyondViewportPageCount = 1, modifier = Modifier.fillMaxSize()) { page ->
            val path = paths[page]
            // An SVG is drawn at its own declared size unless told otherwise: a crafted one could ask for a huge
            // bitmap. Cap it (Coil's SVG decoder renders to the request size).
            val model: Any = remember(path) {
                if (com.filex.app.ui.common.isSvg(path)) coil3.request.ImageRequest.Builder(context).data(File(path)).size(4096).build() else File(path)
            }
            ZoomableAsyncImage(
                model = model,
                contentDescription = PathUtils.name(paths[page]),
                modifier = Modifier.fillMaxSize(),
                onClick = { chrome = !chrome },
            )
        }
        AnimatedVisibility(chrome, enter = fadeIn(com.filex.app.ui.theme.motionEffects()), exit = fadeOut(com.filex.app.ui.theme.motionEffects()), modifier = Modifier.align(Alignment.TopCenter)) {
            val current = paths.getOrNull(pager.currentPage) ?: ""
            Row(
                // Clear of the status bar, display cutout and side navigation bar (landscape).
                Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Black.copy(alpha = 0.45f), Color.Transparent)))
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).padding(bottom = 28.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(PathUtils.name(current), color = Color.White, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, style = MaterialTheme.typography.titleSmall)
                    if (paths.size > 1) Text("${pager.currentPage + 1} / ${paths.size}", color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.labelSmall)
                }
                IconButton(onClick = { info = true }) { Icon(Icons.Rounded.Info, "Details", tint = Color.White) }
                IconButton(onClick = { if (current.isNotEmpty()) Intents.share(context, listOf(current)) }) { Icon(Icons.Rounded.Share, "Share", tint = Color.White) }
                val openInTool = com.filex.app.ui.common.LocalOpenInTool.current
                val readQr = com.filex.app.ui.common.LocalReadQr.current
                androidx.compose.runtime.CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides Color.White) {
                    com.filex.app.ui.common.MoreMenu(current, listOfNotNull(
                        openInTool?.takeIf { current.isNotEmpty() }?.let { o -> com.filex.app.ui.common.MoreItem("Edit in Media tools", Icons.Rounded.AutoFixHigh) { o(current) } },
                        readQr?.takeIf { current.isNotEmpty() && !com.filex.app.ui.common.isSvg(current) }?.let { r -> com.filex.app.ui.common.MoreItem("Read QR code", Icons.Rounded.QrCodeScanner) { r(current) } },
                        com.filex.app.ui.common.MoreItem("Open with", Icons.AutoMirrored.Rounded.OpenInNew) { if (current.isNotEmpty()) Intents.open(context, current, forceChooser = true) },
                    ))
                }
            }
        }
        paths.getOrNull(pager.currentPage)?.takeIf { info && it.isNotEmpty() }?.let { com.filex.app.ui.common.MediaInfoDialog(it) { info = false } }
    }
}

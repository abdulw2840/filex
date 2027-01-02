package com.filex.app.ui.browser

import kotlinx.coroutines.currentCoroutineContext
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.runtime.getValue
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Article
import androidx.compose.material.icons.automirrored.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.FileKind
import com.filex.app.core.fs.FileTypes
import com.filex.app.ui.apps.AppIcons
import com.filex.app.util.Format
import java.io.File

@Composable
fun FileRow(
    item: FileItem,
    selected: Boolean,
    compact: Boolean,
    thumbnails: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    /** Flashes the row (after "Show in folder"). */
    highlighted: Boolean = false,
    /** Shown instead of the date (subfolder search: where the item is). */
    location: String? = null,
    /** Letters of the name that matched the search, highlighted. */
    matched: IntArray? = null,
    /** The date with the time of day: [timeFits]. */
    time: Boolean = true,
) {
    val cs = MaterialTheme.colorScheme
    // Three soft pulses, then it settles back.
    val pulse = androidx.compose.runtime.remember { androidx.compose.animation.core.Animatable(0f) }
    val motion = com.filex.app.ui.theme.LocalMotion.current
    androidx.compose.runtime.LaunchedEffect(highlighted, motion) {
        // Without animations (filex's own setting or Android's) it's lit steadily: a pulse of no length would flicker.
        val still = !motion || currentCoroutineContext()[androidx.compose.ui.MotionDurationScale]?.scaleFactor == 0f
        if (still) pulse.snapTo(if (highlighted) 0.8f else 0f)
        else if (highlighted) {
            // Pulses for as long as it's highlighted (5 s), then fades out.
            while (true) {
                pulse.animateTo(1f, androidx.compose.animation.core.tween(450))
                pulse.animateTo(0.35f, androidx.compose.animation.core.tween(450))
            }
        } else if (pulse.value != 0f) pulse.animateTo(0f, androidx.compose.animation.core.tween(600))
    }
    val base by androidx.compose.animation.animateColorAsState(if (selected) cs.secondaryContainer else Color.Transparent, com.filex.app.ui.theme.motionFastEffects(), label = "sel")
    val flash = cs.tertiaryContainer
    Row(
        Modifier
            .fillMaxWidth()
            .then(if (compact) Modifier else Modifier.padding(horizontal = 4.dp, vertical = 1.dp).clip(MaterialTheme.shapes.medium))
            .drawBehind { drawRect(androidx.compose.ui.graphics.lerp(base, flash, pulse.value)) }
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = if (compact) 6.dp else 10.dp, vertical = if (compact) 5.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box {
            FileIcon(item, if (compact) 34.dp else 42.dp, thumbnails)
            if (selected) {
                Icon(
                    Icons.Rounded.CheckCircle, null,
                    tint = cs.primary,
                    modifier = Modifier.align(Alignment.BottomEnd).size(16.dp).background(cs.surface, RoundedCornerShape(50)),
                )
            }
        }
        Spacer(Modifier.width(if (compact) 8.dp else 12.dp))
        Column(Modifier.weight(1f)) {
            val hl = cs.primary
            val name = if (matched == null || matched.isEmpty()) androidx.compose.ui.text.AnnotatedString(item.name)
            else androidx.compose.runtime.remember(item.name, matched, hl) { highlighted(item.name, matched, hl) }
            Text(
                name,
                style = if (compact) MaterialTheme.typography.bodyMedium.copy(fontSize = 13.sp, lineHeight = 17.sp) else MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.MiddleEllipsis,
                color = if (item.isHidden) cs.onSurfaceVariant else cs.onSurface,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                val meta = smallPrint(compact)
                val date = androidx.compose.runtime.remember(item.lastModified, time) { if (time) Format.date(item.lastModified) else Format.day(item.lastModified) }
                // A saved server in the list: its address instead of a date.
                val address = if (com.filex.app.core.fs.RemotePaths.isServerRoot(item.path))
                    com.filex.app.core.fs.RemotePaths.split(item.path)?.first?.let { com.filex.app.core.fs.RemotePaths.urls[it] } else null
                if (address != null) Text(address, style = meta, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp))
                else if (location != null) Text(location, style = meta, color = cs.primary, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp))
                // The date gives way with very big fonts; the size on the right always stays whole.
                else Text(date, style = meta, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp))
                val right = when {
                    item.isDirectory && item.childCount >= 0 -> if (item.childCount == 1) "1 item" else "${item.childCount} items"
                    item.isDirectory -> ""
                    else -> androidx.compose.runtime.remember(item.size) { Format.size(item.size) }
                }
                Text(right, style = meta, color = cs.onSurfaceVariant, maxLines = 1)
            }
        }
    }
}

@Composable
private fun smallPrint(compact: Boolean) =
    if (compact) MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 13.sp) else MaterialTheme.typography.labelSmall

/** Whether date, time and the longest size there is fit next to each other in rows [width] wide. The same for a whole list, so its rows stay alike. */
@Composable
internal fun timeFits(width: Dp, compact: Boolean): Boolean {
    val measure = androidx.compose.ui.text.rememberTextMeasurer()
    val style = smallPrint(compact)
    val density = androidx.compose.ui.platform.LocalDensity.current
    return androidx.compose.runtime.remember(width, style, density) {
        fun wide(text: String) = measure.measure(text, style, maxLines = 1).size.width
        // 2028-10-28, 22:58. Beside the text: the icon, the space next to it, the row's own edges, and the gap between the two.
        val date = Format.date(java.util.GregorianCalendar(2028, 9, 28, 22, 58).timeInMillis)
        val rest = with(density) { (if (compact) 34.dp + 8.dp + 12.dp else 42.dp + 12.dp + 28.dp).toPx() + 8.dp.toPx() }
        wide(date) + wide("1000.88 MB") + rest <= with(density) { width.toPx() }
    }
}

/** [name] with the letters at [at] (ascending) in [color] and bold; runs of neighbours share one style. */
internal fun highlighted(name: String, at: IntArray, color: Color): androidx.compose.ui.text.AnnotatedString =
    androidx.compose.ui.text.buildAnnotatedString {
        append(name)
        val style = androidx.compose.ui.text.SpanStyle(color = color, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        var i = 0
        while (i < at.size) {
            var j = i
            while (j + 1 < at.size && at[j + 1] == at[j] + 1) j++
            val from = at[i]
            val to = at[j] + 1
            if (from >= 0 && to <= name.length) addStyle(style, from, to)
            i = j + 1
        }
    }

private fun iconFor(kind: FileKind): ImageVector = when (kind) {
    FileKind.FOLDER -> Icons.Rounded.Folder
    FileKind.IMAGE -> Icons.Rounded.Image
    FileKind.VIDEO -> Icons.Rounded.Movie
    FileKind.AUDIO -> Icons.Rounded.MusicNote
    FileKind.APK -> Icons.Rounded.Android
    FileKind.ARCHIVE -> Icons.Rounded.FolderZip
    FileKind.PDF -> Icons.Rounded.PictureAsPdf
    FileKind.DOCUMENT -> Icons.Rounded.Description
    FileKind.TEXT -> Icons.AutoMirrored.Rounded.Article
    FileKind.CODE -> Icons.Rounded.Code
    FileKind.OTHER -> Icons.AutoMirrored.Rounded.InsertDriveFile
}

@Composable
fun FileIcon(item: FileItem, size: Dp, thumbnails: Boolean) {
    // Files on a server get no previews: each one would download the whole file while scrolling.
    val thumbs = thumbnails && !com.filex.app.core.fs.RemotePaths.isInside(item.path)
    val server = com.filex.app.core.fs.RemotePaths.isServerRoot(item.path)
    val cs = MaterialTheme.colorScheme
    val kind = androidx.compose.runtime.remember(item.path, item.isDirectory) { FileTypes.kindOf(item) }
    val (bg, fg) = when (kind) {
        FileKind.FOLDER -> cs.primaryContainer to cs.onPrimaryContainer
        FileKind.IMAGE, FileKind.VIDEO, FileKind.AUDIO -> cs.tertiaryContainer to cs.onTertiaryContainer
        FileKind.APK, FileKind.ARCHIVE -> cs.secondaryContainer to cs.onSecondaryContainer
        else -> cs.surfaceContainerHighest to cs.onSurfaceVariant
    }
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(bg),
        contentAlignment = Alignment.Center,
    ) {
        Icon(if (server) androidx.compose.material.icons.Icons.Rounded.Dns else iconFor(kind), null, tint = fg, modifier = Modifier.size(size * 0.55f))
        if (thumbs && kind == FileKind.APK && !item.path.contains('!')) {
            AppIcons.forApk(item.path, item.lastModified)?.let {
                androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize().background(cs.surfaceContainerLowest))
            }
        }
        // SVG drawings are never rendered just for a thumbnail (a crafted one can hang or exhaust memory while scrolling).
        val svg = kind == FileKind.IMAGE && com.filex.app.ui.common.isSvg(item.name)
        val zipPicture = kind == FileKind.IMAGE && !svg && item.path.contains('!') && item.size in 1..(12L * 1024 * 1024) && com.filex.app.ui.common.isZipEntry(item.path)
        if (thumbs && !svg && (((kind == FileKind.IMAGE || kind == FileKind.VIDEO) && !item.path.contains('!')) || zipPicture)) {
            val ctx = LocalContext.current
            // Built once per file (and rebuilt when the file changes, so edited pictures refresh).
            val request = androidx.compose.runtime.remember(item.path, item.lastModified, item.size) {
                // Files only root / Shizuku can read (Android/data, /data…) get previews through them, like MT Manager.
                // A video's preview is kept once it's made; see there.
                val model: Any = if (zipPicture || kind == FileKind.VIDEO || com.filex.app.ui.common.needsHelper(item.path)) com.filex.app.ui.common.FsImage(item.path, item.lastModified, item.size) else File(item.path)
                ImageRequest.Builder(ctx).data(model).size(160)
                    .memoryCacheKey("thumb:${item.path}:${item.lastModified}:${item.size}").build()
            }
            AsyncImage(
                model = request,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        if (item.isSymlink) {
            Icon(Icons.Rounded.Link, null, tint = fg, modifier = Modifier.align(Alignment.BottomStart).size(size * 0.35f))
        }
    }
}

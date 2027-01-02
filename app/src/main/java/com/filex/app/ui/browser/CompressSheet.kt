package com.filex.app.ui.browser

import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.archive.ArchiveFormat
import com.filex.app.core.archive.ZipEncryption
import com.filex.app.core.archive.ZipLevel
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.PathUtils
import com.filex.app.ui.common.FolderPickerDialog
import com.filex.app.ui.common.FxLabel
import com.filex.app.ui.common.FxSwitchRow
import com.filex.app.ui.common.OptionGrid
import com.filex.app.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.ContentCut
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Tune
import com.filex.app.ui.common.ChipRow
import com.filex.app.ui.common.FxField
import com.filex.app.ui.common.JoinedRow
import com.filex.app.ui.common.SheetActions
import com.filex.app.ui.common.TaskSheet

private enum class SplitUnit(val label: String, val bytes: Long) {
    KB("KB", 1024L), MB("MB", 1024L * 1024), GB("GB", 1024L * 1024 * 1024)
}

private const val MAX_PARTS = 999L
private const val MIN_PART = 1024L * 1024

/** The highest slider value for a format, or null when it has no slider. */
private fun sliderMax(f: ArchiveFormat): Int? = when (f) {
    ArchiveFormat.SEVEN_Z, ArchiveFormat.TAR_GZ, ArchiveFormat.TAR_BZ2 -> 9
    ArchiveFormat.TAR_XZ, ArchiveFormat.TAR_LZMA -> 6
    else -> null
}

/** ZIP only knows these presets; map the others to the nearest one. */
private fun zipPreset(p: ZipLevel): ZipLevel = when (p) {
    ZipLevel.FASTEST -> ZipLevel.FAST
    ZipLevel.SMALLEST -> ZipLevel.MAXIMUM
    else -> p
}


private val FORMATS = listOf(
    Triple(ArchiveFormat.ZIP, "ZIP", "Opens everywhere. Optional password"),
    Triple(ArchiveFormat.SEVEN_Z, "7z", "Smallest files. Strong password lock"),
    Triple(ArchiveFormat.TAR_GZ, "TAR.GZ", "Common on Linux; fast"),
    Triple(ArchiveFormat.TAR_XZ, "TAR.XZ", "Small, slower"),
    Triple(ArchiveFormat.TAR_BZ2, "TAR.BZ2", "Small, slow"),
    Triple(ArchiveFormat.TAR_LZMA, "TAR.LZMA", "Small, slower"),
    Triple(ArchiveFormat.TAR_LZ4, "TAR.LZ4", "Very fast, light compression"),
    Triple(ArchiveFormat.TAR, "TAR", "Only bundles, no shrinking"),
)

/** A compact drop-down: small caption, current value, menu of choices with hints. */
@Composable
private fun <T> Pick(caption: String, value: String, options: List<Triple<T, String, String>>, modifier: Modifier = Modifier, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme
    Box(modifier) {
        Surface(onClick = { open = true }, shape = RoundedCornerShape(16.dp), color = cs.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 14.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(caption, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    Text(value, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Icon(Icons.Rounded.ExpandMore, null)
            }
        }
        DropdownMenu(open, { open = false }) {
            options.forEach { (v, label, hint) ->
                DropdownMenuItem(
                    text = { Column { Text(label); if (hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant) } },
                    onClick = { open = false; onPick(v) },
                )
            }
        }
    }
}

/**
 * Compress: name, format and compression on top, each with a line that explains the choice; below them one list with the
 * rest (password, parts, fine settings, extras, destination), where a switch opens what belongs to it.
 */
@Composable
fun CompressSheet(
    items: List<FileItem>,
    otherPane: String?,
    binOn: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (CompressOptions) -> Unit,
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("zip", android.content.Context.MODE_PRIVATE) }
    val graph = (ctx.applicationContext as com.filex.app.FilexApp).graph
    val cs = MaterialTheme.colorScheme

    val baseDefault = items.singleOrNull()?.let { if (it.isDirectory) it.name else it.name.substringBeforeLast('.').ifEmpty { it.name } }
        ?: (PathUtils.parent(items.firstOrNull()?.path ?: "") ?: "")
            // At the top of a storage the folder is named "0" or "1A2B-3C4D": not a useful archive name.
            .takeUnless { it == com.filex.app.core.fs.StorageRoots.internal }
            ?.let { com.filex.app.core.fs.StorageRoots.friendlyName(it) }?.takeIf { it.isNotBlank() && it != "/" }?.replace('/', '_') ?: "archive"
    val savedPreset = remember { ZipLevel.fromSaved(prefs.getString("level", null)) }

    var base by remember { mutableStateOf(baseDefault) }
    var format by remember { mutableStateOf(runCatching { ArchiveFormat.valueOf(prefs.getString("format", "ZIP")!!) }.getOrDefault(ArchiveFormat.ZIP)) }
    var preset by remember { mutableStateOf(savedPreset) }
    var levelValue by remember { mutableStateOf(prefs.getInt("levelValue", savedPreset.value).coerceIn(0, 9)) }
    var zipEnc by remember { mutableStateOf(runCatching { ZipEncryption.valueOf(prefs.getString("zipEnc", "AES_256")!!) }.getOrDefault(ZipEncryption.AES_256)) }
    var solid by remember { mutableStateOf(prefs.getBoolean("solid", true)) }
    var autoThreads by remember { mutableStateOf(true) }
    var threadsText by remember { mutableStateOf("4") }
    var headerEnc by remember { mutableStateOf(false) }
    var usePassword by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var split by remember { mutableStateOf(false) }
    var splitText by remember { mutableStateOf(prefs.getString("splitValue", "2") ?: "2") }
    var splitUnit by remember { mutableStateOf(runCatching { SplitUnit.valueOf(prefs.getString("splitUnit", "GB")!!) }.getOrDefault(SplitUnit.GB)) }
    var each by remember { mutableStateOf(false) }
    var deleteAfter by remember { mutableStateOf(false) }
    // With two panes the archive goes to the other pane by default.
    var toOther by remember { mutableStateOf(otherPane != null) }
    var outputDir by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var fine by remember { mutableStateOf(false) }

    val maxLevel = sliderMax(format)
    val levelMatters = format != ArchiveFormat.TAR && format != ArchiveFormat.TAR_LZ4
    val lv = if (maxLevel != null) levelValue.coerceAtMost(maxLevel) else levelValue
    val isZip = format == ArchiveFormat.ZIP
    val is7z = format == ArchiveFormat.SEVEN_Z
    val effPreset = if (isZip) zipPreset(preset) else preset
    val presets = if (isZip) listOf(ZipLevel.STORE, ZipLevel.FAST, ZipLevel.BALANCED, ZipLevel.MAXIMUM)
    else listOf(ZipLevel.STORE, ZipLevel.FAST, ZipLevel.BALANCED, ZipLevel.MAXIMUM, ZipLevel.SMALLEST)
    fun pickPreset(p: ZipLevel) {
        preset = p
        levelValue = if (maxLevel != null) p.value.coerceAtMost(maxLevel) else p.value
    }

    // How much there is to pack, and how much of it is already compressed (photos, videos, music...).
    val measured by produceState<Pair<Long, Long>?>(null, items) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                var all = 0L; var packed = 0L
                for (it in items) {
                    if (it.isDirectory) {
                        // A folder on a server isn't measured (that means listing all of it): "0 B" would be wrong.
                        if (com.filex.app.core.fs.RemotePaths.isInside(it.path)) return@runCatching null
                        for (f in com.filex.app.util.FileTrees.walk(File(it.path))) if (f.isFile) {
                            val n = f.length(); all += n
                            if (ZipLevel.isPrecompressed(f.name)) packed += n
                        }
                    } else {
                        val n = it.size.coerceAtLeast(0); all += n
                        if (ZipLevel.isPrecompressed(it.name)) packed += n
                    }
                }
                all to packed
            }.getOrNull()
        }
    }
    val totalNow = measured?.first
    val mostlyPacked = measured?.let { (all, packed) -> all > 0 && packed * 100 / all >= 60 } == true
    val permanent by produceState(if (!binOn) items.size else 0, items, binOn) {
        value = if (!binOn) items.size else withContext(Dispatchers.IO) { items.count { !graph.recycleBin.canBin(it.path) } }
    }

    val separate = each && items.size > 1
    val fileName = "$base.${format.ext}"
    val nameError = if (separate) null else if (base.isBlank()) "Enter a name" else PathUtils.validateName(fileName)
    val protect = usePassword && format.password
    val header = protect && is7z && headerEnc
    val passwordError = when {
        !protect -> null
        password.isEmpty() -> "Enter a password"
        password != again -> "The two passwords differ"
        else -> null
    }
    val partBytes = if (split) (splitText.toLongOrNull() ?: 0L) * splitUnit.bytes else 0L
    val parts = totalNow?.takeIf { split && partBytes >= MIN_PART && it > 0 }?.let { (it + partBytes - 1) / partBytes }
    val splitError = when {
        !split -> null
        partBytes < MIN_PART -> "Part size must be at least 1 MB"
        parts != null && parts > MAX_PARTS -> "Too many parts ($parts): use a bigger part size"
        else -> null
    }
    val threadsValue = threadsText.toIntOrNull()
    val threadsError = if (is7z && !autoThreads && (threadsValue == null || threadsValue !in 1..16)) "Use a number from 1 to 16" else null
    val problem = nameError ?: passwordError ?: splitError ?: threadsError

    val targetDir = outputDir ?: (if (toOther) otherPane else null) ?: PathUtils.parent(items.firstOrNull()?.path ?: "")
    val free: Long? = remember(targetDir) { targetDir?.let { d -> File(d).takeIf { it.exists() }?.usableSpace } }
    val lowSpace = totalNow != null && free != null && totalNow > 0 && free < totalNow

    if (picking) FolderPickerDialog(
        graph.fs, outputDir ?: PathUtils.parent(items.firstOrNull()?.path ?: "") ?: "/",
        onDismiss = { picking = false }, memoryKey = "compress",
    ) { picked -> outputDir = picked; toOther = false; picking = false }

    // ---- what the list holds (its first and last row are the round ones)
    val here = PathUtils.parent(items.firstOrNull()?.path ?: "").orEmpty()
    val whereLabel = when {
        outputDir != null -> "Folder · " + com.filex.app.core.fs.StorageRoots.friendlyName(outputDir!!)
        toOther && otherPane != null -> "Other pane · " + com.filex.app.core.fs.StorageRoots.friendlyName(otherPane)
        else -> "Same folder · " + com.filex.app.core.fs.StorageRoots.friendlyName(here)
    }
    val hasFine = levelMatters && (maxLevel != null || is7z)
    val size = when {
        totalNow == null -> if (items.any { com.filex.app.core.fs.RemotePaths.isInside(it.path) }) "On a server" else "Measuring…"
        totalNow == 0L -> "Looks empty"
        else -> "${Format.size(totalNow)} to pack"
    }

    TaskSheet(if (items.size == 1) "Compress “${items[0].name}”" else "Compress ${Format.count(items.size, "item")}", size, onDismiss) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (!separate) FxField(base, "Name", { base = it }, suffix = ".${format.ext}", error = nameError != null, hint = nameError)
            else Text("Each item gets its own archive, named after it.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)

            Choice("Format", FORMATS.first { it.first == format }.third) {
                ChipRow(FORMATS.map { it.first to it.second }, format) { f ->
                    format = f
                    if (f == ArchiveFormat.ZIP) preset = zipPreset(preset)
                    if (sliderMax(f) != null) levelValue = levelValue.coerceAtMost(sliderMax(f)!!)
                }
            }
            if (levelMatters) Choice(
                "Compression",
                if (mostlyPacked && effPreset != ZipLevel.STORE) "Most of these files (photos, videos, music) are already compressed, so the archive will be about the same size. That's normal."
                else effPreset.hint,
            ) { ChipRow(presets.map { it to if (it == ZipLevel.STORE) "Store" else it.label }, effPreset) { pickPreset(it) } }

            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                if (format.password) JoinedRow(
                    Icons.Rounded.Lock, "Password", if (is7z) "AES-256: needed to open it" else "Needed to open the archive", true, false, on = usePassword,
                    onClick = { usePassword = !usePassword },
                ) {
                    val shown = if (showPassword) VisualTransformation.None else PasswordVisualTransformation()
                    FxField(
                        password, "Password", { password = it }, keyboard = KeyboardType.Password, hidden = shown,
                        hint = "Short: 8 or more characters are safer".takeIf { password.isNotEmpty() && password.length < 8 },
                        trailing = {
                            IconButton(onClick = { showPassword = !showPassword }) {
                                Icon(if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (showPassword) "Hide password" else "Show password")
                            }
                        },
                    )
                    FxField(
                        again, "Repeat the password", { again = it }, keyboard = KeyboardType.Password, hidden = shown, error = again.isNotEmpty() && password != again,
                        hint = "The two passwords differ".takeIf { again.isNotEmpty() && password != again },
                    )
                    if (isZip) Pick("Lock type", zipEnc.label, ZipEncryption.entries.map { Triple(it, it.label, it.hint) }) { zipEnc = it }
                    if (is7z) FxSwitchRow("Hide file names too", "Without the password even the list of files stays hidden", headerEnc) { headerEnc = it }
                    FxLabel("A forgotten password can't be recovered.")
                }
                JoinedRow(
                    Icons.Rounded.ContentCut, "Split into parts", if (format.ext.startsWith("tar")) "Cut into parts after packing" else "For FAT32 drives, email or chat limits",
                    first = !format.password, last = false, on = split, onClick = { split = !split },
                ) {
                    FxField(splitText, "Size of a part", { splitText = it.filter(Char::isDigit).take(7) }, error = splitError != null, keyboard = KeyboardType.Number)
                    OptionGrid(SplitUnit.entries.map { it to it.label }, splitUnit, columns = 3) { splitUnit = it }
                    if (splitError != null) Text(splitError, style = MaterialTheme.typography.labelMedium, color = cs.error)
                    else if (parts != null) FxLabel(if (parts == 1L) "About 1 part" else "About $parts parts")
                }
                if (items.size > 1) JoinedRow(
                    Icons.Rounded.Inventory2, "A separate archive for each", "${items.size} archives instead of one", false, false, on = each, open = false, onClick = { each = !each },
                )
                JoinedRow(
                    Icons.Rounded.DeleteOutline, "Delete the originals afterwards",
                    when {
                        permanent == 0 -> "They go to the recycle bin, only if compressing worked"
                        permanent >= items.size -> "Deleted for good, only if compressing worked"
                        else -> "$permanent of ${items.size} can't go to the recycle bin and are deleted for good; only if compressing worked"
                    },
                    false, false, on = deleteAfter, open = false, onClick = { deleteAfter = !deleteAfter },
                )
                if (hasFine) JoinedRow(Icons.Rounded.Tune, "Fine settings", if (maxLevel != null) "Level $lv" else null, false, false, open = fine, onClick = { fine = !fine }) {
                    if (maxLevel != null) {
                        Text("Level $lv: ${ZipLevel.fromValue(lv).hint}", style = MaterialTheme.typography.bodyMedium)
                        Slider(
                            value = lv.toFloat(),
                            onValueChange = { levelValue = it.roundToInt().coerceIn(0, maxLevel); preset = ZipLevel.fromValue(levelValue) },
                            valueRange = 0f..maxLevel.toFloat(), steps = maxLevel - 1,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        )
                    }
                    if (is7z) {
                        FxSwitchRow("Solid archive", "Smaller; one damaged byte can affect more files", solid) { solid = it }
                        FxSwitchRow("Threads: automatic", "Uses what the phone can spare", autoThreads) { autoThreads = it }
                        if (!autoThreads) FxField(
                            threadsText, "Threads (1 to 16)", { threadsText = it.filter(Char::isDigit).take(2) }, error = threadsError != null, hint = threadsError, keyboard = KeyboardType.Number,
                        )
                    }
                }
                Box {
                    var menu by remember { mutableStateOf(false) }
                    JoinedRow(Icons.Rounded.Folder, "Save to", whereLabel, false, true, open = menu, onClick = { menu = true })
                    DropdownMenu(menu, { menu = false }) {
                        @Composable fun place(label: String, hint: String, onPick: () -> Unit) = DropdownMenuItem(
                            text = { Column { Text(label); if (hint.isNotEmpty()) Text(hint, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant) } },
                            onClick = { menu = false; onPick() },
                        )
                        place("Same folder", com.filex.app.core.fs.StorageRoots.friendlyName(here)) { outputDir = null; toOther = false }
                        if (otherPane != null) place("Other pane", com.filex.app.core.fs.StorageRoots.shown(otherPane)) { outputDir = null; toOther = true }
                        place("Choose a folder…", "") { picking = true }
                    }
                }
            }
            if (lowSpace && totalNow != null && free != null) Surface(shape = RoundedCornerShape(16.dp), color = cs.errorContainer, contentColor = cs.onErrorContainer) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.Top) {
                    Icon(Icons.Rounded.WarningAmber, null)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "Free space (${Format.size(free)}) is less than the size of the files (${Format.size(totalNow)}). Compressing may fail.",
                        style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        problem?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = cs.error, modifier = Modifier.padding(top = 10.dp)) }
        SheetActions("Compress", problem == null, onDismiss) {
            prefs.edit().putString("level", effPreset.name).putString("format", format.name).putInt("levelValue", lv)
                .putString("zipEnc", zipEnc.name).putBoolean("solid", solid)
                .putString("splitValue", splitText).putString("splitUnit", splitUnit.name).apply()
            onConfirm(
                CompressOptions(
                    name = fileName, format = format, level = if (levelMatters) effPreset else ZipLevel.STORE,
                    password = password.takeIf { protect },
                    splitBytes = partBytes, eachSeparately = separate, deleteAfter = deleteAfter,
                    toOtherPane = toOther && outputDir == null,
                    levelValue = if (levelMatters) lv else 0, zipEncryption = zipEnc, headerEncryption = header,
                    solid = solid, threads = if (is7z && !autoThreads) (threadsValue ?: 0) else 0, outputDir = outputDir,
                ),
            )
        }
    }
}

/** A choice with its name above and, below, what the picked one means. */
@Composable
private fun Choice(title: String, hint: String, content: @Composable () -> Unit) {
    Column(Modifier.padding(top = 8.dp)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        content()
        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

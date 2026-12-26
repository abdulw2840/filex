package com.filex.app.ui.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import com.filex.app.ui.common.ActionTiles
import com.filex.app.ui.common.BalancedGrid
import com.filex.app.ui.common.FolderPickerDialog
import com.filex.app.ui.common.FxCard
import com.filex.app.ui.common.FxLabel
import com.filex.app.ui.common.FxSwitchRow
import com.filex.app.ui.common.GridAction
import com.filex.app.ui.common.HeroCard
import com.filex.app.ui.common.OptionGrid
import com.filex.app.ui.common.TileOption
import com.filex.app.ui.common.TileTone
import com.filex.app.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.roundToInt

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

/** A folded section: one line (title + short summary) that opens to show its settings. */
@Composable
private fun Fold(title: String, summary: String, open: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(18.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable(onClick = onToggle).heightIn(min = 48.dp).padding(horizontal = 14.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(summary, style = MaterialTheme.typography.labelMedium, color = cs.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp).padding(end = 4.dp))
                Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
            }
            AnimatedVisibility(open) {
                Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
            }
        }
    }
}

/**
 * Compress pop-up: name + format + compression level on top; everything else (password, parts, fine
 * settings, extras, destination) is folded away until it is needed.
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
            .takeUnless { it == com.filex.app.core.fs.StorageRoots.internal || it.matches(Regex("/storage/[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}/?")) }
            ?.let { PathUtils.name(it) }?.takeIf { it.isNotBlank() && it != "/" } ?: "archive"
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
    var openFold by remember { mutableStateOf<String?>(null) }
    fun fold(k: String) { openFold = if (openFold == k) null else k }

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

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(28.dp), color = cs.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(0.94f).heightIn(max = 640.dp),
        ) {
            Column(Modifier.padding(top = 20.dp)) {
                Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Inventory2, null, tint = cs.primary)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (items.size == 1) "Compress “${items[0].name}”" else "Compress ${items.size} items", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                        Text(totalNow?.let { "${Format.size(it)} to pack" } ?: if (items.any { com.filex.app.core.fs.RemotePaths.isInside(it.path) }) "On a server" else "Measuring…", style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
                    }
                }
                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!separate) OutlinedTextField(
                        value = base, onValueChange = { base = it }, singleLine = true, label = { Text("Name") },
                        suffix = { Text(".${format.ext}", color = cs.primary) },
                        isError = nameError != null, supportingText = nameError?.let { { Text(it) } },
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    ) else Text("Each item gets its own archive, named after it.", style = MaterialTheme.typography.bodySmall)

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pick("Format", FORMATS.first { it.first == format }.second, FORMATS, Modifier.weight(1f)) { f ->
                            format = f
                            if (f == ArchiveFormat.ZIP) preset = zipPreset(preset)
                            if (sliderMax(f) != null) levelValue = levelValue.coerceAtMost(sliderMax(f)!!)
                        }
                        if (levelMatters) Pick(
                            "Compression", if (effPreset == ZipLevel.STORE) "Store" else effPreset.label,
                            presets.map { Triple(it, if (it == ZipLevel.STORE) "Store" else it.label, it.hint) }, Modifier.weight(1f),
                        ) { pickPreset(it) }
                    }
                    Text(
                        if (mostlyPacked && levelMatters && effPreset != ZipLevel.STORE)
                            "Most of these files (photos, videos, music) are already compressed, so the archive will be about the same size. That's normal."
                        else FORMATS.first { it.first == format }.third + if (levelMatters) ". " + effPreset.hint else "",
                        style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    )

                    if (format.password) Fold("Password", if (protect) "On" else "Off", openFold == "pw", { fold("pw") }) {
                        FxSwitchRow("Protect with a password", if (is7z) "AES-256: needed to open it" else "Needed to open the archive", usePassword) { usePassword = it }
                        if (usePassword) {
                            val shown = if (showPassword) VisualTransformation.None else PasswordVisualTransformation()
                            OutlinedTextField(
                                value = password, onValueChange = { password = it }, singleLine = true, label = { Text("Password") },
                                visualTransformation = shown, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = MaterialTheme.shapes.large,
                                trailingIcon = {
                                    IconButton(onClick = { showPassword = !showPassword }) {
                                        Icon(if (showPassword) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (showPassword) "Hide password" else "Show password")
                                    }
                                },
                                supportingText = { Text(if (password.isNotEmpty() && password.length < 8) "Short: 8 or more characters are safer" else "") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            OutlinedTextField(
                                value = again, onValueChange = { again = it }, singleLine = true, label = { Text("Repeat the password") },
                                visualTransformation = shown, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), shape = MaterialTheme.shapes.large,
                                isError = again.isNotEmpty() && password != again,
                                supportingText = { if (again.isNotEmpty() && password != again) Text("The two passwords differ") },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            if (isZip) Pick("Lock type", zipEnc.label, ZipEncryption.entries.map { Triple(it, it.label, it.hint) }) { zipEnc = it }
                            if (is7z) FxSwitchRow("Hide file names too", "Without the password even the list of files stays hidden", headerEnc) { headerEnc = it }
                            FxLabel("A forgotten password can't be recovered.")
                        }
                    }

                    Fold("Split into parts", if (split) "${splitText} ${splitUnit.label}" else "Off", openFold == "split", { fold("split") }) {
                        FxSwitchRow("Cut into parts", if (format.ext.startsWith("tar")) "Cut into parts after packing" else "For FAT32 drives, email or chat limits", split) { split = it }
                        if (split) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                                OutlinedTextField(
                                    splitText, { splitText = it.filter(Char::isDigit).take(7) }, singleLine = true, label = { Text("Part size") },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    isError = splitError != null, shape = MaterialTheme.shapes.large, modifier = Modifier.weight(1f),
                                )
                                Pick("Unit", splitUnit.label, SplitUnit.entries.map { Triple(it, it.label, "") }, Modifier.weight(1f).padding(top = 6.dp)) { splitUnit = it }
                            }
                            if (splitError != null) Text(splitError, style = MaterialTheme.typography.labelMedium, color = cs.error)
                            else if (parts != null) FxLabel(if (parts == 1L) "About 1 part" else "About $parts parts")
                        }
                    }

                    if (levelMatters && (maxLevel != null || is7z)) Fold("Fine settings", if (maxLevel != null) "Level $lv" else "", openFold == "adv", { fold("adv") }) {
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
                            if (!autoThreads) OutlinedTextField(
                                threadsText, { threadsText = it.filter(Char::isDigit).take(2) }, singleLine = true, label = { Text("Threads (1 to 16)") },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                isError = threadsError != null, supportingText = threadsError?.let { { Text(it) } },
                                shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }

                    val extras = listOfNotNull(
                        if (each && items.size > 1) "Separate" else null, if (deleteAfter) "Delete originals" else null,
                    ).joinToString(", ").ifEmpty { "Default" }
                    Fold("More", extras, openFold == "more", { fold("more") }) {
                        if (items.size > 1) FxSwitchRow("A separate archive for each item", "${items.size} archives instead of one", each) { each = it }
                        FxSwitchRow(
                            "Delete the originals afterwards",
                            when {
                                permanent == 0 -> "They go to the recycle bin, only if compressing worked"
                                permanent >= items.size -> "Deleted for good, only if compressing worked"
                                else -> "$permanent of ${items.size} can't go to the recycle bin and are deleted for good; only if compressing worked"
                            },
                            deleteAfter,
                        ) { deleteAfter = it }
                    }

                    val here = PathUtils.parent(items.firstOrNull()?.path ?: "").orEmpty()
                    val whereLabel = when {
                        outputDir != null -> "Folder · " + com.filex.app.core.fs.StorageRoots.friendlyName(outputDir!!)
                        toOther && otherPane != null -> "Other pane · " + com.filex.app.core.fs.StorageRoots.friendlyName(otherPane)
                        else -> "Same folder · " + com.filex.app.core.fs.StorageRoots.friendlyName(here)
                    }
                    Pick(
                        "Save to", whereLabel,
                        listOfNotNull(
                            Triple(0, "Same folder", com.filex.app.core.fs.StorageRoots.friendlyName(here)),
                            if (otherPane != null) Triple(1, "Other pane", otherPane) else null,
                            Triple(2, "Choose a folder…", ""),
                        ),
                    ) { w ->
                        when (w) {
                            0 -> { outputDir = null; toOther = false }
                            1 -> { outputDir = null; toOther = true }
                            else -> picking = true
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
                problem?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = cs.error, modifier = Modifier.padding(horizontal = 20.dp)) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Spacer(Modifier.width(4.dp))
                    Button(
                        enabled = problem == null,
                        onClick = {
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
                        },
                    ) { Text("Compress") }
                }
            }
        }
    }
}

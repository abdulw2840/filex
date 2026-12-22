package com.filex.app.ui.browser

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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

private enum class ArchiveKind { ZIP, SEVEN_Z, TAR }

private enum class SplitUnit(val label: String, val bytes: Long) {
    KB("KB", 1024L), MB("MB", 1024L * 1024), GB("GB", 1024L * 1024 * 1024)
}

private val TAR_VARIANTS = listOf(
    ArchiveFormat.TAR to "TAR",
    ArchiveFormat.TAR_GZ to "GZ",
    ArchiveFormat.TAR_BZ2 to "BZ2",
    ArchiveFormat.TAR_XZ to "XZ",
    ArchiveFormat.TAR_LZMA to "LZMA",
    ArchiveFormat.TAR_LZ4 to "LZ4",
)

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

/**
 * New archive screen: a summary card, the type as tiles, then one card per choice (compression, password,
 * parts, extras, destination) and a single big Compress button.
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
        ?: PathUtils.name(PathUtils.parent(items.firstOrNull()?.path ?: "") ?: "archive").takeIf { it.isNotBlank() && it != "/" } ?: "archive"
    val savedFormat = remember { runCatching { ArchiveFormat.valueOf(prefs.getString("format", "ZIP")!!) }.getOrDefault(ArchiveFormat.ZIP) }
    val savedPreset = remember { ZipLevel.fromSaved(prefs.getString("level", null)) }

    var base by remember { mutableStateOf(baseDefault) }
    var kind by remember {
        mutableStateOf(
            when (savedFormat) {
                ArchiveFormat.ZIP -> ArchiveKind.ZIP
                ArchiveFormat.SEVEN_Z -> ArchiveKind.SEVEN_Z
                else -> ArchiveKind.TAR
            },
        )
    }
    var tarVariant by remember { mutableStateOf(if (savedFormat.ext.startsWith("tar")) savedFormat else ArchiveFormat.TAR_GZ) }
    var preset by remember { mutableStateOf(savedPreset) }
    var levelValue by remember { mutableStateOf(prefs.getInt("levelValue", savedPreset.value).coerceIn(0, 9)) }
    var zipEnc by remember { mutableStateOf(runCatching { ZipEncryption.valueOf(prefs.getString("zipEnc", "AES_256")!!) }.getOrDefault(ZipEncryption.AES_256)) }
    var solid by remember { mutableStateOf(prefs.getBoolean("solid", true)) }
    var autoThreads by remember { mutableStateOf(true) }
    var threadsText by remember { mutableStateOf("4") }
    var headerEnc by remember { mutableStateOf(false) }
    var advanced by remember { mutableStateOf(false) }
    var usePassword by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var split by remember { mutableStateOf(false) }
    var splitText by remember { mutableStateOf(prefs.getString("splitValue", "2") ?: "2") }
    var splitUnit by remember { mutableStateOf(runCatching { SplitUnit.valueOf(prefs.getString("splitUnit", "GB")!!) }.getOrDefault(SplitUnit.GB)) }
    var each by remember { mutableStateOf(false) }
    var deleteAfter by remember { mutableStateOf(false) }
    var toOther by remember { mutableStateOf(false) }
    var outputDir by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }

    val format = when (kind) {
        ArchiveKind.ZIP -> ArchiveFormat.ZIP
        ArchiveKind.SEVEN_Z -> ArchiveFormat.SEVEN_Z
        ArchiveKind.TAR -> tarVariant
    }
    val maxLevel = sliderMax(format)
    val levelMatters = format != ArchiveFormat.TAR && format != ArchiveFormat.TAR_LZ4
    val lv = if (maxLevel != null) levelValue.coerceAtMost(maxLevel) else levelValue
    val isZip = kind == ArchiveKind.ZIP
    val is7z = kind == ArchiveKind.SEVEN_Z
    val effPreset = if (isZip) zipPreset(preset) else preset
    val presets = if (isZip) listOf(ZipLevel.STORE, ZipLevel.FAST, ZipLevel.BALANCED, ZipLevel.MAXIMUM)
    else listOf(ZipLevel.STORE, ZipLevel.FAST, ZipLevel.BALANCED, ZipLevel.MAXIMUM, ZipLevel.SMALLEST)
    fun pickPreset(p: ZipLevel) {
        preset = p
        levelValue = if (maxLevel != null) p.value.coerceAtMost(maxLevel) else p.value
    }

    // How much there is to pack (folders are measured in the background).
    val total by produceState<Long?>(null, items) {
        value = withContext(Dispatchers.IO) {
            runCatching { items.sumOf { if (it.isDirectory) com.filex.app.util.FileTrees.size(File(it.path)) else it.size.coerceAtLeast(0) } }.getOrNull()
        }
    }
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
    val totalNow = total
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

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = cs.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HeroCard(
                    Icons.Rounded.Inventory2,
                    if (items.size == 1) "Compress “${items[0].name}”" else "Compress ${items.size} items",
                    totalNow?.let { "${Format.size(it)} to pack" } ?: "Measuring…",
                    tone = TileTone.PRIMARY,
                ) {
                    if (!separate) OutlinedTextField(
                        value = base, onValueChange = { base = it }, singleLine = true, label = { Text("Archive name") },
                        suffix = { Text(".${format.ext}", color = cs.primary) },
                        isError = nameError != null, supportingText = nameError?.let { { Text(it) } },
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    ) else Text("Each item gets its own archive, named after it.", style = MaterialTheme.typography.bodySmall)
                }

                FxCard("Type") {
                    ActionTiles(
                        listOf(
                            TileOption(ArchiveKind.ZIP, Icons.Rounded.FolderZip, "ZIP", "Opens everywhere"),
                            TileOption(ArchiveKind.SEVEN_Z, Icons.Rounded.Compress, "7z", "Smallest, strong lock"),
                            TileOption(ArchiveKind.TAR, Icons.Rounded.Inventory2, "TAR", "Bundle, many compressions"),
                        ),
                        kind, columns = 3,
                    ) { picked ->
                        kind = picked
                        if (picked == ArchiveKind.ZIP) preset = zipPreset(preset)
                    }
                    if (kind == ArchiveKind.TAR) {
                        FxLabel("Compression for the TAR bundle")
                        OptionGrid(TAR_VARIANTS, tarVariant, columns = 3) { tarVariant = it }
                    }
                }

                if (levelMatters) FxCard("Compression") {
                    OptionGrid(presets.map { it to if (it == ZipLevel.STORE) "Store" else it.label }, effPreset, columns = if (presets.size == 4) 2 else 3) { pickPreset(it) }
                    FxLabel(effPreset.hint)
                }

                if (levelMatters) FxCard {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).clickable { advanced = !advanced },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Settings, null, tint = cs.primary)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Advanced options", style = MaterialTheme.typography.titleSmall, color = cs.primary)
                            if (!advanced) FxLabel(
                                when {
                                    isZip -> "Method and lock type"
                                    is7z -> "Level, solid, threads, hidden names"
                                    else -> "Fine level"
                                },
                            )
                        }
                        Icon(if (advanced) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, if (advanced) "Hide" else "Show")
                    }
                    AnimatedVisibility(advanced) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (isZip) {
                                FxLabel("Method")
                                OptionGrid(listOf(true to "Store", false to "Deflate"), effPreset == ZipLevel.STORE, columns = 2) { store ->
                                    if (store) pickPreset(ZipLevel.STORE)
                                    else if (preset == ZipLevel.STORE) pickPreset(ZipLevel.BALANCED)
                                }
                                FxLabel(if (effPreset == ZipLevel.STORE) "Files are only bundled, not shrunk" else "Files are shrunk; pick how hard above")
                            }
                            if (maxLevel != null) {
                                Text("Level $lv: ${ZipLevel.fromValue(lv).hint}", style = MaterialTheme.typography.bodyMedium)
                                Slider(
                                    value = lv.toFloat(),
                                    onValueChange = { levelValue = it.roundToInt().coerceIn(0, maxLevel); preset = ZipLevel.fromValue(levelValue) },
                                    valueRange = 0f..maxLevel.toFloat(), steps = maxLevel - 1,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                                )
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    FxLabel("0 (fastest)")
                                    FxLabel("$maxLevel (smallest)")
                                }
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
                                FxSwitchRow(
                                    "Hide file names too",
                                    if (protect) "Without the password even the list of files stays hidden" else "Turn on the password lock first",
                                    headerEnc, enabled = protect,
                                ) { headerEnc = it }
                            }
                            if (isZip && protect) {
                                FxLabel("Lock type")
                                OptionGrid(ZipEncryption.entries.map { it to it.label }, zipEnc, columns = 3) { zipEnc = it }
                                FxLabel(zipEnc.hint)
                            }
                        }
                    }
                }

                if (format.password) FxCard("Password") {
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
                        FxLabel("A forgotten password can't be recovered.")
                    }
                } else FxCard("Password") { FxLabel("Passwords aren't available for TAR archives. Use ZIP or 7z.") }

                FxCard("Split into parts") {
                    FxSwitchRow(
                        "Cut into parts",
                        if (kind == ArchiveKind.TAR) "Cut into parts after packing" else "Parts are made while packing. Good for FAT32 drives, email or chat limits",
                        split,
                    ) { split = it }
                    if (split) {
                        val mb = SplitUnit.MB.bytes
                        val gb = SplitUnit.GB.bytes
                        val presetsBytes = listOf(100 * mb to "100 MB", 500 * mb to "500 MB", gb to "1 GB", 2 * gb to "2 GB", 4 * gb to "4 GB")
                        OptionGrid(presetsBytes, partBytes, columns = 3) { b ->
                            if (b >= gb) {
                                splitUnit = SplitUnit.GB
                                splitText = (b / gb).toString()
                            } else {
                                splitUnit = SplitUnit.MB
                                splitText = (b / mb).toString()
                            }
                        }
                        OutlinedTextField(
                            splitText, { splitText = it.filter(Char::isDigit).take(7) }, singleLine = true, label = { Text("Part size") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            isError = splitError != null, supportingText = splitError?.let { { Text(it) } },
                            shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                        )
                        OptionGrid(SplitUnit.entries.map { it to it.label }, splitUnit, columns = 3) { splitUnit = it }
                        if (parts != null && splitError == null) FxLabel(if (parts == 1L) "About 1 part" else "About $parts parts")
                    }
                }

                FxCard("Options") {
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
                    if (otherPane != null && outputDir == null) FxSwitchRow("Save in the other pane", PathUtils.name(otherPane).ifEmpty { otherPane }, toOther) { toOther = it }
                }

                FxCard("Save to") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Folder, null, tint = cs.primary)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            outputDir ?: "Same folder as the items", style = MaterialTheme.typography.bodyLarge,
                            maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        )
                    }
                    BalancedGrid(columns = 2) {
                        GridAction("Change", { picking = true }, icon = Icons.Rounded.Folder)
                        if (outputDir != null) GridAction("Reset", { outputDir = null })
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
            }

            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                problem?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = cs.error, modifier = Modifier.padding(bottom = 6.dp)) }
                Button(
                    enabled = problem == null,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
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
                ) {
                    Icon(Icons.Rounded.Compress, null)
                    Row(Modifier.padding(start = 8.dp)) {
                        Text(if (separate) "Compress ${items.size} items" else "Compress to $fileName", maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    }
                }
            }
        }
    }
}

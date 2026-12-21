package com.filex.app.ui.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.FolderZip
import androidx.compose.material.icons.rounded.Inventory2
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.archive.ArchiveFormat
import com.filex.app.core.archive.ZipLevel
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.PathUtils
import com.filex.app.ui.common.ActionTiles
import com.filex.app.ui.common.FxCard
import com.filex.app.ui.common.FxLabel
import com.filex.app.ui.common.FxSwitchRow
import com.filex.app.ui.common.HeroCard
import com.filex.app.ui.common.OptionGrid
import com.filex.app.ui.common.TileOption
import com.filex.app.ui.common.TileTone
import com.filex.app.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Compress screen: a summary card, the format as tiles, then one card per choice (level, password, parts, extras)
 * and a single big Compress button. Same [CompressOptions] as before, so the tested archive engine is untouched.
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
    var base by remember { mutableStateOf(baseDefault) }
    var format by remember { mutableStateOf(runCatching { ArchiveFormat.valueOf(prefs.getString("format", "ZIP")!!) }.getOrDefault(ArchiveFormat.ZIP)) }
    var savedLevel by remember { mutableStateOf(ZipLevel.fromSaved(prefs.getString("level", null))) }
    var usePassword by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var showPassword by remember { mutableStateOf(false) }
    var split by remember { mutableStateOf(false) }
    var splitMb by remember { mutableStateOf("2000") }
    var each by remember { mutableStateOf(false) }
    var deleteAfter by remember { mutableStateOf(false) }
    var toOther by remember { mutableStateOf(false) }

    // ZIP's "Smallest" is the same setting as "Maximum": it isn't offered there, so the screen never promises a difference.
    val levels = ZipLevel.entries.filter { !(format == ArchiveFormat.ZIP && it == ZipLevel.SMALLEST) }
    val level = if (savedLevel in levels) savedLevel else ZipLevel.MAXIMUM
    val levelMatters = format != ArchiveFormat.TAR && format != ArchiveFormat.TAR_LZ4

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
    val passwordError = when {
        !protect -> null
        password.isEmpty() -> "Enter a password"
        password != again -> "The two passwords differ"
        else -> null
    }
    val splitBytes = if (split) (splitMb.toLongOrNull() ?: 0L) * 1024 * 1024 else 0L
    val splitError = if (split && splitBytes < 1024 * 1024) "Part size must be at least 1 MB" else null
    val problem = nameError ?: passwordError ?: splitError

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = cs.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding()) {
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HeroCard(
                    Icons.Rounded.Inventory2,
                    if (items.size == 1) "Compress “${items[0].name}”" else "Compress ${items.size} items",
                    total?.takeIf { it > 0 }?.let { "${Format.size(it)} to pack" } ?: "Measuring…",
                    tone = TileTone.PRIMARY,
                ) {
                    if (!separate) OutlinedTextField(
                        value = base, onValueChange = { base = it }, singleLine = true, label = { Text("Archive name") },
                        suffix = { Text(".${format.ext}", color = cs.primary) },
                        isError = nameError != null, supportingText = nameError?.let { { Text(it) } },
                        shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                    ) else Text("Each item gets its own archive, named after it.", style = MaterialTheme.typography.bodySmall)
                }

                FxCard("Format") {
                    ActionTiles(
                        listOf(
                            TileOption(ArchiveFormat.ZIP, Icons.Rounded.FolderZip, "ZIP", "Opens everywhere; can have a password"),
                            TileOption(ArchiveFormat.SEVEN_Z, Icons.Rounded.Compress, "7z", "Usually the smallest"),
                            TileOption(ArchiveFormat.TAR_GZ, Icons.Rounded.Archive, "TAR.GZ", "Common on Linux and for backups"),
                            TileOption(ArchiveFormat.TAR_XZ, Icons.Rounded.Archive, "TAR.XZ", "Small, slower"),
                            TileOption(ArchiveFormat.TAR_BZ2, Icons.Rounded.Archive, "TAR.BZ2", "Small, older format"),
                            TileOption(ArchiveFormat.TAR_LZ4, Icons.Rounded.Speed, "TAR.LZ4", "Very fast, light compression"),
                            TileOption(ArchiveFormat.TAR, Icons.Rounded.Inventory2, "TAR", "Bundles only, keeps permissions"),
                        ),
                        format,
                    ) { format = it }
                }

                if (levelMatters) FxCard("Compression") {
                    OptionGrid(levels.map { it to if (it == ZipLevel.STORE) "None" else it.label }, level, columns = 3) { savedLevel = it }
                    FxLabel(level.hint)
                }

                if (format.password) FxCard("Password") {
                    FxSwitchRow("Protect with a password", "AES-256: needed to open it", usePassword) { usePassword = it }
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
                        FxLabel("There is no way to recover a forgotten password.")
                    }
                } else FxCard("Password") { FxLabel("Only ZIP archives can have a password.") }

                FxCard("Split into parts") {
                    FxSwitchRow("Cut it into parts", "For FAT32 drives, email or Telegram's 2 GB limit", split) { split = it }
                    if (split) {
                        OptionGrid(listOf("100" to "100 MB", "500" to "500 MB", "1000" to "1 GB", "2000" to "2 GB", "4000" to "4 GB"), splitMb, columns = 3) { splitMb = it }
                        OutlinedTextField(
                            splitMb, { splitMb = it.filter(Char::isDigit).take(7) }, singleLine = true, label = { Text("Part size") },
                            suffix = { Text("MB") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            isError = splitError != null, supportingText = splitError?.let { { Text(it) } },
                            shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth(),
                        )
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
                    if (otherPane != null) FxSwitchRow("Save in the other pane", PathUtils.name(otherPane).ifEmpty { otherPane }, toOther) { toOther = it }
                }
            }

            Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                problem?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = cs.error, modifier = Modifier.padding(bottom = 6.dp)) }
                Button(
                    enabled = problem == null,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    onClick = {
                        prefs.edit().putString("level", level.name).putString("format", format.name).apply()
                        onConfirm(CompressOptions(fileName, format, level, password.takeIf { protect }, splitBytes, separate, deleteAfter, toOther))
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

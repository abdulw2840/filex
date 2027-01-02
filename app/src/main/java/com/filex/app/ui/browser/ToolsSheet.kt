package com.filex.app.ui.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddToHomeScreen
import androidx.compose.material.icons.rounded.CallMerge
import androidx.compose.material.icons.rounded.CallSplit
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.ListAlt
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LockOpen
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.FileItem
import com.filex.app.ui.common.FxField
import com.filex.app.ui.common.FxLabel
import com.filex.app.ui.common.JoinedAction
import com.filex.app.ui.common.OptionGrid
import com.filex.app.ui.common.SecretField
import com.filex.app.ui.common.SheetActions
import com.filex.app.ui.common.TaskSheet
import com.filex.app.ui.common.scrolls
import com.filex.app.util.Format

private enum class Step { SPLIT, ENCRYPT, DECRYPT, LINK }

private class FileTool(val icon: ImageVector, val title: String, val can: Boolean, val does: String, val needs: String, val run: () -> Unit)

private const val MB = 1024L * 1024

/** More to do with what's selected. What doesn't suit it stays in the list and says what it needs. */
@Composable
fun ToolsSheet(items: List<FileItem>, vm: BrowserViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var step by remember(items) { mutableStateOf<Step?>(null) }
    val first = items.firstOrNull() ?: return
    val one = items.size == 1
    val files = items.none { it.isDirectory }
    val paths = items.map { it.path }
    fun go(run: () -> Unit): () -> Unit = { onDismiss(); run() }
    val tools = listOf(
        FileTool(
            Icons.Rounded.CallSplit, "Split file", one && files && first.size > MB, "Cut it into numbered parts",
            if (one && files) "Needs a file larger than 1 MB" else "Needs one file",
        ) { step = Step.SPLIT },
        FileTool(Icons.Rounded.CallMerge, "Merge files", files && !one, "Join parts back together in name order", "Needs two or more files", go { vm.mergeFiles(paths) }),
        FileTool(Icons.Rounded.Lock, "Encrypt", files, "Make a copy that opens only with a password", "Needs files, not folders") { step = Step.ENCRYPT },
        FileTool(Icons.Rounded.LockOpen, "Decrypt", files && items.all { it.name.endsWith(".enc") }, "Open what filex encrypted", "Needs .enc files made by filex") { step = Step.DECRYPT },
        FileTool(Icons.Rounded.SwapHoriz, "Swap names", items.size == 2, "Each of the two gets the other's name", "Needs exactly two items", go { vm.swapNames(paths[0], paths[1]) }),
        FileTool(Icons.Rounded.Link, "Create soft link", one, "A link that points to this item", "Needs one item") { step = Step.LINK },
        FileTool(Icons.Rounded.AddToHomeScreen, "Create shortcut", one, "Open it from the home screen", "Needs one item", go { vm.createShortcut(context, first.path) }),
        FileTool(Icons.Rounded.ListAlt, "Export file list", true, "Names, sizes and dates as a text file", "", go { vm.exportFileList(paths) }),
    )
    TaskSheet(
        when (step) { Step.SPLIT -> "Split file"; Step.ENCRYPT -> "Encrypt"; Step.DECRYPT -> "Decrypt"; else -> "Tools" },
        if (one) listOfNotNull(first.name, if (first.isDirectory) null else Format.size(first.size)).joinToString(" · ") else Format.count(items.size, "item"), onDismiss,
    ) {
        when (step) {
            Step.SPLIT -> SplitPart(first, { step = null }) { bytes -> onDismiss(); vm.splitFile(first.path, bytes) }
            Step.ENCRYPT, Step.DECRYPT -> PasswordPart(step == Step.DECRYPT, items.size, { step = null }) { pw -> onDismiss(); vm.encryptFiles(paths, pw, step == Step.DECRYPT) }
            else -> Column(Modifier.weight(1f, fill = false).scrolls(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                tools.forEachIndexed { i, t -> JoinedAction(t.icon, t.title, if (t.can) t.does else t.needs, i == 0, i == tools.lastIndex, t.can, t.run) }
            }
        }
    }
    if (step == Step.LINK) NameDialog("Create soft link", first.name + " link", "Create", { step = null }) { name -> onDismiss(); vm.createSymlink(first.path, name) }
}

@Composable
private fun ColumnScope.SplitPart(item: FileItem, onBack: () -> Unit, onSplit: (Long) -> Unit) {
    // Only sizes that really cut this file.
    val presets = remember(item) {
        listOf("10 MB" to 10 * MB, "25 MB" to 25 * MB, "100 MB" to 100 * MB, "700 MB" to 700 * MB, "1 GB" to 1024 * MB, "4 GB" to 4095 * MB).filter { it.second < item.size }
    }
    var own by remember { mutableStateOf("") }
    var pick by remember { mutableStateOf(presets.firstOrNull()?.second) }
    // A typed size replaces the one picked: a "0" must not silently fall back to that.
    val bytes = if (own.isNotEmpty()) own.toLongOrNull()?.takeIf { it > 0 }?.times(MB) else pick
    val problem = when {
        own.isNotEmpty() && bytes == null -> "At least 1 MB"
        bytes != null && bytes >= item.size -> "Smaller than the file itself, which has ${Format.size(item.size)}"
        else -> null
    }
    Column(Modifier.weight(1f, fill = false).scrolls(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (presets.isNotEmpty()) {
            FxLabel("Size of a part")
            OptionGrid(presets.map { (label, b) -> b as Long? to label }, if (own.isEmpty()) pick else null, columns = 3) { pick = it; own = "" }
        }
        FxField(
            own, if (presets.isEmpty()) "Size of a part" else "Or your own size", { own = it.filter(Char::isDigit).take(7) }, suffix = "MB", hint = problem, error = problem != null,
            keyboard = KeyboardType.Number,
        )
        if (bytes != null && problem == null) {
            val n = (item.size + bytes - 1) / bytes
            Text("$n parts, ${item.name}.001 to .${n.toString().padStart(3, '0')}. The original stays.", style = MaterialTheme.typography.bodyMedium)
        }
    }
    SheetActions("Split", enabled = bytes != null && problem == null, onBack, cancel = "Back") { bytes?.let(onSplit) }
}

@Composable
private fun ColumnScope.PasswordPart(decrypt: Boolean, count: Int, onBack: () -> Unit, onGo: (String) -> Unit) {
    var pw by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val ok = pw.length >= 4 && (decrypt || pw == again)
    Column(Modifier.weight(1f, fill = false).scrolls(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            if (decrypt) "The password that was used to encrypt ${if (count == 1) "this file" else "these $count files"}."
            else "Makes a locked .enc copy of ${if (count == 1) "this file" else "each of the $count files"}. The original stays. Without the password nobody can open the copy, not even you.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Says why the button is still greyed out.
        SecretField(pw, "Password", { pw = it }, hint = "At least 4 characters".takeIf { pw.isNotEmpty() && pw.length < 4 }, action = if (decrypt) ImeAction.Done else ImeAction.Next)
        if (!decrypt) SecretField(
            again, "Repeat the password", { again = it }, hint = "The two passwords differ".takeIf { again.isNotEmpty() && again != pw }, error = again.isNotEmpty() && again != pw,
        )
    }
    SheetActions(if (decrypt) "Decrypt" else "Encrypt", enabled = ok, onBack, cancel = "Back") { onGo(pw) }
}

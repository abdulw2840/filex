package com.filex.app.ui.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.VerticalSplit
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.fs.FileItem
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.StorageRoots
import com.filex.app.ui.common.FolderPickerDialog
import com.filex.app.ui.common.JoinedRow
import com.filex.app.ui.common.Pick
import com.filex.app.ui.common.PickList
import com.filex.app.ui.common.SheetActions
import com.filex.app.ui.common.TaskSheet
import com.filex.app.util.Format

private enum class Where { HERE, OTHER, PICKED }

/** Extract: where to, and two things that can be switched. Above the buttons stands the folder it all ends up in. */
@Composable
fun ExtractSheet(
    item: FileItem, here: String, other: String?, onDismiss: () -> Unit,
    onExtract: (dest: String, intoFolder: Boolean, deleteAfter: Boolean) -> Unit,
) {
    val graph = (LocalContext.current.applicationContext as FilexApp).graph
    val second = other?.takeIf { it != here }
    // With two panes it goes to the other pane unless you choose otherwise.
    var where by remember { mutableStateOf(if (second != null) Where.OTHER else Where.HERE) }
    var picked by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var intoFolder by remember { mutableStateOf(true) }
    var deleteAfter by remember { mutableStateOf(false) }
    val base = archiveBaseName(item.name)
    val dest = when (where) {
        Where.HERE -> here
        Where.OTHER -> second ?: here
        Where.PICKED -> picked ?: here
    }

    if (picking) FolderPickerDialog(graph.fs, picked ?: here, { picking = false }, memoryKey = "extract-to") { p ->
        picked = p; where = Where.PICKED; picking = false
    }

    TaskSheet("Extract “${item.name}”", Format.size(item.size), onDismiss) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PickList(
                listOfNotNull(
                    Pick(Where.HERE, "This folder", StorageRoots.shown(here), Icons.Rounded.Folder),
                    second?.let { Pick(Where.OTHER, "Other pane", StorageRoots.shown(it), Icons.Rounded.VerticalSplit) },
                    Pick(Where.PICKED, "Another folder", picked?.let { StorageRoots.shown(it) } ?: "Choose where to extract", Icons.Rounded.FolderOpen),
                ),
                where, hintLines = 2,
            ) { if (it == Where.PICKED) picking = true else where = it }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                JoinedRow(
                    Icons.Rounded.CreateNewFolder, "In a folder of its own", "Named “$base”", first = true, last = false, on = intoFolder,
                    onClick = { intoFolder = !intoFolder },
                )
                JoinedRow(
                    Icons.Rounded.DeleteOutline, "Delete the archive afterwards", "Only if everything came out of it", first = false, last = true, on = deleteAfter,
                    onClick = { deleteAfter = !deleteAfter },
                )
            }
        }
        Text(
            "Goes to: " + StorageRoots.shown(if (intoFolder) PathUtils.join(dest, base) else dest),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, maxLines = 2, overflow = TextOverflow.MiddleEllipsis,
            modifier = Modifier.padding(top = 12.dp),
        )
        SheetActions("Extract", enabled = true, onDismiss) { onExtract(dest, intoFolder, deleteAfter) }
    }
}

package com.filex.app.ui.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SortByAlpha
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.filex.app.data.SortBy
import com.filex.app.data.SortOptions
import com.filex.app.ui.common.BalancedGrid
import com.filex.app.ui.common.JoinedChoice
import com.filex.app.ui.common.JoinedRow
import com.filex.app.ui.common.OptionButton
import com.filex.app.ui.common.SheetActions
import com.filex.app.ui.common.TaskSheet

/** What can be sorted by, with both ways round in words and the one that's usually wanted. */
private class Order(val by: SortBy, val label: String, val icon: ImageVector, val up: String, val down: String, val upFirst: Boolean)

private val ORDERS = listOf(
    Order(SortBy.NAME, "Name", Icons.Rounded.SortByAlpha, "A to Z", "Z to A", true),
    Order(SortBy.DATE, "Date", Icons.Rounded.Schedule, "Oldest first", "Newest first", false),
    Order(SortBy.SIZE, "Size", Icons.Rounded.DataUsage, "Smallest first", "Largest first", false),
    Order(SortBy.TYPE, "Type", Icons.Rounded.Category, "Photos first", "Photos last", true),
)

/** How files are sorted: by what, which way round, and whether folders stand above them. */
@Composable
fun SortSheet(current: SortOptions, onDismiss: () -> Unit, onApply: (SortOptions) -> Unit) {
    var o by remember { mutableStateOf(current) }
    val order = ORDERS.first { it.by == o.by }
    TaskSheet("Sort", "The same order in every folder", onDismiss) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            BalancedGrid {
                ORDERS.forEach { x ->
                    OptionButton(x.by == o.by, x.label, { if (x.by != o.by) o = o.copy(by = x.by, ascending = x.upFirst) }, icon = x.icon, showCheck = false)
                }
            }
            JoinedChoice(listOf(true to order.up, false to order.down), o.ascending) { o = o.copy(ascending = it) }
            JoinedRow(
                Icons.Rounded.Folder, "Folders first", "Folders stand above the files", first = true, last = true, on = o.foldersFirst,
                onClick = { o = o.copy(foldersFirst = !o.foldersFirst) },
            )
        }
        SheetActions("Sort", enabled = true, onDismiss) { onApply(o) }
    }
}

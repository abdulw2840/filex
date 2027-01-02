package com.filex.app.ui.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Spreadsheet-style grid shared by the CSV and Excel viewers: sticky header, row labels,
 * one horizontal scroll for all rows, lazy vertical list (fine with 100k+ rows), optional filter.
 */
@Composable
fun TableGrid(
    header: List<String>,
    rows: List<List<String>>,
    rowLabel: (Int) -> String,
    columns: Int,
    query: String,
    searching: Boolean,
    onQuery: (String) -> Unit,
    onClose: () -> Unit,
    summary: String,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val widths = remember(rows, header, columns, density.fontScale) {
        (0 until columns).map { c ->
            val chars = maxOf(header.getOrNull(c)?.length ?: 0, rows.asSequence().take(300).map { it.getOrNull(c)?.length ?: 0 }.maxOrNull() ?: 0)
            (chars * 8 * density.fontScale + 24).coerceIn(56f, 320f).dp
        }
    }
    // Filtering runs off the main thread after a short pause in typing; the previous result stays on screen meanwhile.
    val shown by produceState<List<Int>>(IdentityIndices(rows.size), rows, query) {
        if (query.isBlank()) { value = IdentityIndices(rows.size); return@produceState }
        delay(200)
        value = withContext(Dispatchers.Default) {
            rows.indices.filter { i -> ensureActive(); rows[i].any { it.contains(query, ignoreCase = true) } }
        }
    }
    val h = rememberScrollState()
    val labelChars = remember(rows) { if (rows.isEmpty()) 1 else maxOf(rowLabel(0).length, rowLabel(rows.lastIndex).length) }
    val numW = with(density) { 12.sp.toDp() } * (labelChars + 2)
    val cs = MaterialTheme.colorScheme
    BoxWithConstraints(modifier) {
    // Few, narrow columns share the page between them instead of leaving half of it empty; not too far apart, so a row can still be read across.
    val room = maxWidth - numW - 2.dp
    val sum = widths.fold(0.dp) { a, b -> a + b }
    val cols = if (sum > 0.dp && sum < room) (room / sum).coerceAtMost(2.4f).let { f -> widths.map { it * f } } else widths
    Column(Modifier.fillMaxSize()) {
        if (searching) com.filex.app.ui.common.FindBar(query, onQuery, "Filter rows", onClose)
        Text(
            summary + if (query.isNotBlank()) " · ${if (shown.size == 1) "1 match" else "${shown.size} matches"}" else "",
            style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
        )
        Row(Modifier.fillMaxWidth().background(cs.secondaryContainer)) {
            GridCell("#", numW, bold = true)
            Row(Modifier.horizontalScroll(h)) { (0 until columns).forEach { c -> GridCell(header.getOrElse(c) { "" }, cols[c], bold = true) } }
        }
        HorizontalDivider()
        LazyColumn(Modifier.fillMaxSize()) {
            itemsIndexed(shown, key = { _, i -> i }) { pos, i ->
                val r = rows.getOrNull(i) ?: return@itemsIndexed
                Row(Modifier.fillMaxWidth().background(if (pos % 2 == 1) cs.surfaceContainerLow else androidx.compose.ui.graphics.Color.Transparent)) {
                    GridCell(rowLabel(i), numW, dim = true)
                    Row(Modifier.horizontalScroll(h)) { (0 until columns).forEach { c -> GridCell(r.getOrElse(c) { "" }, cols[c]) } }
                }
            }
        }
    }
    }
}

/** 0 until size without building a 100k+ element list. */
private class IdentityIndices(override val size: Int) : AbstractList<Int>() {
    override fun get(index: Int): Int = index
}

@Composable
private fun GridCell(text: String, width: Dp, bold: Boolean = false, dim: Boolean = false) {
    Text(
        text, Modifier.width(width).padding(horizontal = 8.dp, vertical = 6.dp),
        maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 13.sp,
        fontWeight = if (bold) FontWeight.SemiBold else null,
        color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    )
}

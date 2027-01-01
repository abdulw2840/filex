package com.filex.app.ui.common

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.StorageRoot
import com.filex.app.core.fs.StorageRoots
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * For the file and folder choosers: the phone's storage and every connected card and USB drive, one tap away (only shown
 * when there's more than one). And Back goes up a folder there, as it does among the files; at the top it closes the chooser.
 */
@Composable
internal fun PickerPlaces(path: String, top: Boolean, onUp: () -> Unit, onGo: (String) -> Unit) {
    val ctx = LocalContext.current
    val roots by produceState(emptyList<StorageRoot>()) {
        while (true) { value = withContext(Dispatchers.IO) { StorageRoots.list(ctx) }; delay(3_000) }
    }
    val atTop = top || path == "/" || path == StorageRoots.internal || StorageRoots.driveOf(path)?.first == path
    BackHandler(enabled = !atTop, onBack = onUp)
    if (roots.size > 1) LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(roots, key = { it.path }) { r ->
            FilterChip(PathUtils.isSameOrInside(path, r.path), { onGo(r.path) }, label = { Text(r.label, maxLines = 1, overflow = TextOverflow.Ellipsis) })
        }
    }
}

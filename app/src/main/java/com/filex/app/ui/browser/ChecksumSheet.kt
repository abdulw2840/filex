package com.filex.app.ui.browser

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.util.Checksums
import com.filex.app.ui.common.CopyButton
import com.filex.app.ui.common.Fact
import com.filex.app.ui.common.FactList
import com.filex.app.ui.common.FilledField
import com.filex.app.ui.common.TaskSheet
import com.filex.app.util.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File

/** CRC32, MD5, SHA-1, SHA-256 and SHA-512 of a file; a checksum pasted here says whether the file is the one it was made from. */
@Composable
fun ChecksumSheet(path: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val file = remember(path) { File(path) }
    // Files filex can't read directly (on a server, root-only, inside an archive) are read through the file layer.
    val layer = remember { (ctx.applicationContext as FilexApp).graph.fs }
    val direct = { !path.contains("!/") && file.canRead() }
    var done by remember(path) { mutableLongStateOf(0L) }
    var results by remember(path) { mutableStateOf<Map<String, String>?>(null) }
    var error by remember(path) { mutableStateOf<String?>(null) }
    val fileSize by produceState(0L, path) {
        value = withContext(Dispatchers.IO) { runCatching { if (direct()) file.length() else layer.stat(path)?.size ?: 0L }.getOrDefault(0L) }
    }
    var compare by remember {
        // Pre-fill from the clipboard when it holds something that looks like a checksum.
        val clip = runCatching {
            (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.text?.toString()?.trim()
        }.getOrNull()
        mutableStateOf(clip?.takeIf { it.length in 8..128 && it.all { c -> c.isLetterOrDigit() } }.orEmpty())
    }
    LaunchedEffect(path) {
        results = null; error = null; done = 0L
        try {
            results = withContext(Dispatchers.IO) {
                runInterruptible {
                    // Closing the window stops the reading.
                    val stop = { Thread.currentThread().isInterrupted }
                    if (direct()) Checksums.compute(file, { done = it }, stop) else Checksums.compute(layer.openRead(path), { done = it }, stop)
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = e.message ?: "Couldn't read the file"
        }
    }
    val cs = MaterialTheme.colorScheme
    TaskSheet("Checksum", "${PathUtils.name(path)} · ${Format.size(fileSize)}", onDismiss) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            val r = results
            when {
                error != null -> Text(error!!, color = cs.error)
                r == null -> {
                    LinearWavyProgressIndicator(progress = { if (fileSize > 0) (done.toFloat() / fileSize).coerceIn(0f, 1f) else 0f }, modifier = Modifier.fillMaxWidth())
                    Text("Reading… ${Format.size(done)}", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                }
                else -> {
                    val matched = Checksums.match(r, compare)
                    FilledField(
                        compare, { compare = it.trim() }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Paste a checksum to compare") },
                        trailingIcon = if (compare.isNotEmpty()) ({ IconButton(onClick = { compare = "" }) { Icon(Icons.Rounded.Close, "Clear") } }) else null,
                        supportingText = if (compare.isBlank()) null else ({
                            Text(
                                if (matched != null) "Matches $matched. The file is intact." else "Doesn't match. The file differs or is damaged.",
                                color = if (matched != null) cs.primary else cs.error,
                            )
                        }),
                    )
                    SelectionContainer {
                        FactList(r.map { (algo, value) ->
                            Fact(algo, value, mark = if (algo == matched) "matches" else null, mono = true, lit = algo == matched, end = { CopyButton(algo, value) })
                        })
                    }
                }
            }
        }
    }
}

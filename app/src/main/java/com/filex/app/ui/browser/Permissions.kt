package com.filex.app.ui.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.filex.app.core.apps.RootShell
import com.filex.app.core.fs.FileItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Unix permissions: reads the mode with stat (follows links, like chmod; or root), changes it with chmod (or root chmod). */
object Perms {
    fun read(path: String): Int? =
        runCatching { android.system.Os.stat(path).st_mode and 0xFFF }.getOrNull()
            ?: runCatching {
                if (!RootShell.privileged()) null
                else RootShell.run("stat -L -c %a ${RootShell.q(path)}").out.firstOrNull()?.trim()?.toInt(8)
            }.getOrNull()

    /** Returns null on success, or a message. Shared storage (/sdcard) ignores permissions, so it is checked afterwards. */
    fun write(path: String, mode: Int): String? {
        val direct = runCatching { android.system.Os.chmod(path, mode) }.isSuccess
        if (!(direct && read(path) == mode)) {
            if (RootShell.privileged()) {
                val r = RootShell.run("chmod ${Integer.toOctalString(mode)} ${RootShell.q(path)}")
                if (!r.ok) return r.err.firstOrNull() ?: "chmod failed"
            } else if (!direct) return "Not allowed here. This needs root or Shizuku."
        }
        return if (read(path) == mode) null
        else "This storage doesn't keep permissions (internal storage and SD cards always use their own)."
    }

    fun text(mode: Int): String {
        val sb = StringBuilder()
        for (shift in intArrayOf(6, 3, 0)) {
            val b = (mode shr shift) and 7
            sb.append(if (b and 4 != 0) 'r' else '-').append(if (b and 2 != 0) 'w' else '-').append(if (b and 1 != 0) 'x' else '-')
        }
        return sb.toString() + "  (" + Integer.toOctalString(mode).padStart(3, '0') + ")"
    }
}

@Composable
fun PermissionsProp(item: FileItem) {
    var mode by remember { mutableStateOf<Int?>(null) }
    var editing by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(item.path) { mode = withContext(Dispatchers.IO) { Perms.read(item.path) } }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("Permissions", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            Text(mode?.let(Perms::text) ?: ((if (item.canRead) "r" else "-") + (if (item.canWrite) "w" else "-")) + if (item.isSymlink) "  symlink" else "",
                style = MaterialTheme.typography.bodyMedium, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
        }
        if (mode != null && !item.path.contains("!/")) TextButton(onClick = { editing = true }) { Text("Change") }
    }
    if (editing) mode?.let { m -> PermissionsDialog(item, m, { editing = false }) { mode = it; editing = false } }
}

@Composable
private fun PermissionsDialog(item: FileItem, start: Int, onDismiss: () -> Unit, onDone: (Int) -> Unit) {
    var mode by remember { mutableIntStateOf(start) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Permissions") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("", Modifier.weight(1f))
                    listOf("Read", "Write", "Run").forEach { Text(it, Modifier.width(56.dp), style = MaterialTheme.typography.labelMedium) }
                }
                listOf("Owner" to 6, "Group" to 3, "Others" to 0).forEach { (who, shift) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(who, Modifier.weight(1f))
                        intArrayOf(4, 2, 1).forEach { bit ->
                            val mask = bit shl shift
                            Row(Modifier.width(56.dp)) {
                                Checkbox(mode and mask != 0, { on -> mode = if (on) mode or mask else mode and mask.inv() })
                            }
                        }
                    }
                }
                Text(Perms.text(mode), fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && mode != start, onClick = {
                busy = true
                scope.launch {
                    val e = withContext(Dispatchers.IO) { Perms.write(item.path, mode) }
                    busy = false
                    if (e == null) onDone(mode) else error = e
                }
            }) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

package com.filex.app.ui.apps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.filex.app.core.apps.Ssaid
import com.filex.app.ui.common.BalancedGrid
import com.filex.app.ui.common.BusyIndicator
import com.filex.app.ui.common.GridAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Shows and changes one app's Android ID (root). Changes take effect after "Apply now" or a reboot. */
@Composable
fun SsaidDialog(pkg: String, label: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val uid = remember(pkg) { runCatching { ctx.packageManager.getApplicationInfo(pkg, 0).uid }.getOrNull() }
    var state by remember { mutableStateOf<Ssaid.State?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(true) }
    var reload by remember { mutableIntStateOf(0) }
    var edit by remember { mutableStateOf("") }
    var confirmApply by remember { mutableStateOf(false) }
    val cs = MaterialTheme.colorScheme

    LaunchedEffect(pkg, reload) {
        busy = true
        val r = withContext(Dispatchers.IO) {
            runCatching {
                if (uid == null) throw Ssaid.SsaidException("App not found")
                if (!Ssaid.supported()) throw Ssaid.SsaidException("Needs root (Magisk, KernelSU or APatch) and Android 8 or newer")
                Ssaid.read(ctx, uid)
            }
        }
        r.onSuccess { state = it; error = null; if (edit.isEmpty()) edit = it.pending ?: it.current ?: "" }.onFailure { error = it.message }
        busy = false
    }

    fun act(resetEdit: Boolean = false, block: () -> Unit) {
        scope.launch {
            busy = true
            val r = withContext(Dispatchers.IO) { runCatching(block) }
            r.onFailure { error = it.message; busy = false }.onSuccess { error = null; if (resetEdit) edit = ""; reload++ }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Android ID · $label", maxLines = 2) },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                val s = state
                if (busy && s == null) BusyIndicator(Modifier.fillMaxWidth())
                if (s != null) {
                    Text("Now: ${s.current ?: "not created yet (the app hasn't asked for it)"}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                    if (s.pending != null && s.pending != s.current) Text(
                        "Waiting to apply: ${s.pending}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = cs.primary,
                    )
                    if (s.stale) Text(
                        "Android changed its ID list after you saved (apps were installed or removed), so your change was not put in place: " +
                            "it would have undone those changes. Save it again.",
                        style = MaterialTheme.typography.bodySmall, color = cs.error,
                    )
                    if (s.original != null && s.original != s.current) Text(
                        "Original: ${s.original}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        edit, { edit = it.filter { c -> c.isLetterOrDigit() }.take(16).lowercase() }, singleLine = true,
                        label = { Text("New Android ID (16 characters, 0-9 a-f)") },
                        isError = edit.isNotEmpty() && !Ssaid.valid(edit),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    BalancedGrid {
                        GridAction("Random", { edit = Ssaid.random() }, icon = Icons.Rounded.Casino)
                        GridAction("Save", { val id = edit; act { Ssaid.set(ctx, pkg, uid!!, id) } }, icon = Icons.Rounded.Save, enabled = !busy && Ssaid.valid(edit))
                        GridAction("Restore original", { act(resetEdit = true) { Ssaid.restore(ctx, pkg, uid!!) } }, icon = Icons.Rounded.Restore, enabled = !busy)
                    }
                    if (s.hasPending) {
                        Text(
                            "Saved changes take effect after a reboot, or now by restarting Android's interface " +
                                "(all apps close, like a quick reboot). Then force-stop or reopen the app.",
                            style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant,
                        )
                        GridAction("Apply now", { confirmApply = true }, Modifier.fillMaxWidth(), icon = Icons.Rounded.RestartAlt, enabled = !busy)
                    }
                }
                error?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )

    if (confirmApply) AlertDialog(
        onDismissRequest = { confirmApply = false },
        title = { Text("Restart Android now?") },
        text = { Text("The screen goes black for a few seconds and every app closes, filex too. Unsaved work in other apps is lost.") },
        confirmButton = { TextButton(onClick = { confirmApply = false; scope.launch {
            val ok = withContext(Dispatchers.IO) { Ssaid.applyNow() }
            if (!ok) error = "Couldn't restart Android's interface. The change stays saved and applies after a reboot."
        } }) { Text("Restart") } },
        dismissButton = { TextButton(onClick = { confirmApply = false }) { Text("Cancel") } },
    )
}

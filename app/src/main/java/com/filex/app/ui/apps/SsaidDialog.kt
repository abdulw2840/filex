package com.filex.app.ui.apps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Restore
import com.filex.app.ui.common.AlertDialog
import androidx.compose.material3.MaterialTheme
import com.filex.app.ui.common.CopyButton
import com.filex.app.ui.common.Fact
import com.filex.app.ui.common.FactList
import com.filex.app.ui.common.FilledField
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
import com.filex.app.ui.common.SheetActions
import com.filex.app.ui.common.Surface
import com.filex.app.ui.common.TaskSheet
import com.filex.app.ui.common.scrolls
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

    TaskSheet("Android ID", label, onDismiss) {
        val s = state
        Column(Modifier.weight(1f, fill = false).scrolls(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (busy && s == null) BusyIndicator(Modifier.fillMaxWidth())
            if (s != null) {
                FactList(listOfNotNull(
                    if (s.current != null) Fact("Now", s.current, mono = true, end = { CopyButton("Android ID", s.current) }) else Fact("Now", "Not created yet", note = "The app hasn't asked for it"),
                    if (s.pending != null && s.pending != s.current) Fact("Waiting to apply", s.pending, mono = true, lit = true) else null,
                    if (s.original != null && s.original != s.current) Fact("Original", s.original, mono = true) else null,
                ))
                if (s.stale) Text(
                    "Android changed its ID list after you saved (apps were installed or removed), so your change was not put in place: " +
                        "it would have undone those changes. Save it again.",
                    style = MaterialTheme.typography.bodyMedium, color = cs.error,
                )
                FilledField(
                    edit, { edit = it.filter { c -> c.isLetterOrDigit() }.take(16).lowercase() }, singleLine = true,
                    label = { Text("New Android ID") }, supportingText = { Text("16 characters, 0-9 and a-f") },
                    isError = edit.isNotEmpty() && !Ssaid.valid(edit),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
                    modifier = Modifier.fillMaxWidth(),
                )
                BalancedGrid {
                    GridAction("Random", { edit = Ssaid.random() }, icon = Icons.Rounded.Casino)
                    GridAction("Restore original", { act(resetEdit = true) { Ssaid.restore(ctx, pkg, uid!!) } }, icon = Icons.Rounded.Restore, enabled = !busy)
                }
                if (s.hasPending) Surface(shape = RoundedCornerShape(20.dp), color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            "Saved changes take effect after a reboot, or now by restarting Android's interface " +
                                "(all apps close, like a quick reboot). Then force-stop or reopen the app.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        GridAction("Apply now", { confirmApply = true }, Modifier.fillMaxWidth(), icon = Icons.Rounded.RestartAlt, enabled = !busy)
                    }
                }
            }
            error?.let { Text(it, color = cs.error, style = MaterialTheme.typography.bodyMedium) }
        }
        SheetActions("Save", enabled = !busy && s != null && Ssaid.valid(edit), onCancel = onDismiss, cancel = "Close") { val id = edit; act { Ssaid.set(ctx, pkg, uid!!, id) } }
    }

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

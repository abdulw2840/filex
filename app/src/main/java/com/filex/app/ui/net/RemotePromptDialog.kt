package com.filex.app.ui.net

import com.filex.app.ui.common.scrolls
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.GppMaybe
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Password
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.net.RemotePrompt
import com.filex.app.core.net.TrustAsk

/**
 * What a server connection asks while it connects: trust the server's identity, its password, or another question
 * (a one-time code). Shown over any screen; the connection waits for the answer. Closing a dialog is "no".
 */
@Composable
fun RemotePromptDialog() {
    val graph = (LocalContext.current.applicationContext as FilexApp).graph
    val ask by graph.remotePrompt.current.collectAsState()
    when (val a = ask) {
        null -> Unit
        is RemotePrompt.Ask.Trust -> TrustDialog(a)
        is RemotePrompt.Ask.Password -> PasswordDialog(a)
        is RemotePrompt.Ask.Question -> QuestionDialog(a)
    }
}

@Composable
private fun TrustDialog(a: RemotePrompt.Ask.Trust) {
    val t = a.ask
    val cs = MaterialTheme.colorScheme
    val what = if (t.kind == TrustAsk.Kind.HOST_KEY) "key" else "certificate"
    AlertDialog(
        onDismissRequest = { a.answer.complete(false) },
        icon = { Icon(if (t.changed) Icons.Rounded.GppMaybe else Icons.Rounded.VerifiedUser, null, tint = if (t.changed) cs.error else cs.primary) },
        title = { Text(if (t.changed) "${t.serverName}'s identity changed" else "Trust ${t.serverName}?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (t.changed) "${t.host} shows a different $what than the one you trusted. That's normal after the server was " +
                        "reinstalled or its $what renewed, but it can also mean someone is listening in on this network. " +
                        "Continue only if you know why it changed."
                    else "First connection to ${t.host}. To be sure it's really your server, compare this $what with the one the server shows. " +
                        "filex remembers it and warns you if it ever changes.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Surface(shape = MaterialTheme.shapes.large, color = if (t.changed) cs.errorContainer else cs.surfaceContainerHighest, modifier = Modifier.fillMaxWidth()) {
                    SelectionContainer {
                        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            t.before?.let {
                                Text("Trusted until now", style = MaterialTheme.typography.labelSmall, color = cs.onErrorContainer)
                                Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = cs.onErrorContainer)
                                Text("Shown now", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.labelSmall, color = cs.onErrorContainer)
                            }
                            Text(t.fingerprint, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace,
                                color = if (t.changed) cs.onErrorContainer else cs.onSurface)
                            if (t.detail.isNotBlank()) Text(t.detail, style = MaterialTheme.typography.labelSmall,
                                color = if (t.changed) cs.onErrorContainer else cs.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        // When it changed, the safe answer is the one that stands out.
        confirmButton = {
            if (t.changed) Button(onClick = { a.answer.complete(false) }) { Text("Don't connect") }
            else Button(onClick = { a.answer.complete(true) }) { Text("Trust") }
        },
        dismissButton = {
            if (t.changed) TextButton(onClick = { a.answer.complete(true) }, colors = ButtonDefaults.textButtonColors(contentColor = cs.error)) { Text("Trust the new $what") }
            else TextButton(onClick = { a.answer.complete(false) }) { Text("Cancel") }
        },
    )
}

@Composable
private fun PasswordDialog(a: RemotePrompt.Ask.Password) {
    var text by remember(a) { mutableStateOf("") }
    var shown by remember(a) { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(a) { runCatching { focus.requestFocus() } }
    val submit = { a.answer.complete(text) }
    AlertDialog(
        onDismissRequest = { a.answer.complete(null) },
        icon = { Icon(Icons.Rounded.Password, null) },
        title = { Text(a.serverName) },
        text = {
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (a.user.isNotEmpty()) "Password for ${a.user}" else "Password", style = MaterialTheme.typography.bodyMedium)
                if (a.wrong) Text("Wrong user name or password. Try again.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(
                    text, { text = it }, singleLine = true, label = { Text("Password") },
                    visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { submit() }),
                    trailingIcon = {
                        IconButton(onClick = { shown = !shown }) { Icon(if (shown) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (shown) "Hide" else "Show") }
                    },
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        },
        confirmButton = { Button(onClick = { submit() }) { Text("Connect") } },
        dismissButton = { TextButton(onClick = { a.answer.complete(null) }) { Text("Cancel") } },
    )
}

@Composable
private fun QuestionDialog(a: RemotePrompt.Ask.Question) {
    var text by remember(a) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(a) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = { a.answer.complete(null) },
        icon = { Icon(Icons.Rounded.Key, null) },
        title = { Text(a.serverName) },
        text = {
            Column(Modifier.scrolls(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(a.prompt.trim().ifEmpty { "The server asks for more information" }, style = MaterialTheme.typography.bodyMedium)
                OutlinedTextField(
                    text, { text = it }, singleLine = true,
                    visualTransformation = if (a.echo) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = if (a.echo) KeyboardType.Text else KeyboardType.Password, imeAction = ImeAction.Go),
                    keyboardActions = KeyboardActions(onGo = { a.answer.complete(text) }),
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                )
            }
        },
        confirmButton = { Button(onClick = { a.answer.complete(text) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = { a.answer.complete(null) }) { Text("Cancel") } },
    )
}

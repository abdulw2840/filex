package com.filex.app.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SentimentDissatisfied
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * Shown where a web page was when Android ended its renderer (a crash, or memory taken back while filex was in
 * the background). Every WebView in filex reports that instead of letting it close the whole app; this offers a
 * fresh start. [crashed]: the renderer crashed (true) or was ended for memory (false).
 */
@Composable
fun PageStopped(crashed: Boolean, what: String = "page", onReload: () -> Unit, modifier: Modifier = Modifier) = Notice(
    title = if (crashed) "This $what crashed" else "Android closed this $what to free memory",
    body = "Everything else in filex keeps running. Reload to open it again.",
    button = "Reload", onClick = onReload, modifier = modifier,
)

/**
 * Android's web engine (Android System WebView) can be missing, turned off, or in the middle of an update. Making a
 * WebView then throws, which would close filex; pages check here first.
 */
object WebEngine {
    /** True when a page can be made right now. Main thread, like any WebView use (the first call loads the engine). */
    fun ready(): Boolean = runCatching { android.webkit.CookieManager.getInstance(); true }
        .onFailure { android.util.Log.w("filex", "Android's web engine isn't available", it) }
        .getOrDefault(false)
}

/** Shows [content] (something holding a WebView) only when Android can make one; otherwise says why, with Try again. */
@Composable
fun NeedsWebEngine(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var tries by remember { mutableIntStateOf(0) }
    val ready = remember(tries) { WebEngine.ready() }
    if (ready) content() else Notice(
        title = "Android's web engine isn't available",
        body = "Android System WebView may be updating or turned off. Try again in a moment, or turn it on in your phone's Settings, under Apps.",
        button = "Try again", onClick = { tries++ }, modifier = modifier,
    )
}

@Composable
private fun Notice(title: String, body: String, button: String, onClick: () -> Unit, modifier: Modifier) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier.fillMaxSize().padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(Icons.Rounded.SentimentDissatisfied, null, Modifier.size(48.dp), tint = cs.onSurfaceVariant)
        Spacer(Modifier.size(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
        Spacer(Modifier.size(4.dp))
        Text(body, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant, textAlign = TextAlign.Center)
        Spacer(Modifier.size(16.dp))
        Button(onClick = onClick) {
            Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(button, maxLines = 1)
        }
    }
}

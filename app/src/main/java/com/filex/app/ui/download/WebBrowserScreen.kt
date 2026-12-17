package com.filex.app.ui.download

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.filex.app.FilexApp
import com.filex.app.util.Intents

/** A pending download from the page (with the page's cookies so protected links work). */
private data class PageDownload(val url: String, val name: String?, val headers: Map<String, String>)

private const val HOME = "https://duckduckgo.com/"

/**
 * filex downloader's browser: browse to a file and download it with the downloader (multi-connection,
 * resumable). Every download the page starts is caught; long-press a link to download it directly.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebBrowserScreen(onClose: () -> Unit, onDownloads: () -> Unit) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val prefs = remember { context.getSharedPreferences("browser", 0) }
    val focus = LocalFocusManager.current
    var web by remember { mutableStateOf<WebView?>(null) }
    var address by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var canBack by remember { mutableStateOf(false) }
    var canForward by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<PageDownload?>(null) }
    var linkMenu by remember { mutableStateOf<String?>(null) }
    val running = graph.downloads.items.collectAsState().value.count { it.active }
    val cs = MaterialTheme.colorScheme

    fun go(input: String) {
        val t = input.trim()
        if (t.isEmpty()) return
        val url = when {
            Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(t) -> t
            !t.contains(' ') && t.contains('.') -> "https://$t"
            else -> "https://duckduckgo.com/?q=" + Uri.encode(t)
        }
        web?.loadUrl(url)
        editing = false
        focus.clearFocus()
    }

    fun headersFor(url: String, ua: String?): Map<String, String> = buildMap {
        CookieManager.getInstance().getCookie(url)?.let { put("Cookie", it) }
        (ua ?: web?.settings?.userAgentString)?.let { put("User-Agent", it) }
        web?.url?.let { put("Referer", it) }
    }

    BackHandler { if (web?.canGoBack() == true) web?.goBack() else onClose() }

    Scaffold(
        topBar = {
            Surface(color = cs.surfaceContainer) {
                Column(Modifier.statusBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close browser") }
                        OutlinedTextField(
                            value = address,
                            onValueChange = { address = it; editing = true },
                            singleLine = true,
                            placeholder = { Text("Search or type a web address") },
                            leadingIcon = { Icon(if (address.startsWith("https://")) Icons.Rounded.Lock else Icons.Rounded.Language, null, Modifier.size(18.dp)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { go(address) }),
                            shape = MaterialTheme.shapes.extraLarge,
                            textStyle = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f).height(52.dp),
                        )
                        if (progress in 1..99) IconButton(onClick = { web?.stopLoading() }) { Icon(Icons.Rounded.Close, "Stop") }
                        else IconButton(onClick = { web?.reload() }) { Icon(Icons.Rounded.Refresh, "Reload") }
                    }
                    if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().height(3.dp), gapSize = 0.dp, drawStopIndicator = {})
                }
            }
        },
        bottomBar = {
            Surface(color = cs.surfaceContainer) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().height(56.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { web?.goBack() }, enabled = canBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                    IconButton(onClick = { web?.goForward() }, enabled = canForward) { Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Forward") }
                    IconButton(onClick = { web?.loadUrl(HOME) }) { Icon(Icons.Rounded.Home, "Home") }
                    BadgedBox(badge = { if (running > 0) Badge { Text("$running") } }) {
                        IconButton(onClick = onDownloads) { Icon(Icons.Rounded.Download, "Downloads") }
                    }
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Rounded.MoreVert, "More") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text("Share page") }, leadingIcon = { Icon(Icons.Rounded.Share, null) }, onClick = {
                                menu = false
                                web?.url?.let { u -> runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, u), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                            })
                            DropdownMenuItem(text = { Text("Copy link") }, leadingIcon = { Icon(Icons.Rounded.Link, null) }, onClick = { menu = false; web?.url?.let { Intents.copyText(context, "link", it); Intents.toast(context, "Link copied") } })
                            DropdownMenuItem(text = { Text("Download this page's link") }, leadingIcon = { Icon(Icons.Rounded.Download, null) }, onClick = {
                                menu = false; web?.url?.let { pending = PageDownload(it, null, headersFor(it, null)) }
                            })
                            DropdownMenuItem(text = { Text("Open in another browser") }, leadingIcon = { Icon(Icons.Rounded.OpenInBrowser, null) }, onClick = {
                                menu = false; web?.url?.let { u -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                            })
                            DropdownMenuItem(text = { Text("Clear cookies & history") }, leadingIcon = { Icon(Icons.Rounded.DeleteSweep, null) }, onClick = {
                                menu = false
                                CookieManager.getInstance().removeAllCookies(null)
                                web?.clearHistory(); web?.clearCache(true)
                                Intents.toast(context, "Cleared")
                            })
                        }
                    }
                }
            }
        },
    ) { pad ->
        AndroidView(
            modifier = Modifier.padding(pad).fillMaxSize(),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.loadWithOverviewMode = true
                    settings.useWideViewPort = true
                    settings.builtInZoomControls = true
                    settings.displayZoomControls = false
                    settings.setSupportMultipleWindows(false)
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            val u = request.url
                            if (u.scheme == "http" || u.scheme == "https") return false
                            // intent:, market:, mailto:, tel: … go to the right app.
                            runCatching {
                                val i = if (u.scheme == "intent") Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, u)
                                ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }
                            return true
                        }
                        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) { if (!editing) address = url }
                        override fun onPageFinished(view: WebView, url: String) {
                            if (!editing) address = url
                            canBack = view.canGoBack(); canForward = view.canGoForward()
                            prefs.edit().putString("last", url).apply()
                        }
                        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                            canBack = view.canGoBack(); canForward = view.canGoForward()
                            if (!editing) address = url
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView, newProgress: Int) { progress = newProgress }
                    }
                    // Everything the page tries to download goes to filex downloader.
                    setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
                        val name = URLUtil.guessFileName(url, contentDisposition, mimetype)
                        pending = PageDownload(url, name, headersFor(url, userAgent))
                    }
                    setOnLongClickListener {
                        val r = hitTestResult
                        val link = r.extra
                        if (link != null && (r.type == WebView.HitTestResult.SRC_ANCHOR_TYPE || r.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE || r.type == WebView.HitTestResult.IMAGE_TYPE)) {
                            linkMenu = link; true
                        } else false
                    }
                    loadUrl(prefs.getString("last", null) ?: HOME)
                    web = this
                }
            },
            onRelease = { it.stopLoading(); it.destroy(); web = null },
        )
    }

    pending?.let { p -> AddDownloadDialog(p.url, { pending = null }, { pending = null; Intents.toast(context, "Downloading…") }, p.headers, p.name) }
    linkMenu?.let { link ->
        AlertDialog(
            onDismissRequest = { linkMenu = null },
            title = { Text("Link", maxLines = 1) },
            text = { Text(link, style = MaterialTheme.typography.bodySmall, maxLines = 4) },
            confirmButton = {
                TextButton(onClick = { linkMenu = null; pending = PageDownload(link, null, headersFor(link, null)) }) { Text("Download") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { linkMenu = null; Intents.copyText(context, "link", link); Intents.toast(context, "Link copied") }) { Text("Copy") }
                    TextButton(onClick = { linkMenu = null; web?.loadUrl(link) }) { Text("Open") }
                }
            },
        )
    }
}

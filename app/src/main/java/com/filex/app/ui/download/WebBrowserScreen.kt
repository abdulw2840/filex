package com.filex.app.ui.download

import androidx.compose.foundation.lazy.itemsIndexed
import com.filex.app.ui.common.BalancedGrid
import com.filex.app.ui.common.GridAction
import com.filex.app.ui.common.InfoSheet
import com.filex.app.ui.common.JoinedAction
import com.filex.app.ui.common.JoinedRow
import com.filex.app.ui.common.TaskSheet
import com.filex.app.ui.common.pane
import com.filex.app.ui.common.showSaved
import androidx.compose.ui.focus.onFocusChanged
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import com.filex.app.ui.common.Surface
import com.filex.app.ui.common.DropdownMenu
import com.filex.app.ui.common.ModalBottomSheet
import com.filex.app.ui.common.AlertDialog
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.filex.app.ui.common.FilledField
import androidx.compose.ui.draw.clip
import com.filex.app.ui.common.wallpaper
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.filex.app.FilexApp
import com.filex.app.util.Intents
import kotlinx.coroutines.launch

/** A pending download from the page (with the page's cookies so protected links work). */
private data class PageDownload(val url: String, val name: String?, val headers: Map<String, String>)

private const val SEARCH = "https://duckduckgo.com/?q="
/** Tabs left alone this long are closed; after it the browser opens on the home page. */
private const val IDLE_RESET_MS = 6L * 3600_000

/** One browser tab. url "" = the home page. Its WebView is created on first use and kept while the browser is open. */
private class BrowserTab(val id: Long, start: String) {
    var url by mutableStateOf(start)
    var title by mutableStateOf("")
    var progress by mutableIntStateOf(0)
    var canBack by mutableStateOf(false)
    var canForward by mutableStateOf(false)
    var blocked by mutableIntStateOf(0)
    @Volatile var host: String? = null
    var web: WebView? = null
    /** Android ended this page's renderer while it was on screen: true = it crashed, false = memory was needed. */
    var gone by mutableStateOf<Boolean?>(null)
    /** Opened by a page (window.open / target=_blank): closed automatically if it turns out to be an ad. */
    var popup = false
    /** For a tab a page opened: that page's address (the referrer its downloads need). */
    var openedBy: String? = null
    /** The tab it was opened from: closing this one leads back there. */
    var opener: BrowserTab? = null
    /** A page that was asked for and isn't there yet: until it comes, the one before it is still shown. */
    var coming: String? = null
    /** The page that's really shown; null = none yet. */
    var shown: String? = null
    /** Just opened by a page: where it goes decides whether it comes to the front. */
    var deciding = false
    /** The link that was tapped for it, if it was a link; "" = a linked picture (its address isn't known). */
    var tapped: String? = null
    /** Google Drive shows an error instead of the file. */
    var refused by mutableStateOf(false)
    /** Downloadable files this page loaded or linked (video, archives, APKs…), like download managers' detector. */
    val found = mutableStateListOf<String>()
    val home get() = url.isEmpty()
}

/** The same site: "cdn.example.com" and "www.example.com", "a.co.uk" and "b.a.co.uk". */
internal fun sameSite(a: String?, b: String?): Boolean {
    fun site(h: String): String {
        val p = h.lowercase().trimEnd('.').split('.')
        if (p.size < 3 || p.all { it.toIntOrNull() != null }) return h.lowercase()
        return p.takeLast(if (p.last().length == 2 && p[p.size - 2].length <= 3) 3 else 2).joinToString(".")
    }
    return !a.isNullOrEmpty() && !b.isNullOrEmpty() && site(a) == site(b)
}

/**
 * This is a browser of its own, with tabs and an address bar, not an app's window for its own pages. Android's web engine
 * introduces itself as the latter ("wv", "Android WebView", the app's name with every request), and some sites turn that away:
 * Google doesn't let one sign in there. So it says what Chromium browsers say.
 */
private fun introduce(s: android.webkit.WebSettings) {
    s.userAgentString = s.userAgentString.replace("; wv)", ")").replace(Regex(" Version/[\\d.]+(?= Chrome/)"), "")
    runCatching {
        if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.USER_AGENT_METADATA)) {
            val about = androidx.webkit.WebSettingsCompat.getUserAgentMetadata(s)
            val brands = about.brandVersionList.filter { !it.brand.contains("WebView", ignoreCase = true) }
            if (brands.isNotEmpty()) androidx.webkit.WebSettingsCompat.setUserAgentMetadata(
                s, androidx.webkit.UserAgentMetadata.Builder(about).setBrandVersionList(brands).build(),
            )
        }
    }
    runCatching {
        if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST))
            androidx.webkit.WebSettingsCompat.setRequestedWithHeaderOriginAllowList(s, emptySet())
    }
}

private fun isDrive(host: String?) = host == "drive.google.com" || host == "drive.usercontent.google.com" || host == "docs.google.com"

/** Signed in to Google in this browser. */
private fun googleSignedIn(): Boolean = runCatching {
    CookieManager.getInstance().getCookie("https://accounts.google.com").orEmpty().split(';').any { it.trim().startsWith("SID=") }
}.getOrDefault(false)

/** Google's sign-in page, and from there on with the file the page at [url] is about. */
private fun driveSignIn(url: String?): String {
    val id = url?.let { u -> runCatching { Uri.parse(u).getQueryParameter("id") }.getOrNull() ?: Regex("/d/([\\w-]+)").find(u)?.groupValues?.get(1) }
    val next = if (id != null) "https://drive.google.com/uc?export=download&id=" + Uri.encode(id) else "https://drive.google.com/"
    return "https://accounts.google.com/ServiceLogin?continue=" + Uri.encode(next)
}

/** A link to open when the browser starts (e.g. "Open in filex's browser" from the downloader). */
internal object BrowserLaunch { @Volatile var url: String? = null }

private val fileExts = setOf(
    "mkv", "mp4", "avi", "mov", "webm", "m4v", "3gp", "flv", "wmv", "zip", "rar", "7z", "tar", "gz", "tgz", "xz", "bz2", "zst",
    "iso", "img", "apk", "apks", "xapk", "apkm", "exe", "msi", "dmg", "deb", "pdf", "epub", "mobi", "azw3", "cbz", "cbr",
    "mp3", "flac", "m4a", "wav", "opus", "aac", "srt", "torrent", "jar",
)

private fun fileLink(u: Uri): Boolean =
    (u.scheme == "http" || u.scheme == "https") && u.lastPathSegment?.substringAfterLast('.', "")?.lowercase() in fileExts

/**
 * filex downloader's browser: tabs, a home page, an ad blocker, and every download the page starts goes to
 * the downloader (multi-connection, resumable). Long-press a link to download it directly.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WebBrowserScreen(onClose: () -> Unit, onDownloads: () -> Unit) {
    val context = LocalContext.current
    val graph = (context.applicationContext as FilexApp).graph
    val prefs = remember { context.getSharedPreferences("browser", 0) }
    val adBlock = remember { com.filex.app.core.download.AdBlock(context.applicationContext) }
    var adDialog by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { adBlock.prepare() }
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    var editing by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<PageDownload?>(null) }
    /** A file the page built itself (blob: / data:), waiting for the user to agree to save it. */
    var pageFile by remember { mutableStateOf<PageFile?>(null) }
    /** url -> (time, headers) of what the pages requested recently, for replaying downloads exactly. */
    val seenRequests = remember { java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Map<String, String>>>() }
    /** A pop-up the page tried to open by itself: shown as an offer, not opened. */
    var popupOffer by remember { mutableStateOf<String?>(null) }
    /** A tab a page opened that leads to another site than the one tapped: it waits behind, and is offered. */
    var offered by remember { mutableStateOf<BrowserTab?>(null) }
    // Files the page made and filex saved: a message with a Show button.
    val snackbar = remember { SnackbarHostState() }
    var savedFile by remember { mutableStateOf<java.io.File?>(null) }
    val locate = com.filex.app.ui.common.LocalLocate.current
    LaunchedEffect(savedFile) {
        val f = savedFile ?: return@LaunchedEffect
        savedFile = null
        snackbar.showSaved("Saved to Download/${f.name}", f.path, locate)
    }
    var showFound by remember { mutableStateOf(false) }
    // "Choose file" on a website: the page waits for an answer, also when nothing was chosen.
    var forPage by remember { mutableStateOf<android.webkit.ValueCallback<Array<Uri>>?>(null) }
    val fileChooser = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()) { r ->
        val several = r.data?.clipData?.let { c -> (0 until c.itemCount).mapNotNull { c.getItemAt(it).uri } }.orEmpty()
        val chosen = if (r.resultCode != android.app.Activity.RESULT_OK) emptyList() else several.ifEmpty { listOfNotNull(r.data?.data) }
        forPage?.onReceiveValue(chosen.toTypedArray().takeIf { it.isNotEmpty() })
        forPage = null
    }
    /** A video that fills the screen, and how to tell its page that it doesn't any more. */
    var fullScreen by remember { mutableStateOf<Pair<android.view.View, WebChromeClient.CustomViewCallback>?>(null) }
    val blobJobs = remember { BlobJobs(context.applicationContext) }
    DisposableEffect(Unit) { onDispose { blobJobs.abortAll() } }
    var linkMenu by remember { mutableStateOf<String?>(null) }
    var showTabs by remember { mutableStateOf(false) }
    val running = graph.downloads.items.collectAsState().value.count { it.active }
    val cs = MaterialTheme.colorScheme

    // Tabs: restored unless the browser sat unused for a long time, then it starts fresh on the home page.
    val tabs = remember {
        val idle = System.currentTimeMillis() - prefs.getLong("lastUsed", 0) > IDLE_RESET_MS
        val saved = if (idle) emptyList() else prefs.getString("tabs", "")!!.split('\n').filter { it.isNotBlank() }
        mutableStateListOf<BrowserTab>().apply {
            saved.forEachIndexed { i, u -> add(BrowserTab(System.nanoTime() + i, if (u == "home") "" else u)) }
            if (isEmpty()) add(BrowserTab(System.nanoTime(), ""))
        }
    }
    var current by remember { mutableIntStateOf(prefs.getInt("current", 0).coerceIn(0, tabs.lastIndex).let { if (tabs.size == 1) 0 else it }) }
    val tab = tabs[current.coerceIn(0, tabs.lastIndex)]
    // History: "time|url|title", newest first.
    var history by remember { mutableStateOf(prefs.getString("history", "")!!.split('\n').filter { it.count { c -> c == '|' } >= 2 }) }
    var showHistory by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }

    fun save() {
        prefs.edit()
            .putString("tabs", tabs.filter { it !== offered }.joinToString("\n") { it.web?.url?.takeIf { u -> !it.home && u.startsWith("http") } ?: if (it.home) "home" else it.url })
            .putInt("current", current).putLong("lastUsed", System.currentTimeMillis()).apply()
    }
    DisposableEffect(Unit) { onDispose { save(); tabs.forEach { t -> t.web?.let(::destroyWeb) } } }
    // Only the visible tab runs; background tabs are paused (no scripts, animations or video eating battery).
    LaunchedEffect(tab, tab.web) { tabs.forEach { t -> if (t === tab) t.web?.onResume() else t.web?.onPause() } }
    LaunchedEffect(tab, tab.url, editing) { if (!editing) address = if (tab.home) "" else tab.url }

    /**
     * Headers for downloading [url] like the page itself asked for it (approach from AB Download Manager,
     * Apache-2.0): the exact headers WebView sent for that link in the last 20 s (referrer, site tokens),
     * plus cookies and user agent, and the opening page as referrer for pop-up tabs.
     */
    fun headersFor(url: String, ua: String?, w: WebView?): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        seenRequests[url]?.takeIf { System.currentTimeMillis() - it.first < 20_000 }?.second?.forEach { (k, v) ->
            if (k.lowercase() !in setOf("range", "accept-encoding", "host", "content-length", "connection", "cookie")) out[k] = v
        }
        fun has(k: String) = out.keys.any { it.equals(k, true) }
        (ua ?: w?.settings?.userAgentString)?.let { if (!has("User-Agent")) out["User-Agent"] = it }
        runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()?.takeIf { it.isNotBlank() }?.let { out["Cookie"] = it }
        if (!has("Referer")) {
            val tabOf = tabs.firstOrNull { it.web === w }
            (w?.originalUrl?.takeIf { it.startsWith("http") && it != url } ?: tabOf?.openedBy ?: w?.url?.takeIf { it.startsWith("http") && it != url })
                ?.let { out["Referer"] = it }
        }
        return out
    }

    fun closeTab(t: BrowserTab) {
        val i = tabs.indexOf(t)
        if (i < 0) return
        // A "Save this file?" question from this tab can't be answered once its page is gone.
        if (t.web != null && pageFile?.web === t.web) pageFile = null
        if (offered === t) offered = null
        t.web?.let(::destroyWeb)
        val front = tabs.getOrNull(current)
        tabs.removeAt(i)
        if (tabs.isEmpty()) tabs.add(BrowserTab(System.nanoTime(), ""))
        // The one in front stays in front. Was it that one, the page that opened it comes back, else the one beside it.
        val next = if (front === t) t.opener else front
        current = (next?.let { tabs.indexOf(it) }?.takeIf { it >= 0 } ?: (i - 1)).coerceIn(0, tabs.lastIndex)
        save()
    }

    /**
     * A page opened tab [t], and it turns out to go to [url]. The link you tapped, or another page of the same site, comes to
     * the front. Anything else (usually an ad that rode along with the tap) stays behind and is only offered.
     */
    fun decide(t: BrowserTab, url: String) {
        if (!t.deciding || url.isBlank() || url == "about:blank") return
        t.deciding = false
        val host = Uri.parse(url).host
        val from = t.opener
        when {
            adBlock.enabled && adBlock.blocks(host) -> { from?.let { it.blocked++ }; closeTab(t) }
            t.tapped == "" || sameSite(host, t.tapped) || sameSite(host, from?.host) -> tabs.indexOf(t).takeIf { it >= 0 }?.let { current = it }
            else -> {
                // One at a time: pages like this open one after the other.
                offered?.let(::closeTab)
                offered = t
                t.web?.onPause()
            }
        }
    }

    // Not through the page's own view: what's posted there waits until that view is on screen, and a pop-up's isn't yet.
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    lateinit var makeWeb: (android.content.Context, BrowserTab) -> WebView
    makeWeb = { ctx, t ->
        WebView(ctx).apply {
            layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT)
            introduce(settings)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.setSupportMultipleWindows(true)
            // Pop-ups a page opens by itself reach onCreateWindow, which catches their link instead of opening them.
            settings.javaScriptCanOpenWindowsAutomatically = true
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            // Web pages never get at local files or filex's content links.
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            // blob: downloads (files the page builds itself) are read by the page and handed over here in
            // pieces. Every page can see this object, so it only accepts a save the user just confirmed in
            // filex (one-time key), and filex picks the name and folder. It used to take any name from any
            // page at any time: a site could silently write files anywhere on storage ("../DCIM/…").
            addJavascriptInterface(object {
                @JavascriptInterface fun part(key: String, b64: String): Boolean {
                    val ok = blobJobs.part(key, b64)
                    if (!ok && blobJobs.tooBig.remove(key)) main.post { Intents.toast(ctx, "Couldn't save: the file is too big") }
                    return ok
                }
                @JavascriptInterface fun done(key: String) {
                    if (!blobJobs.has(key)) return
                    val f = blobJobs.done(key)
                    main.post { if (f != null) savedFile = f else Intents.toast(ctx, "Couldn't save the file") }
                }
                @JavascriptInterface fun fail(key: String, why: String) {
                    if (blobJobs.fail(key)) main.post { Intents.toast(ctx, "Couldn't save: ${why.take(100)}") }
                }
            }, "FilexBlob")
            webViewClient = object : WebViewClient() {
                /** The address of what's really shown. A page that replaces itself with one it made up (about:, blob:, data:) must not keep a bank's address and lock above it. */
                private fun show(url: String) { if (url.isNotBlank()) t.url = url }
                /** The page is on its way; what's on screen is still the one before. */
                private fun asked(url: String) { decide(t, url); t.coming = url }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val u = request.url
                    if (u.scheme == "http" || u.scheme == "https") {
                        // A page-opened tab that goes to an ad site is closed straight away.
                        if (t.popup && adBlock.blocks(u.host)) { main.post { closeTab(t) }; return true }
                        if (request.isForMainFrame) asked(u.toString())
                        return false
                    }
                    if (u.scheme == "about" || u.scheme == "blob" || u.scheme == "data") return false
                    // A page may not start other apps on its own (redirects, scripts): only a tap does.
                    if (!request.hasGesture()) { Intents.toast(ctx, "Blocked a page from opening another app"); return true }
                    // intent:, market:, mailto:, tel: … go to the right app, as a plain link (see safeExternalIntent).
                    val i = safeExternalIntent(ctx, u) ?: return true
                    val fallback = i.getStringExtra("browser_fallback_url")
                    i.removeExtra("browser_fallback_url")
                    val handled = runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
                    if (!handled) {
                        val web = fallback?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                        if (web != null) view.loadUrl(web) else Intents.toast(ctx, "No app on this phone can open this link")
                    }
                    return true
                }
                override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                    t.found.clear()
                    t.refused = false
                    t.host = Uri.parse(url).host
                    if (t.popup && adBlock.blocks(t.host)) { main.post { closeTab(t) }; return }
                    show(url)
                    t.blocked = 0
                }
                // Ad blocker: requests to listed ad/tracker domains get an empty answer.
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): android.webkit.WebResourceResponse? {
                    if (request.isForMainFrame) { val to = request.url.toString(); main.post { asked(to) } }
                    val blocked = adBlock.enabled && !request.isForMainFrame && !adBlock.isAllowedSite(t.host) && adBlock.blocks(request.url.host)
                    if (!blocked) {
                        val now = System.currentTimeMillis()
                        seenRequests[request.url.toString()] = now to request.requestHeaders.orEmpty()
                        if (seenRequests.size > 400) seenRequests.entries.removeIf { now - it.value.first > 20_000 }
                    }
                    if (!blocked && fileLink(request.url)) {
                        val link = request.url.toString()
                        main.post { if (link !in t.found) { t.found.add(link); if (t.found.size > 40) t.found.removeAt(0) } }
                    }
                    if (!blocked) return null
                    main.post { t.blocked++ }
                    return android.webkit.WebResourceResponse("text/plain", "utf-8", 204, "Blocked", emptyMap(), java.io.ByteArrayInputStream(ByteArray(0)))
                }
                // It couldn't be loaded, or was called off.
                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                    if (request.isForMainFrame) t.coming = null
                }
                override fun onPageFinished(view: WebView, url: String) {
                    t.coming = null
                    t.host = Uri.parse(url).host
                    show(url)
                    t.title = view.title.orEmpty()
                    t.canBack = view.canGoBack(); t.canForward = view.canGoForward()
                    // "Too many users have downloaded this file", "You need access": Drive's error page, in whatever language.
                    if (isDrive(t.host)) view.evaluateJavascript("/quota exceeded/i.test(document.title)||!!document.querySelector('.uc-error-caption')") { t.refused = it == "true" }
                    if (adBlock.enabled && !adBlock.isAllowedSite(t.host)) view.evaluateJavascript(
                        "(function(){var s=document.createElement('style');s.textContent='${com.filex.app.core.download.AdBlock.HIDE_CSS}';document.documentElement.appendChild(s);})()", null)
                    if (url.startsWith("http") && offered !== t) {
                        val entry = "${System.currentTimeMillis()}|$url|" + (view.title ?: t.host ?: url).replace('\n', ' ')
                        history = (listOf(entry) + history.filterNot { it.split('|', limit = 3)[1] == url }).take(500)
                        prefs.edit().putString("history", history.joinToString("\n")).apply()
                    }
                    save()
                }
                // Never opened anyway: somebody could be listening in. Said, instead of leaving the page blank.
                override fun onReceivedSslError(view: WebView, handler: android.webkit.SslErrorHandler, error: android.net.http.SslError) {
                    handler.cancel()
                    val host = Uri.parse(error.url).host
                    if (host != null && host == Uri.parse(view.url ?: t.url).host) Intents.toast(ctx, "$host has no valid certificate, so it wasn't opened")
                }
                override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                    t.coming = null
                    if (url.isNotBlank() && url != "about:blank") t.shown = url
                    t.host = Uri.parse(url).host
                    show(url)
                    t.canBack = view.canGoBack(); t.canForward = view.canGoForward()
                }
                // The renderer crashed or Android ended it for memory (all tabs share it). Not handling this closes
                // the whole app. The dead view goes; a tab in the background quietly reloads when opened, the one on
                // screen says what happened and reloads on a tap.
                override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                    if (t.web === view) {
                        t.web = null
                        t.progress = 0
                        t.coming = null
                        if (tabs.getOrNull(current) === t) t.gone = detail.didCrash()
                    }
                    if (pageFile?.web === view) pageFile = null
                    fullScreen = null; forPage = null
                    destroyWeb(view)
                    return true
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView, newProgress: Int) { t.progress = newProgress }
                override fun onReceivedTitle(view: WebView, title: String?) { t.title = title.orEmpty() }
                // Links opening a new window become a new tab in the background (pop-up ads stay out of the way).
                override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                    if (!isUserGesture) {
                        // Opened by the page on its own (after a countdown, or an ad): load it in a hidden view just far
                        // enough to learn where it goes, then offer it instead of opening it.
                        val probe = WebView(ctx)
                        introduce(probe.settings)
                        probe.settings.javaScriptEnabled = false
                        probe.settings.allowFileAccess = false
                        probe.settings.allowContentAccess = false
                        var taken = false
                        fun take(u: String) {
                            if (taken || u.isBlank() || u == "about:blank") return
                            taken = true
                            main.post {
                                runCatching { probe.stopLoading(); probe.destroy() }
                                val host = Uri.parse(u).host
                                if (adBlock.enabled && adBlock.blocks(host)) t.blocked++ else popupOffer = u
                            }
                        }
                        probe.webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean { take(r.url.toString()); return true }
                            override fun onPageStarted(v: WebView, url: String, f: Bitmap?) { take(url) }
                            override fun onRenderProcessGone(v: WebView, d: android.webkit.RenderProcessGoneDetail): Boolean {
                                if (!taken) { taken = true; android.os.Handler(android.os.Looper.getMainLooper()).post { runCatching { probe.destroy() } } }
                                return true
                            }
                        }
                        probe.setDownloadListener { u, _, _, _, _ -> take(u) }
                        // A pop-up that never leaves about:blank: drop the hidden view instead of keeping it forever.
                        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                            if (!taken) { taken = true; runCatching { probe.stopLoading(); probe.destroy() } }
                        }, 15_000)
                        (resultMsg.obj as WebView.WebViewTransport).webView = probe
                        resultMsg.sendToTarget()
                        return true
                    }
                    val hit = view.hitTestResult
                    val nt = BrowserTab(System.nanoTime(), "about:blank").apply {
                        popup = true; openedBy = view.originalUrl ?: view.url; opener = t; deciding = true
                        tapped = when (hit.type) {
                            WebView.HitTestResult.SRC_ANCHOR_TYPE -> hit.extra?.let { Uri.parse(it).host }
                            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> ""
                            else -> null
                        }
                    }
                    val w = makeWeb(ctx, nt)
                    nt.web = w
                    tabs.add(nt)
                    (resultMsg.obj as WebView.WebViewTransport).webView = w
                    resultMsg.sendToTarget()
                    // It comes to the front as soon as it's clear that it's what was tapped (see decide). A page that fills its
                    // new tab itself never says where it goes: that one is offered.
                    android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                        if (nt.deciding && nt in tabs) { nt.deciding = false; offered?.let(::closeTab); offered = nt }
                    }, 4_000)
                    return true
                }
                override fun onShowFileChooser(view: WebView, answer: android.webkit.ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                    forPage?.onReceiveValue(null)
                    forPage = answer
                    val ask = params.createIntent().putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                    if (runCatching { fileChooser.launch(ask) }.isFailure) {
                        forPage = null
                        answer.onReceiveValue(null)
                        Intents.toast(ctx, "No app on this phone can choose files")
                    }
                    return true
                }
                override fun onShowCustomView(view: android.view.View, callback: CustomViewCallback) {
                    fullScreen?.second?.onCustomViewHidden()
                    fullScreen = view to callback
                }
                override fun onHideCustomView() { fullScreen = null }
                override fun onCloseWindow(window: WebView) { tabs.firstOrNull { it.web === window }?.let { closeTab(it) } }
            }
            setDownloadListener { url, userAgent, contentDisposition, mimetype, length ->
                t.coming = null
                when {
                    url.startsWith("blob:") || url.startsWith("data:") ->
                        pageFile = PageFile(url, safeFileName(com.filex.app.core.download.DownloadNames.guess(url, contentDisposition, mimetype)), this)
                    // "Preparing your download…" pages send an empty placeholder first; wait for the real link.
                    length == 0L -> Intents.toast(ctx, "Waiting for the real download link…")
                    else -> {
                        val name = com.filex.app.core.download.DownloadNames.guess(url, contentDisposition, mimetype)
                        pending = PageDownload(url, name, headersFor(url, userAgent, this))
                        // A tab that only existed to start this download isn't needed any more.
                        if (t.popup && t.title.isEmpty() && !canGoBack()) main.post { closeTab(t) }
                    }
                }
            }
            setOnLongClickListener {
                val r = hitTestResult
                val link = r.extra
                if (link != null && (r.type == WebView.HitTestResult.SRC_ANCHOR_TYPE || r.type == WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE || r.type == WebView.HitTestResult.IMAGE_TYPE)) {
                    linkMenu = link; true
                } else false
            }
        }
    }

    fun go(input: String, t: BrowserTab = tab) {
        val s = input.trim()
        if (s.isEmpty()) return
        // "javascript://…", "file://…", "intent://…" aren't web pages.
        val scheme = Regex("^([a-zA-Z][a-zA-Z0-9+.-]*)://").find(s)?.groupValues?.get(1)?.lowercase()
        if (scheme != null && scheme != "http" && scheme != "https") { Intents.toast(context, "Only web addresses (http and https) open here"); return }
        val url = when {
            Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://").containsMatchIn(s) -> s
            !s.contains(' ') && s.contains('.') -> "https://$s"
            else -> SEARCH + Uri.encode(s)
        }
        t.url = url
        t.gone = null
        // Without the web engine the address is kept: the page area explains, and loads it on Try again.
        (t.web ?: if (com.filex.app.ui.common.WebEngine.ready()) makeWeb(context, t).also { t.web = it } else null)?.loadUrl(url)
        editing = false
        focus.clearFocus()
    }

    /** [from]: the tab whose page it comes from; Back leads there again. */
    fun newTab(url: String = "", from: BrowserTab? = null) {
        tabs.add(BrowserTab(System.nanoTime(), "").apply { opener = from })
        current = tabs.lastIndex
        if (url.isNotEmpty()) go(url, tabs.last())
        save()
    }

    val lastBack = remember { longArrayOf(0L, 0L) }
    // Back: tab list → address editing → an offered pop-up → a page that's still loading is called off → page history →
    // a tab opened from another one closes → the tab's home page → leave.
    fun back() {
        val w = tab.web
        val now = System.currentTimeMillis()
        val quick = now - lastBack[0] < 1_500
        lastBack[0] = now
        when {
            showTabs -> showTabs = false
            editing -> { editing = false; focus.clearFocus() }
            offered != null -> offered?.let(::closeTab)
            popupOffer != null -> popupOffer = null
            // An ad that took over the tap, say: it's stopped before it gets here, and the page that's shown stays.
            !tab.home && tab.coming != null && tab.shown != null -> {
                w?.stopLoading()
                tab.coming = null
                tab.progress = 0
                tab.url = tab.shown.orEmpty()
            }
            !tab.home && w?.canGoBack() == true -> w.goBack()
            (tab.popup || tab.opener in tabs) && tabs.size > 1 -> closeTab(tab)
            !tab.home -> { w?.stopLoading(); tab.coming = null; tab.shown = null; tab.url = "" }
            // Pressed a few times in a row to get rid of something, or pages are still open: not out of the browser at once.
            (quick || tabs.any { !it.home }) && now - lastBack[1] > 2_500 -> { lastBack[1] = now; Intents.toast(context, "Press Back again to close the browser") }
            else -> onClose()
        }
    }
    BackHandler(onBack = ::back)
    LaunchedEffect(Unit) { BrowserLaunch.url?.let { BrowserLaunch.url = null; newTab(it) } }

    fullScreen?.let { (video, over) ->
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { fullScreen = null; over.onCustomViewHidden() },
            properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            val here = androidx.compose.ui.platform.LocalView.current
            LaunchedEffect(here) {
                (here.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.let { w ->
                    androidx.core.view.WindowCompat.getInsetsController(w, here).hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                }
            }
            Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black)) {
                key(video) {
                    AndroidView(
                        factory = { (video.parent as? android.view.ViewGroup)?.removeView(video); video }, modifier = Modifier.fillMaxSize(),
                        onRelease = { (it.parent as? android.view.ViewGroup)?.removeView(it) },
                    )
                }
            }
        }
    }
    if (adDialog) AdBlockSheet(adBlock, tab.host, { adDialog = false }) { tab.web?.reload() }
    // The address bar sits at the top with the tab counter and the menu; nothing else on screen.
    Scaffold(
        modifier = if (tab.home) Modifier.wallpaper() else Modifier, containerColor = if (tab.home) com.filex.app.ui.common.wallpaperContainer() else cs.background,
        snackbarHost = { com.filex.app.ui.common.FxSnackbarHost(snackbar) },
        topBar = {
            Surface(color = if (tab.home) com.filex.app.ui.common.wallpaperContainer() else cs.background) {
                Column(Modifier.statusBarsPadding()) {
                    Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        // Compact pill: a BasicTextField so the text is never clipped by the field's minimum height.
                        Row(
                            Modifier.weight(1f).height(44.dp).pane(RoundedCornerShape(22.dp), cs.surfaceContainerHigh).padding(start = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(if (address.startsWith("https://")) Icons.Rounded.Lock else Icons.Rounded.Search, null, Modifier.size(18.dp), tint = cs.onSurfaceVariant)
                            Spacer(Modifier.width(10.dp))
                            androidx.compose.foundation.text.BasicTextField(
                                value = address,
                                onValueChange = { address = it; editing = true },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyLarge.copy(color = cs.onSurface),
                                cursorBrush = androidx.compose.ui.graphics.SolidColor(cs.primary),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(onGo = { go(address) }),
                                modifier = Modifier.weight(1f).onFocusChanged { if (it.isFocused) editing = true },
                                decorationBox = { inner ->
                                    Box(contentAlignment = Alignment.CenterStart) {
                                        if (address.isEmpty()) Text("Search or enter address", style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        inner()
                                    }
                                },
                            )
                            if (address.isNotEmpty()) IconButton(onClick = { address = ""; editing = true }) { Icon(Icons.Rounded.Cancel, "Clear", Modifier.size(20.dp)) }
                            else Spacer(Modifier.width(12.dp))
                        }
                        IconButton(onClick = { showTabs = true }, modifier = Modifier.semantics { contentDescription = if (tabs.size == 1) "1 tab" else "${tabs.size} tabs" }) {
                            Box(Modifier.size(22.dp).border(2.dp, cs.onSurface, RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
                                Text(if (tabs.size > 99) "99+" else "${tabs.size}", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                            }
                        }
                        var menu by remember { mutableStateOf(false) }
                        Box {
                            IconButton(onClick = { menu = true }) { BadgedBox(badge = { if (running > 0) Badge() }) { Icon(Icons.Rounded.MoreVert, "Menu") } }
                            DropdownMenu(menu, { menu = false }) {
                                // Navigation row, like Firefox's menu.
                                Row(Modifier.padding(horizontal = 8.dp)) {
                                    IconButton(onClick = { menu = false; back() }, enabled = !tab.home) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                                    IconButton(onClick = { menu = false; tab.web?.goForward() }, enabled = tab.canForward && !tab.home) { Icon(Icons.AutoMirrored.Rounded.ArrowForward, "Forward") }
                                    if (tab.progress in 1..99 && !tab.home) IconButton(onClick = { menu = false; tab.web?.stopLoading(); tab.coming = null; tab.shown?.let { tab.url = it } }) { Icon(Icons.Rounded.Close, "Stop") }
                                    else IconButton(onClick = { menu = false; if (tab.gone != null) tab.gone = null else tab.web?.reload() }, enabled = !tab.home) { Icon(Icons.Rounded.Refresh, "Reload") }
                                    IconButton(onClick = { menu = false; tab.web?.stopLoading(); tab.coming = null; tab.shown = null; tab.url = ""; editing = false }) { Icon(Icons.Rounded.Home, "Home") }
                                }
                                HorizontalDivider()
                                DropdownMenuItem(text = { Text("New tab") }, leadingIcon = { Icon(Icons.Rounded.Add, null) }, onClick = { menu = false; newTab() })
                                DropdownMenuItem(text = { Text("History") }, leadingIcon = { Icon(Icons.Rounded.History, null) }, onClick = { menu = false; showHistory = true })
                                DropdownMenuItem(
                                    text = { Text(if (running > 0) "Downloads ($running running)" else "Downloads") },
                                    leadingIcon = { Icon(Icons.Rounded.Download, null) }, onClick = { menu = false; onDownloads() },
                                )
                                if (!tab.home) {
                                    DropdownMenuItem(text = { Text("Share page") }, leadingIcon = { Icon(Icons.Rounded.Share, null) }, onClick = {
                                        menu = false
                                        tab.web?.url?.let { Intents.start(context, Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, it), null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                    })
                                    DropdownMenuItem(text = { Text("Copy link") }, leadingIcon = { Icon(Icons.Rounded.Link, null) }, onClick = { menu = false; tab.web?.url?.let { Intents.copyText(context, "link", it); Intents.toast(context, "Link copied") } })
                                    DropdownMenuItem(text = { Text("Download this page's link") }, leadingIcon = { Icon(Icons.Rounded.FileDownload, null) }, onClick = {
                                        menu = false; tab.web?.url?.let { u -> pending = PageDownload(u, null, headersFor(u, null, tab.web)) }
                                    })
                                    DropdownMenuItem(text = { Text("Open in another browser") }, leadingIcon = { Icon(Icons.Rounded.OpenInBrowser, null) }, onClick = {
                                        menu = false; tab.web?.url?.let { u -> com.filex.app.util.Intents.start(context, Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                                    })
                                }
                                DropdownMenuItem(
                                    text = { Text(if (adBlock.enabled) "Ad blocker: on · ${tab.blocked} blocked" else "Ad blocker: off") },
                                    leadingIcon = { Icon(Icons.Rounded.Block, null) },
                                    onClick = { menu = false; adDialog = true },
                                )
                                DropdownMenuItem(text = { Text("Clear browsing data") }, leadingIcon = { Icon(Icons.Rounded.DeleteSweep, null) }, onClick = { menu = false; confirmClear = true })
                                DropdownMenuItem(text = { Text("Close browser") }, leadingIcon = { Icon(Icons.Rounded.Close, null) }, onClick = { menu = false; onClose() })
                            }
                        }
                    }
                    if (tab.progress in 1..99 && !tab.home) LinearProgressIndicator(progress = { tab.progress / 100f }, modifier = Modifier.fillMaxWidth().height(2.dp), gapSize = 0.dp, drawStopIndicator = {})
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (tab.home) HomePage()
            else if (tab.gone != null) com.filex.app.ui.common.PageStopped(crashed = tab.gone == true, onReload = { tab.gone = null })
            else com.filex.app.ui.common.NeedsWebEngine {
                key(tab.id) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            val w = tab.web ?: makeWeb(ctx, tab).also { tab.web = it; it.loadUrl(tab.url) }
                            (w.parent as? android.view.ViewGroup)?.removeView(w)
                            w
                        },
                        onRelease = { (it.parent as? android.view.ViewGroup)?.removeView(it) },
                    )
                }
            }
            // Files the page loaded or linked: one tap away, with the page's login cookies.
            if (!tab.home && tab.found.isNotEmpty() && popupOffer == null && offered == null) com.filex.app.ui.common.MainButton(
                Icons.Rounded.Download, if (tab.found.size == 1) "1 file found" else "${tab.found.size} files found", Modifier.align(Alignment.BottomEnd).padding(16.dp),
            ) { showFound = true }
            offered?.takeIf { it !== tab }?.let { t ->
                PageNote("Kept a pop-up in the background", (t.shown ?: t.coming)?.let { Uri.parse(it).host } ?: "It didn't say where it leads", Modifier.align(Alignment.BottomCenter)) {
                    TextButton(onClick = { tabs.indexOf(t).takeIf { it >= 0 }?.let { current = it }; offered = null }) { Text("Show it") }
                    TextButton(onClick = { closeTab(t) }) { Text("Close it") }
                }
            } ?: popupOffer?.let { u ->
                Surface(
                    shape = RoundedCornerShape(24.dp), color = cs.secondaryContainer, tonalElevation = 3.dp, shadowElevation = 6.dp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp).fillMaxWidth(),
                ) {
                    Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 6.dp)) {
                        Text("The page wants to open a new window", style = MaterialTheme.typography.labelLarge, color = cs.onSecondaryContainer)
                        Text(u, style = MaterialTheme.typography.bodySmall, color = cs.onSecondaryContainer, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { popupOffer = null }) { Text("Ignore") }
                            TextButton(onClick = {
                                popupOffer = null
                                pending = PageDownload(u, com.filex.app.core.download.DownloadNames.guess(u, null, null), headersFor(u, null, tab.web))
                            }) { Text("Download") }
                            TextButton(onClick = { popupOffer = null; newTab(u, tab) }) { Text("Open") }
                        }
                    }
                }
            } ?: if (tab.refused && !tab.home) {
                val signedIn = remember(tab, tab.url) { googleSignedIn() }
                PageNote(
                    "Google Drive refused this download",
                    if (signedIn) "You're signed in, so it's the file itself: Google limits how often it can be downloaded, usually for a day. Try again later."
                    else "You aren't signed in here. With a Google account it often still works.",
                    Modifier.align(Alignment.BottomCenter),
                ) {
                    TextButton(onClick = { tab.refused = false }) { Text("Close") }
                    if (signedIn) TextButton(onClick = { tab.refused = false; tab.web?.reload() }) { Text("Try again") }
                    else TextButton(onClick = { val from = tab.shown; tab.refused = false; go(driveSignIn(from)) }) { Text("Sign in") }
                }
            } else Unit
        }
    }
    if (showFound) TaskSheet("Files on this page", "Tap one to download it", { showFound = false }) {
        val found = tab.found.toList().asReversed()
        LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            itemsIndexed(found) { i, u ->
                val name = com.filex.app.core.download.DownloadNames.guess(u, null, null)
                JoinedAction(Icons.Rounded.Download, name, Uri.parse(u).host.orEmpty(), i == 0, i == found.lastIndex) {
                    showFound = false
                    pending = PageDownload(u, name, headersFor(u, null, tab.web))
                }
            }
        }
    }

    if (showTabs) TabsSheet(
        tabs, current,
        onPick = { i -> if (tabs.getOrNull(i) === offered) offered = null; current = i; showTabs = false; save() },
        onClose = { closeTab(it) },
        onNew = { showTabs = false; newTab() },
        onCloseAll = { pageFile = null; offered = null; tabs.toList().forEach { t -> t.web?.let(::destroyWeb) }; tabs.clear(); tabs.add(BrowserTab(System.nanoTime(), "")); current = 0; showTabs = false; save() },
        onDismiss = { showTabs = false },
    )

    if (showHistory) HistorySheet(
        history,
        onOpen = { url -> showHistory = false; go(url) },
        onRemove = { e -> history = history - e; prefs.edit().putString("history", history.joinToString("\n")).apply() },
        onClearAll = { history = emptyList(); prefs.edit().remove("history").apply() },
        onDismiss = { showHistory = false },
    )
    if (confirmClear) AlertDialog(
        onDismissRequest = { confirmClear = false },
        icon = { Icon(Icons.Rounded.DeleteSweep, null) },
        title = { Text("Clear browsing data?") },
        text = { Text("Closes all tabs and deletes history, cookies, site data and cache. Your downloads stay.") },
        confirmButton = {
            TextButton(onClick = {
                confirmClear = false
                pageFile = null; offered = null
                tabs.toList().forEach { t -> t.web?.let { it.clearHistory(); it.clearCache(true); destroyWeb(it) } }
                tabs.clear(); tabs.add(BrowserTab(System.nanoTime(), "")); current = 0
                seenRequests.clear()
                graph.downloads.clearSavedLogins()
                // Cookies and site data live in Android's web engine: say so if it can't be reached right now.
                val siteData = runCatching {
                    CookieManager.getInstance().removeAllCookies(null); CookieManager.getInstance().flush()
                    android.webkit.WebStorage.getInstance().deleteAllData()
                    android.webkit.WebViewDatabase.getInstance(context).clearHttpAuthUsernamePassword()
                }.isSuccess
                history = emptyList(); prefs.edit().remove("history").remove("recent").remove("tabs").apply()
                save()
                Intents.toast(context, if (siteData) "Browsing data cleared"
                    else "History and tabs cleared. Cookies and site data weren't: Android's web engine isn't available right now")
            }) { Text("Clear") }
        },
        dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
    )

    pageFile?.let { pf ->
        AlertDialog(
            onDismissRequest = { pageFile = null },
            title = { Text("Save this file?") },
            text = { Text("${pf.name}\n\nThe page made this file itself. It will be saved to Download.", maxLines = 6, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                TextButton(onClick = {
                    pageFile = null
                    if (pf.url.startsWith("data:")) scope.launch {
                        val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { saveDataUrl(context, pf.url, pf.name) } }
                        r.fold({ savedFile = it }, { Intents.toast(context, "Couldn't save: ${it.message}") })
                    } else {
                        val key = blobJobs.start(pf.name)
                        pf.web.evaluateJavascript(blobFetchJs(pf.url, key), null)
                        Intents.toast(context, "Saving…")
                    }
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { pageFile = null }) { Text("Cancel") } },
        )
    }
    pending?.let { p -> AddDownloadDialog(p.url, { pending = null }, { pending = null; Intents.toast(context, "Downloading…") }, p.headers, p.name) }
    linkMenu?.let { link ->
        InfoSheet({ linkMenu = null }) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(52.dp).clip(RoundedCornerShape(18.dp)).background(cs.primaryContainer), contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Link, null, tint = cs.onPrimaryContainer) }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(Uri.parse(link).host?.removePrefix("www.") ?: "Link", style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(link, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            BalancedGrid {
                GridAction("Open", { linkMenu = null; go(link) }, icon = Icons.Rounded.OpenInBrowser)
                GridAction("New tab", { linkMenu = null; newTab(link, tab) }, icon = Icons.Rounded.Add)
                GridAction("Copy link", { linkMenu = null; Intents.copyText(context, "link", link); Intents.toast(context, "Link copied") }, icon = Icons.Rounded.ContentCopy)
                GridAction("Download", { linkMenu = null; pending = PageDownload(link, null, headersFor(link, null, tab.web)) }, icon = Icons.Rounded.Download)
            }
        }
    }
}

/** Takes a WebView off screen first, then destroys it once the current frame is done (never while attached). */
private fun destroyWeb(w: WebView) {
    runCatching { w.stopLoading() }
    (w.parent as? android.view.ViewGroup)?.removeView(w)
    android.os.Handler(android.os.Looper.getMainLooper()).post { runCatching { w.destroy() } }
}

/** A blob:/data: file offered by a page. */
private class PageFile(val url: String, val name: String, val web: WebView)

/** A name for a file the page suggested: no folders, no hidden/".." names, no control characters. */
internal fun safeFileName(raw: String?, fallback: String = "download.bin"): String {
    val n = (raw ?: "").substringAfterLast('/').substringAfterLast('\\')
        .filter { it >= ' ' && it != '\u007f' }.trim().trimStart('.', ' ').trim()
    return com.filex.app.util.FileNames.fit(n.take(180)).let { if (it.isBlank() || it == "." || it == "..") fallback else it }
}

private fun downloadDir() = java.io.File(com.filex.app.core.fs.StorageRoots.internal, "Download").apply { mkdirs() }

/** data: links are decoded here (base64 or percent-encoded text). */
private fun saveDataUrl(ctx: android.content.Context, url: String, name: String): java.io.File {
    if (url.length > 120_000_000) throw java.io.IOException("too big to save from the page")
    val comma = url.indexOf(',')
    if (comma < 0) throw java.io.IOException("not a valid data link")
    val meta = url.substring(5, comma)
    val payload = url.substring(comma + 1)
    val bytes = if (meta.endsWith(";base64", true)) android.util.Base64.decode(payload, android.util.Base64.DEFAULT)
    else Uri.decode(payload).toByteArray()
    val dir = downloadDir()
    val tmp = java.io.File(dir, ".$name.${System.nanoTime()}.filex-part")
    try {
        tmp.writeBytes(bytes)
        val dest = com.filex.app.core.teledrive.DriveTasks.freeName(dir, name)
        if (!tmp.renameTo(dest)) throw java.io.IOException("couldn't save $name")
        android.media.MediaScannerConnection.scanFile(ctx, arrayOf(dest.path), null, null)
        return dest
    } catch (e: Throwable) {
        tmp.delete(); throw e
    }
}

/** Reads a blob in 1 MB pieces and hands them to FilexBlob with the one-time key (big files never sit in memory whole). */
private fun blobFetchJs(url: String, key: String): String =
    "(async function(){const K='$key';try{const r=await fetch(" + org.json.JSONObject.quote(url) + ");const b=await r.blob();const C=1048576;" +
        "for(let i=0;i<b.size;i+=C){const u=new Uint8Array(await b.slice(i,i+C).arrayBuffer());let s='';" +
        "for(let j=0;j<u.length;j+=32768){s+=String.fromCharCode.apply(null,u.subarray(j,j+32768));}" +
        "if(!FilexBlob.part(K,btoa(s)))return;}FilexBlob.done(K);}catch(e){FilexBlob.fail(K,String(e));}})()"

/** Saves the user agreed to: one-time key → temp file in Download, renamed when complete. */
private class BlobJobs(private val ctx: android.content.Context) {
    private class Job(val name: String, val tmp: java.io.File) { var out: java.io.OutputStream? = null; var total = 0L }
    /** Keys whose save was stopped for being over the size cap (so the page handler can tell the user). */
    val tooBig: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val jobs = java.util.concurrent.ConcurrentHashMap<String, Job>()

    fun start(name: String): String {
        val key = java.util.UUID.randomUUID().toString().replace("-", "")
        jobs[key] = Job(name, java.io.File(downloadDir(), ".$name.$key.filex-part"))
        return key
    }

    fun has(key: String) = jobs.containsKey(key)

    /** False = not a save the user confirmed (or writing failed): the page stops. */
    fun part(key: String, b64: String): Boolean {
        val j = jobs[key] ?: return false
        // The page sends pieces of about 1 MB; a huge one would fill the memory before its size could be counted.
        if (b64.length > 24 * 1024 * 1024) { tooBig += key; fail(key); return false }
        return runCatching {
            val o = j.out ?: java.io.BufferedOutputStream(java.io.FileOutputStream(j.tmp), 1 shl 20).also { j.out = it }
            val bytes = android.util.Base64.decode(b64, android.util.Base64.DEFAULT)
            j.total += bytes.size
            if (j.total > 2L * 1024 * 1024 * 1024) { tooBig += key; fail(key); return false }
            o.write(bytes)
            true
        }.getOrElse { fail(key); false }
    }

    fun done(key: String): java.io.File? {
        val j = jobs.remove(key) ?: return null
        return runCatching {
            (j.out ?: java.io.FileOutputStream(j.tmp)).close()
            val dest = com.filex.app.core.teledrive.DriveTasks.freeName(downloadDir(), j.name)
            if (!j.tmp.renameTo(dest)) throw java.io.IOException("rename failed")
            android.media.MediaScannerConnection.scanFile(ctx, arrayOf(dest.path), null, null)
            dest
        }.getOrElse { j.tmp.delete(); null }
    }

    fun fail(key: String): Boolean {
        val j = jobs.remove(key) ?: return false
        runCatching { j.out?.close() }
        j.tmp.delete()
        return true
    }

    fun abortAll() { jobs.keys.toList().forEach { fail(it) } }
}

/**
 * An intent: / market: / mailto: … link from a web page, made safe to start. Like Chrome: the target is
 * whatever app normally opens such links (no explicit component or selector, BROWSABLE only), with no
 * permission grants. Otherwise a page could make filex open its own internal screens, or hand another app
 * read access to any file filex can read (its private data included) through filex's file provider.
 */
private fun safeExternalIntent(ctx: android.content.Context, u: Uri): Intent? = runCatching {
    when (u.scheme?.lowercase()) {
        "mailto", "tel", "sms", "smsto", "geo", "market", "intent" -> {}
        else -> return null
    }
    val i = if (u.scheme.equals("intent", true)) Intent.parseUri(u.toString(), Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, u)
    val grants = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
        Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
    i.flags = i.flags and grants.inv()
    // Only "view this link": no SEND / CALL / other actions a page could pick through an intent: link.
    if (i.action == null) i.action = Intent.ACTION_VIEW else if (i.action != Intent.ACTION_VIEW) return null
    val fallback = i.getStringExtra("browser_fallback_url")
    i.replaceExtras(null as android.os.Bundle?)
    if (fallback != null) i.putExtra("browser_fallback_url", fallback)
    i.addCategory(Intent.CATEGORY_BROWSABLE)
    i.component = null
    i.selector = null
    i.clipData = null
    if (i.`package` == ctx.packageName) return null
    when (i.data?.scheme?.lowercase()) { "file", "content", "javascript", "data", "blob", "filesystem", "chrome", "about", "view-source" -> return null }
    i
}.getOrNull()

/** Something about the page, over its lower edge, with what can be done about it. */
@Composable
private fun PageNote(title: String, text: String, modifier: Modifier, buttons: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(24.dp), color = cs.secondaryContainer, tonalElevation = 3.dp, shadowElevation = 6.dp,
        modifier = modifier.padding(12.dp).fillMaxWidth(),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 6.dp)) {
            Text(title, style = MaterialTheme.typography.labelLarge, color = cs.onSecondaryContainer)
            Text(text, style = MaterialTheme.typography.bodySmall, color = cs.onSecondaryContainer, maxLines = 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(end = 8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, content = buttons)
        }
    }
}

/** New tab: an empty page (over the background picture, if one is set). Search from the address bar. */
@Composable
private fun HomePage() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val faint = if (com.filex.app.ui.common.WallpaperState.path.isEmpty()) 0.12f else 0.45f
        Text("filex", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface.copy(alpha = faint))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HistorySheet(entries: List<String>, onOpen: (String) -> Unit, onRemove: (String) -> Unit, onClearAll: () -> Unit, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    var q by remember { mutableStateOf("") }
    val shown = entries.filter { q.isBlank() || it.contains(q, ignoreCase = true) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("History", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (entries.isNotEmpty()) TextButton(onClick = onClearAll) { Text("Clear all") }
        }
        FilledField(
            q, { q = it }, singleLine = true, placeholder = { Text("Search history") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
            shape = MaterialTheme.shapes.extraLarge, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
        )
        if (shown.isEmpty()) Text(if (entries.isEmpty()) "No history yet" else "Nothing matches", color = cs.onSurfaceVariant, modifier = Modifier.padding(24.dp))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp)) {
            items(shown, key = { it }) { e ->
                val (time, url, title) = e.split('|', limit = 3)
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { onOpen(url) }.padding(start = 10.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(title.ifBlank { url }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                        Text((Uri.parse(url).host ?: url) + " · " + com.filex.app.util.Format.date(time.toLongOrNull() ?: 0L),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                    }
                    IconButton(onClick = { onRemove(e) }) { Icon(Icons.Rounded.Close, "Remove", Modifier.size(18.dp)) }
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(8.dp))
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TabsSheet(
    tabs: List<BrowserTab>, current: Int, onPick: (Int) -> Unit, onClose: (BrowserTab) -> Unit,
    onNew: () -> Unit, onCloseAll: () -> Unit, onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("${tabs.size} ${if (tabs.size == 1) "tab" else "tabs"}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onCloseAll) { Text("Close all") }
            FilledTonalButton(onClick = onNew) { Icon(Icons.Rounded.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("New tab") }
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 480.dp), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(tabs.size, key = { tabs[it].id }) { i ->
                val t = tabs[i]
                Surface(
                    onClick = { onPick(i) }, shape = RoundedCornerShape(18.dp),
                    color = if (i == current) cs.secondaryContainer else cs.surfaceContainerHigh,
                ) {
                    Row(Modifier.fillMaxWidth().padding(start = 14.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (t.home) Icons.Rounded.Home else Icons.Rounded.Language, null, tint = cs.primary)
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(if (t.home) "Home" else t.title.ifEmpty { Uri.parse(t.url).host ?: t.url }, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
                            if (!t.home) Text(Uri.parse(t.url).host ?: t.url, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        }
                        IconButton(onClick = { onClose(t) }) { Icon(Icons.Rounded.Close, "Close tab") }
                    }
                }
            }
        }
        Spacer(Modifier.navigationBarsPadding().height(8.dp))
    }
}

@Composable
private fun AdBlockSheet(ab: com.filex.app.core.download.AdBlock, host: String?, onDismiss: () -> Unit, onChanged: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(ab.enabled) }
    var auto by remember { mutableStateOf(ab.autoUpdate) }
    var allowHere by remember { mutableStateOf(ab.isAllowedSite(host)) }
    var status by remember { mutableStateOf(listStatus(ab)) }
    var busy by remember { mutableStateOf(false) }
    val works = on && !allowHere
    InfoSheet(onDismiss) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(52.dp).clip(RoundedCornerShape(18.dp)).background(if (works) cs.primaryContainer else cs.surfaceContainerHighest), contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.Shield, null, tint = if (works) cs.onPrimaryContainer else cs.onSurfaceVariant) }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text("Ad blocker", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(if (!on) "Off" else if (allowHere) "Off on this site" else "On", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            JoinedRow(Icons.Rounded.Block, "Block ads and trackers", "On every page you open here", first = true, last = host == null, on = on, onClick = { on = !on; ab.enabled = on; onChanged() })
            if (host != null) JoinedRow(
                Icons.Rounded.Public, "Allow ads on this site", host.removePrefix("www."), first = false, last = true, on = allowHere, enabled = on,
                onClick = { allowHere = !allowHere; ab.setAllowedSite(host, allowHere); onChanged() },
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            JoinedRow(Icons.Rounded.EventRepeat, "Update the list every week", null, first = true, last = false, on = auto, onClick = { auto = !auto; ab.autoUpdate = auto })
            JoinedAction(Icons.Rounded.Refresh, if (busy) "Updating…" else "Update the list now", status, first = false, last = true, enabled = !busy) {
                busy = true
                scope.launch { status = runCatching { ab.update() }.fold({ listStatus(ab) }, { "Update failed: ${it.message}" }); busy = false }
            }
        }
    }
}

private fun listStatus(ab: com.filex.app.core.download.AdBlock) =
    "%,d blocked domains · ".format(ab.count) +
        (if (ab.updatedAt == 0L) "built-in list (not downloaded yet)" else "updated " + com.filex.app.util.Format.fullDate(ab.updatedAt))

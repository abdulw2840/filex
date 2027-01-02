package com.filex.app.ui.viewer

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import com.filex.app.core.fs.PathUtils
import com.filex.app.util.Intents
import java.io.File
import java.io.FileInputStream
import java.util.UUID

/**
 * Office / ODF / RTF documents shown by the Paperwren renderers bundled in assets/viewer
 * (built from viewer-web/ by CI). Everything is served from inside the app through
 * WebViewAssetLoader: the page can reach its own assets and the one document, nothing else
 * (no network, no file:// access). The viewer's own bar is the screen's bar, coloured with
 * filex's Material You scheme, so it reads as part of filex.
 */
@SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
fun WebDocumentViewer(path: String, onClose: () -> Unit) {
    val context = LocalContext.current
    val cs = com.filex.app.ui.theme.LocalSolid.current
    val exit by rememberUpdatedState(onClose)
    val locateFn by rememberUpdatedState(com.filex.app.ui.common.LocalLocate.current)
    val locatable = com.filex.app.ui.common.rememberLocatable(path)
    var web by remember { mutableStateOf<WebView?>(null) }
    /** Android ended the viewer's renderer (true = crashed, false = memory): show that instead of a dead page. */
    var gone by remember { mutableStateOf<Boolean?>(null) }
    val token = remember(path) { UUID.randomUUID().toString() }
    val url = remember(path, cs) { viewerUrl(path, token, cs) }
    // The colours are baked into the URL: when the theme changes, reload the viewer with the new ones.
    var loadedUrl by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(url, web) {
        val w = web ?: return@LaunchedEffect
        if (loadedUrl != null && loadedUrl != url) { loadedUrl = url; w.setBackgroundColor(cs.surface.toArgb()); w.loadUrl(url) }
    }
    val activity = androidx.activity.compose.LocalActivity.current
    val setImmersive: (Boolean) -> Unit = remember(activity) {
        { on ->
            activity?.window?.let { win ->
                val c = androidx.core.view.WindowCompat.getInsetsController(win, win.decorView)
                c.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (on) c.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
                else c.show(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            }
        }
    }
    // Leaving the viewer always gives the system bars back.
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { setImmersive(false) } }

    BackHandler {
        val w = web
        if (w == null) exit()
        // Let the viewer close its own sheets/dialogs first; only then leave the screen.
        else w.evaluateJavascript("(window.__paperwrenHandleBack ? window.__paperwrenHandleBack() : false) === true") { handled ->
            if (handled != "true") exit()
        }
    }

    Box(Modifier.fillMaxSize().background(cs.surface).systemBarsPadding().imePadding()) {
        gone?.let { crashed -> com.filex.app.ui.common.PageStopped(crashed = crashed, what = "document", onReload = { gone = null }) }
        if (gone == null) com.filex.app.ui.common.NeedsWebEngine {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    val file = File(path)
                    val loader = WebViewAssetLoader.Builder()
                        .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(ctx))
                        .addPathHandler("/doc/") { p ->
                            if (p == token && file.canRead()) WebResourceResponse(
                                // The size lets the viewer refuse a file too big for it, instead of running out of memory on it.
                                "application/octet-stream", null, 200, "OK", mapOf("Content-Length" to file.length().toString()), FileInputStream(file),
                            )
                            else WebResourceResponse("text/plain", "utf-8", 404, "Not found", emptyMap(), "".byteInputStream())
                        }
                        .build()
                    val main = Handler(Looper.getMainLooper())
                    WebView(ctx).apply {
                        // Must be MATCH_PARENT: AndroidView defaults to WRAP_CONTENT, and a wrap-content WebView
                        // reports 0 for CSS viewport heights (100vh / 100dvh), which collapsed the viewer's
                        // menus and sheets to nothing (only the dimmed backdrop showed).
                        layoutParams = android.view.ViewGroup.LayoutParams(
                            android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        setBackgroundColor(cs.surface.toArgb())
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
                            // The page sizes text itself; Android's font-size setting would only enlarge
                            // the text (not the layout) and push it out of place.
                            textZoom = 100
                            setSupportZoom(false)
                            builtInZoomControls = false
                            mediaPlaybackRequiresUserGesture = true
                        }
                        addJavascriptInterface(object {
                            @JavascriptInterface fun close() { main.post { exit() } }
                            @JavascriptInterface fun share() { main.post { Intents.share(ctx, listOf(path)) } }
                            @JavascriptInterface fun openWith() { main.post { Intents.open(ctx, path, forceChooser = true) } }
                            @JavascriptInterface fun failed(message: String) { /* the page shows the message itself */ }

                            /** Print the page (the viewer's print stylesheet leaves only the document) with Android's print service. */
                            @JavascriptInterface fun printPage(jobName: String): Boolean {
                                main.post {
                                    val w = web ?: return@post
                                    val pm = ctx.getSystemService(android.content.Context.PRINT_SERVICE) as? android.print.PrintManager ?: return@post
                                    val name = jobName.ifBlank { PathUtils.name(path) }
                                    runCatching { pm.print(name, w.createPrintDocumentAdapter(name), android.print.PrintAttributes.Builder().build()) }
                                }
                                return true
                            }

                            /** "Show in folder" is offered only for real files (not temporary copies). */
                            @JavascriptInterface fun canLocate(): Boolean = locatable && locateFn != null
                            @JavascriptInterface fun locate() { main.post { locateFn?.invoke(path) } }

                            /** Viewer full screen / slide show: hide or restore the status and navigation bars. */
                            @JavascriptInterface fun immersive(on: Boolean) { main.post { setImmersive(on) } }
                        }, "filexHost")
                        webViewClient = object : WebViewClient() {
                            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                                val u = request.url
                                if (u.host == WebViewAssetLoader.DEFAULT_DOMAIN) return loader.shouldInterceptRequest(u)
                                if (u.scheme == "blob" || u.scheme == "data") return null
                                // Offline sandbox: nothing outside the app is ever fetched.
                                return WebResourceResponse("text/plain", "utf-8", 403, "Blocked", emptyMap(), "".byteInputStream())
                            }

                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val u = request.url
                                // On the app's own domain only the viewer itself may be (re)loaded.
                                if (u.host == WebViewAssetLoader.DEFAULT_DOMAIN) return u.path?.startsWith("/assets/viewer/") != true
                                // Only a link that was tapped: a document can't open pages (or call home with them) by itself.
                                if (!request.hasGesture()) return true
                                if (u.scheme in setOf("http", "https", "mailto", "tel")) {
                                    com.filex.app.util.Intents.start(ctx, Intent(Intent.ACTION_VIEW, u).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }
                                return true
                            }

                            // Not handled, a renderer crash (or Android taking its memory back) would close the whole app.
                            override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                                gone = detail.didCrash()
                                return true
                            }
                        }
                        loadUrl(url)
                        loadedUrl = url
                        web = this
                    }
                },
                onRelease = { it.removeJavascriptInterface("filexHost"); it.destroy(); web = null },
            )
        }
    }
}

private fun hex(c: Color) = "%06x".format(c.toArgb() and 0xFFFFFF)

private fun viewerUrl(path: String, token: String, cs: ColorScheme): String {
    val b = Uri.Builder().scheme("https").authority(WebViewAssetLoader.DEFAULT_DOMAIN).path("/assets/viewer/filex.html")
        .appendQueryParameter("name", PathUtils.name(path))
        .appendQueryParameter("src", "/doc/$token")
        .appendQueryParameter("dark", if (cs.surface.luminance() < 0.5f) "1" else "0")
    mapOf(
        "surface" to cs.surface, "surfaceLow" to cs.surfaceContainerLow, "surfaceMid" to cs.surfaceContainer,
        "surfaceHigh" to cs.surfaceContainerHigh, "outlineVariant" to cs.outlineVariant, "outline" to cs.outline,
        "onSurface" to cs.onSurface, "onSurfaceVariant" to cs.onSurfaceVariant, "primary" to cs.primary,
        "onPrimary" to cs.onPrimary, "primaryContainer" to cs.primaryContainer, "error" to cs.error,
    ).forEach { (k, v) -> b.appendQueryParameter(k, hex(v)) }
    return b.build().toString()
}

/** Formats handled by the bundled Paperwren viewer. */
object WebDocumentFormats {
    val extensions = setOf(
        "docx", "docm", "dotx", "dotm", "doc", "dot", "odt", "ott", "rtf",
        "pptx", "pptm", "ppsx", "ppsm", "potx", "potm", "ppt", "pps", "pot", "odp", "otp",
        "xlsx", "xlsm", "xltx", "xltm", "xls", "xlt", "ods", "ots",
    )
}

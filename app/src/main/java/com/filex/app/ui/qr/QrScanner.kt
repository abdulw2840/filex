package com.filex.app.ui.qr

import androidx.compose.material3.FilledTonalButton
import com.filex.app.ui.common.wallpaper
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.FlashOff
import androidx.compose.material.icons.rounded.FlashOn
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import com.filex.app.ui.common.Surface
import androidx.compose.material3.Text
import com.filex.app.ui.common.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.filex.app.FilexApp
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.pdf.PdfTools
import com.filex.app.core.qr.QrReader
import com.filex.app.ui.common.FilePickerDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.Executors

/**
 * Reads a QR code with the camera, or from a picture. [accept] gets its text and says what's wrong with it (shown,
 * and scanning goes on), or null when it's taken: the caller then leaves this page. Nothing is recorded or sent.
 */
@Composable
fun QrScanner(title: String, hint: String, onClose: () -> Unit, accept: (String) -> String?) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val activity = LocalActivity.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val graph = (context.applicationContext as FilexApp).graph
    fun granted() = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    val controller = remember { LifecycleCameraController(context) }
    var allowed by remember { mutableStateOf(granted()) }
    var refused by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var cameraError by remember { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    var torch by remember { mutableStateOf(false) }
    var hasTorch by remember { mutableStateOf(false) }
    var taken by remember { mutableStateOf(false) }
    val check by rememberUpdatedState(accept)

    fun found(text: String) {
        if (taken) return
        val why = check(text)
        if (why == null) { taken = true; haptic.performHapticFeedback(HapticFeedbackType.LongPress) } else problem = why
    }

    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> allowed = ok; refused = !ok }
    /** Root or Shizuku allows the camera without a question (scanning was just asked for); otherwise Android asks. */
    fun request() {
        scope.launch {
            withContext(Dispatchers.IO) { com.filex.app.core.apps.AutoGrant.grant(context.packageName, com.filex.app.core.apps.AutoGrant.Key.CAMERA) }
            if (granted()) { allowed = true; refused = false } else ask.launch(Manifest.permission.CAMERA)
        }
    }
    LaunchedEffect(Unit) { if (!allowed) request() }
    // Allowed meanwhile in Android's settings.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { if (granted()) { allowed = true; refused = false } }
    // Android turns the light off when filex leaves the screen: the button must not say it's still on.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (torch) { torch = false; runCatching { controller.enableTorch(false) } } }
    // What was wrong with a code stays readable for a moment, then the hint comes back.
    LaunchedEffect(problem) { if (problem != null) { delay(4_000); problem = null } }

    if (picking) FilePickerDialog(
        graph.fs, StorageRoots.internal, qrPictures, multiple = false,
        title = "Choose a picture of the code", onDismiss = { picking = false }, memoryKey = "qr.scan",
    ) { picked ->
        picking = false
        val path = picked.firstOrNull() ?: return@FilePickerDialog
        scope.launch {
            val read = withContext(Dispatchers.IO) { runCatching { readQrPicture(context, graph.fs, path) } }
            val text = read.getOrNull()
            if (text != null) found(text)
            else problem = read.exceptionOrNull()?.let { "Couldn't open that picture: ${it.message}" } ?: "No QR code found in that picture"
        }
    }

    Scaffold(
        containerColor = Color.Black,
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = { Text(title) },
                actions = {
                    if (allowed && hasTorch) IconButton(onClick = { torch = !torch; runCatching { controller.enableTorch(torch) } }) {
                        Icon(if (torch) Icons.Rounded.FlashOn else Icons.Rounded.FlashOff, if (torch) "Turn the light off" else "Turn the light on")
                    }
                    IconButton(onClick = { picking = true }) { Icon(Icons.Rounded.Image, "Scan from a picture") }
                },
                // The page is black around the camera, whatever the theme: the bar keeps a colour its icons can be read on.
                colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(
                    containerColor = com.filex.app.ui.theme.LocalSolid.current.run { if (com.filex.app.ui.theme.LocalLook.current.glass) surfaceContainerLow else surface },
                ),
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (allowed && cameraError == null) {
                CameraFrames(controller, onReady = { hasTorch = it }, onError = { cameraError = it }, onText = ::found)
                Finder()
                Surface(
                    color = com.filex.app.ui.theme.LocalSolid.current.run { if (problem != null) errorContainer else surfaceContainerHigh },
                    contentColor = MaterialTheme.colorScheme.run { if (problem != null) onErrorContainer else onSurface },
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(16.dp).fillMaxWidth(),
                ) {
                    Text(problem ?: hint, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
                }
            } else Surface(Modifier.fillMaxSize().wallpaper(), color = com.filex.app.ui.common.wallpaperContainer(MaterialTheme.colorScheme.surface)) {
                Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.spacedBy(14.dp, Alignment.CenterVertically), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(Icons.Rounded.PhotoCamera, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
                    Text(
                        cameraError ?: "filex needs the camera to scan the code. It's only used while this page is open, and nothing is saved or sent.",
                        style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                    )
                    if (cameraError == null) Button(onClick = {
                        // Refused for good: Android doesn't show its question again, only its settings can change it.
                        if (refused && activity != null && !activity.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
                            com.filex.app.util.Intents.start(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                        } else request()
                    }) { Text("Allow the camera") }
                    FilledTonalButton(onClick = { picking = true }) { Icon(Icons.Rounded.Image, null); Spacer(Modifier.width(8.dp)); Text("Use a picture instead") }
                    problem?.let { Text(it, color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center) }
                }
            }
        }
    }
}

/** The live picture; every frame is looked at for a code, one at a time (frames that come meanwhile are skipped). */
@Composable
private fun CameraFrames(controller: LifecycleCameraController, onReady: (torch: Boolean) -> Unit, onError: (String) -> Unit, onText: (String) -> Unit) {
    val owner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val text by rememberUpdatedState(onText)
    DisposableEffect(controller, owner) {
        val worker = Executors.newSingleThreadExecutor()
        val main = ContextCompat.getMainExecutor(context)
        controller.setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
        controller.imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
        // Enough detail for a full address and login in the code, also from arm's length.
        controller.imageAnalysisResolutionSelector = ResolutionSelector.Builder()
            .setResolutionStrategy(ResolutionStrategy(Size(1280, 720), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
        controller.setImageAnalysisAnalyzer(worker) { frame ->
            val t = try { fromFrame(frame) } finally { frame.close() }
            // One last frame can still be under way when the page closes.
            if (t != null) main.execute { if (!worker.isShutdown) text(t) }
        }
        controller.initializationFuture.addListener({
            // The page was closed while the camera was still getting ready: it must not start now.
            if (worker.isShutdown) return@addListener
            val failed = runCatching {
                controller.initializationFuture.get()
                controller.cameraSelector = when {
                    controller.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> CameraSelector.DEFAULT_BACK_CAMERA
                    controller.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) -> CameraSelector.DEFAULT_FRONT_CAMERA
                    else -> throw IllegalStateException("none")
                }
                controller.bindToLifecycle(owner)
            }.isFailure
            if (failed) onError("The camera can't be used right now (another app may have it). You can use a picture of the code instead.")
            else onReady(context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH))
        }, main)
        onDispose {
            runCatching { controller.clearImageAnalysisAnalyzer() }
            runCatching { controller.unbind() }
            worker.shutdown()
        }
    }
    AndroidView(
        factory = { c ->
            PreviewView(c).apply {
                // A normal view, not a separate window layer: the frame drawn over it stays in place.
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                scaleType = PreviewView.ScaleType.FILL_CENTER
                this.controller = controller
            }
        },
        onRelease = { it.controller = null },
        modifier = Modifier.fillMaxSize().background(Color.Black),
    )
}

/** Dims everything but a square in the middle. The whole picture is searched all the same. */
@Composable
private fun Finder() {
    val accent = MaterialTheme.colorScheme.primary
    Canvas(Modifier.fillMaxSize()) {
        val side = minOf(size.width, size.height) * 0.7f
        val at = Offset((size.width - side) / 2, (size.height - side) * 0.42f)
        val r = CornerRadius(28.dp.toPx())
        val hole = Path().apply { addRoundRect(RoundRect(at.x, at.y, at.x + side, at.y + side, r)) }
        clipPath(hole, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = 0.5f)) }
        drawPath(hole, accent, style = Stroke(3.dp.toPx()))
    }
}

private fun fromFrame(frame: ImageProxy): String? {
    val plane = frame.planes.firstOrNull() ?: return null
    val b = plane.buffer
    b.rewind()
    val luma = ByteArray(b.remaining())
    b.get(luma)
    return QrReader.fromFrame(luma, plane.rowStride, frame.width, frame.height)
}

/** Kinds of pictures a code can be read from. */
internal val qrPictures = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif", "gif")

/**
 * The same for any file filex can show: one that only root, Shizuku or a server can read is copied into the cache first.
 * Null = no code in it; throws when it can't be read.
 */
internal fun readQrPicture(context: android.content.Context, fs: com.filex.app.core.fs.FileSystem, path: String): String? {
    val f = File(path)
    if (!com.filex.app.core.fs.RemotePaths.isInside(path) && f.canRead()) return readQrPicture(f)
    val copy = File.createTempFile("qr", "." + f.extension, context.cacheDir)
    try {
        fs.openRead(path).use { input ->
            copy.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > 64L * 1024 * 1024) throw java.io.IOException("it's too big")
                    out.write(buf, 0, n)
                }
            }
        }
        return readQrPicture(copy)
    } finally {
        copy.delete()
    }
}

/** A code in a big photo is often found more easily in a smaller copy, and the other way round for a small one. */
internal fun readQrPicture(f: File): String? {
    for (side in listOf(2048, 1024, 512)) {
        val b = PdfTools.decodeSampled(f, side) ?: return null
        val text = try {
            val soft = if (b.config == android.graphics.Bitmap.Config.ARGB_8888) b else b.copy(android.graphics.Bitmap.Config.ARGB_8888, false)
            val px = IntArray(soft.width * soft.height)
            soft.getPixels(px, 0, soft.width, 0, 0, soft.width, soft.height)
            QrReader.fromPixels(px, soft.width, soft.height).also { if (soft !== b) soft.recycle() }
        } finally {
            b.recycle()
        }
        if (text != null) return text
    }
    return null
}

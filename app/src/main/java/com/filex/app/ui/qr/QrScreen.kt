package com.filex.app.ui.qr

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.widthIn
import com.filex.app.ui.common.ButtonText
import com.filex.app.ui.common.pageScroll
import com.filex.app.ui.common.showSaved
import com.filex.app.ui.common.wallpaper
import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Message
import androidx.compose.material.icons.rounded.ContactPhone
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Interests
import androidx.compose.material.icons.rounded.Email
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Phone
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.QrCodeScanner
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import com.filex.app.ui.common.FilledField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import com.filex.app.ui.common.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import com.filex.app.ui.common.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.FilexApp
import com.filex.app.core.fs.PathUtils
import com.filex.app.core.fs.StorageRoots
import com.filex.app.core.pdf.PdfTools
import com.filex.app.core.qr.EyeShape
import com.filex.app.core.qr.ModuleShape
import com.filex.app.core.qr.QrFields
import com.filex.app.core.qr.QrPayload
import com.filex.app.core.qr.QrRenderer
import com.filex.app.core.qr.QrStyle
import com.filex.app.core.qr.QrType
import com.filex.app.ui.common.FilePickerDialog
import com.filex.app.ui.common.FolderPickerDialog
import com.filex.app.util.Format
import com.filex.app.util.Intents
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private data class Palette(val name: String, val fg: Color, val bg: Color)

private val palettes = listOf(
    Palette("Classic", Color(0xFF111111), Color.White),
    Palette("Indigo", Color(0xFF1E3A8A), Color(0xFFF0F4FF)),
    Palette("Emerald", Color(0xFF065F46), Color(0xFFECFDF5)),
    Palette("Crimson", Color(0xFF881337), Color(0xFFFFF1F2)),
    Palette("Violet", Color(0xFF4C1D95), Color(0xFFF5F3FF)),
    Palette("Amber", Color(0xFF78350F), Color(0xFFFFFBEB)),
    Palette("Midnight", Color(0xFFE2E8F0), Color(0xFF0F172A)),
    Palette("Rose", Color(0xFFBE185D), Color(0xFFFDF2F8)),
    Palette("Ocean", Color(0xFF0369A1), Color(0xFFF0F9FF)),
    Palette("Forest", Color(0xFF166534), Color(0xFFF7FEE7)),
)


internal fun QrType.icon(): ImageVector = when (this) {
    QrType.TEXT -> Icons.Rounded.TextFields; QrType.URL -> Icons.Rounded.Link; QrType.WIFI -> Icons.Rounded.Wifi
    QrType.CONTACT -> Icons.Rounded.ContactPhone; QrType.EMAIL -> Icons.Rounded.Email; QrType.PHONE -> Icons.Rounded.Phone
    QrType.SMS -> Icons.AutoMirrored.Rounded.Message; QrType.LOCATION -> Icons.Rounded.LocationOn; QrType.EVENT -> Icons.Rounded.Event
}

private enum class Picker { LOGO, FOLDER, CODE }

/** The studio's pages, under the preview. */
private enum class Part { CONTENT, COLOURS, SHAPE, SAVE }

/** The studio as it was left, for when another page (the server form) covers it for a while. */
private class Draft(
    val type: QrType, val fields: QrFields, val style: QrStyle, val logo: File?, val sizePx: Int, val outDir: String, val outName: String,
    val scan: Scanned?, val asForm: Boolean,
)

/** [page]: may name a picture to read a code from, and keeps the work while the studio is covered. */
@Composable
fun QrScreen(page: com.filex.app.ui.Screen.Qr, onServer: (String) -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val fs = (context.applicationContext as FilexApp).graph.fs
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }

    val left = remember { page.draft as? Draft }
    var type by remember { mutableStateOf(left?.type ?: QrType.URL) }
    var f by remember { mutableStateOf(left?.fields ?: QrFields()) }
    var style by remember { mutableStateOf(left?.style ?: QrStyle()) }
    var logo by remember { mutableStateOf(left?.logo) }
    var sizePx by remember { mutableStateOf(left?.sizePx ?: 1024) }
    var outDir by remember { mutableStateOf(left?.outDir ?: com.filex.app.util.Outputs.dir(com.filex.app.util.Outputs.QR).path) }
    var outName by remember { mutableStateOf(left?.outName ?: "qr_code") }
    // The code that was read last, and whether one the form can't fully hold is in the form all the same.
    var scan by remember { mutableStateOf(left?.scan) }
    var asForm by remember { mutableStateOf(left?.asForm ?: false) }
    var scanning by remember { mutableStateOf(false) }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { page.draft = Draft(type, f, style, logo, sizePx, outDir, outName, scan, asForm) } }
    var picker by remember { mutableStateOf<Picker?>(null) }
    var part by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(Part.CONTENT) }

    val payload = QrPayload.build(type, f)
    val problem = QrPayload.problem(type, f)
    val logoBmp by produceState<Bitmap?>(null, logo) { value = logo?.let { withContext(Dispatchers.IO) { PdfTools.decodeSampled(it, 512) } } }
    val effectiveStyle = style
    val preview by produceState<Result<Bitmap>?>(null, payload, effectiveStyle, logoBmp) {
        if (payload == null) { value = null; return@produceState }
        delay(120) // let typing settle
        value = withContext(Dispatchers.Default) { runCatching { QrRenderer.bitmap(payload, effectiveStyle, 720, logoBmp) } }
    }

    fun say(msg: String) { scope.launch { snackbar.showSnackbar(msg) } }
    val locate = com.filex.app.ui.common.LocalLocate.current

    /** A read code goes into the form, ready to change. One the form can't fully hold stays text, so nothing is lost. */
    fun take(text: String) {
        val s = Scanned(text, type, f)
        scan = s; asForm = false
        if (s.read.whole) { type = s.read.type; f = s.read.fields } else { type = QrType.TEXT; f = QrFields(text = text) }
    }
    fun readPicture(file: File) {
        scope.launch {
            val read = withContext(Dispatchers.IO) { runCatching { readQrPicture(context, fs, file.path) } }
            val text = read.getOrNull()
            if (!text.isNullOrBlank()) take(text)
            else say(read.exceptionOrNull()?.let { "Couldn't open ${file.name}: ${it.message}" } ?: "No QR code found in ${file.name}")
        }
    }
    androidx.compose.runtime.LaunchedEffect(Unit) { if (left == null) page.picture?.let { readPicture(File(it)) } }

    if (scanning) {
        QrScanner(title = "Scan a code", hint = "Point the camera at any QR code: you can use it, change it and save it again", onClose = { scanning = false }) { text ->
            if (text.isBlank()) "That code is empty" else { take(text); scanning = false; null }
        }
        return
    }

    /** Renders at full size off the main thread; every failure becomes a message, never a crash. */
    fun export(svg: Boolean, share: Boolean) {
        val data = payload ?: return say("Fill in the fields first")
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val name = outName.trim().removeSuffix(".png").removeSuffix(".svg").ifEmpty { "qr_code" }
                    PathUtils.validateName(name)?.let { throw IllegalArgumentException(it) }
                    // Each share gets its own folder (the receiving app may still be reading an earlier one);
                    // only shares older than an hour are cleaned up.
                    val dir = if (share) {
                        val root = File(context.cacheDir, "share").apply { mkdirs() }
                        val cutoff = System.currentTimeMillis() - 3_600_000L
                        root.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { if (it.isDirectory) it.deleteRecursively() else it.delete() }
                        File(root, "qr-${System.currentTimeMillis()}-${(1000..9999).random()}").apply { mkdirs() }
                    } else File(outDir)
                    if (!dir.isDirectory) throw IllegalArgumentException(if (share) "Couldn't prepare the image to share" else "Folder doesn't exist: $outDir")
                    val file = if (share) File(dir, "$name.${if (svg) "svg" else "png"}") else PdfTools.unique(dir, "$name.${if (svg) "svg" else "png"}")
                    if (svg) file.writeText(QrRenderer.svg(data, effectiveStyle))
                    else {
                        val bmp = QrRenderer.bitmap(data, effectiveStyle, sizePx, logoBmp)
                        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                        bmp.recycle()
                    }
                    file
                }
            }
            res.onSuccess { file -> if (share) Intents.share(context, listOf(file.path)) else scope.launch { snackbar.showSaved("Saved ${file.name} in ${StorageRoots.shown(file.parent.orEmpty())}", file.path, locate) } }
                .onFailure { say(it.message ?: "Couldn't save") }
        }
    }

    Scaffold(
        modifier = Modifier.wallpaper(), containerColor = com.filex.app.ui.common.wallpaperContainer(),
        snackbarHost = { com.filex.app.ui.common.FxSnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = {
                    Column {
                        Text("QR studio")
                        Text("Scan, edit, design · offline", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                actions = {
                    IconButton(enabled = payload != null, onClick = { payload?.let { Intents.copyText(context, "QR content", it, secret = type == QrType.WIFI) } }) { Icon(Icons.Rounded.ContentCopy, "Copy content") }
                    IconButton(enabled = payload != null && preview?.isSuccess == true, onClick = { export(svg = false, share = true) }) { Icon(Icons.Rounded.Share, "Share") }
                },
            )
        },
    ) { padding -> com.filex.app.ui.common.UnderTray(padding) { rest ->
        val wide = com.filex.app.ui.common.wideWindow()
        // Beside the rest the code is no larger than what's on the screen at once.
        val tall = with(androidx.compose.ui.platform.LocalDensity.current) { (androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp() - 300.dp).coerceIn(150.dp, 420.dp) }
        val code: @Composable ColumnScope.() -> Unit = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReadButton(Icons.Rounded.QrCodeScanner, "Scan a code", "With the camera", Modifier.weight(1f)) { scanning = true }
                ReadButton(Icons.Rounded.Image, "Read a picture", "From a file", Modifier.weight(1f)) { picker = Picker.CODE }
            }
            scan?.let { s ->
                ScannedCard(
                    s, asForm,
                    onForm = { form -> asForm = form; if (form) { type = s.read.type; f = s.read.fields } else { type = QrType.TEXT; f = QrFields(text = s.text) } },
                    onServer = onServer,
                    onUndo = { type = s.typeBefore; f = s.fieldsBefore; scan = null },
                    onDismiss = { scan = null }, say = ::say,
                )
            }
            PreviewCard(preview, payload, style, type, problem, if (wide) tall else null, onSave = { svg -> export(svg = svg, share = false) }, onShare = { export(svg = false, share = true) })
        }
        val form: @Composable ColumnScope.() -> Unit = {
            val current = palettes.firstOrNull { it.fg.toArgb() == style.fg && it.bg.toArgb() == style.bg && style.eye == null }
            com.filex.app.ui.common.MorphTabs(
                listOf(
                    com.filex.app.ui.common.MorphTab(Part.CONTENT, Icons.Rounded.EditNote, "Content", type.label, "Content"),
                    com.filex.app.ui.common.MorphTab(Part.COLOURS, Icons.Rounded.Palette, "Colors", current?.name ?: "Custom", "Colors"),
                    com.filex.app.ui.common.MorphTab(Part.SHAPE, Icons.Rounded.Interests, "Shape", style.module.label, "Shape"),
                    com.filex.app.ui.common.MorphTab(Part.SAVE, Icons.Rounded.Save, "Save", "$sizePx px", "Save"),
                ),
                part, { part = it }, fill = true,
            )
            if (part == Part.CONTENT) Card("What it holds") {
                // Nine kinds as an even 3 × 3 of tiles.
                com.filex.app.ui.common.ActionTiles(QrType.entries.map { t -> com.filex.app.ui.common.TileOption(t, t.icon(), t.label) }, type, columns = 3) { type = it }
                ContentForm(type, f) { f = it }
            }
            if (part == Part.COLOURS) Card("Colors") {
                // Ready-made pairs as two even rows; the one in use is outlined and named below.
                com.filex.app.ui.common.BalancedGrid(columns = (palettes.size + 1) / 2) {
                    palettes.forEach { p ->
                        val sel = p == current
                        Box(contentAlignment = Alignment.Center) {
                            Box(
                                Modifier.size(46.dp).clip(RoundedCornerShape(14.dp)).background(p.bg)
                                    .border(if (sel) 3.dp else 1.dp, if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))
                                    .clickable { style = style.copy(fg = p.fg.toArgb(), bg = p.bg.toArgb(), eye = null) },
                                contentAlignment = Alignment.Center,
                            ) { Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(p.fg)) }
                        }
                    }
                }
                Text(current?.name ?: "Custom colors", Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                // Three buttons (2 + 1 wide), each showing its colour; tap → colour picker.
                com.filex.app.ui.common.BalancedGrid {
                    com.filex.app.ui.common.ColorButton("Dots", style.fg) { style = style.copy(fg = it) }
                    com.filex.app.ui.common.ColorButton("Corner eyes", style.eye ?: style.fg) { style = style.copy(eye = it) }
                    com.filex.app.ui.common.ColorButton("Background", style.bg) { style = style.copy(bg = it) }
                }
                com.filex.app.ui.common.FxSwitchRow("Transparent background", "PNG and SVG", style.transparentBg) { style = style.copy(transparentBg = it) }
            }
            if (part == Part.SHAPE) Card("Shape") {
                Label("Dots")
                com.filex.app.ui.common.OptionGrid(ModuleShape.entries.map { it to it.label }, style.module) { style = style.copy(module = it) }
                Label("Corner eyes")
                com.filex.app.ui.common.OptionGrid(EyeShape.entries.map { it to it.label }, style.eyeShape) { style = style.copy(eyeShape = it) }
                Label("Scan reliability (stronger = still scans when scratched or covered)")
                com.filex.app.ui.common.OptionGrid(
                    listOf(ErrorCorrectionLevel.L to "Basic", ErrorCorrectionLevel.M to "Normal", ErrorCorrectionLevel.Q to "Strong", ErrorCorrectionLevel.H to "Max"),
                    style.ecc,
                ) { style = style.copy(ecc = it) }
                Label("Border around the code: ${style.quiet}")
                Slider(style.quiet.toFloat(), { style = style.copy(quiet = kotlin.math.round(it).toInt()) }, valueRange = 0f..6f, steps = 5)
            }
            if (part == Part.SHAPE) Card("Logo & caption") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Image, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(10.dp))
                    Text(logo?.name ?: "No center logo", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    if (logo != null) TextButton(onClick = { logo = null }) { Text("Remove") }
                    FilledTonalButton(onClick = { picker = Picker.LOGO }) { Text(if (logo == null) "Add" else "Change") }
                }
                if (logo != null) Text("A logo needs Max scan reliability, so it is switched on automatically.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FilledField(style.caption, { style = style.copy(caption = it.take(48)) }, singleLine = true, label = { Text("Caption under the code (optional)") }, modifier = Modifier.fillMaxWidth())
            }
            if (part == Part.SAVE) Card("Where and how big") {
                Label("PNG size")
                com.filex.app.ui.common.OptionGrid(listOf(512 to "Small · 512 px", 1024 to "Medium · 1024 px", 2048 to "Large · 2048 px"), sizePx) { sizePx = it }
                FilledField(outName, { outName = it }, singleLine = true, label = { Text("File name") }, modifier = Modifier.fillMaxWidth())
                com.filex.app.ui.common.FolderRow(StorageRoots.shown(outDir), { picker = Picker.FOLDER })
                Text("SVG leaves out the center logo and draws Liquid and Leaf shapes as dots and rounded corners. Use PNG for the exact look.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val frame = Modifier.padding(rest).consumeWindowInsets(rest).imePadding().fillMaxSize()
        val end = 40.dp + com.filex.app.ui.common.LocalTrayRoom.current
        if (wide) Row(frame.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f).pageScroll().padding(top = 8.dp, bottom = end), verticalArrangement = Arrangement.spacedBy(12.dp), content = code)
            Column(Modifier.weight(1.15f).pageScroll().padding(top = 8.dp, bottom = end), verticalArrangement = Arrangement.spacedBy(12.dp), content = form)
        } else Column(frame.pageScroll().padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = end), verticalArrangement = Arrangement.spacedBy(12.dp)) { code(); form() }
    } }

    when (picker) {
        Picker.LOGO -> FilePickerDialog(fs, outDir, setOf("png", "jpg", "jpeg", "webp"), false, "Choose logo", onDismiss = { picker = null }, memoryKey = "qr.logo") {
            logo = it.firstOrNull()?.let(::File); picker = null
        }
        Picker.FOLDER -> FolderPickerDialog(fs, outDir, onDismiss = { picker = null }, memoryKey = "qr.save") { outDir = it; picker = null }
        Picker.CODE -> FilePickerDialog(fs, StorageRoots.internal, qrPictures, false, "Choose a picture of the code", onDismiss = { picker = null }, memoryKey = "qr.scan") {
            picker = null; it.firstOrNull()?.let { p -> readPicture(File(p)) }
        }
        null -> Unit
    }
}

/** The two ways to read a code that already exists. */
@Composable
private fun ReadButton(icon: ImageVector, title: String, hint: String, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(24.dp), color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer, modifier = modifier) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(26.dp))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                com.filex.app.ui.common.WholeText(title, MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold))
                Text(hint, style = MaterialTheme.typography.labelSmall, color = cs.onSecondaryContainer.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

/** What a phone does when it scans one. */
private fun QrType.does() = when (this) {
    QrType.TEXT -> "Shows your text when scanned"
    QrType.URL -> "Opens a website when scanned"
    QrType.WIFI -> "Joins your Wi-Fi when scanned"
    QrType.CONTACT -> "Saves a contact when scanned"
    QrType.EMAIL -> "Starts an email when scanned"
    QrType.PHONE -> "Calls a number when scanned"
    QrType.SMS -> "Starts a message when scanned"
    QrType.LOCATION -> "Opens a place on the map when scanned"
    QrType.EVENT -> "Adds an event when scanned"
}

@Composable
private fun PreviewCard(preview: Result<Bitmap>?, payload: String?, style: QrStyle, type: QrType, problem: String?, most: androidx.compose.ui.unit.Dp?, onSave: (Boolean) -> Unit, onShare: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    // Hero: the code on its own card, what kind it is, and the save buttons right under it.
    Surface(shape = RoundedCornerShape(32.dp), color = cs.primaryContainer, contentColor = cs.onPrimaryContainer, modifier = Modifier.fillMaxWidth()) {
      Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(16.dp)).background(cs.primary), contentAlignment = Alignment.Center) {
                Icon(type.icon(), null, tint = cs.onPrimary)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(type.label, style = MaterialTheme.typography.titleLarge, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Text(if (payload == null) type.does() else "Ready · ${Format.count(payload.length, "character")}", style = MaterialTheme.typography.labelLarge, color = cs.onPrimaryContainer.copy(alpha = 0.8f))
            }
        }
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            val bmp = preview?.getOrNull()
            val boxBg = if (style.transparentBg) Color(0xFFE5E7EB) else Color(style.bg)
            // Messages on the preview follow its background, so they stay readable on dark colour pairs.
            val lightBox = boxBg.luminance() > 0.5f
            val errorText = if (lightBox) Color(0xFFB3261E) else Color(0xFFF2B8B5)
            val hintText = if (lightBox) Color(0xFF4B5563) else Color(0xFFD1D5DB)
            Box(
                (if (most != null) Modifier.widthIn(max = most).fillMaxWidth() else Modifier.fillMaxWidth(0.78f)).aspectRatio(if (bmp != null) bmp.width.toFloat() / bmp.height else 1f)
                    .clip(RoundedCornerShape(24.dp)).background(boxBg),
                contentAlignment = Alignment.Center,
            ) {
                when {
                    bmp != null -> Image(bmp.asImageBitmap(), "QR preview", Modifier.fillMaxSize())
                    preview?.isFailure == true -> Text(
                        // Stronger codes hold less: the same text can still fit a plainer one.
                        if (style.ecc == ErrorCorrectionLevel.L) "Too much content for a QR code" else "Too much content for this scan reliability. Choose Basic under Shape, or shorten it",
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center, color = errorText, modifier = Modifier.padding(16.dp))
                    else -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Rounded.QrCode2, null, Modifier.size(72.dp), tint = hintText)
                        Text(if (payload == null) (problem ?: "Fill in the details below") else "Drawing…", color = hintText, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(horizontal = 12.dp))
                    }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            androidx.compose.material3.Button(
                onClick = { onSave(false) }, enabled = payload != null && preview?.isSuccess == true, modifier = Modifier.weight(1f),
                colors = com.filex.app.ui.common.heroButtonColors().let { off -> androidx.compose.material3.ButtonDefaults.buttonColors(disabledContainerColor = off.disabledContainerColor, disabledContentColor = off.disabledContentColor) }, contentPadding = PaddingValues(horizontal = 12.dp)) { ButtonText("Save PNG") }
            androidx.compose.material3.Button(onClick = { onSave(true) }, enabled = payload != null && preview?.isSuccess == true, modifier = Modifier.weight(1f), colors = com.filex.app.ui.common.heroButtonColors(), contentPadding = PaddingValues(horizontal = 12.dp)) { ButtonText("SVG") }
            androidx.compose.material3.Button(onClick = onShare, enabled = payload != null && preview?.isSuccess == true, modifier = Modifier.weight(1f), colors = com.filex.app.ui.common.heroButtonColors(), contentPadding = PaddingValues(horizontal = 12.dp)) { ButtonText("Share") }
        }
      }
    }
}

@Composable
private fun ContentForm(type: QrType, f: QrFields, set: (QrFields) -> Unit) {
    var reveal by remember { mutableStateOf(false) }
    @Composable
    fun field(value: String, label: String, kb: KeyboardType = KeyboardType.Text, lines: Int = 1, password: Boolean = false, on: (String) -> Unit) =
        FilledField(
            value, on, label = { Text(label) }, singleLine = lines == 1,
            // Starts as one line and grows with the text (up to a limit, then scrolls).
            minLines = 1, maxLines = if (lines == 1) 1 else 10,
            keyboardOptions = KeyboardOptions(keyboardType = kb),
            visualTransformation = if (password && !reveal) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
            trailingIcon = if (!password) null else { {
                IconButton(onClick = { reveal = !reveal }) { Icon(if (reveal) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (reveal) "Hide the password" else "Show the password") }
            } },
            modifier = Modifier.fillMaxWidth(),
        )
    when (type) {
        QrType.TEXT -> field(f.text, "Text", lines = 4) { set(f.copy(text = it)) }
        QrType.URL -> field(f.url, "Website address", KeyboardType.Uri) { set(f.copy(url = it)) }
        QrType.WIFI -> {
            field(f.ssid, "Network name (SSID)") { set(f.copy(ssid = it)) }
            if (f.wifiSecurity != "nopass") field(f.wifiPassword, "Password", KeyboardType.Password, password = true) { set(f.copy(wifiPassword = it)) }
            com.filex.app.ui.common.OptionGrid(listOf("WPA" to "WPA/WPA2/3", "WEP" to "WEP", "nopass" to "Open"), if (f.wifiSecurity == "SAE") "WPA" else f.wifiSecurity) { set(f.copy(wifiSecurity = it)) }
            com.filex.app.ui.common.FxSwitchRow("Hidden network", null, f.wifiHidden) { set(f.copy(wifiHidden = it)) }
        }
        QrType.CONTACT -> {
            field(f.name, "Full name") { set(f.copy(name = it)) }
            field(f.phone, "Phone", KeyboardType.Phone) { set(f.copy(phone = it)) }
            field(f.email, "Email", KeyboardType.Email) { set(f.copy(email = it)) }
            field(f.org, "Company") { set(f.copy(org = it)) }
            field(f.title, "Job title") { set(f.copy(title = it)) }
            field(f.website, "Website", KeyboardType.Uri) { set(f.copy(website = it)) }
            field(f.address, "Address") { set(f.copy(address = it)) }
            field(f.note, "Note") { set(f.copy(note = it)) }
        }
        QrType.EMAIL -> {
            field(f.email, "To", KeyboardType.Email) { set(f.copy(email = it)) }
            field(f.subject, "Subject") { set(f.copy(subject = it)) }
            field(f.body, "Message", lines = 3) { set(f.copy(body = it)) }
        }
        QrType.PHONE -> field(f.phone, "Phone number", KeyboardType.Phone) { set(f.copy(phone = it)) }
        QrType.SMS -> {
            field(f.phone, "Phone number", KeyboardType.Phone) { set(f.copy(phone = it)) }
            field(f.body, "Message", lines = 3) { set(f.copy(body = it)) }
        }
        QrType.LOCATION -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { field(f.lat, "Latitude", KeyboardType.Decimal) { set(f.copy(lat = it)) } }
                Box(Modifier.weight(1f)) { field(f.lon, "Longitude", KeyboardType.Decimal) { set(f.copy(lon = it)) } }
            }
            field(f.place, "Place name (optional)") { set(f.copy(place = it)) }
        }
        QrType.EVENT -> {
            field(f.eventTitle, "Title") { set(f.copy(eventTitle = it)) }
            field(f.eventStart, "Starts (2026-12-31 18:30)") { set(f.copy(eventStart = it)) }
            field(f.eventEnd, "Ends (optional)") { set(f.copy(eventEnd = it)) }
            field(f.eventLocation, "Location") { set(f.copy(eventLocation = it)) }
            field(f.eventNote, "Notes (optional)", lines = 3) { set(f.copy(eventNote = it)) }
        }
    }
}

@Composable
private fun Card(title: String, content: @Composable () -> Unit) = com.filex.app.ui.common.FxCard(title) { content() }

@Composable
private fun Label(t: String) = com.filex.app.ui.common.FxLabel(t)


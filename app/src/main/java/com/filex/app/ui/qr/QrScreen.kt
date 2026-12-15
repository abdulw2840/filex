package com.filex.app.ui.qr

import android.graphics.Bitmap
import android.graphics.Color as AColor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.filex.app.core.fs.StorageRoots
import com.filex.app.util.Intents
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class QrType(val label: String) { TEXT("Text"), URL("Link"), WIFI("Wi-Fi"), PHONE("Phone"), EMAIL("Email"), SMS("SMS") }

private fun esc(s: String) = s.replace("\\", "\\\\").replace(";", "\\;").replace(",", "\\,").replace(":", "\\:").replace("\"", "\\\"")

object QrCodes {
    /** zxing matrix -> crisp bitmap (1 px per module + quiet zone; scaled without smoothing in UI). */
    fun render(content: String, size: Int = 1024): Bitmap {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 2, EncodeHintType.CHARACTER_SET to "UTF-8")
        val m = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, size, size, hints)
        val px = IntArray(m.width * m.height) { i -> if (m.get(i % m.width, i / m.width)) AColor.BLACK else AColor.WHITE }
        return Bitmap.createBitmap(px, m.width, m.height, Bitmap.Config.ARGB_8888)
    }
}

@Composable
fun QrScreen(onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var type by remember { mutableStateOf(QrType.TEXT) }
    var a by remember { mutableStateOf("") }
    var b by remember { mutableStateOf("") }
    var wifiSecurity by remember { mutableStateOf("WPA") }

    val content = when (type) {
        QrType.TEXT -> a
        QrType.URL -> a.trim().let { if (it.isEmpty() || it.contains("://")) it else "https://$it" }
        QrType.WIFI -> if (a.isBlank()) "" else "WIFI:T:${if (b.isEmpty()) "nopass" else wifiSecurity};S:${esc(a)};P:${esc(b)};;"
        QrType.PHONE -> a.trim().let { if (it.isEmpty()) "" else "tel:$it" }
        QrType.EMAIL -> a.trim().let { if (it.isEmpty()) "" else "mailto:$it" + if (b.isNotEmpty()) "?subject=${android.net.Uri.encode(b)}" else "" }
        QrType.SMS -> a.trim().let { if (it.isEmpty()) "" else "SMSTO:$it:$b" }
    }
    val bitmap by produceState<Bitmap?>(null, content) {
        if (content.isEmpty()) { value = null; return@produceState }
        delay(150) // debounce typing
        value = withContext(Dispatchers.Default) { runCatching { QrCodes.render(content) }.getOrNull() }
    }

    fun save(share: Boolean) {
        val bmp = bitmap ?: return
        scope.launch {
            val file = withContext(Dispatchers.IO) {
                val dir = if (share) File(context.cacheDir, "qr").apply { mkdirs() }
                else File("${StorageRoots.internal}/filex/qr").apply { mkdirs() }
                File(dir, "qr_${System.currentTimeMillis()}.png").also { f -> f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            }
            if (share) Intents.share(context, listOf(file.path)) else snackbar.showSnackbar("Saved to ${file.path}")
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = { Text("QR code generator") },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(QrType.entries) { t -> FilterChip(type == t, { type = t; a = ""; b = "" }, label = { Text(t.label) }) }
            }
            Box(
                Modifier.padding(horizontal = 32.dp).widthIn(max = 320.dp).fillMaxWidth().aspectRatio(1f)
                    .clip(RoundedCornerShape(28.dp)).background(Color.White),
                contentAlignment = Alignment.Center,
            ) {
                val bmp = bitmap
                if (bmp != null) Image(bmp.asImageBitmap(), "QR code", Modifier.fillMaxSize().padding(12.dp), filterQuality = FilterQuality.None)
                else Text("Type something to make a QR code", color = Color.Gray, modifier = Modifier.padding(24.dp))
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val (la, lb) = when (type) {
                    QrType.TEXT -> "Text" to null
                    QrType.URL -> "Link" to null
                    QrType.WIFI -> "Network name (SSID)" to "Password (empty = open)"
                    QrType.PHONE -> "Phone number" to null
                    QrType.EMAIL -> "Email address" to "Subject (optional)"
                    QrType.SMS -> "Phone number" to "Message"
                }
                OutlinedTextField(a, { a = it }, Modifier.fillMaxWidth(), label = { Text(la) }, minLines = if (type == QrType.TEXT) 3 else 1)
                if (lb != null) OutlinedTextField(b, { b = it }, Modifier.fillMaxWidth(), label = { Text(lb) }, singleLine = type != QrType.SMS)
                if (type == QrType.WIFI && b.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("WPA", "WEP").forEach { s -> FilterChip(wifiSecurity == s, { wifiSecurity = s }, label = { Text(if (s == "WPA") "WPA/WPA2/WPA3" else s) }) }
                }
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = { save(true) }, enabled = bitmap != null, modifier = Modifier.weight(1f)) { Text("Share") }
                    Button(onClick = { save(false) }, enabled = bitmap != null, modifier = Modifier.weight(1f)) { Text("Save PNG") }
                }
            }
        }
    }
}

package com.filex.app.ui.qr

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiNetworkSuggestion
import android.os.Build
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.core.net.ServerUrl
import com.filex.app.core.qr.QrFields
import com.filex.app.core.qr.QrParse
import com.filex.app.core.qr.QrPayload
import com.filex.app.core.qr.QrType
import com.filex.app.util.Intents
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/** A code that was read, and what the form held before it (for Undo). */
internal class Scanned(val text: String, val typeBefore: QrType, val fieldsBefore: QrFields) {
    val read: QrParse.Result = QrParse.parse(text)
    /** The login of a server or a shared phone. */
    val server: ServerUrl? = if (ServerUrl.looksLikeOne(text)) ServerUrl.parse(text) else null
    /** Copied without Android showing it on screen. */
    val secret get() = server?.password?.isNotEmpty() == true || read.type == QrType.WIFI || text.startsWith("otpauth", true)
}

/**
 * What a scanned code holds and what can be done with it. Nothing happens by itself: a link opens, a network is joined,
 * a number is dialled only when its button is tapped, with the full address shown first.
 */
@Composable
internal fun ScannedCard(s: Scanned, asForm: Boolean, onForm: (Boolean) -> Unit, onServer: (String) -> Unit, onUndo: () -> Unit, onDismiss: () -> Unit, say: (String) -> Unit) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val f = s.read.fields
    val addNetwork = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (Build.VERSION.SDK_INT >= 30 && r.resultCode == android.app.Activity.RESULT_OK) {
            val how = r.data?.getIntegerArrayListExtra(Settings.EXTRA_WIFI_NETWORK_RESULT_LIST)?.firstOrNull()
            say(
                when (how) {
                    Settings.ADD_WIFI_RESULT_ADD_OR_UPDATE_FAILED -> "Android couldn't save that network"
                    Settings.ADD_WIFI_RESULT_ALREADY_EXISTS -> "${f.ssid} is already saved on this phone"
                    else -> "Saved ${f.ssid}. Your phone joins it when it's in range"
                },
            )
        }
    }
    com.filex.app.ui.common.FxCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(16.dp)).background(cs.primary), contentAlignment = Alignment.Center) {
                Icon(if (s.server != null) Icons.Rounded.Dns else s.read.type.icon(), null, tint = cs.onPrimary)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Scanned", style = MaterialTheme.typography.labelMedium, color = cs.primary)
                Text(headline(s), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Hide this card") }
        }
        details(s).takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, maxLines = 6, overflow = TextOverflow.Ellipsis) }
        Text(
            when {
                s.read.whole -> "Its content is in the form below: change it, style it and save it as your own code."
                asForm -> "Only what the form has fields for is kept. The rest of the code is left out."
                else -> "It says more than the ${formName(s.read.type)} form has fields for, so it's kept word for word as text."
            },
            style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant,
        )
        action(s)?.let { (label, icon) ->
            Button(modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp), onClick = {
                when {
                    s.server != null -> onServer(s.text)
                    s.read.type == QrType.WIFI -> {
                        val intent = networkIntent(f)
                        if (intent == null || runCatching { addNetwork.launch(intent) }.isFailure) {
                            // Older Android (or a kind of network it doesn't take from apps): the password, and its Wi-Fi page.
                            if (f.wifiPassword.isNotEmpty()) Intents.copyText(context, "Wi-Fi password", f.wifiPassword, secret = true)
                            Intents.start(context, Intent(Settings.ACTION_WIFI_SETTINGS))
                        }
                    }
                    else -> hand(context, s, say)
                }
            }) { Icon(icon, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        }
        com.filex.app.ui.common.BalancedGrid {
            if (s.read.type == QrType.WIFI && f.wifiPassword.isNotEmpty())
                com.filex.app.ui.common.GridAction("Copy password", { Intents.copyText(context, "Wi-Fi password", f.wifiPassword, secret = true) }, icon = Icons.Rounded.ContentCopy)
            else com.filex.app.ui.common.GridAction("Copy", { Intents.copyText(context, "QR content", s.text, secret = s.secret) }, icon = Icons.Rounded.ContentCopy)
            com.filex.app.ui.common.GridAction("Undo", onUndo, icon = Icons.AutoMirrored.Rounded.Undo)
            if (!s.read.whole) com.filex.app.ui.common.GridAction(if (asForm) "Keep all of it as text" else "Use the ${formName(s.read.type)} form anyway", { onForm(!asForm) })
        }
    }
}

private fun formName(t: QrType) = if (t == QrType.SMS || t == QrType.WIFI) t.label else t.label.lowercase()

private fun headline(s: Scanned): String {
    val f = s.read.fields
    return when {
        s.server != null -> s.server.name.ifEmpty { "A server: ${s.server.host}" }
        s.text.startsWith("otpauth", true) -> "A two-step login code"
        else -> when (s.read.type) {
            // Where a link really goes: "https://bank.com@evil.example" leads to evil.example.
            QrType.URL -> "Link to " + (Uri.parse(s.text.trim()).host?.takeIf { it.isNotEmpty() } ?: "another app")
            QrType.WIFI -> "Wi-Fi: ${f.ssid}"
            QrType.CONTACT -> f.name.ifEmpty { "Contact" }
            QrType.EMAIL -> "Email to ${f.email}"
            QrType.PHONE -> f.phone
            QrType.SMS -> "Message to ${f.phone}"
            QrType.LOCATION -> f.place.ifEmpty { "Location" }
            QrType.EVENT -> f.eventTitle
            QrType.TEXT -> "Text"
        }
    }
}

/** The rest of it in plain words. Passwords are never shown here. */
private fun details(s: Scanned): String {
    val f = s.read.fields
    fun lines(vararg v: String) = v.filter { it.isNotBlank() }.joinToString("\n")
    return when {
        s.server != null -> "${s.server.protocol.label} · ${s.server.host}:${s.server.port}" + if (s.server.password.isEmpty()) "" else " · login included"
        s.text.startsWith("otpauth", true) -> "Whoever has it can make your login codes. Open it in your authenticator app."
        else -> when (s.read.type) {
            QrType.URL, QrType.TEXT -> s.text.trim()
            QrType.WIFI -> lines(
                when { f.wifiSecurity == "nopass" -> "Open network, no password"; f.wifiPassword.isEmpty() -> "Password not in the code"; else -> "Password included" },
                if (f.wifiHidden) "Hidden network" else "",
            )
            QrType.CONTACT -> lines(f.phone, f.email, listOf(f.title, f.org).filter { it.isNotBlank() }.joinToString(", "), f.website, f.address)
            QrType.EMAIL -> lines(f.subject, f.body)
            QrType.SMS -> f.body
            QrType.PHONE -> ""
            QrType.LOCATION -> "${f.lat}, ${f.lon}"
            QrType.EVENT -> lines(listOf(f.eventStart, f.eventEnd).filter { it.isNotBlank() }.joinToString(" to "), f.eventLocation, f.eventNote)
        }
    }
}

private fun action(s: Scanned): Pair<String, ImageVector>? = when {
    s.server != null -> "Add this server" to Icons.Rounded.Dns
    else -> when (s.read.type) {
        QrType.TEXT -> null
        QrType.URL -> "Open link" to Icons.AutoMirrored.Rounded.OpenInNew
        QrType.WIFI -> "Join this network" to QrType.WIFI.icon()
        QrType.CONTACT -> "Save contact" to QrType.CONTACT.icon()
        QrType.EMAIL -> "Write the email" to QrType.EMAIL.icon()
        QrType.PHONE -> "Call" to QrType.PHONE.icon()
        QrType.SMS -> "Write the message" to QrType.SMS.icon()
        QrType.LOCATION -> "Show on the map" to QrType.LOCATION.icon()
        QrType.EVENT -> "Add to calendar" to QrType.EVENT.icon()
    }
}

/** Android's own "Save this network?" question; null where there is none. */
private fun networkIntent(f: QrFields): Intent? {
    if (Build.VERSION.SDK_INT < 30 || f.wifiSecurity == "WEP") return null
    return runCatching {
        val n = WifiNetworkSuggestion.Builder().setSsid(f.ssid).setIsHiddenSsid(f.wifiHidden)
        when (f.wifiSecurity) { "WPA" -> n.setWpa2Passphrase(f.wifiPassword); "SAE" -> n.setWpa3Passphrase(f.wifiPassword) }
        Intent(Settings.ACTION_WIFI_ADD_NETWORKS).putParcelableArrayListExtra(Settings.EXTRA_WIFI_NETWORK_LIST, arrayListOf(n.build()))
    }.getOrNull()
}

/** Hands the content to the app that knows what to do with it; that app shows it before anything is saved, sent or called. */
private fun hand(context: Context, s: Scanned, say: (String) -> Unit) {
    val f = s.read.fields
    val intent = when (s.read.type) {
        QrType.URL -> Intent(Intent.ACTION_VIEW, Uri.parse(s.text.trim()).normalizeScheme()).addCategory(Intent.CATEGORY_BROWSABLE)
        QrType.PHONE -> Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", f.phone, null))
        QrType.SMS -> Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", f.phone, null)).putExtra("sms_body", f.body)
        QrType.EMAIL -> Intent(Intent.ACTION_SENDTO, Uri.parse(if (s.text.trim().startsWith("mailto:", true)) s.text.trim() else QrPayload.build(QrType.EMAIL, f).orEmpty()).normalizeScheme())
        QrType.LOCATION -> Intent(Intent.ACTION_VIEW, Uri.parse(QrPayload.build(QrType.LOCATION, f).orEmpty()))
        QrType.CONTACT -> if (s.read.whole || !s.text.trim().startsWith("BEGIN:VCARD", true)) contact(f) else {
            // More than one number, a photo, a birthday: the contacts app gets the whole card.
            val path = runCatching {
                val dir = File(File(context.cacheDir, "share"), "qr-${System.currentTimeMillis()}").apply { mkdirs() }
                File(dir, "contact.vcf").apply { writeText(s.text.trim()) }.path
            }.getOrNull() ?: return say("Couldn't prepare the contact")
            return Intents.open(context, path, mimeOverride = "text/x-vcard")
        }
        QrType.EVENT -> event(f)
        QrType.WIFI, QrType.TEXT -> return
    }
    Intents.start(context, intent)
}

private fun contact(f: QrFields) = Intent(Intent.ACTION_INSERT).setType(ContactsContract.Contacts.CONTENT_TYPE).apply {
    fun put(key: String, v: String) { if (v.isNotBlank()) putExtra(key, v) }
    put(ContactsContract.Intents.Insert.NAME, f.name)
    put(ContactsContract.Intents.Insert.PHONE, f.phone)
    put(ContactsContract.Intents.Insert.EMAIL, f.email)
    put(ContactsContract.Intents.Insert.COMPANY, f.org)
    put(ContactsContract.Intents.Insert.JOB_TITLE, f.title)
    put(ContactsContract.Intents.Insert.POSTAL, f.address)
    put(ContactsContract.Intents.Insert.NOTES, f.note)
    if (f.website.isNotBlank()) putParcelableArrayListExtra(
        ContactsContract.Intents.Insert.DATA,
        arrayListOf(ContentValues().apply {
            put(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Website.CONTENT_ITEM_TYPE)
            put(ContactsContract.CommonDataKinds.Website.URL, f.website)
        }),
    )
}

private fun event(f: QrFields) = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI).apply {
    putExtra(CalendarContract.Events.TITLE, f.eventTitle)
    if (f.eventLocation.isNotBlank()) putExtra(CalendarContract.Events.EVENT_LOCATION, f.eventLocation)
    if (f.eventNote.isNotBlank()) putExtra(CalendarContract.Events.DESCRIPTION, f.eventNote)
    val allDay = f.eventStart.isNotBlank() && ':' !in f.eventStart
    fun at(v: String): Long? = runCatching {
        if (':' in v) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).parse(v)?.time
        // Whole days are counted in UTC by calendars.
        else SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(v)?.time
    }.getOrNull()
    at(f.eventStart)?.let { putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, it) }
    at(f.eventEnd)?.let { putExtra(CalendarContract.EXTRA_EVENT_END_TIME, it) }
    if (allDay) putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, true)
}

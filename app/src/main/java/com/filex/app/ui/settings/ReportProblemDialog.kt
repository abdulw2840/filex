package com.filex.app.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.filex.app.BuildConfig
import com.filex.app.FilexApp
import com.filex.app.R
import com.filex.app.core.update.Updates
import com.filex.app.ui.common.BalancedGrid
import com.filex.app.ui.common.GridAction
import com.filex.app.util.CrashLog
import com.filex.app.util.Intents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** What a bug report needs, without anything about the user's files. */
private class Report(val device: String, val android: String, val access: String, val crash: String?) {
    fun text() = buildString {
        append("filex ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n")
        append("$android\n$device\n$access\n")
        if (crash != null) append("\n--- Last crash ---\n").append(crash.trim()).append('\n')
    }
}

/**
 * Settings → About → Report a problem: the report is built on the phone, shown in full, and only leaves it when
 * the user copies or shares it. "Open an issue" copies it first, then opens GitHub's bug form with the
 * version and phone already filled in.
 */
@Composable
fun ReportProblemDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var report by remember { mutableStateOf<Report?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(reload) {
        report = withContext(Dispatchers.IO) {
            val graph = (ctx.applicationContext as FilexApp).graph
            // Root is only asked about if it's switched on in filex (asking can pop the root manager's prompt).
            val root = graph.rootEnabled && runCatching { graph.root.isAvailable() }.getOrDefault(false)
            val shizuku = runCatching { com.filex.app.core.apps.RootShell.hasShizuku() }.getOrDefault(false)
            Report(
                device = "${Build.MANUFACTURER} ${Build.MODEL} · ${Build.SUPPORTED_ABIS.firstOrNull() ?: "?"}",
                android = "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
                access = "Root: ${if (root) "connected" else if (graph.rootEnabled) "on, not connected" else "off"} · Shizuku: ${if (shizuku) "connected" else "not connected"}",
                crash = CrashLog.lastKept(ctx),
            )
        }
    }
    val copied = stringResource(R.string.report_copied)
    val copiedOpen = stringResource(R.string.report_copied_open)
    val forgotten = stringResource(R.string.report_crash_forgotten)
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.BugReport, null) },
        title = { Text(stringResource(R.string.report_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.report_intro), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                val r = report
                Text(
                    r?.text()?.trimEnd() ?: stringResource(R.string.report_building),
                    fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 13.sp,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(16.dp)).background(cs.surfaceContainerHighest)
                        .verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(12.dp),
                )
                if (r != null && r.crash == null) Text(stringResource(R.string.report_no_crash), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                BalancedGrid {
                    GridAction(stringResource(R.string.report_copy), {
                        val t = r?.text() ?: return@GridAction
                        Intents.copyText(ctx, "filex report", t); status = copied
                    }, icon = Icons.Rounded.ContentCopy, enabled = r != null)
                    GridAction(stringResource(R.string.report_share), {
                        val t = r?.text() ?: return@GridAction
                        scope.launch {
                            val f = withContext(Dispatchers.IO) { runCatching { File(ctx.cacheDir, "share/filex-report.txt").apply { parentFile?.mkdirs(); writeText(t) } } }
                            f.onSuccess { Intents.share(ctx, listOf(it.path)) }
                                .onFailure { status = "Couldn't share: ${it.message ?: "the phone's storage may be full"}. Copy works." }
                        }
                    }, icon = Icons.Rounded.Share, enabled = r != null)
                    GridAction(stringResource(R.string.report_open_issue), {
                        val rep = r ?: return@GridAction
                        Intents.copyText(ctx, "filex report", rep.text())
                        status = copiedOpen
                        val url = Uri.parse("https://github.com/${Updates.REPO}/issues/new").buildUpon()
                            .appendQueryParameter("template", "bug_report.yml")
                            .appendQueryParameter("version", BuildConfig.VERSION_NAME)
                            .appendQueryParameter("device", rep.device)
                            .appendQueryParameter("android", rep.android)
                            .appendQueryParameter("access", rep.access)
                            .build()
                        Intents.start(ctx, Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }, icon = Icons.AutoMirrored.Rounded.OpenInNew, enabled = r != null)
                    if (r?.crash != null) GridAction(stringResource(R.string.report_forget_crash), {
                        scope.launch {
                            withContext(Dispatchers.IO) { CrashLog.forget(ctx) }
                            status = forgotten; reload++
                        }
                    }, icon = Icons.Rounded.DeleteOutline)
                }
                status?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = cs.primary) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.report_close)) } },
    )
}

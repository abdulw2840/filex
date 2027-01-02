package com.filex.app.ui.common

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
import androidx.compose.material.icons.rounded.BugReport
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Icon
import com.filex.app.ui.common.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.filex.app.util.CrashLog
import com.filex.app.util.Intents
import java.io.File

/** Shown once after a crash: the report can be copied or shared, then it's deleted. */
@Composable
fun CrashReportDialog() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var report by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { report = withContext(Dispatchers.IO) { CrashLog.pending(context) } }
    val text = report ?: return
    fun done() { report = null; scope.launch(Dispatchers.IO) { CrashLog.clear(context) } }
    AlertDialog(
        // A stray tap outside or Back only hides it for now; the report is deleted only after Copy, Share or Close.
        onDismissRequest = { report = null },
        icon = { Icon(Icons.Rounded.BugReport, null) },
        title = { Text("filex crashed last time") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Copy or share this report so the problem can be fixed.", style = MaterialTheme.typography.bodyMedium)
                Text(
                    text, fontFamily = FontFamily.Monospace, fontSize = 10.sp, lineHeight = 13.sp,
                    modifier = Modifier.weight(1f, fill = false).fillMaxWidth().heightIn(max = 300.dp).pane(RoundedCornerShape(16.dp), fieldColor())
                        .verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(12.dp),
                )
                BalancedGrid {
                    GridAction("Copy", { Intents.copyText(context, "filex crash", text); done() }, icon = Icons.Rounded.ContentCopy)
                    GridAction("Share", {
                        scope.launch {
                            // A full phone can't write the file: say so and keep the report (Copy still works).
                            val f = withContext(Dispatchers.IO) { runCatching { File(context.cacheDir, "share/filex-crash.txt").apply { parentFile?.mkdirs(); writeText(text) } } }
                            f.onSuccess { Intents.share(context, listOf(it.path)); done() }
                                .onFailure { Intents.toast(context, "Couldn't share: ${it.message ?: "the phone's storage may be full"}. Copy works.") }
                        }
                    }, icon = Icons.Rounded.Share)
                }
            }
        },
        confirmButton = { TextButton(onClick = ::done) { Text("Close") } },
    )
}

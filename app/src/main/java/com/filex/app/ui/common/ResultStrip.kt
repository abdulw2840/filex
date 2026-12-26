package com.filex.app.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Error
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.filex.app.ui.theme.motionEffects
import com.filex.app.ui.theme.motionSpatial

/** What a finished tool job says, shown right above the button that started it. */
class ToolResult(val key: Long, val ok: Boolean, val title: String, val detail: String? = null)

/**
 * The result of a tool job (saved, failed, cancelled) with its actions (Show, Open, Share), inside the bottom bar
 * just above the button that was tapped: it can't be hidden behind that button or behind a sheet. It slides in and
 * out on the theme's springs. [actions] lays its buttons out; nothing shows while [result] is null.
 */
@Composable
fun ResultStrip(result: ToolResult?, onDismiss: () -> Unit, actions: @Composable (ToolResult) -> Unit) {
    // Kept while it slides away, so the closing panel still shows what it said.
    var last by remember { mutableStateOf(result) }
    androidx.compose.runtime.SideEffect { if (result != null) last = result }
    AnimatedVisibility(
        result != null,
        enter = expandVertically(motionSpatial()) + fadeIn(motionEffects()),
        exit = shrinkVertically(motionSpatial()) + fadeOut(motionEffects()),
    ) {
        val r = result ?: last ?: return@AnimatedVisibility
        val cs = MaterialTheme.colorScheme
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = if (r.ok) cs.secondaryContainer else cs.errorContainer,
            contentColor = if (r.ok) cs.onSecondaryContainer else cs.onErrorContainer,
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
        ) {
            Column(Modifier.padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (r.ok) Icons.Rounded.CheckCircle else Icons.Rounded.Error, null, Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(r.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
                        r.detail?.let { Text(it, style = MaterialTheme.typography.labelSmall, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                    }
                    IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Close") }
                }
                Column(Modifier.padding(end = 10.dp)) { actions(r) }
            }
        }
    }
}

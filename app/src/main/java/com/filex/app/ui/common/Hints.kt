package com.filex.app.ui.common

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.sin

/** Which tips were already shown (each is shown once, then dismissed with "Got it"). */
object Hints {
    const val VAULT = "vault"
    const val REORDER = "reorder"
    const val CYLINDER = "cylinder"

    private fun prefs(c: Context) = c.getSharedPreferences("hints", Context.MODE_PRIVATE)
    fun seen(c: Context, key: String) = prefs(c).getBoolean(key, false)
    fun markSeen(c: Context, key: String) = prefs(c).edit().putBoolean(key, true).apply()
    /** Settings → "Show the tips again". */
    fun reset(c: Context) = prefs(c).edit().clear().apply()
}

enum class HintDemo { HOLD, DRAG, SWIPE }

/**
 * A small tip: a looping mini animation of the gesture, a title and one sentence. Shown once; "Got it"
 * dismisses it for good (Settings can bring all tips back).
 */
@Composable
fun HintCard(key: String, title: String, text: String, demo: HintDemo, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var gone by remember(key) { mutableStateOf(Hints.seen(ctx, key)) }
    val cs = MaterialTheme.colorScheme
    AnimatedVisibility(!gone, modifier, exit = fadeOut() + shrinkVertically(), enter = expandVertically()) {
        Surface(shape = RoundedCornerShape(24.dp), color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(start = 12.dp, end = 8.dp, top = 10.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                HintDemoBox(demo)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(text, style = MaterialTheme.typography.bodySmall, color = cs.onSecondaryContainer.copy(alpha = 0.85f))
                    TextButton(onClick = { Hints.markSeen(ctx, key); gone = true }) { Text("Got it") }
                }
            }
        }
    }
}

/** The looping picture. One cycle takes 2.6 s: finger moves in, does the gesture, then lifts. */
@Composable
private fun HintDemoBox(demo: HintDemo) {
    val cs = MaterialTheme.colorScheme
    val t by rememberInfiniteTransition(label = "hint").animateFloat(
        0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart), label = "t",
    )
    val ink = cs.onSecondaryContainer
    val accent = cs.primary
    Box(Modifier.size(width = 92.dp, height = 84.dp).clip(RoundedCornerShape(18.dp)).background(cs.secondaryContainer.copy(alpha = 0.6f))) {
        when (demo) {
            HintDemo.HOLD -> {
                // A word to press: the finger lands on it, a ring grows while it is held, then the finger lifts.
                val hold = ((t - 0.15f) / 0.6f).coerceIn(0f, 1f)
                Text(
                    "filex", Modifier.align(Alignment.Center).offset(x = (-4).dp), style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold, color = ink.copy(alpha = 0.9f),
                )
                Canvas(Modifier.matchParentSizeCompat()) {
                    if (hold > 0f && t < 0.78f) {
                        val c = Offset(size.width * 0.5f, size.height * 0.55f)
                        drawCircle(accent.copy(alpha = 0.55f * (1f - hold)), radius = 10.dp.toPx() + 26.dp.toPx() * hold, center = c, style = Stroke(3.dp.toPx()))
                        drawCircle(accent.copy(alpha = 0.25f), radius = 12.dp.toPx(), center = c)
                    }
                }
                val press = if (t in 0.1f..0.8f) 0.88f else 1f
                Icon(
                    Icons.Rounded.TouchApp, null, tint = ink,
                    modifier = Modifier.align(Alignment.Center).offset(x = 14.dp, y = 20.dp).size(34.dp).graphicsLayer { scaleX = press; scaleY = press },
                )
            }
            HintDemo.DRAG -> {
                // Three rows; the middle one is lifted and dragged down past the third, which moves up.
                val move = sin(((t - 0.2f) / 0.5f).coerceIn(0f, 1f) * (PI.toFloat() / 2f))
                val lifted = t in 0.15f..0.75f
                Column(Modifier.align(Alignment.Center), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Box(Modifier.width(62.dp).height(14.dp).clip(RoundedCornerShape(7.dp)).background(ink.copy(alpha = 0.25f)))
                    Box(
                        Modifier.width(62.dp).height(14.dp).graphicsLayer { translationY = move * 20.dp.toPx(); scaleX = if (lifted) 1.08f else 1f; scaleY = if (lifted) 1.08f else 1f }
                            .clip(RoundedCornerShape(7.dp)).background(if (lifted) accent else ink.copy(alpha = 0.25f)),
                    )
                    Box(Modifier.width(62.dp).height(14.dp).graphicsLayer { translationY = -move * 20.dp.toPx() }.clip(RoundedCornerShape(7.dp)).background(ink.copy(alpha = 0.25f)))
                }
                val fingerVisible = t in 0.05f..0.85f
                if (fingerVisible) Icon(
                    Icons.Rounded.TouchApp, null, tint = ink,
                    modifier = Modifier.align(Alignment.Center).offset(x = 20.dp, y = (6 + move * 20).dp).size(34.dp),
                )
            }
            HintDemo.SWIPE -> {
                // A cylinder of three layers; the finger slides across and the layer under it slides out.
                val p = ((t - 0.15f) / 0.6f).coerceIn(0f, 1f)
                val layers = listOf(ink.copy(alpha = 0.3f), accent.copy(alpha = 0.85f), ink.copy(alpha = 0.5f))
                Column(Modifier.align(Alignment.Center).offset(x = (-6).dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    layers.forEachIndexed { i, c ->
                        val out = if (i == 1) sin(p * PI.toFloat()) * 12 else 0f
                        Box(Modifier.width(46.dp).height(15.dp).offset(x = out.dp).clip(RoundedCornerShape(8.dp)).background(c))
                    }
                }
                val fingerVisible = t in 0.05f..0.85f
                if (fingerVisible) Icon(
                    Icons.Rounded.TouchApp, null, tint = ink,
                    modifier = Modifier.align(Alignment.Center).offset(x = (-26 + p * 40).dp, y = 14.dp).size(34.dp),
                )
            }
        }
    }
}

private fun Modifier.matchParentSizeCompat(): Modifier = this.fillMaxWidth().height(84.dp)

@Suppress("unused")
private val keepColor: Color = Color.Unspecified

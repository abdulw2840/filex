package com.filex.app.ui.common

import android.content.Context
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.filex.app.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Tips: a few gestures people don't find on their own. Rules, so they never get in the way:
 * - nothing on the first start (the welcome tour already said enough), then at most one tip per start;
 * - a tip retires for good after "Got it", or as soon as the user does what it explains;
 * - Settings → Tour & tips brings them back.
 */
object Hints {
    /** Press and hold a file: the quick-actions bar. */
    const val QUICK_ACTIONS = "quickActions"
    /** Dual pane: copy, move, extract and compress save into the other pane. */
    const val OTHER_PANE = "otherPane"

    private val ORDER = listOf(QUICK_ACTIONS, OTHER_PANE)
    /** Tips from older versions (vault, tool order, storage cylinder), no longer shown. */
    private val RETIRED = listOf("vault", "reorder", "cylinder")

    private fun prefs(c: Context) = c.getSharedPreferences("hints", Context.MODE_PRIVATE)
    fun seen(c: Context, key: String) = prefs(c).getBoolean(key, false)
    fun markSeen(c: Context, key: String) { if (!seen(c, key)) prefs(c).edit().putBoolean(key, true).apply() }

    /** Settings → "Show the tips again": every tip comes back, from the first one. */
    fun reset(c: Context) {
        val starts = prefs(c).getInt("starts", 0)
        prefs(c).edit().clear().putInt("starts", maxOf(starts, 2)).apply()
        decided = false
    }

    /** Counted once per app start (from MainActivity), so the first start stays free of tips. */
    fun countStart(c: Context) {
        val p = prefs(c)
        val e = p.edit().putInt("starts", p.getInt("starts", 0) + 1)
        RETIRED.forEach { e.remove(it) }
        e.apply()
        decided = false
    }

    private var decided = false
    private var picked: String? = null

    /** The tip for this start, or null. Picked once per start, so it doesn't change while moving between screens. */
    fun forThisStart(c: Context, dual: Boolean): String? {
        if (!decided) {
            decided = true
            picked = if (prefs(c).getInt("starts", 0) < 2) null
            else ORDER.firstOrNull { !seen(c, it) && (it != OTHER_PANE || dual) }
        }
        return picked?.takeUnless { seen(c, it) }
    }
}

enum class HintDemo { HOLD, OTHER_PANE }

/**
 * A floating tip card: a looping picture of the gesture, a title, one sentence and "Got it".
 * Meant for a floating slot: it has its own shadow and keeps clear of the screen edges.
 */
@Composable
fun FloatingTip(title: String, text: String, demo: HintDemo, onDismiss: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(24.dp), color = cs.secondaryContainer, contentColor = cs.onSecondaryContainer,
        shadowElevation = 8.dp, tonalElevation = 2.dp,
        modifier = modifier.padding(horizontal = 16.dp).widthIn(max = 460.dp).fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 10.dp, end = 6.dp, top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            HintDemoBox(demo)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                Text(text, style = MaterialTheme.typography.bodySmall, color = cs.onSecondaryContainer.copy(alpha = 0.85f))
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) { Text(stringResource(R.string.tip_got_it)) }
            }
        }
    }
}

/** The looping picture. One cycle takes 2.6 s: the finger moves in, does the gesture, then lifts. */
@Composable
private fun HintDemoBox(demo: HintDemo) {
    val cs = MaterialTheme.colorScheme
    val t by rememberInfiniteTransition(label = "hint").animateFloat(
        0f, 1f, infiniteRepeatable(tween(2600, easing = LinearEasing), RepeatMode.Restart), label = "t",
    )
    val ink = cs.onSecondaryContainer
    val accent = cs.primary
    Box(Modifier.size(84.dp).clip(RoundedCornerShape(18.dp)).background(cs.surface.copy(alpha = 0.55f))) {
        when (demo) {
            HintDemo.HOLD -> {
                // A file row: the finger lands on it, a ring grows while it's held, then a small bar of actions rises.
                val hold = ((t - 0.12f) / 0.45f).coerceIn(0f, 1f)
                val bar = ((t - 0.55f) / 0.15f).coerceIn(0f, 1f)
                Row(
                    Modifier.align(Alignment.TopCenter).padding(top = 16.dp).width(64.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (hold >= 1f) accent.copy(alpha = 0.3f) else ink.copy(alpha = 0.14f)).padding(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Description, null, Modifier.size(14.dp), tint = ink)
                    Box(Modifier.padding(start = 4.dp).size(width = 34.dp, height = 6.dp).clip(RoundedCornerShape(3.dp)).background(ink.copy(alpha = 0.5f)))
                }
                Canvas(Modifier.fillMaxSize()) {
                    if (hold > 0f && t < 0.7f) {
                        val c = Offset(size.width * 0.5f, 25.dp.toPx())
                        drawCircle(accent.copy(alpha = 0.55f * (1f - hold)), radius = 8.dp.toPx() + 20.dp.toPx() * hold, center = c, style = Stroke(3.dp.toPx()))
                    }
                }
                // The quick-actions bar: four dots in a pill, rising from the bottom.
                Row(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp)
                        .graphicsLayer { alpha = bar; translationY = (1f - bar) * 14.dp.toPx() }
                        .clip(RoundedCornerShape(10.dp)).background(accent).padding(horizontal = 6.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) { repeat(4) { Box(Modifier.size(7.dp).clip(RoundedCornerShape(4.dp)).background(cs.onPrimary)) } }
                val press = if (t in 0.08f..0.6f) 0.88f else 1f
                if (t < 0.62f) Icon(
                    Icons.Rounded.TouchApp, null, tint = ink,
                    modifier = Modifier.align(Alignment.TopCenter).offset(x = 10.dp, y = 22.dp).size(30.dp).graphicsLayer { scaleX = press; scaleY = press },
                )
            }
            HintDemo.OTHER_PANE -> {
                // Two panes; a file lifts off the left one, travels in an arc and lands in the right one.
                val p = ((t - 0.15f) / 0.55f).coerceIn(0f, 1f)
                val ease = (1f - cos(p * PI.toFloat())) / 2f
                Row(Modifier.align(Alignment.Center).size(width = 68.dp, height = 52.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(ink.copy(alpha = 0.14f)))
                    Box(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp)).background(if (p >= 1f) accent.copy(alpha = 0.3f) else ink.copy(alpha = 0.14f)))
                }
                Icon(
                    Icons.Rounded.Description, null, tint = accent,
                    modifier = Modifier.align(Alignment.Center)
                        .graphicsLayer {
                            translationX = (-17f + 34f * ease) * density
                            translationY = -sin(ease * PI.toFloat()) * 16f * density
                            val s = 1f + 0.2f * sin(ease * PI.toFloat())
                            scaleX = s; scaleY = s
                        }.size(22.dp),
                )
            }
        }
    }
}

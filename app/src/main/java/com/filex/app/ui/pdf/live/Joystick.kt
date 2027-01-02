package com.filex.app.ui.pdf.live

import androidx.compose.animation.core.animateOffsetAsState
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.filex.app.ui.common.pane
import com.filex.app.ui.theme.motionFastSpatial
import kotlinx.coroutines.launch
import kotlin.math.abs

/** One tap moves this far, in page widths: a little over two points on A4. */
private const val STEP = 0.004f

/**
 * Moves something on the page: push the knob and it goes that way, the further the faster; tap a side for one small step.
 * [onMove] gets how far, in page widths; [onEnd] comes when the finger lifts.
 */
@Composable
internal fun Joystick(label: String, modifier: Modifier = Modifier, onMove: (Float, Float) -> Unit, onEnd: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val move by rememberUpdatedState(onMove)
    val end by rememberUpdatedState(onEnd)
    var held by remember { mutableStateOf(false) }
    /** Where the knob is, -1 to 1 each way. */
    var push by remember { mutableStateOf(Offset.Zero) }
    val shown by animateOffsetAsState(push, if (held) snap() else motionFastSpatial(), label = "knob")

    /** Nearly straight counts as straight. */
    fun aim(v: Offset) = Offset(if (abs(v.x) < abs(v.y) * 0.36f) 0f else v.x, if (abs(v.y) < abs(v.x) * 0.36f) 0f else v.y)
    fun step(v: Offset) {
        if (v.getDistance() < 0.25f) return
        if (abs(v.x) >= abs(v.y)) move(if (v.x > 0) STEP else -STEP, 0f) else move(0f, if (v.y > 0) STEP else -STEP)
    }
    fun once(x: Float, y: Float): Boolean { move(x, y); end(); return true }

    Box(
        modifier.size(132.dp).pane(CircleShape, cs.surfaceContainerHighest)
            .semantics {
                contentDescription = label
                customActions = listOf(
                    CustomAccessibilityAction("Up") { once(0f, -STEP) }, CustomAccessibilityAction("Down") { once(0f, STEP) },
                    CustomAccessibilityAction("Left") { once(-STEP, 0f) }, CustomAccessibilityAction("Right") { once(STEP, 0f) },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val mid = Offset(size.width / 2f, size.height / 2f)
                    // The knob's middle doesn't get further than this.
                    val reach = size.width / 2f - 24.dp.toPx()
                    fun at(p: Offset): Offset { val v = (p - mid) / reach; val l = v.getDistance(); return if (l > 1f) v / l else v }
                    val down = awaitFirstDown()
                    down.consume()
                    var steered = false
                    var time = down.uptimeMillis
                    held = true
                    push = at(down.position)
                    val run = scope.launch {
                        val from = withFrameNanos { it }
                        var before = from
                        while (true) {
                            val now = withFrameNanos { it }
                            val dt = ((now - before) / 1e9f).coerceAtMost(0.05f)
                            before = now
                            // A short tap is a single step, not a run.
                            if (!steered && now - from < 220_000_000L) continue
                            steered = true
                            val v = aim(push); val l = push.getDistance()
                            if (l < 0.15f) continue
                            val speed = 0.03f + 0.42f * l * l
                            move(v.x / l * speed * dt, v.y / l * speed * dt)
                        }
                    }
                    try {
                        while (true) {
                            val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                            c.consume()
                            time = c.uptimeMillis
                            if (!c.pressed) break
                            if ((c.position - down.position).getDistance() > viewConfiguration.touchSlop) steered = true
                            push = at(c.position)
                        }
                        if (!steered && time - down.uptimeMillis < 220) step(push)
                    } finally {
                        run.cancel()
                        held = false
                        push = Offset.Zero
                        end()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        val tint = cs.onSurfaceVariant
        Icon(Icons.Rounded.KeyboardArrowUp, null, Modifier.align(Alignment.TopCenter), tint = tint)
        Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.align(Alignment.BottomCenter), tint = tint)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, null, Modifier.align(Alignment.CenterStart), tint = tint)
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.align(Alignment.CenterEnd), tint = tint)
        Box(
            Modifier.graphicsLayer { val r = 42.dp.toPx(); translationX = shown.x * r; translationY = shown.y * r }
                .size(48.dp).clip(CircleShape).background(cs.primary),
        )
    }
}

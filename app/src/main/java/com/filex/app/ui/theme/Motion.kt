package com.filex.app.ui.theme

import androidx.activity.BackEventCompat
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.SeekableTransitionState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** Settings → Animations. Off: screens, folders and rows switch instantly. */
val LocalMotion = staticCompositionLocalOf { true }

/**
 * filex's motion, on Material 3 Expressive springs from the theme's [MotionScheme]: spatial springs move things
 * (they may overshoot a touch and settle, and pick up smoothly when interrupted), effects springs fade them.
 * Full-screen movement uses the slow springs, as Material asks for full-screen transitions.
 */
object Motion {
    /** Length of a screen transition while a back swipe drives it (it follows the finger, so it is linear). */
    private const val SWIPE_MS = 600

    /** How much of that transition the finger drives; the rest (the page fading away) plays after letting go. */
    const val SWIPE_SHARE = 0.6f

    /**
     * Opening a screen: it slides in from the right over the one below, which drifts left and dims.
     * Back: the same in reverse with the closing screen on top. During a back swipe ([swipeEdge] set) the
     * closing screen instead shrinks and leans toward the finger with the screen below showing behind it.
     */
    fun <S> AnimatedContentTransitionScope<S>.screens(forward: Boolean, on: Boolean, scheme: MotionScheme, swipeEdge: Int?): ContentTransform {
        if (!on) return EnterTransition.None togetherWith ExitTransition.None
        if (!forward && swipeEdge != null) return backSwipe(swipeEdge)
        return if (forward) {
            slideInHorizontally(scheme.slowSpatialSpec()) { it } togetherWith
                (slideOutHorizontally(scheme.slowSpatialSpec()) { -it / 5 } + fadeOut(scheme.slowEffectsSpec(), targetAlpha = 0.4f))
        } else {
            ContentTransform(
                slideInHorizontally(scheme.slowSpatialSpec()) { -it / 5 } + fadeIn(scheme.slowEffectsSpec(), initialAlpha = 0.4f),
                slideOutHorizontally(scheme.slowSpatialSpec()) { it },
                targetContentZIndex = -1f,
            )
        }
    }

    private fun <S> AnimatedContentTransitionScope<S>.backSwipe(edge: Int): ContentTransform {
        val held = (SWIPE_MS * SWIPE_SHARE).toInt()
        // Swiping from the right edge pulls the page left, from the left edge pulls it right.
        val lean = if (edge == BackEventCompat.EDGE_RIGHT) -1 else 1
        val closing = scaleOut(keyframes { durationMillis = SWIPE_MS; 0.9f at held; 0.85f at SWIPE_MS }, targetScale = 0.85f) +
            slideOutHorizontally(tween(SWIPE_MS, easing = LinearEasing)) { lean * it / 12 } +
            // Stays solid while held; fades only once the swipe is let go.
            fadeOut(keyframes { durationMillis = SWIPE_MS; 1f at held; 0f at SWIPE_MS })
        val below = scaleIn(tween(SWIPE_MS, easing = LinearEasing), initialScale = 0.94f) +
            fadeIn(tween(SWIPE_MS, easing = LinearEasing), initialAlpha = 0.5f)
        return ContentTransform(below, closing, targetContentZIndex = -1f)
    }

    /** A back swipe let go too early: the pages ease back to where they were, then the half-done step is cleared. */
    suspend fun <S> settleBack(pages: SeekableTransitionState<S>, from: S, toward: S, scheme: MotionScheme) {
        if (pages.currentState == from && pages.targetState == toward) {
            val f = Animatable(pages.fraction)
            coroutineScope {
                val follow = launch { snapshotFlow { f.value }.collect { if (pages.targetState == toward) pages.seekTo(it.coerceIn(0f, 1f), toward) } }
                f.animateTo(0f, scheme.defaultEffectsSpec())
                follow.cancel()
            }
        }
        // Another page opened meanwhile: that one stays.
        if (pages.currentState == from && (pages.targetState == toward || pages.targetState == from)) pages.snapTo(from)
    }
}

// One set of timings for the whole app, from the theme's Expressive motion; Settings → Animations off = instant.

/** Small things that move or change shape (a selected tile's corners, a dot, a pressed card). */
@androidx.compose.runtime.Composable
fun <T> motionFastSpatial(): androidx.compose.animation.core.FiniteAnimationSpec<T> =
    if (LocalMotion.current) androidx.compose.material3.MaterialTheme.motionScheme.fastSpatialSpec() else androidx.compose.animation.core.snap()

/** Panels and bars that slide or grow into place. */
@androidx.compose.runtime.Composable
fun <T> motionSpatial(): androidx.compose.animation.core.FiniteAnimationSpec<T> =
    if (LocalMotion.current) androidx.compose.material3.MaterialTheme.motionScheme.defaultSpatialSpec() else androidx.compose.animation.core.snap()

/** Colours and quick fades. */
@androidx.compose.runtime.Composable
fun <T> motionFastEffects(): androidx.compose.animation.core.FiniteAnimationSpec<T> =
    if (LocalMotion.current) androidx.compose.material3.MaterialTheme.motionScheme.fastEffectsSpec() else androidx.compose.animation.core.snap()

/** Larger fades. */
@androidx.compose.runtime.Composable
fun <T> motionEffects(): androidx.compose.animation.core.FiniteAnimationSpec<T> =
    if (LocalMotion.current) androidx.compose.material3.MaterialTheme.motionScheme.defaultEffectsSpec() else androidx.compose.animation.core.snap()

/** Something that opens downwards and closes again. */
@androidx.compose.runtime.Composable
fun Unfold(visible: Boolean, modifier: androidx.compose.ui.Modifier = androidx.compose.ui.Modifier, content: @androidx.compose.runtime.Composable () -> Unit) =
    androidx.compose.animation.AnimatedVisibility(
        visible, modifier,
        enter = fadeIn(motionEffects()) + androidx.compose.animation.expandVertically(motionSpatial()),
        exit = fadeOut(motionFastEffects()) + androidx.compose.animation.shrinkVertically(motionSpatial()),
    ) { content() }

/**
 * A movement without end, from [from] to [to] in [millis] (there and back if [back]); standing still at [rest] with
 * animations off. Read it while drawing (in a graphicsLayer), not while composing: it changes with every frame.
 */
@androidx.compose.runtime.Composable
fun endless(from: Float, to: Float, millis: Int, back: Boolean = false, rest: Float = from): androidx.compose.runtime.State<Float> =
    if (!LocalMotion.current) androidx.compose.runtime.rememberUpdatedState(rest)
    else androidx.compose.animation.core.rememberInfiniteTransition(label = "endless").animateFloat(
        from, to,
        androidx.compose.animation.core.infiniteRepeatable(
            if (back) tween(millis) else tween(millis, easing = LinearEasing),
            if (back) androidx.compose.animation.core.RepeatMode.Reverse else androidx.compose.animation.core.RepeatMode.Restart,
        ), label = "endless",
    )

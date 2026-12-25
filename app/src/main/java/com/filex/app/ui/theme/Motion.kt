package com.filex.app.ui.theme

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.staticCompositionLocalOf

/** Settings → Animations. Off: screens, folders and the opening switch instantly. */
val LocalMotion = staticCompositionLocalOf { true }

object Motion {
    /** Material 3 emphasized curves: things arriving slow down into place, things leaving speed up. */
    val Decelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val Accelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)
    val Standard = CubicBezierEasing(0.2f, 0f, 0f, 1f)

    /**
     * A screen opening slides in from the right over the one below, which drifts left and dims a little;
     * Back runs the same in reverse with the closing screen on top.
     */
    fun <S> AnimatedContentTransitionScope<S>.screens(forward: Boolean, on: Boolean): ContentTransform {
        if (!on) return EnterTransition.None togetherWith ExitTransition.None
        return if (forward) {
            (slideInHorizontally(tween(420, easing = Decelerate)) { it } + fadeIn(tween(180))) togetherWith
                (slideOutHorizontally(tween(420, easing = Decelerate)) { -it / 5 } + fadeOut(tween(420), targetAlpha = 0.4f))
        } else {
            ContentTransform(
                slideInHorizontally(tween(360, easing = Decelerate)) { -it / 5 } + fadeIn(tween(360), initialAlpha = 0.4f),
                slideOutHorizontally(tween(300, easing = Accelerate)) { it } + fadeOut(tween(300, delayMillis = 120)),
                targetContentZIndex = -1f,
            )
        }
    }
}

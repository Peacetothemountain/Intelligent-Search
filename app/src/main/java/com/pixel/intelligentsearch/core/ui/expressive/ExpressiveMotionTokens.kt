package com.pixel.intelligentsearch.core.ui.expressive

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.ui.unit.IntSize

/**
 * Standardized Material 3 Expressive Motion and Spring Physics Tokens.
 * Conforms to Android 17 (Canary ZP11) and Material 3 Expressive motion specifications.
 * Optimized for high refresh rate displays (90Hz / 120Hz) with natural tactile elasticity.
 * All springs specify explicit damping ratio and stiffness values.
 */
object ExpressiveMotionTokens {
    const val PRESS_SCALE_CARD = 0.96f

    // Explicit physics constants for Spatial motion (layout bounds, translation, size)
    const val SPATIAL_DEFAULT_DAMPING = 0.8f
    const val SPATIAL_DEFAULT_STIFFNESS = 380f

    const val SPATIAL_FAST_DAMPING = 0.6f
    const val SPATIAL_FAST_STIFFNESS = 800f

    const val SPATIAL_SLOW_DAMPING = 0.8f
    const val SPATIAL_SLOW_STIFFNESS = 200f

    // Explicit physics constants for Effects motion (opacity, color, elevation, scale)
    const val EFFECTS_FAST_DAMPING = 1.0f
    const val EFFECTS_FAST_STIFFNESS = 3800f

    const val EFFECTS_DEFAULT_DAMPING = 1.0f
    const val EFFECTS_DEFAULT_STIFFNESS = 1600f

    const val EFFECTS_SLOW_DAMPING = 1.0f
    const val EFFECTS_SLOW_STIFFNESS = 800f

    // Explicit physics constants for Specialized springs
    const val CRITICALLY_DAMPED_DAMPING = 1.0f
    const val CRITICALLY_DAMPED_STIFFNESS = 700f

    const val MORPH_DAMPING = 0.74f
    const val MORPH_STIFFNESS = 420f

    const val BOUNCY_DAMPING = 0.68f
    const val BOUNCY_STIFFNESS = 460f

    const val GENTLE_DAMPING = 1.0f
    const val GENTLE_STIFFNESS = 1500f

    // Singleton immutable SpringSpecs with null visibilityThreshold; safe to share across all types T on JVM
    // because SpringSpec.vectorize only inspects visibilityThreshold when non-null.
    private val SPATIAL_DEFAULT_SPEC: SpringSpec<Any> = spring(SPATIAL_DEFAULT_DAMPING, SPATIAL_DEFAULT_STIFFNESS)
    private val SPATIAL_FAST_SPEC: SpringSpec<Any> = spring(SPATIAL_FAST_DAMPING, SPATIAL_FAST_STIFFNESS)
    private val SPATIAL_SLOW_SPEC: SpringSpec<Any> = spring(SPATIAL_SLOW_DAMPING, SPATIAL_SLOW_STIFFNESS)
    private val EFFECTS_FAST_SPEC: SpringSpec<Any> = spring(EFFECTS_FAST_DAMPING, EFFECTS_FAST_STIFFNESS)
    private val EFFECTS_DEFAULT_SPEC: SpringSpec<Any> = spring(EFFECTS_DEFAULT_DAMPING, EFFECTS_DEFAULT_STIFFNESS)
    private val EFFECTS_SLOW_SPEC: SpringSpec<Any> = spring(EFFECTS_SLOW_DAMPING, EFFECTS_SLOW_STIFFNESS)
    private val CRITICALLY_DAMPED_SPEC: SpringSpec<Any> = spring(CRITICALLY_DAMPED_DAMPING, CRITICALLY_DAMPED_STIFFNESS)
    private val MORPH_SPEC: SpringSpec<Any> = spring(MORPH_DAMPING, MORPH_STIFFNESS)
    private val BOUNCY_SPEC: SpringSpec<Any> = spring(BOUNCY_DAMPING, BOUNCY_STIFFNESS)
    private val GENTLE_SPEC: SpringSpec<Any> = spring(GENTLE_DAMPING, GENTLE_STIFFNESS)

    /**
     * Spatial Motion Tokens.
     * Governs position, layout bounds, size transforms, and corner geometry morphing.
     */
    object Spatial {
        /**
         * Material 3 Expressive Default Spatial spring.
         * Damping: 0.8f, Stiffness: 380f.
         * Primary token for container expansions, elastic push physics, and tab shifts.
         */
        @Suppress("UNCHECKED_CAST")
        fun <T> ExpressiveDefault(visibilityThreshold: T? = null): SpringSpec<T> =
            if (visibilityThreshold == null) SPATIAL_DEFAULT_SPEC as SpringSpec<T>
            else spring(
                dampingRatio = SPATIAL_DEFAULT_DAMPING,
                stiffness = SPATIAL_DEFAULT_STIFFNESS,
                visibilityThreshold = visibilityThreshold
            )

        /**
         * Material 3 Expressive Fast Spatial spring.
         * Damping: 0.6f, Stiffness: 800f.
         * High-energy spring with controlled micro-overshoot for fast spatial transitions and squishy morphs.
         */
        @Suppress("UNCHECKED_CAST")
        fun <T> FastSpatial(visibilityThreshold: T? = null): SpringSpec<T> =
            if (visibilityThreshold == null) SPATIAL_FAST_SPEC as SpringSpec<T>
            else spring(
                dampingRatio = SPATIAL_FAST_DAMPING,
                stiffness = SPATIAL_FAST_STIFFNESS,
                visibilityThreshold = visibilityThreshold
            )

        /**
         * Material 3 Expressive Slow Spatial spring (matching MotionScheme.expressive().slowSpatialSpec()).
         * Damping: 0.8f, Stiffness: 200f.
         */
        @Suppress("UNCHECKED_CAST")
        fun <T> SlowSpatial(visibilityThreshold: T? = null): SpringSpec<T> =
            if (visibilityThreshold == null) SPATIAL_SLOW_SPEC as SpringSpec<T>
            else spring(
                dampingRatio = SPATIAL_SLOW_DAMPING,
                stiffness = SPATIAL_SLOW_STIFFNESS,
                visibilityThreshold = visibilityThreshold
            )

    }

    /**
     * Effects Motion Tokens.
     * Governs non-spatial visual effects such as press scale, alpha transitions, elevation, and tints.
     */
    object Effects {
        /**
         * Material 3 Expressive Fast Effects / Fast Spatial micro-spring.
         * Damping: 1.0f (critically damped, zero overshoot), Stiffness: 3800f.
         * Ideal for instant touch-down scale compression and snappy tap feedback.
         */
        @Suppress("UNCHECKED_CAST")
        fun <T> FastSpatial(visibilityThreshold: T? = null): SpringSpec<T> =
            if (visibilityThreshold == null) EFFECTS_FAST_SPEC as SpringSpec<T>
            else spring(
                dampingRatio = EFFECTS_FAST_DAMPING,
                stiffness = EFFECTS_FAST_STIFFNESS,
                visibilityThreshold = visibilityThreshold
            )

        /**
         * Material 3 Expressive Default Effects spring.
         * Damping: 1.0f (critically damped), Stiffness: 1600f.
         * Standard token for color fades, elevation changes, and shadow pacing.
         */
        @Suppress("UNCHECKED_CAST")
        fun <T> ExpressiveDefault(visibilityThreshold: T? = null): SpringSpec<T> =
            if (visibilityThreshold == null) EFFECTS_DEFAULT_SPEC as SpringSpec<T>
            else spring(
                dampingRatio = EFFECTS_DEFAULT_DAMPING,
                stiffness = EFFECTS_DEFAULT_STIFFNESS,
                visibilityThreshold = visibilityThreshold
            )

        /**
         * Material 3 Expressive Slow Effects spring (matching MotionScheme.expressive().slowEffectsSpec()).
         * Damping: 1.0f (critically damped), Stiffness: 800f.
         */
        @Suppress("UNCHECKED_CAST")
        fun <T> SlowEffects(visibilityThreshold: T? = null): SpringSpec<T> =
            if (visibilityThreshold == null) EFFECTS_SLOW_SPEC as SpringSpec<T>
            else spring(
                dampingRatio = EFFECTS_SLOW_DAMPING,
                stiffness = EFFECTS_SLOW_STIFFNESS,
                visibilityThreshold = visibilityThreshold
            )

    }

    /**
     * Critically damped spring animation specification without overshoot.
     * Essential for container transforms, card expansions, and elevations to prevent ZP11 shadow jitter.
     * Damping: 1.0f, Stiffness: 700f.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> criticallyDampedSpring(visibilityThreshold: T? = null): SpringSpec<T> =
        if (visibilityThreshold == null) CRITICALLY_DAMPED_SPEC as SpringSpec<T>
        else spring(
            dampingRatio = CRITICALLY_DAMPED_DAMPING,
            stiffness = CRITICALLY_DAMPED_STIFFNESS,
            visibilityThreshold = visibilityThreshold
        )

    /**
     * Snappy spring animation specification for expressive shape morphing.
     * Completes in ~180-220ms with natural tactile elasticity.
     * Damping: 0.74f, Stiffness: 420f.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> morphSpring(visibilityThreshold: T? = null): SpringSpec<T> =
        if (visibilityThreshold == null) MORPH_SPEC as SpringSpec<T>
        else spring(
            dampingRatio = MORPH_DAMPING,
            stiffness = MORPH_STIFFNESS,
            visibilityThreshold = visibilityThreshold
        )

    /**
     * Bouncy spring animation specification for playful, organic tactile motion with controlled overshoot.
     * Tuned for high refresh rate displays with zero lag.
     * Damping: 0.68f, Stiffness: 460f.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> bouncySpring(visibilityThreshold: T? = null): SpringSpec<T> =
        if (visibilityThreshold == null) BOUNCY_SPEC as SpringSpec<T>
        else spring(
            dampingRatio = BOUNCY_DAMPING,
            stiffness = BOUNCY_STIFFNESS,
            visibilityThreshold = visibilityThreshold
        )

    /**
     * Gentle spring animation specification without overshoot.
     * Ideal for layout bounds, alpha transitions, and structural movement.
     * Damping: 1.0f, Stiffness: 1500f.
     */
    @Suppress("UNCHECKED_CAST")
    fun <T> gentleSpring(visibilityThreshold: T? = null): SpringSpec<T> =
        if (visibilityThreshold == null) GENTLE_SPEC as SpringSpec<T>
        else spring(
            dampingRatio = GENTLE_DAMPING,
            stiffness = GENTLE_STIFFNESS,
            visibilityThreshold = visibilityThreshold
        )

    /**
     * The rows a settings switch attaches under itself (At a Glance's items, Live Currency Rates under Calculator):
     * they drop down out of the row when it is switched on and rise back up into it when switched off. Switching off
     * should feel as immediate as the switch: the rows fade out at once and the card closes up on a short emphasized
     * accelerate curve, done in [COLLAPSE_MILLIS]; switching on opens on a critically damped spring, the rows fading in
     * as they arrive.
     */
    object Reveal {
        const val COLLAPSE_MILLIS = 200
        const val FADE_OUT_MILLIS = 90
        const val FADE_IN_MILLIS = 150
        const val FADE_IN_DELAY_MILLIS = 40
        const val EXPAND_STIFFNESS = 700f

        /** Material's emphasized accelerate easing, for things leaving the screen. */
        val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

        val enter: EnterTransition =
            expandVertically(spring(dampingRatio = 1f, stiffness = EXPAND_STIFFNESS, visibilityThreshold = IntSize.VisibilityThreshold)) +
                fadeIn(tween(FADE_IN_MILLIS, delayMillis = FADE_IN_DELAY_MILLIS))

        val exit: ExitTransition =
            shrinkVertically(tween(COLLAPSE_MILLIS, easing = EmphasizedAccelerate)) + fadeOut(tween(FADE_OUT_MILLIS))
    }
}

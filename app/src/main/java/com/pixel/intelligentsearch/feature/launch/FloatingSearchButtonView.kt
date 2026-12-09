package com.pixel.intelligentsearch.feature.launch

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.annotation.ColorInt
import androidx.compose.ui.graphics.toArgb
import androidx.core.animation.doOnEnd
import androidx.core.graphics.ColorUtils
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.theme.DynamicThemeDetector
import com.pixel.intelligentsearch.core.theme.ThemeMode
import com.pixel.intelligentsearch.core.theme.christmasColorScheme
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Evaluates a unit step response of an underdamped spring (`0 < dampingRatio < 1`) over [durationMs],
 * matching Material 3 Expressive spatial spring physics without pulling in the Compose animation runtime.
 */
internal class UnderdampedSpringInterpolator(
    dampingRatio: Float,
    stiffness: Float,
    durationMs: Long,
) : TimeInterpolator {
    private val durationSec = durationMs / 1000.0
    private val omega0 = sqrt(stiffness.toDouble())
    private val decayRate = dampingRatio * omega0
    private val dampedRatio = sqrt(1.0 - dampingRatio * dampingRatio)
    private val omegaD = omega0 * dampedRatio
    private val sinCoeff = dampingRatio / dampedRatio

    override fun getInterpolation(input: Float): Float {
        if (input <= 0f) return 0f
        if (input >= 1f) return 1f
        val t = input * durationSec
        val envelope = exp(-decayRate * t)
        return (1.0 - envelope * (cos(omegaD * t) + sinCoeff * sin(omegaD * t))).toFloat()
    }
}

/**
 * The floating button's window: a native Material You circle (drawn with [GradientDrawable] and morphing toward
 * a squircle while pressed via [ValueAnimator]) holding the app's search glyph. It drags with the finger (in screen
 * coordinates, since the window moves under it), opens search on a tap and hides until the next unlock on a long
 * press. To TalkBack it is one button, "Search", whose long-press action hides it and whose Move actions do what a
 * drag does without one: to either edge, or up and down by two buttons' heights, settling and remembered as a
 * released drag is. Taps and the long press play the app's one haptic.
 */
@SuppressLint("ViewConstructor")
internal class FloatingSearchButtonView(context: Context, private val host: Host) : FrameLayout(context) {

    interface Host {
        fun posX(): Int
        fun posY(): Int
        fun dragTo(x: Int, y: Int)
        /** The drag ended: settle against the nearer edge. */
        fun release()
        fun open()
        fun hideUntilUnlock()
    }

    private data class ButtonColors(
        @get:ColorInt val container: Int,
        @get:ColorInt val onContainer: Int,
        @get:ColorInt val border: Int,
    )

    private val surfaceDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
    }

    private val glyphView = ImageView(context).apply {
        setImageResource(R.drawable.ic_search_lens_expressive)
        scaleType = ImageView.ScaleType.FIT_CENTER
        imageTintMode = PorterDuff.Mode.SRC_IN
        contentDescription = null // the window itself is the "Search" button to TalkBack
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isFocusable = false
        isClickable = false
    }

    private var lastAppliedColors: ButtonColors? = null
    private var lastStrokePx = 0
    private var morphProgress = 0f
    private var morphAnimator: ValueAnimator? = null
    private var pressed = false

    private var touchSlopSq = computeTouchSlopSq(context)
    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var dragging = false
    private var longPressed = false

    private val longPress = Runnable {
        longPressed = true
        endPress()
        performLongClick()
    }

    init {
        contentDescription = "Search"
        isClickable = true
        isLongClickable = true
        // The window never takes the keyboard, so nothing in it needs keyboard focus. Clickable, the button could
        // still take it once the screen left touch mode (a key press anywhere), and Android then drew its focus
        // highlight, a faint gray square, over the whole window around the circle.
        isFocusable = false
        defaultFocusHighlightEnabled = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        background = surfaceDrawable
        val iconPx = dp(ICON_SIZE_DP)
        addView(glyphView, LayoutParams(iconPx, iconPx, Gravity.CENTER))
        applyCornerRadius()
        setOnClickListener {
            PixelHapticEngine.get(context).performPredictiveBackHaptic(this)
            host.open()
        }
        setOnLongClickListener {
            PixelHapticEngine.get(context).performPredictiveBackHaptic(this)
            host.hideUntilUnlock()
            true
        }
    }

    /** Updates fill, border, and glyph tint from [prefs] and [config], skipping redundant redraws. */
    fun applyTheme(prefs: SharedPreferences, config: Configuration = resources.configuration) {
        val themeMode = ThemeMode.resolve(prefs)
        val isDark = themeMode.isDark(ThemeMode.systemIsDark(config))
        val colors = resolveColors(context, themeMode, isDark)
        val strokePx = max(1, dp(BORDER_STROKE_DP))
        if (colors == lastAppliedColors && strokePx == lastStrokePx) return
        surfaceDrawable.setColor(colors.container)
        surfaceDrawable.setStroke(strokePx, colors.border)
        glyphView.imageTintList = ColorStateList.valueOf(colors.onContainer)
        lastAppliedColors = colors
        lastStrokePx = strokePx
    }

    /** Cancels any running press morph and restores the resting circle shape (e.g. while hidden). */
    fun resetPressState() {
        removeCallbacks(longPress)
        morphAnimator?.cancel()
        morphAnimator = null
        pressed = false
        if (morphProgress != 0f) {
            morphProgress = 0f
            applyCornerRadius()
        }
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyCornerRadius()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        touchSlopSq = computeTouchSlopSq(context)
        updateMetrics()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.addAction(ACTION_OPEN)
        info.addAction(ACTION_HIDE)
        info.addAction(ACTION_MOVE_LEFT)
        info.addAction(ACTION_MOVE_RIGHT)
        info.addAction(ACTION_MOVE_UP)
        info.addAction(ACTION_MOVE_DOWN)
    }

    /** How far Move Up and Move Down go: two buttons' heights, following the current display density. */
    private fun moveStep(): Int =
        (FloatingSearchOverlays.BUTTON_SIZE_DP * 2 * resources.displayMetrics.density).roundToInt()

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val x = host.posX()
        val y = host.posY()
        // A drag to there and its release: clamped onto the screen, settled against the nearer edge and remembered.
        val toX: Int
        val toY: Int
        when (action) {
            R.id.floating_button_move_left -> {
                toX = Int.MIN_VALUE
                toY = y
            }
            R.id.floating_button_move_right -> {
                toX = Int.MAX_VALUE
                toY = y
            }
            R.id.floating_button_move_up -> {
                toX = x
                toY = y - moveStep()
            }
            R.id.floating_button_move_down -> {
                toX = x
                toY = y + moveStep()
            }
            else -> return super.performAccessibilityAction(action, arguments)
        }
        host.dragTo(toX, toY)
        host.release()
        return true
    }

    @SuppressLint("ClickableViewAccessibility") // Taps go through performClick; drags have accessibility Move actions.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                startX = host.posX()
                startY = host.posY()
                dragging = false
                longPressed = false
                startPress()
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!dragging && !longPressed && dx * dx + dy * dy > touchSlopSq) {
                    dragging = true
                    removeCallbacks(longPress)
                    endPress()
                }
                if (dragging) host.dragTo(startX + dx.toInt(), startY + dy.toInt())
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                when {
                    dragging -> host.release()
                    longPressed -> Unit
                    else -> {
                        endPress()
                        performClick()
                    }
                }
                endPress()
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                endPress()
                if (dragging) host.release()
                dragging = false
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDetachedFromWindow() {
        resetPressState()
        super.onDetachedFromWindow()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun updateMetrics() {
        val iconPx = dp(ICON_SIZE_DP)
        val lp = glyphView.layoutParams
        if (lp != null && (lp.width != iconPx || lp.height != iconPx)) {
            lp.width = iconPx
            lp.height = iconPx
            glyphView.layoutParams = lp
        }
        val colors = lastAppliedColors
        val strokePx = max(1, dp(BORDER_STROKE_DP))
        if (colors != null && strokePx != lastStrokePx) {
            surfaceDrawable.setStroke(strokePx, colors.border)
            lastStrokePx = strokePx
        }
        applyCornerRadius()
    }

    private fun applyCornerRadius() {
        val side = minOf(width, height).takeIf { it > 0 }?.toFloat()
            ?: (FloatingSearchOverlays.BUTTON_SIZE_DP * resources.displayMetrics.density)
        val maxRadius = side / 2f
        val keep = (1f - PRESSED_CORNER_TIGHTEN * morphProgress).coerceIn(0f, 1f)
        surfaceDrawable.cornerRadius = (maxRadius * keep).coerceIn(0f, maxRadius)
    }

    private fun startPress() {
        if (pressed) return
        pressed = true
        animateMorph(1f)
    }

    private fun endPress() {
        if (!pressed) return
        pressed = false
        animateMorph(0f)
    }

    private fun animateMorph(target: Float) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            morphAnimator?.cancel()
            morphAnimator = null
            if (morphProgress != 0f) {
                morphProgress = 0f
                applyCornerRadius()
            }
            return
        }
        if (target == 0f && morphProgress == 0f && morphAnimator == null) return
        val from = morphProgress
        if (from == target && morphAnimator == null) return
        morphAnimator?.cancel()
        val pressing = target > from
        val animator = ValueAnimator.ofFloat(from, target).apply {
            duration = if (pressing) PRESS_MORPH_DOWN_MS else PRESS_MORPH_UP_MS
            interpolator = if (pressing) PRESS_DOWN_INTERPOLATOR else PRESS_UP_INTERPOLATOR
            addUpdateListener { anim ->
                morphProgress = anim.animatedValue as Float
                applyCornerRadius()
            }
            doOnEnd { if (morphAnimator === it) morphAnimator = null }
        }
        morphAnimator = animator
        animator.start()
    }

    private companion object {
        const val ICON_SIZE_DP = 28
        const val BORDER_STROKE_DP = 1
        /** 20% alpha hairline outline matching MatteShellDefaults.border(). */
        const val BORDER_ALPHA = 51
        /** How much the circle's corners tighten at the bottom of a press (matches ExpressivePress). */
        const val PRESSED_CORNER_TIGHTEN = 0.35f
        const val PRESS_MORPH_DOWN_MS = 260L
        const val PRESS_MORPH_UP_MS = 420L

        val PRESS_DOWN_INTERPOLATOR = UnderdampedSpringInterpolator(
            dampingRatio = ExpressiveMotionTokens.SPATIAL_FAST_DAMPING,
            stiffness = ExpressiveMotionTokens.SPATIAL_FAST_STIFFNESS,
            durationMs = PRESS_MORPH_DOWN_MS,
        )
        val PRESS_UP_INTERPOLATOR = UnderdampedSpringInterpolator(
            dampingRatio = ExpressiveMotionTokens.SPATIAL_DEFAULT_DAMPING,
            stiffness = ExpressiveMotionTokens.SPATIAL_DEFAULT_STIFFNESS,
            durationMs = PRESS_MORPH_UP_MS,
        )

        val ACTION_OPEN = AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_CLICK, "Open search")
        val ACTION_HIDE = AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, "Hide until you unlock")
        val ACTION_MOVE_LEFT = AccessibilityNodeInfo.AccessibilityAction(R.id.floating_button_move_left, "Move to left edge")
        val ACTION_MOVE_RIGHT = AccessibilityNodeInfo.AccessibilityAction(R.id.floating_button_move_right, "Move to right edge")
        val ACTION_MOVE_UP = AccessibilityNodeInfo.AccessibilityAction(R.id.floating_button_move_up, "Move up")
        val ACTION_MOVE_DOWN = AccessibilityNodeInfo.AccessibilityAction(R.id.floating_button_move_down, "Move down")

        fun computeTouchSlopSq(context: Context): Float {
            val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
            return slop * slop
        }

        fun resolveColors(context: Context, themeMode: ThemeMode, isDark: Boolean): ButtonColors {
            if (themeMode.isFullChristmas) {
                val scheme = christmasColorScheme(isDark)
                return ButtonColors(
                    container = scheme.primaryContainer.toArgb(),
                    onContainer = scheme.onPrimaryContainer.toArgb(),
                    border = ColorUtils.setAlphaComponent(scheme.outlineVariant.toArgb(), BORDER_ALPHA),
                )
            }
            val widgetColors = DynamicThemeDetector.resolveWidgetColors(context, isDark)
            val onContainer = if (widgetColors.isDynamicActive) {
                resolveDynamicOnPrimaryContainer(context, isDark)
            } else {
                defaultOnPrimaryContainer(isDark)
            }
            val outline = if (widgetColors.isDynamicActive) {
                resolveDynamicOutlineVariant(context, isDark, fallback = widgetColors.outline)
            } else {
                widgetColors.outline
            }
            return ButtonColors(
                container = widgetColors.primaryContainer,
                onContainer = onContainer,
                border = ColorUtils.setAlphaComponent(outline, BORDER_ALPHA),
            )
        }

        @ColorInt
        fun defaultOnPrimaryContainer(isDark: Boolean): Int =
            if (isDark) 0xFFD3E3FD.toInt() else 0xFF041E49.toInt()

        @ColorInt
        fun resolveDynamicOnPrimaryContainer(context: Context, isDark: Boolean): Int {
            val resId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                if (isDark) android.R.color.system_on_primary_container_dark
                else android.R.color.system_on_primary_container_light
            } else {
                if (isDark) android.R.color.system_accent1_100
                else android.R.color.system_accent1_900
            }
            return runCatching { context.getColor(resId) }.getOrElse { defaultOnPrimaryContainer(isDark) }
        }

        @ColorInt
        fun resolveDynamicOutlineVariant(context: Context, isDark: Boolean, @ColorInt fallback: Int): Int {
            val resId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                if (isDark) android.R.color.system_outline_variant_dark
                else android.R.color.system_outline_variant_light
            } else {
                if (isDark) android.R.color.system_neutral2_700
                else android.R.color.system_neutral2_200
            }
            return runCatching { context.getColor(resId) }.getOrDefault(fallback)
        }
    }
}

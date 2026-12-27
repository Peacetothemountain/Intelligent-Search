package com.pixel.intelligentsearch.feature.launch

import android.animation.TimeInterpolator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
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

/** Material You tonal palette shared across the floating button, dismiss target, and quick-action fan. */
internal data class FloatingOverlayColors(
    @get:ColorInt val container: Int,
    @get:ColorInt val onContainer: Int,
    @get:ColorInt val border: Int,
    @get:ColorInt val surface: Int,
    @get:ColorInt val onSurface: Int,
    @get:ColorInt val dismissEngagedContainer: Int,
    @get:ColorInt val dismissEngagedOnContainer: Int,
)

private const val BORDER_ALPHA = 51
private const val OVERLAY_SURFACE_ALPHA = 232

internal fun resolveFloatingOverlayColors(
    context: Context,
    prefs: SharedPreferences,
    config: Configuration = context.resources.configuration,
): FloatingOverlayColors {
    val themeMode = ThemeMode.resolve(prefs)
    val isDark = themeMode.isDark(ThemeMode.systemIsDark(config))
    if (themeMode.isFullChristmas) {
        val scheme = christmasColorScheme(isDark)
        return FloatingOverlayColors(
            container = scheme.primaryContainer.toArgb(),
            onContainer = scheme.onPrimaryContainer.toArgb(),
            border = ColorUtils.setAlphaComponent(scheme.outlineVariant.toArgb(), BORDER_ALPHA),
            surface = ColorUtils.setAlphaComponent(scheme.surfaceContainer.toArgb(), OVERLAY_SURFACE_ALPHA),
            onSurface = scheme.onSurface.toArgb(),
            dismissEngagedContainer = ColorUtils.setAlphaComponent(scheme.errorContainer.toArgb(), OVERLAY_SURFACE_ALPHA),
            dismissEngagedOnContainer = scheme.onErrorContainer.toArgb(),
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
    val dismissEngagedContainer = if (isDark) 0xEB93000A.toInt() else 0xEBF9DEDC.toInt()
    val dismissEngagedOnContainer = if (isDark) 0xFFFFDAD6.toInt() else 0xFF410E0B.toInt()
    return FloatingOverlayColors(
        container = widgetColors.primaryContainer,
        onContainer = onContainer,
        border = ColorUtils.setAlphaComponent(outline, BORDER_ALPHA),
        surface = ColorUtils.setAlphaComponent(widgetColors.surfaceContainer, OVERLAY_SURFACE_ALPHA),
        onSurface = widgetColors.onSurface,
        dismissEngagedContainer = dismissEngagedContainer,
        dismissEngagedOnContainer = dismissEngagedOnContainer,
    )
}

@ColorInt
private fun defaultOnPrimaryContainer(isDark: Boolean): Int =
    if (isDark) 0xFFD3E3FD.toInt() else 0xFF041E49.toInt()

@ColorInt
private fun resolveDynamicOnPrimaryContainer(context: Context, isDark: Boolean): Int {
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
private fun resolveDynamicOutlineVariant(context: Context, isDark: Boolean, @ColorInt fallback: Int): Int {
    val resId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        if (isDark) android.R.color.system_outline_variant_dark
        else android.R.color.system_outline_variant_light
    } else {
        if (isDark) android.R.color.system_neutral2_700
        else android.R.color.system_neutral2_200
    }
    return runCatching { context.getColor(resId) }.getOrDefault(fallback)
}

/**
 * The floating button's window: a native Material You circle (drawn with [GradientDrawable] and morphing toward
 * a squircle while pressed via [ValueAnimator]) holding the app's search glyph. It drags with the finger (in screen
 * coordinates, since the window moves under it), opens search on a tap, opens the quick-action fan on a brisk inward
 * flick from its docked edge, and hides until the next unlock on a long press or when dragged onto the bottom dismiss
 * target. To TalkBack it is one button, "Search", whose long-press action hides it and whose Move actions do what a
 * drag does without one: to either edge, or up and down by two buttons' heights, settling and remembered as a
 * released drag is. Taps and the long press play the app's one haptic.
 */
@SuppressLint("ViewConstructor")
internal class FloatingSearchButtonView(context: Context, private val host: Host) : FrameLayout(context) {

    interface Host {
        fun posX(): Int
        fun posY(): Int
        fun onTouchDown()
        fun onTouchFinished()
        fun dragTo(x: Int, y: Int)
        /** The drag ended: hide if released inside the dismiss zone, else settle against the nearer edge. */
        fun release()
        /** The drag was cancelled by the system: dismiss any drag target and settle back without hiding. */
        fun cancelDrag()
        /** TalkBack Move action: reposition without showing the drag-to-hide target or hiding. */
        fun accessibilityMoveTo(x: Int, y: Int)
        /** Whether a short horizontal inward drag should open the quick-action menu instead of snapping. */
        fun isInwardQuickMenuFlick(dx: Float, dy: Float, velocityX: Float, durationMs: Long): Boolean
        /** Opens the quick-action menu beside the docked button. */
        fun onInwardFlick()
        /** Wakes the button while TalkBack accessibility focus rests on it. */
        fun onAccessibilityFocus()
        /** Resumes normal idle tuck timing once TalkBack accessibility focus clears. */
        fun onAccessibilityFocusCleared()
        fun open()
        fun hideUntilUnlock()
    }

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

    private var lastAppliedColors: FloatingOverlayColors? = null
    private var lastStrokePx = 0
    private var morphProgress = 0f
    private var morphAnimator: ValueAnimator? = null
    private var pressed = false

    private var touchSlopSq = computeTouchSlopSq(context)
    private var downRawX = 0f
    private var downRawY = 0f
    private var downTimeMs = 0L
    private var startX = 0
    private var startY = 0
    private var dragging = false
    private var longPressed = false
    private var velocityTracker: VelocityTracker? = null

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
            PixelHapticEngine.playButtonTap(context, this)
            host.open()
        }
        setOnLongClickListener {
            PixelHapticEngine.playButtonTap(context, this)
            host.hideUntilUnlock()
            true
        }
    }

    /** Updates fill, border, and glyph tint from [prefs] and [config], skipping redundant redraws. */
    fun applyTheme(prefs: SharedPreferences, config: Configuration = resources.configuration): FloatingOverlayColors {
        val colors = resolveFloatingOverlayColors(context, prefs, config)
        val strokePx = max(1, dp(BORDER_STROKE_DP))
        if (colors == lastAppliedColors && strokePx == lastStrokePx) return colors
        surfaceDrawable.setColor(colors.container)
        surfaceDrawable.setStroke(strokePx, colors.border)
        glyphView.imageTintList = ColorStateList.valueOf(colors.onContainer)
        lastAppliedColors = colors
        lastStrokePx = strokePx
        return colors
    }

    internal val glyphVisibility: Int get() = glyphView.visibility

    /** Hides or shows inner glyph content while keeping the root window [VISIBLE] so Android retains hasOverlayUi. */
    fun setContentHidden(hidden: Boolean) {
        val target = if (hidden) INVISIBLE else VISIBLE
        if (glyphView.visibility != target) {
            glyphView.visibility = target
        }
        if (hidden) {
            resetPressState()
        } else {
            applyCornerRadius()
        }
        updateSystemGestureExclusion(hidden)
    }

    private fun updateSystemGestureExclusion(hidden: Boolean = glyphView.visibility != VISIBLE) {
        systemGestureExclusionRects = if (hidden || width <= 0 || height <= 0) {
            emptyList()
        } else {
            listOf(android.graphics.Rect(0, 0, width, height))
        }
    }

    /** Recomputes density- and config-dependent touch slop, glyph size, border stroke, and corner radius. */
    fun refreshMetrics() {
        touchSlopSq = computeTouchSlopSq(context)
        updateMetrics()
    }

    /** Cancels any running press morph and restores the resting circle shape (e.g. while hidden). */
    fun resetPressState() {
        removeCallbacks(longPress)
        recycleVelocityTracker()
        morphAnimator?.cancel()
        morphAnimator = null
        pressed = false
        dragging = false
        // longPressed stays: hiding on a long press comes here with the finger still down, and lifting it isn't a tap.
        if (morphProgress != 0f) {
            morphProgress = 0f
            applyCornerRadius()
        }
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        applyCornerRadius()
        updateSystemGestureExclusion()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshMetrics()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.addAction(ACTION_OPEN)
        info.addAction(ACTION_QUICK_ACTIONS)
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
        when (action) {
            AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS -> {
                host.onAccessibilityFocus()
                return super.performAccessibilityAction(action, arguments)
            }
            AccessibilityNodeInfo.ACTION_CLEAR_ACCESSIBILITY_FOCUS -> {
                host.onAccessibilityFocusCleared()
                return super.performAccessibilityAction(action, arguments)
            }
        }
        val x = host.posX()
        val y = host.posY()
        // A move to there and its release: clamped onto the screen, settled against the nearer edge and remembered.
        val toX: Int
        val toY: Int
        when (action) {
            R.id.floating_button_quick_actions -> {
                host.onInwardFlick()
                return true
            }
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
        host.accessibilityMoveTo(toX, toY)
        return true
    }

    @SuppressLint("ClickableViewAccessibility") // Taps go through performClick; drags have accessibility Move actions.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                host.onTouchDown()
                downRawX = event.rawX
                downRawY = event.rawY
                downTimeMs = event.eventTime
                startX = host.posX()
                startY = host.posY()
                dragging = false
                longPressed = false
                recycleVelocityTracker()
                velocityTracker = VelocityTracker.obtain().also { addRawMotionEvent(it, event) }
                startPress()
                postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                velocityTracker?.let { addRawMotionEvent(it, event) }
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
                val velocityX = velocityTracker?.let { tracker ->
                    tracker.computeCurrentVelocity(1000)
                    tracker.xVelocity
                } ?: 0f
                recycleVelocityTracker()
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                val elapsedMs = max(0L, event.eventTime - downTimeMs)
                val wasDragging = dragging
                when {
                    dragging -> {
                        if (host.isInwardQuickMenuFlick(dx, dy, velocityX, elapsedMs)) {
                            host.onInwardFlick()
                        } else {
                            host.release()
                        }
                    }
                    longPressed -> Unit
                    else -> {
                        endPress()
                        performClick()
                    }
                }
                endPress()
                dragging = false
                if (!wasDragging && !longPressed) {
                    host.onTouchFinished()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                recycleVelocityTracker()
                endPress()
                if (dragging) host.cancelDrag() else host.onTouchFinished()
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

    private fun addRawMotionEvent(tracker: VelocityTracker, event: MotionEvent) {
        val copy = MotionEvent.obtain(event)
        try {
            copy.offsetLocation(event.rawX - event.x, event.rawY - event.y)
            tracker.addMovement(copy)
        } finally {
            copy.recycle()
        }
    }

    private fun recycleVelocityTracker() {
        velocityTracker?.recycle()
        velocityTracker = null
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
        val ACTION_QUICK_ACTIONS = AccessibilityNodeInfo.AccessibilityAction(R.id.floating_button_quick_actions, "Quick actions")
        val ACTION_HIDE = AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK, "Hide until unlock")
        val ACTION_MOVE_LEFT = AccessibilityNodeInfo.AccessibilityAction(R.id.floating_button_move_left, "Move to left edge")
        val ACTION_MOVE_RIGHT = AccessibilityNodeInfo.AccessibilityAction(R.id.floating_button_move_right, "Move to right edge")
        val ACTION_MOVE_UP = AccessibilityNodeInfo.AccessibilityAction(R.id.floating_button_move_up, "Move up")
        val ACTION_MOVE_DOWN = AccessibilityNodeInfo.AccessibilityAction(R.id.floating_button_move_down, "Move down")

        fun computeTouchSlopSq(context: Context): Float {
            val slop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
            return slop * slop
        }
    }
}

/**
 * Translucent Material 3 bottom-center pill shown while dragging the floating button so users can
 * drop it into the target to hide until unlock.
 */
@SuppressLint("SetTextI18n") // App is English-only (localeFilters += "en").
internal class FloatingDismissTargetView(context: Context) : LinearLayout(context) {

    private class CrossIconView(context: Context) : View(context) {
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 2f * context.resources.displayMetrics.density
        }

        fun setTint(@ColorInt color: Int) {
            if (strokePaint.color != color) {
                strokePaint.color = color
                invalidate()
            }
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val pad = minOf(width, height) * 0.28f
            canvas.drawLine(pad, pad, width - pad, height - pad, strokePaint)
            canvas.drawLine(width - pad, pad, pad, height - pad, strokePaint)
        }
    }

    private val surfaceDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
    }
    private val iconBadgeDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
    }
    private val crossIcon = CrossIconView(context)
    private val labelView = TextView(context).apply {
        text = "Hide until unlock"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        runCatching { context.resources.getFont(R.font.google_sans_flex) }.getOrNull()?.let { typeface = it }
        fontVariationSettings = "'wght' 500, 'wdth' 100, 'slnt' 0, 'GRAD' 0, 'ROND' 0"
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        isFocusable = false
        isClickable = false
    }

    private var currentColors: FloatingOverlayColors? = null
    private var engaged = false

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = false
        isClickable = false
        defaultFocusHighlightEnabled = false
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        background = surfaceDrawable
        minimumHeight = dp(FloatingSearchOverlays.DISMISS_TARGET_HEIGHT_DP)
        setPaddingRelative(dp(14), dp(10), dp(18), dp(10))

        val badgeSize = dp(28)
        val badge = FrameLayout(context).apply {
            background = iconBadgeDrawable
            isFocusable = false
            isClickable = false
            addView(crossIcon, FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER))
        }
        addView(badge, LayoutParams(badgeSize, badgeSize))
        addView(
            labelView,
            LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(10)
            }
        )
    }

    fun applyColors(colors: FloatingOverlayColors) {
        currentColors = colors
        renderColors()
    }

    fun setEngaged(isEngaged: Boolean, animate: Boolean) {
        if (engaged == isEngaged) return
        engaged = isEngaged
        renderColors()
        val targetScale = if (isEngaged) ENGAGED_SCALE else 1f
        animate().cancel()
        if (animate) {
            animate()
                .scaleX(targetScale)
                .scaleY(targetScale)
                .setInterpolator(ENGAGE_INTERPOLATOR)
                .setDuration(ENGAGE_ANIM_MS)
                .start()
        } else {
            scaleX = targetScale
            scaleY = targetScale
        }
    }

    fun playEnterAnimation(animate: Boolean) {
        animate().cancel()
        if (animate) {
            alpha = 0f
            translationY = dp(14).toFloat()
            animate()
                .alpha(1f)
                .translationY(0f)
                .setInterpolator(ENTER_INTERPOLATOR)
                .setDuration(ENTER_ANIM_MS)
                .start()
        } else {
            alpha = 1f
            translationY = 0f
        }
    }

    fun cancelAnimations() {
        animate().cancel()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        surfaceDrawable.cornerRadius = h / 2f
    }

    private fun renderColors() {
        val colors = currentColors ?: return
        val strokePx = max(1, dp(1))
        val fill = if (engaged) colors.dismissEngagedContainer else colors.surface
        val content = if (engaged) colors.dismissEngagedOnContainer else colors.onSurface
        surfaceDrawable.setColor(fill)
        surfaceDrawable.setStroke(strokePx, colors.border)
        iconBadgeDrawable.setColor(ColorUtils.setAlphaComponent(content, 28))
        crossIcon.setTint(content)
        labelView.setTextColor(content)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val ENGAGED_SCALE = 1.08f
        const val ENGAGE_ANIM_MS = 220L
        const val ENTER_ANIM_MS = 240L
        val ENGAGE_INTERPOLATOR = UnderdampedSpringInterpolator(
            dampingRatio = ExpressiveMotionTokens.SPATIAL_FAST_DAMPING,
            stiffness = ExpressiveMotionTokens.SPATIAL_FAST_STIFFNESS,
            durationMs = ENGAGE_ANIM_MS,
        )
        val ENTER_INTERPOLATOR = UnderdampedSpringInterpolator(
            dampingRatio = ExpressiveMotionTokens.SPATIAL_FAST_DAMPING,
            stiffness = ExpressiveMotionTokens.SPATIAL_FAST_STIFFNESS,
            durationMs = ENTER_ANIM_MS,
        )
    }
}

/**
 * Compact Material 3 quick-action pill surfaced beside the docked floating button on an inward flick,
 * offering direct launches for Voice, Lens (when installed and not in Tor mode), and Gemini.
 */
@SuppressLint("ViewConstructor")
internal class FloatingQuickActionMenuView(
    context: Context,
    actions: List<FloatingSearchOverlays.QuickAction>,
    private val onSelect: (FloatingSearchOverlays.QuickAction) -> Unit,
    private val onOutsideTouch: () -> Unit,
) : LinearLayout(context) {

    private data class ActionSlot(
        val button: FrameLayout,
        val background: GradientDrawable,
        val icon: ImageView,
    )

    private val surfaceDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
    }
    private val slots = LinkedHashMap<FloatingSearchOverlays.QuickAction, ActionSlot>(actions.size)

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isFocusable = false
        defaultFocusHighlightEnabled = false
        descendantFocusability = FOCUS_BLOCK_DESCENDANTS
        background = surfaceDrawable
        setPaddingRelative(dp(8), dp(8), dp(8), dp(8))

        val itemSize = dp(ACTION_SIZE_DP)
        val iconSize = dp(ACTION_ICON_DP)
        val itemGap = dp(ACTION_GAP_DP)
        actions.forEachIndexed { index, action ->
            val circle = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
            }
            val iconView = ImageView(context).apply {
                setImageResource(iconResFor(action))
                scaleType = ImageView.ScaleType.FIT_CENTER
                imageTintMode = PorterDuff.Mode.SRC_IN
                contentDescription = null
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
                isFocusable = false
                isClickable = false
            }
            val button = object : FrameLayout(context) {
                override fun getAccessibilityClassName(): CharSequence = android.widget.Button::class.java.name
            }.apply {
                background = circle
                contentDescription = action.label
                isClickable = true
                isFocusable = false
                defaultFocusHighlightEnabled = false
                addView(iconView, FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER))
                @SuppressLint("ClickableViewAccessibility")
                setOnTouchListener { v, event ->
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        when (event.actionMasked) {
                            MotionEvent.ACTION_DOWN -> {
                                v.animate().cancel()
                                v.animate()
                                    .scaleX(ACTION_PRESS_SCALE)
                                    .scaleY(ACTION_PRESS_SCALE)
                                    .setDuration(ACTION_PRESS_DOWN_MS)
                                    .start()
                            }
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                v.animate().cancel()
                                v.animate()
                                    .scaleX(1f)
                                    .scaleY(1f)
                                    .setInterpolator(ACTION_RELEASE_INTERPOLATOR)
                                    .setDuration(ACTION_PRESS_UP_MS)
                                    .start()
                            }
                        }
                    }
                    false
                }
                setOnClickListener {
                    PixelHapticEngine.playButtonTap(context, this)
                    onSelect(action)
                }
            }
            val lp = LayoutParams(itemSize, itemSize).apply {
                if (index > 0) marginStart = itemGap
            }
            addView(button, lp)
            slots[action] = ActionSlot(button, circle, iconView)
        }
    }

    fun applyColors(colors: FloatingOverlayColors) {
        val strokePx = max(1, dp(1))
        val rippleColor = ColorUtils.setAlphaComponent(colors.onContainer, 36)
        surfaceDrawable.setColor(colors.surface)
        surfaceDrawable.setStroke(strokePx, colors.border)
        for (slot in slots.values) {
            slot.background.setColor(colors.container)
            slot.background.setStroke(strokePx, colors.border)
            slot.button.background = RippleDrawable(ColorStateList.valueOf(rippleColor), slot.background, null)
            slot.icon.imageTintList = ColorStateList.valueOf(colors.onContainer)
        }
    }

    fun playEnterAnimation(fromRightEdge: Boolean, animate: Boolean) {
        animate().cancel()
        if (animate) {
            alpha = 0f
            scaleX = 0.92f
            scaleY = 0.92f
            translationX = dp(if (fromRightEdge) 14 else -14).toFloat()
            animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationX(0f)
                .setInterpolator(ENTER_INTERPOLATOR)
                .setDuration(ENTER_ANIM_MS)
                .start()
        } else {
            alpha = 1f
            scaleX = 1f
            scaleY = 1f
            translationX = 0f
        }
    }

    fun cancelAnimations() {
        animate().cancel()
        for (slot in slots.values) {
            slot.button.animate().cancel()
            slot.button.scaleX = 1f
            slot.button.scaleY = 1f
        }
    }

    internal fun actionViewForTest(action: FloatingSearchOverlays.QuickAction): View? = slots[action]?.button

    @SuppressLint("ClickableViewAccessibility") // Only intercepts ACTION_OUTSIDE to dismiss; items handle clicks.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_OUTSIDE) {
            onOutsideTouch()
            return true
        }
        return super.onTouchEvent(event)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        surfaceDrawable.cornerRadius = h / 2f
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        const val ACTION_SIZE_DP = 48
        const val ACTION_ICON_DP = 22
        const val ACTION_GAP_DP = 6
        const val ENTER_ANIM_MS = 240L
        const val ACTION_PRESS_SCALE = 0.90f
        const val ACTION_PRESS_DOWN_MS = 90L
        const val ACTION_PRESS_UP_MS = 220L

        val ENTER_INTERPOLATOR = UnderdampedSpringInterpolator(
            dampingRatio = ExpressiveMotionTokens.SPATIAL_FAST_DAMPING,
            stiffness = ExpressiveMotionTokens.SPATIAL_FAST_STIFFNESS,
            durationMs = ENTER_ANIM_MS,
        )
        val ACTION_RELEASE_INTERPOLATOR = UnderdampedSpringInterpolator(
            dampingRatio = ExpressiveMotionTokens.SPATIAL_FAST_DAMPING,
            stiffness = ExpressiveMotionTokens.SPATIAL_FAST_STIFFNESS,
            durationMs = ACTION_PRESS_UP_MS,
        )

        fun iconResFor(action: FloatingSearchOverlays.QuickAction): Int = when (action) {
            FloatingSearchOverlays.QuickAction.VOICE -> R.drawable.ic_mic
            FloatingSearchOverlays.QuickAction.LENS -> R.drawable.ic_camera
            FloatingSearchOverlays.QuickAction.GEMINI -> R.drawable.ic_logo_gemini
        }
    }
}

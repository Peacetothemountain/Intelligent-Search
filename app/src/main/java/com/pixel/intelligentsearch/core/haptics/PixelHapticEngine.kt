package com.pixel.intelligentsearch.core.haptics

import com.pixel.intelligentsearch.di.appEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Singleton
import javax.inject.Inject
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.SettingsManager
import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View

/** The two halves of the system back gesture's haptic, which are the only haptics the app plays. */
private enum class GestureThreshold {
    /** The swipe crossing the point where letting go commits it. Every tap, press, toggle, drag step and landing. */
    ACTIVATE,

    /** The swipe pulled back under that point, so letting go cancels it: a gesture sprung back before it committed. */
    DEACTIVATE,
}

/**
 * The app's one haptic: the haptic Pixel's predictive back gesture plays (SystemUI's back panel), measured on a
 * Pixel 11 Pro XL on Android 17 with `dumpsys vibrator_manager`. Crossing the commit threshold plays
 * [HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE], a predefined TICK; pulling back under it plays
 * [HapticFeedbackConstants.GESTURE_THRESHOLD_DEACTIVATE], a TICK primitive at 0.4. Every haptic in the app goes
 * through [performPredictiveBackHaptic] or [performPredictiveBackCancelHaptic], and each checks the Vibration setting.
 *
 * Given a view on Android 14+, the haptic is asked for by its constant, exactly as SystemUI asks, so the system plays
 * its own effect scaled by the user's touch vibration intensity. Without a view, or where the view can't play it,
 * the vibrator plays the same effect as a touch vibration, which the system scales the same way. Before Android 14
 * the commit tick is [HapticFeedbackConstants.CLOCK_TICK], which those versions play as the same predefined TICK.
 */
@Singleton
class PixelHapticEngine @Inject constructor(@param:ApplicationContext private val context: Context) {

    companion object {
        /** The app-wide instance, for composables and other places without injection. */
        fun get(context: Context): PixelHapticEngine = context.appEntryPoint.pixelHapticEngine()

        /**
         * A button's tap: the predictive back gesture's commit haptic, as every button in the app plays. Safe where the
         * app's entry point isn't ready (it then plays nothing).
         */
        fun playButtonTap(context: Context, view: android.view.View?) {
            runCatching { get(context) }.getOrNull()?.performPredictiveBackHaptic(view)
        }

        /** The scale of the TICK primitive the system plays for [HapticFeedbackConstants.GESTURE_THRESHOLD_DEACTIVATE]. */
        internal const val DEACTIVATE_TICK_SCALE = 0.4f

        /** The Gemini opening squeeze: the swell's and the landing click's scales. */
        internal const val GEMINI_SQUEEZE_RISE_SCALE = 0.45f
        internal const val GEMINI_SQUEEZE_CLICK_SCALE = 0.85f
    }

    private val prefs: android.content.SharedPreferences by lazy(LazyThreadSafetyMode.NONE) {
        context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val vibrator: Vibrator? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        vibratorManager?.defaultVibrator
    }

    private val hasHardwareVibrator: Boolean by lazy {
        val vib = vibrator
        vib != null && runCatching { vib.hasVibrator() }.getOrDefault(false)
    }

    private val activateEffect: VibrationEffect by lazy {
        VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
    }

    private val deactivateEffect: VibrationEffect by lazy {
        val vib = vibrator
        if (vib != null && vib.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)) {
            VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, DEACTIVATE_TICK_SCALE)
                .compose()
        } else {
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
        }
    }

    private val geminiSqueezeEffect: VibrationEffect by lazy {
        val vib = vibrator
        if (vib != null && vib.areAllPrimitivesSupported(
                VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
                VibrationEffect.Composition.PRIMITIVE_CLICK
            )
        ) {
            VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, GEMINI_SQUEEZE_RISE_SCALE)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, GEMINI_SQUEEZE_CLICK_SCALE, 12)
                .compose()
        } else {
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
        }
    }

    /**
     * VibrationAttributes and Vibrator.vibrate(VibrationEffect, VibrationAttributes) are API 33+.
     * Resolved only behind an SDK check; on Android 12/12L the class does not exist, and touching it
     * would raise NoClassDefFoundError, which `catch (Exception)` cannot intercept.
     */
    @get:androidx.annotation.RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private val touchVibrationAttributes: VibrationAttributes by lazy {
        VibrationAttributes.Builder()
            .setUsage(VibrationAttributes.USAGE_TOUCH)
            .build()
    }

    /** The back gesture's commit haptic, which the app plays for every haptic but a cancelled gesture. */
    fun performPredictiveBackHaptic(view: View? = null) {
        perform(view, GestureThreshold.ACTIVATE)
    }

    /** The back gesture's cancel haptic, for a gesture pulled back under its threshold before it committed. */
    fun performPredictiveBackCancelHaptic(view: View? = null) {
        perform(view, GestureThreshold.DEACTIVATE)
    }

    /**
     * Gallery's swatch fan, the one place with its own feel: a strip passing plays the frequent-segment tick and a
     * strip landing on a new look the confirm. Like every haptic here, nothing plays with the Vibration setting off.
     */
    fun performFanPass(view: View) = performViewEffect(
        view,
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) HapticFeedbackConstants.SEGMENT_FREQUENT_TICK
        else HapticFeedbackConstants.CLOCK_TICK
    )

    fun performFanLand(view: View) = performViewEffect(view, HapticFeedbackConstants.CONFIRM)

    /**
     * The Gemini overlay opening, its one other feel: the corner-swipe assistant's squeeze, a quick swell
     * into a firm click as the screen pinches in. Where the vibrator lacks those primitives, a heavy click.
     * Like every haptic here, nothing plays with the Vibration setting off.
     */
    fun performGeminiSqueeze() {
        if (!prefs[SettingsManager.VIBRATION]) return
        val vib = vibrator ?: return
        if (!hasHardwareVibrator) return
        try {
            val effect = geminiSqueezeEffect
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vib.vibrate(effect, touchVibrationAttributes)
            } else if (isSystemTouchHapticsEnabled()) {
                vib.vibrate(effect)
            }
        } catch (_: Exception) {}
    }

    private fun performViewEffect(view: View, constant: Int) {
        if (!prefs[SettingsManager.VIBRATION]) return
        try {
            view.performHapticFeedback(constant, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)
        } catch (_: Exception) {}
    }

    private fun perform(view: View?, threshold: GestureThreshold) {
        if (!prefs[SettingsManager.VIBRATION]) return
        val constant = feedbackConstant(threshold)
        if (view != null && constant != null) {
            try {
                // The app's own Vibration setting decides, as the view's setting is not one the user can change.
                if (view.performHapticFeedback(constant, HapticFeedbackConstants.FLAG_IGNORE_VIEW_SETTING)) return
                // An attached view returning false means the system suppressed touch haptics; don't bypass it.
                if (view.isAttachedToWindow) return
            } catch (_: Exception) {}
        }
        vibrate(threshold)
    }

    @Suppress("DEPRECATION") // HAPTIC_FEEDBACK_ENABLED is the pre-API-33 system touch-haptics toggle.
    private fun isSystemTouchHapticsEnabled(): Boolean = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
    }.getOrDefault(true)

    /** The view haptic constant for [threshold], or null where this Android version has none and the vibrator plays it. */
    private fun feedbackConstant(threshold: GestureThreshold): Int? = when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> when (threshold) {
            GestureThreshold.ACTIVATE -> HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
            GestureThreshold.DEACTIVATE -> HapticFeedbackConstants.GESTURE_THRESHOLD_DEACTIVATE
        }
        threshold == GestureThreshold.ACTIVATE -> HapticFeedbackConstants.CLOCK_TICK
        else -> null
    }

    /** Plays [threshold]'s effect on the vibrator, as the system builds it for the view haptic. */
    private fun vibrate(threshold: GestureThreshold) {
        val vib = vibrator ?: return
        if (!hasHardwareVibrator) return
        try {
            val effect = when (threshold) {
                GestureThreshold.ACTIVATE -> activateEffect
                GestureThreshold.DEACTIVATE -> deactivateEffect
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                vib.vibrate(effect, touchVibrationAttributes)
            } else if (isSystemTouchHapticsEnabled()) {
                vib.vibrate(effect)
            }
        } catch (_: Exception) {}
    }
}

package com.pixel.intelligentsearch.core.security

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.Build
import android.os.CancellationSignal
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Asks for the user's fingerprint, face or screen lock before protected content (hidden apps, the
 * backup screen) is shown. Screenshot protection and re-locking belong to the page (see
 * rememberProtectedPageUnlock), which knows when it is on screen.
 *
 * Engineered by NG Designs.
 */
@Singleton
class BiometricSearchGate @Inject constructor(
    @param:ApplicationContext private val context: Context
) {
    companion object {
        private const val TAG = "BiometricSearchGate"
    }

    /** Whether the device has a screen lock (PIN, pattern, password), which biometrics also require. */
    fun isDeviceSecure(): Boolean =
        (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceSecure == true

    /** Whether a prompt can be shown at all: there is a screen lock or an enrolled strong biometric. */
    fun canPrompt(): Boolean = isDeviceSecure() || try {
        (context.getSystemService(Context.BIOMETRIC_SERVICE) as? BiometricManager)
            ?.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG) == BiometricManager.BIOMETRIC_SUCCESS
    } catch (e: Exception) {
        Log.w(TAG, "Failed to query biometric availability: ${e.message}")
        false
    }

    /**
     * Shows the system prompt (strong biometric or screen lock). [onSuccess] runs once the user is verified;
     * [onFailure] runs if they cancel, fail too many times, or the prompt can't be shown.
     *
     * With [faceFirst], a recognized face lets the user in straight away instead of waiting for a Confirm tap, so
     * the face scan Android starts as the prompt opens is the way in and the fingerprint the fallback. Android
     * chooses which sensors a prompt uses; an app can't order them. Waiting for Confirm after a face match is what
     * made the fingerprint feel like the first step.
     */
    fun authenticate(
        activity: Activity,
        title: String,
        subtitle: String?,
        onSuccess: () -> Unit,
        onFailure: () -> Unit,
        faceFirst: Boolean = false
    ): CancellationSignal {
        val signal = CancellationSignal()
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                onFailure()
            }
        }

        try {
            BiometricPrompt.Builder(activity)
                .setTitle(title)
                .apply {
                    subtitle?.let(::setSubtitle)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN &&
                        Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.CINNAMON_BUN_2
                    ) {
                        setAuthenticationPurpose(BiometricManager.AUTHENTICATION_PURPOSE_LOGIN)
                    }
                }
                .setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL
                )
                .setConfirmationRequired(!faceFirst)
                .build()
                .authenticate(signal, activity.mainExecutor, callback)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to launch BiometricPrompt", e)
            onFailure()
        }
        return signal
    }
}

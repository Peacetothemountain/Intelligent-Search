package com.pixel.intelligentsearch.core.ui

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.lang.reflect.Proxy

@RunWith(RobolectricTestRunner::class)
class AGSLBackdropShaderGuardTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        val powerManager = requireNotNull(app.getSystemService(PowerManager::class.java))
        shadowOf(powerManager).setIsPowerSaveMode(false)
        Settings.Global.putInt(app.contentResolver, "disable_window_blurs", 0)
    }

    @After
    fun tearDown() {
        val powerManager = requireNotNull(app.getSystemService(PowerManager::class.java))
        shadowOf(powerManager).setIsPowerSaveMode(false)
        Settings.Global.putInt(app.contentResolver, "disable_window_blurs", 0)
    }

    private fun contextWithBlurEnabled(base: Context, crossWindowBlurEnabled: Boolean): Context {
        val fakeWindowManager = Proxy.newProxyInstance(
            WindowManager::class.java.classLoader,
            arrayOf(WindowManager::class.java)
        ) { proxy, method, args ->
            when (method.name) {
                "isCrossWindowBlurEnabled" -> crossWindowBlurEnabled
                "equals" -> proxy === args?.firstOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "FakeWindowManager(crossWindowBlurEnabled=$crossWindowBlurEnabled)"
                else -> null
            }
        } as WindowManager

        return object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this

            override fun getSystemService(name: String): Any? =
                if (name == Context.WINDOW_SERVICE) fakeWindowManager else super.getSystemService(name)
        }
    }

    @Test
    fun policyDisablesBackdropBlurUnderBatterySaverOrReducedTransparency() {
        assertTrue(
            AGSLBackdropShader.shouldRenderBackdropBlur(
                isPowerSaveMode = false,
                crossWindowBlurEnabled = true,
                disableWindowBlurs = false
            )
        )
        assertFalse(
            AGSLBackdropShader.shouldRenderBackdropBlur(
                isPowerSaveMode = true,
                crossWindowBlurEnabled = true,
                disableWindowBlurs = false
            )
        )
        assertFalse(
            AGSLBackdropShader.shouldRenderBackdropBlur(
                isPowerSaveMode = false,
                crossWindowBlurEnabled = false,
                disableWindowBlurs = false
            )
        )
        assertFalse(
            AGSLBackdropShader.shouldRenderBackdropBlur(
                isPowerSaveMode = false,
                crossWindowBlurEnabled = true,
                disableWindowBlurs = true
            )
        )
    }

    @Test
    fun contextGuardRespectsPowerSaveModeAndCrossWindowBlurDisabled() {
        val powerManager = requireNotNull(app.getSystemService(PowerManager::class.java))
        val blurOnContext = contextWithBlurEnabled(app, crossWindowBlurEnabled = true)
        val blurOffContext = contextWithBlurEnabled(app, crossWindowBlurEnabled = false)

        // Default normal mode allows backdrop blur.
        assertFalse(AGSLBackdropShader.isPowerSaveMode(blurOnContext))
        assertTrue(AGSLBackdropShader.isCrossWindowBlurEnabled(blurOnContext))
        assertTrue(AGSLBackdropShader.isBackdropBlurAllowed(blurOnContext))

        // Reduced transparency / cross-window blur disabled blocks backdrop blur.
        assertFalse(AGSLBackdropShader.isCrossWindowBlurEnabled(blurOffContext))
        assertFalse(AGSLBackdropShader.isBackdropBlurAllowed(blurOffContext))

        // Battery Saver blocks backdrop blur even when cross-window blur reports enabled.
        shadowOf(powerManager).setIsPowerSaveMode(true)
        assertTrue(AGSLBackdropShader.isPowerSaveMode(blurOnContext))
        assertFalse(AGSLBackdropShader.isBackdropBlurAllowed(blurOnContext))

        // Disabling global window blurs blocks backdrop blur even outside Battery Saver.
        shadowOf(powerManager).setIsPowerSaveMode(false)
        Settings.Global.putInt(app.contentResolver, "disable_window_blurs", 1)
        assertFalse(AGSLBackdropShader.isBackdropBlurAllowed(blurOnContext))
    }

    @Test
    fun dissolveEffectCacheSkipsEffectWhenBlurGuardIsDisabled() {
        val cache = DissolveEffectCache()
        assertNull(cache.effectFor(width = 240f, height = 72f, blurPx = 12f, allowBlur = false))
    }
}

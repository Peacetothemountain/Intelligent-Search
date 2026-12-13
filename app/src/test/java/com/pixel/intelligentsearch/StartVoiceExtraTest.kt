package com.pixel.intelligentsearch

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.DeviceSearchSources
import com.pixel.intelligentsearch.core.data.DeviceSearchSourcesModule
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.feature.search.FakeDeviceSearchSources
import com.pixel.intelligentsearch.feature.search.SearchActivity
import com.pixel.intelligentsearch.feature.search.SearchViewModel
import com.pixel.intelligentsearch.feature.voice.IntelligentVoiceInteractionSession
import com.pixel.intelligentsearch.feature.widget.WidgetActivity
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import dagger.hilt.components.SingletonComponent
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import javax.inject.Singleton

/**
 * Only the assistant gesture may open search already listening. It asks through the private WidgetActivity; the
 * exported SearchActivity can be started by any app, so it must not turn the microphone on for them.
 */
@HiltAndroidTest
@UninstallModules(DeviceSearchSourcesModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class StartVoiceExtraTest {

    @Module
    @InstallIn(SingletonComponent::class)
    object FakeSourcesModule {
        @Provides
        @Singleton
        fun provideSources(): DeviceSearchSources = FakeDeviceSearchSources()
    }

    @get:Rule val hilt = HiltAndroidRule(this)

    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Before
    fun setUp() {
        hilt.inject()
        context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        // The overlay's endless animations would keep Robolectric's looper busy; nothing here is drawn.
        ShadowChoreographer.setPaused(true)
    }

    @After
    fun resumeFrames() = ShadowChoreographer.setPaused(false)

    /** Whether opening [activity] with the start-voice extra asked the search screen to listen. */
    private fun asksToListen(activity: Class<out MainActivity>): Boolean {
        val intent = Intent(context, activity).putExtra(IntelligentVoiceInteractionSession.EXTRA_START_VOICE, true)
        val search = Robolectric.buildActivity(activity, intent).create().get()
        return ViewModelProvider(search)[SearchViewModel::class.java].takeVoiceRequest()
    }

    @Test
    fun anotherAppCannotOpenTheExportedSearchListening() {
        assertFalse(asksToListen(SearchActivity::class.java))
    }

    @Test
    fun theAssistantGestureStillOpensSearchListening() {
        assertTrue(asksToListen(WidgetActivity::class.java))
    }

    @Test
    fun lockedDeviceDefersVoiceUntilKeyguardDismissSucceeds() {
        val keyguard = shadowOf(context.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)
        val intent = Intent(context, WidgetActivity::class.java)
            .putExtra("voice_source", "assistant_overlay")
            .putExtra(IntelligentVoiceInteractionSession.EXTRA_START_VOICE, true)
        val controller = Robolectric.buildActivity(WidgetActivity::class.java, intent).create().start()
        val vm = ViewModelProvider(controller.get())[SearchViewModel::class.java]

        assertFalse("voice must not start while keyguard is locked", vm.takeVoiceRequest())

        keyguard.setKeyguardLocked(false)
        assertTrue("voice starts once keyguard dismiss succeeds", vm.takeVoiceRequest())
        controller.destroy()
    }

    @Test
    fun cancelledKeyguardDismissClearsPendingVoiceRequest() {
        val keyguard = shadowOf(context.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)
        val intent = Intent(context, WidgetActivity::class.java)
            .putExtra("voice_source", "assistant_overlay")
            .putExtra(IntelligentVoiceInteractionSession.EXTRA_START_VOICE, true)
        val controller = Robolectric.buildActivity(WidgetActivity::class.java, intent).create().start()
        val vm = ViewModelProvider(controller.get())[SearchViewModel::class.java]

        // Calling setKeyguardLocked(true) in ShadowKeyguardManager fires onDismissCancelled().
        keyguard.setKeyguardLocked(true)
        assertFalse(vm.takeVoiceRequest())
        assertTrue(controller.get().isFinishing)
        controller.destroy()
    }

    @Test
    fun newNonVoiceIntentBeforeUnlockClearsPendingVoiceRequest() {
        val keyguard = shadowOf(context.getSystemService(KeyguardManager::class.java))
        keyguard.setKeyguardLocked(true)
        val voiceIntent = Intent(context, WidgetActivity::class.java)
            .putExtra("voice_source", "assistant_overlay")
            .putExtra(IntelligentVoiceInteractionSession.EXTRA_START_VOICE, true)
        val controller = Robolectric.buildActivity(WidgetActivity::class.java, voiceIntent).create().start()
        val vm = ViewModelProvider(controller.get())[SearchViewModel::class.java]
        assertFalse(vm.takeVoiceRequest())

        controller.newIntent(Intent(context, WidgetActivity::class.java))
        keyguard.setKeyguardLocked(false)
        assertFalse("non-voice intent must clear pending lock-screen voice request", vm.takeVoiceRequest())
        controller.destroy()
    }
}

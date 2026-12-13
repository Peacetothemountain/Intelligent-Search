package com.pixel.intelligentsearch.feature.voice

import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.feature.widget.WidgetActivity
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class IntelligentVoiceInteractionSessionTest {

    @get:Rule val hilt = HiltAndroidRule(this)

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        hilt.inject()
    }

    private class RecordingSession(context: Context) : IntelligentVoiceInteractionSession(context) {
        val uiEnabledCalls = mutableListOf<Boolean>()
        val launchedIntents = mutableListOf<Intent>()
        var finishCalls = 0
        var hideCalls = 0

        override fun setUiEnabled(enabled: Boolean) {
            uiEnabledCalls += enabled
        }

        override fun startAssistantActivity(intent: Intent) {
            launchedIntents += intent
        }

        override fun finish() {
            finishCalls++
        }

        override fun hide() {
            hideCalls++
        }
    }

    @Test
    fun onPrepareShowDisablesSessionUi() {
        val session = RecordingSession(context)
        session.onPrepareShow(null, 0)
        assertEquals(listOf(false), session.uiEnabledCalls)
    }

    @Test
    fun onShowLaunchesAssistantActivityAndFinishesSession() {
        val session = RecordingSession(context)
        session.onShow(null, 0)
        assertEquals(1, session.launchedIntents.size)
        assertEquals(WidgetActivity::class.java.name, session.launchedIntents.single().component?.className)
        assertEquals(1, session.finishCalls)
        assertEquals(0, session.hideCalls)
    }
}

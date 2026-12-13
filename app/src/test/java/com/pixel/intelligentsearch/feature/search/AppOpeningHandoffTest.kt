package com.pixel.intelligentsearch.feature.search

import android.animation.ValueAnimator
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppOpeningHandoffTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun handoffTriggersExactlyOnceAtNinetyFivePercentThreshold() {
        assertEquals(0.95f, APP_OPENING_START_AT, 0f)
        var launchCount = 0
        val handoff = AppOpeningHandoff(start = { launchCount++; true })

        assertFalse(handoff.onProgress(0f))
        assertFalse(handoff.onProgress(0.5f))
        assertFalse(handoff.onProgress(0.949f))
        assertEquals(0, launchCount)
        assertFalse(handoff.launched)

        assertTrue(handoff.onProgress(0.95f))
        assertEquals(1, launchCount)
        assertTrue(handoff.launched)
        assertTrue(handoff.opened)

        // Further progress updates and fallback ensureLaunched must never fire a second launch.
        assertFalse(handoff.onProgress(0.98f))
        assertFalse(handoff.onProgress(1.0f))
        assertFalse(handoff.ensureLaunched())
        assertEquals(1, launchCount)
    }

    @Test
    fun handoffFallbackFiresOnceWhenAnimationCancelledEarly() {
        var launchCount = 0
        val handoff = AppOpeningHandoff(start = { launchCount++; true })

        assertFalse(handoff.onProgress(0.40f))
        assertEquals(0, launchCount)

        assertTrue(handoff.ensureLaunched())
        assertEquals(1, launchCount)
        assertTrue(handoff.launched)

        assertFalse(handoff.onProgress(0.99f))
        assertFalse(handoff.ensureLaunched())
        assertEquals(1, launchCount)
    }

    @Test
    fun appOpeningLayerLaunchesAtNinetyFivePercentBeforeFullSpringTailExactlyOnce() {
        val setScale = ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType)
        val previousScale = ValueAnimator.getDurationScale()
        setScale.invoke(null, 1f)
        try {
            compose.mainClock.autoAdvance = false
            var launchCount = 0
            val openings = AppOpenings()
            val opening = AppOpening(
                packageName = "com.example.handoff",
                user = null,
                activityName = null,
                from = Rect(48f, 48f, 144f, 144f),
                startIcon = null,
                startIconMonochrome = false,
                startTint = Color.Unspecified,
                start = {
                    launchCount++
                    true
                }
            )
            assertTrue(openings.begin(opening))

            compose.setContent {
                MaterialTheme {
                    Box(Modifier.size(400.dp, 800.dp)) {
                        AppOpeningLayer(openings)
                    }
                }
            }
            compose.waitForIdle()

            // Early in the spring (~100ms, progress ~0.65): still below 0.95f.
            compose.mainClock.advanceTimeBy(100)
            compose.waitForIdle()
            assertEquals("must not launch before reaching 0.95f", 0, launchCount)

            // By ~260ms, critically damped spring (stiffness=500) crosses 0.95f (~212ms)
            // well before the old 0.995f (~332ms) settling tail.
            compose.mainClock.advanceTimeBy(160)
            compose.waitForIdle()
            assertEquals("must launch once progress crosses 0.95f", 1, launchCount)

            // Advancing past full 1.0f settling must never trigger a duplicate launch.
            compose.mainClock.advanceTimeBy(500)
            compose.waitForIdle()
            assertEquals("must launch exactly once", 1, launchCount)
        } finally {
            setScale.invoke(null, previousScale)
        }
    }
}

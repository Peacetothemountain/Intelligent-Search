package com.pixel.intelligentsearch.core.ui

import android.app.Activity
import android.content.Context
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WindowFramePacingRefCountTest {

    @Before
    fun setUp() {
        WindowFramePacing.resetForTest()
    }

    @After
    fun tearDown() {
        WindowFramePacing.resetForTest()
    }

    @Test
    fun concurrentViewAcquiresStayActiveUntilLastReleaseAndDuplicateReleaseIsIdempotent() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = View(context)
        val transitions = mutableListOf<Boolean>()
        WindowFramePacing.onDynamicLtpoStateChangedForTest = { target, active ->
            if (target === view) transitions += active
        }

        val first = WindowFramePacing.acquireDynamicLtpoPacing(view)
        assertEquals(listOf(true), transitions)
        assertEquals(1, WindowFramePacing.activeDynamicLtpoPacingCountForTest(view))
        assertTrue(WindowFramePacing.isDynamicLtpoPacingActiveForTest(view))

        val second = WindowFramePacing.acquireDynamicLtpoPacing(view)
        assertEquals(listOf(true), transitions)
        assertEquals(2, WindowFramePacing.activeDynamicLtpoPacingCountForTest(view))
        assertTrue(WindowFramePacing.isDynamicLtpoPacingActiveForTest(view))

        // First consumer releases: second consumer must keep high-refresh pacing active.
        first.release()
        assertEquals(listOf(true), transitions)
        assertEquals(1, WindowFramePacing.activeDynamicLtpoPacingCountForTest(view))
        assertTrue(WindowFramePacing.isDynamicLtpoPacingActiveForTest(view))

        // Duplicate release on the first handle must be a strict no-op.
        first.release()
        assertEquals(listOf(true), transitions)
        assertEquals(1, WindowFramePacing.activeDynamicLtpoPacingCountForTest(view))
        assertTrue(WindowFramePacing.isDynamicLtpoPacingActiveForTest(view))

        // Unrelated legacy boolean release must not kill an active token holder.
        WindowFramePacing.setDynamicLtpoPacing(view, isMoving = false)
        assertEquals(listOf(true), transitions)
        assertEquals(1, WindowFramePacing.activeDynamicLtpoPacingCountForTest(view))
        assertTrue(WindowFramePacing.isDynamicLtpoPacingActiveForTest(view))

        // Second (last) consumer releases: pacing deactivates cleanly once.
        second.release()
        assertEquals(listOf(true, false), transitions)
        assertEquals(0, WindowFramePacing.activeDynamicLtpoPacingCountForTest(view))
        assertFalse(WindowFramePacing.isDynamicLtpoPacingActiveForTest(view))

        // Duplicate release on the second handle must remain idempotent.
        second.release()
        assertEquals(listOf(true, false), transitions)
        assertEquals(0, WindowFramePacing.activeDynamicLtpoPacingCountForTest(view))
    }

    @Test
    fun concurrentWindowAcquiresStayActiveUntilLastReleaseAndDuplicateReleaseIsIdempotent() {
        val activity = Robolectric.buildActivity(Activity::class.java).create().get()
        val transitions = mutableListOf<Boolean>()
        WindowFramePacing.onHighRefreshStateChangedForTest = { target, active ->
            if (target === activity) transitions += active
        }

        val first = WindowFramePacing.acquireHighRefreshRate(activity)
        val second = WindowFramePacing.acquireHighRefreshRate(activity)
        assertEquals(listOf(true), transitions)
        assertEquals(2, WindowFramePacing.activeHighRefreshRateCountForTest(activity))

        first.release()
        first.release()
        WindowFramePacing.restoreDefaultRefreshRate(activity)
        assertEquals(listOf(true), transitions)
        assertEquals(1, WindowFramePacing.activeHighRefreshRateCountForTest(activity))
        assertTrue(WindowFramePacing.isHighRefreshRateActiveForTest(activity))

        second.release()
        second.release()
        assertEquals(listOf(true, false), transitions)
        assertEquals(0, WindowFramePacing.activeHighRefreshRateCountForTest(activity))
        assertFalse(WindowFramePacing.isHighRefreshRateActiveForTest(activity))
    }
}

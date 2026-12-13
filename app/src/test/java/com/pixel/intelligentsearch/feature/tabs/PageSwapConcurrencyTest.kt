package com.pixel.intelligentsearch.feature.tabs

import androidx.compose.runtime.MonotonicFrameClock
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PageSwapConcurrencyTest {

    private class SteppingFrameClock : MonotonicFrameClock {
        private var nanos = 0L
        override suspend fun <R> withFrameNanos(onFrame: (Long) -> R): R {
            nanos += 16_000_000L
            yield()
            return onFrame(nanos)
        }
    }

    @Test
    fun supersededPredictiveBackSettleCannotClearBehindAfterNewTabTap() = runBlocking {
        withContext(SteppingFrameClock()) {
            val swap = PageSwap(SettingsTab.Gallery)
            val backToken = swap.begin(SettingsTab.Settings, direction = -1)
            swap.seek(0.25f, backToken)

            // User taps Wellbeing before the predictive-back settle runs.
            val tabToken = swap.begin(SettingsTab.Wellbeing, direction = +1)
            assertEquals(SettingsTab.Wellbeing, swap.front)
            assertEquals(SettingsTab.Gallery, swap.behind)
            assertEquals(0f, swap.progress.value, 0.001f)

            // The superseded predictive-back settle must be a no-op and must not clear behind.
            swap.settle(backToken)
            assertEquals(SettingsTab.Wellbeing, swap.front)
            assertEquals(SettingsTab.Gallery, swap.behind)
            assertEquals(0f, swap.progress.value, 0.001f)

            // Only the active tab transition's settle finishes and clears behind.
            swap.settle(tabToken)
            assertEquals(SettingsTab.Wellbeing, swap.front)
            assertNull(swap.behind)
            assertEquals(1f, swap.progress.value, 0.001f)
        }
    }

    @Test
    fun concurrentInFlightSettleSupersededMidAnimationCannotClearNewBehind() = runBlocking {
        withContext(SteppingFrameClock()) {
            val swap = PageSwap(SettingsTab.Gallery)
            val backToken = swap.begin(SettingsTab.Settings, direction = -1)
            swap.seek(0.25f, backToken)

            val staleSettle = launch { swap.settle(backToken) }
            // Advance a few frames so staleSettle is actively animating progress toward 1f.
            repeat(4) { yield() }

            // User taps Wellbeing mid-flight.
            val tabToken = swap.begin(SettingsTab.Wellbeing, direction = +1)
            staleSettle.join()

            // Stale settle must not have cleared behind or corrupted front.
            assertEquals(SettingsTab.Wellbeing, swap.front)
            assertNotNull("Superseded settle must not clear behind of the newer transition", swap.behind)

            swap.settle(tabToken)
            assertEquals(SettingsTab.Wellbeing, swap.front)
            assertNull(swap.behind)
            assertEquals(1f, swap.progress.value, 0.001f)
        }
    }

    @Test
    fun staleRevertAndSeekCannotCorruptNewerTransition() = runBlocking {
        withContext(SteppingFrameClock()) {
            val swap = PageSwap(SettingsTab.Gallery)
            val backToken = swap.begin(SettingsTab.Settings, direction = -1)
            swap.seek(0.2f, backToken)

            val tabToken = swap.begin(SettingsTab.Wellbeing, direction = +1)
            // Late seek and NonCancellable revert from cancelled back gesture must be ignored.
            swap.seek(0.3f, backToken)
            swap.revert(backToken)

            assertEquals(SettingsTab.Wellbeing, swap.front)
            assertEquals(SettingsTab.Gallery, swap.behind)
            assertEquals(0f, swap.progress.value, 0.001f)

            swap.settle(tabToken)
            assertEquals(SettingsTab.Wellbeing, swap.front)
            assertNull(swap.behind)
        }
    }

    @Test
    fun midSlideTurnaroundBumpsGenerationSoPreviousSettleIsIgnored() = runBlocking {
        withContext(SteppingFrameClock()) {
            val swap = PageSwap(SettingsTab.Gallery)
            val t1 = swap.begin(SettingsTab.Settings, direction = -1)
            swap.seek(0.4f, t1)

            // Turn around back to Gallery while mid-slide.
            val t2 = swap.begin(SettingsTab.Gallery, direction = +1)
            assertEquals(SettingsTab.Gallery, swap.front)
            assertEquals(SettingsTab.Settings, swap.behind)
            assertEquals(1, swap.direction)
            assertEquals(0.6f, swap.progress.value, 0.001f)

            swap.settle(t1)
            assertEquals(SettingsTab.Settings, swap.behind)

            swap.settle(t2)
            assertEquals(SettingsTab.Gallery, swap.front)
            assertNull(swap.behind)
        }
    }
}

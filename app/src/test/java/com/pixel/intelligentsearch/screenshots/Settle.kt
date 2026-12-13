package com.pixel.intelligentsearch.screenshots

import android.os.Looper
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import com.pixel.intelligentsearch.core.ui.LOADING_INDICATOR_TAG
import com.pixel.intelligentsearch.feature.search.activeBackgroundWorkCount
import org.robolectric.Shadows.shadowOf

/**
 * Screenshot tests run with system animations off (as with Accessibility > Remove animations): the app's
 * hand-rolled frame loops (Gemini corner wave, matrix and mesh backgrounds) then stay still, so their frame
 * can't depend on when the screen happened to resume. Compose animations still follow the frozen test clock.
 */
fun disableHandRolledAnimations() {
    // ValueAnimator.setDurationScale is hidden; inside the Robolectric sandbox reflection reaches it.
    android.animation.ValueAnimator::class.java.getMethod("setDurationScale", Float::class.javaPrimitiveType).invoke(null, 0f)
}

/**
 * Lets a screen finish loading before it is captured, so every capture is repeatable.
 *
 * 1. While a loading indicator (tagged [LOADING_INDICATOR_TAG]) is on screen, wait in real time for the
 *    background work, draining main-thread callbacks. Each check also publishes snapshot writes made off the
 *    main thread and moves the clock one frame so the loaded result composes; with auto-advance off nothing
 *    else would, and the loop would run until its cap.
 * 2. Then a fixed schedule long enough for any entrance animation to finish, so the capture does not depend on
 *    how long loading took; each step also drains anything that arrived late. The clock here is virtual, so a
 *    step only waits in real time while background work is running ([awaitBackgroundWork]).
 */
fun ComposeTestRule.settle(steps: Int = 30, stepMs: Long = 100, realWaitMs: Long = 120, maxLoadingWaits: Int = 250) {
    val frameMs = 16L
    fun drain(advanceMs: Long, wait: () -> Unit = { Thread.sleep(realWaitMs) }) {
        wait()
        // Move the main looper's clock with the Compose clock, so work posted with a delay (debounces) runs at
        // the same point in every run instead of whenever the looper happens to be idled.
        if (advanceMs > 0) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(advanceMs))
        } else {
            shadowOf(Looper.getMainLooper()).idle()
        }
        Snapshot.sendApplyNotifications()
        mainClock.advanceTimeBy(advanceMs)
    }
    drain(stepMs) { awaitBackgroundWork(realWaitMs) }
    var waits = 0
    while (waits < maxLoadingWaits && onAllNodes(hasTestTag(LOADING_INDICATOR_TAG), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()) {
        drain(frameMs)
        waits++
    }
    repeat(steps) { drain(stepMs) { awaitBackgroundWork(realWaitMs) } }
}

/** Waits, for at most [maxMs], until the app's background threads have stayed idle for a few checks in a row. */
internal fun awaitBackgroundWork(maxMs: Long) {
    val deadline = System.nanoTime() + maxMs * 1_000_000
    var idleChecks = 0
    while (idleChecks < 3 && System.nanoTime() < deadline) {
        idleChecks = if (backgroundWorkRunning()) 0 else idleChecks + 1
        Thread.sleep(1)
    }
}

/** True while injected background tasks are active or a coroutine IO / Room worker thread is runnable. */
private fun backgroundWorkRunning(): Boolean {
    if (activeBackgroundWorkCount() > 0) return true
    var group = Thread.currentThread().threadGroup ?: return false
    while (true) group = group.parent ?: break
    val threads = arrayOfNulls<Thread>(group.activeCount() + 16)
    val count = group.enumerate(threads)
    for (i in 0 until count) {
        val thread = threads[i] ?: continue
        val name = thread.name
        val worker = name.startsWith("DefaultDispatcher-worker") || name.startsWith("arch_disk_io")
        if (worker && thread.state == Thread.State.RUNNABLE) return true
    }
    return false
}

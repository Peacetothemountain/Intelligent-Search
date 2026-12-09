package com.pixel.intelligentsearch.baselineprofile

import android.content.ComponentName
import android.content.Intent
import androidx.benchmark.macro.MacrobenchmarkScope
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until

const val TARGET_PACKAGE = "com.pixel.intelligentsearch"

/** Opens the search overlay the way the home-screen search bar does. */
fun MacrobenchmarkScope.openOverlay() {
    startActivityAndWait(
        Intent("com.android.launcher3.action.SEARCH")
            .setPackage(TARGET_PACKAGE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    )
}

/** Opens the Discover page directly via its exported launcher entry point (`DiscoverActivity`). */
fun MacrobenchmarkScope.openDiscover() {
    startActivityAndWait(
        Intent("com.pixel.intelligentsearch.action.OPEN_DISCOVER")
            .setPackage(TARGET_PACKAGE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    )
}

/** The first thing people do in the overlay: type, see results appear, then clear the field. */
fun MacrobenchmarkScope.typeAQuery() {
    val field = device.wait(Until.findObject(By.clazz("android.widget.EditText")), 5_000) ?: return
    for (query in listOf("ca", "cal", "12*4")) {
        field.text = query
        device.waitForIdle()
    }
    field.text = ""
    device.waitForIdle()
}

/** The settings pages people open most, in the order the main page lists them. */
private val SETTINGS_PAGES = listOf("Appearance", "Search Sources", "Search Behavior", "Widget Customization", "Launch Portal")

/** Flings the current screen's scrollable container down then up, re-querying to avoid stale Compose nodes. */
private fun MacrobenchmarkScope.flingVertical() {
    for (dir in listOf(Direction.DOWN, Direction.UP)) {
        runCatching {
            device.findObject(By.scrollable(true))?.let { list ->
                list.setGestureMargin(device.displayWidth / 5)
                list.fling(dir)
            }
        }
        device.waitForIdle()
    }
}

/**
 * Opens settings and visits each main page: open, fling down and up, go back. Settings ran the slowest first frames
 * (each page lays out for the first time as its transition starts), so this is what the profile should cover.
 */
fun MacrobenchmarkScope.browseSettings() {
    startActivityAndWait()
    for (title in SETTINGS_PAGES) {
        val row = device.wait(Until.findObject(By.text(title)), 5_000) ?: continue
        row.click()
        device.waitForIdle()
        // Wait for the transition to settle and re-query the scrollable node before each fling so a
        // recomposition or retiring page node cannot trigger StaleObjectException.
        flingVertical()
        device.pressBack()
        device.wait(Until.hasObject(By.text(SETTINGS_PAGES.first())), 5_000)
    }
}

/** Opens the Search Overlay, taps into the Discover / Today cards view, scrolls through cards, and closes it. */
fun MacrobenchmarkScope.browseDiscover() {
    openOverlay()
    val discoverButton = device.wait(Until.findObject(By.desc("Discover")), 5_000) ?: return
    discoverButton.click()
    device.waitForIdle()
    flingVertical()
    device.pressBack()
    device.waitForIdle()
}

/**
 * Opens Settings, scrolls the main page, then exercises the Gallery and Wellbeing tabs from the floating pill
 * (down-fling then up-fling keeps the floating pill visible for tab switches).
 */
fun MacrobenchmarkScope.browseSettingsTabs() {
    startActivityAndWait()
    device.wait(Until.hasObject(By.text(SETTINGS_PAGES.first())), 5_000)
    flingVertical()

    for (tab in listOf("Gallery", "Wellbeing")) {
        val tabButton = device.wait(Until.findObject(By.desc(tab)), 5_000)
            ?: device.findObject(By.text(tab))
            ?: run {
                // Back from a secondary tab returns to Settings and reveals the floating pill.
                device.pressBack()
                device.waitForIdle()
                device.wait(Until.findObject(By.desc(tab)), 3_000) ?: device.findObject(By.text(tab))
            }
            ?: continue
        tabButton.click()
        device.waitForIdle()
        flingVertical()
    }

    device.pressBack()
    device.waitForIdle()
}

/**
 * Exercises secondary overlay entry points (`WidgetActivity`, `GeminiOverlayActivity`, `VoiceNebulaActivity`) when
 * the test runner has permission to launch them, ignoring non-exported launch denials cleanly on unrooted devices.
 */
fun MacrobenchmarkScope.exerciseSecondaryOverlays() {
    val overlayActivities = listOf(
        "$TARGET_PACKAGE.feature.widget.WidgetActivity",
        "$TARGET_PACKAGE.feature.gemini.GeminiOverlayActivity",
        "$TARGET_PACKAGE.feature.widget.VoiceNebulaActivity"
    )
    for (className in overlayActivities) {
        runCatching {
            startActivityAndWait(
                Intent()
                    .setComponent(ComponentName(TARGET_PACKAGE, className))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
            device.waitForIdle()
            device.pressBack()
            device.waitForIdle()
        }
        pressHome()
    }
}

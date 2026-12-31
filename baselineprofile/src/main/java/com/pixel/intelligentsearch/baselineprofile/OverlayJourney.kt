package com.pixel.intelligentsearch.baselineprofile

import android.content.ComponentName
import android.content.Intent
import android.graphics.Rect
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

/** Opens the search overlay out of a bar on the home screen: a full-width pill near the top, as the launcher reports it. */
fun MacrobenchmarkScope.openOverlayFromBar() {
    val width = device.displayWidth
    startActivityAndWait(
        Intent("com.android.launcher3.action.SEARCH")
            .setPackage(TARGET_PACKAGE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            .putExtra("com.pixel.intelligentsearch.extra.BAR_SHAPE", intArrayOf(0, 28, 0))
            .apply { sourceBounds = Rect(width / 16, 600, width * 15 / 16, 760) }
    )
    device.waitForIdle()
    device.pressBack()
    device.waitForIdle()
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
    for (query in listOf("ca", "cal", "12*4", "timer 5 min and alarm 7am")) {
        field.text = query
        device.waitForIdle()
    }
    field.text = ""
    device.waitForIdle()
}

/** The settings pages people open most, in the order the main page lists them. */
private val SETTINGS_PAGES = listOf("Appearance", "Search Sources", "Search Behavior", "Widget Customization", "Launch Portal", "Device Health and Security")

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

/** Opens and closes the rows under Search Behavior's More Options, the last row of its page. */
private fun MacrobenchmarkScope.openMoreOptions() {
    runCatching {
        device.findObject(By.scrollable(true))?.fling(Direction.DOWN)
        device.waitForIdle()
        device.findObject(By.text("More Options"))?.click()
        device.waitForIdle()
        flingVertical()
        device.findObject(By.scrollable(true))?.scrollUntil(Direction.DOWN, Until.findObject(By.text("More Options")))?.click()
        device.waitForIdle()
    }
}

/** Opens Settings directly without triggering the launcher-icon first-run tutorial redirect. */
fun MacrobenchmarkScope.openSettings() {
    startActivityAndWait(
        Intent()
            .setComponent(ComponentName(TARGET_PACKAGE, "$TARGET_PACKAGE.feature.settings.SettingsActivity"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    )
}

/**
 * Opens settings and visits each main page: open, fling down and up, go back. Settings ran the slowest first frames
 * (each page lays out for the first time as its transition starts), so this is what the profile should cover.
 */
fun MacrobenchmarkScope.browseSettings() {
    openSettings()
    for (title in SETTINGS_PAGES) {
        val row = device.wait(Until.findObject(By.text(title)), 5_000) ?: continue
        row.click()
        device.waitForIdle()
        // Wait for the transition to settle and re-query the scrollable node before each fling so a
        // recomposition or retiring page node cannot trigger StaleObjectException.
        flingVertical()
        if (title == "Search Behavior") openMoreOptions()
        device.pressBack()
        device.wait(Until.hasObject(By.text(SETTINGS_PAGES.first())), 5_000)
    }
}

/** Opens Discover directly via its exported launcher activity, flings through cards, and closes it. */
fun MacrobenchmarkScope.browseDiscover() {
    openDiscover()
    device.waitForIdle()
    flingVertical()
    device.pressBack()
    device.waitForIdle()
}

/**
 * Opens Settings, scrolls the main page, then exercises the Gallery (horizontal look/swatch swipes + vertical scroll)
 * and Wellbeing (LazyColumn fling) tabs from the floating pill.
 */
fun MacrobenchmarkScope.browseSettingsTabs() {
    openSettings()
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
        if (tab == "Gallery") {
            // Swipe across looks / swatch fan horizontally and rotate the invisible lazy Susan so GalleryPreview,
            // SwatchFan, LazySusan, and MCU tones are compiled AOT.
            val y = device.displayHeight / 2
            val xRight = (device.displayWidth * 0.80f).toInt()
            val xLeft = (device.displayWidth * 0.20f).toInt()
            runCatching { device.swipe(xRight, y, xLeft, y, 18) }
            device.waitForIdle()
            runCatching { device.swipe(xLeft, y, xRight, y, 18) }
            device.waitForIdle()
            runCatching { device.findObject(By.desc("Next swatch set"))?.click() }
            device.waitForIdle()
        }
        flingVertical()
    }

    device.pressBack()
    device.waitForIdle()
}

/**
 * Exercises secondary overlay entry points (`GeminiOverlayActivity`, `WidgetActivity`, `VoiceNebulaActivity`) when
 * exported in the nonMinifiedRelease profile build, ignoring non-exported launch denials cleanly on unrooted devices.
 */
fun MacrobenchmarkScope.exerciseSecondaryOverlays() {
    // Launch Gemini overlay, let its opening aurora ripple & pill draw, open AskBar via the center pill area, then back out.
    runCatching {
        startActivityAndWait(
            Intent()
                .setComponent(ComponentName(TARGET_PACKAGE, "$TARGET_PACKAGE.feature.gemini.GeminiOverlayActivity"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        )
        device.waitForIdle()
        // Tap Ask Gemini trigger if present to also compile the AskBar morph & officialGeminiBarPlate path.
        device.findObject(By.descContains("Ask"))?.let {
            it.click()
            device.waitForIdle()
        }
        device.pressBack()
        device.waitForIdle()
        device.pressBack()
        device.waitForIdle()
    }
    pressHome()

    val otherOverlays = listOf(
        "$TARGET_PACKAGE.feature.widget.WidgetActivity",
        "$TARGET_PACKAGE.feature.widget.VoiceNebulaActivity"
    )
    for (className in otherOverlays) {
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

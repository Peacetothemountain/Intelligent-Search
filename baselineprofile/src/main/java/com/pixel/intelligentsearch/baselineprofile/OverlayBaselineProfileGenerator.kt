package com.pixel.intelligentsearch.baselineprofile

import androidx.benchmark.macro.junit4.BaselineProfileRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Records which code the overlay runs while opening and answering the first queries, so Android compiles it ahead
 * of time when the app is installed from the Play Store instead of interpreting it on every cold start.
 */
@RunWith(AndroidJUnit4::class)
class OverlayBaselineProfileGenerator {

    @get:Rule val rule = BaselineProfileRule()

    /**
     * Strict cold-start journey (`includeInStartupProfile = true`): ONLY cold launch to first rendered frame for the
     * Search overlay so primary `classes.dex` stays tightly packed with frame-1 bytecode under
     * `dexLayoutOptimization = true`.
     */
    @Test
    fun startup() = rule.collect(packageName = TARGET_PACKAGE, includeInStartupProfile = true) {
        pressHome()
        openOverlay()
    }

    /** Discover cold launch: compiled AOT into `baseline-prof.txt` without bloating `startup-prof.txt`. */
    @Test
    fun discoverStartup() = rule.collect(packageName = TARGET_PACKAGE, includeInStartupProfile = false) {
        pressHome()
        openDiscover()
    }

    /** First-query typing & calculation: compiled AOT into `baseline-prof.txt` without bloating `startup-prof.txt`. */
    @Test
    fun overlayTyping() = rule.collect(packageName = TARGET_PACKAGE, includeInStartupProfile = false) {
        pressHome()
        openOverlayFromBar()
        pressHome()
        openOverlay()
        typeAQuery()
    }

    /** Settings navigation: the first layout of each page runs as its transition starts, the slowest frames measured. */
    @Test
    fun settings() = rule.collect(packageName = TARGET_PACKAGE, includeInStartupProfile = false) {
        pressHome()
        browseSettings()
    }

    /**
     * Non-startup hot journeys across the rest of the app (Discover / Today cards, Settings main page scrolling,
     * Gallery and Wellbeing tabs, and secondary overlays) compiled into `baseline-prof.txt` while keeping
     * `startup-prof.txt` focused strictly on the cold-start Search Overlay DEX layout.
     */
    @Test
    fun fullAppBaselineProfile() = rule.collect(packageName = TARGET_PACKAGE, includeInStartupProfile = false) {
        pressHome()
        browseDiscover()
        pressHome()
        browseSettingsTabs()
        pressHome()
        exerciseSecondaryOverlays()
    }
}

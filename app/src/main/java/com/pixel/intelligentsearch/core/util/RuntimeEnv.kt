package com.pixel.intelligentsearch.core.util

import android.os.Build
import com.pixel.intelligentsearch.BuildConfig

/*
 * NG Designs
 */

/**
 * True only when executing under Robolectric in debug unit tests.
 * Gating on [BuildConfig.DEBUG] allows R8 to constant-fold this to `false` in release builds and
 * dead-code-eliminate every test-only synchronous fallback branch from release DEX.
 */
internal val isRobolectricTest: Boolean
    inline get() = BuildConfig.DEBUG && Build.FINGERPRINT.equals("robolectric", ignoreCase = true)

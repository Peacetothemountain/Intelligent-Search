package com.pixel.intelligentsearch.feature.tabs.gallery

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.io.File

@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
class WallpaperStoreLifecycleAndPaletteTest {

    @get:Rule val compose = createComposeRule()
    @get:Rule val tempDir = TemporaryFolder()

    private class TestLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle get() = registry
    }

    @Before
    fun setUp() {
        WallpaperStore.inline = true
        WallpaperStore.forget()
    }

    @After
    fun tearDown() {
        WallpaperStore.inline = false
        WallpaperStore.forget()
    }

    @Test
    fun keepWallpaperReleasesOnStopSoTrimIdleReclaimsBitmapAndRetainsAgainOnStart() {
        val store = WallpaperStore(tempDir.newFolder("wallpapers"), WallpaperSize(width = 180, height = 400))
        val wallpaper = WALLPAPERS.getValue("ink")
        val owner = TestLifecycleOwner()

        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                KeepWallpaper(store, wallpaper, "card")
            }
        }
        compose.waitForIdle()

        assertTrue(store.isRetained("card", wallpaper.id))
        assertNotNull(store.cards[wallpaper.id])

        // Backgrounding the Activity dispatches ON_STOP without disposing composition; KeepWallpaper must release.
        compose.runOnIdle { owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_STOP) }
        compose.waitForIdle()

        assertFalse("KeepWallpaper must release retention on ON_STOP", store.isRetained("card", wallpaper.id))

        store.trimIdle()
        compose.waitForIdle()
        assertNull("trimIdle must reclaim card bitmap after ON_STOP", store.cards[wallpaper.id])

        // Returning to foreground (ON_START) re-retains and restores the card bitmap.
        compose.runOnIdle { owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_START) }
        compose.waitForIdle()

        assertTrue(store.isRetained("card", wallpaper.id))
        assertNotNull(store.cards[wallpaper.id])
        store.close()
    }

    @Test
    fun paletteHonorsExportFullWidthWhenSizeFullWidthIsDeferred() {
        val wallpaper = WALLPAPERS.getValue("sunset")
        val deferredDir = tempDir.newFolder("deferred")
        val explicitDir = tempDir.newFolder("explicit")
        var resolverCalls = 0

        val deferredStore = WallpaperStore(
            dir = deferredDir,
            size = WallpaperSize(width = 180, height = 400, fullWidth = 180),
            resolveFullWidth = { _, _ ->
                resolverCalls++
                360
            }
        )
        val explicitStore = WallpaperStore(
            dir = explicitDir,
            size = WallpaperSize(width = 180, height = 400, fullWidth = 360)
        )

        val deferredPalette = deferredStore.palette(wallpaper)
        val explicitPalette = explicitStore.palette(wallpaper)

        assertEquals(1, resolverCalls)
        assertEquals(explicitPalette.seed, deferredPalette.seed)
        assertEquals(explicitPalette.main, deferredPalette.main)
        assertEquals(explicitPalette.lightTop, deferredPalette.lightTop)

        // Persisted palette cache file must also key on exportFullWidth() (360), not size.fullWidth (180).
        deferredStore.start(listOf(wallpaper.id))
        assertTrue(File(deferredDir, "v$WALLPAPER_VERSION-palettes-180x400-360.json").isFile)
        assertFalse(File(deferredDir, "v$WALLPAPER_VERSION-palettes-180x400-180.json").isFile)

        deferredStore.close()
        explicitStore.close()
    }
}

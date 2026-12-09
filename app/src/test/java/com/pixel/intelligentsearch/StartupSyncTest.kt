package com.pixel.intelligentsearch

import com.pixel.intelligentsearch.core.net.HttpsGet
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import com.pixel.intelligentsearch.feature.widget.SearchWidgetProvider
import org.robolectric.Shadows.shadowOf
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.currency.CurrencyRateRepository
import com.pixel.intelligentsearch.core.currency.CurrencyRateStore
import com.pixel.intelligentsearch.core.currency.CurrencyRateWork
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.feature.search.SelectedTextSearchActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * What [App] brings in line with the settings at every start ([StartupSync], which App calls once the user is
 * unlocked): the selected-text entry, the next doodle redraw and the currency refresh. Tested without booting the real
 * App, whose production services would keep running for the rest of the test run.
 */
@RunWith(RobolectricTestRunner::class)
class StartupSyncTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val settings by lazy { SettingsManager(context) }
    private val entry get() = ComponentName(context, SelectedTextSearchActivity::class.java)

    private fun repository() = CurrencyRateRepository(
        context, settings, CurrencyRateStore(File(context.filesDir, "startup_sync_rates.properties")),
        HttpsGet { _, _, _ -> error("startup never downloads") }
    )

    private fun sync() = kotlinx.coroutines.runBlocking {
        StartupSync.afterUnlock(context, repository(), com.pixel.intelligentsearch.core.answers.LiveAnswerEngine(context, settings, kotlinx.coroutines.Dispatchers.IO))
    }

    @Test
    fun anEntryAnOlderVersionTurnedOffIsTurnedBackOn() {
        // Older versions' Search from Selected Text switch disabled the entry; that switch is gone, so its stored value
        // no longer counts and the entry is always on.
        settings.prefs.edit().putBoolean("search_from_selected_text", false).commit()
        context.packageManager.setComponentEnabledSetting(entry, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)

        sync()
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DEFAULT, context.packageManager.getComponentEnabledSetting(entry))
    }

    @Test
    fun theNextDoodleRedrawIsArranged() {
        shadowOf(AppWidgetManager.getInstance(context))
            .bindAppWidgetId(1, ComponentName(context, SearchWidgetProvider::class.java))
        sync()
        assertTrue(AppJob.DOODLE_CHANGE.isPending(context))
    }

    @Test
    fun doodleRedrawIsSkippedWithoutPlacedWidgets() {
        sync()
        assertFalse(AppJob.DOODLE_CHANGE.isPending(context))
    }

    @Test
    fun aDailyRatesDownloadTheSettingsNoLongerAllowIsCancelled() {
        CurrencyRateWork.scheduleDaily(context)
        assertTrue(AppJob.CURRENCY_DAILY.isPending(context))

        settings.prefs.edit().put(SettingsManager.SEARCH_CALCULATOR, false).commit()
        sync()

        assertFalse(AppJob.CURRENCY_DAILY.isPending(context))
    }
}

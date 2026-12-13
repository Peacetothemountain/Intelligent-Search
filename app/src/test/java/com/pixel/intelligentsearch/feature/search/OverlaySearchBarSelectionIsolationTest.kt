package com.pixel.intelligentsearch.feature.search

import android.content.Context
import android.os.Looper
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.TextRange
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.HiltTestActivity
import com.pixel.intelligentsearch.core.data.DeviceSearchSources
import com.pixel.intelligentsearch.core.data.DeviceSearchSourcesModule
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.feature.settings.TutorialManager
import com.pixel.intelligentsearch.screenshots.disableHandRolledAnimations
import com.pixel.intelligentsearch.screenshots.settle
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import dagger.hilt.android.testing.UninstallModules
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Singleton

/**
 * Verifies recomposition and query-emission isolation in the search overlay:
 * - selection/cursor-only edits in [OverlaySearchBar] never trigger [SearchViewModel.onQueryChanged]
 *   or recompose scopes reading [OverlayUiState.hasFieldText] / [OverlayUiState.fieldText];
 * - moving [OverlayUiState.highlightedKey] invalidates only the affected items, not the container or siblings.
 */
@OptIn(ExperimentalTestApi::class)
@HiltAndroidTest
@UninstallModules(DeviceSearchSourcesModule::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h915dp-xhdpi")
class OverlaySearchBarSelectionIsolationTest {

    @Module
    @InstallIn(SingletonComponent::class)
    object FakeSourcesModule {
        @Provides
        @Singleton
        fun provideSources(): DeviceSearchSources = FakeDeviceSearchSources()
    }

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createAndroidComposeRule<HiltTestActivity>()

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val prefs get() = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)

    @Before
    fun setUp() {
        hilt.inject()
        disableHandRolledAnimations()
        TutorialManager.completeTutorial(prefs)
        prefs.edit().put(SettingsManager.SEARCH_WEB_SUGGESTIONS, false).commit()
    }

    @Test
    fun selectionOnlyFieldUpdatesDoNotTriggerOnQueryChanged() {
        compose.mainClock.autoAdvance = false
        var capturedViewModel: SearchViewModel? = null
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                val vm: SearchViewModel = hiltViewModel()
                capturedViewModel = vm
                SearchOverlayScreen(
                    onOpenSettings = {},
                    onLaunchApp = { _, _, _, _ -> true },
                    viewModel = vm,
                    isKeyboardDisabled = true
                )
            }
        }
        compose.settle()

        val field = compose.onNode(hasSetTextAction())
        field.requestFocus()
        field.performTextInput("battery")
        compose.settle()
        finishBackgroundWork()

        val vm = requireNotNull(capturedViewModel)
        assertEquals("battery", vm.uiState.value.query)

        val queryUpdates = AtomicInteger(0)
        val collector = vm.viewModelScope.launch {
            var first = true
            vm.uiState.collect {
                if (first) {
                    first = false
                } else {
                    queryUpdates.incrementAndGet()
                }
            }
        }
        shadowOf(Looper.getMainLooper()).idle()

        // Move cursor left/home/end and expand selection without altering the query text.
        field.performKeyInput {
            pressKey(Key.DirectionLeft)
            pressKey(Key.DirectionLeft)
            pressKey(Key.MoveHome)
            withKeyDown(Key.ShiftLeft) { pressKey(Key.DirectionRight) }
            pressKey(Key.MoveEnd)
        }
        compose.settle(steps = 4)

        assertEquals("Selection-only cursor moves must not trigger onQueryChanged", 0, queryUpdates.get())
        assertEquals("battery", vm.uiState.value.query)
        collector.cancel()
    }

    @Test
    fun cursorSelectionChangesDoNotRecomposeTextOnlyObservers() {
        val ui = OverlayUiState(
            hasStartedTyping = mutableStateOf(false),
            isKeyboardDismissedByUser = mutableStateOf(false),
            initialQuery = "hello"
        )
        val hasTextRecompositions = AtomicInteger(0)
        val fieldTextRecompositions = AtomicInteger(0)
        val closingUpRecompositions = AtomicInteger(0)

        compose.setContent {
            TextOnlyObserver("has", hasTextRecompositions) { ui.hasFieldText.toString() }
            TextOnlyObserver("text", fieldTextRecompositions) { ui.fieldText }
            TextOnlyObserver("closing", closingUpRecompositions) { ui.rowsClosingUp.toString() }
        }
        compose.waitForIdle()

        val hasBefore = hasTextRecompositions.get()
        val textBefore = fieldTextRecompositions.get()
        val closingBefore = closingUpRecompositions.get()

        compose.runOnIdle {
            ui.fieldState.edit { selection = TextRange(0, 3) }
            ui.fieldState.edit { selection = TextRange(2, 2) }
            ui.fieldState.edit { selection = TextRange(0, 5) }
        }
        compose.waitForIdle()

        assertEquals("hasFieldText must ignore selection changes", hasBefore, hasTextRecompositions.get())
        assertEquals("fieldText must ignore selection changes", textBefore, fieldTextRecompositions.get())
        assertEquals("rowsClosingUp must ignore selection changes", closingBefore, closingUpRecompositions.get())

        // Changing text itself still notifies fieldText observers while keeping hasFieldText stable (non-empty -> non-empty).
        compose.runOnIdle {
            ui.fieldState.edit { append("!") }
        }
        compose.waitForIdle()

        assertEquals("hasFieldText stays true on non-empty -> non-empty edit", hasBefore, hasTextRecompositions.get())
        assertEquals(textBefore + 1, fieldTextRecompositions.get())
        assertEquals("hello!", ui.fieldText)
    }

    @Test
    fun movingHighlightedKeyRecomposesOnlyFlippedDerivedItems() {
        val ui = OverlayUiState(
            hasStartedTyping = mutableStateOf(false),
            isKeyboardDismissedByUser = mutableStateOf(false),
            initialQuery = "test"
        )
        val containerRecompositions = AtomicInteger(0)
        val itemKeys = listOf("row_0", "row_1", "row_2", "row_3")
        val itemRecompositions = itemKeys.associateWith { AtomicInteger(0) }

        compose.setContent {
            SideEffect { containerRecompositions.incrementAndGet() }
            Column {
                for (key in itemKeys) {
                    val isHighlighted = remember(ui, key) { derivedStateOf { ui.highlightedKey == key } }
                    HighlightProbeRow(key, itemRecompositions.getValue(key)) { isHighlighted.value }
                }
            }
        }
        compose.waitForIdle()

        val containerInitial = containerRecompositions.get()
        val initialCounts = itemRecompositions.mapValues { it.value.get() }

        // Highlight row_1 -> only row_1 flips (false -> true).
        compose.runOnIdle { ui.highlightedKey = "row_1" }
        compose.waitForIdle()
        assertEquals("Container must not recompose when highlightedKey moves", containerInitial, containerRecompositions.get())
        assertEquals(initialCounts.getValue("row_0"), itemRecompositions.getValue("row_0").get())
        assertEquals(initialCounts.getValue("row_1") + 1, itemRecompositions.getValue("row_1").get())
        assertEquals(initialCounts.getValue("row_2"), itemRecompositions.getValue("row_2").get())
        assertEquals(initialCounts.getValue("row_3"), itemRecompositions.getValue("row_3").get())

        // Move highlight row_1 -> row_2: only row_1 and row_2 flip.
        compose.runOnIdle { ui.highlightedKey = "row_2" }
        compose.waitForIdle()
        assertEquals("Container must not recompose when highlightedKey moves", containerInitial, containerRecompositions.get())
        assertEquals(initialCounts.getValue("row_0"), itemRecompositions.getValue("row_0").get())
        assertEquals(initialCounts.getValue("row_1") + 2, itemRecompositions.getValue("row_1").get())
        assertEquals(initialCounts.getValue("row_2") + 1, itemRecompositions.getValue("row_2").get())
        assertEquals(initialCounts.getValue("row_3"), itemRecompositions.getValue("row_3").get())
    }
}

@Composable
private fun TextOnlyObserver(label: String, counter: AtomicInteger, read: () -> String) {
    SideEffect { counter.incrementAndGet() }
    Text("$label:${read()}")
}

@Composable
private fun HighlightProbeRow(key: String, counter: AtomicInteger, isHighlighted: () -> Boolean) {
    SideEffect { counter.incrementAndGet() }
    Text("$key:${isHighlighted()}")
}

package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/** The icon on each suggested action at the top of the results. */
class DirectActionIconTest {

    /** Every iconType [SearchViewModel] gives a [DirectAction]. */
    private val emitted = listOf("link", "phone", "search", "calendar", "message", "timer", "alarm", "navigation", "private_space")

    @Test
    fun noEmittedActionFallsBackToTheClipboardIcon() {
        for (type in emitted) {
            assertNotEquals(type, Symbols.Filled.ContentPaste, directActionIcon(type))
        }
        assertEquals(Symbols.Filled.ContentPaste, directActionIcon("unknown"))
    }

    @Test
    fun actionsShowWhatTheyDo() {
        assertEquals(Symbols.Filled.Timer, directActionIcon("timer"))
        assertEquals(Symbols.Filled.Alarm, directActionIcon("alarm"))
        assertEquals(Symbols.Filled.Directions, directActionIcon("navigation"))
        assertEquals(Symbols.Filled.Lock, directActionIcon("private_space"))
    }
}

package com.pixel.intelligentsearch.core.search

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class QueryNormalizerTest {

    @Test
    fun canonicalInputIsReturnedUntouched() {
        val input = "google play music 2"
        assertSame(input, QueryNormalizer.normalize(input))
    }

    @Test
    fun nonCanonicalAsciiIsStillNormalized() {
        assertEquals("google chrome", QueryNormalizer.normalize("  Google   Chrome "))
        assertEquals("google chrome", QueryNormalizer.normalize("Google-Chrome"))
        assertEquals("abc", QueryNormalizer.normalize("abc "))
        assertEquals("abc", QueryNormalizer.normalize(" abc"))
        assertEquals("a b", QueryNormalizer.normalize("a  b"))
        assertEquals("a b", QueryNormalizer.normalize("a\tb"))
    }

    @Test
    fun diacriticsAndLigaturesAreFolded() {
        assertEquals("cafe", QueryNormalizer.normalize("Café"))
        assertEquals("muller", QueryNormalizer.normalize("Müller"))
        assertEquals("strasse", QueryNormalizer.normalize("Straße"))
    }

    @Test
    fun blankAndNullYieldEmpty() {
        assertEquals("", QueryNormalizer.normalize(null))
        assertEquals("", QueryNormalizer.normalize(""))
        assertEquals("", QueryNormalizer.normalize("   "))
        assertEquals("", QueryNormalizer.normalize("!!!"))
    }

    @Test
    fun tokenizeAndInitials() {
        assertEquals(listOf("google", "play", "music"), QueryNormalizer.tokenize("Google Play-Music"))
        assertEquals("gpm", QueryNormalizer.extractInitials("Google Play Music"))
        assertEquals("yt", QueryNormalizer.extractInitials("YouTube"))
    }

    @Test
    fun nonLatinCombiningMarksAreKeptAndRecomposed() {
        assertEquals("バス", QueryNormalizer.normalize("バス"))
        assertEquals("パス", QueryNormalizer.normalize("パス"))
        assertEquals("हिंदी", QueryNormalizer.normalize("हिंदी"))
        assertEquals("한국어", QueryNormalizer.normalize("한국어"))
        // Latin accents are still folded away.
        assertEquals("cafe muller", QueryNormalizer.normalize("Café Müller!"))
    }

    @Test
    fun turkishDotlessAndDottedIFoldSafelyUnderTurkishLocale() {
        val previous = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.forLanguageTag("tr-TR"))
        try {
            assertEquals("istanbul", QueryNormalizer.normalize("İstanbul"))
            assertEquals("istanbul", QueryNormalizer.normalize("İSTANBUL"))
            assertEquals("isik", QueryNormalizer.normalize("Işık"))
            assertEquals("diyarbakir", QueryNormalizer.normalize("Diyarbakır"))
            assertEquals("instagram", QueryNormalizer.normalize("INSTAGRAM"))
            assertEquals("is", QueryNormalizer.extractInitials("İstanbul Studio"))
            assertEquals("im", QueryNormalizer.extractInitials("İstanbulMap"))
            assertEquals("is", QueryNormalizer.extractCamelCaseInitials("İstanbul Studio"))
        } finally {
            java.util.Locale.setDefault(previous)
        }
    }

    @Test
    fun diacriticsFoldBeforeBuildingAcronymsAndInitials() {
        assertEquals("es", QueryNormalizer.extractInitials("Éclair Studio"))
        assertEquals("es", QueryNormalizer.extractInitials("ÉclairStudio"))
        assertEquals("es", QueryNormalizer.extractCamelCaseInitials("Éclair Studio"))
        assertEquals("es", QueryNormalizer.extractCamelCaseInitials("E\u0301clair Studio"))
        assertEquals("ue", QueryNormalizer.extractCamelCaseInitials("Über Eats"))
    }
}

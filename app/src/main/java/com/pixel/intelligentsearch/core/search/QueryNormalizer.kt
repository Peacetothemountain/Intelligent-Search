package com.pixel.intelligentsearch.core.search

import java.text.Normalizer
import java.util.regex.Pattern

/**
 * High-performance canonical query normalizer for Google-grade search indexing and matching.
 * Provides:
 * 1. Unicode NFD diacritic and accent stripping (e.g. "café" -> "cafe", "Müller" -> "muller")
 * 2. Punctuation folding and whitespace compaction
 * 3. Conjunctive multi-token extraction
 */
object QueryNormalizer {
    private val DIACRITICS_PATTERN = Pattern.compile("\\p{InCombiningDiacriticalMarks}+")
    // Combining marks stay: outside Latin they tell letters apart (バ vs パ, Devanagari vowel signs).
    private val PUNCTUATION_PATTERN = Pattern.compile("[^\\p{L}\\p{M}\\p{N}\\s]")
    private val WHITESPACE_PATTERN = Pattern.compile("\\s+")

    /**
     * True when [s] is already in canonical form: only `a-z` / `0-9` separated by single spaces, with
     * no leading or trailing space. Every normalization step is the identity for such input, so the
     * allocation-heavy Unicode pipeline can be skipped (the common case while typing a query).
     */
    private fun isCanonicalAscii(s: String): Boolean {
        var previousWasSpace = true // a leading space is not canonical
        for (c in s) {
            if (c in 'a'..'z' || c in '0'..'9') {
                previousWasSpace = false
            } else if (c == ' ' && !previousWasSpace) {
                previousWasSpace = true
            } else {
                return false
            }
        }
        return !previousWasSpace // also rejects the empty string and a trailing space
    }

    private fun isPureAscii(s: String): Boolean {
        for (i in 0 until s.length) {
            if (s[i].code >= 0x80) return false
        }
        return true
    }

    private fun normalizeAscii(s: String): String {
        val sb = StringBuilder(s.length)
        var pendingSpace = false
        for (i in 0 until s.length) {
            when (val c = s[i]) {
                in 'a'..'z', in '0'..'9' -> {
                    if (pendingSpace && sb.isNotEmpty()) sb.append(' ')
                    sb.append(c)
                    pendingSpace = false
                }
                in 'A'..'Z' -> {
                    if (pendingSpace && sb.isNotEmpty()) sb.append(' ')
                    sb.append((c.code + 32).toChar())
                    pendingSpace = false
                }
                else -> {
                    pendingSpace = true
                }
            }
        }
        return sb.toString()
    }

    /**
     * [text] with the letters that have no accent to take off written as they're typed without the key: "ß" as "ss",
     * "ø" as "o", "æ" as "a", "ı"/"İ" as "i". NFD leaves them whole, so "strasse" would never find "Straße".
     */
    fun foldLetters(text: String): String {
        var sb: StringBuilder? = null
        for (i in 0 until text.length) {
            val c = text[i]
            val first: Char
            var second = '\u0000'
            when (c) {
                'ß', 'ẞ' -> { first = 's'; second = 's' }
                'œ', 'Œ' -> { first = 'o'; second = 'e' }
                'æ', 'Æ' -> first = 'a'
                'ø', 'Ø' -> first = 'o'
                'ł', 'Ł' -> first = 'l'
                'đ', 'Đ' -> first = 'd'
                'þ', 'Þ' -> first = 't'
                'ð', 'Ð' -> first = 'd'
                'ı', 'İ' -> first = 'i'
                else -> {
                    sb?.append(c)
                    continue
                }
            }
            if (sb == null) {
                sb = StringBuilder(text.length + 4)
                sb.append(text, 0, i)
            }
            sb.append(first)
            if (second != '\u0000') sb.append(second)
        }
        return sb?.toString() ?: text
    }

    internal fun isCombiningMark(c: Char): Boolean {
        val type = Character.getType(c)
        return type == Character.NON_SPACING_MARK.toInt() ||
            type == Character.COMBINING_SPACING_MARK.toInt() ||
            type == Character.ENCLOSING_MARK.toInt()
    }

    /**
     * Folds raw initial letters into lowercase ASCII/folded equivalents (e.g. "ÉS" -> "es", "İS" -> "is"),
     * taking the fast path when all characters are already ASCII.
     */
    internal fun foldInitials(raw: String): String {
        if (raw.isEmpty()) return ""
        if (isPureAscii(raw)) return raw.lowercase(java.util.Locale.ROOT)
        val normalized = normalize(raw)
        return if (' ' in normalized) normalized.replace(" ", "") else normalized
    }

    fun normalize(input: String?): String {
        if (input.isNullOrBlank()) return ""
        if (isCanonicalAscii(input)) return input
        if (isPureAscii(input)) return normalizeAscii(input)
        val decomposed = Normalizer.normalize(foldLetters(input), Normalizer.Form.NFD)
        val withoutAccents = DIACRITICS_PATTERN.matcher(decomposed).replaceAll("")
        val stripped = PUNCTUATION_PATTERN.matcher(withoutAccents.lowercase(java.util.Locale.ROOT)).replaceAll(" ")
        // Recompose what NFD split apart (Hangul syllables, kana with voicing marks) so keys match typed text.
        return Normalizer.normalize(WHITESPACE_PATTERN.matcher(stripped).replaceAll(" ").trim(), Normalizer.Form.NFC)
    }

    fun tokenize(input: String?): List<String> {
        val normalized = normalize(input)
        if (normalized.isEmpty()) return emptyList()
        return normalized.split(" ").filter { it.isNotEmpty() }
    }

    fun extractInitials(input: String?): String {
        if (input.isNullOrBlank()) return ""
        val tokens = tokenize(input)
        if (tokens.size > 1) {
            val sb = StringBuilder(tokens.size)
            for (token in tokens) {
                sb.append(token[0])
            }
            return sb.toString()
        }
        // Support CamelCase / PascalCase words (e.g. YouTube -> "yt", WhatsApp -> "wa", SoundCloud -> "sc")
        val capitals = foldInitials(input.filter { it.isUpperCase() })
        if (capitals.length in 2..5) {
            return capitals
        }
        return ""
    }

    /**
     * Extracts initials at both word boundaries and CamelCase transitions (e.g. "YouTube Music" -> "ytm",
     * "WhatsApp Business" -> "wab", "Éclair Studio" -> "es"). Returns empty when fewer than 2 initials exist.
     */
    fun extractCamelCaseInitials(input: String?): String {
        if (input.isNullOrBlank()) return ""
        val trimmed = input.trim()
        val sb = StringBuilder()
        var hasPrev = false
        var prevWasLetterOrDigit = false
        var prevWasLower = false
        for (i in trimmed.indices) {
            val c = trimmed[i]
            if (c.code >= 0x80 && isCombiningMark(c)) continue
            if (!c.isLetterOrDigit()) {
                hasPrev = true
                prevWasLetterOrDigit = false
                prevWasLower = false
                continue
            }
            if (!hasPrev || !prevWasLetterOrDigit || (prevWasLower && c.isUpperCase())) {
                sb.append(c)
            }
            hasPrev = true
            prevWasLetterOrDigit = true
            prevWasLower = c.isLowerCase()
        }
        val normalized = foldInitials(sb.toString())
        return if (normalized.length >= 2) normalized else ""
    }

    fun containsAllTokens(target: String?, queryTokens: List<String>): Boolean {
        if (target.isNullOrBlank() || queryTokens.isEmpty()) return false
        val targetTokens = tokenize(target)
        return queryTokens.all { qToken ->
            targetTokens.any { tToken -> tToken.startsWith(qToken) || tToken.contains(qToken) }
        }
    }

    fun containsAllTokens(target: String?, query: String?): Boolean {
        if (target.isNullOrBlank() || query.isNullOrBlank()) return false
        val queryTokens = tokenize(query)
        return containsAllTokens(target, queryTokens)
    }
}

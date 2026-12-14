package com.pixel.intelligentsearch.core.util

/** [text] with other scripts' decimal digits (Arabic-Indic, Persian, Devanagari, full-width...) written in ASCII. */
fun asciiDigits(text: String): String {
    var firstNonAsciiDigit = -1
    for (i in 0 until text.length) {
        val c = text[i]
        if (c.code >= 0x80 && c.isDigit() && Character.digit(c, 10) in 0..9) {
            firstNonAsciiDigit = i
            break
        }
    }
    if (firstNonAsciiDigit < 0) return text
    return buildString(text.length) {
        append(text, 0, firstNonAsciiDigit)
        for (i in firstNonAsciiDigit until text.length) {
            val c = text[i]
            val digit = if (c.code >= 0x80 && c.isDigit()) Character.digit(c, 10) else -1
            append(if (digit in 0..9) ('0'.code + digit).toChar() else c)
        }
    }
}

package com.pixel.intelligentsearch.core.search

import com.pixel.intelligentsearch.core.currency.CurrencyRates
import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Currency
import java.util.IllformedLocaleException
import java.util.Locale
import kotlin.math.*

/**
 * High-performance, zero-network Scientific Mathematical Expression Parser,
 * Bitwise Evaluator, and Unit & Currency Converter.
 *
 * Implements a recursive descent parser with an extensible tokenizer,
 * supporting trigonometric, logarithmic, root, combinatoric, and bitwise operations.
 */
object MathematicalExpressionEngine {

    private const val MAX_EXPRESSION_LENGTH = 256

    @androidx.compose.runtime.Immutable
    sealed class MathEvaluationResult {
        data class Computation(val expression: String, val formattedResult: String, val numericValue: Double) : MathEvaluationResult()
        data class Bitwise(val expression: String, val decimalValue: Long, val hexValue: String, val binaryValue: String) : MathEvaluationResult()
        /** [currencyRates] is the table a currency conversion used; null for other units. */
        data class UnitConversion(
            val fromValue: Double,
            val fromUnit: String,
            val toValue: Double,
            val toUnit: String,
            val formatted: String,
            val currencyRates: CurrencyRates? = null
        ) : MathEvaluationResult()
    }

    /**
     * Evaluates any math expression, bitwise operation, base conversion, or unit conversion.
     * Returns null if the query is not a valid mathematical or conversion expression.
     *
     * [currencyRates] supplies live rates; it is asked only when the query is a currency conversion. A currency
     * it doesn't list is converted with the built-in rates instead.
     */
    fun evaluate(rawQuery: String, currencyRates: () -> CurrencyRates = { CurrencyRates.BUILT_IN }): MathEvaluationResult? {
        if (rawQuery.length > MAX_EXPRESSION_LENGTH || !mayBeMathOrConversion(rawQuery)) return null
        val query = withoutQuestionWords(rawQuery)
        if (query.isEmpty()) return null

        // 1. Try Unit Conversion (e.g. "100 km to miles", "72 f in c", "100 usd to eur")
        evaluateUnitConversion(query, currencyRates)?.let { return it }

        // 2. Try Base Conversion (e.g. "255 to hex", "0xff to dec", "15 to bin")
        evaluateBaseConversion(query)?.let { return it }

        // 3. Try Bitwise Expression (e.g. "0xFF AND 0x0F", "1 << 10", "12 XOR 4")
        evaluateBitwise(query)?.let { return it }

        // 4. Try Scientific Expression (e.g. "sin(pi/2) + sqrt(16) * ln(e^3)")
        evaluateScientific(query)?.let { return it }

        return null
    }

    /**
     * [raw] without the words and signs people put around a sum to ask for its answer: "what is 2+2", "what's 15% of
     * 80?", "2+2=", "=2+2". What is left must still be a sum or conversion on its own, so "what is love" stays a search.
     */
    private fun withoutQuestionWords(raw: String): String =
        raw.trim().trimEnd('?').trim().replace(REGEX_QUESTION_PREFIX, "").trim().trim('=').trim()
            // The minus sign keyboards and copied text use ("−5+3") is the hyphen's minus.
            .replace('−', '-')
            .let(::withSigns)

    /**
     * [text] with the words a sum is said in turned into its signs, as voice search writes it down: "9 times 9" is 9*9,
     * "100 divided by 4" is 100/4, "2 to the power of 10" is 2^10, "5 squared" is 5^2, "square root of 16" is sqrt(16).
     * Only between numbers (or after one, for "squared"), so words that aren't a sum stay words.
     */
    private fun withSigns(spoken: String): String {
        // Voice search writes small numbers as words: "nine times nine", "9 times nine".
        val text = SpokenNumbers.withDigits(spoken)
        if (!text.any { it.isDigit() }) return text
        return text
            .replace(REGEX_SPOKEN_ROOT) { "sqrt(${it.groupValues[1]})" }
            .replace(REGEX_SPOKEN_POWER) { "^${if (it.groupValues[1].equals("squared", ignoreCase = true)) 2 else 3}" }
            .replace(REGEX_SPOKEN_PERCENT, "%")
            .replace(REGEX_SPOKEN_OPERATOR) { SPOKEN_OPERATORS.getValue(it.groupValues[1].lowercase(Locale.ROOT).replace(REGEX_WHITESPACE, " ")) }
    }


    /**
     * Whether [word] is a unit or currency the converter knows ("km", "ft2", "euros", "usd"), which a spell checker
     * should leave as typed.
     */
    fun isUnitName(word: String): Boolean {
        val unit = canonicalUnit(word)
        return unit in CURRENCY_NAMES || unit in CurrencyRates.BUILT_IN.perBase || isTemperature(unit) || unitTables(Locale.US).any { unit in it } ||
            unit in volumeUnitsImperial || unit in massUnitsMetricTon
    }

    // ---------------------------------------------------------------------------------------------
    // SCIENTIFIC EXPRESSION PARSER
    // ---------------------------------------------------------------------------------------------

    private const val MATH_TRIGGER_CHARS = "+-*/%^!()×÷√²³−~&|<>$€£¥₹°"
    private const val CURRENCY_SYMBOL_CHARS = "$€£¥₹"
    private const val SCIENTIFIC_TRIGGER_CHARS = "+-*/%^!()×÷√π²³"
    private val BASE_TARGET_WORDS = setOf("hex", "hexadecimal", "dec", "decimal", "bin", "binary", "oct", "octal")
    /** Additional ISO 4217 currency codes served by live ECB/exchange feeds beyond [CurrencyRates.BUILT_IN]. */
    private val LIVE_ISO_CURRENCY_CODES = setOf(
        "bgn", "czk", "dkk", "huf", "pln", "ron", "isk", "try", "idr", "ils", "myr", "php", "thb",
        "twd", "vnd", "cop", "clp", "pen", "ars", "egp", "ngn", "pkr", "bdt", "uah", "rub", "qar",
        "kwd", "omr", "bhd", "jod", "mad"
    )

    private fun isConversionTargetWord(word: String): Boolean {
        if (word in BASE_TARGET_WORDS || word in LIVE_ISO_CURRENCY_CODES) return true
        if (isUnitName(word)) return true
        return word.length > 3 && word.endsWith('s') && isUnitName(word.dropLast(1))
    }

    /**
     * Cheap zero-regex early-out so plain app/contact/English searches like "chrome", "how to make pasta",
     * or "sign in" skip all regex passes. Any query with digits or math/currency symbols passes immediately;
     * digit-free multi-word queries pass only if they contain a spoken number word, or a conversion keyword
     * ("to"/"in"/"into") followed by a recognized target unit/currency/base word.
     */
    internal fun mayBeMathOrConversion(raw: String): Boolean {
        var hasWhitespace = false
        for (i in 0 until raw.length) {
            val c = raw[i]
            if (c in '0'..'9' || c in MATH_TRIGGER_CHARS) return true
            if (c.isWhitespace()) hasWhitespace = true
        }
        if (!hasWhitespace) return false
        var hasConversionKeyword = false
        var lastWordStart = -1
        var lastWordEnd = -1
        var wordStart = -1
        for (i in 0..raw.length) {
            val isLetter = i < raw.length && (raw[i] in 'a'..'z' || raw[i] in 'A'..'Z')
            if (isLetter) {
                if (wordStart < 0) wordStart = i
            } else if (wordStart >= 0) {
                val len = i - wordStart
                lastWordStart = wordStart
                lastWordEnd = i
                if (len == 2 && (raw.regionMatches(wordStart, "to", 0, 2, ignoreCase = true) ||
                        raw.regionMatches(wordStart, "in", 0, 2, ignoreCase = true))) {
                    hasConversionKeyword = true
                } else if (len == 4 && raw.regionMatches(wordStart, "into", 0, 4, ignoreCase = true)) {
                    hasConversionKeyword = true
                } else if (len in 3..9 && SpokenNumbers.isStarterWord(raw.substring(wordStart, i).lowercase(Locale.ROOT))) {
                    return true
                }
                wordStart = -1
            }
        }
        if (!hasConversionKeyword || lastWordStart < 0) return false
        val lastWord = raw.substring(lastWordStart, lastWordEnd).lowercase(Locale.ROOT)
        return isConversionTargetWord(lastWord)
    }

    private val REGEX_QUESTION_PREFIX get() = MathPatterns.REGEX_QUESTION_PREFIX
    private val SPOKEN_OPERATORS get() = MathPatterns.SPOKEN_OPERATORS
    private val REGEX_SPOKEN_OPERATOR get() = MathPatterns.REGEX_SPOKEN_OPERATOR
    private val REGEX_SPOKEN_POWER get() = MathPatterns.REGEX_SPOKEN_POWER
    private val REGEX_SPOKEN_PERCENT get() = MathPatterns.REGEX_SPOKEN_PERCENT
    private val REGEX_SPOKEN_ROOT get() = MathPatterns.REGEX_SPOKEN_ROOT
    private val REGEX_MULTIPLICATION_X get() = MathPatterns.REGEX_MULTIPLICATION_X
    private val REGEX_ALLOWED_CHARS get() = MathPatterns.REGEX_ALLOWED_CHARS
    private val REGEX_BASE_CONVERSION get() = MathPatterns.REGEX_BASE_CONVERSION
    private val REGEX_BARE_HEX get() = MathPatterns.REGEX_BARE_HEX
    private val REGEX_BITWISE get() = MathPatterns.REGEX_BITWISE
    private val REGEX_BITWISE_NOT get() = MathPatterns.REGEX_BITWISE_NOT
    private val REGEX_UNIT_CONVERSION get() = UnitTables.REGEX_UNIT_CONVERSION
    private val REGEX_CURRENCY_THOUSANDS get() = UnitTables.REGEX_CURRENCY_THOUSANDS
    private val REGEX_FEET_AND_INCHES get() = UnitTables.REGEX_FEET_AND_INCHES
    private val REGEX_FLUID_OUNCE get() = UnitTables.REGEX_FLUID_OUNCE
    private val REGEX_NAUTICAL_MILE get() = UnitTables.REGEX_NAUTICAL_MILE
    private val REGEX_SQUARE_OR_CUBIC_UNIT get() = UnitTables.REGEX_SQUARE_OR_CUBIC_UNIT
    private val REGEX_VOLUME_SYSTEM get() = UnitTables.REGEX_VOLUME_SYSTEM
    private val REGEX_METRIC_TON get() = UnitTables.REGEX_METRIC_TON
    private val REGEX_SHORT_OR_LONG_TON get() = UnitTables.REGEX_SHORT_OR_LONG_TON
    private val REGEX_BARE_CURRENCY_CONVERSION get() = UnitTables.REGEX_BARE_CURRENCY_CONVERSION
    private val KITCHEN_MEASURES get() = UnitTables.KITCHEN_MEASURES
    private val REGEX_DEGREES_SCALE get() = UnitTables.REGEX_DEGREES_SCALE
    private val REGEX_SCIENTIFIC_NUMBER get() = MathPatterns.REGEX_SCIENTIFIC_NUMBER
    private val REGEX_SIGNED_NUMBER get() = MathPatterns.REGEX_SIGNED_NUMBER
    private val REGEX_SPACE_SEPARATED_NUMBERS get() = MathPatterns.REGEX_SPACE_SEPARATED_NUMBERS
    private val REGEX_PHONE_OR_DATE get() = MathPatterns.REGEX_PHONE_OR_DATE
    private val REGEX_INTERNATIONAL_NUMBER get() = MathPatterns.REGEX_INTERNATIONAL_NUMBER
    private const val INTERNATIONAL_NUMBER_DIGITS = 8
    private val REGEX_DASHED_DIGITS get() = MathPatterns.REGEX_DASHED_DIGITS
    private val REGEX_SPACED_DASH get() = MathPatterns.REGEX_SPACED_DASH
    private val NOT_A_SUM get() = MathPatterns.NOT_A_SUM
    private val REGEX_BARE_EXPONENT get() = MathPatterns.REGEX_BARE_EXPONENT
    private val REGEX_NUMBER_TIMES_CONSTANT get() = MathPatterns.REGEX_NUMBER_TIMES_CONSTANT
    private val REGEX_MOD_WORD get() = MathPatterns.REGEX_MOD_WORD
    private val REGEX_DEGREES get() = MathPatterns.REGEX_DEGREES
    private val REGEX_CURRENCY_SIGN get() = MathPatterns.REGEX_CURRENCY_SIGN
    private val REGEX_SPACE_GROUPED_NUMBER get() = MathPatterns.REGEX_SPACE_GROUPED_NUMBER
    private val REGEX_LAKH_GROUPED_NUMBER get() = MathPatterns.REGEX_LAKH_GROUPED_NUMBER
    private val REGEX_THOUSANDS_SEPARATOR get() = MathPatterns.REGEX_THOUSANDS_SEPARATOR
    private val REGEX_DOT_GROUPED_NUMBER get() = MathPatterns.REGEX_DOT_GROUPED_NUMBER
    private val REGEX_PERCENT_OF get() = MathPatterns.REGEX_PERCENT_OF
    private val REGEX_PERCENT_OFF get() = MathPatterns.REGEX_PERCENT_OFF
    private val REGEX_CURRENCY_PREFIX get() = UnitTables.REGEX_CURRENCY_PREFIX
    private val REGEX_WHITESPACE get() = MathPatterns.REGEX_WHITESPACE
    private val REGEX_ROOT_OF_NUMBER get() = MathPatterns.REGEX_ROOT_OF_NUMBER
    private val REGEX_FUNC_NO_PAREN get() = MathPatterns.REGEX_FUNC_NO_PAREN

    /** Deferred holder for math/bitwise regexes so plain non-math queries never pay <clinit> compile cost. */
    private object MathPatterns {
        val REGEX_QUESTION_PREFIX = Regex("^(?:what(?:'s|’s|s| is)|how much is|calculate|compute)\\s+", RegexOption.IGNORE_CASE)
        val SPOKEN_OPERATORS = mapOf(
            "times" to "*", "multiplied by" to "*", "plus" to "+", "added to" to "+", "minus" to "-",
            "divided by" to "/", "over" to "/", "to the power of" to "^", "to the" to "^", "mod" to "%", "modulo" to "%"
        )
        val REGEX_SPOKEN_OPERATOR = Regex(
            "(?<=[0-9)%])\\s+(times|multiplied\\s+by|plus|added\\s+to|minus|divided\\s+by|over|to\\s+the\\s+power\\s+of|to\\s+the|mod|modulo)\\s+(?=[-0-9(.])",
            RegexOption.IGNORE_CASE
        )
        val REGEX_SPOKEN_POWER = Regex("(?<=[0-9)])\\s+(squared|cubed)\\b", RegexOption.IGNORE_CASE)
        val REGEX_SPOKEN_PERCENT = Regex("(?<=[0-9])\\s*percent\\b", RegexOption.IGNORE_CASE)
        val REGEX_SPOKEN_ROOT = Regex("\\b(?:the\\s+)?square\\s+root\\s+of\\s+([0-9.,]+)", RegexOption.IGNORE_CASE)
        val REGEX_MULTIPLICATION_X = Regex("(?<=[0-9)])(?:(?<!(?<![0-9.])0)\\s*[xX]|\\s+[xX])\\s*(?=[0-9(])")
        val REGEX_ALLOWED_CHARS = Regex("^[0-9a-zA-Z.+\\-*/%^!()_,]+$")
        val REGEX_BASE_CONVERSION = Regex(
            "^([0-9a-fA-FxXbBoO]+)\\s+(?:to|in|into)\\s+(hex(?:adecimal)?|dec(?:imal)?|bin(?:ary)?|oct(?:al)?)$",
            RegexOption.IGNORE_CASE
        )
        val REGEX_BARE_HEX = Regex(
            "^(?=.*[a-fA-F])(?:(?=.*[0-9])|(?=[^aAeE]{2,}$)|(?=.{8})|" +
                "(?=.*[aA])(?=.*[bB])(?=.*[cC])(?=.*[dD])(?=.*[eE])(?=.*[fF]))[0-9a-fA-F]{1,16}$"
        )
        val REGEX_BITWISE = Regex("^([0-9a-fA-FxXbB]+)\\s+(AND|OR|XOR|SHL|SHR|USHR|<<|>>|>>>|&|\\|)\\s+([0-9a-fA-FxXbB]+)$", RegexOption.IGNORE_CASE)
        val REGEX_BITWISE_NOT = Regex("^(?:NOT|~)\\s*([0-9a-fA-FxXbB]+)$", RegexOption.IGNORE_CASE)
        val REGEX_SCIENTIFIC_NUMBER = Regex("^[+-]?[0-9]+(?:\\.[0-9]+)?[eE][+-]?[0-9]+$")
        val REGEX_SIGNED_NUMBER = Regex("^[+-]+[0-9.]+$")
        val REGEX_SPACE_SEPARATED_NUMBERS = Regex("\\d\\s+\\d")
        val REGEX_PHONE_OR_DATE = Regex(
            "^\\d{3}-\\d{4}$" +
                "|^\\+?1?-?\\d{3}-\\d{3}-\\d{4}$" +
                "|^\\+?1?-?\\(\\d{3}\\)-?\\d{3}-?\\d{4}$" +
                "|^\\d{4}-\\d{1,2}-\\d{1,2}$" +
                "|^\\d{1,2}-\\d{1,2}-\\d{2,4}$" +
                "|^\\d{1,2}/\\d{1,2}/\\d{2,4}$" +
                "|^\\d{4}/\\d{1,2}/\\d{1,2}$"
        )
        val REGEX_INTERNATIONAL_NUMBER = Regex("^\\+\\d{1,4}(?:-\\d+)+$")
        val REGEX_DASHED_DIGITS = Regex("^\\d+(?:-\\d+)+$")
        val REGEX_SPACED_DASH = Regex("\\d\\s+-|-\\s+\\d")
        val NOT_A_SUM = setOf("24/7", "24/7/365", "9-5", "7-11", "9/11", "9-11", "50/50", "20/20")
        val REGEX_BARE_EXPONENT = Regex("^e[-+]\\d+$")
        val REGEX_NUMBER_TIMES_CONSTANT = Regex("^[0-9.]+(?:pi|tau|phi)$")
        val REGEX_MOD_WORD = Regex("(?<=[0-9)])\\s*\\bmod\\b\\s*(?=[0-9(])", RegexOption.IGNORE_CASE)
        val REGEX_DEGREES = Regex("([0-9]+(?:[.,][0-9]+)?)\\s*°(?![a-zA-Z])")
        val REGEX_CURRENCY_SIGN = Regex("[$€£¥₹]")
        val REGEX_SPACE_GROUPED_NUMBER = Regex("(?<![\\d.,])[1-9]\\d{0,2}(?:[ \\u00A0\\u202F]\\d{3})+(?!\\d)")
        val REGEX_LAKH_GROUPED_NUMBER = Regex("(?<![\\d.,])\\d{1,2}(?:,\\d{2})+,\\d{3}(?![\\d,])")
        val REGEX_THOUSANDS_SEPARATOR = Regex("(?<=\\d),(?=\\d{3}(?!\\d))")
        val REGEX_DOT_GROUPED_NUMBER = Regex("(?<![\\d.,])[1-9]\\d{0,2}(?:\\.\\d{3})+(?![\\d.])")
        val REGEX_PERCENT_OF = Regex("%\\s*of\\s+", RegexOption.IGNORE_CASE)
        val REGEX_PERCENT_OFF = Regex("^(.+?)%\\s*off\\s+(.+)$", RegexOption.IGNORE_CASE)
        val REGEX_WHITESPACE = Regex("\\s+")
        val REGEX_ROOT_OF_NUMBER = Regex("√\\s*([0-9.,]+)")
        val REGEX_FUNC_NO_PAREN = Regex("^(sqrt|cbrt|sin|cos|tan|asin|acos|atan|sinh|cosh|tanh|ln|log|log10|log2|abs|round|floor|ceil|rad|deg)\\s+([+-]?[0-9.,]+(?:[eE][-+]?[0-9]+)?)$", RegexOption.IGNORE_CASE)
    }

    private fun evaluateScientific(input: String): MathEvaluationResult.Computation? {
        // Fast-reject inputs with no digits and no math operators/symbols before running regex passes.
        var hasDigit = false
        var hasTrigger = false
        var hasCurrency = false
        for (i in 0 until input.length) {
            val c = input[i]
            if (c in '0'..'9') hasDigit = true
            else if (c in SCIENTIFIC_TRIGGER_CHARS) hasTrigger = true
            if (c in CURRENCY_SYMBOL_CHARS) hasCurrency = true
        }
        if (!hasDigit && !hasTrigger) return null
        // "$5 + €5" adds two currencies, which the sum would add as plain numbers: no answer rather than a wrong one.
        if (hasCurrency && REGEX_CURRENCY_SIGN.findAll(input).map { it.value }.distinct().count() > 1) return null
        val trimmedBase = input.trim()
        val trimmed = if ('√' in trimmedBase) {
            trimmedBase.replace(REGEX_ROOT_OF_NUMBER, "sqrt($1)").replace("√", "sqrt")
        } else {
            trimmedBase
        }
        val funcMatch = if (hasDigit && ' ' in trimmed) REGEX_FUNC_NO_PAREN.matchEntire(trimmed) else null
        val normalizedInput = if (funcMatch != null) {
            "${funcMatch.groupValues[1]}(${funcMatch.groupValues[2]})"
        } else {
            trimmed
        }

        var withNormalizedOperators = normalizedInput
        if ('×' in withNormalizedOperators) withNormalizedOperators = withNormalizedOperators.replace("×", "*")
        if ('÷' in withNormalizedOperators) withNormalizedOperators = withNormalizedOperators.replace("÷", "/")
        if ('x' in withNormalizedOperators || 'X' in withNormalizedOperators) {
            withNormalizedOperators = withNormalizedOperators.replace(REGEX_MULTIPLICATION_X, "*")
        }
        if ('π' in withNormalizedOperators) withNormalizedOperators = withNormalizedOperators.replace("π", "pi")
        if ('²' in withNormalizedOperators) withNormalizedOperators = withNormalizedOperators.replace("²", "^2")
        if ('³' in withNormalizedOperators) withNormalizedOperators = withNormalizedOperators.replace("³", "^3")
        if ('°' in withNormalizedOperators || withNormalizedOperators.contains("deg", ignoreCase = true)) {
            withNormalizedOperators = withNormalizedOperators.replace(REGEX_DEGREES, "rad($1)")
        }
        if (withNormalizedOperators.contains("mod", ignoreCase = true)) {
            withNormalizedOperators = withNormalizedOperators.replace(REGEX_MOD_WORD, "%")
        }
        if (hasCurrency) {
            withNormalizedOperators = withNormalizedOperators.replace(REGEX_CURRENCY_SIGN, "")
        }
        if ('%' in withNormalizedOperators) {
            withNormalizedOperators = withNormalizedOperators
                .replace(REGEX_PERCENT_OFF, "($2)-($1)%")
                .replace(REGEX_PERCENT_OF, "%*")
        }
        if (spaceGroupsDigits() &&
            (' ' in withNormalizedOperators || '\u00A0' in withNormalizedOperators || '\u202F' in withNormalizedOperators)
        ) {
            withNormalizedOperators = withNormalizedOperators.replace(REGEX_SPACE_GROUPED_NUMBER) { it.value.filter(Char::isDigit) }
        }

        if (REGEX_SPACE_SEPARATED_NUMBERS.containsMatchIn(withNormalizedOperators)) return null

        // Numbers inside functions are read the phone's way too: "sqrt(6,25)" where the decimal point is a comma.
        val expr = localNumbers(withNormalizedOperators.replace(" ", ""))

        if (!isLikelyMathExpression(expr, spacedDash = REGEX_SPACED_DASH.containsMatchIn(withNormalizedOperators))) return null

        return try {
            val parser = ExpressionParser(expr)
            val result = parser.parse()
            if (!result.isFinite()) return null

            // A whole number past 2^53 is more than a double holds exactly: it is written in full only when the sum
            // can be worked out exactly ("123456789*987654321"), else its last digits would be wrong. A small answer
            // worked out from numbers that large ("2^60+1-2^60") lost its last digits on the way, so it is shown only
            // when it can be worked out exactly.
            val whole = result % 1.0 == 0.0
            val inFull = whole && abs(result) < EXACT_DOUBLE_LIMIT
            val exact = if (whole && (!inFull || parser.lostDigits || parser.inexactNumber)) ExactParser(expr).parse() else null
            if (exact == null && (parser.lostDigits || (inFull && parser.inexactNumber))) return null
            val formatted = if (exact != null && exact.abs() < LARGEST_EXACT) exact.toString() else formatNumber(result)
            MathEvaluationResult.Computation(
                expression = input,
                formattedResult = formatted,
                numericValue = result
            )
        } catch (e: Exception) {
            null
        }
    }

    /**
     * [text]'s numbers with "." as the decimal point and no separators. A comma is a thousands separator where the
     * decimal point is "." ("1,000") and the decimal point where it is "," ("1,25"), where "1.000" is a thousand.
     */
    private fun localNumbers(text: String): String =
        if (decimalComma()) {
            text.replace(REGEX_DOT_GROUPED_NUMBER) { it.value.replace(".", "") }.replace(',', '.')
        } else {
            // "1,00,000" can only be India's grouping of a lakh: commas there are never anything else.
            text.replace(REGEX_LAKH_GROUPED_NUMBER) { it.value.replace(",", "") }.replace(REGEX_THOUSANDS_SEPARATOR, "")
        }

    private class CachedLocaleSymbols(
        val locale: Locale,
        val decimalComma: Boolean,
        val spaceGroupsDigits: Boolean,
        val latinSymbols: DecimalFormatSymbols
    )

    @Volatile
    private var cachedLocaleSymbols: CachedLocaleSymbols? = null

    private fun localeSymbols(): CachedLocaleSymbols {
        val current = Locale.getDefault()
        cachedLocaleSymbols?.takeIf { it.locale == current }?.let { return it }
        val symbols = DecimalFormatSymbols.getInstance(current)
        val decComma = symbols.decimalSeparator == ','
        val grp = symbols.groupingSeparator
        val spaceGroups = grp == ' ' || grp == '\u00A0' || grp == '\u202F'
        val latin = try {
            Locale.Builder().setLocale(current).setUnicodeLocaleKeyword("nu", "latn").build()
        } catch (_: IllformedLocaleException) {
            current
        }
        val latinSym = DecimalFormatSymbols.getInstance(latin).apply { zeroDigit = '0' }
        return CachedLocaleSymbols(current, decComma, spaceGroups, latinSym).also { cachedLocaleSymbols = it }
    }

    /** Whether the phone writes the decimal point as a comma ("1,5"), so answers are written that way too. */
    private fun decimalComma(): Boolean = localeSymbols().decimalComma

    /** Whether the phone groups thousands with a space, as French does ("1 000,5"). */
    private fun spaceGroupsDigits(): Boolean = localeSymbols().spaceGroupsDigits

    /** A result this much smaller than what it was worked out from is binary rounding left over from a zero. */
    private const val NEAR_ZERO = 1e-12

    /** The significant digits of its larger operand a sum keeps: a double holds about 16, the last of them noise. */
    private const val SUM_DIGITS = 14

    /**
     * The most a zero is ever off by. Rounding grows with the argument, but an argument of 1e12 or more made any sine
     * of it 0 (sin(1e12) is -0.6112).
     */
    private const val NEAR_ZERO_LIMIT = 1e-9

    /** [value], or 0 when it is only rounding next to [arg]: sin(pi) is 1.2e-16, cos(pi/2) 6.1e-17. */
    private fun nearZeroIsZero(value: Double, arg: Double): Double =
        if (abs(value) < min(NEAR_ZERO * abs(arg), NEAR_ZERO_LIMIT)) 0.0 else value

    /**
     * [value] without the binary rounding a decimal sum leaves in it, to [SUM_DIGITS] significant digits: 4.35 * 100 is
     * 434.99999999999994, which floor() would make 434.
     */
    private fun withoutRounding(value: Double): Double =
        if (value == 0.0 || !value.isFinite()) value else BigDecimal(value).round(MathContext(SUM_DIGITS, RoundingMode.HALF_EVEN)).toDouble()

    /**
     * [base] to the power [exponent], with a real root of a negative base where the exponent is a fraction with an odd
     * denominator: (-8)^(1/3) is -2, as a calculator gives, not undefined.
     */
    private fun power(base: Double, exponent: Double): Double {
        if (base >= 0.0 || exponent == floor(exponent)) return base.pow(exponent)
        for (denominator in 3..99 step 2) {
            val numerator = exponent * denominator
            if (abs(numerator - Math.round(numerator)) > 1e-9) continue
            val magnitude = (-base).pow(exponent)
            return if (Math.round(numerator) % 2L == 0L) magnitude else -magnitude
        }
        return Double.NaN
    }

    /** 2^53: whole numbers from here on are more than a double holds exactly. */
    private const val EXACT_DOUBLE_LIMIT = 9.007199254740992E15

    /** 2^63: an exact whole number is written out in full below this, as 20! is, and in scientific notation above. */
    private val LARGEST_EXACT: BigInteger = BigInteger.ONE.shiftLeft(63)

    /**
     * The exact value of [str], a calculation of decimal numbers with only +, -, *, whole powers, factorials and
     * brackets (what can be worked out without rounding), or null for anything else: a division, a function, a
     * constant. [parse] answers only a whole number, which is all it is asked for.
     */
    private class ExactParser(private val str: String) {
        private var pos = 0
        private var depth = 0

        fun parse(): BigInteger? = try {
            val value = expression()
            if (pos != str.length) null else value.stripTrailingZeros().takeIf { it.scale() <= 0 }?.toBigIntegerExact()
        } catch (_: ArithmeticException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

        private fun peek(): Char? = str.getOrNull(pos)

        /**
         * [x], refused when it has more than [MAX_EXACT_DIGITS] digits before or after the point. Every number is
         * checked as it is read and made, so none is ever large: the calculator runs on each keystroke, and
         * "(1e10000000+1)^0*1e16" written out in full took seconds.
         */
        private fun capped(x: BigDecimal): BigDecimal {
            if (x.precision().toLong() - x.scale().toLong() > MAX_EXACT_DIGITS ||
                x.scale() > MAX_EXACT_DIGITS ||
                x.scale() < -MAX_EXACT_DIGITS
            ) {
                throw IllegalArgumentException("Too long")
            }
            return x
        }

        private fun expression(): BigDecimal {
            var x = term()
            while (true) {
                x = when (peek()) {
                    '+' -> { pos++; capped(x.add(term())) }
                    '-' -> { pos++; capped(x.subtract(term())) }
                    else -> return x
                }
            }
        }

        private fun term(): BigDecimal {
            var x = factor()
            while (true) {
                x = when (peek()) {
                    '*' -> { pos++; x.multiply(factor()) }
                    '(' -> x.multiply(factor())
                    else -> return x
                }
                capped(x)
            }
        }

        private fun factor(): BigDecimal {
            if (++depth > 80) throw IllegalArgumentException("Too deep")
            var negative = false
            while (peek() == '+' || peek() == '-') if (str[pos++] == '-') negative = !negative
            var x = when {
                peek() == '(' -> {
                    pos++
                    val inner = expression()
                    if (peek() != ')') throw IllegalArgumentException("Missing )")
                    pos++
                    inner
                }
                peek()?.let { it.isDigit() || it == '.' } == true -> number()
                else -> throw IllegalArgumentException("Not exact")
            }
            while (peek() == '!') {
                pos++
                // intValueExact, not toInt: 4294967299 would wrap round to 3.
                val n = x.toBigIntegerExact().intValueExact()
                if (n !in 0..20) throw IllegalArgumentException("Factorial out of range")
                x = (2..n).fold(BigDecimal.ONE) { product, i -> product.multiply(BigDecimal(i)) }
            }
            if (peek() == '%') throw IllegalArgumentException("Not exact")
            if (peek() == '^') {
                pos++
                // 0^4294967296 wrapped round to 0^0, which is 1.
                val exponent = factor().toBigIntegerExact().intValueExact()
                val wholeDigits = x.precision().toLong() - x.scale().toLong()
                val resultScale = x.scale().toLong() * exponent
                if (exponent !in 0..MAX_EXACT_DIGITS ||
                    (wholeDigits - 1L) * exponent > MAX_EXACT_DIGITS ||
                    resultScale !in -MAX_EXACT_DIGITS.toLong()..MAX_EXACT_DIGITS.toLong()
                ) {
                    throw IllegalArgumentException("Not exact")
                }
                x = capped(x.pow(exponent))
            }
            depth--
            return if (negative) x.negate() else x
        }

        private fun number(): BigDecimal {
            val start = pos
            while (peek()?.let { it.isDigit() || it == '.' } == true) pos++
            if (peek() == 'e' || peek() == 'E') {
                val mark = pos
                pos++
                if (peek() == '+' || peek() == '-') pos++
                val digits = pos
                while (peek()?.isDigit() == true) pos++
                // "2e" is 2 times e, a constant: not exact.
                if (pos == digits) { pos = mark; throw IllegalArgumentException("Not exact") }
            }
            return capped(BigDecimal(str.substring(start, pos)))
        }
    }

    /** The most digits an exact answer is worked out to before it's left to the double. */
    private const val MAX_EXACT_DIGITS = 400

    /** [expr] is the query with its spaces gone; [spacedDash] says a dash in it had a space beside it. */
    private fun isLikelyMathExpression(expr: String, spacedDash: Boolean = false): Boolean {
        if (expr.isEmpty()) return false
        val lower = expr.lowercase(Locale.ROOT)
        if (REGEX_SCIENTIFIC_NUMBER.matches(lower)) return true
        if (REGEX_SIGNED_NUMBER.matches(lower)) return false
        if (lower in NOT_A_SUM || REGEX_BARE_EXPONENT.matches(lower)) return false
        if (!spacedDash && (REGEX_PHONE_OR_DATE.matches(lower) || isDashedNumber(lower) || isInternationalNumber(lower))) return false

        // Must contain at least one arithmetic operator or parenthesized function call, or be a number times a
        // constant ("2pi"); bare constants ("pi", "e") or function names without arguments are not evaluated as math.
        val hasOperatorOrParens = lower.any { it in "+-*/%^!()" } || REGEX_NUMBER_TIMES_CONSTANT.matches(lower)
        if (!hasOperatorOrParens) return false

        // Check for disallowed characters
        return REGEX_ALLOWED_CHARS.matches(expr)
    }

    /**
     * Whether [expr], digits joined by dashes, reads as a phone number or ZIP+4 code rather than a subtraction:
     * "030-12345678" and "0044-20-7946-0958" (a group starting with 0, as dialing and area codes do), "98765-43210"
     * (five and five digits starting 6 to 9, as India's mobile numbers are), "94103-1234" (another long group with 4 or
     * more digits after the dash), "12-3456-7890" (three groups, 7 digits or more). Round amounts are sums
     * ("12000-3500"), as are short ones ("10-3", "2024-1999", "100-20-5") and other five-and-five ones ("45999-32999").
     */
    private fun isDashedNumber(expr: String): Boolean {
        if (!REGEX_DASHED_DIGITS.matches(expr)) return false
        val groups = expr.split('-')
        if (groups.any { it.length > 1 && it.startsWith('0') }) return true
        if (groups.any { it.endsWith("00") }) return false
        if (groups.size > 2) return groups.sumOf { it.length } >= 7
        val (left, right) = groups[0].length to groups[1].length
        if (left == 5 && right == 5) return groups[0][0] in '6'..'9'
        return left >= 3 && right >= 4 && maxOf(left, right) >= 5
    }

    /** Whether [expr] is a number with its country code, dashed: "+91-98765-43210", "+49-30-12345678". */
    private fun isInternationalNumber(expr: String): Boolean =
        REGEX_INTERNATIONAL_NUMBER.matches(expr) && expr.count(Char::isDigit) >= INTERNATIONAL_NUMBER_DIGITS

    private class ExpressionParser(private val str: String) {
        private var pos = -1
        private var ch = 0
        private var depth = 0
        /** Whether the factor or term just parsed was a bare percentage ("15%"), which "+" and "-" take of the left. */
        private var factorIsPercent = false
        private var termIsPercent = false

        /**
         * Whether the answer may be off by more than its rounding: numbers past 2^53 (more than a double holds exactly)
         * were added up to less than that ("2^60+1-2^60") or one was divided for its remainder ("(2^60+1)%7"). Such an
         * answer is written only when [ExactParser] can work it out.
         */
        var lostDigits = false
            private set

        /**
         * Whether a number was typed past 2^53 with digits a double can't hold ("9007199254740993"): close enough for
         * scientific notation, but a whole answer written out in full would show the wrong last digit.
         */
        var inexactNumber = false
            private set

        private fun nextChar() {
            ch = if (++pos < str.length) str[pos].code else -1
        }

        private fun eat(charToEat: Int): Boolean {
            while (ch == ' '.code) nextChar()
            if (ch == charToEat) {
                nextChar()
                return true
            }
            return false
        }

        fun parse(): Double {
            nextChar()
            val x = parseExpression()
            if (pos < str.length) throw IllegalArgumentException("Unexpected char: " + ch.toChar())
            return x
        }

        // Expression = Term (+ or - Term)*. Adding or taking a percentage is of what is on its left: 80 + 15% = 92.
        private fun parseExpression(): Double {
            if (++depth > 40) throw IllegalArgumentException("Expression recursion limit exceeded")
            try {
                var x = parseTerm()
                while (true) {
                    when {
                        eat('+'.code) -> { val t = parseTerm(); x = sum(x, if (termIsPercent) x * t else t) }
                        eat('-'.code) -> { val t = parseTerm(); x = sum(x, -(if (termIsPercent) x * t else t)) }
                        else -> return x
                    }
                }
            } finally {
                depth--
            }
        }

        /**
         * [a] + [b] to [SUM_DIGITS] significant digits of the larger: decimals aren't exact in binary, and what that
         * leaves (about 1e-16 of the larger) is noise, not answer. So 0.1 + 0.2 - 0.3 is 0, not 5.55e-17, while
         * 1e6 - 999999.9999999 is still 1e-7. Whole numbers add exactly and are left alone.
         */
        private fun sum(a: Double, b: Double): Double {
            val s = a + b
            if (max(abs(a), abs(b)) >= EXACT_DOUBLE_LIMIT && abs(s) < EXACT_DOUBLE_LIMIT) lostDigits = true
            if ((a % 1.0 == 0.0 && b % 1.0 == 0.0) || s == 0.0 || !s.isFinite()) return s
            val larger = max(abs(a), abs(b))
            val decimals = SUM_DIGITS - 1 - floor(log10(larger)).toInt()
            return BigDecimal(s).setScale(decimals, RoundingMode.HALF_EVEN).toDouble()
        }

        // Term = Factor (*, /, % Factor)*. "%" between two numbers is modulo ("10 % 3" = 1). Side by side is times:
        // "3(4+5)", "(2)(3)", "2pi".
        private fun parseTerm(): Double {
            var x = parseFactor()
            var percent = factorIsPercent
            while (true) {
                when {
                    eat('*'.code) -> x *= parseFactor()
                    ch == '('.code || ch in 'a'.code..'z'.code || ch in 'A'.code..'Z'.code -> x *= parseFactor()
                    eat('/'.code) -> {
                        val divisor = parseFactor()
                        if (divisor == 0.0 || divisor == -0.0) throw ArithmeticException("Division by zero")
                        x /= divisor
                    }
                    eat('%'.code) -> {
                        val mod = parseFactor()
                        if (mod == 0.0 || mod == -0.0) throw ArithmeticException("Modulo by zero")
                        if (max(abs(x), abs(mod)) >= EXACT_DOUBLE_LIMIT) lostDigits = true
                        x %= mod
                    }
                    else -> {
                        termIsPercent = percent
                        return x
                    }
                }
                percent = false
            }
        }

        /** Whether the "%" at [pos] ends its number ("50%", "15%*80", "(80+15%)") rather than starting a modulo. */
        private fun isPercentSign(): Boolean {
            if (ch != '%'.code) return false
            var next = pos + 1
            while (next < str.length && str[next] == ' ') next++
            return next >= str.length || str[next] in ")+-*/^"
        }

        // Factor = Unary (+, -)* Primary (!)* (^ Factor)?
        private fun parseFactor(): Double {
            if (++depth > 40) throw IllegalArgumentException("Expression recursion limit exceeded")
            try {
                var sign = 1.0
                while (true) {
                    if (eat('+'.code)) continue
                    if (eat('-'.code)) {
                        sign = -sign
                        continue
                    }
                    break
                }

                var x: Double
                val startPos = pos

                if (eat('('.code)) {
                    x = parseExpression()
                    if (!eat(')'.code)) throw IllegalArgumentException("Missing closing parenthesis")
                } else if (ch in '0'.code..'9'.code || ch == '.'.code) {
                    while (ch in '0'.code..'9'.code || ch == '.'.code) nextChar()
                    // Check for scientific notation (e.g. 1e6, 2.5E-3)
                    if (ch == 'e'.code || ch == 'E'.code) {
                        val mark = pos
                        nextChar()
                        if (ch == '+'.code || ch == '-'.code) nextChar()
                        val expDigitsStart = pos
                        while (ch in '0'.code..'9'.code) nextChar()
                        if (pos == expDigitsStart) {
                            // Incomplete exponent part (e.g. "1e"), backtrack to before 'e'
                            pos = mark - 1
                            nextChar()
                        }
                    }
                    val numStr = str.substring(startPos, pos)
                    x = numStr.toDoubleOrNull() ?: throw IllegalArgumentException("Invalid number: $numStr")
                    if (abs(x) >= EXACT_DOUBLE_LIMIT && x.isFinite() && BigDecimal(x).compareTo(BigDecimal(numStr)) != 0) {
                        inexactNumber = true
                    }
                } else if (ch in 'a'.code..'z'.code || ch in 'A'.code..'Z'.code) {
                    while (ch in 'a'.code..'z'.code || ch in 'A'.code..'Z'.code || ch in '0'.code..'9'.code) nextChar()
                    val func = str.substring(startPos, pos).lowercase(Locale.ROOT)

                    x = when (func) {
                        "pi" -> Math.PI
                        "e" -> Math.E
                        "phi" -> 1.618033988749895
                        "tau" -> Math.PI * 2.0
                        else -> {
                            // Function call with argument in parentheses: func(arg)
                            if (!eat('('.code)) throw IllegalArgumentException("Expected ( after function $func")
                            val arg = parseExpression()
                            if (!eat(')'.code)) throw IllegalArgumentException("Missing closing parenthesis after $func argument")

                            when (func) {
                                "sqrt" -> sqrt(arg)
                                "cbrt" -> cbrt(arg)
                                // pi isn't exact in binary, so sin(pi) comes out as 1.2e-16: a zero.
                                "sin" -> nearZeroIsZero(sin(arg), arg)
                                "cos" -> nearZeroIsZero(cos(arg), arg)
                                // tan(pi/2) is undefined, not the 1.6e16 that cos(pi/2)'s rounding gives.
                                "tan" -> if (nearZeroIsZero(cos(arg), arg) == 0.0) throw ArithmeticException("tan is undefined here")
                                    else nearZeroIsZero(tan(arg), arg)
                                "asin" -> asin(arg)
                                "acos" -> acos(arg)
                                "atan" -> atan(arg)
                                "sinh" -> sinh(arg)
                                "cosh" -> cosh(arg)
                                "tanh" -> tanh(arg)
                                "ln" -> ln(arg)
                                "log", "log10" -> log10(arg)
                                "log2" -> ln(arg) / ln(2.0)
                                "abs" -> abs(arg)
                                // Half away from zero like spreadsheets; kotlin.math.round is half-to-even (2.5 -> 2).
                                "round" -> withoutRounding(arg).let { sign(it) * floor(abs(it) + 0.5) }
                                "floor" -> floor(withoutRounding(arg))
                                "ceil" -> ceil(withoutRounding(arg))
                                "rad" -> Math.toRadians(arg)
                                "deg" -> Math.toDegrees(arg)
                                else -> throw IllegalArgumentException("Unknown function: $func")
                            }
                        }
                    }
                } else {
                    throw IllegalArgumentException("Unexpected char: " + ch.toChar())
                }

                // Factorial operator has higher binding precedence than exponentiation: e.g. 3!^2 = 6^2 = 36
                while (eat('!'.code)) {
                    val n = x.toLong()
                    if (x < 0 || x != n.toDouble() || n > 20) throw IllegalArgumentException("Factorial out of range")
                    var fact = 1L
                    for (i in 2..n) fact *= i
                    x = fact.toDouble()
                }

                // A percentage: "50%" is 0.5.
                var percent = false
                if (isPercentSign()) {
                    nextChar()
                    x /= 100.0
                    percent = true
                }

                // Exponentiation
                if (eat('^'.code)) {
                    x = power(x, parseFactor())
                    percent = false
                }

                factorIsPercent = percent
                return sign * x
            } finally {
                depth--
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // BITWISE & BASE CONVERSION EVALUATOR
    // ---------------------------------------------------------------------------------------------

    private fun evaluateBaseConversion(query: String): MathEvaluationResult.Bitwise? {
        if (!query.contains("to", ignoreCase = true) && !query.contains("in", ignoreCase = true)) return null
        val match = REGEX_BASE_CONVERSION.find(query.trim()) ?: return null

        val rawNum = match.groupValues[1]
        // "binary", "hexadecimal": the full words name the same bases as "bin" and "hex".
        val targetBase = match.groupValues[2].lowercase(Locale.ROOT).take(3)

        val parsedVal = parseAnyRadix(rawNum)
            ?: rawNum.takeIf { REGEX_BARE_HEX.matches(it) }?.let { java.lang.Long.parseUnsignedLong(it, 16) }
            ?: return null

        val formattedHex = "0x" + java.lang.Long.toHexString(parsedVal).uppercase()
        val formattedBin = "0b" + java.lang.Long.toBinaryString(parsedVal)

        val targetResult = when (targetBase) {
            "hex" -> formattedHex
            "bin" -> formattedBin
            "oct" -> "0o" + java.lang.Long.toOctalString(parsedVal)
            "dec" -> java.lang.Long.toUnsignedString(parsedVal)
            else -> return null
        }

        return MathEvaluationResult.Bitwise(
            expression = "$rawNum to $targetBase = $targetResult",
            decimalValue = parsedVal,
            hexValue = formattedHex,
            binaryValue = formattedBin
        )
    }

    private fun evaluateBitwise(query: String): MathEvaluationResult.Bitwise? {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return null
        val startsNot = trimmed[0] == '~' ||
            (trimmed.length > 3 && trimmed.startsWith("not", ignoreCase = true))
        if (startsNot) {
            val notMatch = REGEX_BITWISE_NOT.find(trimmed)
            if (notMatch != null) {
                val operand = parseAnyRadix(notMatch.groupValues[1]) ?: return null
                val resultVal = operand.inv()
                val formattedHex = "0x" + java.lang.Long.toHexString(resultVal).uppercase()
                val formattedBin = "0b" + java.lang.Long.toBinaryString(resultVal)
                return MathEvaluationResult.Bitwise(
                    expression = "$query = $resultVal",
                    decimalValue = resultVal,
                    hexValue = formattedHex,
                    binaryValue = formattedBin
                )
            }
        }
        if (' ' !in trimmed && '\t' !in trimmed) return null

        val match = REGEX_BITWISE.find(trimmed) ?: return null

        val op = match.groupValues[2].uppercase(Locale.ROOT)
        // "10 or 12" and "1 and 2" are words, not bit operations; the words count only beside a 0x, 0b or 0o number.
        if ((op == "AND" || op == "OR") && !hasRadixPrefix(match.groupValues[1]) && !hasRadixPrefix(match.groupValues[3])) return null
        val left = parseAnyRadix(match.groupValues[1]) ?: return null
        val right = parseAnyRadix(match.groupValues[3]) ?: return null

        val resultVal = when (op) {
            "AND", "&" -> left and right
            "OR", "|" -> left or right
            "XOR", "^" -> left xor right
            // Kotlin masks shift distances to 6 bits ("1 << 64" would give 1); out-of-range shifts aren't answered.
            "SHL", "<<" -> if (right in 0..63) left shl right.toInt() else return null
            "SHR", ">>" -> if (right in 0..63) left shr right.toInt() else return null
            "USHR", ">>>" -> if (right in 0..63) left ushr right.toInt() else return null
            else -> return null
        }

        val displayVal = if (resultVal >= 0) "$resultVal" else "${java.lang.Long.toUnsignedString(resultVal)} (signed: $resultVal)"
        return MathEvaluationResult.Bitwise(
            expression = "$query = $displayVal",
            decimalValue = resultVal,
            hexValue = "0x" + java.lang.Long.toHexString(resultVal).uppercase(),
            binaryValue = "0b" + java.lang.Long.toBinaryString(resultVal)
        )
    }

    private fun hasRadixPrefix(str: String): Boolean =
        str.length > 2 && str[0] == '0' && str[1].lowercaseChar() in "xbo"

    private fun parseAnyRadix(str: String): Long? {
        val trimmed = str.trim()
        return try {
            when {
                trimmed.startsWith("0x", ignoreCase = true) -> java.lang.Long.parseUnsignedLong(trimmed.substring(2), 16)
                trimmed.startsWith("0b", ignoreCase = true) -> java.lang.Long.parseUnsignedLong(trimmed.substring(2), 2)
                trimmed.startsWith("0o", ignoreCase = true) -> java.lang.Long.parseUnsignedLong(trimmed.substring(2), 8)
                else -> java.lang.Long.parseUnsignedLong(trimmed, 10)
            }
        } catch (e: Exception) {
            try {
                trimmed.toLong(10)
            } catch (_: Exception) {
                null
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // EXTENDED UNIT & CURRENCY CONVERTER
    // ---------------------------------------------------------------------------------------------

    private val lengthUnits get() = UnitTables.lengthUnits
    private val massUnitsMetricTon get() = UnitTables.massUnitsMetricTon
    private val volumeUnits get() = UnitTables.volumeUnits
    private val imperialVolumeCountries get() = UnitTables.imperialVolumeCountries
    private val volumeUnitsImperial get() = UnitTables.volumeUnitsImperial
    private val volumeSystemUnits get() = UnitTables.volumeSystemUnits
    private val ounceUnits get() = UnitTables.ounceUnits
    private val UNIT_TABLES_US get() = UnitTables.UNIT_TABLES_US
    private val UNIT_TABLES_IMPERIAL get() = UnitTables.UNIT_TABLES_IMPERIAL
    private val UNIT_TABLES_METRIC get() = UnitTables.UNIT_TABLES_METRIC

    /** Deferred holder for unit & currency conversion tables and regexes so non-conversion searches never build them. */
    private object UnitTables {
        val REGEX_UNIT_CONVERSION = Regex(
            "^([-+]?[0-9.,]+(?:[eE][-+]?[0-9]+)?)\\s*([a-zA-Z/_°][a-zA-Z0-9/_°]*)\\s*(?:to|in)\\s*([a-zA-Z/_°][a-zA-Z0-9/_°]*)$",
            RegexOption.IGNORE_CASE
        )
        val REGEX_CURRENCY_THOUSANDS = Regex("^([0-9.,]+)\\s*([km])\\s+([a-z]+)\\s+(?:to|in)\\s+([a-z]+)$", RegexOption.IGNORE_CASE)
        val REGEX_FEET_AND_INCHES = Regex(
            "^(\\d{1,12})\\s*(?:ft|feet|foot|')\\s*(\\d{1,12}(?:[.,]\\d{1,12})?)(?:\\s*(?:in|inch|inches|\"|''))?\\s+(?:to|in)\\s+([a-z_]+)$",
            RegexOption.IGNORE_CASE
        )
        val REGEX_FLUID_OUNCE = Regex("\\b(?:fl\\.?\\s*oz|fluid\\s+ounces?)\\b", RegexOption.IGNORE_CASE)
        val REGEX_NAUTICAL_MILE = Regex("\\bnautical\\s+miles?\\b", RegexOption.IGNORE_CASE)
        val REGEX_SQUARE_OR_CUBIC_UNIT = Regex(
            "\\b(sq|square|cu|cubic)\\.?\\s+(kilomet(?:er|re)s?|km|miles?|mi|feet|foot|ft|yards?|yd|inch(?:es)?|in|" +
                "centimet(?:er|re)s?|cm|met(?:er|re)s?|m)\\b",
            RegexOption.IGNORE_CASE
        )
        val REGEX_VOLUME_SYSTEM = Regex(
            "(?<![a-zA-Z])(us|u\\.s\\.|american|imperial|imp|uk|british)\\s+(gallons?|gal|quarts?|qt|pints?|pt|fl_oz)\\b",
            RegexOption.IGNORE_CASE
        )
        val REGEX_METRIC_TON = Regex("\\bmetric\\s+tons?\\b", RegexOption.IGNORE_CASE)
        val REGEX_SHORT_OR_LONG_TON = Regex("\\b(short|long)\\s+tons?\\b", RegexOption.IGNORE_CASE)
        val REGEX_BARE_CURRENCY_CONVERSION = Regex("^([a-zA-Z]+)\\s+(?:to|in)\\s+([a-zA-Z_]+)$")
        val KITCHEN_MEASURES = mapOf(
            "cup" to "cup", "cups" to "cup", "tbsp" to "tbsp", "tablespoon" to "tablespoon", "tablespoons" to "tablespoon",
            "tsp" to "tsp", "teaspoon" to "teaspoon", "teaspoons" to "teaspoon"
        )
        val REGEX_DEGREES_SCALE = Regex(
            "(?:\\bdeg(?:ree)?s?\\.?|°)\\s*(?=(?:f|c|k|fahrenheit|celsius|kelvin)\\b)",
            RegexOption.IGNORE_CASE
        )
        val REGEX_CURRENCY_PREFIX = Regex("([$€£¥₹])\\s*([0-9.,]+(?:[kKmM](?!\\p{L}))?)")

        val lengthUnits = mapOf(
            "m" to 1.0, "meter" to 1.0, "meters" to 1.0, "metre" to 1.0, "metres" to 1.0,
            "km" to 1000.0, "kms" to 1000.0, "kilometer" to 1000.0, "kilometers" to 1000.0, "kilometre" to 1000.0, "kilometres" to 1000.0,
            "cm" to 0.01, "cms" to 0.01, "centimeter" to 0.01, "centimeters" to 0.01, "centimetre" to 0.01, "centimetres" to 0.01,
            "mm" to 0.001, "mms" to 0.001, "millimeter" to 0.001, "millimeters" to 0.001, "millimetre" to 0.001, "millimetres" to 0.001,
            "um" to 1e-6, "nm" to 1e-9,
            "mi" to 1609.344, "mile" to 1609.344, "miles" to 1609.344,
            "yd" to 0.9144, "yard" to 0.9144, "yards" to 0.9144,
            "ft" to 0.3048, "foot" to 0.3048, "feet" to 0.3048,
            "in" to 0.0254, "inch" to 0.0254, "inches" to 0.0254,
            "nmi" to 1852.0, "nauticalmile" to 1852.0
        )

        val massUnits = mapOf(
            "kg" to 1.0, "kgs" to 1.0, "kilogram" to 1.0, "kilograms" to 1.0,
            "g" to 0.001, "gms" to 0.001, "gram" to 0.001, "grams" to 0.001,
            "mg" to 1e-6, "milligram" to 1e-6, "milligrams" to 1e-6,
            "lb" to 0.45359237, "lbs" to 0.45359237, "pound" to 0.45359237, "pounds" to 0.45359237,
            "oz" to 0.028349523125, "ounce" to 0.028349523125, "ounces" to 0.028349523125,
            "tonne" to 1000.0, "tonnes" to 1000.0, "t" to 1000.0,
            "short_ton" to 907.18474, "long_ton" to 1016.0469088,
            "st" to 6.35029318, "stone" to 6.35029318, "stones" to 6.35029318
        )

        val massUnitsMetricTon = massUnits + mapOf("ton" to 1000.0, "tons" to 1000.0)
        val massUnitsShortTon = massUnits + mapOf("ton" to 907.18474, "tons" to 907.18474)

        val speedUnits = mapOf(
            "m/s" to 1.0, "mps" to 1.0,
            "km/h" to 1000.0 / 3600.0, "kmh" to 1000.0 / 3600.0, "kph" to 1000.0 / 3600.0,
            "mph" to 0.44704, "mi/h" to 0.44704,
            "knot" to 1852.0 / 3600.0, "knots" to 1852.0 / 3600.0,
            "ft/s" to 0.3048, "fps" to 0.3048
        )

        val digitalUnits = mapOf(
            "b" to 1.0 / 8.0, "bit" to 1.0 / 8.0, "bits" to 1.0 / 8.0,
            "byte" to 1.0, "bytes" to 1.0,
            "kb" to 1000.0, "kilobyte" to 1000.0, "kilobytes" to 1000.0,
            "mb" to 1e6, "megabyte" to 1e6, "megabytes" to 1e6,
            "gb" to 1e9, "gigabyte" to 1e9, "gigabytes" to 1e9,
            "tb" to 1e12, "terabyte" to 1e12, "terabytes" to 1e12,
            "kib" to 1024.0, "mib" to 1048576.0, "gib" to 1073741824.0, "tib" to 1099511627776.0,
            "kbit" to 125.0, "kilobit" to 125.0, "kilobits" to 125.0,
            "mbit" to 1.25e5, "megabit" to 1.25e5, "megabits" to 1.25e5,
            "gbit" to 1.25e8, "gigabit" to 1.25e8, "gigabits" to 1.25e8,
            "tbit" to 1.25e11, "terabit" to 1.25e11, "terabits" to 1.25e11
        )

        private const val US_GALLON = 3.785411784
        val volumeUnits = mapOf(
            "l" to 1.0, "liter" to 1.0, "liters" to 1.0, "litre" to 1.0, "litres" to 1.0,
            "ml" to 0.001, "milliliter" to 0.001, "milliliters" to 0.001, "millilitre" to 0.001, "millilitres" to 0.001,
            "gal" to US_GALLON, "gallon" to US_GALLON, "gallons" to US_GALLON,
            "qt" to US_GALLON / 4, "quart" to US_GALLON / 4, "quarts" to US_GALLON / 4,
            "pt" to US_GALLON / 8, "pint" to US_GALLON / 8, "pints" to US_GALLON / 8,
            "cup" to US_GALLON / 16, "cups" to US_GALLON / 16,
            "fl_oz" to US_GALLON / 128, "floz" to US_GALLON / 128,
            "tbsp" to US_GALLON / 256, "tablespoon" to US_GALLON / 256, "tablespoons" to US_GALLON / 256,
            "tsp" to US_GALLON / 768, "teaspoon" to US_GALLON / 768, "teaspoons" to US_GALLON / 768,
            "m3" to 1000.0, "cu_m" to 1000.0, "cm3" to 0.001, "cu_cm" to 0.001, "cc" to 0.001,
            "ft3" to 28.316846592, "cu_ft" to 28.316846592, "in3" to 0.016387064, "cu_in" to 0.016387064,
            "yd3" to 764.554857984, "cu_yd" to 764.554857984,
            "us_gal" to US_GALLON, "us_qt" to US_GALLON / 4, "us_pt" to US_GALLON / 8, "us_fl_oz" to US_GALLON / 128,
            "imp_gal" to 4.54609, "imp_qt" to 1.1365225, "imp_pt" to 0.56826125, "imp_fl_oz" to 0.0284130625
        )

        val imperialVolumeCountries = setOf("GB", "IE")
        val volumeUnitsImperial = volumeUnits + listOf("gal", "gallon", "gallons").associateWith { 4.54609 } +
            listOf("qt", "quart", "quarts").associateWith { 1.1365225 } + listOf("pt", "pint", "pints").associateWith { 0.56826125 } +
            listOf("fl_oz", "floz").associateWith { 0.0284130625 }

        val volumeSystemUnits = mapOf(
            "gallon" to "gal", "gallons" to "gal", "gal" to "gal", "quart" to "qt", "quarts" to "qt", "qt" to "qt",
            "pint" to "pt", "pints" to "pt", "pt" to "pt", "fl_oz" to "fl_oz"
        )

        val ounceUnits = setOf("oz", "ounce", "ounces")

        val pressureUnits = mapOf(
            "pa" to 1.0, "pascal" to 1.0, "pascals" to 1.0,
            "hpa" to 100.0, "kpa" to 1000.0, "mpa" to 1e6,
            "bar" to 1e5, "bars" to 1e5, "mbar" to 100.0,
            "psi" to 6894.757293168,
            "atm" to 101325.0,
            "mmhg" to 133.322387415, "inhg" to 133.322387415 * 25.4
        )

        val energyUnits = mapOf(
            "j" to 1.0, "joule" to 1.0, "joules" to 1.0,
            "kj" to 1000.0, "kilojoule" to 1000.0, "kilojoules" to 1000.0,
            "cal" to 4.184, "calorie" to 4.184, "calories" to 4.184,
            "kcal" to 4184.0, "kilocalorie" to 4184.0, "kilocalories" to 4184.0,
            "wh" to 3600.0, "kwh" to 3.6e6,
            "btu" to 1055.05585262
        )

        val areaUnits = mapOf(
            "m2" to 1.0, "sqm" to 1.0, "sq_m" to 1.0,
            "km2" to 1e6, "sqkm" to 1e6, "sq_km" to 1e6,
            "ft2" to 0.09290304, "sqft" to 0.09290304, "sq_ft" to 0.09290304,
            "mi2" to 2589988.110336, "sqmi" to 2589988.110336, "sq_mi" to 2589988.110336,
            "yd2" to 0.83612736, "sq_yd" to 0.83612736, "in2" to 0.00064516, "sq_in" to 0.00064516,
            "cm2" to 1e-4, "sq_cm" to 1e-4,
            "acre" to 4046.8564224, "acres" to 4046.8564224,
            "ha" to 10000.0, "hectare" to 10000.0, "hectares" to 10000.0
        )

        val timeUnits = mapOf(
            "ms" to 0.001, "millisecond" to 0.001, "milliseconds" to 0.001,
            "s" to 1.0, "sec" to 1.0, "secs" to 1.0, "second" to 1.0, "seconds" to 1.0,
            "min" to 60.0, "mins" to 60.0, "minute" to 60.0, "minutes" to 60.0,
            "hr" to 3600.0, "hrs" to 3600.0, "h" to 3600.0, "hour" to 3600.0, "hours" to 3600.0,
            "d" to 86400.0, "day" to 86400.0, "days" to 86400.0,
            "wk" to 604800.0, "wks" to 604800.0, "week" to 604800.0, "weeks" to 604800.0,
            "mo" to 2628000.0, "month" to 2628000.0, "months" to 2628000.0,
            "yr" to 31536000.0, "yrs" to 31536000.0, "year" to 31536000.0, "years" to 31536000.0
        )

        val UNIT_TABLES_US = listOf(
            lengthUnits, massUnitsShortTon, speedUnits, digitalUnits, volumeUnits, areaUnits, timeUnits, pressureUnits, energyUnits
        )
        val UNIT_TABLES_IMPERIAL = listOf(
            lengthUnits, massUnitsMetricTon, speedUnits, digitalUnits, volumeUnitsImperial, areaUnits, timeUnits, pressureUnits, energyUnits
        )
        val UNIT_TABLES_METRIC = listOf(
            lengthUnits, massUnitsMetricTon, speedUnits, digitalUnits, volumeUnits, areaUnits, timeUnits, pressureUnits, energyUnits
        )

        val DOLLAR_WORDS = setOf("dollar", "dollars", "buck", "bucks")
        val SHARED_NAME_COUNTRIES: Map<String, Map<String, String>> = buildMap {
            fun shared(words: List<String>, vararg countries: Pair<String, String>) = words.forEach { put(it, countries.toMap()) }
            shared(
                listOf("peso", "pesos"), "PH" to "php", "CO" to "cop", "AR" to "ars", "CL" to "clp", "UY" to "uyu",
                "DO" to "dop", "CU" to "cup"
            )
            shared(listOf("krone", "kroner"), "DK" to "dkk", "GL" to "dkk", "FO" to "dkk")
            shared(listOf("krona", "kronor"), "IS" to "isk")
            shared(listOf("rupee", "rupees"), "PK" to "pkr", "LK" to "lkr", "NP" to "npr", "MU" to "mur", "SC" to "scr")
            shared(listOf("dirham", "dirhams"), "MA" to "mad")
            shared(listOf("riyal", "riyals"), "QA" to "qar", "OM" to "omr", "YE" to "yer")
            shared(listOf("pound", "pounds"), "EG" to "egp", "LB" to "lbp", "SY" to "syp", "SD" to "sdg", "SS" to "ssp")
            shared(listOf("lira", "liras"), "LB" to "lbp", "SY" to "syp")
            shared(
                listOf("franc", "francs"),
                *listOf("BJ", "BF", "CI", "GW", "ML", "NE", "SN", "TG").map { it to "xof" }.toTypedArray(),
                *listOf("CM", "CF", "TD", "CG", "GQ", "GA").map { it to "xaf" }.toTypedArray(),
                "RW" to "rwf", "BI" to "bif", "DJ" to "djf", "GN" to "gnf", "KM" to "kmf", "CD" to "cdf"
            )
        }
        val REGIONAL_NAMES = DOLLAR_WORDS + DOLLAR_SIGN + YEN_SIGN + SHARED_NAME_COUNTRIES.keys
        val DOLLAR_SIGN_COUNTRIES = mapOf(
            "US" to "usd", "CA" to "cad", "AU" to "aud", "NZ" to "nzd", "SG" to "sgd", "HK" to "hkd", "MX" to "mxn"
        )
        val CURRENCY_NAMES: Map<String, String> = buildMap {
            fun names(code: String, vararg words: String) = words.forEach { put(it, code) }
            names("usd", "dollar", "dollars", "buck", "bucks")
            names("eur", "euro", "euros")
            names("gbp", "pound", "pounds", "quid", "sterling")
            names("jpy", "yen")
            names("cny", "yuan", "renminbi", "rmb")
            names("inr", "rupee", "rupees")
            names("krw", "won")
            names("mxn", "peso", "pesos")
            names("brl", "real", "reais")
            names("chf", "franc", "francs")
            names("rub", "ruble", "rubles", "rouble", "roubles")
            names("try", "lira", "liras")
            names("thb", "baht")
            names("pln", "zloty", "zlotys")
            names("ils", "shekel", "shekels")
            names("zar", "rand")
            names("aed", "dirham", "dirhams")
            names("sar", "riyal", "riyals")
            names("sek", "krona", "kronor")
            names("nok", "krone", "kroner")
            names("huf", "forint", "forints")
            names("czk", "koruna")
            names("myr", "ringgit")
            names("idr", "rupiah")
        }
        val CURRENCY_PHRASES: Map<String, String> = mapOf(
            "us dollar" to "usd", "american dollar" to "usd", "canadian dollar" to "cad", "australian dollar" to "aud",
            "new zealand dollar" to "nzd", "singapore dollar" to "sgd", "hong kong dollar" to "hkd",
            "mexican peso" to "mxn", "swiss franc" to "chf", "british pound" to "gbp", "pound sterling" to "gbp",
            "pounds sterling" to "gbp", "indian rupee" to "inr", "japanese yen" to "jpy", "chinese yuan" to "cny",
            "south african rand" to "zar", "brazilian real" to "brl", "brazilian reais" to "brl",
            "swedish krona" to "sek", "swedish kronor" to "sek", "norwegian krone" to "nok", "norwegian kroner" to "nok",
            "danish krone" to "dkk", "danish kroner" to "dkk", "turkish lira" to "try", "russian ruble" to "rub",
            "polish zloty" to "pln", "south korean won" to "krw", "korean won" to "krw"
        )
        val CURRENCY_PHRASE_WORDS = setOf(
            "dollar", "dollars", "peso", "pesos", "franc", "francs", "pound", "pounds", "sterling",
            "rupee", "rupees", "yen", "yuan", "rand", "real", "reals", "reais",
            "krona", "kronas", "kronor", "krone", "krones", "kroner", "lira", "liras",
            "ruble", "rubles", "zloty", "zlotys", "won", "wons"
        )
        val REGEX_CURRENCY_PHRASE = Regex(
            "(?<![a-zA-Z])(?:" + CURRENCY_PHRASES.keys.sortedByDescending { it.length }.joinToString("|") { it.replace(" ", "\\s+") } + ")s?\\b",
            RegexOption.IGNORE_CASE
        )
    }

    /** Fast ASCII word scan so unit conversions like "100 km to miles" skip the 28-branch [REGEX_CURRENCY_PHRASE]. */
    private fun mayContainCurrencyPhrase(text: String): Boolean {
        var start = -1
        for (i in 0..text.length) {
            val isLetter = i < text.length && (text[i] in 'a'..'z' || text[i] in 'A'..'Z')
            if (isLetter) {
                if (start < 0) start = i
            } else if (start >= 0) {
                val len = i - start
                if (len in 3..8 && text.substring(start, i).lowercase(Locale.ROOT) in UnitTables.CURRENCY_PHRASE_WORDS) {
                    return true
                }
                start = -1
            }
        }
        return false
    }

    /** How the tables' system-named measures are shown: "us_gal" is "US gal". */
    private fun unitLabel(unit: String): String = when {
        unit.startsWith("us_") -> "US " + unit.removePrefix("us_").replace('_', ' ')
        unit.startsWith("imp_") -> "imp " + unit.removePrefix("imp_").replace('_', ' ')
        // Joined names read as written: "fl oz", "sq ft".
        else -> unit.replace('_', ' ')
    }

    /** The short names of the lengths [REGEX_SQUARE_OR_CUBIC_UNIT] reads, for "sq_ft" and "cu_m". */
    private fun shortLength(name: String): String = when {
        name.startsWith("kilomet") -> "km"
        name.startsWith("mile") -> "mi"
        name == "feet" || name == "foot" -> "ft"
        name.startsWith("yard") -> "yd"
        name.startsWith("inch") -> "in"
        name.startsWith("centimet") -> "cm"
        name.startsWith("met") -> "m"
        else -> name
    }

    /** The unit tables for [locale]: what a plain "ton" and a plain "gallon" are depends on the country. */
    private fun unitTables(locale: Locale): List<Map<String, Double>> = when (locale.country) {
        "US" -> UNIT_TABLES_US
        in imperialVolumeCountries -> UNIT_TABLES_IMPERIAL
        else -> UNIT_TABLES_METRIC
    }

    /**
     * Lower-cases a unit, keeping the case distinctions that matter for data sizes: "B" is a byte, and an
     * upper-case prefix with a lower-case b ("Mb", "Gb") is bits, while "MB" and the casual "mb" are bytes.
     */
    private fun canonicalUnit(raw: String): String = when {
        raw == "B" -> "byte"
        raw.length == 2 && raw[1] == 'b' && raw[0].isUpperCase() && raw[0].lowercaseChar() in "kmgt" ->
            "${raw[0].lowercaseChar()}bit"
        else -> raw.lowercase(Locale.ROOT).replace("°", "")
    }

    private fun evaluateUnitConversion(query: String, currencyRates: () -> CurrencyRates): MathEvaluationResult.UnitConversion? {
        if ('(' in query || ')' in query) return null
        if (!query.contains("to", ignoreCase = true) && !query.contains("in", ignoreCase = true)) return null
        val hasCurrencySymbol = query.any { it in CURRENCY_SYMBOL_CHARS }
        // Shift prefix currency symbols (e.g. "$100 to eur" -> "100 $ to eur")
        var normalized = query.trim()
        if (hasCurrencySymbol) {
            normalized = normalized.replace(REGEX_CURRENCY_PREFIX, "$2 $1")
            // "$" and "¥" are read the phone's region's way when the conversion is worked out ([regionalCurrency]).
            if ('$' in normalized) normalized = normalized.replace("$", " $DOLLAR_SIGN ")
            if ('€' in normalized) normalized = normalized.replace("€", " eur ")
            if ('£' in normalized) normalized = normalized.replace("£", " gbp ")
            if ('¥' in normalized) normalized = normalized.replace("¥", " $YEN_SIGN ")
            if ('₹' in normalized) normalized = normalized.replace("₹", " inr ")
        }
        normalized = normalized.replace(REGEX_WHITESPACE, " ")
        if ('²' in normalized) normalized = normalized.replace('²', '2')
        if ('°' in normalized || normalized.contains("deg", ignoreCase = true)) {
            normalized = normalized.replace(REGEX_DEGREES_SCALE, "")
        }
        if ('³' in normalized) normalized = normalized.replace('³', '3')
        if (' ' in normalized) {
            if (mayContainCurrencyPhrase(normalized)) {
                normalized = normalized.replace(REGEX_CURRENCY_PHRASE) { phrase ->
                    val name = phrase.value.lowercase(Locale.ROOT).replace(REGEX_WHITESPACE, " ")
                    CURRENCY_PHRASES[name] ?: CURRENCY_PHRASES[name.removeSuffix("s")] ?: phrase.value
                }
            }
            if (normalized.contains("fl", ignoreCase = true) || normalized.contains("fluid", ignoreCase = true)) {
                normalized = normalized.replace(REGEX_FLUID_OUNCE, "fl_oz")
            }
            if (normalized.contains("nautical", ignoreCase = true)) {
                normalized = normalized.replace(REGEX_NAUTICAL_MILE, "nmi")
            }
            if (normalized.contains("sq", ignoreCase = true) || normalized.contains("cu", ignoreCase = true)) {
                normalized = normalized.replace(REGEX_SQUARE_OR_CUBIC_UNIT) { unit ->
                    val prefix = if (unit.groupValues[1].lowercase(Locale.ROOT).startsWith("s")) "sq_" else "cu_"
                    prefix + shortLength(unit.groupValues[2].lowercase(Locale.ROOT))
                }
            }
            if (normalized.contains("us", ignoreCase = true) || normalized.contains("u.s.", ignoreCase = true) ||
                normalized.contains("american", ignoreCase = true) || normalized.contains("imp", ignoreCase = true) ||
                normalized.contains("uk", ignoreCase = true) || normalized.contains("british", ignoreCase = true)
            ) {
                normalized = normalized.replace(REGEX_VOLUME_SYSTEM) { unit ->
                    val system = unit.groupValues[1].lowercase(Locale.ROOT)
                    val prefix = if (system == "us" || system == "u.s." || system == "american") "us_" else "imp_"
                    // Ignoring case, "gallonſ" (a long s) matches too but is no name in the table: left as typed.
                    volumeSystemUnits[unit.groupValues[2].lowercase(Locale.ROOT)]?.let { prefix + it } ?: unit.value
                }
            }
            if (normalized.contains("ton", ignoreCase = true)) {
                normalized = normalized
                    .replace(REGEX_METRIC_TON, "tonne")
                    .replace(REGEX_SHORT_OR_LONG_TON, "$1_ton")
            }
        }
        val normalizedQuery = normalized.trim()
        val hasDigit = normalizedQuery.any(Char::isDigit)
        if (!hasDigit) {
            return REGEX_BARE_CURRENCY_CONVERSION.find(normalizedQuery)?.let { bare ->
                val (from, to) = bare.destructured
                KITCHEN_MEASURES[from.lowercase(Locale.ROOT)]?.let { measure ->
                    return evaluateUnitConversion("1 $measure to $to", currencyRates)
                }
                convertCurrency(1.0, from.lowercase(Locale.ROOT), to.lowercase(Locale.ROOT), currencyRates)
            }
        }

        // "2.5k usd to eur": thousands ("k") or millions ("m") of a currency. "5m to ft" is still metres.
        REGEX_CURRENCY_THOUSANDS.matchEntire(normalizedQuery)?.let { amount ->
            val value = localNumbers(amount.groupValues[1]).toDoubleOrNull() ?: return null
            val times = if (amount.groupValues[2].equals("k", ignoreCase = true)) 1e3 else 1e6
            val from = amount.groupValues[3].lowercase(Locale.ROOT)
            convertCurrency(value * times, from, amount.groupValues[4].lowercase(Locale.ROOT), currencyRates)?.let { return it }
        }
        // "5 ft 10 in to cm": a height in feet and inches, converted directly via lengthUnits.
        REGEX_FEET_AND_INCHES.matchEntire(normalizedQuery)?.let { height ->
            val feet = height.groupValues[1].toDoubleOrNull() ?: return null
            val inches = localNumbers(height.groupValues[2]).toDoubleOrNull() ?: return null
            val totalInches = feet * 12.0 + inches
            if (!totalInches.isFinite()) return null
            val toUnit = canonicalUnit(height.groupValues[3])
            val toFactor = lengthUnits[toUnit] ?: return null
            val result = totalInches * lengthUnits.getValue("in") / toFactor
            if (!result.isFinite()) return null
            val toLabel = unitLabel(toUnit)
            return MathEvaluationResult.UnitConversion(
                fromValue = totalInches,
                fromUnit = "in",
                toValue = result,
                toUnit = toLabel,
                formatted = "${formatNumber(feet)} ft ${formatNumber(inches)} in = ${formatConverted(result)} $toLabel"
            )
        }

        val match = REGEX_UNIT_CONVERSION.find(normalizedQuery)
            ?: return REGEX_BARE_CURRENCY_CONVERSION.find(normalizedQuery)?.let { bare ->
                val (from, to) = bare.destructured
                KITCHEN_MEASURES[from.lowercase(Locale.ROOT)]?.let { measure ->
                    return evaluateUnitConversion("1 $measure to $to", currencyRates)
                }
                convertCurrency(1.0, from.lowercase(Locale.ROOT), to.lowercase(Locale.ROOT), currencyRates)
            }

        val value = localNumbers(match.groupValues[1]).toDoubleOrNull() ?: return null
        if (!value.isFinite()) return null
        val fromRaw = match.groupValues[2]
        val toRaw = match.groupValues[3]
        var fromUnit = canonicalUnit(fromRaw)
        var toUnit = canonicalUnit(toRaw)
        if (fromUnit in ounceUnits && toUnit in volumeUnits) fromUnit = "fl_oz"
        if (toUnit in ounceUnits && fromUnit in volumeUnits) toUnit = "fl_oz"

        // 1. Temperature Check
        if (isTemperature(fromUnit) && isTemperature(toUnit)) {
            val converted = convertTemperature(value, fromUnit, toUnit)
            if (!converted.isFinite()) return null
            // Written with the scales' symbols however they were typed: "72°F = 22.2222°C", not the words in capitals.
            val fromLabel = temperatureLabel(fromUnit)
            val toLabel = temperatureLabel(toUnit)
            return MathEvaluationResult.UnitConversion(
                fromValue = value,
                fromUnit = fromLabel,
                toValue = converted,
                toUnit = toLabel,
                formatted = "${formatNumber(value)}${temperatureGap(toLabel = fromLabel)}$fromLabel = " +
                    "${formatConverted(converted)}${temperatureGap(toLabel = toLabel)}$toLabel"
            )
        }

        // 2. Standard Unit Tables
        for (table in unitTables(Locale.getDefault())) {
            if (table.containsKey(fromUnit) && table.containsKey(toUnit)) {
                val base = value * table[fromUnit]!!
                val result = base / table[toUnit]!!
                if (!result.isFinite()) return null
                val fromLabel = unitLabel(fromUnit)
                val toLabel = unitLabel(toUnit)
                return MathEvaluationResult.UnitConversion(
                    fromValue = value,
                    fromUnit = fromLabel,
                    toValue = result,
                    toUnit = toLabel,
                    formatted = "${formatNumber(value)} $fromLabel = ${formatConverted(result)} $toLabel"
                )
            }
        }

        // 3. Currency Table
        return convertCurrency(value, fromUnit, toUnit, currencyRates)
    }

    /**
     * A currency conversion, with the live rates when they list both currencies, else the built-in ones. Either may be
     * a code ("eur") or a name ("euros", "dollar", "yen"). A currency into itself ("100 usd to usd") is no conversion.
     */
    private fun convertCurrency(
        value: Double,
        fromName: String,
        toName: String,
        currencyRates: () -> CurrencyRates
    ): MathEvaluationResult.UnitConversion? {
        val fromNamed = namedCurrency(fromName)
        val toNamed = namedCurrency(toName)
        val fromUnit = fromNamed ?: regionalCurrency(fromName, toNamed) ?: return null
        val toUnit = toNamed ?: regionalCurrency(toName, fromUnit) ?: return null
        if (fromUnit == toUnit) return null
        val live = currencyRates()
        val rates = if (fromUnit in live.perBase && toUnit in live.perBase) live else CurrencyRates.BUILT_IN
        val result = rates.convert(value, fromUnit, toUnit) ?: return null
        if (!result.isFinite()) return null
        val from = fromUnit.uppercase(Locale.ROOT)
        val to = toUnit.uppercase(Locale.ROOT)
        return MathEvaluationResult.UnitConversion(
            fromValue = value,
            fromUnit = from,
            toValue = result,
            toUnit = to,
            // Daily reference rates at best, so the result is an estimate rather than a dealing quote.
            formatted = "${money(value, from, wholeAsTyped = true)} $from ≈ ${money(result, to, wholeAsTyped = false)} $to",
            currencyRates = rates
        )
    }

    /**
     * [value] written as money in [code]: grouped the phone's way, in the digits 0 to 9 like every answer, with the
     * currency's own decimals (2 for most, 0 for the yen and the won). An amount the user typed without decimals keeps
     * none when [wholeAsTyped]: "100 USD", not "100.00 USD".
     */
    private fun money(value: Double, code: String, wholeAsTyped: Boolean): String {
        val decimals = when {
            wholeAsTyped && value % 1.0 == 0.0 -> 0
            // A small result keeps about 3 significant digits: 1 KRW is 0.000730 USD, which 2 decimals made 0.00, and
            // 0.113 JPY, which the yen's none made 0.
            !wholeAsTyped && value != 0.0 && abs(value) < maxOf(0.1, 10.0.pow(-currencyDecimals(code))) ->
                maxOf(currencyDecimals(code), 2 - floor(log10(abs(value))).toInt()).coerceAtMost(8)
            else -> currencyDecimals(code)
        }
        val pattern = "#,##0" + if (decimals > 0) "." + "0".repeat(decimals) else ""
        return DecimalFormat(pattern, latinSymbols()).apply { roundingMode = RoundingMode.HALF_UP }.format(value)
    }

    /** The decimals [code] is written with: 2 for most currencies, 0 for JPY and KRW; 2 when the phone doesn't know it. */
    private fun currencyDecimals(code: String): Int =
        try {
            Currency.getInstance(code).defaultFractionDigits.takeIf { it >= 0 } ?: 2
        } catch (_: IllegalArgumentException) {
            2
        }

    /** The phone's number symbols as written with the digits 0 to 9 (Arabic's with Latin digits use "." and ","). */
    private fun latinSymbols(): DecimalFormatSymbols = localeSymbols().latinSymbols

    /** Three letters, the shape of an ISO 4217 code; nothing else is looked up in the rate tables. */
    private fun isCurrencyCode(u: String) = u.length == 3 && u.all { it in 'a'..'z' }

    /** The currency [name] names whatever the region: a code ("usd") or a name that is one country's ("euros"). */
    private fun namedCurrency(name: String): String? =
        if (name in REGIONAL_NAMES) null else CURRENCY_NAMES[name] ?: name.takeIf(::isCurrencyCode)

    /**
     * The currency "$", "dollars" or "¥" is where the phone is: "$" is the Australian dollar in Australia and the peso
     * in Mexico (where "dollars" are still US dollars), "¥" the yuan in China. Elsewhere they are the US dollar and the
     * yen. When that is the very currency asked for ([other], "$100 to aud" in Australia), the US dollar or yen is
     * meant.
     */
    private fun regionalCurrency(name: String, other: String?): String? {
        val country = Locale.getDefault().country
        val (local, general) = when (name) {
            DOLLAR_SIGN -> (DOLLAR_SIGN_COUNTRIES[country] ?: "usd") to "usd"
            YEN_SIGN -> (if (country == "CN") "cny" else "jpy") to "jpy"
            in DOLLAR_WORDS -> (DOLLAR_SIGN_COUNTRIES[country]?.takeIf { country != "MX" } ?: "usd") to "usd"
            in SHARED_NAME_COUNTRIES -> {
                val general = CURRENCY_NAMES.getValue(name)
                (SHARED_NAME_COUNTRIES.getValue(name)[country] ?: general) to general
            }
            else -> return null
        }
        return if (local == other) general else local
    }

    /** What "$" and "¥" are read as, letters so the unit patterns take them. */
    private const val DOLLAR_SIGN = "dollarsign"
    private const val YEN_SIGN = "yensign"
    private val DOLLAR_WORDS get() = UnitTables.DOLLAR_WORDS
    private val SHARED_NAME_COUNTRIES get() = UnitTables.SHARED_NAME_COUNTRIES
    private val REGIONAL_NAMES get() = UnitTables.REGIONAL_NAMES
    private val DOLLAR_SIGN_COUNTRIES get() = UnitTables.DOLLAR_SIGN_COUNTRIES
    private val CURRENCY_NAMES get() = UnitTables.CURRENCY_NAMES
    private val CURRENCY_PHRASES get() = UnitTables.CURRENCY_PHRASES
    private val REGEX_CURRENCY_PHRASE get() = UnitTables.REGEX_CURRENCY_PHRASE

    /** Absolute zero in Celsius, allowing for the rounding in -459.67 °F. */
    private const val ABSOLUTE_ZERO_C = -273.15 - 1e-9

    private val TEMPERATURE_UNITS = setOf("c", "celsius", "f", "fahrenheit", "k", "kelvin")

    private fun isTemperature(u: String) = u in TEMPERATURE_UNITS

    /** A temperature scale's symbol: °C, °F or K. */
    private fun temperatureLabel(u: String): String = when (u) {
        "f", "fahrenheit" -> "°F"
        "k", "kelvin" -> "K"
        else -> "°C"
    }

    /** No space before a degree sign ("72°F"), one before kelvin ("295.372 K"), as they are written. */
    private fun temperatureGap(toLabel: String): String = if (toLabel.startsWith("°")) "" else " "

    /** [v] in [from] as [to], or NaN below absolute zero ("-10 k", "-500 c"), which no temperature is. */
    private fun convertTemperature(v: Double, from: String, to: String): Double {
        val c = when (from) {
            "f", "fahrenheit" -> (v - 32.0) * 5.0 / 9.0
            "k", "kelvin" -> v - 273.15
            else -> v
        }
        if (c < ABSOLUTE_ZERO_C) return Double.NaN
        return when (to) {
            "f", "fahrenheit" -> c * 9.0 / 5.0 + 32.0
            "k", "kelvin" -> c + 273.15
            else -> c
        }
    }

    /**
     * Significant digits a calculation is written with: enough that 1.00001 isn't shown as 1 and 1/3 reads as
     * 0.3333333333, few enough that binary rounding (0.30000000000000004) never shows.
     */
    private const val CALCULATION_DIGITS = 10

    /**
     * Significant digits a unit conversion is written with: answers read as Google writes them (1 month is 30.4167
     * days), and binary rounding of the exact factors never shows.
     */
    private const val CONVERSION_DIGITS = 6

    /** A converted amount, to [CONVERSION_DIGITS] and no decimals past them however large: "1000 gal" is 3785.41 l. */
    private fun formatConverted(value: Double): String = formatNumber(value, CONVERSION_DIGITS, decimalsForLarge = 0)

    /**
     * [value] to [significantDigits], with trailing zeros dropped, the phone's decimal comma where it uses one ("2,5"),
     * and scientific notation only below 0.0001 and from 10^15 for what isn't a whole number. Whole numbers below 2^53,
     * all a double holds exactly, are written out in full (2^50 is 1125899906842624, not 1.1259e+15); past it the last
     * digits would be wrong, so those are in scientific notation unless worked out exactly ([ExactParser]). A number
     * with more whole digits than [significantDigits] keeps them all, and up to [decimalsForLarge] decimals as well (15
     * digits at most, about all a double holds): 1234567.891234 is 1234567.8912, not 1234567.891.
     */
    private fun formatNumber(value: Double, significantDigits: Int = CALCULATION_DIGITS, decimalsForLarge: Int = 4): String {
        if (!value.isFinite() || value == 0.0) return "0"
        val absVal = abs(value)
        val written = if (value % 1.0 == 0.0 && absVal < EXACT_DOUBLE_LIMIT) {
            value.toLong().toString()
        } else if (absVal < 1e-4 || absVal >= 1e15) {
            String.format(Locale.ROOT, "%.4e", value)
        } else {
            val wholeDigits = floor(log10(absVal)).toInt() + 1
            val digits = max(significantDigits, min(wholeDigits + decimalsForLarge, MAX_DIGITS))
            BigDecimal(value).round(MathContext(digits, RoundingMode.HALF_EVEN)).stripTrailingZeros().toPlainString()
        }
        return if (decimalComma()) written.replace('.', ',') else written
    }

    /** The most significant digits any answer is written with: a double holds about 15 exactly. */
    private const val MAX_DIGITS = 15
}

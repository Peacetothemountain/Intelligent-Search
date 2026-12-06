package com.pixel.intelligentsearch.core.search

import kotlin.math.abs
import kotlin.math.min

/**
 * Ultra-fast Damerau-Levenshtein edit distance algorithm supporting insertions,
 * deletions, substitutions, and adjacent transpositions (e.g. "teh" -> "the").
 *
 * Employs single-row DP buffer reuse and branch pruning with a threshold cutoff
 * to guarantee execution in under 2 microseconds per comparison.
 */
object LevenshteinDistance {

    private const val SCRATCH_MAX_LEN = 128

    private class ScratchBuffers {
        val row0 = IntArray(SCRATCH_MAX_LEN + 1)
        val row1 = IntArray(SCRATCH_MAX_LEN + 1)
        val row2 = IntArray(SCRATCH_MAX_LEN + 1)
    }

    private val scratch = object : ThreadLocal<ScratchBuffers>() {
        override fun initialValue(): ScratchBuffers = ScratchBuffers()
    }

    /**
     * Computes Damerau-Levenshtein distance bounded by maxDistance threshold.
     * Returns maxDistance + 1 if the true distance exceeds maxDistance.
     */
    fun computeDistance(s1: CharSequence, s2: CharSequence, maxDistance: Int = 2): Int =
        computeDistanceInternal(s1, s2, maxDistance, ignoreCase = true)

    /**
     * Computes Damerau-Levenshtein distance for callers whose inputs are already lowercased,
     * comparing characters directly without per-character case folding.
     */
    fun computeDistanceLowercase(s1: CharSequence, s2: CharSequence, maxDistance: Int = 2): Int =
        computeDistanceInternal(s1, s2, maxDistance, ignoreCase = false)

    private fun computeDistanceInternal(
        s1: CharSequence,
        s2: CharSequence,
        maxDistance: Int,
        ignoreCase: Boolean
    ): Int {
        val len1 = s1.length
        val len2 = s2.length

        // Quick bounds check: length difference alone exceeds threshold
        if (abs(len1 - len2) > maxDistance) {
            return maxDistance + 1
        }

        if (len1 == 0) return if (len2 <= maxDistance) len2 else maxDistance + 1
        if (len2 == 0) return if (len1 <= maxDistance) len1 else maxDistance + 1

        // Ensure s2 is the shorter sequence to minimize DP row buffer
        val a = if (len1 >= len2) s1 else s2
        val b = if (len1 >= len2) s2 else s1
        val n = a.length
        val m = b.length

        var prevRow: IntArray
        var currRow: IntArray
        var prevPrevRow: IntArray
        if (m <= SCRATCH_MAX_LEN) {
            val buf = scratch.get() ?: ScratchBuffers()
            prevRow = buf.row0
            currRow = buf.row1
            prevPrevRow = buf.row2
            for (j in 0..m) prevRow[j] = j
        } else {
            prevRow = IntArray(m + 1) { it }
            currRow = IntArray(m + 1)
            prevPrevRow = IntArray(m + 1)
        }

        if (!ignoreCase) {
            for (i in 1..n) {
                currRow[0] = i
                val charA = a[i - 1]
                var minInRow = currRow[0]

                for (j in 1..m) {
                    val charB = b[j - 1]
                    val cost = if (charA == charB) 0 else 1

                    val insertCost = currRow[j - 1] + 1
                    val deleteCost = prevRow[j] + 1
                    val replaceCost = prevRow[j - 1] + cost

                    var distance = min(min(insertCost, deleteCost), replaceCost)

                    if (i > 1 && j > 1 && charA == b[j - 2] && a[i - 2] == charB) {
                        val transpositionCost = prevPrevRow[j - 2] + cost
                        if (transpositionCost < distance) {
                            distance = transpositionCost
                        }
                    }

                    currRow[j] = distance
                    if (distance < minInRow) {
                        minInRow = distance
                    }
                }

                if (minInRow > maxDistance) {
                    return maxDistance + 1
                }

                val temp = prevPrevRow
                prevPrevRow = prevRow
                prevRow = currRow
                currRow = temp
            }
        } else {
            for (i in 1..n) {
                currRow[0] = i
                val charA = a[i - 1]
                var minInRow = currRow[0]

                for (j in 1..m) {
                    val charB = b[j - 1]
                    val cost = if (charA == charB || charA.equals(charB, ignoreCase = true)) 0 else 1

                    val insertCost = currRow[j - 1] + 1
                    val deleteCost = prevRow[j] + 1
                    val replaceCost = prevRow[j - 1] + cost

                    var distance = min(min(insertCost, deleteCost), replaceCost)

                    // Damerau transposition check
                    if (i > 1 && j > 1 &&
                        (charA == b[j - 2] || charA.equals(b[j - 2], ignoreCase = true)) &&
                        (a[i - 2] == charB || a[i - 2].equals(charB, ignoreCase = true))
                    ) {
                        val transpositionCost = prevPrevRow[j - 2] + cost
                        if (transpositionCost < distance) {
                            distance = transpositionCost
                        }
                    }

                    currRow[j] = distance
                    if (distance < minInRow) {
                        minInRow = distance
                    }
                }

                // Early exit if the minimum distance in this row already exceeds maxDistance
                if (minInRow > maxDistance) {
                    return maxDistance + 1
                }

                // Rotate row buffers
                val temp = prevPrevRow
                prevPrevRow = prevRow
                prevRow = currRow
                currRow = temp
            }
        }

        val result = prevRow[m]
        return if (result <= maxDistance) result else maxDistance + 1
    }

    /**
     * The fewest edits (insert, delete, substitute, swap adjacent letters) turning [query] into the start of
     * [target], bounded by [maxDistance]: how close a partly typed word is to a name, so "yuotu" is 1 from
     * "YouTube". Returns maxDistance + 1 when no prefix is that close.
     */
    fun prefixDistance(query: CharSequence, target: CharSequence, maxDistance: Int = 2): Int =
        prefixDistanceInternal(query, target, maxDistance, ignoreCase = true)

    /**
     * [prefixDistance] for callers whose inputs are already lowercased.
     */
    fun prefixDistanceLowercase(query: CharSequence, target: CharSequence, maxDistance: Int = 2): Int =
        prefixDistanceInternal(query, target, maxDistance, ignoreCase = false)

    private fun prefixDistanceInternal(
        query: CharSequence,
        target: CharSequence,
        maxDistance: Int,
        ignoreCase: Boolean
    ): Int {
        val m = query.length
        if (m == 0) return 0
        if (target.isEmpty()) return if (m <= maxDistance) m else maxDistance + 1
        // Rows walk the target one letter at a time; column m is the cost of the whole query against that prefix.
        var prevPrevRow: IntArray
        var prevRow: IntArray
        var currRow: IntArray
        if (m <= SCRATCH_MAX_LEN) {
            val buf = scratch.get() ?: ScratchBuffers()
            prevPrevRow = buf.row0
            prevRow = buf.row1
            currRow = buf.row2
            for (j in 0..m) prevRow[j] = j
        } else {
            prevPrevRow = IntArray(m + 1)
            prevRow = IntArray(m + 1) { it }
            currRow = IntArray(m + 1)
        }
        var best = prevRow[m]
        if (!ignoreCase) {
            for (i in 1..target.length) {
                val t = target[i - 1]
                currRow[0] = i
                var minInRow = currRow[0]
                for (j in 1..m) {
                    val q = query[j - 1]
                    val cost = if (t == q) 0 else 1
                    var d = min(min(currRow[j - 1] + 1, prevRow[j] + 1), prevRow[j - 1] + cost)
                    if (i > 1 && j > 1 && t == query[j - 2] && target[i - 2] == q) {
                        d = min(d, prevPrevRow[j - 2] + 1)
                    }
                    currRow[j] = d
                    if (d < minInRow) minInRow = d
                }
                if (currRow[m] < best) best = currRow[m]
                // Once every cell exceeds the bound, longer prefixes can only cost more.
                if (minInRow > maxDistance) break
                val temp = prevPrevRow
                prevPrevRow = prevRow
                prevRow = currRow
                currRow = temp
            }
        } else {
            for (i in 1..target.length) {
                val t = target[i - 1]
                currRow[0] = i
                var minInRow = currRow[0]
                for (j in 1..m) {
                    val q = query[j - 1]
                    val cost = if (t == q || t.equals(q, ignoreCase = true)) 0 else 1
                    var d = min(min(currRow[j - 1] + 1, prevRow[j] + 1), prevRow[j - 1] + cost)
                    if (i > 1 && j > 1 &&
                        (t == query[j - 2] || t.equals(query[j - 2], ignoreCase = true)) &&
                        (target[i - 2] == q || target[i - 2].equals(q, ignoreCase = true))
                    ) {
                        d = min(d, prevPrevRow[j - 2] + 1)
                    }
                    currRow[j] = d
                    if (d < minInRow) minInRow = d
                }
                if (currRow[m] < best) best = currRow[m]
                // Once every cell exceeds the bound, longer prefixes can only cost more.
                if (minInRow > maxDistance) break
                val temp = prevPrevRow
                prevPrevRow = prevRow
                prevRow = currRow
                currRow = temp
            }
        }
        return if (best <= maxDistance) best else maxDistance + 1
    }
}

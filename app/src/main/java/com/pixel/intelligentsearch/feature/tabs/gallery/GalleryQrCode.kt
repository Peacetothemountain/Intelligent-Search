package com.pixel.intelligentsearch.feature.tabs.gallery

import kotlin.math.abs

/**
 * Pure-Kotlin ISO/IEC 18004 QR Code matrix encoder supporting Byte-mode versions 1 through 20 with
 * Reed-Solomon error correction (levels M and L), standard multi-block interleaving, and all 8 mask evaluations.
 */
internal object GalleryQrCode {

    internal enum class EccLevel(val formatBits: Int) {
        L(0b01),
        M(0b00)
    }

    internal class Matrix(
        val version: Int,
        val ecc: EccLevel,
        val size: Int,
        private val modules: BooleanArray
    ) {
        operator fun get(row: Int, col: Int): Boolean = modules[row * size + col]
    }

    private class VersionSpec(
        val version: Int,
        val ecc: EccLevel,
        val ecPerBlock: Int,
        val group1Blocks: Int,
        val group1Data: Int,
        val group2Blocks: Int = 0,
        val group2Data: Int = 0
    ) {
        val totalDataCodewords: Int get() = group1Blocks * group1Data + group2Blocks * group2Data
        val totalBlocks: Int get() = group1Blocks + group2Blocks
        val charCountBits: Int get() = if (version <= 9) 8 else 16
        val byteCapacity: Int get() = (totalDataCodewords * 8 - 4 - charCountBits) / 8
    }

    // ISO/IEC 18004 Table 9 for versions 1..20 at ECC M (preferred) and ECC L (higher capacity fallback).
    private val SPECS_M = arrayOf(
        VersionSpec(1, EccLevel.M, 10, 1, 16),
        VersionSpec(2, EccLevel.M, 16, 1, 28),
        VersionSpec(3, EccLevel.M, 26, 1, 44),
        VersionSpec(4, EccLevel.M, 18, 2, 32),
        VersionSpec(5, EccLevel.M, 24, 2, 43),
        VersionSpec(6, EccLevel.M, 16, 4, 27),
        VersionSpec(7, EccLevel.M, 18, 4, 31),
        VersionSpec(8, EccLevel.M, 22, 2, 38, 2, 39),
        VersionSpec(9, EccLevel.M, 22, 3, 36, 2, 37),
        VersionSpec(10, EccLevel.M, 26, 4, 43, 1, 44),
        VersionSpec(11, EccLevel.M, 30, 1, 50, 4, 51),
        VersionSpec(12, EccLevel.M, 22, 6, 36, 2, 37),
        VersionSpec(13, EccLevel.M, 22, 8, 37, 1, 38),
        VersionSpec(14, EccLevel.M, 24, 4, 40, 5, 41),
        VersionSpec(15, EccLevel.M, 24, 5, 41, 5, 42),
        VersionSpec(16, EccLevel.M, 28, 7, 45, 3, 46),
        VersionSpec(17, EccLevel.M, 28, 10, 46, 1, 47),
        VersionSpec(18, EccLevel.M, 26, 9, 43, 4, 44),
        VersionSpec(19, EccLevel.M, 26, 3, 44, 11, 45),
        VersionSpec(20, EccLevel.M, 26, 3, 41, 13, 42)
    )

    private val SPECS_L = arrayOf(
        VersionSpec(1, EccLevel.L, 7, 1, 19),
        VersionSpec(2, EccLevel.L, 10, 1, 34),
        VersionSpec(3, EccLevel.L, 15, 1, 55),
        VersionSpec(4, EccLevel.L, 20, 1, 80),
        VersionSpec(5, EccLevel.L, 26, 1, 108),
        VersionSpec(6, EccLevel.L, 18, 2, 68),
        VersionSpec(7, EccLevel.L, 20, 2, 78),
        VersionSpec(8, EccLevel.L, 24, 2, 97),
        VersionSpec(9, EccLevel.L, 30, 2, 116),
        VersionSpec(10, EccLevel.L, 18, 2, 68, 2, 69),
        VersionSpec(11, EccLevel.L, 20, 4, 81),
        VersionSpec(12, EccLevel.L, 24, 2, 92, 2, 93),
        VersionSpec(13, EccLevel.L, 26, 4, 107),
        VersionSpec(14, EccLevel.L, 30, 3, 115, 1, 116),
        VersionSpec(15, EccLevel.L, 22, 5, 87, 1, 88),
        VersionSpec(16, EccLevel.L, 24, 5, 98, 1, 99),
        VersionSpec(17, EccLevel.L, 28, 1, 107, 5, 108),
        VersionSpec(18, EccLevel.L, 30, 5, 120, 1, 121),
        VersionSpec(19, EccLevel.L, 28, 3, 113, 4, 114),
        VersionSpec(20, EccLevel.L, 28, 3, 107, 5, 108)
    )

    // ISO/IEC 18004 Annex E alignment pattern center coordinates for versions 1..20.
    private val ALIGNMENT_CENTERS = arrayOf(
        intArrayOf(),
        intArrayOf(6, 18),
        intArrayOf(6, 22),
        intArrayOf(6, 26),
        intArrayOf(6, 30),
        intArrayOf(6, 34),
        intArrayOf(6, 22, 38),
        intArrayOf(6, 24, 42),
        intArrayOf(6, 26, 46),
        intArrayOf(6, 28, 50),
        intArrayOf(6, 30, 54),
        intArrayOf(6, 32, 58),
        intArrayOf(6, 34, 62),
        intArrayOf(6, 26, 46, 66),
        intArrayOf(6, 26, 48, 70),
        intArrayOf(6, 26, 50, 74),
        intArrayOf(6, 30, 54, 78),
        intArrayOf(6, 30, 56, 82),
        intArrayOf(6, 30, 58, 86),
        intArrayOf(6, 34, 62, 90)
    )

    // GF(256) lookup tables for primitive polynomial x^8 + x^4 + x^3 + x^2 + 1 (0x11D).
    private val GF_EXP = IntArray(512)
    private val GF_LOG = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            GF_EXP[i] = x
            GF_LOG[x] = i
            x = x shl 1
            if (x >= 256) x = x xor 0x11D
        }
        for (i in 255 until 512) {
            GF_EXP[i] = GF_EXP[i - 255]
        }
    }

    internal fun gfMul(a: Int, b: Int): Int =
        if (a == 0 || b == 0) 0 else GF_EXP[GF_LOG[a] + GF_LOG[b]]

    /** Encodes [text] (UTF-8 byte mode) into the smallest QR v1–v20 matrix that fits, or null if it exceeds v20-L (858 bytes). */
    fun encode(text: String, preferredEcc: EccLevel = EccLevel.M): Matrix? {
        val payload = text.toByteArray(Charsets.UTF_8)
        val spec = pickSpec(payload.size, preferredEcc) ?: return null
        val codewords = buildFinalCodewords(payload, spec)
        val size = 17 + 4 * spec.version
        val isFunction = BooleanArray(size * size)
        val base = BooleanArray(size * size)

        placeFunctionPatterns(spec.version, size, base, isFunction)
        placeCodewords(codewords, size, base, isFunction)

        var bestMask = 0
        var bestPenalty = Int.MAX_VALUE
        var bestModules = BooleanArray(size * size)
        val candidate = BooleanArray(size * size)

        for (mask in 0..7) {
            applyMask(base, isFunction, size, mask, candidate)
            placeFormatInfo(spec.ecc, mask, size, candidate)
            if (spec.version >= 7) placeVersionInfo(spec.version, size, candidate)
            val penalty = evaluatePenalty(candidate, size)
            if (penalty < bestPenalty) {
                bestPenalty = penalty
                bestMask = mask
                candidate.copyInto(bestModules)
            }
        }
        // Keep final format/version bits stamped for the chosen bestMask (already in bestModules).
        if (bestMask < 0) return null
        return Matrix(spec.version, spec.ecc, size, bestModules)
    }

    private fun pickSpec(byteLength: Int, preferred: EccLevel): VersionSpec? {
        if (preferred == EccLevel.M) {
            SPECS_M.firstOrNull { byteLength <= it.byteCapacity }?.let { return it }
        }
        return SPECS_L.firstOrNull { byteLength <= it.byteCapacity }
    }

    private fun buildDataCodewords(payload: ByteArray, spec: VersionSpec): ByteArray {
        val totalBits = spec.totalDataCodewords * 8
        val bits = BitBuffer(totalBits)
        // Byte mode indicator: 0100
        bits.append(0b0100, 4)
        bits.append(payload.size, spec.charCountBits)
        for (b in payload) bits.append(b.toInt() and 0xFF, 8)
        // Terminator (up to 4 zero bits)
        val term = minOf(4, totalBits - bits.length)
        bits.append(0, term)
        // Pad to byte boundary
        val rem = bits.length and 7
        if (rem != 0) bits.append(0, 8 - rem)
        // Pad bytes alternating 0xEC and 0x11
        var padIndex = 0
        while (bits.length < totalBits) {
            bits.append(if ((padIndex++ and 1) == 0) 0xEC else 0x11, 8)
        }
        return bits.toByteArray()
    }

    internal fun rsGenerator(ecCount: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until ecCount) {
            val next = IntArray(poly.size + 1)
            val root = GF_EXP[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], root)
            }
            poly = next
        }
        return poly
    }

    internal fun rsRemainder(data: ByteArray, ecCount: Int): ByteArray {
        val gen = rsGenerator(ecCount)
        val rem = IntArray(ecCount)
        for (b in data) {
            val factor = (b.toInt() and 0xFF) xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecCount - 1)
            rem[ecCount - 1] = 0
            if (factor != 0) {
                for (j in 0 until ecCount) {
                    rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
                }
            }
        }
        return ByteArray(ecCount) { rem[it].toByte() }
    }

    private fun buildFinalCodewords(payload: ByteArray, spec: VersionSpec): ByteArray {
        val data = buildDataCodewords(payload, spec)
        val dataBlocks = ArrayList<ByteArray>(spec.totalBlocks)
        val ecBlocks = ArrayList<ByteArray>(spec.totalBlocks)
        var offset = 0
        repeat(spec.group1Blocks) {
            val block = data.copyOfRange(offset, offset + spec.group1Data)
            offset += spec.group1Data
            dataBlocks.add(block)
            ecBlocks.add(rsRemainder(block, spec.ecPerBlock))
        }
        repeat(spec.group2Blocks) {
            val block = data.copyOfRange(offset, offset + spec.group2Data)
            offset += spec.group2Data
            dataBlocks.add(block)
            ecBlocks.add(rsRemainder(block, spec.ecPerBlock))
        }
        val maxDataLen = maxOf(spec.group1Data, spec.group2Data)
        val out = ByteArray(spec.totalDataCodewords + spec.totalBlocks * spec.ecPerBlock)
        var pos = 0
        for (i in 0 until maxDataLen) {
            for (block in dataBlocks) {
                if (i < block.size) out[pos++] = block[i]
            }
        }
        for (i in 0 until spec.ecPerBlock) {
            for (ec in ecBlocks) {
                out[pos++] = ec[i]
            }
        }
        return out
    }

    private fun placeFunctionPatterns(version: Int, size: Int, modules: BooleanArray, isFunction: BooleanArray) {
        fun setFn(r: Int, c: Int, dark: Boolean) {
            if (r in 0 until size && c in 0 until size) {
                val idx = r * size + c
                modules[idx] = dark
                isFunction[idx] = true
            }
        }

        // Finder patterns + 1-module white separators at top-left, top-right, bottom-left.
        fun placeFinder(topRow: Int, leftCol: Int) {
            for (dr in -1..7) {
                for (dc in -1..7) {
                    val r = topRow + dr
                    val c = leftCol + dc
                    if (r !in 0 until size || c !in 0 until size) continue
                    val inside = dr in 0..6 && dc in 0..6
                    val dark = inside && (
                        dr == 0 || dr == 6 || dc == 0 || dc == 6 ||
                            (dr in 2..4 && dc in 2..4)
                        )
                    setFn(r, c, dark)
                }
            }
        }
        placeFinder(0, 0)
        placeFinder(0, size - 7)
        placeFinder(size - 7, 0)

        // Timing patterns along row 6 and column 6.
        for (i in 8 until size - 8) {
            val dark = (i and 1) == 0
            setFn(6, i, dark)
            setFn(i, 6, dark)
        }

        // Alignment patterns (versions 2..10), skipping any overlapping finder regions.
        val centers = ALIGNMENT_CENTERS[version - 1]
        for (rCenter in centers) {
            for (cCenter in centers) {
                val overlapsFinder =
                    (rCenter <= 8 && cCenter <= 8) ||
                        (rCenter <= 8 && cCenter >= size - 9) ||
                        (rCenter >= size - 9 && cCenter <= 8)
                if (overlapsFinder) continue
                for (dr in -2..2) {
                    for (dc in -2..2) {
                        val dist = maxOf(abs(dr), abs(dc))
                        setFn(rCenter + dr, cCenter + dc, dist != 1)
                    }
                }
            }
        }

        // Dark module at (4 * version + 9, 8) = (size - 8, 8).
        setFn(size - 8, 8, true)

        // Reserve format information areas (values written after mask selection).
        for (i in 0..8) {
            if (i != 6) {
                isFunction[8 * size + i] = true
                isFunction[i * size + 8] = true
            }
        }
        for (i in 0 until 8) {
            isFunction[8 * size + (size - 1 - i)] = true
        }
        for (i in 0 until 7) {
            isFunction[(size - 1 - i) * size + 8] = true
        }

        // Reserve version information areas for versions 7..10.
        if (version >= 7) {
            for (i in 0 until 6) {
                for (j in 0 until 3) {
                    isFunction[i * size + (size - 11 + j)] = true
                    isFunction[(size - 11 + j) * size + i] = true
                }
            }
        }
    }

    private fun placeCodewords(codewords: ByteArray, size: Int, modules: BooleanArray, isFunction: BooleanArray) {
        val totalBits = codewords.size * 8
        var bitIndex = 0
        var col = size - 1
        var upward = true
        while (col > 0) {
            if (col == 6) col-- // Skip vertical timing column
            for (step in 0 until size) {
                val row = if (upward) size - 1 - step else step
                for (dx in 0..1) {
                    val c = col - dx
                    val idx = row * size + c
                    if (isFunction[idx]) continue
                    val dark = if (bitIndex < totalBits) {
                        ((codewords[bitIndex ushr 3].toInt() ushr (7 - (bitIndex and 7))) and 1) != 0
                    } else {
                        false
                    }
                    bitIndex++
                    modules[idx] = dark
                }
            }
            upward = !upward
            col -= 2
        }
    }

    private fun applyMask(base: BooleanArray, isFunction: BooleanArray, size: Int, mask: Int, out: BooleanArray) {
        for (r in 0 until size) {
            val rowOff = r * size
            for (c in 0 until size) {
                val idx = rowOff + c
                val flip = !isFunction[idx] && when (mask) {
                    0 -> ((r + c) and 1) == 0
                    1 -> (r and 1) == 0
                    2 -> c % 3 == 0
                    3 -> (r + c) % 3 == 0
                    4 -> ((r / 2 + c / 3) and 1) == 0
                    5 -> ((r * c) and 1) + (r * c) % 3 == 0
                    6 -> ((((r * c) and 1) + (r * c) % 3) and 1) == 0
                    else -> ((((r + c) and 1) + (r * c) % 3) and 1) == 0
                }
                out[idx] = if (flip) !base[idx] else base[idx]
            }
        }
    }

    internal fun formatBits(ecc: EccLevel, mask: Int): Int {
        val data = (ecc.formatBits shl 3) or (mask and 0b111)
        var rem = data shl 10
        for (bit in 14 downTo 10) {
            if (((rem ushr bit) and 1) != 0) {
                rem = rem xor (0x537 shl (bit - 10))
            }
        }
        return ((data shl 10) or rem) xor 0x5412
    }

    private fun placeFormatInfo(ecc: EccLevel, mask: Int, size: Int, modules: BooleanArray) {
        val bits = formatBits(ecc, mask)
        fun bit(pos: Int): Boolean = ((bits ushr pos) and 1) != 0

        // Copy 1 around top-left finder
        for (i in 0..5) modules[8 * size + i] = bit(14 - i)
        modules[8 * size + 7] = bit(8)
        modules[8 * size + 8] = bit(7)
        modules[7 * size + 8] = bit(6)
        for (i in 0..5) modules[(5 - i) * size + 8] = bit(5 - i)

        // Copy 2 at bottom-left vertical & top-right horizontal
        for (i in 0 until 7) modules[(size - 1 - i) * size + 8] = bit(14 - i)
        for (i in 0 until 8) modules[8 * size + (size - 8 + i)] = bit(7 - i)
    }

    internal fun versionBits(version: Int): Int {
        var rem = version shl 12
        for (bit in 17 downTo 12) {
            if (((rem ushr bit) and 1) != 0) {
                rem = rem xor (0x1F25 shl (bit - 12))
            }
        }
        return (version shl 12) or rem
    }

    private fun placeVersionInfo(version: Int, size: Int, modules: BooleanArray) {
        val bits = versionBits(version)
        for (i in 0 until 18) {
            val dark = ((bits ushr i) and 1) != 0
            val a = size - 11 + (i % 3)
            val b = i / 3
            modules[a * size + b] = dark
            modules[b * size + a] = dark
        }
    }

    private fun evaluatePenalty(modules: BooleanArray, size: Int): Int {
        var penalty = 0

        // Rule 1: 5+ consecutive same-color modules in rows and columns.
        for (r in 0 until size) {
            var runColor = modules[r * size]
            var runLen = 1
            for (c in 1 until size) {
                val color = modules[r * size + c]
                if (color == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = color
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }
        for (c in 0 until size) {
            var runColor = modules[c]
            var runLen = 1
            for (r in 1 until size) {
                val color = modules[r * size + c]
                if (color == runColor) {
                    runLen++
                } else {
                    if (runLen >= 5) penalty += 3 + (runLen - 5)
                    runColor = color
                    runLen = 1
                }
            }
            if (runLen >= 5) penalty += 3 + (runLen - 5)
        }

        // Rule 2: 2x2 same-color blocks.
        for (r in 0 until size - 1) {
            val row0 = r * size
            val row1 = row0 + size
            for (c in 0 until size - 1) {
                val v = modules[row0 + c]
                if (v == modules[row0 + c + 1] && v == modules[row1 + c] && v == modules[row1 + c + 1]) {
                    penalty += 3
                }
            }
        }

        // Rule 3: Finder-like 1:1:3:1:1 patterns with 4 light modules on either side.
        for (r in 0 until size) {
            val off = r * size
            for (c in 0..size - 11) {
                if (matchesFinderPatternRow(modules, off, c)) penalty += 40
            }
        }
        for (c in 0 until size) {
            for (r in 0..size - 11) {
                if (matchesFinderPatternCol(modules, size, r, c)) penalty += 40
            }
        }

        // Rule 4: Dark/light ratio balance.
        var darkCount = 0
        for (m in modules) if (m) darkCount++
        val total = size * size
        val k = (abs(darkCount * 20 - total * 10) + total - 1) / total - 1
        if (k > 0) penalty += k * 10

        return penalty
    }

    private fun matchesFinderPatternRow(m: BooleanArray, off: Int, c: Int): Boolean {
        val p1 = m[off + c] && !m[off + c + 1] && m[off + c + 2] && m[off + c + 3] && m[off + c + 4] &&
            !m[off + c + 5] && m[off + c + 6] && !m[off + c + 7] && !m[off + c + 8] && !m[off + c + 9] && !m[off + c + 10]
        if (p1) return true
        return !m[off + c] && !m[off + c + 1] && !m[off + c + 2] && !m[off + c + 3] && m[off + c + 4] &&
            !m[off + c + 5] && m[off + c + 6] && m[off + c + 7] && m[off + c + 8] && !m[off + c + 9] && m[off + c + 10]
    }

    private fun matchesFinderPatternCol(m: BooleanArray, size: Int, r: Int, c: Int): Boolean {
        fun at(dr: Int) = m[(r + dr) * size + c]
        val p1 = at(0) && !at(1) && at(2) && at(3) && at(4) && !at(5) && at(6) && !at(7) && !at(8) && !at(9) && !at(10)
        if (p1) return true
        return !at(0) && !at(1) && !at(2) && !at(3) && at(4) && !at(5) && at(6) && at(7) && at(8) && !at(9) && at(10)
    }

    private class BitBuffer(capacityBits: Int) {
        private val bytes = ByteArray((capacityBits + 7) / 8)
        var length = 0
            private set

        fun append(value: Int, bitCount: Int) {
            for (i in bitCount - 1 downTo 0) {
                if (((value ushr i) and 1) != 0) {
                    bytes[length ushr 3] = (bytes[length ushr 3].toInt() or (1 shl (7 - (length and 7)))).toByte()
                }
                length++
            }
        }

        fun toByteArray(): ByteArray = bytes
    }
}

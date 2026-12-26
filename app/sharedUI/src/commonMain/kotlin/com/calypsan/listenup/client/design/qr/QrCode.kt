package com.calypsan.listenup.client.design.qr

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * A QR code (ISO/IEC 18004) holding a text: a square of [size] by [size] modules, each dark or light. It keeps error
 * correction level M, so about a seventh of it may be hidden or misread.
 *
 * It holds the code only. Whoever draws it leaves four light modules free on every side, which readers need.
 */
class QrCode private constructor(
    val size: Int,
    private val modules: Array<BooleanArray>,
) {
    fun isDark(
        x: Int,
        y: Int,
    ): Boolean = modules[y][x]

    /** Makes codes. */
    companion object {
        /**
         * The smallest code that holds [text].
         *
         * @throws IllegalArgumentException when it is longer than the largest code holds, 2,331 bytes.
         */
        fun of(text: String): QrCode = of(text, 0 until MASKS)

        /** Uses the best of [masks]. A reader takes any of them, and encoders differ over which is best. */
        internal fun of(
            text: String,
            masks: Iterable<Int>,
        ): QrCode {
            val data = text.encodeToByteArray()
            val version =
                requireNotNull((1..LARGEST_VERSION).firstOrNull { bitsFor(data, it) <= dataCodewords(it) * BYTE }) {
                    "Too long for a QR code: ${data.size} bytes"
                }
            val codewords = withErrorCorrection(dataCodewords(data, version), version)
            return masks
                .map { mask -> QrGrid(version).apply { fill(codewords, mask) } }
                .minBy { it.penalty() }
                .let { QrCode(it.size, it.dark) }
        }
    }
}

private const val BYTE = 8
private const val MASKS = 8
private const val LARGEST_VERSION = 40
private const val BYTE_MODE = 0b0100
private const val MODE_BITS = 4

/** From this version on, a text's length takes 16 bits rather than 8. */
private const val LONG_COUNT_FROM = 10

/** Level M's error correction codewords per block, by version. */
private val CORRECTION_PER_BLOCK =
    intArrayOf(
        10,
        16,
        26,
        18,
        24,
        16,
        18,
        22,
        22,
        26,
        30,
        22,
        22,
        24,
        24,
        28,
        28,
        26,
        26,
        26,
        26,
        28,
        28,
        28,
        28,
        28,
        28,
        28,
        28,
        28,
        28,
        28,
        28,
        28,
        28,
        28,
        28,
        28,
        28,
        28,
    )

/** Level M's number of blocks, by version. */
private val BLOCKS =
    intArrayOf(
        1,
        1,
        1,
        2,
        2,
        4,
        4,
        4,
        5,
        5,
        5,
        8,
        9,
        9,
        10,
        10,
        11,
        13,
        14,
        16,
        17,
        17,
        18,
        20,
        21,
        23,
        25,
        26,
        28,
        29,
        31,
        33,
        35,
        37,
        38,
        40,
        43,
        45,
        47,
        49,
    )

@Suppress("MagicNumber") // The numbers are ISO/IEC 18004's own.
private fun countBits(version: Int) = if (version < LONG_COUNT_FROM) 8 else 16

private fun bitsFor(
    data: ByteArray,
    version: Int,
) = MODE_BITS + countBits(version) + data.size * BYTE

/** Modules left for codewords once the patterns every code has are drawn. */
@Suppress("MagicNumber") // The numbers are ISO/IEC 18004's own.
private fun dataModules(version: Int): Int {
    var count = (16 * version + 128) * version + 64
    if (version >= 2) {
        val alignments = version / 7 + 2
        count -= (25 * alignments - 10) * alignments - 55
        if (version >= FIRST_WITH_VERSION) count -= 36
    }
    return count
}

private fun dataCodewords(version: Int) =
    dataModules(version) / BYTE - CORRECTION_PER_BLOCK[version - 1] * BLOCKS[version - 1]

@Suppress("MagicNumber") // The numbers are ISO/IEC 18004's own.
private fun dataCodewords(
    data: ByteArray,
    version: Int,
): IntArray {
    val words = IntArray(dataCodewords(version))
    var length = 0

    fun append(
        value: Int,
        bits: Int,
    ) {
        for (bit in bits - 1 downTo 0) {
            words[length / BYTE] = words[length / BYTE] or (((value shr bit) and 1) shl 7 - length % BYTE)
            length++
        }
    }
    append(BYTE_MODE, MODE_BITS)
    append(data.size, countBits(version))
    data.forEach { append(it.toInt() and 0xFF, BYTE) }
    // The rest of the last byte, and up to four bits of an ending, are zeros already.
    val used = (min(length + MODE_BITS, words.size * BYTE) + 7) / BYTE
    for (index in used until words.size) words[index] = if ((index - used) % 2 == 0) 0xEC else 0x11
    return words
}

/** Splits [data] into its blocks, adds each one's correction, and deals them all out in turn. */
private fun withErrorCorrection(
    data: IntArray,
    version: Int,
): IntArray {
    val blocks = BLOCKS[version - 1]
    val correction = CORRECTION_PER_BLOCK[version - 1]
    val total = dataModules(version) / BYTE
    val shortLength = total / blocks - correction
    val shortBlocks = blocks - total % blocks
    val divisor = correctionDivisor(correction)
    var start = 0
    val parts =
        List(blocks) { block ->
            val length = shortLength + if (block < shortBlocks) 0 else 1
            data.copyOfRange(start, start + length).also { start += length }
        }
    val corrections = parts.map { remainder(it, divisor) }
    val dealt = ArrayList<Int>(total)
    for (index in 0..shortLength) parts.forEach { part -> if (index < part.size) dealt += part[index] }
    for (index in 0 until correction) corrections.forEach { dealt += it[index] }
    return dealt.toIntArray()
}

/** Multiplies in the field of 256 elements that Reed-Solomon codes for QR use, whose polynomial is 0x11D. */
@Suppress("MagicNumber") // The numbers are ISO/IEC 18004's own.
private fun multiply(
    x: Int,
    y: Int,
): Int {
    var product = 0
    for (bit in 7 downTo 0) {
        product = (product shl 1) xor (product ushr 7) * 0x11D
        product = product xor ((y ushr bit) and 1) * x
    }
    return product
}

private fun correctionDivisor(degree: Int): IntArray {
    val divisor = IntArray(degree).also { it[degree - 1] = 1 }
    var root = 1
    repeat(degree) {
        for (index in divisor.indices) {
            divisor[index] = multiply(divisor[index], root)
            if (index + 1 < divisor.size) divisor[index] = divisor[index] xor divisor[index + 1]
        }
        root = multiply(root, 2)
    }
    return divisor
}

private fun remainder(
    data: IntArray,
    divisor: IntArray,
): IntArray {
    val result = IntArray(divisor.size)
    for (word in data) {
        val factor = word xor result[0]
        result.copyInto(result, 0, 1)
        result[result.size - 1] = 0
        for (index in divisor.indices) result[index] = result[index] xor multiply(divisor[index], factor)
    }
    return result
}

private const val TIMING = 6
private const val FIRST_WITH_VERSION = 7

/** One code being drawn: the patterns every code of its [version] has, then its codewords under a mask. */
@Suppress("MagicNumber") // The numbers are ISO/IEC 18004's own.
private class QrGrid(
    private val version: Int,
) {
    val size = version * 4 + 17
    val dark = Array(size) { BooleanArray(size) }
    private val patterns = Array(size) { BooleanArray(size) }

    init {
        for (index in 0 until size) {
            pattern(TIMING, index, index % 2 == 0)
            pattern(index, TIMING, index % 2 == 0)
        }
        finder(3, 3)
        finder(size - 4, 3)
        finder(3, size - 4)
        val centres = alignmentCentres()
        for (x in centres) {
            for (y in centres) {
                val isAtFinder = (x == 6 && y == 6) || (x == 6 && y == size - 7) || (x == size - 7 && y == 6)
                if (!isAtFinder) alignment(x, y)
            }
        }
        format(mask = 0)
        versionNumber()
    }

    fun fill(
        codewords: IntArray,
        mask: Int,
    ) {
        place(codewords)
        for (y in 0 until size) {
            for (x in 0 until size) {
                if (!patterns[y][x] && isFlipped(mask, x, y)) dark[y][x] = !dark[y][x]
            }
        }
        format(mask)
    }

    private fun pattern(
        x: Int,
        y: Int,
        isDark: Boolean,
    ) {
        dark[y][x] = isDark
        patterns[y][x] = true
    }

    private fun finder(
        centreX: Int,
        centreY: Int,
    ) {
        for (dy in -4..4) {
            for (dx in -4..4) {
                val x = centreX + dx
                val y = centreY + dy
                val ring = max(abs(dx), abs(dy))
                if (x in 0 until size && y in 0 until size) pattern(x, y, ring != 2 && ring != 4)
            }
        }
    }

    private fun alignment(
        centreX: Int,
        centreY: Int,
    ) {
        for (dy in -2..2) {
            for (dx in -2..2) pattern(centreX + dx, centreY + dy, max(abs(dx), abs(dy)) != 1)
        }
    }

    private fun alignmentCentres(): List<Int> {
        if (version == 1) return []
        val count = version / 7 + 2
        val step = (version * 8 + count * 3 + 5) / (count * 4 - 4) * 2
        return List(count) { index -> if (index == 0) 6 else size - 7 - (count - 1 - index) * step }
    }

    /** Level M and the mask, twice, each with its own ten bits of correction. */
    private fun format(mask: Int) {
        var rest = mask
        repeat(10) { rest = (rest shl 1) xor (rest ushr 9) * 0x537 }
        val bits = ((mask shl 10) or rest) xor 0x5412

        fun bit(index: Int) = (bits ushr index) and 1 != 0
        for (index in 0..5) pattern(8, index, bit(index))
        pattern(8, 7, bit(6))
        pattern(8, 8, bit(7))
        pattern(7, 8, bit(8))
        for (index in 9..14) pattern(14 - index, 8, bit(index))
        for (index in 0..7) pattern(size - 1 - index, 8, bit(index))
        for (index in 8..14) pattern(8, size - 15 + index, bit(index))
        pattern(8, size - 8, isDark = true)
    }

    private fun versionNumber() {
        if (version < FIRST_WITH_VERSION) return
        var rest = version
        repeat(12) { rest = (rest shl 1) xor (rest ushr 11) * 0x1F25 }
        val bits = (version shl 12) or rest
        for (index in 0 until 18) {
            val isDark = (bits ushr index) and 1 != 0
            pattern(size - 11 + index % 3, index / 3, isDark)
            pattern(index / 3, size - 11 + index % 3, isDark)
        }
    }

    /** In columns two wide, from the right, up and down in turn. */
    private fun place(codewords: IntArray) {
        var bit = 0
        var right = size - 1
        while (right >= 1) {
            if (right == TIMING) right--
            val isUpwards = right + 1 and 2 == 0
            for (step in 0 until size) {
                val y = if (isUpwards) size - 1 - step else step
                for (x in right downTo right - 1) {
                    if (patterns[y][x] || bit >= codewords.size * BYTE) continue
                    dark[y][x] = (codewords[bit / BYTE] ushr 7 - bit % BYTE) and 1 != 0
                    bit++
                }
            }
            right -= 2
        }
    }

    private fun isFlipped(
        mask: Int,
        x: Int,
        y: Int,
    ): Boolean =
        when (mask) {
            0 -> (x + y) % 2 == 0
            1 -> y % 2 == 0
            2 -> x % 3 == 0
            3 -> (x + y) % 3 == 0
            4 -> (x / 3 + y / 2) % 2 == 0
            5 -> x * y % 2 + x * y % 3 == 0
            6 -> (x * y % 2 + x * y % 3) % 2 == 0
            else -> ((x + y) % 2 + x * y % 3) % 2 == 0
        }

    /** How hard this would be to read, by the standard's four counts: the mask with the least is used. */
    fun penalty(): Int {
        val lines = (0 until size).flatMap { at -> [dark[at], BooleanArray(size) { dark[it][at] }] }
        return lines.sumOf { runs(it) + finderLikes(it) } + blocks() + balance()
    }

    private fun runs(line: BooleanArray): Int {
        var total = 0
        var length = 1
        for (index in 1..line.size) {
            if (index < line.size && line[index] == line[index - 1]) {
                length++
            } else {
                if (length >= 5) total += length - 2
                length = 1
            }
        }
        return total
    }

    private fun finderLikes(line: BooleanArray): Int =
        (0..line.size - FINDER_LIKE.size).sumOf { start ->
            val matches =
                [FINDER_LIKE, FINDER_LIKE.reversedArray()].count { like ->
                    like.indices.all { line[start + it] == like[it] }
                }
            matches * 40
        }

    private fun blocks(): Int {
        var total = 0
        for (y in 0 until size - 1) {
            for (x in 0 until size - 1) {
                val first = dark[y][x]
                if (first == dark[y][x + 1] && first == dark[y + 1][x] && first == dark[y + 1][x + 1]) total += 3
            }
        }
        return total
    }

    private fun balance(): Int {
        val count = dark.sumOf { row -> row.count { it } }
        val all = size * size
        return (abs(count * 20 - all * 10) + all - 1) / all * 10 - 10
    }
}

/** What a reader could take for the corner pattern: 1:1:3:1:1 with four light modules beside it. */
private val FINDER_LIKE =
    booleanArrayOf(true, false, true, true, true, false, true, false, false, false, false)

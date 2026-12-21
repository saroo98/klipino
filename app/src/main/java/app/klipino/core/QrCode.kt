package app.klipino.core

import kotlin.math.abs
import kotlin.math.max

/**
 * QR code encoder. The text is stored as its UTF-8 bytes in byte mode. The code uses correction
 * level M when the text fits at that level and the weaker level L otherwise, and always the
 * smallest of the 40 sizes ("versions") that holds the text.
 */
object QrCode {
    /** Bytes of text that still fit (the largest code at the lowest correction level). */
    const val MAX_BYTES = 2953

    /** A finished code without the quiet zone: [size] modules each way, true where a module is dark. */
    class Matrix(val size: Int, private val dark: BooleanArray) {
        operator fun get(x: Int, y: Int): Boolean = dark[y * size + x]
    }

    /** The code for [text] as UTF-8 bytes, or null when it is empty or does not fit. */
    fun encode(text: String): Matrix? {
        val bytes = text.toByteArray(Charsets.UTF_8)
        if (bytes.isEmpty()) return null
        for (level in intArrayOf(M, L)) for (version in 1..40)
            if (bytes.size <= textCapacity(version, level)) return build(bytes, version, level)
        return null
    }

    // Correction levels. The values are also the two level bits of the format information.
    private const val M = 0
    private const val L = 1

    // For versions 1 to 40, at level M and then at level L: the error correction codewords in
    // each block, and the number of blocks the codewords are split into.
    private val EC_PER_BLOCK = listOf(
        listOf(10, 16, 26, 18, 24, 16, 18, 22, 22, 26, 30, 22, 22, 24, 24, 28, 28, 26, 26, 26,
            26, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28, 28),
        listOf(7, 10, 15, 20, 26, 18, 20, 24, 30, 18, 20, 24, 26, 30, 22, 24, 28, 30, 28, 28,
            28, 28, 30, 30, 26, 28, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30, 30),
    )
    private val BLOCKS = listOf(
        listOf(1, 1, 1, 2, 2, 4, 4, 4, 5, 5, 5, 8, 9, 9, 10, 10, 11, 13, 14, 16,
            17, 17, 18, 20, 21, 23, 25, 26, 28, 29, 31, 33, 35, 37, 38, 40, 43, 45, 47, 49),
        listOf(1, 1, 1, 1, 1, 2, 2, 2, 2, 4, 4, 4, 4, 4, 6, 6, 6, 6, 7, 8,
            8, 9, 9, 10, 12, 12, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 21, 22, 24, 25),
    )

    /** Centres of the alignment patterns along one axis (version 1 has none). */
    private fun alignmentCentres(version: Int): IntArray {
        if (version == 1) return IntArray(0)
        val count = version / 7 + 2
        val last = 4 * version + 10
        // From the far end back towards 6 in equal, even steps: the distance divided by the
        // number of gaps, rounded up to an even number. Version 32 is the one exception.
        val step = if (version == 32) 26 else (last - 6 + 2 * count - 3) / (2 * count - 2) * 2
        return IntArray(count) { if (it == 0) 6 else last - (count - 1 - it) * step }
    }

    /** Modules left for data and error correction once every fixed pattern has its place. */
    private fun freeModules(version: Int): Int {
        val size = 17 + 4 * version
        val centres = if (version == 1) 0 else version / 7 + 2
        var free = size * size
        free -= 3 * 64               // finder patterns with their separators
        free -= 2 * (size - 16)      // timing lines between the finders
        free -= 31                   // two copies of the format information, one always-dark module
        // Alignment patterns: none in the three finder corners; one on a timing line shares
        // five modules with it.
        if (centres > 0) free -= 25 * (centres * centres - 3) - 10 * (centres - 2)
        if (version >= 7) free -= 36 // two copies of the version information
        return free
    }

    private fun dataCodewordCount(version: Int, level: Int) =
        freeModules(version) / 8 - EC_PER_BLOCK[level][version - 1] * BLOCKS[level][version - 1]

    /** Text bytes that fit: the data starts with a 4-bit mode and an 8 or 16-bit length. */
    private fun textCapacity(version: Int, level: Int) =
        dataCodewordCount(version, level) - if (version < 10) 2 else 3

    /** The data codewords: a header saying "bytes" and how many, the text, then padding. */
    private fun dataCodewords(bytes: ByteArray, version: Int, level: Int): ByteArray {
        val out = ByteArray(dataCodewordCount(version, level))
        var bit = 0
        fun put(value: Int, count: Int) {
            for (i in count - 1 downTo 0) {
                val one = value shr i and 1
                out[bit / 8] = (out[bit / 8].toInt() or (one shl (7 - bit % 8))).toByte()
                bit++
            }
        }
        put(4, 4)
        put(bytes.size, if (version < 10) 8 else 16)
        for (b in bytes) put(b.toInt() and 0xFF, 8)
        put(0, 4) // end marker; with the 4-bit mode it also completes the last byte
        var pad = 0xEC // the rest alternates between the two fill bytes 0xEC and 0x11
        for (i in bit / 8 until out.size) { out[i] = pad.toByte(); pad = pad xor 0xFD }
        return out
    }

    /** Product of two bytes in the field GF(256) with the reducing polynomial 0x11D. */
    private fun multiply(a: Int, b: Int): Int {
        var x = a
        var y = b
        var product = 0
        while (y != 0) {
            if (y and 1 != 0) product = product xor x
            x = x shl 1
            if (x > 255) x = x xor 0x11D
            y = y shr 1
        }
        return product
    }

    /**
     * The polynomial (x - 1)(x - 2)(x - 4)... with [count] factors, each root twice the one
     * before. Highest power first, without the leading 1.
     */
    private fun generator(count: Int): IntArray {
        val g = IntArray(count)
        g[count - 1] = 1
        var root = 1
        repeat(count) {
            for (i in 0 until count) g[i] = multiply(g[i], root) xor g.getOrElse(i + 1) { 0 }
            root = multiply(root, 2)
        }
        return g
    }

    /** Error correction codewords of one block: the remainder of dividing its data by [g]. */
    private fun errorCorrection(data: ByteArray, from: Int, to: Int, g: IntArray): IntArray {
        val rest = IntArray(g.size)
        for (k in from until to) {
            val factor = (data[k].toInt() and 0xFF) xor rest[0]
            for (i in rest.indices) rest[i] = rest.getOrElse(i + 1) { 0 } xor multiply(g[i], factor)
        }
        return rest
    }

    /** All codewords in their final order: the data split into blocks, each with its error correction. */
    private fun codewords(bytes: ByteArray, version: Int, level: Int): ByteArray {
        val data = dataCodewords(bytes, version, level)
        val blocks = BLOCKS[level][version - 1]
        val ecCount = EC_PER_BLOCK[level][version - 1]
        val shortLength = data.size / blocks
        val shortBlocks = blocks - data.size % blocks // the blocks after these hold one byte more
        val g = generator(ecCount)
        val out = ByteArray(data.size + blocks * ecCount)
        var start = 0
        for (block in 0 until blocks) {
            val length = if (block < shortBlocks) shortLength else shortLength + 1
            // The blocks take turns: first every block's 1st codeword, then every 2nd, and so on.
            // In the last round only the longer blocks still have one. The error correction
            // codewords follow in the same way.
            for (i in 0 until length) {
                val absent = if (i == shortLength) shortBlocks else 0
                out[i * blocks + block - absent] = data[start + i]
            }
            val ec = errorCorrection(data, start, start + length, g)
            for (i in 0 until ecCount) out[data.size + i * blocks + block] = ec[i].toByte()
            start += length
        }
        return out
    }

    private fun build(bytes: ByteArray, version: Int, level: Int): Matrix {
        val size = 17 + 4 * version
        val dark = BooleanArray(size * size)
        val fixed = BooleanArray(size * size) // modules that belong to a pattern, not to the data
        drawPatterns(dark, fixed, version)
        drawData(dark, fixed, size, codewords(bytes, version, level))
        // Try all eight masks and keep the one with the lowest penalty, the first of them on a
        // tie. As in the standard's procedure, the masks are compared before the format and
        // version information is filled in, so those modules still count as light here.
        var best = dark
        var bestMask = 0
        var lowest = Int.MAX_VALUE
        for (mask in 0..7) {
            val trial = masked(dark, fixed, size, mask)
            val score = penalty(trial, size)
            if (score < lowest) { best = trial; bestMask = mask; lowest = score }
        }
        drawInfo(best, version, level, bestMask)
        return Matrix(size, best)
    }

    /** Draws the patterns that every code of this version has and marks all non-data modules in [fixed]. */
    private fun drawPatterns(dark: BooleanArray, fixed: BooleanArray, version: Int) {
        val size = 17 + 4 * version
        fun set(x: Int, y: Int, on: Boolean) { dark[y * size + x] = on; fixed[y * size + x] = true }
        // Finder patterns in three corners: a dark 3 x 3 centre, a light ring, a dark ring, and
        // a light separator ring where it is still inside the code.
        for ((cx, cy) in listOf(3 to 3, size - 4 to 3, 3 to size - 4)) for (dy in -4..4) for (dx in -4..4) {
            val x = cx + dx
            val y = cy + dy
            val ring = max(abs(dx), abs(dy))
            if (x in 0 until size && y in 0 until size) set(x, y, ring != 2 && ring != 4)
        }
        // Alignment patterns: a dark centre, a light ring, a dark ring. So far only the finder
        // corners are marked, and those are the places to leave out.
        val centres = alignmentCentres(version)
        for (cx in centres) for (cy in centres) {
            if (fixed[cy * size + cx]) continue
            for (dy in -2..2) for (dx in -2..2) set(cx + dx, cy + dy, max(abs(dx), abs(dy)) != 1)
        }
        // Timing lines: alternating modules in row 6 and column 6.
        for (i in 8 until size - 8) { set(i, 6, i % 2 == 0); set(6, i, i % 2 == 0) }
        // Keep room for the format information beside the finders and, from version 7 on, for
        // the version information in two 6 x 3 areas. Both are filled in at the end.
        for (i in 0..8) { fixed[8 * size + i] = true; fixed[i * size + 8] = true }
        for (i in 1..8) { fixed[8 * size + size - i] = true; fixed[(size - i) * size + 8] = true }
        if (version >= 7) for (i in 0 until 18) {
            fixed[i / 3 * size + size - 11 + i % 3] = true
            fixed[(size - 11 + i % 3) * size + i / 3] = true
        }
    }

    /**
     * Places the codeword bits. They run through pairs of columns from the right edge to the
     * left, up one pair and down the next, skipping fixed modules. Leftover modules stay light.
     */
    private fun drawData(dark: BooleanArray, fixed: BooleanArray, size: Int, codewords: ByteArray) {
        var bit = 0
        var up = true
        var right = size - 1
        while (right > 0) {
            if (right == 6) right-- // the vertical timing line takes this whole column
            for (step in 0 until size) {
                val y = if (up) size - 1 - step else step
                for (x in right downTo right - 1) {
                    if (fixed[y * size + x]) continue
                    val byte = if (bit < codewords.size * 8) codewords[bit / 8].toInt() else 0
                    dark[y * size + x] = byte shr (7 - bit % 8) and 1 != 0
                    bit++
                }
            }
            up = !up
            right -= 2
        }
    }

    /** A copy of the code with data mask [mask] applied: the mask flips data modules in a fixed pattern. */
    private fun masked(dark: BooleanArray, fixed: BooleanArray, size: Int, mask: Int): BooleanArray {
        val out = dark.copyOf()
        for (y in 0 until size) for (x in 0 until size) {
            val flip = when (mask) {
                0 -> (x + y) % 2 == 0
                1 -> y % 2 == 0
                2 -> x % 3 == 0
                3 -> (x + y) % 3 == 0
                4 -> (x / 3 + y / 2) % 2 == 0
                5 -> x * y % 2 + x * y % 3 == 0
                6 -> (x * y % 2 + x * y % 3) % 2 == 0
                else -> ((x + y) % 2 + x * y % 3) % 2 == 0
            }
            if (flip && !fixed[y * size + x]) out[y * size + x] = !out[y * size + x]
        }
        return out
    }

    /** [value] followed by [count] check bits: the remainder of dividing it by [polynomial]. */
    private fun withCheckBits(value: Int, count: Int, polynomial: Int): Int {
        var rest = value
        repeat(count) { rest = (rest shl 1) xor ((rest shr (count - 1)) * polynomial) }
        return value shl count or rest
    }

    /** Fills in the format information (level and mask) and the version information. */
    private fun drawInfo(m: BooleanArray, version: Int, level: Int, mask: Int) {
        val size = 17 + 4 * version
        // Format: 2 level bits, 3 mask bits and 10 check bits, flipped with the fixed pattern 0x5412.
        val format = withCheckBits(level shl 3 or mask, 10, 0x537) xor 0x5412
        for (i in 0 until 15) {
            val on = format shr i and 1 != 0
            // One copy runs around the top-left finder and steps over the timing lines; the
            // other is split between the top-right and the bottom-left finder.
            if (i < 8) {
                m[(if (i < 6) i else i + 1) * size + 8] = on
                m[8 * size + size - 1 - i] = on
            } else {
                m[8 * size + (if (i < 9) 15 - i else 14 - i)] = on
                m[(size - 15 + i) * size + 8] = on
            }
        }
        m[(size - 8) * size + 8] = true // the one module that is always dark
        if (version < 7) return
        // Version: the 6-bit version number and 12 check bits, once in each of the two areas.
        val bits = withCheckBits(version, 12, 0x1F25)
        for (i in 0 until 18) {
            val on = bits shr i and 1 != 0
            m[i / 3 * size + size - 11 + i % 3] = on
            m[(size - 11 + i % 3) * size + i / 3] = on
        }
    }

    /** How hard a code is to scan, by the four standard rules. Lower is better. */
    private fun penalty(m: BooleanArray, size: Int): Int {
        var total = 0
        var darkCount = 0
        for (i in 0 until size) total += linePenalty(m, size, i * size, 1) + linePenalty(m, size, i, size)
        for (y in 0 until size) for (x in 0 until size) {
            val at = y * size + x
            val on = m[at]
            if (on) darkCount++
            // Rule 2: every 2 x 2 square of one colour costs 3.
            if (x + 1 < size && y + 1 < size &&
                on == m[at + 1] && on == m[at + size] && on == m[at + size + 1]) total += 3
        }
        // Rule 4: 10 for every full 5 % that the share of dark modules is away from 50 %.
        return total + abs(2 * darkCount - size * size) * 10 / (size * size) * 10
    }

    /** Rules 1 and 3 for one row or column: the [size] modules at [start], [start] + [step], ... */
    private fun linePenalty(m: BooleanArray, size: Int, start: Int, step: Int): Int {
        var total = 0
        var run = 0
        var previous = false
        var window = 0 // the last 15 modules as bits; everything outside the code counts as light
        for (k in 0 until size + 4) {
            val on = k < size && m[start + k * step]
            if (k < size) {
                // Rule 1: a run of 5 modules of one colour costs 3, every further module 1 more.
                run = if (k > 0 && on == previous) run + 1 else 1
                if (run == 5) total += 3 else if (run > 5) total++
                previous = on
            }
            // Rule 3: the finder-like sequence dark, light, 3 dark, light, dark (0x5D) with 4
            // light modules before or after it costs 40. Here it sits in the middle of the window.
            window = (window shl 1 or (if (on) 1 else 0)) and 0x7FFF
            if (window shr 4 and 0x7F == 0x5D && (window shr 11 == 0 || window and 0xF == 0)) total += 40
        }
        return total
    }
}

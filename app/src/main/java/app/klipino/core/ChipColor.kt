package app.klipino.core

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * The colours a person can give the chips under the search field: All, Pinned and each folder.
 *
 * A colour is kept as one "#RRGGBB" seed. A chip is never painted in the seed itself: its hue and strength (OKLCH hue and
 * chroma) are set to fixed brightness levels for each theme and state. A label therefore always reads well (far above WCAG AA),
 * whatever was picked, and the chosen chip is always the strong one of its row, as with the app's own green: dark with a white
 * label in the light theme, pale with a dark label in the dark theme. Unchosen chips get a soft tint of the same hue.
 */
object ChipColor {
    /** The colours offered, by name, with their seeds. The name is also the key of its label. */
    val PALETTE = listOf("red" to "#C8443C", "orange" to "#D9772B", "gold" to "#D6B23A", "green" to "#4E9A5B", "teal" to "#2E9A93",
        "blue" to "#3D7BD9", "purple" to "#8A5CC7", "pink" to "#D35C93", "grey" to "#808080")
    /** The chroma of a custom colour at full intensity. More would change no tone: every tone caps its chroma below this or near it. */
    const val MAX_CHROMA = 0.15
    private val HEX = Regex("#[0-9A-Fa-f]{6}")

    /** [value] as a seed ("#RRGGBB", capitals), or null for anything else, which means the chip's default look. */
    fun valid(value: String?): String? = value?.trim()?.takeIf { HEX.matches(it) }?.uppercase()
    /** The palette name of [seed], or null for a custom colour or none. */
    fun name(seed: String?): String? = valid(seed)?.let { s -> PALETTE.firstOrNull { it.second == s }?.first }

    /** The colours of one chip, as 0xAARRGGBB: [fill] and [label] while it is not chosen, [chosenFill] and [chosenLabel] while it is. */
    data class Tones(val fill: Int, val label: Int, val chosenFill: Int, val chosenLabel: Int)

    /**
     * One tone of a chip: the WCAG relative luminance it is set to, and its chroma as a share of the seed's, at most [cap].
     * A null role is plain white.
     */
    private class Role(val luminance: Double, val share: Double, val cap: Double)
    // Unchosen fill, unchosen label, chosen fill, chosen label. Contrast of each label on its fill: light 8.1 and 6.4, dark 7.9 and 8.6.
    private val LIGHT = arrayOf(Role(0.80, 0.30, 0.045), Role(0.055, 0.75, 0.11), Role(0.115, 1.0, 0.14), null)
    private val DARK = arrayOf(Role(0.045, 0.45, 0.05), Role(0.70, 0.35, 0.06), Role(0.52, 0.75, 0.105), Role(0.016, 0.30, 0.04))

    fun tones(seed: String, dark: Boolean): Tones {
        val (_, chroma, hue) = lch(valid(seed) ?: "#808080")
        val roles = if (dark) DARK else LIGHT
        val made = roles.map { role -> if (role == null) WHITE else tone(hue, minOf(chroma * role.share, role.cap), role.luminance) }
        return Tones(made[0], made[1], made[2], made[3])
    }

    /** A custom seed: [hue] in degrees, [intensity] from 0 (grey) to 1, at the lightness where that hue can be most vivid. */
    fun custom(hue: Double, intensity: Double): String {
        val h = ((hue % 360) + 360) % 360
        val lightness = (0..9).map { 0.45 + it * 0.05 }.maxBy { fit(it, 0.4, h) }
        val chroma = fit(lightness, intensity.coerceIn(0.0, 1.0) * MAX_CHROMA, h)
        return hex(lab(lightness, chroma, h))
    }
    /** The hue (degrees) and intensity (0..1) of [seed], as the custom picker shows them. */
    fun hueAndIntensity(seed: String): Pair<Double, Double> = lch(valid(seed) ?: "#808080").let { (_, c, h) -> h to (c / MAX_CHROMA).coerceIn(0.0, 1.0) }

    /** WCAG 2 contrast ratio of two colours, 1 to 21. */
    fun contrast(a: Int, b: Int): Double {
        val x = luminance(a); val y = luminance(b)
        return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05)
    }
    /** WCAG 2 relative luminance of a 0xAARRGGBB colour. */
    fun luminance(color: Int): Double = 0.2126 * linear(color shr 16 and 255) + 0.7152 * linear(color shr 8 and 255) + 0.0722 * linear(color and 255)
    fun hex(color: Int): String = "#%06X".format(color and 0xFFFFFF)

    private const val WHITE = 0xFFFFFFFF.toInt()
    private fun linear(channel: Int): Double = (channel / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
    private fun encode(value: Double): Int {
        val v = value.coerceIn(0.0, 1.0)
        return ((if (v <= 0.0031308) 12.92 * v else 1.055 * v.pow(1 / 2.4) - 0.055) * 255).roundToInt().coerceIn(0, 255)
    }
    private fun hex(rgb: DoubleArray): String = hex(argb(rgb))
    private fun argb(rgb: DoubleArray): Int = (0xFF shl 24) or (encode(rgb[0]) shl 16) or (encode(rgb[1]) shl 8) or encode(rgb[2])

    /** OKLCH lightness, chroma and hue (degrees) of a "#RRGGBB" colour. */
    private fun lch(seed: String): Triple<Double, Double, Double> {
        val v = seed.substring(1).toInt(16)
        val r = linear(v shr 16 and 255); val g = linear(v shr 8 and 255); val b = linear(v and 255)
        val l = cbrt(0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b)
        val m = cbrt(0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b)
        val s = cbrt(0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b)
        val lightness = 0.2104542553 * l + 0.7936177850 * m - 0.0040720468 * s
        val a = 1.9779984951 * l - 2.4285922050 * m + 0.4505937099 * s
        val bb = 0.0259040371 * l + 0.7827717662 * m - 0.8086757660 * s
        val chroma = hypot(a, bb)
        return Triple(lightness, chroma, if (chroma < 1e-6) 0.0 else (Math.toDegrees(atan2(bb, a)) + 360) % 360)
    }
    /** Linear sRGB of an OKLCH colour; may lie outside 0..1. */
    private fun lab(lightness: Double, chroma: Double, hue: Double): DoubleArray {
        val a = chroma * cos(Math.toRadians(hue)); val b = chroma * sin(Math.toRadians(hue))
        val l = (lightness + 0.3963377774 * a + 0.2158037573 * b).pow(3)
        val m = (lightness - 0.1055613458 * a - 0.0638541728 * b).pow(3)
        val s = (lightness - 0.0894841775 * a - 1.2914855480 * b).pow(3)
        return doubleArrayOf(4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
            -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
            -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s)
    }
    private fun inGamut(rgb: DoubleArray) = rgb.all { it >= -1e-7 && it <= 1 + 1e-7 }
    /** [chroma], or the most of it that a screen can show at [lightness] and [hue]. */
    private fun fit(lightness: Double, chroma: Double, hue: Double): Double {
        if (inGamut(lab(lightness, chroma, hue))) return chroma
        var low = 0.0; var high = chroma
        repeat(24) { val mid = (low + high) / 2; if (inGamut(lab(lightness, mid, hue))) low = mid else high = mid }
        return low
    }
    private fun luminance(rgb: DoubleArray) = 0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]
    /** The colour of [hue] and up to [chroma] whose relative luminance is [target]: the lightness is searched, the chroma kept on screen. */
    private fun tone(hue: Double, chroma: Double, target: Double): Int {
        var low = 0.0; var high = 1.0
        repeat(32) {
            val mid = (low + high) / 2
            if (luminance(lab(mid, fit(mid, chroma, hue), hue)) < target) low = mid else high = mid
        }
        val lightness = (low + high) / 2
        return argb(lab(lightness, fit(lightness, chroma, hue), hue))
    }
}

/**
 * Chip colours as a backup carries them: All, Pinned, and folders by the name the folder has. A colour that is not set is
 * left out; a missing set restores as no change.
 */
data class ChipColorSet(val all: String? = null, val pinned: String? = null, val folders: Map<String, String> = emptyMap()) {
    val isEmpty get() = all == null && pinned == null && folders.isEmpty()

    /**
     * What a restore of this set writes, by key, where the colours on the phone are [stored]. A restore adds to what is there
     * and never takes away, so a chip that already has a colour keeps it.
     */
    fun restoreInto(stored: (String) -> String?): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        fun take(key: String, seed: String?) { val value = ChipColor.valid(seed) ?: return; if (ChipColor.valid(stored(key)) == null && key !in out) out[key] = value }
        take(ALL, all); take(PINNED, pinned)
        folders.forEach { (name, seed) -> take(folderKey(name), seed) }
        return out
    }

    companion object {
        const val ALL = "all"
        const val PINNED = "pinned"
        /** The key of a folder's colour: its name without regard to capitals, as the list of folders does not tell them apart. */
        fun folderKey(name: String) = "folder:" + foldCase(name)
        /** The colours a backup of entries in [folders] carries, out of the [stored] ones: All, Pinned and those folders, each once. */
        fun of(stored: (String) -> String?, folders: Collection<String>): ChipColorSet {
            val named = LinkedHashMap<String, String>()
            val seen = HashSet<String>()
            folders.forEach { name -> if (seen.add(folderKey(name))) ChipColor.valid(stored(folderKey(name)))?.let { named[name] = it } }
            return ChipColorSet(ChipColor.valid(stored(ALL)), ChipColor.valid(stored(PINNED)), named)
        }
    }
}

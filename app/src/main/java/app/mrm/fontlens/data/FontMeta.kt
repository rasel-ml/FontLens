package app.mrm.fontlens.data

/**
 * Sorted, merged, inclusive codepoint ranges stored flat as [s0, e0, s1, e1, ...].
 *
 * Replaces the old `List<Int>` of up to 10 000 boxed codepoints per font: far smaller in memory
 * and in the JSON cache, and [contains] is a binary search so nothing has to build a HashSet.
 *
 * Pure Kotlin (no Android imports) so it can be unit-tested on the JVM.
 */
class CharCoverage(val ranges: IntArray = IntArray(0)) {

    @Transient private var cachedSize = -1

    /** Number of codepoints covered. */
    val size: Int
        get() {
            var s = cachedSize
            if (s < 0) {
                s = 0
                var i = 0
                while (i < ranges.size) { s += ranges[i + 1] - ranges[i] + 1; i += 2 }
                cachedSize = s
            }
            return s
        }

    val isEmpty: Boolean get() = ranges.isEmpty()

    fun contains(cp: Int): Boolean {
        var lo = 0
        var hi = ranges.size / 2 - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            when {
                cp < ranges[mid * 2]     -> hi = mid - 1
                cp > ranges[mid * 2 + 1] -> lo = mid + 1
                else                     -> return true
            }
        }
        return false
    }

    /** How many codepoints of [range] are covered. */
    fun countIn(range: IntRange): Int {
        var n = 0
        var i = 0
        while (i < ranges.size) {
            val s = maxOf(ranges[i], range.first)
            val e = minOf(ranges[i + 1], range.last)
            if (e >= s) n += e - s + 1
            i += 2
        }
        return n
    }

    /** Covered codepoints inside [range], ascending. */
    fun codepointsIn(range: IntRange): List<Int> {
        val out = ArrayList<Int>()
        var i = 0
        while (i < ranges.size) {
            val s = maxOf(ranges[i], range.first)
            val e = minOf(ranges[i + 1], range.last)
            for (c in s..e) out.add(c)
            i += 2
        }
        return out
    }

    /** A copy without the code points in [excluded]. */
    fun without(excluded: Set<Int>): CharCoverage {
        if (excluded.isEmpty()) return this
        val b = Builder()
        var i = 0
        while (i < ranges.size) {
            val last = ranges[i + 1]
            var start = -1
            for (c in ranges[i]..last) {
                if (c in excluded) { if (start >= 0) { b.add(start, c - 1); start = -1 } }
                else if (start < 0) start = c
            }
            if (start >= 0) b.add(start, last)
            i += 2
        }
        return b.build()
    }

    /** All covered codepoints ascending (can be large; avoid in hot paths). */
    fun toList(): List<Int> = codepointsIn(0..0x10FFFF)

    override fun equals(other: Any?) = other is CharCoverage && ranges.contentEquals(other.ranges)
    override fun hashCode() = ranges.contentHashCode()

    /** Collects ranges in any order and merges them. */
    class Builder {
        private var data = IntArray(64)
        private var n = 0

        fun add(start: Int, end: Int) {
            if (end < start) return
            if (n + 2 > data.size) data = data.copyOf(data.size * 2)
            data[n++] = start; data[n++] = end
        }

        fun add(cp: Int) = add(cp, cp)

        fun build(): CharCoverage {
            if (n == 0) return CharCoverage()
            val pairs = n / 2
            val idx = (0 until pairs).sortedBy { data[it * 2] }
            val out = IntArray(n)
            var m = 0
            for (k in idx) {
                val s = data[k * 2]; val e = data[k * 2 + 1]
                if (m > 0 && s <= out[m - 1] + 1) {
                    if (e > out[m - 1]) out[m - 1] = e
                } else {
                    out[m++] = s; out[m++] = e
                }
            }
            return CharCoverage(out.copyOf(m))
        }
    }

    companion object {
        fun fromCodepoints(cps: Collection<Int>): CharCoverage {
            val b = Builder()
            for (c in cps) b.add(c)
            return b.build()
        }
    }
}

/** Metadata parsed from a font file. All fields have defaults so Gson can use the no-arg constructor. */
data class FontMeta(
    val family: String = "",
    val subfamily: String = "",
    val fullName: String = "",
    val version: String = "",
    val postscript: String = "",
    val manufacturer: String = "",
    val designer: String = "",
    val description: String = "",
    val trademark: String = "",
    val license: String = "",
    val licenseURL: String = "",
    val vendorURL: String = "",
    val designerURL: String = "",
    val sampleText: String = "",
    val numGlyphs: Int = 0,
    val weight: Int = 400,
    val weightName: String = "Regular",
    val unitsPerEm: Int = 1000,
    val italicAngle: Float = 0f,
    val isFixedPitch: Boolean = false,
    val boldSupport: Boolean = false,
    val italicSupport: Boolean = false,
    val condensedSupport: Boolean = false,
    val extendedSupport: Boolean = false,
    val tables: List<String> = emptyList(),
    val coverage: CharCoverage = CharCoverage(),
    val scriptCodes: List<String> = emptyList(),
    val isAnsiLegacy: Boolean = false
)

/** Editable text fields of [FontMeta], in display order: key -> English label. Single source for all screens. */
val META_FIELDS: List<Pair<String, String>> = listOf(
    "family"       to "Family",
    "subfamily"    to "Subfamily",
    "fullName"     to "Full Name",
    "version"      to "Version",
    "postscript"   to "PostScript",
    "manufacturer" to "Manufacturer",
    "designer"     to "Designer",
    "description"  to "Description",
    "trademark"    to "Trademark",
    "license"      to "License",
    "licenseURL"   to "License URL",
    "vendorURL"    to "Vendor URL",
    "designerURL"  to "Designer URL",
    "sampleText"   to "Sample Text"
)

fun FontMeta.fieldValue(key: String): String = when (key) {
    "family" -> family; "subfamily" -> subfamily; "fullName" -> fullName
    "version" -> version; "postscript" -> postscript; "manufacturer" -> manufacturer
    "designer" -> designer; "description" -> description; "trademark" -> trademark
    "license" -> license; "licenseURL" -> licenseURL; "vendorURL" -> vendorURL
    "designerURL" -> designerURL; "sampleText" -> sampleText
    else -> ""
}

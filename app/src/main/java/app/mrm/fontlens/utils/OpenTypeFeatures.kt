package app.mrm.fontlens.utils

/** Groups of OpenType features shown in the Glyph and Info screens (Unicode and Combining come from the cmap). */
enum class FeatureCategory {
    LIGATURES, CONJUNCTS, ALTERNATES, SWASHES, SMALL_CAPS, CONTEXTUAL, OTHER;

    companion object {
        private val SS = Regex("ss(0[1-9]|1[0-9]|20)")
        private val CV = Regex("cv(0[1-9]|[1-9][0-9])")

        /** Indic (and Khmer) shaping features that build conjuncts, half forms and vowel-sign ligatures. */
        private val CONJUNCT_TAGS = setOf("akhn", "cjct", "pres", "psts", "blws", "abvs", "vatu", "pstf", "half", "blwf", "rphf", "haln", "pref", "rkrf", "cfar")
        private val OTHER_TAGS = setOf(
            "onum", "lnum", "pnum", "tnum", "zero", "sups", "subs", "sinf", "ordn", "numr", "dnom", "frac",
            "case", "hist", "titl", "nalt", "ornm", "cpsp", "nukt", "hwid", "fwid", "pwid", "twid", "qwid",
            "jp78", "jp83", "jp90", "jp04", "smpl", "trad", "expt", "nlck", "hojo", "ruby", "mgrk"
        )

        fun of(tag: String): FeatureCategory? = when (tag) {
            "liga", "clig", "dlig", "hlig", "rlig" -> LIGATURES
            "smcp", "c2sc", "pcap", "c2pc" -> SMALL_CAPS
            "swsh", "cswh" -> SWASHES
            "salt" -> ALTERNATES
            "calt", "rclt" -> CONTEXTUAL
            else -> when {
                tag in CONJUNCT_TAGS -> CONJUNCTS
                SS.matches(tag) || CV.matches(tag) -> ALTERNATES
                tag in OTHER_TAGS -> OTHER
                else -> null
            }
        }
    }
}

/**
 * One previewable substitution: typing [input] with feature [tag] on gives the glyph. [alt] is the 1-based
 * alternate to request when the feature offers several ([altCount] > 1), otherwise 1. [alt] is 0 for conjuncts, which
 * form through the script's normal shaping and need no feature switched on.
 */
class FeatureEntry(val input: String, val tag: String, val alt: Int, val altCount: Int)

class FeatureCategoryResult(
    val category: FeatureCategory,
    /** Substitutions the font declares in this category (previewable or not). */
    val total: Int,
    /** Feature tag → substitutions, e.g. liga=30, dlig=12. */
    val tagCounts: Map<String, Int>,
    val entries: List<FeatureEntry>
)

class FontFeatures(
    val gsubTags: List<String>,
    val gposTags: List<String>,
    val categories: Map<FeatureCategory, FeatureCategoryResult>,
    val combiningMarks: List<Int>,
    /** Glyphs that no character maps to (alternates, ligature pieces, components). */
    val unencodedGlyphs: Int,
    /** Glyphs without any outline, excluding whitespace and formatting characters (see [EmptyGlyphs]). */
    val empty: EmptyGlyphInfo = EmptyGlyphInfo(0, emptySet())
) {
    val isEmpty get() = gsubTags.isEmpty() && gposTags.isEmpty() && combiningMarks.isEmpty()
}

/**
 * Reads GSUB/GPOS/cmap to find what a font offers beyond plain characters. Detection follows what the font declares
 * (feature tags and the substitutions behind them). Contextual rules are only counted, not enumerated.
 */
object OpenTypeFeatures {

    private const val MAX_ENTRIES_PER_LOOKUP = 6000
    private const val MAX_ALTERNATES = 8
    private const val ALT_NONE = 1

    internal fun u16(b: ByteArray, o: Int): Int =
        if (o < 0 || o + 2 > b.size) throw IndexOutOfBoundsException() else ((b[o].toInt() and 0xFF) shl 8) or (b[o + 1].toInt() and 0xFF)

    private fun s16(b: ByteArray, o: Int): Int = u16(b, o).toShort().toInt()

    internal fun u32(b: ByteArray, o: Int): Long =
        if (o < 0 || o + 4 > b.size) throw IndexOutOfBoundsException()
        else ((u16(b, o).toLong() shl 16) or u16(b, o + 2).toLong())

    fun parse(src: FontSource): FontFeatures? = try { parseUnsafe(src) } catch (_: Exception) { null }

    private fun parseUnsafe(src: FontSource): FontFeatures? {
        val tables = FontParser.readDirectory(src) ?: return null
        fun bytes(tag: String) = tables[tag]?.let { src.read(it.offset, it.length) }

        val cmap = bytes("cmap")?.let { readCmap(it) } ?: Cmap(emptyMap(), IntArray(0), 0)
        val numGlyphs = bytes("maxp")?.takeIf { it.size >= 6 }?.let { u16(it, 4) } ?: 0
        val unencoded = if (cmap.mappedGlyphs == 0 || numGlyphs == 0) 0 else (numGlyphs - 1 - cmap.mappedGlyphs).coerceAtLeast(0)

        val marks = cmap.codepoints.filter {
            when (Character.getType(it).toByte()) {
                Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK -> true
                else -> false
            }
        }

        val gsub = bytes("GSUB")
        val gpos = bytes("GPOS")
        val gsubTags = gsub?.let { featureTags(it) } ?: emptyList()
        val gposTags = gpos?.let { featureTags(it) } ?: emptyList()
        val categories = if (gsub != null) readCategories(gsub, cmap.glyphToCp) else emptyMap()

        val empty = try { EmptyGlyphs.analyse(src, tables, cmap, gsub, numGlyphs) } catch (_: Exception) { EmptyGlyphInfo(0, emptySet()) }
        return FontFeatures(gsubTags.distinct().sorted(), gposTags.distinct().sorted(), categories, marks, unencoded, empty)
    }

    // ── cmap ────────────────────────────────────────────────────────────────

    internal class Cmap(val glyphToCp: Map<Int, Int>, val codepoints: IntArray, val mappedGlyphs: Int, val cpToGid: Map<Int, Int> = emptyMap())

    private fun isPrivateUse(cp: Int) = cp in 0xE000..0xF8FF || cp >= 0xF0000

    internal fun readCmap(t: ByteArray): Cmap {
        val cpToGid = java.util.TreeMap<Int, Int>()
        val n = u16(t, 2)
        for (i in 0 until n) {
            val platform = u16(t, 4 + 8 * i)
            val enc = u16(t, 6 + 8 * i)
            val off = u32(t, 8 + 8 * i).toInt()
            val unicode = platform == 0 || (platform == 3 && (enc == 1 || enc == 10))
            if (!unicode || off < 0 || off + 4 > t.size) continue
            try {
                when (u16(t, off)) {
                    4 -> readFormat4(t, off, cpToGid)
                    12 -> readFormat12(t, off, cpToGid)
                }
            } catch (_: Exception) { /* a broken subtable must not hide the others */ }
        }
        val glyphToCp = HashMap<Int, Int>()
        for ((cp, gid) in cpToGid) {                       // ascending: lowest code point wins, PUA only as a last resort
            val prev = glyphToCp[gid]
            if (prev == null || (isPrivateUse(prev) && !isPrivateUse(cp))) glyphToCp[gid] = cp
        }
        return Cmap(glyphToCp, cpToGid.keys.toIntArray(), glyphToCp.size, cpToGid)
    }

    private fun readFormat4(t: ByteArray, base: Int, out: MutableMap<Int, Int>) {
        val segCount = u16(t, base + 6) / 2
        val endO = base + 14
        val startO = endO + 2 * segCount + 2
        val deltaO = startO + 2 * segCount
        val rangeO = deltaO + 2 * segCount
        for (s in 0 until segCount) {
            val end = u16(t, endO + 2 * s); val start = u16(t, startO + 2 * s)
            val delta = u16(t, deltaO + 2 * s); val ro = u16(t, rangeO + 2 * s)
            if (start > end) continue
            for (c in start..end) {
                if (c == 0xFFFF) continue
                var gid: Int
                if (ro == 0) gid = (c + delta) and 0xFFFF
                else {
                    val addr = rangeO + 2 * s + ro + 2 * (c - start)
                    if (addr + 2 > t.size) continue
                    gid = u16(t, addr)
                    if (gid != 0) gid = (gid + delta) and 0xFFFF
                }
                if (gid != 0) out[c] = gid
            }
        }
    }

    private fun readFormat12(t: ByteArray, base: Int, out: MutableMap<Int, Int>) {
        val groups = u32(t, base + 12).toInt()
        for (g in 0 until groups.coerceAtMost(200_000)) {
            val o = base + 16 + 12 * g
            val start = u32(t, o).toInt(); val end = u32(t, o + 4).toInt(); val gid0 = u32(t, o + 8).toInt()
            if (start < 0 || end < start || end > 0x10FFFF || end - start > 0x10FFFF) continue
            for (c in start..end) { val gid = gid0 + (c - start); if (gid != 0) out[c] = gid }
        }
    }

    // ── GSUB / GPOS common structures ───────────────────────────────────────

    private class FeatureRecord(val tag: String, val lookups: List<Int>)

    private fun readFeatures(t: ByteArray): List<FeatureRecord> {
        if (t.size < 10) return emptyList()
        val fl = u16(t, 6)
        if (fl == 0) return emptyList()
        val count = u16(t, fl)
        val list = ArrayList<FeatureRecord>(count)
        for (i in 0 until count) {
            val rec = fl + 2 + 6 * i
            val tag = String(t, rec, 4, Charsets.ISO_8859_1)
            val ft = fl + u16(t, rec + 4)
            val n = u16(t, ft + 2)
            list.add(FeatureRecord(tag, (0 until n).map { u16(t, ft + 4 + 2 * it) }))
        }
        return list
    }

    private fun featureTags(t: ByteArray): List<String> = try { readFeatures(t).map { it.tag } } catch (_: Exception) { emptyList() }

    private fun coverage(t: ByteArray, pos: Int): IntArray {
        val out = ArrayList<Int>()
        when (u16(t, pos)) {
            1 -> { val n = u16(t, pos + 2); for (i in 0 until n) out.add(u16(t, pos + 4 + 2 * i)) }
            2 -> {
                val n = u16(t, pos + 2)
                for (i in 0 until n) {
                    val o = pos + 4 + 6 * i
                    for (g in u16(t, o)..u16(t, o + 2)) { out.add(g); if (out.size > 70_000) return out.toIntArray() }
                }
            }
        }
        return out.toIntArray()
    }

    /** What one lookup declares: how many substitutions/rules, and the ones we can show as characters. */
    internal class LookupInfo(val count: Int, val rules: Int, val subs: List<Sub>)

    /** [inputs] are glyph ids; [alt] is 1-based; [altCount] how many alternates the input has. */
    internal class Sub(val inputs: IntArray, val output: Int, val alt: Int, val altCount: Int)

    internal fun readLookup(t: ByteArray, ll: Int, index: Int): LookupInfo {
        val lookup = ll + u16(t, ll + 2 + 2 * index)
        val type = u16(t, lookup)
        val subCount = u16(t, lookup + 4)
        var count = 0; var rules = 0
        val subs = ArrayList<Sub>()
        for (k in 0 until subCount) {
            var st = lookup + u16(t, lookup + 6 + 2 * k)
            var stype = type
            if (stype == 7) {                                     // extension: unwrap
                stype = u16(t, st + 2)
                st += u32(t, st + 4).toInt()
            }
            try {
                when (stype) {
                    1 -> count += single(t, st, subs)
                    2 -> count += u16(t, st + 4)
                    3 -> count += alternates(t, st, subs)
                    4 -> count += ligatures(t, st, subs)
                    5 -> rules += contextRules(t, st, chained = false)
                    6 -> rules += contextRules(t, st, chained = true)
                    8 -> rules += reverseRules(t, st)
                }
            } catch (_: Exception) { /* skip a damaged subtable */ }
        }
        return LookupInfo(count, rules, subs)
    }

    private fun single(t: ByteArray, st: Int, subs: MutableList<Sub>): Int {
        val cov = coverage(t, st + u16(t, st + 2))
        val format = u16(t, st)
        for ((i, g) in cov.withIndex()) {
            if (subs.size >= MAX_ENTRIES_PER_LOOKUP) break
            val out = if (format == 1) (g + s16(t, st + 4)) and 0xFFFF else u16(t, st + 6 + 2 * i)
            subs.add(Sub(intArrayOf(g), out, ALT_NONE, 1))
        }
        return cov.size
    }

    private fun alternates(t: ByteArray, st: Int, subs: MutableList<Sub>): Int {
        val cov = coverage(t, st + u16(t, st + 2))
        val n = u16(t, st + 4)
        val sets = minOf(n, cov.size)
        for (i in 0 until sets) {
            if (subs.size >= MAX_ENTRIES_PER_LOOKUP) break
            val set = st + u16(t, st + 6 + 2 * i)
            val alts = u16(t, set)
            for (a in 1..minOf(alts, MAX_ALTERNATES)) subs.add(Sub(intArrayOf(cov[i]), u16(t, set + 2 * a), a, alts))
        }
        return sets
    }

    private fun ligatures(t: ByteArray, st: Int, subs: MutableList<Sub>): Int {
        val cov = coverage(t, st + u16(t, st + 2))
        val setCount = u16(t, st + 4)
        var total = 0
        for (i in 0 until minOf(setCount, cov.size)) {
            val set = st + u16(t, st + 6 + 2 * i)
            val ligs = u16(t, set)
            for (j in 0 until ligs) {
                val lig = set + u16(t, set + 2 + 2 * j)
                val comps = u16(t, lig + 2)
                total++
                if (comps < 2 || subs.size >= MAX_ENTRIES_PER_LOOKUP) continue
                val inputs = IntArray(comps) { if (it == 0) cov[i] else u16(t, lig + 4 + 2 * (it - 1)) }
                subs.add(Sub(inputs, u16(t, lig), ALT_NONE, 1))
            }
        }
        return total
    }

    private fun contextRules(t: ByteArray, st: Int, chained: Boolean): Int {
        return when (u16(t, st)) {
            1, 2 -> {
                // format 1: set offsets at +4 (+6 for format 2, which has a classDef offset first)
                val fmt = u16(t, st)
                val countAt = if (fmt == 1) st + 4 else if (chained) st + 10 else st + 6
                val sets = u16(t, countAt)
                var total = 0
                for (i in 0 until sets) {
                    val o = u16(t, countAt + 2 + 2 * i)
                    if (o != 0) total += u16(t, st + o)
                }
                total
            }
            3 -> 1
            else -> 0
        }
    }

    private fun reverseRules(t: ByteArray, st: Int): Int {
        val back = u16(t, st + 4)
        val ahead = u16(t, st + 6 + 2 * back)
        return u16(t, st + 8 + 2 * back + 2 * ahead)
    }

    // ── categories ──────────────────────────────────────────────────────────

    private fun readCategories(t: ByteArray, g2c: Map<Int, Int>): Map<FeatureCategory, FeatureCategoryResult> {
        if (t.size < 10) return emptyMap()
        val ll = u16(t, 8)
        if (ll == 0) return emptyMap()
        val lookupCount = u16(t, ll)

        val lookupsByTag = LinkedHashMap<String, LinkedHashSet<Int>>()
        for (f in readFeatures(t)) {
            if (FeatureCategory.of(f.tag) == null) continue
            lookupsByTag.getOrPut(f.tag) { LinkedHashSet() }.addAll(f.lookups.filter { it < lookupCount })
        }
        val memo = HashMap<Int, LookupInfo?>()
        fun lookup(i: Int) = memo.getOrPut(i) { try { readLookup(t, ll, i) } catch (_: Exception) { null } }

        val total = HashMap<FeatureCategory, Int>()
        val tagCounts = HashMap<FeatureCategory, LinkedHashMap<String, Int>>()
        val entries = HashMap<FeatureCategory, MutableList<FeatureEntry>>()
        val seen = HashSet<String>()
        val conjunctSubs = ArrayList<Pair<String, Sub>>()

        fun text(cps: List<Int>): String = StringBuilder().also { sb -> cps.forEach { sb.appendCodePoint(it) } }.toString()

        for ((tag, lookups) in lookupsByTag.toSortedMap()) {
            val cat = FeatureCategory.of(tag)!!
            var tagTotal = 0
            for (li in lookups) {
                val info = lookup(li) ?: continue
                tagTotal += info.count + if (cat == FeatureCategory.CONTEXTUAL) info.rules else 0
                for (s in info.subs) {
                    if (cat == FeatureCategory.CONJUNCTS) { conjunctSubs.add(tag to s); continue }
                    if (!s.inputs.all { it in g2c }) continue            // an input without a character cannot be typed
                    val input = text(s.inputs.map { g2c.getValue(it) })
                    if (seen.add("$tag|$input|${s.alt}"))
                        entries.getOrPut(cat) { ArrayList() }.add(FeatureEntry(input, tag, s.alt, s.altCount))
                }
            }
            if (tagTotal > 0) {
                total[cat] = (total[cat] ?: 0) + tagTotal
                tagCounts.getOrPut(cat) { LinkedHashMap() }[tag] = tagTotal
            }
        }

        if (conjunctSubs.isNotEmpty()) {
            // Indic fonts build conjuncts in steps (consonant + virama -> half form, half form + consonant -> ligature),
            // so intermediate glyphs have no character. Resolve every glyph to the characters that produce it.
            val chars = HashMap<Int, List<Int>>()
            g2c.forEach { (g, cp) -> chars[g] = listOf(cp) }
            repeat(8) {
                var changed = false
                for ((_, s) in conjunctSubs) {
                    if (s.output in chars || !s.inputs.all { it in chars }) continue
                    chars[s.output] = s.inputs.flatMap { chars.getValue(it) }
                    changed = true
                }
                if (!changed) return@repeat
            }
            for ((tag, s) in conjunctSubs) {
                if (s.inputs.size < 2 || !s.inputs.all { it in chars }) continue
                val cps = s.inputs.flatMap { chars.getValue(it) }.toMutableList()
                if (Character.getType(cps[0]).toByte().let { it == Character.NON_SPACING_MARK || it == Character.COMBINING_SPACING_MARK })
                    cps.add(0, 0x25CC)                                    // a lone sign needs a base to be drawn on
                val input = text(cps)
                if (seen.add("conj|$input")) entries.getOrPut(FeatureCategory.CONJUNCTS) { ArrayList() }.add(FeatureEntry(input, tag, 0, 1))
            }
        }
        return FeatureCategory.values().filter { it in total }.associateWith {
            FeatureCategoryResult(it, total.getValue(it), tagCounts.getValue(it), entries[it].orEmpty())
        }
    }
}

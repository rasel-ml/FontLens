package app.mrm.fontlens.utils

/** Glyphs with no outline. [count] covers every glyph (encoded or not); [codepoints] are the characters that map to one. */
class EmptyGlyphInfo(
    val count: Int,
    val codepoints: Set<Int>,
    /** Whitespace / formatting glyphs (by character, drawn or not) and their GSUB variants. */
    val whitespaceCount: Int = 0,
    val whitespaceCodepoints: Set<Int> = emptySet()
)

/**
 * Finds glyphs that draw nothing, by looking at the outline data itself: `glyf`/`loca` for TrueType, the charstrings for
 * CFF/CFF2. Whitespace and formatting characters (spaces, ZWSP/ZWJ/ZWNJ, NNBSP, default-ignorables, …) are blank on
 * purpose and are never reported, nor are glyphs that GSUB derives from them (e.g. `space` -> `space.fwid`).
 * The same result feeds the Glyph Map filter and the "Empty glyph" count in Font Info.
 */
object EmptyGlyphs {

    private val NONE = EmptyGlyphInfo(0, emptySet())

    private val IGNORABLE = arrayOf(
        0x00AD..0x00AD, 0x034F..0x034F, 0x061C..0x061C, 0x115F..0x1160, 0x17B4..0x17B5, 0x180B..0x180F,
        0x200B..0x200F, 0x202A..0x202E, 0x2060..0x206F, 0x3164..0x3164, 0xFE00..0xFE0F, 0xFEFF..0xFEFF,
        0xFFA0..0xFFA0, 0xFFF0..0xFFF8, 0x1BCA0..0x1BCA3, 0x1D173..0x1D17A, 0xE0000..0xE0FFF
    )

    /** Blank by design: spaces, separators, controls, format characters, default-ignorables, the Braille blank. */
    fun isIntentionallyBlank(cp: Int): Boolean {
        if (cp == 0x2800) return true
        when (Character.getType(cp).toByte()) {
            Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR,
            Character.CONTROL, Character.FORMAT -> return true
        }
        if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) return true
        return IGNORABLE.any { cp in it }
    }

    internal fun analyse(src: FontSource, tables: Map<String, FontParser.Table>, cmap: OpenTypeFeatures.Cmap, gsub: ByteArray?, numGlyphs: Int): EmptyGlyphInfo {
        if (numGlyphs <= 1) return NONE

        // Whitespace/format glyphs are decided by the character they encode (and GSUB variants of them), outline or not.
        val intentional = BooleanArray(numGlyphs)
        val wsCps = HashSet<Int>()
        for ((cp, gid) in cmap.cpToGid) if (gid in intentional.indices && isIntentionallyBlank(cp)) { intentional[gid] = true; wsCps.add(cp) }
        if (gsub != null) propagate(gsub, intentional)
        intentional[0] = false
        val wsCount = intentional.count { it }

        // Colour / bitmap fonts draw their glyphs without outlines (emoji!). We cannot tell which, so report no empties.
        if (listOf("CBDT", "CBLC", "sbix", "EBDT", "EBLC", "SVG ").any { it in tables }) return EmptyGlyphInfo(0, emptySet(), wsCount, wsCps)

        fun bytes(tag: String) = tables[tag]?.let { src.read(it.offset, it.length) }
        val blank = outlineBlank(src, tables, ::bytes, numGlyphs) ?: return EmptyGlyphInfo(0, emptySet(), wsCount, wsCps)

        // Colour-layer fonts (COLR) put the drawing on other glyphs.
        bytes("COLR")?.let { colored(it).forEach { g -> if (g in blank.indices) blank[g] = false } }

        var count = 0
        for (g in 1 until numGlyphs) if (blank[g] && !intentional[g]) count++      // glyph 0 is .notdef
        val cps = HashSet<Int>()
        for ((cp, gid) in cmap.cpToGid) {
            if (gid in 1 until numGlyphs && blank[gid] && !intentional[gid] && !isIntentionallyBlank(cp)) cps.add(cp)
        }
        return EmptyGlyphInfo(count, cps, wsCount, wsCps)
    }

    /** Whitespace stays whitespace through single/alternate substitutions (fwid, locl, …). */
    private fun propagate(gsub: ByteArray, flag: BooleanArray) {
        try {
            val ll = OpenTypeFeatures.u16(gsub, 8)
            if (ll == 0) return
            val infos = (0 until OpenTypeFeatures.u16(gsub, ll)).mapNotNull { try { OpenTypeFeatures.readLookup(gsub, ll, it) } catch (_: Exception) { null } }
            repeat(3) {
                var changed = false
                for (info in infos) for (s in info.subs) {
                    if (s.inputs.size == 1 && s.inputs[0] in flag.indices && flag[s.inputs[0]] && s.output in flag.indices && !flag[s.output]) {
                        flag[s.output] = true; changed = true
                    }
                }
                if (!changed) return
            }
        } catch (_: Exception) { /* partial propagation is fine */ }
    }

    // ── outlines ────────────────────────────────────────────────────────────

    private fun outlineBlank(src: FontSource, tables: Map<String, FontParser.Table>, bytes: (String) -> ByteArray?, n: Int): BooleanArray? {
        val glyf = tables["glyf"]; val loca = bytes("loca"); val head = bytes("head")
        if (glyf != null && loca != null && head != null && head.size >= 54) {
            val long = OpenTypeFeatures.u16(head, 50) != 0
            val entry = if (long) 4 else 2
            if (loca.size < (n + 1) * entry) return null
            fun off(i: Int): Long = if (long) OpenTypeFeatures.u32(loca, i * 4) else OpenTypeFeatures.u16(loca, i * 2) * 2L
            val blank = BooleanArray(n)
            for (g in 0 until n) {
                val len = off(g + 1) - off(g)
                blank[g] = when {
                    len < 0 -> false
                    len == 0L -> true
                    len <= 14 -> src.read(glyf.offset + off(g), 2)?.let { OpenTypeFeatures.u16(it, 0) == 0 } ?: false   // header only: 0 contours
                    else -> false
                }
            }
            return blank
        }
        bytes("CFF ")?.let { return cffBlank(it, false, n) }
        bytes("CFF2")?.let { return cffBlank(it, true, n) }
        return null
    }

    private class Index(val count: Int, val offsetsAt: Int, val offSize: Int, val dataBase: Int, val end: Int) {
        fun range(t: ByteArray, i: Int): IntRange {
            fun o(k: Int): Int { var v = 0; for (b in 0 until offSize) v = (v shl 8) or (t[offsetsAt + k * offSize + b].toInt() and 0xFF); return v }
            return (dataBase + o(i))..(dataBase + o(i + 1) - 1)
        }
    }

    private fun readIndex(t: ByteArray, pos: Int, cff2: Boolean): Index {
        val count = if (cff2) OpenTypeFeatures.u32(t, pos).toInt() else OpenTypeFeatures.u16(t, pos)
        val head = if (cff2) 4 else 2
        if (count == 0) return Index(0, pos + head, 1, pos + head, pos + head)
        val offSize = t[pos + head].toInt() and 0xFF
        val offsetsAt = pos + head + 1
        val dataBase = offsetsAt + (count + 1) * offSize - 1
        var last = 0
        for (b in 0 until offSize) last = (last shl 8) or (t[offsetsAt + count * offSize + b].toInt() and 0xFF)
        return Index(count, offsetsAt, offSize, dataBase, dataBase + last)
    }

    /** CharStrings offset (operator 17) from a Top DICT slice, or -1. */
    private fun charStringsOffset(t: ByteArray, from: Int, to: Int): Int {
        var i = from
        var last = 0L
        while (i < to) {
            val b = t[i].toInt() and 0xFF
            when {
                b == 28 -> { last = OpenTypeFeatures.u16(t, i + 1).toShort().toLong(); i += 3 }
                b == 29 -> { last = OpenTypeFeatures.u32(t, i + 1).toInt().toLong(); i += 5 }
                b == 30 -> { i++; while (i < to) { val x = t[i++].toInt() and 0xFF; if ((x and 0x0F) == 0x0F || (x shr 4) == 0x0F) break } }
                b in 32..246 -> { last = (b - 139).toLong(); i++ }
                b in 247..250 -> { last = ((b - 247) * 256 + (t[i + 1].toInt() and 0xFF) + 108).toLong(); i += 2 }
                b in 251..254 -> { last = (-(b - 251) * 256 - (t[i + 1].toInt() and 0xFF) - 108).toLong(); i += 2 }
                b == 12 -> i += 2
                else -> { if (b == 17) return last.toInt(); i++ }
            }
        }
        return -1
    }

    private fun cffBlank(t: ByteArray, cff2: Boolean, n: Int): BooleanArray? {
        val hdr = t[2].toInt() and 0xFF
        val csPos: Int
        if (cff2) {
            val topLen = OpenTypeFeatures.u16(t, 3)
            csPos = charStringsOffset(t, hdr, hdr + topLen)
        } else {
            val names = readIndex(t, hdr, false)
            val top = readIndex(t, names.end, false)
            if (top.count < 1) return null
            val r = top.range(t, 0)
            csPos = charStringsOffset(t, r.first, r.last + 1)
        }
        if (csPos <= 0 || csPos >= t.size) return null
        val cs = readIndex(t, csPos, cff2)
        val blank = BooleanArray(n)
        for (g in 0 until minOf(n, cs.count)) {
            val r = cs.range(t, g)
            blank[g] = r.first >= r.last + 1 || charstringBlank(t, r.first, r.last + 1)
        }
        return blank
    }

    /** True when a Type 2 charstring never draws: no move/line/curve, no subroutine call, no hint mask, no accent composite. */
    private fun charstringBlank(t: ByteArray, start: Int, end: Int): Boolean {
        var i = start
        var operands = 0
        while (i < end) {
            val b = t[i].toInt() and 0xFF
            when {
                b == 28 -> { i += 3; operands++ }
                b in 32..246 -> { i++; operands++ }
                b in 247..254 -> { i += 2; operands++ }
                b == 255 -> { i += 5; operands++ }
                b == 14 -> return operands < 4                        // endchar; 4+ operands = accented composite (seac)
                b == 1 || b == 3 || b == 18 || b == 23 -> { operands = 0; i++ }          // stems only
                b == 15 || b == 16 -> { operands = 0; i++ }                               // CFF2 vsindex / blend
                else -> return false                                  // path ops, subr calls, hintmask, escapes: assume it draws
            }
        }
        return true
    }

    /** Base glyphs of a COLR table (v0 records and the v1 BaseGlyphList). */
    private fun colored(t: ByteArray): Set<Int> {
        val out = HashSet<Int>()
        try {
            val version = OpenTypeFeatures.u16(t, 0)
            val n0 = OpenTypeFeatures.u16(t, 2)
            val base0 = OpenTypeFeatures.u32(t, 4).toInt()
            for (i in 0 until n0) out.add(OpenTypeFeatures.u16(t, base0 + 6 * i))
            if (version >= 1 && t.size >= 18) {
                val listOff = OpenTypeFeatures.u32(t, 14).toInt()
                if (listOff > 0) {
                    val n1 = OpenTypeFeatures.u32(t, listOff).toInt()
                    for (i in 0 until minOf(n1, 70_000)) out.add(OpenTypeFeatures.u16(t, listOff + 4 + 6 * i))
                }
            }
        } catch (_: Exception) { }
        return out
    }
}

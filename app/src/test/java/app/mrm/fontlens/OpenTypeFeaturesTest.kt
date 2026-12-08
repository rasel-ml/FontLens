package app.mrm.fontlens

import app.mrm.fontlens.utils.BytesSource
import app.mrm.fontlens.utils.FeatureCategory
import app.mrm.fontlens.utils.OpenTypeFeatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenTypeFeaturesTest {

    private fun u16s(vararg v: Int) = SyntheticFont.bytes { v.forEach { writeShort(it) } }

    /** GSUB with `liga` (f + i -> glyph 30, an unencoded glyph) and `smcp` (a -> 101, b -> 102). */
    private fun gsub(): ByteArray {
        val ligSub = u16s(1, 8, 1, 14) + u16s(1, 1, 6) + u16s(1, 4) + u16s(30, 2, 9)
        val lookup0 = u16s(4, 0, 1, 8) + ligSub
        val singleSub = u16s(1, 6, 100) + u16s(1, 2, 1, 2)
        val lookup1 = u16s(1, 0, 1, 8) + singleSub
        val lookupList = u16s(2, 6, 6 + lookup0.size) + lookup0 + lookup1
        val featureList = u16s(2) + "liga".toByteArray() + u16s(14) + "smcp".toByteArray() + u16s(20) +
            u16s(0, 1, 0) + u16s(0, 1, 1)
        val scriptList = u16s(0)
        val header = SyntheticFont.bytes { writeInt(0x00010000); writeShort(10); writeShort(12); writeShort(12 + featureList.size) }
        return header + scriptList + featureList + lookupList
    }

    /** Ligature subtable: [first] + [comp] -> [out]. */
    private fun ligSub(first: Int, comp: Int, out: Int) = u16s(1, 8, 1, 14) + u16s(1, 1, first) + u16s(1, 4) + u16s(out, 2, comp)

    /** `half`: a+b -> glyph 40 (no character); `cjct`: glyph 40 + c -> glyph 41. Like an Indic half form feeding a conjunct. */
    private fun conjunctGsub(): ByteArray {
        val l0 = u16s(4, 0, 1, 8) + ligSub(1, 2, 40)
        val l1 = u16s(4, 0, 1, 8) + ligSub(40, 3, 41)
        val lookupList = u16s(2, 6, 6 + l0.size) + l0 + l1
        val featureList = u16s(2) + "cjct".toByteArray() + u16s(14) + "half".toByteArray() + u16s(20) + u16s(0, 1, 1) + u16s(0, 1, 0)
        val header = SyntheticFont.bytes { writeInt(0x00010000); writeShort(10); writeShort(12); writeShort(12 + featureList.size) }
        return header + u16s(0) + featureList + lookupList
    }

    @Test fun resolvesConjunctsThroughIntermediateGlyphs() {
        val bytes = SyntheticFont.build(ranges = listOf(0x61..0x7A), gsub = conjunctGsub(), glyphCount = 60)
        val conj = OpenTypeFeatures.parse(BytesSource(bytes))!!.categories.getValue(FeatureCategory.CONJUNCTS)
        assertEquals(setOf("ab", "abc"), conj.entries.map { it.input }.toSet())     // "abc" needs glyph 40 resolved to "ab"
        assertTrue(conj.entries.all { it.alt == 0 })                                // conjuncts use natural shaping
    }

    private fun font() = SyntheticFont.build(ranges = listOf(0x61..0x7A, 0x300..0x302), gsub = gsub(), glyphCount = 60)

    @Test fun staticFontHasNothing() {
        val f = OpenTypeFeatures.parse(BytesSource(SyntheticFont.build()))
        assertNotNull(f)
        assertTrue(f!!.categories.isEmpty())
        assertTrue(f.gsubTags.isEmpty())
    }

    @Test fun readsLigaturesAndSmallCaps() {
        val f = OpenTypeFeatures.parse(BytesSource(font()))!!
        assertEquals(listOf("liga", "smcp"), f.gsubTags)
        val lig = f.categories.getValue(FeatureCategory.LIGATURES)
        assertEquals(1, lig.total)
        assertEquals("fi", lig.entries.single().input)          // glyph 6 = f, 9 = i via the cmap
        val sc = f.categories.getValue(FeatureCategory.SMALL_CAPS)
        assertEquals(2, sc.total)
        assertEquals(listOf("a", "b"), sc.entries.map { it.input })
    }

    @Test fun countsCombiningMarksAndUnencodedGlyphs() {
        val f = OpenTypeFeatures.parse(BytesSource(font()))!!
        assertEquals(listOf(0x300, 0x301, 0x302), f.combiningMarks)
        // The synthetic cmap numbers every range from glyph 1, so the 3 marks share ids with a–c:
        // 60 glyphs - .notdef - 26 distinct mapped glyphs
        assertEquals(33, f.unencodedGlyphs)
    }
}

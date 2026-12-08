package app.mrm.fontlens

import app.mrm.fontlens.utils.BytesSource
import app.mrm.fontlens.utils.EmptyGlyphs
import app.mrm.fontlens.utils.OpenTypeFeatures
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EmptyGlyphsTest {

    /** Range 0x20..0x63 -> gid = cp - 0x1F. Glyph kinds: 'd' drawn (20 B), 'e' empty (0 B), 'h' header-only (10 B, 0 contours). */
    private fun font(kinds: Map<Int, Char>, glyphCount: Int): ByteArray {
        val glyf = java.io.ByteArrayOutputStream()
        val loca = java.io.ByteArrayOutputStream()
        val lo = java.io.DataOutputStream(loca)
        for (g in 0..glyphCount) {
            lo.writeShort(glyf.size() / 2)
            if (g == glyphCount) break
            when (kinds[g] ?: 'd') {
                'd' -> { glyf.write(byteArrayOf(0, 1) + ByteArray(18)) }
                'h' -> { glyf.write(ByteArray(10)) }
                else -> {}
            }
        }
        return SyntheticFont.build(
            ranges = listOf(0x20..0x63), glyphCount = glyphCount,
            extraTables = mapOf("glyf" to glyf.toByteArray(), "loca" to loca.toByteArray())
        )
    }

    @Test fun detectsEmptyGlyphsAndSkipsWhitespace() {
        // space (gid 1) empty on purpose; 'b' (67) empty; 'c' (68) header-only; gid 69 unmapped & empty; .notdef empty
        val f = font(mapOf(0 to 'e', 1 to 'e', 67 to 'e', 68 to 'h', 69 to 'e'), 70)
        val feats = OpenTypeFeatures.parse(BytesSource(f))
        assertNotNull(feats)
        assertEquals(3, feats!!.empty.count)
        assertEquals(setOf('b'.code, 'c'.code), feats.empty.codepoints)
        assertFalse(0x20 in feats.empty.codepoints)
        assertEquals(1, feats.empty.whitespaceCount)
        assertEquals(setOf(0x20), feats.empty.whitespaceCodepoints)
    }

    @Test fun drawnWhitespaceStillCountsAsWhitespace() {
        // space has an outline (gid 1 drawn) -> not empty, but still whitespace
        val f = font(mapOf(0 to 'e'), 70)
        val e = OpenTypeFeatures.parse(BytesSource(f))!!.empty
        assertEquals(1, e.whitespaceCount)
        assertTrue(0x20 in e.whitespaceCodepoints)
        assertFalse(0x20 in e.codepoints)
    }

    @Test fun fontWithoutOutlineTablesReportsNothing() {
        val f = SyntheticFont.build(ranges = listOf(0x41..0x5A))
        assertEquals(0, OpenTypeFeatures.parse(BytesSource(f))!!.empty.count)
    }

    @Test fun blankCharacterClasses() {
        for (cp in intArrayOf(0x20, 0xA0, 0x2002, 0x2003, 0x200B, 0x200C, 0x200D, 0x202F, 0x3000, 0xFEFF, 0x2060, 0xAD))
            assertTrue("U+%04X".format(cp), EmptyGlyphs.isIntentionallyBlank(cp))
        for (cp in intArrayOf('a'.code, 0x25CC, 0x0995))
            assertFalse("U+%04X".format(cp), EmptyGlyphs.isIntentionallyBlank(cp))
    }
}

package app.mrm.fontlens

import app.mrm.fontlens.data.CharCoverage
import app.mrm.fontlens.utils.FontParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FontParserTest {

    @Test fun parsesNamesWeightAndMetrics() {
        val meta = FontParser.parse(SyntheticFont.build(family = "Acme Sans", subfamily = "Bold", weight = 700))
        assertNotNull(meta)
        meta!!
        assertEquals("Acme Sans", meta.family)
        assertEquals("Bold", meta.subfamily)
        assertEquals("Acme Sans Bold", meta.fullName)
        assertEquals(700, meta.weight)
        assertEquals(1000, meta.unitsPerEm)
    }

    @Test fun coverageComesFromCmapAndSkipsMissingGlyphs() {
        val meta = FontParser.parse(SyntheticFont.build(ranges = listOf(0x41..0x5A, 0x61..0x7A)))!!
        assertEquals(52, meta.coverage.size)
        assertTrue(meta.coverage.contains('A'.code))
        assertTrue(meta.coverage.contains('z'.code))
        assertFalse(meta.coverage.contains('0'.code))
    }

    @Test fun latinScriptDetectedForFullAlphabet() {
        val meta = FontParser.parse(SyntheticFont.build(ranges = listOf(0x41..0x5A, 0x61..0x7A)))!!
        assertTrue("latin" in meta.scriptCodes)
    }

    @Test fun rejectsNonFonts() {
        assertNull(FontParser.parse(ByteArray(0)))
        assertNull(FontParser.parse(ByteArray(200)))                              // zeros
        assertNull(FontParser.parse("wOFF".toByteArray() + ByteArray(100)))       // WOFF is intentionally unsupported
        assertNull(FontParser.parse(SyntheticFont.build().copyOf(40)))            // truncated directory/tables
    }

    @Test fun truncatedTableDataNeverThrows() {
        val full = SyntheticFont.build()
        for (len in 0..full.size step 7) FontParser.parse(full.copyOf(len))      // must not throw
    }

    @Test fun charCoverageBuilderMergesAdjacentRanges() {
        val c = CharCoverage.Builder().apply { add(1, 5); add(6, 9); add(20); add(3, 4) }.build()
        assertEquals(10, c.size)
        assertEquals(2, c.ranges.size / 2)
        assertTrue(c.contains(9)); assertFalse(c.contains(10)); assertTrue(c.contains(20))
        assertEquals(6, c.countIn(5..20))   // 5..9 and 20
    }
}

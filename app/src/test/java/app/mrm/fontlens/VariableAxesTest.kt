package app.mrm.fontlens

import app.mrm.fontlens.utils.BytesSource
import app.mrm.fontlens.utils.FontAxis
import app.mrm.fontlens.utils.FontParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VariableAxesTest {

    @Test fun staticFontHasNoAxes() {
        assertTrue(FontParser.parseAxes(BytesSource(SyntheticFont.build())).isEmpty())
    }

    @Test fun readsAxesWithRangesAndNames() {
        val bytes = SyntheticFont.build(axes = listOf(
            SyntheticFont.VarAxis("wght", 100f, 400f, 900f, "Weight"),
            SyntheticFont.VarAxis("XYZW", -0.5f, 0f, 2.25f, "Sparkle"),
            SyntheticFont.VarAxis("slnt", -12f, 0f, 0f)
        ))
        val axes = FontParser.parseAxes(BytesSource(bytes))
        assertEquals(listOf("wght", "XYZW", "slnt"), axes.map { it.tag })
        assertEquals(100f, axes[0].min, 0f); assertEquals(400f, axes[0].default, 0f); assertEquals(900f, axes[0].max, 0f)
        assertEquals(-0.5f, axes[1].min, 0f); assertEquals(2.25f, axes[1].max, 0f)
        assertEquals("Weight", axes[0].label)
        assertEquals("Sparkle", axes[1].label)          // custom axis: the font's own name
        assertEquals("Slant", axes[2].label)            // known tag without a name record
        // the normal metadata parse must be unaffected by the extra table
        assertTrue(FontParser.parse(bytes) != null)
    }

    @Test fun formatsValuesCompactly() {
        assertEquals("400", FontAxis.format(400f))
        assertEquals("0.5", FontAxis.format(0.5f))
        assertEquals("12.25", FontAxis.format(12.25f))
    }
}

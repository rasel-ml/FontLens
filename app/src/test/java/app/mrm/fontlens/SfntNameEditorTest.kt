package app.mrm.fontlens

import app.mrm.fontlens.utils.FontParser
import app.mrm.fontlens.utils.SfntEditException
import app.mrm.fontlens.utils.SfntNameEditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SfntNameEditorTest {

    private val original = SyntheticFont.build(family = "Old Name", subfamily = "Regular")

    @Test fun changedFieldsAreReadBack() {
        val out = SfntNameEditor.rewrite(original, mapOf("family" to "New Name", "designer" to "Someone"))
        val meta = FontParser.parse(out)
        assertNotNull(meta)
        assertEquals("New Name", meta!!.family)
        assertEquals("Someone", meta.designer)
        assertEquals("Regular", meta.subfamily)             // untouched
        assertEquals(26, meta.coverage.size)                // glyph data untouched
    }

    @Test fun blankValueRemovesTheField() {
        val withDesigner = SfntNameEditor.rewrite(original, mapOf("designer" to "Someone"))
        val removed = SfntNameEditor.rewrite(withDesigner, mapOf("designer" to ""))
        assertEquals("", FontParser.parse(removed)!!.designer)
    }

    @Test fun wholeFileChecksumIsValidAfterEdit() {
        val out = SfntNameEditor.rewrite(original, mapOf("family" to "A much longer replacement family name"))
        // TrueType rule: with head.checkSumAdjustment set correctly the sum of the whole file is 0xB1B0AFBA.
        assertEquals(0xB1B0AFBAL, SfntNameEditor.checksum(out))
    }

    @Test fun everyTableChecksumMatchesItsDirectoryEntry() {
        val out = SfntNameEditor.rewrite(original, mapOf("family" to "Checksum Test"))
        val n = ((out[4].toInt() and 0xFF) shl 8) or (out[5].toInt() and 0xFF)
        for (i in 0 until n) {
            val e = 12 + 16 * i
            fun u32(o: Int) = ((out[o].toLong() and 0xFF) shl 24) or ((out[o + 1].toLong() and 0xFF) shl 16) or
                ((out[o + 2].toLong() and 0xFF) shl 8) or (out[o + 3].toLong() and 0xFF)
            val tag = String(out, e, 4, Charsets.US_ASCII)
            val off = u32(e + 8).toInt(); val len = u32(e + 12).toInt()
            val data = out.copyOfRange(off, off + len)
            if (tag == "head") java.util.Arrays.fill(data, 8, 12, 0)      // checkSumAdjustment is zero while summing head
            assertEquals("checksum of $tag", u32(e + 4), SfntNameEditor.checksum(data))
        }
    }

    @Test fun directoryStaysSortedByTag() {
        val out = SfntNameEditor.rewrite(original, mapOf("family" to "X"))
        val n = ((out[4].toInt() and 0xFF) shl 8) or (out[5].toInt() and 0xFF)
        val tags = (0 until n).map { String(out, 12 + 16 * it, 4, Charsets.US_ASCII) }
        assertEquals(tags.sorted(), tags)
    }

    @Test fun collectionsAreRejectedInsteadOfCorrupted() {
        val ttc = "ttcf".toByteArray() + ByteArray(64)
        try { SfntNameEditor.rewrite(ttc, mapOf("family" to "x")); fail("expected SfntEditException") }
        catch (e: SfntEditException) { assertTrue(e.message!!.isNotEmpty()) }
    }
}

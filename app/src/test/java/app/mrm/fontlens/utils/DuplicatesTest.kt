package app.mrm.fontlens.utils

import app.mrm.fontlens.utils.Duplicates.Kind
import app.mrm.fontlens.utils.Duplicates.Input
import org.junit.Assert.*
import org.junit.Test

class DuplicatesTest {
    private val k1 = Duplicates.metaKey("Inter", "Bold", "Version 3.1", 2000)

    @Test fun metaKeyNormalises() =
        assertEquals(k1, Duplicates.metaKey("  inter ", "BOLD", "version   3.1", 2000))

    @Test fun exactBeatsMetadataAndSingletonsAreIgnored() {
        val r = Duplicates.classify(listOf(
            Input("a", k1, 100, "H"), Input("b", k1, 100, "H"),      // identical
            Input("c", k1, 250, null),                               // same metadata, different bytes
            Input("d", Duplicates.metaKey("Other", "Regular", "1", 10), 5, null)
        ))
        assertEquals(Kind.EXACT, r["a"]!!.kind); assertEquals(r["a"]!!.group, r["b"]!!.group)
        assertEquals(Kind.SAME_FONT, r["c"]!!.kind)
        assertNull(r["d"])
    }
    @Test fun blankFamilyNeverMatchesByMetadata() {
        val blank = Duplicates.metaKey("", "", "", 0)
        assertTrue(Duplicates.classify(listOf(Input("a", blank, 1, null), Input("b", blank, 2, null))).isEmpty())
    }
    @Test fun onlySizeCollisionsAreHashed() {
        val c = Duplicates.hashCandidates(listOf(
            Input("a", "x", 100, null), Input("b", "y", 100, null), Input("c", "z", 200, null),
            Input("d", "w", 300, "done"), Input("e", "v", 300, null), Input("f", "u", -1, null), Input("g", "t", -1, null)
        ))
        assertEquals(setOf("a", "b", "e"), c.toSet())
    }
}

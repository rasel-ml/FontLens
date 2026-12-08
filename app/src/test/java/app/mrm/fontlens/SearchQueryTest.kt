package app.mrm.fontlens

import app.mrm.fontlens.utils.FontFacts
import app.mrm.fontlens.utils.SearchQuery
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchQueryTest {

    private fun font(
        name: String = "Kalpurush", scripts: List<String> = listOf("Bengali", "Latin"),
        langs: List<Pair<String, String>> = listOf("Bengali" to "bn", "English" to "en"),
        sub: String = "Regular", variable: Boolean = false, format: String = "ttf"
    ) = FontFacts(listOf(name), scripts, { langs }, sub, variable, format)

    @Test fun dupCommands() {
        fun f(k: app.mrm.fontlens.utils.Duplicates.Kind) = FontFacts(listOf("A"), emptyList(), { emptyList() }, "", false, "ttf", { k })
        val none = f(app.mrm.fontlens.utils.Duplicates.Kind.NONE)
        val same = f(app.mrm.fontlens.utils.Duplicates.Kind.SAME_FONT)
        val exact = f(app.mrm.fontlens.utils.Duplicates.Kind.EXACT)
        assertFalse(m(":dup:", none)); assertTrue(m(":dup:", same)); assertTrue(m(":dup:", exact))
        assertFalse(m(":dup:exact", same)); assertTrue(m(":dup:exact", exact))
        assertTrue(SearchQuery.parse(":dup: && :ttf:").usesDup)
        assertFalse(SearchQuery.parse(":ttf:").usesDup)
        assertTrue(SearchQuery.suggest(":du", { emptyList() }, { emptyList() }, { emptyList() }).containsAll(listOf(":dup:", ":dup:exact")))
    }

    private fun m(q: String, f: FontFacts) = SearchQuery.parse(q).matches(f)

    @Test fun plainTextAndEmpty() {
        assertTrue(SearchQuery.parse("   ").isEmpty)
        assertTrue(m("kalp", font()))
        assertFalse(m("roboto", font()))
    }

    @Test fun singleFilters() {
        val f = font(sub = "Bold Italic", variable = true, format = "otf")
        assertTrue(m("sc:bengali", f)); assertFalse(m("sc:Arabic", f))
        assertTrue(m("la:English", f)); assertTrue(m("la:bn", f)); assertFalse(m("la:Hindi", f))
        assertTrue(m(":var:", f)); assertFalse(m(":var:", font()))
        assertTrue(m("ty:Bold", f)); assertTrue(m("ty:Italic", f)); assertFalse(m("ty:Light", f))
        assertTrue(m(":otf:", f)); assertFalse(m(":ttf:", f)); assertFalse(m(":ttc:", f))
    }

    @Test fun subfamilyIsWordBased() {
        assertFalse(m("ty:Bold", font(sub = "SemiBold")))
        assertTrue(m("ty:SemiBold", font(sub = "SemiBold")))
    }

    @Test fun andCombination() {
        val f = font(variable = true)
        assertTrue(m("sc:Bengali && :var: && :ttf:", f))
        assertFalse(m("sc:Bengali && :var: && :otf:", f))
        assertTrue(m("kalp && sc:Latin && la:English && ty:Regular", f))
        assertFalse(m("zzz && sc:Latin", f))
    }

    @Test fun incompleteAndUnknownAreIgnored() {
        val f = font()
        assertTrue(m("sc:", f)); assertTrue(m(":", f)); assertTrue(m(":va", f)); assertTrue(m(":nope:", f))
        assertTrue(m("sc:Bengali && ", f)); assertTrue(m("&&&&", f))
    }

    @Test fun suggestions() {
        val sc = { listOf("Arabic", "Bengali", "Latin") }
        val none = { emptyList<String>() }
        val ty = { listOf("Regular", "Bold") }
        fun s(t: String) = SearchQuery.suggest(t, sc, none, ty)
        assertEquals(listOf("sc:Bengali"), s("sc:ben"))
        assertEquals(listOf("sc:Arabic", "sc:Bengali", "sc:Latin"), s("sc:"))
        assertEquals(listOf("ty:Regular", "ty:Bold"), s("ty:"))
        assertEquals(listOf(":var:", ":ttf:", ":ttc:", ":otf:", ":dup:", ":dup:exact"), s(":"))
        assertEquals(listOf(":ttf:", ":ttc:"), s(":t"))
        assertEquals(listOf("sc:"), s("s"))
        assertEquals(listOf("sc:Latin"), s("sc:Bengali && sc:lat"))
        assertEquals(emptyList<String>(), s(""))
        assertEquals(9, s("sc:Bengali && ").size)
    }

    @Test fun applyKeepsEarlierFilters() {
        assertEquals("sc:Bengali", SearchQuery.apply("sc:ben", "sc:Bengali"))
        assertEquals("sc:Bengali && :var:", SearchQuery.apply("sc:Bengali && :v", ":var:"))
        assertEquals("sc:Bengali && ty:Bold", SearchQuery.apply("sc:Bengali && ", "ty:Bold"))
    }
}

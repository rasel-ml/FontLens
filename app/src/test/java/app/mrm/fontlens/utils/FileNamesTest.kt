package app.mrm.fontlens.utils

import org.junit.Assert.*
import org.junit.Test

class FileNamesTest {
    @Test fun splitKeepsExtension() {
        assertEquals("Inter-Bold" to ".ttf", FileNames.split("Inter-Bold.ttf"))
        assertEquals("a.b" to ".otf", FileNames.split("a.b.otf"))
        assertEquals("noext" to "", FileNames.split("noext"))
        assertEquals(".hidden" to "", FileNames.split(".hidden"))
        assertEquals("x." to "", FileNames.split("x."))
    }
    @Test fun sanitizeAcceptsOrdinaryNames() {
        assertEquals("My Font-2", FileNames.sanitizeBase("  My Font-2 "))
        assertEquals("ñandú", FileNames.sanitizeBase("ñandú"))
    }
    @Test fun sanitizeRejectsUnsafeNames() {
        for (bad in listOf("", "  ", ".", "..", "a/b", "a\\b", "a:b", "a*b", "a?b", "a\"b", "a<b", "a|b", "name.", "tab\there"))
            assertNull(bad, FileNames.sanitizeBase(bad))
        assertNull(FileNames.sanitizeBase("x".repeat(201)))
    }
}

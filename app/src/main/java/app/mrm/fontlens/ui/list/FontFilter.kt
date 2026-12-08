package app.mrm.fontlens.ui.list

import app.mrm.fontlens.data.FontItem
import app.mrm.fontlens.data.languagesForScript
import app.mrm.fontlens.data.scriptDisplayName
import app.mrm.fontlens.utils.Duplicates
import app.mrm.fontlens.utils.FontFacts
import app.mrm.fontlens.utils.FontLoader

/** Adapts a [FontItem] to what the search filters inspect (metadata only, no file access). */
object FontFilter {

    fun factsOf(font: FontItem, dups: Map<String, Duplicates.Entry> = emptyMap()): FontFacts {
        val m = font.meta
        return FontFacts(
            names = listOf(font.displayName, m.family, m.fullName),
            scripts = m.scriptCodes.map { scriptDisplayName(it) },
            languages = { languagesOf(font) },
            subfamily = m.subfamily.ifEmpty { m.weightName },
            variable = "fvar" in m.tables,                     // real variation table, not the file name
            format = formatOf(font),
            dup = { dups[font.id]?.kind ?: Duplicates.Kind.NONE }
        )
    }

    /** Languages (name, iso) whose script passes the coverage threshold and whose extra letters are all present. */
    fun languagesOf(font: FontItem): List<Pair<String, String>> {
        val cov = font.meta.coverage
        val out = LinkedHashMap<String, String>()
        for (code in font.meta.scriptCodes) {
            if (code == "ansi") continue
            for (l in languagesForScript(code)) {
                if (l.requiredChars.all { cov.contains(it) }) out.putIfAbsent(l.name, l.isoCode)
            }
        }
        return out.map { it.key to it.value }
    }

    /** "ttc" for collections, otherwise decided by the outline tables (CFF = OpenType, glyf = TrueType). */
    fun formatOf(font: FontItem): String {
        val ext = font.uri.path?.substringAfterLast('.', "")?.lowercase().orEmpty()
        val t = font.meta.tables
        return when {
            ext == "ttc" -> "ttc"
            "CFF " in t || "CFF2" in t -> "otf"
            "glyf" in t -> "ttf"
            ext in FontLoader.FONT_EXTENSIONS -> ext
            else -> ""
        }
    }
}

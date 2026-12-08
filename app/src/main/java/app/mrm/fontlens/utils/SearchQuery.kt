package app.mrm.fontlens.utils

/** What the search filters need to know about one font. Built by the UI layer from a FontItem. */
class FontFacts(
    /** Strings the plain-text search looks in (display name, family, full name). */
    val names: List<String>,
    /** Script display names the font supports (already decided with the configured coverage threshold). */
    val scripts: List<String>,
    /** Supported languages as name and ISO code; evaluated only when a `la:` filter is used. */
    val languages: () -> List<Pair<String, String>>,
    /** Subfamily from the font's metadata, e.g. "Bold Italic". */
    val subfamily: String,
    /** True when the font really has an `fvar` table. */
    val variable: Boolean,
    /** "ttf", "otf" or "ttc". */
    val format: String,
    /** Library-wide duplicate status (looked up lazily; NONE until the duplicate index is ready). */
    val dup: () -> Duplicates.Kind = { Duplicates.Kind.NONE }
)

/**
 * Search box parser. Commands are separated by `&&` and combined with AND:
 *
 *   sc:Bengali   script support        la:English  language support    ty:Bold  subfamily
 *   :dup: fonts with a duplicate in the library   :dup:exact byte-identical duplicates only
 *   :var: variable fonts   :ttf: TrueType   :otf: OpenType (CFF)   :ttc: collections
 *
 * Anything else is ordinary text (substring of the font names). Unfinished commands ("sc:", ":va") and unknown
 * `:xyz:` commands are ignored instead of failing, so typing never produces an error or an empty flash.
 */
class SearchQuery private constructor(private val tests: List<(FontFacts) -> Boolean>, val usesDup: Boolean = false) {

    val isEmpty: Boolean get() = tests.isEmpty()

    fun matches(f: FontFacts): Boolean = tests.all { it(f) }

    companion object {
        const val SEPARATOR = "&&"
        val COMMANDS = listOf(":var:", ":ttf:", ":ttc:", ":otf:", ":dup:", ":dup:exact")
        val PREFIXES = listOf("sc:", "la:", "ty:")

        fun parse(input: String): SearchQuery {
            val tests = ArrayList<(FontFacts) -> Boolean>()
            var usesDup = false
            for (raw in input.split(SEPARATOR)) {
                val t = raw.trim()
                if (t.isEmpty()) continue
                val lower = t.lowercase()
                val prefix = PREFIXES.firstOrNull { lower.startsWith(it) }
                when {
                    prefix != null -> {
                        val v = t.substring(prefix.length).trim()
                        if (v.isEmpty()) continue
                        tests.add(filterFor(prefix, v))
                    }
                    lower == ":dup:" -> { usesDup = true; tests.add { it.dup() != Duplicates.Kind.NONE } }
                    lower == ":dup:exact" -> { usesDup = true; tests.add { it.dup() == Duplicates.Kind.EXACT } }
                    lower == ":var:" -> tests.add { it.variable }
                    lower == ":ttf:" -> tests.add { it.format == "ttf" }
                    lower == ":otf:" -> tests.add { it.format == "otf" }
                    lower == ":ttc:" -> tests.add { it.format == "ttc" }
                    lower.startsWith(":") -> continue          // unfinished or unknown command
                    else -> tests.add { f -> f.names.any { it.contains(t, ignoreCase = true) } }
                }
            }
            return SearchQuery(tests, usesDup)
        }

        private fun filterFor(prefix: String, v: String): (FontFacts) -> Boolean = when (prefix) {
            "sc:" -> { f -> f.scripts.any { it.startsWith(v, ignoreCase = true) } }
            "la:" -> { f -> f.languages().any { (name, iso) -> name.startsWith(v, ignoreCase = true) || iso.equals(v, ignoreCase = true) } }
            else  -> { f -> subfamilyWords(f.subfamily).any { it.startsWith(v, ignoreCase = true) } || f.subfamily.equals(v, ignoreCase = true) }
        }

        /** "Bold Italic" -> [Bold, Italic]; "SemiBold" stays one word so `ty:Bold` does not match it. */
        fun subfamilyWords(s: String): List<String> = s.split(' ', '-', '_').filter { it.isNotBlank() }

        // ── autocomplete ────────────────────────────────────────────────────

        /** Start of the command being typed (just after the last `&&`) within [text]. */
        fun tokenStart(text: String): Int {
            val i = text.lastIndexOf(SEPARATOR)
            return if (i < 0) 0 else i + SEPARATOR.length
        }

        /** The text with the command being typed replaced by [suggestion]; earlier commands stay untouched. */
        fun apply(text: String, suggestion: String): String {
            val start = tokenStart(text)
            val head = text.substring(0, start).trimEnd()
            return if (head.isEmpty()) suggestion else "$head $suggestion"
        }

        /**
         * Suggestions for the command being typed, as complete replacement commands ("sc:Bengali", ":var:").
         * Context aware: values come from the fonts on the current screen.
         */
        fun suggest(
            text: String,
            scripts: () -> Collection<String>,
            languages: () -> Collection<String>,
            types: () -> Collection<String>,
            limit: Int = 12
        ): List<String> {
            if (text.isBlank()) return emptyList()
            val token = text.substring(tokenStart(text)).trim()
            val lower = token.lowercase()

            fun values(prefix: String, all: Collection<String>): List<String> {
                val v = token.substring(prefix.length).trim()
                val starts = all.filter { it.startsWith(v, ignoreCase = true) }
                val more = if (v.isEmpty()) emptyList() else all.filter { !it.startsWith(v, ignoreCase = true) && it.contains(v, ignoreCase = true) }
                return (starts + more).filter { !it.equals(v, ignoreCase = true) }.take(limit).map { prefix + it }
            }

            return when {
                lower.startsWith("sc:") -> values("sc:", scripts())
                lower.startsWith("la:") -> values("la:", languages())
                lower.startsWith("ty:") -> values("ty:", types())
                lower.startsWith(":") -> COMMANDS.filter { it.startsWith(lower) && it != lower }
                token.isEmpty() -> PREFIXES + COMMANDS                      // after "&&"
                token.length < 3 -> (PREFIXES + COMMANDS).filter { it.startsWith(lower) }
                else -> emptyList()
            }
        }
    }
}

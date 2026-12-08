package app.mrm.fontlens.utils

/**
 * Duplicate detection over the whole library (pure Kotlin, unit-tested).
 *
 * - EXACT: identical file content (same SHA-256).
 * - SAME_FONT: same family + style + version + glyph count but not proven identical (e.g. TTF vs OTF, renamed copy).
 */
object Duplicates {

    enum class Kind { NONE, SAME_FONT, EXACT }

    /** [group] is shared by all fonts of one duplicate set; used to list a set together. */
    class Entry(val kind: Kind, val group: String)

    class Input(val id: String, val metaKey: String, val size: Long, val hash: String?)

    fun metaKey(family: String, subfamily: String, version: String, numGlyphs: Int): String {
        fun n(s: String) = s.trim().lowercase().replace(Regex("\\s+"), " ")
        return "${n(family)}|${n(subfamily)}|${n(version)}|$numGlyphs"
    }

    /** Fonts that still need hashing: their size equals another font's size (a unique size cannot be an exact copy). */
    fun hashCandidates(inputs: List<Input>): List<String> {
        val bySize = inputs.filter { it.size > 0 }.groupBy { it.size }
        return bySize.values.filter { it.size >= 2 }.flatten().filter { it.hash == null }.map { it.id }
    }

    fun classify(inputs: List<Input>): Map<String, Entry> {
        val out = HashMap<String, Entry>()
        for ((hash, members) in inputs.filter { it.hash != null }.groupBy { it.hash!! }) {
            if (members.size >= 2) members.forEach { out[it.id] = Entry(Kind.EXACT, "h:$hash") }
        }
        val rest = inputs.filter { it.metaKey.isNotBlank() && !it.metaKey.startsWith("|") }
        for ((key, members) in rest.groupBy { it.metaKey }) {
            if (members.size < 2) continue
            for (m in members) if (m.id !in out) out[m.id] = Entry(Kind.SAME_FONT, "m:$key")
        }
        return out
    }
}

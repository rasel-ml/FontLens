package app.mrm.fontlens.utils

/** Pure helpers for splitting and validating font file names (no Android dependencies, unit-tested). */
object FileNames {

    private const val MAX_BYTES = 200
    private val FORBIDDEN = charArrayOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')

    /** "Inter-Bold.ttf" → ("Inter-Bold", ".ttf"). A leading dot alone is not an extension. */
    fun split(fileName: String): Pair<String, String> {
        val dot = fileName.lastIndexOf('.')
        return if (dot <= 0 || dot == fileName.length - 1) fileName to "" else fileName.substring(0, dot) to fileName.substring(dot)
    }

    /** Trimmed base name, or null if it cannot safely be used as a file name. The extension is never part of [input]. */
    fun sanitizeBase(input: String): String? {
        val s = input.trim()
        if (s.isEmpty() || s == "." || s == "..") return null
        if (s.any { it in FORBIDDEN || it.code < 32 }) return null
        if (s.endsWith(".")) return null
        if (s.toByteArray(Charsets.UTF_8).size > MAX_BYTES) return null
        return s
    }
}

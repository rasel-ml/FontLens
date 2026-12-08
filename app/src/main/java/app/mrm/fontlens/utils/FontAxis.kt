package app.mrm.fontlens.utils

/** One variation axis of a variable font. */
data class FontAxis(val tag: String, val fontName: String, val min: Float, val default: Float, val max: Float) {

    /** Human-readable label: known tags get a fixed English name, custom axes use the font's own name or the tag. */
    val label: String get() = KNOWN[tag] ?: fontName.ifBlank { tag }

    fun clamp(v: Float) = v.coerceIn(min, max)

    companion object {
        private val KNOWN = mapOf(
            "wght" to "Weight", "ital" to "Italic", "slnt" to "Slant", "wdth" to "Width",
            "opsz" to "Optical Size", "GRAD" to "Grade", "CASL" to "Casual", "CRSV" to "Cursive",
            "MONO" to "Monospace", "SOFT" to "Softness", "WONK" to "Wonky", "FILL" to "Fill",
            "ROND" to "Roundness", "XTRA" to "Counter Width", "XOPQ" to "Thick Stroke", "YOPQ" to "Thin Stroke",
            "YTLC" to "Lowercase Height", "YTUC" to "Uppercase Height", "YTAS" to "Ascender Height",
            "YTDE" to "Descender Depth", "YTFI" to "Figure Height"
        )

        /** "400", "0.5", "12.25" — no trailing zeros. */
        fun format(v: Float): String =
            if (Math.abs(v - Math.round(v)) < 0.005f) Math.round(v).toString()
            else "%.2f".format(java.util.Locale.US, v).trimEnd('0').trimEnd('.')
    }
}

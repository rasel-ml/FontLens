package app.mrm.fontlens.ui.glyph

import android.content.Context
import app.mrm.fontlens.R
import app.mrm.fontlens.utils.FeatureCategory
import app.mrm.fontlens.utils.FeatureEntry

/** The categories offered in the Glyph screen. UNICODE keeps the script-by-script pages; the rest are grids of [FeatureCell]s. */
enum class GlyphCategory(val labelRes: Int) {
    UNICODE(R.string.glyph_cat_unicode),
    COMBINING(R.string.glyph_cat_combining),
    LIGATURES(R.string.glyph_cat_ligatures),
    CONJUNCTS(R.string.glyph_cat_conjuncts),
    ALTERNATES(R.string.glyph_cat_alternates),
    SWASHES(R.string.glyph_cat_swashes),
    SMALL_CAPS(R.string.glyph_cat_small_caps),
    CONTEXTUAL(R.string.glyph_cat_contextual),
    OTHER(R.string.glyph_cat_other);

    fun label(ctx: Context): String = ctx.getString(labelRes)
}

fun FeatureCategory.toGlyphCategory(): GlyphCategory = when (this) {
    FeatureCategory.LIGATURES -> GlyphCategory.LIGATURES
    FeatureCategory.CONJUNCTS -> GlyphCategory.CONJUNCTS
    FeatureCategory.ALTERNATES -> GlyphCategory.ALTERNATES
    FeatureCategory.SWASHES -> GlyphCategory.SWASHES
    FeatureCategory.SMALL_CAPS -> GlyphCategory.SMALL_CAPS
    FeatureCategory.CONTEXTUAL -> GlyphCategory.CONTEXTUAL
    FeatureCategory.OTHER -> GlyphCategory.OTHER
}

fun FeatureCategory.title(ctx: Context): String = toGlyphCategory().label(ctx)

private const val DOTTED_CIRCLE = 0x25CC

private fun isMark(cp: Int) = when (Character.getType(cp).toByte()) {
    Character.NON_SPACING_MARK, Character.COMBINING_SPACING_MARK, Character.ENCLOSING_MARK -> true
    else -> false
}

/**
 * One box on a feature page. [text] is drawn with [settings] (an OpenType feature string such as "smcp=1"; null lets the
 * script's normal shaping apply, which is how conjuncts form) so the font's own shaping produces the glyph.
 * [subtitle] shows the input ("f + i"); [tag] is a tiny feature label.
 */
data class FeatureCell(val text: String, val subtitle: String, val tag: String?, val settings: String?) {
    companion object {
        fun from(e: FeatureEntry): FeatureCell {
            val parts = e.input.codePoints().toArray().filter { it != DOTTED_CIRCLE }.map {
                val ch = String(Character.toChars(it))
                if (isMark(it)) "\u25CC$ch" else ch            // a sign on its own is drawn on a dotted circle
            }
            val tag = if (e.altCount > 1) "${e.tag} #${e.alt}" else e.tag
            return FeatureCell(e.input, parts.joinToString(" + "), tag, if (e.alt > 0) "${e.tag}=${e.alt}" else null)
        }

        /** Combining marks are shown on a dotted circle so they are visible on their own. */
        fun mark(cp: Int) = FeatureCell("\u25CC" + String(Character.toChars(cp)), "U+%04X".format(cp), null, null)
    }
}

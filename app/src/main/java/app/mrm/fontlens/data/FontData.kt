package app.mrm.fontlens.data

import android.net.Uri

data class FontItem(
    val id: String,
    val displayName: String,
    val uri: Uri,
    val meta: FontMeta,
    val addedAt: Long = System.currentTimeMillis(),
    /** Human readable folder label, e.g. "/Fonts". Display only; NOT unique. */
    val folderPath: String = "",
    /** Tree URI string of the saved folder this font was scanned from ("" = imported). Used for removal/pruning. */
    val sourceFolder: String = ""
) {
    /** Lower-cased name used for sorting; computed once instead of inside comparators. */
    val sortKey: String = meta.family.ifEmpty { displayName }.lowercase()
}

data class AppSettings(
    /** Sample texts keyed by ISO language code (e.g. "en", "es"). */
    val langSamplesByIso: Map<String, String> = defaultLanguageSamples(),
    /** User-defined order of ISO codes: drives chip order and default sample. */
    val langOrder: List<String> = defaultLanguageSamples().keys.toList(),
    /** Index in langOrder where hidden languages start. -1 = nothing hidden. */
    val dividerPosition: Int = -1,
    val glyphShowAll: Boolean = false,
    /** Show glyphs that have no outline (blank). Whitespace and formatting characters are never treated as empty. */
    val glyphShowEmpty: Boolean = false,
    /** Show whitespace / invisible formatting characters in the glyph map. */
    val glyphShowWhitespace: Boolean = false,
    /** Favourited fonts are listed only on the Favorites screen, not in the Library. */
    val hideFavoritesFromLibrary: Boolean = false,
    /** Hide the floating "+" on the Library screen; the Font Folders menu then gets an equivalent Add Folder row. */
    val hideFloatingAddButton: Boolean = false,
    val folderRecursive: Boolean = true,
    val colorTheme: ColorTheme = ColorTheme.GREEN,
    val themeMode: ThemeMode = ThemeMode.DAY,
    val preferMetaSample: Boolean = false,
    /** Percent of a script's block that must be covered for the font to count as supporting it. */
    val langCoverageThreshold: Int = 60,
    /** Use [dedicatedExternalSampleText] for fonts opened from other apps (library fonts are unaffected). */
    val dedicatedExternalSample: Boolean = false,
    val dedicatedExternalSampleText: String = ""
)

/** Display name for each script code */
fun scriptDisplayName(code: String): String = when (code) {
    "ansi"       -> "ANSI"
    "latin"      -> "Latin"
    "devanagari" -> "Devanagari"
    "bengali"    -> "Bengali"
    "arabic"     -> "Arabic"
    "hebrew"     -> "Hebrew"
    "han"        -> "Han"
    "kana"       -> "Kana"
    "hangul"     -> "Hangul"
    "tamil"      -> "Tamil"
    "telugu"     -> "Telugu"
    "kannada"    -> "Kannada"
    "malayalam"  -> "Malayalam"
    "gujarati"   -> "Gujarati"
    "gurmukhi"   -> "Gurmukhi"
    "odia"       -> "Odia"
    "sinhala"    -> "Sinhala"
    "thai"       -> "Thai"
    "khmer"      -> "Khmer"
    "myanmar"    -> "Myanmar"
    "georgian"   -> "Georgian"
    "armenian"   -> "Armenian"
    "ethiopic"   -> "Ethiopic"
    "cyrillic"   -> "Cyrillic"
    "greek"      -> "Greek"
    "tibetan"    -> "Tibetan"
    "lao"        -> "Lao"
    "mongolian"  -> "Mongolian"
    else         -> code.replaceFirstChar { it.uppercase() }
}

enum class ColorTheme { RED, YELLOW, GREEN, BLUE, MONO, PURPLE }
enum class ThemeMode { SYSTEM, DAY, NIGHT }
enum class SortOrder { NAME_ASC, NAME_DESC, DATE_ASC, DATE_DESC, FOLDER }

sealed class FontListItem {
    data class Font(val font: FontItem) : FontListItem()
    data class FolderHeader(val path: String) : FontListItem()
}

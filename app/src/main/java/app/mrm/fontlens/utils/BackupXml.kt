package app.mrm.fontlens.utils

import app.mrm.fontlens.data.AppSettings
import app.mrm.fontlens.data.ColorTheme
import app.mrm.fontlens.data.ThemeMode
import app.mrm.fontlens.data.defaultLanguageSamples
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import javax.xml.parsers.DocumentBuilderFactory

/** Settings + favourites ⇄ one XML document. Pure Kotlin/JVM so it is unit-tested without Android. */
object BackupXml {

    const val ROOT = "fontlens-backup"
    const val VERSION = 1
    const val MAX_BYTES = 2 * 1024 * 1024

    /** Favourites are stored by file path ([favoritePaths]); [favoriteIds] only holds entries from older backups (id based). */
    class Backup(val settings: AppSettings, val favoritePaths: Set<String>, val favoriteIds: Set<String> = emptySet())

    sealed class Parsed {
        class Ok(val backup: Backup) : Parsed()
        class Invalid(val reason: String) : Parsed()
    }

    // ── write ─────────────────────────────────────────────────────────────────

    fun write(settings: AppSettings, favoritePaths: Collection<String>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        sb.append("<$ROOT version=\"$VERSION\">\n  <settings>\n")
        fun scalar(name: String, value: Any) =
            sb.append("    <setting name=\"").append(esc(name)).append("\" value=\"").append(esc(value.toString())).append("\"/>\n")
        scalar("glyphShowAll", settings.glyphShowAll)
        scalar("glyphShowEmpty", settings.glyphShowEmpty)
        scalar("glyphShowWhitespace", settings.glyphShowWhitespace)
        scalar("hideFavoritesFromLibrary", settings.hideFavoritesFromLibrary)
        scalar("hideFloatingAddButton", settings.hideFloatingAddButton)
        scalar("folderRecursive", settings.folderRecursive)
        scalar("colorTheme", settings.colorTheme.name)
        scalar("themeMode", settings.themeMode.name)
        scalar("preferMetaSample", settings.preferMetaSample)
        scalar("langCoverageThreshold", settings.langCoverageThreshold)
        scalar("dividerPosition", settings.dividerPosition)
        scalar("dedicatedExternalSample", settings.dedicatedExternalSample)
        sb.append("    <dedicatedExternalSampleText>").append(esc(settings.dedicatedExternalSampleText)).append("</dedicatedExternalSampleText>\n")
        sb.append("    <langOrder>\n")
        settings.langOrder.forEach { sb.append("      <lang iso=\"").append(esc(it)).append("\"/>\n") }
        sb.append("    </langOrder>\n    <langSamples>\n")
        settings.langSamplesByIso.forEach { (iso, text) ->
            sb.append("      <sample iso=\"").append(esc(iso)).append("\">").append(esc(text)).append("</sample>\n")
        }
        sb.append("    </langSamples>\n  </settings>\n  <favorites>\n")
        favoritePaths.toSortedSet().forEach { sb.append("    <font path=\"").append(esc(it)).append("\"/>\n") }
        sb.append("  </favorites>\n</$ROOT>\n")
        return sb.toString()
    }

    /** Escapes markup and drops characters XML 1.0 cannot represent. */
    private fun esc(s: String): String {
        val sb = StringBuilder(s.length + 8)
        var i = 0
        while (i < s.length) {
            val c = s[i]
            when {
                c == '&' -> sb.append("&amp;")
                c == '<' -> sb.append("&lt;")
                c == '>' -> sb.append("&gt;")
                c == '"' -> sb.append("&quot;")
                c == '\n' -> sb.append("&#10;")
                c == '\r' -> sb.append("&#13;")
                c == '\t' -> sb.append("&#9;")
                Character.isHighSurrogate(c) && i + 1 < s.length && Character.isLowSurrogate(s[i + 1]) -> { sb.append(c).append(s[i + 1]); i++ }
                c.code < 0x20 || c.code in 0xD800..0xDFFF || c.code == 0xFFFE || c.code == 0xFFFF -> {}
                else -> sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    // ── read ──────────────────────────────────────────────────────────────────

    /** Validates the whole document first; nothing is returned unless every present field is well-formed. [base] fills fields the file lacks. */
    fun parse(bytes: ByteArray, base: AppSettings): Parsed {
        if (bytes.isEmpty()) return Parsed.Invalid("file is empty")
        if (bytes.size > MAX_BYTES) return Parsed.Invalid("file is too large")
        val head = String(bytes, 0, minOf(bytes.size, 4096), Charsets.UTF_8)
        if (head.contains("<!DOCTYPE", ignoreCase = true) || head.contains("<!ENTITY", ignoreCase = true))
            return Parsed.Invalid("unsupported XML content")
        val root = try {
            val f = DocumentBuilderFactory.newInstance()
            f.isNamespaceAware = false
            f.isExpandEntityReferences = false
            f.newDocumentBuilder().apply { setErrorHandler(null) }.parse(ByteArrayInputStream(bytes)).documentElement
        } catch (e: Exception) { return Parsed.Invalid("not a valid XML file") }

        if (root.tagName != ROOT) return Parsed.Invalid("not a FontLens backup")
        val version = root.getAttribute("version").toIntOrNull() ?: return Parsed.Invalid("missing backup version")
        if (version < 1 || version > VERSION) return Parsed.Invalid("backup version $version is not supported")

        val settingsEl = child(root, "settings") ?: return Parsed.Invalid("settings section is missing")
        var s = base
        val seen = HashMap<String, String>()
        for (el in children(settingsEl, "setting")) {
            val name = el.getAttribute("name"); if (name.isEmpty() || !el.hasAttribute("value")) return Parsed.Invalid("malformed setting entry")
            seen[name] = el.getAttribute("value")
        }
        fun bool(name: String): Boolean? = seen[name]?.let {
            when (it) { "true" -> true; "false" -> false; else -> throw IllegalArgumentException("$name must be true or false") }
        }
        try {
            bool("glyphShowAll")?.let { s = s.copy(glyphShowAll = it) }
            bool("glyphShowEmpty")?.let { s = s.copy(glyphShowEmpty = it) }
            bool("glyphShowWhitespace")?.let { s = s.copy(glyphShowWhitespace = it) }
            bool("hideFavoritesFromLibrary")?.let { s = s.copy(hideFavoritesFromLibrary = it) }
            bool("hideFloatingAddButton")?.let { s = s.copy(hideFloatingAddButton = it) }
            bool("folderRecursive")?.let { s = s.copy(folderRecursive = it) }
            bool("preferMetaSample")?.let { s = s.copy(preferMetaSample = it) }
            bool("dedicatedExternalSample")?.let { s = s.copy(dedicatedExternalSample = it) }
            seen["colorTheme"]?.let { v ->
                s = s.copy(colorTheme = ColorTheme.values().firstOrNull { it.name == v } ?: throw IllegalArgumentException("unknown colour theme"))
            }
            seen["themeMode"]?.let { v ->
                s = s.copy(themeMode = ThemeMode.values().firstOrNull { it.name == v } ?: throw IllegalArgumentException("unknown theme mode"))
            }
            seen["langCoverageThreshold"]?.let { v ->
                val t = v.toIntOrNull()?.takeIf { it in 10..100 } ?: throw IllegalArgumentException("threshold must be 10–100")
                s = s.copy(langCoverageThreshold = t)
            }
        } catch (e: IllegalArgumentException) { return Parsed.Invalid(e.message ?: "invalid value") }
        val divider = seen["dividerPosition"]?.let { it.toIntOrNull() ?: return Parsed.Invalid("dividerPosition must be a number") }

        child(settingsEl, "dedicatedExternalSampleText")?.let { s = s.copy(dedicatedExternalSampleText = it.textContent.orEmpty()) }

        val known = defaultLanguageSamples().keys
        child(settingsEl, "langOrder")?.let { el ->
            val isos = children(el, "lang").map { it.getAttribute("iso") }
            if (isos.any { it.isEmpty() }) return Parsed.Invalid("malformed language order")
            // Keep only languages this version knows, then append any it did not mention, so nothing disappears.
            val order = isos.filter { it in known }.distinct()
            s = s.copy(langOrder = order + known.filter { it !in order })
        }
        child(settingsEl, "langSamples")?.let { el ->
            val samples = LinkedHashMap(s.langSamplesByIso)
            for (e in children(el, "sample")) {
                val iso = e.getAttribute("iso"); if (iso.isEmpty()) return Parsed.Invalid("malformed sample text entry")
                if (iso in known) samples[iso] = e.textContent.orEmpty()
            }
            s = s.copy(langSamplesByIso = samples)
        }
        if (divider != null) s = s.copy(dividerPosition = if (divider < 0) -1 else divider.coerceAtMost(s.langOrder.size))
        else s = s.copy(dividerPosition = s.dividerPosition.coerceIn(-1, s.langOrder.size))

        val favEl = child(root, "favorites") ?: return Parsed.Invalid("favorites section is missing")
        val paths = LinkedHashSet<String>(); val ids = LinkedHashSet<String>()
        for (e in children(favEl, "font")) {
            when {
                e.getAttribute("path").isNotEmpty() -> paths.add(e.getAttribute("path"))
                e.getAttribute("id").isNotEmpty() -> ids.add(e.getAttribute("id"))     // backup from an earlier version
                else -> return Parsed.Invalid("malformed favorite entry")
            }
        }
        return Parsed.Ok(Backup(s, paths, ids))
    }

    /**
     * Maps backed-up favourites onto the current library. [library] = (font id, file path). A path identifies one file,
     * so it is matched exactly; entries from older backups (ids) match by id. Returns the library ids to favourite and
     * how many entries found no font.
     */
    fun resolveFavorites(backup: Backup, library: List<Pair<String, String>>): Pair<Set<String>, Int> {
        val ids = library.mapTo(HashSet()) { it.first }
        val byPath = library.groupBy({ it.second }, { it.first })
        val out = LinkedHashSet<String>(); var skipped = 0
        for (path in backup.favoritePaths) { val hit = byPath[path]; if (hit.isNullOrEmpty()) skipped++ else out.addAll(hit) }
        for (id in backup.favoriteIds) if (id in ids) out.add(id) else skipped++
        return out to skipped
    }

    private fun children(parent: Element, tag: String): List<Element> {
        val out = ArrayList<Element>()
        val nodes = parent.childNodes
        for (i in 0 until nodes.length) (nodes.item(i) as? Element)?.takeIf { it.tagName == tag }?.let { out.add(it) }
        return out
    }
    private fun child(parent: Element, tag: String): Element? = children(parent, tag).firstOrNull()
}

package app.mrm.fontlens.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Single source of truth for the library. Thread-safe: all collections are immutable snapshots held in
 * [StateFlow]s, so any thread may read/write and the UI can simply collect.
 *
 * The font list is persisted by [FontCache] on a background thread, debounced. Settings, favorites and
 * saved folders are small and go to SharedPreferences.
 */
object FontRepository {

    private const val PREFS         = "fontlens_prefs"
    private const val KEY_SETTINGS  = "settings"
    private const val KEY_FAVORITES = "favorites"
    private const val KEY_FOLDERS   = "folder_uris"
    private const val KEY_HIDDEN    = "hidden_uris"

    private val gson = Gson()
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private lateinit var appContext: Context
    fun appContextOrNull(): Context? = if (::appContext.isInitialized) appContext else null
    private var initialised = false

    private val _fonts = MutableStateFlow<List<FontItem>>(emptyList())
    /** Library fonts (immutable snapshot, replaced on every change). */
    val fonts: StateFlow<List<FontItem>> = _fonts.asStateFlow()

    private val _favorites = MutableStateFlow<Set<String>>(emptySet())
    val favorites: StateFlow<Set<String>> = _favorites.asStateFlow()

    private val _folders = MutableStateFlow<List<String>>(emptyList())
    /** Saved folder tree URIs (as strings), insertion order. */
    val folders: StateFlow<List<String>> = _folders.asStateFlow()

    /** Folder-scanned files the user removed from the library; scans must not bring them back. */
    private val _hidden = MutableStateFlow<Set<String>>(emptySet())

    private val _ready = MutableStateFlow(false)
    /** True once the cached font list has been read from disk. */
    val ready: StateFlow<Boolean> = _ready.asStateFlow()

    private val tempFonts = ConcurrentHashMap<String, FontItem>()
    private val cacheSaveRequests = Channel<Unit>(Channel.CONFLATED)

    @Volatile var settings = AppSettings()

    // ── Init ──────────────────────────────────────────────────────────────────

    /** Idempotent. Reads prefs synchronously (small) and the font cache on a background thread. */
    @Synchronized
    fun init(context: Context) {
        if (initialised) return
        initialised = true
        appContext = context.applicationContext ?: context
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        prefs.getString(KEY_SETTINGS, null)?.let {
            try { gson.fromJson(it, AppSettings::class.java)?.let { s -> settings = s } } catch (_: Exception) {}
        }
        // One-time: ANSI used to be first in the default order; move it to the bottom (only when nothing is hidden).
        if (!prefs.getBoolean("ansi_moved_last", false)) {
            val s = settings
            if (s.dividerPosition < 0 && s.langOrder.firstOrNull() == "ansi") {
                settings = s.copy(langOrder = s.langOrder.drop(1) + "ansi")
                saveSettings()
            }
            prefs.edit().putBoolean("ansi_moved_last", true).apply()
        }
        prefs.getString(KEY_FAVORITES, null)?.let {
            try {
                val type = object : TypeToken<Set<String>>() {}.type
                val loaded: Set<String>? = gson.fromJson(it, type)
                if (loaded != null) _favorites.value = loaded
            } catch (_: Exception) {}
        }
        prefs.getString(KEY_FOLDERS, null)?.let {
            try {
                val type = object : TypeToken<List<String>>() {}.type
                val loaded: List<String>? = gson.fromJson(it, type)
                if (loaded != null) _folders.value = loaded.distinct()
            } catch (_: Exception) {}
        }

        prefs.getString(KEY_HIDDEN, null)?.let {
            try {
                val type = object : TypeToken<Set<String>>() {}.type
                val loaded: Set<String>? = gson.fromJson(it, type)
                if (loaded != null) _hidden.value = loaded
            } catch (_: Exception) {}
        }

        ioScope.launch {
            val cached = FontCache.load(appContext)
            _fonts.update { cur -> if (cur.isEmpty()) cached else mergeNew(cur, cached) }
            _ready.value = true
        }
        ioScope.launch {
            _ready.first { it }
            for (r in cacheSaveRequests) {
                delay(400)                              // debounce bursts of changes
                FontCache.save(appContext, _fonts.value)
            }
        }
    }

    private fun requestCacheSave() { if (initialised) cacheSaveRequests.trySend(Unit) }

    /** Writes everything to disk synchronously (needed right before the process is restarted). */
    fun persistNow() {
        if (!initialised) return
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SETTINGS,  gson.toJson(settings))
            .putString(KEY_FAVORITES, gson.toJson(_favorites.value))
            .putString(KEY_FOLDERS,   gson.toJson(_folders.value))
            .putString(KEY_HIDDEN,    gson.toJson(_hidden.value))
            .commit()
    }

    /** "Re-analyse fonts on next start" marker (set by Restore, which restarts the app). */
    fun setPendingReanalyse() { appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("pending_reanalyse", true).commit() }
    fun consumePendingReanalyse(): Boolean {
        val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val pending = prefs.getBoolean("pending_reanalyse", false)
        if (pending) prefs.edit().putBoolean("pending_reanalyse", false).commit()
        return pending
    }

    private fun persistPrefs() {
        if (!initialised) return
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SETTINGS,  gson.toJson(settings))
            .putString(KEY_FAVORITES, gson.toJson(_favorites.value))
            .putString(KEY_FOLDERS,   gson.toJson(_folders.value))
            .putString(KEY_HIDDEN,    gson.toJson(_hidden.value))
            .apply()
    }

    private fun mergeNew(existing: List<FontItem>, incoming: List<FontItem>): List<FontItem> {
        val ids  = existing.mapTo(HashSet()) { it.id }
        val uris = existing.mapTo(HashSet()) { it.uri.toString() }
        val fresh = incoming.filter { it.id !in ids && it.uri.toString() !in uris }
        return if (fresh.isEmpty()) existing else existing + fresh
    }

    // ── Library ───────────────────────────────────────────────────────────────

    fun getAll(): List<FontItem> = _fonts.value
    fun getById(id: String): FontItem? = _fonts.value.find { it.id == id } ?: tempFonts[id]
    fun isInLibrary(id: String) = _fonts.value.any { it.id == id }

    /** Adds fonts not already present (by id or uri). Returns how many were added. */
    fun addFonts(items: List<FontItem>): Int {
        var added = 0
        _fonts.update { cur ->
            val next = mergeNew(cur, items)
            added = next.size - cur.size
            next
        }
        if (added > 0) requestCacheSave()
        return added
    }

    /** Adds new fonts and replaces existing ones with the same id (keeps original addedAt). */
    fun upsertFonts(items: List<FontItem>) {
        if (items.isEmpty()) return
        val byId = items.associateBy { it.id }
        _fonts.update { cur ->
            val replaced = cur.map { old -> byId[old.id]?.copy(addedAt = old.addedAt) ?: old }
            mergeNew(replaced, items)
        }
        requestCacheSave()
    }

    fun removeFonts(ids: Set<String>) {
        if (ids.isEmpty()) return
        val removed = _fonts.value.filter { it.id in ids }
        _fonts.update { cur -> cur.filter { it.id !in ids } }
        deleteImportedCopies(removed)
        _favorites.update { it - ids }
        persistPrefs()
        requestCacheSave()
    }

    /** Fonts imported from other apps live in filesDir/imported; delete the copy when the entry goes away. */
    private fun deleteImportedCopies(removed: List<FontItem>) {
        if (removed.none { it.uri.scheme == "file" }) return
        ioScope.launch {
            val dir = java.io.File(appContext.filesDir, "imported")
            for (f in removed) {
                val file = f.uri.path?.let { java.io.File(it) } ?: continue
                if (f.uri.scheme == "file" && file.parentFile == dir) file.delete()
            }
        }
    }

    fun removeFont(id: String) = removeFonts(setOf(id))

    /** User "remove from library": like [removeFonts], but folder fonts stay hidden across rescans. */
    fun hideFromLibrary(ids: Set<String>) {
        val uris = _fonts.value.filter { it.id in ids && it.sourceFolder.isNotEmpty() }.map { it.uri.toString() }
        if (uris.isNotEmpty()) _hidden.update { it + uris }
        removeFonts(ids)
    }

    fun isHidden(uri: String) = uri in _hidden.value

    /** Brings every hidden font back on the next scan (used by folder reload / folder removal). */
    fun clearHidden() {
        if (_hidden.value.isEmpty()) return
        _hidden.value = emptySet(); persistPrefs()
    }

    /** Removes fonts whose file uri is in [uris] (used after a confirmed storage delete). */
    fun removeByUris(uris: Collection<Uri>) {
        val set = uris.mapTo(HashSet()) { it.toString() }
        removeFonts(_fonts.value.filter { it.uri.toString() in set }.mapTo(HashSet()) { it.id })
    }

    fun removeFontsByFolder(folderUri: String) {
        removeFonts(_fonts.value.filter { it.sourceFolder == folderUri }.mapTo(HashSet()) { it.id })
    }

    /** Drops fonts of [folderUri] whose uri is no longer in [existingUris] (file deleted/moved outside the app). */
    fun pruneFolder(folderUri: String, existingUris: Set<String>, protect: (FontItem) -> Boolean = { false }): Int {
        val gone = _fonts.value.filter { it.sourceFolder == folderUri && it.uri.toString() !in existingUris && !protect(it) }
        if (gone.isNotEmpty()) removeFonts(gone.mapTo(HashSet()) { it.id })
        return gone.size
    }

    /** After the underlying file was renamed: same font (id, favourites, settings), new location. */
    fun updateFontUri(fontId: String, newUri: Uri) {
        _fonts.update { cur -> cur.map { if (it.id == fontId) it.copy(uri = newUri) else it } }
        tempFonts[fontId]?.let { tempFonts[fontId] = it.copy(uri = newUri) }
        requestCacheSave()
    }

    fun updateFontMeta(fontId: String, newMeta: FontMeta) {
        _fonts.update { cur ->
            cur.map { if (it.id == fontId) it.copy(meta = newMeta, displayName = newMeta.family.ifEmpty { it.displayName }) else it }
        }
        tempFonts[fontId]?.let {
            tempFonts[fontId] = it.copy(meta = newMeta, displayName = newMeta.family.ifEmpty { it.displayName })
        }
        requestCacheSave()
    }

    // ── Temp fonts (opened from other apps) ───────────────────────────────────

    fun addTempFont(font: FontItem) { tempFonts[font.id] = font }
    fun removeTempFont(id: String) { tempFonts.remove(id) }

    // ── Favorites ─────────────────────────────────────────────────────────────

    fun isFavorite(id: String) = id in _favorites.value

    fun toggleFavorite(id: String) {
        _favorites.update { if (id in it) it - id else it + id }
        persistPrefs()
    }

    /** Adds or removes all [ids] from favorites with a single write. */
    fun setFavorite(ids: Collection<String>, favorite: Boolean) {
        if (ids.isEmpty()) return
        _favorites.update { if (favorite) it + ids else it - ids.toSet() }
        persistPrefs()
    }

    // ── Folders ───────────────────────────────────────────────────────────────

    fun saveFolderUri(uri: Uri) {
        _folders.update { if (uri.toString() in it) it else it + uri.toString() }
        persistPrefs()
    }

    /** Forgets the folder, its fonts, and releases the persisted SAF permission. */
    fun removeSavedFolder(uri: Uri) {
        val key = uri.toString()
        _folders.update { it - key }
        if (_folders.value.isEmpty()) _hidden.value = emptySet()
        removeFontsByFolder(key)
        persistPrefs()
        try {
            appContext.contentResolver.releasePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (_: Exception) {}
    }

    fun getSavedFolderUris(): List<Uri> = _folders.value.map { Uri.parse(it) }

    // ── Settings ──────────────────────────────────────────────────────────────

    fun saveSettings() = persistPrefs()

    inline fun updateSettings(transform: (AppSettings) -> AppSettings) {
        settings = transform(settings)
        saveSettings()
    }

    // ── Sample text / language helpers ────────────────────────────────────────

    private class VisibleCache(val source: AppSettings, val isos: Set<String>)
    @Volatile private var visibleCache: VisibleCache? = null

    /** ISO codes currently visible (above the divider). Cached per settings instance. */
    fun visibleIsos(): Set<String> {
        val s = settings
        visibleCache?.let { if (it.source === s) return it.isos }
        val div = s.dividerPosition
        val isos = if (div < 0) s.langOrder.toSet() else s.langOrder.take(div).toSet()
        visibleCache = VisibleCache(s, isos)
        return isos
    }

    /**
     * Best sample text for a font card / preview.
     * 1. Embedded sample text (if preferMetaSample)  2. first visible supported language
     * 3. first visible language  4. pangram
     */
    fun getSampleText(font: FontItem): String {
        val s = settings
        val m = font.meta
        // Fonts opened from other apps (not in the library) may use a dedicated text; blank falls through to the automatic choice
        if (s.dedicatedExternalSample && s.dedicatedExternalSampleText.isNotBlank() && !isInLibrary(font.id))
            return s.dedicatedExternalSampleText
        if (s.preferMetaSample && m.sampleText.isNotEmpty()) return m.sampleText
        val visible = visibleIsos()
        val fromSupported = s.langOrder.firstNotNullOfOrNull { iso ->
            if (iso !in visible) return@firstNotNullOfOrNull null
            val lang = LANG_BY_ISO[iso] ?: return@firstNotNullOfOrNull null
            if (lang.requiredChars.all { m.coverage.contains(it) }) s.langSamplesByIso[iso]?.ifEmpty { null } else null
        }
        if (fromSupported != null) return fromSupported
        return s.langOrder.firstNotNullOfOrNull { iso ->
            if (iso !in visible) null else s.langSamplesByIso[iso]?.ifEmpty { null }
        } ?: "The quick brown fox jumps over the lazy dog"
    }

    /** Sample text for one ISO code (user text, else built-in default). */
    fun getSampleForIso(isoCode: String): String? =
        settings.langSamplesByIso[isoCode]?.ifEmpty { null } ?: defaultLanguageSamples()[isoCode]

    /** First visible language of [scriptCode] (in langOrder) that the font supports, else first visible. */
    fun getDefaultSampleForScript(font: FontItem, scriptCode: String): String? {
        val s = settings
        val cov = font.meta.coverage
        val scriptLangs = languagesForScript(scriptCode)
        val scriptIsos = scriptLangs.mapTo(HashSet()) { it.isoCode }
        val visible = visibleIsos()
        return s.langOrder.firstNotNullOfOrNull { iso ->
            if (iso !in visible || iso !in scriptIsos) return@firstNotNullOfOrNull null
            val lang = LANG_BY_ISO[iso] ?: return@firstNotNullOfOrNull null
            if (lang.requiredChars.all { cov.contains(it) }) s.langSamplesByIso[iso]?.ifEmpty { null } else null
        } ?: s.langOrder.firstNotNullOfOrNull { iso ->
            if (iso !in visible || iso !in scriptIsos) null else s.langSamplesByIso[iso]?.ifEmpty { null }
        }
    }

    /** Visible languages of [scriptCode] the font supports, in langOrder; empty when fewer than 2. */
    fun getSupportedLanguages(font: FontItem, scriptCode: String): List<LanguageDef> {
        val visible = visibleIsos()
        return supportedLanguages(scriptCode, font.meta.coverage, settings.langOrder)
            .filter { it.isoCode in visible }
            .let { if (it.size <= 1) emptyList() else it }
    }

    /** Script codes to show on a font card; a script is hidden if all its languages are below the divider. */
    fun orderedScriptCodesForFont(font: FontItem): List<String> {
        val fontScripts = font.meta.scriptCodes.toSet()
        val visible = visibleIsos()
        val seen = mutableSetOf<String>()
        val ordered = mutableListOf<String>()
        fun hasVisibleLang(code: String) =
            languagesForScript(code).any { it.isoCode != "ansi" && it.isoCode in visible }
        for (iso in settings.langOrder) {
            if (iso == "ansi") continue
            val scriptCode = LANG_BY_ISO[iso]?.scriptCode ?: continue
            if (scriptCode in fontScripts && seen.add(scriptCode) && hasVisibleLang(scriptCode)) ordered.add(scriptCode)
        }
        for (code in font.meta.scriptCodes) {
            if (code == "ansi" || code in seen) continue
            if (hasVisibleLang(code)) ordered.add(code)
        }
        return ordered
    }
}

package app.mrm.fontlens.ui.list

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.mrm.fontlens.data.FontItem
import app.mrm.fontlens.data.FontListItem
import app.mrm.fontlens.data.FontRepository
import app.mrm.fontlens.data.SortOrder
import app.mrm.fontlens.data.scriptDisplayName
import app.mrm.fontlens.utils.SearchQuery
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Shared by the Library and Favorites screens (same fragment, different [setFavoritesOnly]). */
class FontListViewModel : ViewModel() {

    data class UiState(
        val items: List<FontListItem> = emptyList(),
        val shown: Int = 0,
        val total: Int = 0,
        val loaded: Boolean = false
    )

    private val favoritesOnly = MutableStateFlow(false)
    val query = MutableStateFlow("")
    /** Shared by Library and Favorites so both screens always sort the same way. */
    val sort: MutableStateFlow<SortOrder> get() = ListSort.order
    private val hideFavorites = MutableStateFlow(FontRepository.settings.hideFavoritesFromLibrary)
    val selection = MutableStateFlow<Set<String>>(emptySet())

    init {
        // The duplicate index is built lazily, the first time a query uses :dup:
        viewModelScope.launch {
            query.collect { if (SearchQuery.parse(it).usesDup) app.mrm.fontlens.utils.DupIndex.ensure(FontRepository.appContextOrNull() ?: return@collect) }
        }
    }

    fun setFavoritesOnly(value: Boolean) { favoritesOnly.value = value }
    /** Re-reads the "hide favorites from library" setting (it can change in Settings while this screen is stopped). */
    fun refreshSettings() { hideFavorites.value = FontRepository.settings.hideFavoritesFromLibrary }

    private data class Params(
        val onlyFavs: Boolean, val hideFavs: Boolean, val query: String, val order: SortOrder,
        val dups: Map<String, app.mrm.fontlens.utils.Duplicates.Entry>
    )

    @OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
    val state: StateFlow<UiState> = combine(
        FontRepository.fonts,
        FontRepository.favorites,
        combine(favoritesOnly, hideFavorites, query.debounce { if (it.isEmpty()) 0L else 150L }, sort, app.mrm.fontlens.utils.DupIndex.entries, ::Params)
    ) { fonts, favs, p -> build(fonts, favs, p.onlyFavs, p.hideFavs, p.query, p.order, p.dups) }
        .flowOn(Dispatchers.Default)
        .combine(FontRepository.ready) { s, ready -> s.copy(loaded = ready) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), UiState())

    private fun baseFonts(fonts: List<FontItem>, favs: Set<String>, onlyFavs: Boolean, hideFavs: Boolean): List<FontItem> = when {
        onlyFavs -> fonts.filter { it.id in favs }
        hideFavs -> fonts.filter { it.id !in favs }
        else -> fonts
    }

    private fun build(
        fonts: List<FontItem>, favs: Set<String>, onlyFavs: Boolean, hideFavs: Boolean, q: String, order: SortOrder,
        dups: Map<String, app.mrm.fontlens.utils.Duplicates.Entry>
    ): UiState {
        val base = baseFonts(fonts, favs, onlyFavs, hideFavs)
        val query = SearchQuery.parse(q)
        val filtered = if (query.isEmpty) base else base.filter { query.matches(FontFilter.factsOf(it, dups)) }
        val dupView = query.usesDup
        val sorted = if (dupView) {
            // Duplicate sets are listed together: byte-identical sets first, then same-font sets
            filtered.sortedWith(compareBy<FontItem>(
                { dups[it.id]?.kind != app.mrm.fontlens.utils.Duplicates.Kind.EXACT },
                { dups[it.id]?.group.orEmpty() }, { it.sortKey }
            ))
        } else when (order) {
            SortOrder.NAME_ASC  -> filtered.sortedBy { it.sortKey }
            SortOrder.NAME_DESC -> filtered.sortedByDescending { it.sortKey }
            SortOrder.DATE_ASC  -> filtered.sortedBy { it.addedAt }
            SortOrder.DATE_DESC -> filtered.sortedByDescending { it.addedAt }
            SortOrder.FOLDER    -> filtered.sortedWith(compareBy({ it.folderPath }, { it.sortKey }))
        }
        val items: List<FontListItem> = if (dupView || order != SortOrder.FOLDER) {
            sorted.map { FontListItem.Font(it) }
        } else {
            val out = ArrayList<FontListItem>(sorted.size + 8)
            var last: String? = null
            for (f in sorted) {
                if (f.folderPath != last) { out.add(FontListItem.FolderHeader(f.folderPath)); last = f.folderPath }
                out.add(FontListItem.Font(f))
            }
            out
        }
        return UiState(items, filtered.size, base.size)
    }

    // ── search suggestions ──────────────────────────────────────────────────

    /** Autocomplete for the command being typed; values come from the fonts shown on this screen. Call off the main thread. */
    fun suggestions(text: String): List<String> {
        val fonts by lazy { baseFonts(FontRepository.fonts.value, FontRepository.favorites.value, favoritesOnly.value, hideFavorites.value) }
        return SearchQuery.suggest(
            text,
            scripts = {
                fonts.flatMap { it.meta.scriptCodes }.groupingBy { it }.eachCount().entries
                    .sortedByDescending { it.value }.map { scriptDisplayName(it.key) }.distinct()
            },
            languages = {
                fonts.flatMap { FontFilter.languagesOf(it) }.groupingBy { it.first }.eachCount().entries
                    .sortedByDescending { it.value }.map { it.key }
            },
            types = {
                fonts.flatMap { SearchQuery.subfamilyWords(it.meta.subfamily.ifEmpty { it.meta.weightName }) }
                    .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.map { it.key }
            }
        )
    }

    // ── selection ────────────────────────────────────────────────────────────

    fun toggleSelected(id: String) { selection.value = selection.value.let { if (id in it) it - id else it + id } }
    fun startSelection(id: String) { if (selection.value.isEmpty()) selection.value = setOf(id) }
    fun clearSelection() { selection.value = emptySet() }
    fun toggleSelectAll() {
        val shown = state.value.items.mapNotNullTo(HashSet()) { (it as? FontListItem.Font)?.font?.id }
        selection.value = if (shown.isNotEmpty() && selection.value.containsAll(shown)) emptySet() else shown
    }
    fun selectAllShown() {
        selection.value = state.value.items.mapNotNullTo(HashSet()) { (it as? FontListItem.Font)?.font?.id }
    }
}

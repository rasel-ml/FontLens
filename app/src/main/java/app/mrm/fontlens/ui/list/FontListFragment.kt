package app.mrm.fontlens.ui.list

import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.ListPopupWindow
import android.widget.PopupWindow
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.os.bundleOf
import androidx.core.widget.ImageViewCompat
import android.content.res.ColorStateList
import androidx.recyclerview.widget.RecyclerView
import app.mrm.fontlens.utils.SearchQuery
import app.mrm.fontlens.utils.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import app.mrm.fontlens.MainActivity
import app.mrm.fontlens.R
import android.text.Editable
import android.text.TextWatcher
import app.mrm.fontlens.data.FontListItem
import app.mrm.fontlens.data.FontRepository
import app.mrm.fontlens.data.SortOrder
import app.mrm.fontlens.data.ThemeMode
import app.mrm.fontlens.databinding.PopupSortBinding
import app.mrm.fontlens.databinding.FragmentFontListBinding
import app.mrm.fontlens.ui.DeleteFontDialog
import app.mrm.fontlens.utils.FolderScanner
import app.mrm.fontlens.utils.StorageDeleteHelper
import kotlinx.coroutines.launch

/**
 * One screen for both the Library and the Favorites tab. The nav graph passes `favorites=true` for the
 * Favorites destination; everything else is identical.
 */
class FontListFragment : Fragment() {

    private var _binding: FragmentFontListBinding? = null
    private val binding get() = _binding!!
    private val vm: FontListViewModel by viewModels()
    private var adapter: FontListAdapter? = null

    private val favoritesMode get() = arguments?.getBoolean(ARG_FAVORITES, false) ?: false

    // Must be created before the fragment starts (registers an activity-result launcher).
    private val deleter = StorageDeleteHelper(this) { deleted, requested -> onDeleteResult(deleted, requested) }

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) onFolderPicked(uri)
    }

    /** The one "add a folder" action: used by the floating +, the empty-state icon and the Font Folders menu row. */
    fun addFolder() = pickFolder.launch(null)

    private var libraryEmpty = false

    /** "+" visibility: hidden by the setting (kept INVISIBLE so the scroll-to-top button keeps its anchor) or while the Library is empty. */
    private fun updateFab() {
        if (_binding == null) return
        // With no "+" (Favorites, or hidden by the setting) scroll-to-top drops into its place (centred over where the 56dp button was); otherwise it sits above it
        val hidden = favoritesMode || FontRepository.settings.hideFloatingAddButton
        val dp = resources.displayMetrics.density
        (binding.fabTop.layoutParams as androidx.constraintlayout.widget.ConstraintLayout.LayoutParams).apply {
            val unset = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
            val parentId = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
            if (hidden) {
                bottomToTop = unset; bottomToBottom = parentId; startToStart = unset; endToEnd = parentId
                endToStart = unset; bottomMargin = (24 * dp).toInt(); marginEnd = (24 * dp).toInt()
            } else {
                bottomToBottom = unset; bottomToTop = R.id.fab_add; startToStart = R.id.fab_add; endToEnd = R.id.fab_add
                bottomMargin = (12 * dp).toInt(); marginEnd = 0
            }
            binding.fabTop.layoutParams = this
        }
        if (favoritesMode) return
        binding.fabAdd.visibility = when {
            FontRepository.settings.hideFloatingAddButton -> View.INVISIBLE
            libraryEmpty -> View.GONE
            else -> View.VISIBLE
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentFontListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        vm.setFavoritesOnly(favoritesMode)

        setupChrome()

        val a = FontListAdapter(
            scope = viewLifecycleOwner.lifecycleScope,
            onSampleClick = { font, text -> openPreview(font.id, text) },
            onFavoriteClick = { font -> FontRepository.toggleFavorite(font.id) },
            onRemoveClick = { font ->
                DeleteFontDialog.show(
                    requireContext(), font,
                    onRemoveFromLibrary = { FontRepository.hideFromLibrary(setOf(font.id)) },
                    onDeletePermanently = { deleter.delete(listOf(font.uri)) }
                )
            },
            onToggleSelect = vm::toggleSelected,
            onLongPress = vm::startSelection
        )
        adapter = a
        binding.rvFonts.layoutManager = LinearLayoutManager(requireContext())
        binding.rvFonts.adapter = a
        binding.rvFonts.setHasFixedSize(false)
        (binding.rvFonts.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)?.supportsChangeAnimations = false

        val backCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() { vm.clearSelection() }
        }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)

        setupSearch()
        setupScrollToTop()

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    vm.state.collect { s ->
                        a.submitList(s.items)
                        binding.tvCount.text = s.shown.toString()
                        val empty = s.loaded && s.items.isEmpty()
                        // The "+" button is hidden while the Library is empty (the big centred "+" takes over)
                        libraryEmpty = s.loaded && s.total == 0; updateFab()
                        binding.layoutEmpty.visibility = if (empty) View.VISIBLE else View.GONE
                        binding.rvFonts.visibility = if (empty) View.GONE else View.VISIBLE
                        renderEmptyIcon(vm.query.value.isNotBlank())
                        binding.tvEmpty.text = when {
                            vm.query.value.isNotBlank() -> getString(R.string.no_results)
                            favoritesMode -> getString(R.string.no_favorites)
                            else -> getString(R.string.no_fonts)
                        }
                        renderSelectionBar(vm.selection.value, s.total)
                    }
                }
                launch { FontRepository.favorites.collect { a.setFavorites(it); renderSelectionBar(vm.selection.value, vm.state.value.total) } }
                launch {
                    vm.selection.collect { sel ->
                        a.setSelection(sel)
                        backCallback.isEnabled = sel.isNotEmpty()
                        renderSelectionBar(sel, vm.state.value.total)
                    }
                }
                // Duplicate badges change while content hashes finish; rebind the visible cards
                launch { app.mrm.fontlens.utils.DupIndex.entries.collect { a.notifyItemRangeChanged(0, a.itemCount) } }
                launch { FolderScanner.state.collect { renderScan(it) } }
                if (!favoritesMode) launch { FolderScanner.events.collect { onScanEvent(it) } }
            }
        }
    }

    // ── chrome (toolbar / buttons) ───────────────────────────────────────────

    private fun setupChrome() {
        binding.tvTitle.setText(if (favoritesMode) R.string.favorites else R.string.library)
        if (favoritesMode) {
            binding.fabAdd.visibility = View.INVISIBLE
            updateFab()                                     // scroll-to-top takes the "+" corner on Favorites
            binding.btnHamburger.visibility = View.GONE
            binding.ivEmptyIcon.setImageResource(R.drawable.ic_star_sad)
            binding.ivEmptyIcon.isClickable = false
        } else {
            binding.btnHamburger.setOnClickListener { (activity as? MainActivity)?.openDrawer() }
            binding.fabAdd.setOnClickListener { addFolder() }
            binding.ivEmptyIcon.setOnClickListener { addFolder() }
        }

        // Sort and theme buttons behave the same on both screens
        binding.btnSort.setOnClickListener { showSortPopup(it) }
        applyThemeButton()
        binding.btnTheme.setOnClickListener {
            val next = if (FontRepository.settings.themeMode == ThemeMode.NIGHT) ThemeMode.DAY else ThemeMode.NIGHT
            FontRepository.updateSettings { it.copy(themeMode = next) }
            requireActivity().recreate()
        }

        binding.btnCancelSelection.setOnClickListener { vm.clearSelection() }
        binding.btnSelectAll.setOnClickListener { vm.toggleSelectAll() }
        binding.btnSelFavorite.setOnClickListener {
            val ids = vm.selection.value
            if (ids.isEmpty()) return@setOnClickListener
            val unfavorite = allFavorites(ids)
            FontRepository.setFavorite(ids, !unfavorite)
            toast(resources.getQuantityString(if (unfavorite) R.plurals.toast_removed_favorites else R.plurals.toast_added_favorites, ids.size, ids.size))
            vm.clearSelection()
        }
        binding.btnSelDelete.setOnClickListener { confirmDeleteSelection() }
    }

    /** Nothing matches the search/filter: a sad face that does nothing instead of the "+" (Library) or the sad star. */
    private fun renderEmptyIcon(noMatches: Boolean) {
        val icon = binding.ivEmptyIcon
        when {
            noMatches -> {
                icon.setImageResource(R.drawable.ic_sad_face)
                icon.isClickable = false; icon.isFocusable = false
                icon.contentDescription = null
            }
            favoritesMode -> {
                icon.setImageResource(R.drawable.ic_star_sad)
                icon.isClickable = false; icon.isFocusable = false
            }
            else -> {
                icon.setImageResource(R.drawable.ic_add_circle)
                icon.isClickable = true; icon.isFocusable = true
                icon.contentDescription = getString(R.string.add_fonts)
            }
        }
    }

    private fun applyThemeButton() {
        val mode = FontRepository.settings.themeMode
        binding.btnTheme.visibility = if (mode == ThemeMode.SYSTEM) View.GONE else View.VISIBLE
        binding.btnTheme.setImageResource(if (mode == ThemeMode.NIGHT) R.drawable.ic_moon else R.drawable.ic_sun)
    }

    private fun renderSelectionBar(sel: Set<String>, total: Int) {
        val selecting = sel.isNotEmpty()
        binding.toolbarNormal.visibility = if (selecting) View.GONE else View.VISIBLE
        binding.toolbarSelection.visibility = if (selecting) View.VISIBLE else View.GONE
        binding.searchLayout.visibility = if (selecting) View.GONE else View.VISIBLE
        if (selecting) suggestPopup?.dismiss()
        if (selecting) {
            binding.tvSelectedCount.text = getString(R.string.selected_count, sel.size, total)
            val shownIds = vm.state.value.items.mapNotNullTo(HashSet()) { (it as? FontListItem.Font)?.font?.id }
            val allSel = shownIds.isNotEmpty() && sel.containsAll(shownIds)
            binding.btnSelectAll.setImageResource(if (allSel) R.drawable.ic_unselect_all else R.drawable.ic_select_all)
            binding.btnSelectAll.contentDescription = getString(if (allSel) R.string.unselect_all else R.string.select_all)
            // Filled star = "remove from favorites" (everything selected is a favorite, always true on Favorites)
            val unfav = allFavorites(sel)
            binding.btnSelFavorite.setImageResource(if (unfav) R.drawable.ic_star else R.drawable.ic_star_outline)
            ImageViewCompat.setImageTintList(binding.btnSelFavorite,
                if (unfav) ColorStateList.valueOf(ThemeManager.activePalette.accent)
                else androidx.appcompat.content.res.AppCompatResources.getColorStateList(requireContext(), R.color.ic_tint_secondary))
            binding.btnSelFavorite.contentDescription = getString(if (unfav) R.string.cd_remove_from_favorites else R.string.cd_add_to_favorites)
        }
    }

    private fun allFavorites(ids: Set<String>): Boolean {
        val favs = FontRepository.favorites.value
        return ids.isNotEmpty() && ids.all { it in favs }
    }

    private fun renderScan(s: FolderScanner.State) {
        binding.layoutScan.visibility = if (s.active) View.VISIBLE else View.GONE
        if (!s.active) return
        binding.progressScan.isIndeterminate = s.total <= 0
        binding.progressScan.max = s.total.coerceAtLeast(1)
        binding.progressScan.progress = s.done
        binding.tvScanStatus.text = getString(R.string.scan_progress, s.done, s.total)
    }

    private fun onScanEvent(e: FolderScanner.Event) {
        when (e) {
            is FolderScanner.Event.Loaded -> toast(
                if (e.found == 0) getString(R.string.scan_none, e.folder)
                else if (e.added == e.found) resources.getQuantityString(R.plurals.scan_done_all, e.added, e.added)
                else resources.getQuantityString(R.plurals.scan_done, e.added, e.added, e.found, e.folder))
            is FolderScanner.Event.Unreadable -> toast(getString(R.string.scan_unreadable, e.folder))
        }
    }

    // ── actions ──────────────────────────────────────────────────────────────

    private fun openPreview(fontId: String, sample: String) {
        findNavController().navigate(R.id.previewFragment, bundleOf(
            "fontId" to fontId, "tempMode" to false, "initialSampleText" to sample))
    }

    private fun onFolderPicked(uri: Uri) {
        val resolver = requireContext().contentResolver
        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val persisted = try { resolver.takePersistableUriPermission(uri, rw); true } catch (_: Exception) {
            try { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION); true }
            catch (_: Exception) { false }
        }
        if (!persisted) { toast(getString(R.string.folder_permission_failed)); return }
        FontRepository.saveFolderUri(uri)
        FolderScanner.scanFolder(requireContext(), uri)
    }

    private fun confirmDeleteSelection() {
        val ids = vm.selection.value
        if (ids.isEmpty()) return
        val ctx = requireContext()
        AlertDialog.Builder(ctx)
            .setTitle(resources.getQuantityString(R.plurals.delete_n_title, ids.size, ids.size))
            .setMessage(R.string.delete_n_message)
            .setPositiveButton(R.string.delete_from_storage) { _, _ ->
                AlertDialog.Builder(ctx)
                    .setTitle(resources.getQuantityString(R.plurals.perm_delete_n_title, ids.size, ids.size))
                    .setMessage(R.string.cannot_be_undone)
                    .setPositiveButton(R.string.delete) { _, _ ->
                        val uris = ids.mapNotNull { FontRepository.getById(it)?.uri }
                        vm.clearSelection()
                        deleter.delete(uris)     // library is updated only for files really deleted
                    }
                    .setNegativeButton(R.string.cancel, null).show()
            }
            .setNeutralButton(R.string.remove_from_library) { _, _ ->
                FontRepository.hideFromLibrary(ids)
                vm.clearSelection()
                toast(resources.getQuantityString(R.plurals.toast_removed, ids.size, ids.size))
            }
            .setNegativeButton(R.string.cancel, null).show()
    }

    private fun onDeleteResult(deleted: List<Uri>, requested: Int) {
        if (deleted.isNotEmpty()) FontRepository.removeByUris(deleted)
        if (_binding == null && context == null) return
        val ctx = context ?: return
        Toast.makeText(ctx, when {
            deleted.size == requested -> ctx.resources.getQuantityString(R.plurals.toast_deleted_all, deleted.size, deleted.size)
            deleted.isEmpty() -> ctx.getString(R.string.toast_delete_failed)
            else -> ctx.resources.getQuantityString(R.plurals.toast_deleted_some, requested, deleted.size, requested)
        }, Toast.LENGTH_SHORT).show()
    }

    /** Floating popup under the Sort button: "Sort by" (Name/Date/Folder) and "Order" (Ascending/Descending). */
    private fun showSortPopup(anchor: View) {
        val pb = PopupSortBinding.inflate(LayoutInflater.from(requireContext()))
        val density = resources.displayMetrics.density
        val screenW = resources.displayMetrics.widthPixels
        val margin = (12 * density).toInt()
        // 60% of the former 280dp, but never narrower than the content needs at the current font/display scale
        pb.root.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
        val width = maxOf((168 * density).toInt(), pb.root.measuredWidth).coerceAtMost(screenW - 2 * margin)
        val popup = PopupWindow(pb.root, width, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.isOutsideTouchable = true
        popup.elevation = 12f * resources.displayMetrics.density

        val current = vm.sort.value
        val field = ListSort.fieldOf(current)
        val asc = when (current) {
            SortOrder.NAME_DESC, SortOrder.DATE_DESC -> false
            SortOrder.FOLDER -> true            // folders have a single order
            else -> true
        }
        when (field) {
            ListSort.Field.NAME -> pb.rbFieldName
            ListSort.Field.DATE -> pb.rbFieldDate
            ListSort.Field.FOLDER -> pb.rbFieldFolder
        }.isChecked = true
        (if (asc) pb.rbOrderAsc else pb.rbOrderDesc).isChecked = true
        if (field == ListSort.Field.FOLDER) {
            // Folder sorting has one fixed order (ascending); show that but do not offer a choice
            pb.rbOrderAsc.isEnabled = false; pb.rbOrderDesc.isEnabled = false
            pb.rgSortOrder.alpha = 0.4f
        }

        pb.rgSortField.setOnCheckedChangeListener { _, id ->
            ListSort.select(when (id) {
                R.id.rb_field_date -> ListSort.Field.DATE
                R.id.rb_field_folder -> ListSort.Field.FOLDER
                else -> ListSort.Field.NAME
            }, null)
            popup.dismiss()
        }
        pb.rgSortOrder.setOnCheckedChangeListener { _, id ->
            ListSort.select(field, id == R.id.rb_order_asc)
            popup.dismiss()
        }
        popup.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        // Directly under the Sort button, flush to the right side of the screen with a 4dp margin
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val left = screenW - margin - width
        popup.showAsDropDown(anchor, left - loc[0], 0)
    }

    // ── search box: autocomplete for filter commands ─────────────────────────

    private var suggestJob: Job? = null
    private var suggestPopup: ListPopupWindow? = null

    private fun setupSearch() {
        binding.etSearch.setText(vm.query.value)
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable?) {
                val text = e?.toString().orEmpty()
                vm.query.value = text
                updateSuggestions(text)
            }
        })
        binding.etSearch.setOnFocusChangeListener { _, focused ->
            if (focused) updateSuggestions(binding.etSearch.text?.toString().orEmpty()) else suggestPopup?.dismiss()
        }
    }

    private fun updateSuggestions(text: String) {
        suggestJob?.cancel()
        suggestJob = viewLifecycleOwner.lifecycleScope.launch {
            val items = withContext(Dispatchers.Default) { vm.suggestions(text) }
            if (_binding == null) return@launch
            if (items.isEmpty() || !binding.etSearch.hasFocus()) { suggestPopup?.dismiss(); return@launch }
            val popup = suggestPopup ?: ListPopupWindow(requireContext()).also { pw ->
                pw.anchorView = binding.searchLayout
                pw.isModal = false                                    // keep typing while it is open
                pw.inputMethodMode = ListPopupWindow.INPUT_METHOD_NEEDED
                pw.setBackgroundDrawable(androidx.core.content.ContextCompat.getDrawable(requireContext(), R.drawable.bg_popup))
                pw.setOnItemClickListener { _, _, pos, _ ->
                    val picked = pw.listView?.adapter?.getItem(pos) as? String ?: return@setOnItemClickListener
                    val et = binding.etSearch
                    val updated = SearchQuery.apply(et.text?.toString().orEmpty(), picked)
                    et.setText(updated)
                    et.setSelection(updated.length)
                }
                suggestPopup = pw
            }
            popup.setAdapter(ArrayAdapter(requireContext(), R.layout.item_suggestion, items))
            popup.width = binding.searchLayout.width
            // Five rows are visible; with more suggestions the list scrolls
            popup.height = (minOf(items.size, MAX_VISIBLE_SUGGESTIONS) * 44 * resources.displayMetrics.density).toInt()
            popup.show()
            popup.listView?.divider = null
        }
    }

    // ── scroll to top ────────────────────────────────────────────────────────

    private fun setupScrollToTop() {
        val density = resources.displayMetrics.density
        val threshold = 600 * density
        var shown = false
        fun setShown(show: Boolean) {
            if (show == shown) return
            shown = show
            val fab = binding.fabTop
            if (show) {
                fab.alpha = 0f; fab.visibility = View.VISIBLE
                fab.animate().alpha(1f).setDuration(150).start()
            } else {
                fab.animate().alpha(0f).setDuration(150).withEndAction { if (!shown) fab.visibility = View.GONE }.start()
            }
        }
        binding.rvFonts.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                setShown(rv.computeVerticalScrollOffset() > threshold)
            }
        })
        binding.fabTop.setOnClickListener {
            val lm = binding.rvFonts.layoutManager as LinearLayoutManager
            // Smooth-scrolling across thousands of rows is slow and jumpy: jump close, then glide the rest
            if (lm.findFirstVisibleItemPosition() > 20) binding.rvFonts.scrollToPosition(20)
            binding.rvFonts.smoothScrollToPosition(0)
        }
    }

    private fun toast(msg: String) { context?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() } }

    override fun onResume() {
        super.onResume()
        if (_binding != null) {
            applyThemeButton()          // may have changed in Settings
            updateFab()                 // "hide floating add button" may have changed in Settings
            vm.refreshSettings()        // "hide favorites from library" may have changed in Settings
        }
    }

    override fun onDestroyView() {
        suggestPopup?.dismiss()
        suggestPopup = null
        binding.rvFonts.adapter = null
        adapter = null
        _binding = null
        super.onDestroyView()
    }

    companion object {
        const val ARG_FAVORITES = "favorites"
        private const val MAX_VISIBLE_SUGGESTIONS = 5
    }
}

package app.mrm.fontlens.ui.glyph

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import app.mrm.fontlens.R
import app.mrm.fontlens.data.FontItem
import app.mrm.fontlens.data.FontRepository
import app.mrm.fontlens.databinding.FragmentGlyphBinding
import app.mrm.fontlens.utils.FontFeaturesLoader
import app.mrm.fontlens.utils.ThemeManager
import app.mrm.fontlens.utils.TypefaceLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Wires up the glyph map screen. Pages are built on a background thread (large fonts have 10k+ glyphs).
 */
class GlyphUiHelper(
    private val binding: FragmentGlyphBinding,
    private val font: FontItem,
    private val scope: CoroutineScope,
    private val onNavigateBack: () -> Unit
) {
    private var allPages       = listOf<GlyphScriptDefs.BlockPage>()
    private var searchPages    = listOf<GlyphScriptDefs.BlockPage>()
    private var currentPageIdx = 0
    private var searchQuery    = ""
    private var searchMode     = "char"   // "char" | "unicode"
    private var lastNavDir     = 0         // +1 forward, -1 backward, 0 initial

    private lateinit var adapter: GlyphAdapter
    /** Coverage actually shown (empty glyphs removed unless the setting is on). */
    private var coverage = font.meta.coverage
    private lateinit var featureAdapter: FeatureAdapter
    private var columns        = 3
    private var featureColumns = 3

    /**
     * Search box width: never below its content (hint text + Aa/UN button, at the current font scale), grows into the
     * space left once the screen title is fully shown (+ a fixed gap), capped so it stays a compact field.
     */
    private fun fitSearchBox(dp: Float) {
        val tb = binding.toolbar
        val et = binding.etSearch
        fun apply() {
            val titleText = tb.title?.toString().orEmpty()
            val titleView = (0 until tb.childCount).map { tb.getChildAt(it) }
                .firstOrNull { it is android.widget.TextView && it.text?.toString() == titleText } as? android.widget.TextView
            val minW = (et.paint.measureText(et.hint?.toString().orEmpty()) + et.paddingStart + et.paddingEnd).toInt()
                .coerceAtLeast((112 * dp).toInt())
            var target = minW
            if (titleView != null && titleView.width > 0 && tb.width > 0) {
                val titleW = titleView.paint.measureText(titleText).toInt() + titleView.paddingLeft + titleView.paddingRight
                val badge = binding.tvGlyphCount
                // right edge of everything on the left: back button, title (full natural width) and the count chip
                val leftEnd = maxOf(titleView.left + titleW, if (badge.width > 0) badge.right else 0)
                val avail = tb.width - leftEnd - (15 * dp).toInt() - (10 * dp).toInt()
                target = avail.coerceIn(minW, maxOf(minW, (240 * dp).toInt()))
            }
            val lp = et.layoutParams
            if (lp.width != target) { lp.width = target; et.layoutParams = lp }
        }
        tb.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> apply() }
        tb.post { apply() }
    }

    fun setup() {
        val tf      = TypefaceLoader.getTypeface(font.id)
        val showAll = FontRepository.settings.glyphShowAll
        val p       = ThemeManager.activePalette
        val dp      = binding.root.context.resources.displayMetrics.density
        val ctx     = binding.root.context

        binding.toolbar.setNavigationOnClickListener { onNavigateBack() }

        fitSearchBox(dp)

        // ── Total glyph count badge ────────────────────────────────────────
        binding.tvGlyphCount.text = font.meta.coverage.size.toString()
        val badgeBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 20f * dp
            setColor(p.accent)
        }
        binding.tvGlyphCount.background = badgeBg
        binding.tvGlyphCount.setTextColor(Color.WHITE)

        // ── Single toggle button Aa ↔ UN ──────────────────────────────────
        styleToggleBtn(p, dp)
        binding.btnSearchToggle.setOnClickListener {
            searchMode = if (searchMode == "char") "unicode" else "char"
            styleToggleBtn(p, dp)
            reapplySearch()
        }

        // ── Search text ───────────────────────────────────────────────────
        binding.etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun afterTextChanged(e: Editable?) {
                searchQuery = e?.toString() ?: ""
                currentPageIdx = 0
                reapplySearch()
            }
        })

        // ── Adapter + grid ────────────────────────────────────────────────
        adapter = GlyphAdapter(tf, font.meta.coverage, showAll)
        // Auto column count: target cell size ~68dp, 4dp gap each side = 76dp per slot
        val dm          = ctx.resources.displayMetrics
        val screenWidthDp = dm.widthPixels / dm.density
        val cellSlotDp  = 76f   // cell width (68dp) + margins (4dp each side)
        columns         = (screenWidthDp / cellSlotDp).toInt().coerceAtLeast(3)
        featureColumns  = (screenWidthDp / 92f).toInt().coerceAtLeast(3)    // feature cells are a little wider
        featureAdapter  = FeatureAdapter(tf)
        binding.rvGlyphs.layoutManager = GridLayoutManager(ctx, columns)
        // 4dp spacing on every side of every cell → 8dp gap between cells, 4dp at edges
        val spacingPx = (4f * dm.density).toInt()
        binding.rvGlyphs.addItemDecoration(GridSpacingDecoration(spacingPx))
        binding.rvGlyphs.adapter = adapter

        // ── Pagination ────────────────────────────────────────────────────
        binding.btnPrev.setOnClickListener {
            if (currentPageIdx > 0) { lastNavDir = -1; currentPageIdx--; renderPage() }
        }
        binding.btnNext.setOnClickListener {
            if (currentPageIdx < activePages().size - 1) { lastNavDir = +1; currentPageIdx++; renderPage() }
        }

        binding.tvScriptName.text = ctx.getString(R.string.glyph_loading)
        scope.launch {
            val st = FontRepository.settings
            if (!st.glyphShowEmpty || !st.glyphShowWhitespace) {
                val feats = FontFeaturesLoader.load(ctx.applicationContext, font.id, font.uri)
                if (feats != null) {
                    val hidden = HashSet<Int>()
                    if (!st.glyphShowEmpty) hidden.addAll(feats.empty.codepoints)
                    if (!st.glyphShowWhitespace) hidden.addAll(feats.empty.whitespaceCodepoints)
                    if (hidden.isNotEmpty()) {
                        coverage = font.meta.coverage.without(hidden)
                        adapter = GlyphAdapter(tf, coverage, showAll)
                        binding.rvGlyphs.adapter = adapter
                        binding.tvGlyphCount.text = coverage.size.toString()
                    }
                }
            }
            val pages = withContext(Dispatchers.Default) {
                GlyphScriptDefs.buildPages(coverage, showAll)
                    .sortedByDescending { it.presentCount.toDouble() / it.blockSize.coerceAtLeast(1) }
            }
            allPages = pages
            searchPages = pages
            renderPage()
            loadFeatures()
        }
    }

    private fun useGlyphAdapter() {
        if (binding.rvGlyphs.adapter !== adapter) {
            binding.rvGlyphs.adapter = adapter
            (binding.rvGlyphs.layoutManager as GridLayoutManager).spanCount = columns
        }
    }

    private fun statsText(page: GlyphScriptDefs.BlockPage) = "${page.presentCount} / ${page.blockSize}"

    // ── Character categories ────────────────────────────────────────────────

    private var category = GlyphCategory.UNICODE
    private var featureCells = mapOf<GlyphCategory, List<FeatureCell>>()
    private var contextualRules = 0

    private fun loadFeatures() {
        scope.launch {
            val ctx = binding.root.context.applicationContext
            val feats = FontFeaturesLoader.load(ctx, font.id, font.uri) ?: return@launch
            val map = LinkedHashMap<GlyphCategory, List<FeatureCell>>()
            if (feats.combiningMarks.isNotEmpty()) map[GlyphCategory.COMBINING] = feats.combiningMarks.map { FeatureCell.mark(it) }
            for ((cat, r) in feats.categories) {
                val g = cat.toGlyphCategory()
                if (g == GlyphCategory.CONTEXTUAL) contextualRules = r.total
                if (r.entries.isNotEmpty()) map[g] = r.entries.map { FeatureCell.from(it) }
            }
            featureCells = GlyphCategory.values().filter { it in map }.associateWith { map.getValue(it) }
            buildCategoryBar()
        }
    }

    private fun buildCategoryBar() {
        val ctx = binding.root.context
        val dp = ctx.resources.displayMetrics.density
        val row = binding.categoryRow
        row.removeAllViews()
        val cats = GlyphCategory.values().filter {
            it == GlyphCategory.UNICODE || it in featureCells || (it == GlyphCategory.CONTEXTUAL && contextualRules > 0)
        }
        if (cats.size == 1) { binding.categoryBar.visibility = android.view.View.GONE; return }     // plain font: nothing to switch between
        binding.categoryBar.visibility = android.view.View.VISIBLE
        for (c in cats) {
            val chip = TextView(ctx).apply {
                text = c.label(ctx)
                textSize = 13f
                gravity = android.view.Gravity.CENTER
                setPadding((14 * dp).toInt(), 0, (14 * dp).toInt(), 0)
                isClickable = true; isFocusable = true
                tag = c
                setOnClickListener { selectCategory(c) }
            }
            row.addView(chip, android.widget.LinearLayout.LayoutParams(-2, (32 * dp).toInt()).apply { marginEnd = (6 * dp).toInt() })
        }
        styleChips()
    }

    private fun styleChips() {
        val p = ThemeManager.activePalette
        val dp = binding.root.context.resources.displayMetrics.density
        for (i in 0 until binding.categoryRow.childCount) {
            val tv = binding.categoryRow.getChildAt(i) as TextView
            val on = tv.tag == category
            val dim = tv.tag == GlyphCategory.CONTEXTUAL && GlyphCategory.CONTEXTUAL !in featureCells
            tv.background = GradientDrawable().apply {
                cornerRadius = 16f * dp
                setColor(if (on) Color.argb(75, Color.red(p.accent), Color.green(p.accent), Color.blue(p.accent)) else Color.TRANSPARENT)
                setStroke(dp.toInt().coerceAtLeast(1), if (on) p.accent else p.textMuted)
            }
            tv.setTextColor(if (on) p.accent else p.textMuted)
            tv.alpha = if (dim) 0.55f else 1f
        }
    }

    private fun selectCategory(c: GlyphCategory) {
        val ctx = binding.root.context
        if (c == GlyphCategory.CONTEXTUAL && c !in featureCells) {
            android.widget.Toast.makeText(ctx, ctx.resources.getQuantityString(R.plurals.glyph_contextual_note, contextualRules, contextualRules), android.widget.Toast.LENGTH_LONG).show()
            return
        }
        if (c == category) return
        category = c
        styleChips()
        applyCategory()
    }

    private fun applyCategory() {
        if (category == GlyphCategory.UNICODE) {
            binding.paginationBar.visibility = android.view.View.VISIBLE
            lastNavDir = 0
            reapplySearch()
        } else {
            binding.paginationBar.visibility = android.view.View.GONE
            renderFeatureCategory()
        }
    }

    private fun renderFeatureCategory() {
        val ctx = binding.root.context
        val p = ThemeManager.activePalette
        val all = featureCells[category].orEmpty()
        val q = searchQuery.trim()
        val cells = if (q.isEmpty()) all else all.filter { c ->
            val shown = c.text.removePrefix("\u25CC")
            if (searchMode == "unicode") {
                val u = q.uppercase().removePrefix("U+")
                shown.codePoints().toArray().any { "%04X".format(it).contains(u) }
            } else q.any { ch -> shown.contains(ch) }
        }
        listOf(binding.tvScriptName, binding.tvScriptPrev, binding.tvScriptNext).forEach { it.animate().cancel(); it.scaleX = 1f; it.scaleY = 1f }
        binding.tvScriptName.text = category.label(ctx)
        binding.tvScriptName.alpha = 1f
        binding.tvScriptName.setTextColor(p.textPrimary)
        binding.tvScriptStats.alpha = 1f
        binding.tvScriptStats.text = if (q.isEmpty()) "${all.size}" else "${cells.size} / ${all.size}"
        binding.tvScriptPrev.text = ""; binding.tvScriptPrev.alpha = 0f
        binding.tvScriptNext.text = ""; binding.tvScriptNext.alpha = 0f
        binding.tvScriptPrev.setOnClickListener(null); binding.tvScriptNext.setOnClickListener(null)
        if (binding.rvGlyphs.adapter !== featureAdapter) {
            binding.rvGlyphs.adapter = featureAdapter
            (binding.rvGlyphs.layoutManager as GridLayoutManager).spanCount = featureColumns
        }
        featureAdapter.update(cells, TypefaceLoader.getTypeface(font.id))
    }

    private fun activePages() = if (searchQuery.isBlank()) allPages else searchPages

    private fun reapplySearch() {
        if (category != GlyphCategory.UNICODE) { renderFeatureCategory(); return }
        if (searchQuery.isBlank()) { searchPages = allPages; renderPage(); return }
        val q = searchQuery.trim()
        if (q.isEmpty()) { searchPages = allPages; renderPage(); return }
        searchPages = allPages.mapNotNull { page ->
            val matched = page.codepoints.filter { cp ->
                when (searchMode) {
                    "unicode" -> {
                        // Zero-padded hex, so "41" and "0041" both find U+0041; "U+" prefix is optional.
                        val hex = "%04X".format(cp)
                        hex.contains(q.uppercase().removePrefix("U+"))
                    }
                    else -> {
                        // Exact character match — each input character is matched individually
                        // e.g. query "A" shows only U+0041, query "a" shows only U+0061
                        try {
                            val ch = String(Character.toChars(cp))
                            q.any { inputChar -> ch == inputChar.toString() }
                        } catch (e: Exception) { false }
                    }
                }
            }
            if (matched.isEmpty()) null else page.copy(codepoints = matched)
        }
        renderPage()
    }

    private fun renderPage() {
        val pages = activePages()
        if (pages.isEmpty()) {
            binding.tvScriptName.text  = if (allPages.isEmpty() && searchQuery.isBlank()) "" else binding.root.context.getString(R.string.no_results_short)
            binding.tvScriptStats.text = ""
            binding.tvPage.text        = "0 / 0"
            binding.btnPrev.alpha      = 0.3f
            binding.btnNext.alpha      = 0.3f
            binding.tvScriptPrev.text  = ""
            binding.tvScriptNext.text  = ""
            useGlyphAdapter()
            adapter.update(emptyList(), false, null)
            return
        }
        val safeIdx = currentPageIdx.coerceIn(0, pages.size - 1)
        currentPageIdx = safeIdx
        val page     = pages[safeIdx]
        val showAll  = FontRepository.settings.glyphShowAll
        val p        = ThemeManager.activePalette
        val prevPage = if (safeIdx > 0) pages[safeIdx - 1] else null
        val nextPage = if (safeIdx < pages.size - 1) pages[safeIdx + 1] else null

        // ── Static content (no animation) ────────────────────────────────
        binding.tvPage.text = "${safeIdx + 1} / ${pages.size}"
        binding.btnPrev.alpha = if (safeIdx > 0) 1f else 0.3f
        binding.btnNext.alpha = if (safeIdx < pages.size - 1) 1f else 0.3f

        binding.tvScriptPrev.setOnClickListener {
            if (prevPage != null) { lastNavDir = -1; currentPageIdx--; renderPage() }
        }
        binding.tvScriptNext.setOnClickListener {
            if (nextPage != null) { lastNavDir = +1; currentPageIdx++; renderPage() }
        }

        // ── Glyph grid ────────────────────────────────────────────────────
        val tf = TypefaceLoader.getTypeface(font.id)
        useGlyphAdapter()
        adapter.update(page.codepoints, showAll, tf)

        // ── Script label morph animation ──────────────────────────────────
        // On first load (lastNavDir == 0) just set values directly.
        if (lastNavDir == 0) {
            applyScriptLabels(page, prevPage, nextPage, p)
            return
        }

        // The idea:
        //   Moving FORWARD (+1): the old "next" label (small, dim, right) morphs into
        //     the center (large, bright), old "center" morphs out to the left (small, dim).
        //   Moving BACKWARD (-1): mirror of the above.
        //
        // We achieve this by animating textSize (via scaleX/scaleY on the TextView) and
        // alpha, then snapping to final values at end. TextSize can't be animated directly
        // so we use scale: center text is scale 1.0 (15sp), side texts are scale ~0.73 (11sp).
        val SCALE_CENTER = 1.0f
        val SCALE_SIDE   = 11f / 15f   // ≈ 0.733
        val DUR          = 260L

        val interp = android.view.animation.DecelerateInterpolator(1.8f)

        if (lastNavDir > 0) {
            // ── Forward: next → center, center → prev, prev disappears ───
            // Set current labels to their START state (pre-animation values)
            binding.tvScriptName.text  = prevPage?.name ?: ""   // was center
            binding.tvScriptName.alpha = 1f
            binding.tvScriptName.scaleX = SCALE_CENTER; binding.tvScriptName.scaleY = SCALE_CENTER
            binding.tvScriptName.setTextColor(p.textPrimary)

            binding.tvScriptPrev.text  = ""   // prev disappears
            binding.tvScriptPrev.alpha = 0f

            binding.tvScriptNext.text  = page.name   // was next, becomes new center
            binding.tvScriptNext.alpha = 0.5f
            binding.tvScriptNext.scaleX = SCALE_SIDE; binding.tvScriptNext.scaleY = SCALE_SIDE
            binding.tvScriptNext.setTextColor(p.textMuted)

            // Animate center → left (shrink, dim)
            binding.tvScriptName.animate().cancel()
            binding.tvScriptName.animate()
                .scaleX(SCALE_SIDE).scaleY(SCALE_SIDE)
                .alpha(0.5f)
                .setDuration(DUR).setInterpolator(interp)
                .withEndAction {
                    // After animation snap everything to final state
                    applyScriptLabels(page, prevPage, nextPage, p)
                }.start()

            // Animate next → center (grow, brighten)
            binding.tvScriptNext.animate().cancel()
            binding.tvScriptNext.animate()
                .scaleX(SCALE_CENTER).scaleY(SCALE_CENTER)
                .alpha(1f)
                .setDuration(DUR).setInterpolator(interp)
                .start()

        } else {
            // ── Backward: prev → center, center → next, next disappears ──
            binding.tvScriptName.text  = nextPage?.name ?: ""   // was center
            binding.tvScriptName.alpha = 1f
            binding.tvScriptName.scaleX = SCALE_CENTER; binding.tvScriptName.scaleY = SCALE_CENTER
            binding.tvScriptName.setTextColor(p.textPrimary)

            binding.tvScriptNext.text  = ""   // next disappears
            binding.tvScriptNext.alpha = 0f

            binding.tvScriptPrev.text  = page.name   // was prev, becomes new center
            binding.tvScriptPrev.alpha = 0.5f
            binding.tvScriptPrev.scaleX = SCALE_SIDE; binding.tvScriptPrev.scaleY = SCALE_SIDE
            binding.tvScriptPrev.setTextColor(p.textMuted)

            // Animate center → right (shrink, dim)
            binding.tvScriptName.animate().cancel()
            binding.tvScriptName.animate()
                .scaleX(SCALE_SIDE).scaleY(SCALE_SIDE)
                .alpha(0.5f)
                .setDuration(DUR).setInterpolator(interp)
                .withEndAction {
                    applyScriptLabels(page, prevPage, nextPage, p)
                }.start()

            // Animate prev → center (grow, brighten)
            binding.tvScriptPrev.animate().cancel()
            binding.tvScriptPrev.animate()
                .scaleX(SCALE_CENTER).scaleY(SCALE_CENTER)
                .alpha(1f)
                .setDuration(DUR).setInterpolator(interp)
                .start()
        }

        // Stats counter fades in
        binding.tvScriptStats.alpha = 0f
        binding.tvScriptStats.text  = statsText(page)
        binding.tvScriptStats.animate().alpha(1f).setDuration(200).start()
    }

    /** Snap all three labels to their final resting values instantly (no animation). */
    private fun applyScriptLabels(
        page: GlyphScriptDefs.BlockPage,
        prevPage: GlyphScriptDefs.BlockPage?,
        nextPage: GlyphScriptDefs.BlockPage?,
        p: ThemeManager.Palette
    ) {
        binding.tvScriptName.text   = page.name
        binding.tvScriptName.alpha  = 1f
        binding.tvScriptName.scaleX = 1f; binding.tvScriptName.scaleY = 1f
        binding.tvScriptName.setTextColor(p.textPrimary)

        binding.tvScriptStats.text  = statsText(page)
        binding.tvScriptStats.alpha = 1f

        binding.tvScriptPrev.text   = prevPage?.name ?: ""
        binding.tvScriptPrev.alpha  = if (prevPage != null) 0.5f else 0f
        binding.tvScriptPrev.scaleX = 1f; binding.tvScriptPrev.scaleY = 1f
        binding.tvScriptPrev.setTextColor(p.textMuted)

        binding.tvScriptNext.text   = nextPage?.name ?: ""
        binding.tvScriptNext.alpha  = if (nextPage != null) 0.5f else 0f
        binding.tvScriptNext.scaleX = 1f; binding.tvScriptNext.scaleY = 1f
        binding.tvScriptNext.setTextColor(p.textMuted)
    }

    private fun styleToggleBtn(p: ThemeManager.Palette, dp: Float) {
        val isChar = searchMode == "char"
        binding.btnSearchToggle.setImageResource(if (isChar) R.drawable.ic_letter_aa else R.drawable.ic_unicode)
        // Round button: cornerRadius = 50% makes it a pill/circle
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 100f * dp   // fully round
            setColor(Color.argb(75,
                Color.red(p.accent), Color.green(p.accent), Color.blue(p.accent)))
        }
        binding.btnSearchToggle.background = bg
        binding.btnSearchToggle.imageTintList = android.content.res.ColorStateList.valueOf(p.accent)
    }
}

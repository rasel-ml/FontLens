package app.mrm.fontlens.ui.list

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch
import app.mrm.fontlens.R
import app.mrm.fontlens.ui.Marquee
import app.mrm.fontlens.data.FontItem
import app.mrm.fontlens.data.FontListItem
import app.mrm.fontlens.data.FontRepository
import app.mrm.fontlens.data.scriptDisplayName
import app.mrm.fontlens.databinding.ItemFolderHeaderBinding
import app.mrm.fontlens.databinding.ItemFontCardBinding
import app.mrm.fontlens.utils.FontLoader
import app.mrm.fontlens.utils.ThemeManager
import app.mrm.fontlens.utils.TypefaceLoader

/**
 * Font cards. Rows are rebuilt only when their data changes: favourite / selection / typeface updates use
 * payloads so they never re-create the chip rows. Per-card chip choices live here (view state only).
 */
class FontListAdapter(
    private val scope: kotlinx.coroutines.CoroutineScope,
    private val onSampleClick: (FontItem, String) -> Unit,
    private val onFavoriteClick: (FontItem) -> Unit,
    private val onRemoveClick: (FontItem) -> Unit,
    private val onToggleSelect: (String) -> Unit,
    private val onLongPress: (String) -> Unit
) : ListAdapter<FontListItem, RecyclerView.ViewHolder>(DIFF) {

    private var selection: Set<String> = emptySet()
    private var favorites: Set<String> = emptySet()
    private val selectionMode get() = selection.isNotEmpty()

    /** Active script chip per font: -1 = embedded "Default" sample, 0..n-1 = script index. */
    private val activeScript = HashMap<String, Int>()
    /** Active language ISO per font (null = none). */
    private val activeIso = HashMap<String, String?>()

    /** Ordered script codes per font; invalidated when settings change. */
    private val codesCache = HashMap<String, List<String>>()
    private var codesSettings: Any? = null

    private fun codesFor(font: FontItem): List<String> {
        val s = FontRepository.settings
        if (codesSettings !== s) { codesCache.clear(); codesSettings = s }
        return codesCache.getOrPut(font.id) { FontRepository.orderedScriptCodesForFont(font) }
    }

    fun setSelection(new: Set<String>) {
        val old = selection
        selection = new
        val modeChanged = old.isEmpty() != new.isEmpty()
        if (modeChanged) { notifyItemRangeChanged(0, itemCount, PAYLOAD_SELECTION); return }
        val changed = (old - new) + (new - old)
        if (changed.isEmpty()) return
        currentList.forEachIndexed { i, it ->
            if (it is FontListItem.Font && it.font.id in changed) notifyItemChanged(i, PAYLOAD_SELECTION)
        }
    }

    fun setFavorites(new: Set<String>) {
        val old = favorites
        favorites = new
        val changed = (old - new) + (new - old)
        if (changed.isEmpty()) return
        currentList.forEachIndexed { i, it ->
            if (it is FontListItem.Font && it.font.id in changed) notifyItemChanged(i, PAYLOAD_FAVORITE)
        }
    }

    private fun notifyTypefaceReady(fontId: String) {
        val idx = currentList.indexOfFirst { it is FontListItem.Font && it.font.id == fontId }
        if (idx >= 0) notifyItemChanged(idx, PAYLOAD_TYPEFACE)
    }

    companion object {
        private const val TYPE_FONT = 0
        private const val TYPE_HEADER = 1
        private const val PAYLOAD_TYPEFACE = "typeface"
        private const val PAYLOAD_SELECTION = "selection"
        private const val PAYLOAD_FAVORITE = "favorite"

        val DIFF = object : DiffUtil.ItemCallback<FontListItem>() {
            override fun areItemsTheSame(a: FontListItem, b: FontListItem) = when {
                a is FontListItem.Font && b is FontListItem.Font -> a.font.id == b.font.id
                a is FontListItem.FolderHeader && b is FontListItem.FolderHeader -> a.path == b.path
                else -> false
            }
            // FontItem is immutable and the repository reuses instances, so equals() returns on its identity check.
            override fun areContentsTheSame(a: FontListItem, b: FontListItem) = when {
                a is FontListItem.Font && b is FontListItem.Font -> a.font == b.font
                else -> a == b
            }
        }
    }

    override fun getItemViewType(pos: Int) = when (getItem(pos)) {
        is FontListItem.Font -> TYPE_FONT
        is FontListItem.FolderHeader -> TYPE_HEADER
    }

    class FontVH(val b: ItemFontCardBinding) : RecyclerView.ViewHolder(b.root)
    class HeaderVH(val b: ItemFolderHeaderBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_FONT) FontVH(ItemFontCardBinding.inflate(inflater, parent, false))
        else HeaderVH(ItemFolderHeaderBinding.inflate(inflater, parent, false))
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is FontListItem.FolderHeader -> {
                val tv = (holder as HeaderVH).b.tvFolderHeader
                tv.text = item.path.ifEmpty { holder.itemView.context.getString(R.string.folder_root) }
                Marquee.apply(tv)
            }
            is FontListItem.Font -> bindFont(holder as FontVH, item.font)
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: List<Any>) {
        if (payloads.isEmpty() || holder !is FontVH) { super.onBindViewHolder(holder, position, payloads); return }
        val font = (getItem(position) as? FontListItem.Font)?.font ?: return
        val p = ThemeManager.activePalette
        for (payload in payloads) when (payload) {
            PAYLOAD_TYPEFACE -> applyTypeface(holder, font)
            PAYLOAD_SELECTION -> applySelection(holder, font, p)
            PAYLOAD_FAVORITE -> applyFavorite(holder, font, p)
        }
    }

    // ── bind ────────────────────────────────────────────────────────────────

    private fun bindFont(holder: FontVH, font: FontItem) {
        val b = holder.b
        val m = font.meta
        val p = ThemeManager.activePalette
        val ctx = holder.itemView.context
        val dp = ctx.resources.displayMetrics.density

        // Name · subfamily
        val family = m.family.ifEmpty { m.fullName.ifEmpty { font.displayName } }
        val sub = m.subfamily.ifEmpty { m.weightName }
        val ssb = SpannableStringBuilder(family)
        ssb.setSpan(StyleSpan(Typeface.BOLD), 0, family.length, 0)
        ssb.setSpan(ForegroundColorSpan(p.textPrimary), 0, family.length, 0)
        if (sub.isNotEmpty()) {
            val start = ssb.length
            ssb.append(" · ").append(sub)
            ssb.setSpan(ForegroundColorSpan(p.textMuted), start, ssb.length, 0)
            ssb.setSpan(RelativeSizeSpan(0.82f), start, ssb.length, 0)
        }
        b.tvFontName.text = ssb
        Marquee.apply(b.tvFontName)

        // File-type badge
        val ext = font.uri.path?.substringAfterLast('.', "")?.lowercase()
            ?.takeIf { it in FontLoader.FONT_EXTENSIONS }?.uppercase() ?: "FONT"
        val dupKind = app.mrm.fontlens.utils.DupIndex.entries.value[font.id]?.kind
        val dupTag = when (dupKind) {
            app.mrm.fontlens.utils.Duplicates.Kind.EXACT -> " · IDENTICAL"
            app.mrm.fontlens.utils.Duplicates.Kind.SAME_FONT -> " · SAME FONT"
            else -> ""
        }
        b.tvFontType.text = (if ("fvar" in font.meta.tables) "$ext · VR" else ext) + dupTag
        b.tvFontType.background = GradientDrawable().apply {
            cornerRadius = 7f * dp
            setColor(ColorUtils.setAlphaComponent(p.accent, 25))
            setStroke(dp.toInt().coerceAtLeast(1), p.accent)
        }
        b.tvFontType.setTextColor(p.accent)

        val iconBg = { GradientDrawable().apply { cornerRadius = 7f * dp; setColor(ColorUtils.setAlphaComponent(p.accent, 25)) } }
        b.btnFavorite.background = iconBg()
        b.btnRemove.background = iconBg()
        b.btnRemove.imageTintList = ColorStateList.valueOf(p.accent)

        // Chip rows
        val codes = codesFor(font)
        val showDefault = FontRepository.settings.preferMetaSample && m.sampleText.isNotEmpty()
        val stored = activeScript[font.id] ?: if (showDefault) -1 else 0
        val idx = when {
            codes.isEmpty() -> -1
            stored == -1 && showDefault -> -1
            stored !in codes.indices -> 0
            else -> stored
        }
        activeScript[font.id] = idx
        buildScriptRow(ctx, b, font, codes, showDefault, idx, p)
        val code = codes.getOrNull(idx)
        if (code != null && !m.isAnsiLegacy) buildLangRow(ctx, b, font, code, p) else b.hsvLangChips.visibility = View.GONE

        applyTypeface(holder, font)
        applyPreview(b, font, codes, showDefault, idx)
        applySelection(holder, font, p)
        applyFavorite(holder, font, p)

        b.btnFavorite.setOnClickListener { if (!selectionMode) onFavoriteClick(font) }
        b.btnRemove.setOnClickListener { if (!selectionMode) onRemoveClick(font) }
        b.root.setOnClickListener { if (selectionMode) onToggleSelect(font.id) }
        b.root.setOnLongClickListener { if (!selectionMode) onLongPress(font.id); true }
        b.tvPreviewLarge.setOnClickListener {
            if (selectionMode) onToggleSelect(font.id) else onSampleClick(font, b.tvPreviewLarge.text.toString())
        }
        b.tvPreviewLarge.setOnLongClickListener { if (!selectionMode) onLongPress(font.id); true }
        // The chip rows are scroll views that swallow taps on their empty parts: route those to the card as well,
        // so while selecting, touching anywhere on the card toggles it and no inner control is usable.
        listOf(b.hsvScriptChips, b.hsvLangChips).forEach { row ->
            row.setOnClickListener { if (selectionMode) onToggleSelect(font.id) }
            row.setOnLongClickListener { if (!selectionMode) onLongPress(font.id); true }
        }
    }

    private fun applyTypeface(holder: FontVH, font: FontItem) {
        val tv = holder.b.tvPreviewLarge
        val tf = TypefaceLoader.getTypeface(font.id)
        if (tf != null) {
            tv.typeface = tf; holder.b.root.alpha = 1f
            return
        }
        tv.typeface = Typeface.DEFAULT
        if (TypefaceLoader.hasFailed(font.id)) { holder.b.root.alpha = 0.5f; return }
        holder.b.root.alpha = 0.6f
        val ctx = holder.itemView.context.applicationContext
        scope.launch { TypefaceLoader.load(ctx, font.id, font.uri); notifyTypefaceReady(font.id) }
    }

    private fun applySelection(holder: FontVH, font: FontItem, p: ThemeManager.Palette) {
        val b = holder.b
        val sel = font.id in selection
        b.root.strokeColor = if (sel) p.accent else p.divider
        b.root.strokeWidth = if (sel) 2 else 1
        val vis = if (selectionMode) View.GONE else View.VISIBLE
        b.tvFontType.visibility = vis
        b.btnFavorite.visibility = vis
        b.btnRemove.visibility = vis
    }

    private fun applyFavorite(holder: FontVH, font: FontItem, p: ThemeManager.Palette) {
        val fav = font.id in favorites
        holder.b.btnFavorite.setImageResource(if (fav) R.drawable.ic_star else R.drawable.ic_star_outline)
        holder.b.btnFavorite.imageTintList = ColorStateList.valueOf(if (fav) p.accent else p.textMuted)
    }

    // ── chip rows ───────────────────────────────────────────────────────────

    private fun chip(ctx: Context, text: String, sp: Float, vPad: Float): TextView = TextView(ctx).apply {
        this.text = text
        textSize = sp
        val dp = ctx.resources.displayMetrics.density
        setPadding((4 * dp).toInt(), (vPad * dp).toInt(), (4 * dp).toInt(), (vPad * dp).toInt())
        minHeight = (24 * dp).toInt()
        gravity = android.view.Gravity.CENTER_VERTICAL
    }

    private fun separator(ctx: Context, text: String, sp: Float, p: ThemeManager.Palette) = TextView(ctx).apply {
        this.text = text; textSize = sp
        setTextColor(ColorUtils.setAlphaComponent(p.textMuted, 80))
    }

    private fun buildScriptRow(
        ctx: Context, b: ItemFontCardBinding, font: FontItem,
        codes: List<String>, showDefault: Boolean, activeIdx: Int, p: ThemeManager.Palette
    ) {
        val row = b.llScriptChips
        row.removeAllViews()
        if (font.meta.isAnsiLegacy) {
            b.hsvScriptChips.visibility = View.VISIBLE
            row.addView(chip(ctx, "ANSI", 12.5f, 2f).apply {
                setTextColor(p.accent); setTypeface(typeface, Typeface.BOLD)
            })
            return
        }
        if (!showDefault && codes.isEmpty()) { b.hsvScriptChips.visibility = View.GONE; return }
        b.hsvScriptChips.visibility = View.VISIBLE

        fun add(text: String, idx: Int, hasSample: Boolean) {
            if (row.childCount > 0) row.addView(separator(ctx, " | ", 12f, p))
            row.addView(chip(ctx, text, 12.5f, 2f).apply {
                tag = idx
                styleScriptChip(this, idx == activeIdx, hasSample, p)
                setOnClickListener { if (selectionMode) onToggleSelect(font.id) else onScriptChosen(ctx, b, font, codes, idx, p) }
            })
        }
        if (showDefault) add(ctx.getString(R.string.chip_default), -1, true)
        codes.forEachIndexed { i, code -> add(scriptDisplayName(code), i, FontRepository.getDefaultSampleForScript(font, code) != null) }
    }

    private fun onScriptChosen(
        ctx: Context, b: ItemFontCardBinding, font: FontItem, codes: List<String>, idx: Int, p: ThemeManager.Palette
    ) {
        if (activeScript[font.id] == idx) return
        activeScript[font.id] = idx
        activeIso[font.id] = null
        val showDefault = FontRepository.settings.preferMetaSample && font.meta.sampleText.isNotEmpty()
        applyPreview(b, font, codes, showDefault, idx)
        val row = b.llScriptChips
        for (i in 0 until row.childCount) {
            val v = row.getChildAt(i) as? TextView ?: continue
            val chipIdx = v.tag as? Int ?: continue
            val has = chipIdx == -1 || FontRepository.getDefaultSampleForScript(font, codes[chipIdx]) != null
            styleScriptChip(v, chipIdx == idx, has, p)
            v.animate().cancel()
            v.animate().scaleX(if (chipIdx == idx) 1.08f else 1f).scaleY(if (chipIdx == idx) 1.08f else 1f).setDuration(150).start()
        }
        val code = codes.getOrNull(idx)
        if (code != null) buildLangRow(ctx, b, font, code, p) else b.hsvLangChips.visibility = View.GONE
    }

    private fun styleScriptChip(tv: TextView, active: Boolean, hasSample: Boolean, p: ThemeManager.Palette) {
        tv.setShadowLayer(0f, 0f, 0f, 0)
        when {
            active && hasSample -> {
                tv.setTextColor(p.accent); tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD); tv.alpha = 1f
                tv.setShadowLayer(6f, 0f, 1f, ColorUtils.setAlphaComponent(p.accent, 60))
            }
            active -> { tv.setTextColor(ColorUtils.setAlphaComponent(p.accent, 140)); tv.setTypeface(Typeface.DEFAULT, Typeface.BOLD); tv.alpha = 0.7f }
            hasSample -> { tv.setTextColor(p.textMuted); tv.setTypeface(Typeface.DEFAULT, Typeface.NORMAL); tv.alpha = 1f }
            else -> { tv.setTextColor(p.textMuted); tv.setTypeface(Typeface.DEFAULT, Typeface.NORMAL); tv.alpha = 0.35f }
        }
    }

    private fun buildLangRow(ctx: Context, b: ItemFontCardBinding, font: FontItem, scriptCode: String, p: ThemeManager.Palette) {
        val langs = FontRepository.getSupportedLanguages(font, scriptCode)
        if (langs.isEmpty()) { b.hsvLangChips.visibility = View.GONE; return }
        b.hsvLangChips.visibility = View.VISIBLE
        val row = b.llLangChips
        row.removeAllViews()
        val current = activeIso[font.id]
        langs.forEachIndexed { i, lang ->
            if (i > 0) row.addView(separator(ctx, " · ", 11f, p))
            row.addView(chip(ctx, lang.name, 11.5f, 1f).apply {
                val active = lang.isoCode == current
                setTextColor(if (active) p.accent else p.textMuted)
                setTypeface(Typeface.DEFAULT, if (active) Typeface.BOLD else Typeface.NORMAL)
                alpha = if (active) 1f else 0.75f
                setOnClickListener {
                    if (selectionMode) { onToggleSelect(font.id); return@setOnClickListener }
                    activeIso[font.id] = lang.isoCode
                    val sample = FontRepository.getSampleForIso(lang.isoCode) ?: lang.name
                    b.tvPreviewLarge.text = oneLine(sample)
                    buildLangRow(ctx, b, font, scriptCode, p)
                }
            })
        }
    }

    private fun oneLine(s: String) = s.replace("\r", "").replace("\n", "  ")

    private fun applyPreview(b: ItemFontCardBinding, font: FontItem, codes: List<String>, showDefault: Boolean, idx: Int) {
        val m = font.meta
        val iso = activeIso[font.id]
        val text = when {
            iso != null -> FontRepository.getSampleForIso(iso) ?: FontRepository.getSampleText(font)
            m.isAnsiLegacy && m.sampleText.isNotEmpty() -> m.sampleText
            m.isAnsiLegacy -> FontRepository.getSampleForIso("ansi") ?: "ANSI"
            idx == -1 && showDefault -> m.sampleText
            idx in codes.indices -> FontRepository.getDefaultSampleForScript(font, codes[idx]) ?: FontRepository.getSampleText(font)
            else -> FontRepository.getSampleText(font)
        }
        b.tvPreviewLarge.text = oneLine(text)
    }
}

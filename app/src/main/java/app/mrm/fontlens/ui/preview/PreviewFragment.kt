package app.mrm.fontlens.ui.preview

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.TooltipCompat
import androidx.core.content.ContextCompat
import androidx.core.os.bundleOf
import androidx.core.view.doOnLayout
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import app.mrm.fontlens.R
import app.mrm.fontlens.data.FontItem
import app.mrm.fontlens.data.FontRepository
import app.mrm.fontlens.data.scriptDisplayName
import app.mrm.fontlens.data.supportedLanguages
import app.mrm.fontlens.databinding.PopupSampleBinding
import android.widget.ArrayAdapter
import android.widget.ListPopupWindow
import app.mrm.fontlens.databinding.FragmentPreviewBinding
import app.mrm.fontlens.ui.DeleteFontDialog
import app.mrm.fontlens.utils.FontAxes
import app.mrm.fontlens.utils.FontAxis
import app.mrm.fontlens.utils.FontLoader
import app.mrm.fontlens.utils.StorageDeleteHelper
import app.mrm.fontlens.utils.ThemeManager
import app.mrm.fontlens.utils.TypefaceLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Text-style choices that persist while the app process lives (shared by every preview screen). */
object PreviewState {
    const val ALIGN_LEFT = 0
    const val ALIGN_CENTER = 1
    const val ALIGN_RIGHT = 2
    const val ALIGN_JUSTIFY = 3
    const val MIN_SIZE = 8
    const val MAX_SIZE = 160
    const val DEFAULT_SIZE = 32

    var isBold = false
    var isItalic = false
    var fontSize = DEFAULT_SIZE
    var fontColor: Int? = null
    var bgColor: Int? = null
    var textAlign = ALIGN_LEFT
    var bgImageUri: Uri? = null

    enum class BgKind { SOLID, GRADIENT, TEXTURE, IMAGE }
    var bgKind = BgKind.SOLID
    var bgGradient: GradientSpec? = null
    var bgTexture: String? = null
    var fontGradient: GradientSpec? = null

    /** Variable-font axis values per font id (tag -> value). Kept across popups and other controls. */
    val axisValues = HashMap<String, MutableMap<String, Float>>()
}

/**
 * Preview of one font. Used both inside the app (library / favorites) and, with `tempMode=true`, by
 * [app.mrm.fontlens.FontPreviewActivity] for fonts opened from other apps.
 */
class PreviewFragment : Fragment() {

    private var _binding: FragmentPreviewBinding? = null
    private val binding get() = _binding!!

    private val tempMode get() = requireArguments().getBoolean("tempMode", false)
    private var font: FontItem? = null
    private var bgImageJob: kotlinx.coroutines.Job? = null
    private var axes: List<FontAxis> = emptyList()
    private var axisPopup: PopupWindow? = null

    private val deleter = StorageDeleteHelper(this) { deleted, _ ->
        if (deleted.isNotEmpty()) { FontRepository.removeByUris(deleted); leave() }
        else context?.let { Toast.makeText(it, R.string.toast_delete_failed, Toast.LENGTH_SHORT).show() }
    }

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null && _binding != null) {
            PreviewState.bgImageUri = uri
            PreviewState.bgKind = PreviewState.BgKind.IMAGE
            applyColors()
        }
    }

    private val requestStorage = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) capture() else toast(getString(R.string.capture_permission_denied))
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentPreviewBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.toolbar.setNavigationOnClickListener { leave() }
        applyBottomPanelLayout()
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leave()
        })

        val id = requireArguments().getString("fontId") ?: run { leave(); return }
        val existing = FontRepository.getById(id)
        if (existing != null) { setup(existing); return }
        if (!tempMode) { leave(); return }

        // Font handed over by another app: parse it here (also covers rotation / process restart).
        binding.root.visibility = View.INVISIBLE
        val uri = requireActivity().intent?.data
        if (uri == null) { leave(); return }
        viewLifecycleOwner.lifecycleScope.launch {
            val ctx = requireContext().applicationContext
            val loaded = withContext(Dispatchers.IO) {
                FontLoader.load(ctx, uri, FontLoader.getFileName(ctx, uri), "", "", FontRepository.settings.langCoverageThreshold)
            }
            if (loaded == null) {
                Toast.makeText(ctx, R.string.not_supported_font, Toast.LENGTH_LONG).show()
                requireActivity().finish()
                return@launch
            }
            FontRepository.addTempFont(loaded)
            binding.root.visibility = View.VISIBLE
            setup(loaded)
        }
    }

    private fun leave() {
        if (!findNavController().popBackStack()) requireActivity().finish()
    }

    private fun toast(msg: String) { context?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() } }

    // ── setup ───────────────────────────────────────────────────────────────

    private fun setup(f: FontItem) {
        font = f
        val p = ThemeManager.activePalette
        binding.tvFontName.text = f.meta.family.ifEmpty { f.displayName }
        app.mrm.fontlens.ui.Marquee.apply(binding.tvFontName)

        binding.etPreview.setText(requireArguments().getString("initialSampleText").orEmpty()
            .ifEmpty { FontRepository.getSampleText(f) })

        // sub-screens
        val args = bundleOf("fontId" to f.id)
        binding.btnGlyph.setOnClickListener { findNavController().navigate(R.id.glyphFragment, args) }
        binding.btnMeta.setOnClickListener { findNavController().navigate(R.id.metaFragment, args) }
        binding.btnInfo.setOnClickListener { findNavController().navigate(R.id.fontInfoFragment, args) }

        binding.btnSample.setOnClickListener { showSamplePopup(it) }
        binding.btnFavorite.setOnClickListener { FontRepository.toggleFavorite(f.id) }
        binding.btnDelete.setOnClickListener {
            val cur = font ?: f
            if (!FontRepository.isInLibrary(cur.id)) { leave(); return@setOnClickListener }      // outside font: Close only
            DeleteFontDialog.show(
                requireContext(), cur,
                onRemoveFromLibrary = { FontRepository.hideFromLibrary(setOf(cur.id)); leave() },
                onDeletePermanently = { deleter.delete(listOf(cur.uri)) }
            )
        }
        binding.btnReset.setOnClickListener { resetStyle(); applyAll() }
        binding.btnCapture.setOnClickListener { capture() }
        binding.btnAlign.setOnClickListener { showAlignPopup(it) }

        binding.btnBold.setOnClickListener { PreviewState.isBold = !PreviewState.isBold; applyTypeface(); updateStyleButtons() }
        binding.btnItalic.setOnClickListener { PreviewState.isItalic = !PreviewState.isItalic; applyTypeface(); updateStyleButtons() }
        binding.btnVr.setOnClickListener { showAxes(it, axes) }

        binding.btnFontColor.setOnClickListener {
            StyleDialog.showFontColor(requireContext(), fontColor(), PreviewState.fontGradient,
                onSolid = { c -> PreviewState.fontColor = c; PreviewState.fontGradient = null; applyColors() },
                onGradient = { g -> PreviewState.fontGradient = g; applyColors() })
        }
        binding.btnBg.setOnClickListener {
            val ps = PreviewState
            StyleDialog.showBackground(requireContext(), viewLifecycleOwner.lifecycleScope, bgColor(), ps.bgGradient,
                if (ps.bgKind == PreviewState.BgKind.TEXTURE) ps.bgTexture else null,
                onSolid = { c -> ps.bgColor = c; ps.bgKind = PreviewState.BgKind.SOLID; applyColors() },
                onGradient = { g -> ps.bgGradient = g; ps.bgKind = PreviewState.BgKind.GRADIENT; applyColors() },
                onTexture = { t -> ps.bgTexture = t; ps.bgKind = PreviewState.BgKind.TEXTURE; applyColors() },
                onCustomImage = { pickImage.launch("image/*") })
        }
        binding.scrollPreview.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> pinBackgroundHeight() }

        binding.seekbarSize.max = PreviewState.MAX_SIZE - PreviewState.MIN_SIZE
        val thumb = SizeThumbDrawable((26 * resources.displayMetrics.density).toInt(), ThemeManager.activePalette.accent)
        sizeThumb = thumb
        binding.seekbarSize.thumb = thumb
        binding.seekbarSize.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) setSize(progress + PreviewState.MIN_SIZE)
                if (binding.dropSize.visibility == View.VISIBLE) positionDrop()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {
                thumb.showText = false
                binding.dropSize.visibility = View.INVISIBLE
                positionDrop()
                binding.dropSize.visibility = View.VISIBLE
            }
            override fun onStopTrackingTouch(sb: SeekBar?) { binding.dropSize.visibility = View.GONE; thumb.showText = true }
        })
        binding.btnSizeMinus.setOnClickListener { setSize(PreviewState.fontSize - 2) }
        binding.btnSizePlus.setOnClickListener { setSize(PreviewState.fontSize + 2) }

        tooltip(binding.btnInfo, R.string.tooltip_font_info)
        tooltip(binding.btnMeta, R.string.tooltip_font_metadata)
        tooltip(binding.btnGlyph, R.string.tooltip_glyph_map)
        tooltip(binding.btnDelete, R.string.tooltip_delete)
        tooltip(binding.btnSample, R.string.tooltip_sample_text)
        tooltip(binding.btnFavorite, R.string.tooltip_favorite)
        tooltip(binding.btnReset, R.string.tooltip_reset)
        tooltip(binding.btnVr, R.string.tooltip_variable_axes)
        tooltip(binding.btnBold, R.string.tooltip_bold)
        tooltip(binding.btnItalic, R.string.tooltip_italic)
        tooltip(binding.btnAlign, R.string.tooltip_alignment)
        tooltip(binding.btnFontColor, R.string.tooltip_text_color)
        tooltip(binding.btnBg, R.string.tooltip_background)
        tooltip(binding.btnCapture, R.string.tooltip_capture)

        applyAll()
        loadTypeface(f)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    FontRepository.fonts.collect {
                        renderOwnership(font ?: f)
                    }
                }
                launch {
                    FontRepository.favorites.collect { favs ->
                        val fav = f.id in favs
                        binding.btnFavorite.setImageResource(if (fav) R.drawable.ic_star else R.drawable.ic_star_outline)
                        binding.btnFavorite.imageTintList = ColorStateList.valueOf(if (fav) p.accent else p.textMuted)
                    }
                }
            }
        }
    }

    /**
     * Library font: Favorite + Delete. Font opened from another app: Close only (no Add, no Delete, no Favorite),
     * whatever its permissions; editing metadata is decided on the Metadata screen.
     */
    private fun renderOwnership(f: FontItem) {
        val b = _binding ?: return
        val inLibrary = FontRepository.isInLibrary(f.id)
        b.btnFavorite.visibility = if (inLibrary) View.VISIBLE else View.GONE
        b.btnDelete.visibility = View.VISIBLE
        b.btnDelete.setImageResource(if (inLibrary) R.drawable.ic_delete else R.drawable.ic_close)
        val label = getString(if (inLibrary) R.string.tooltip_delete else R.string.tooltip_close)
        b.btnDelete.contentDescription = label
        TooltipCompat.setTooltipText(b.btnDelete, label)
    }

    // ── sample text popup: Script → Language ────────────────────────────────

    private var samplePopup: PopupWindow? = null
    private var sampleScript: String? = null
    private var sampleLanguage: String? = null

    private fun showSamplePopup(anchor: View) {
        val f = font ?: return
        samplePopup?.let { if (it.isShowing) { it.dismiss(); return } }
        val scripts = FontRepository.orderedScriptCodesForFont(f)
        if (scripts.isEmpty()) { toast(getString(R.string.no_results_short)); return }
        if (sampleScript !in scripts) { sampleScript = null; sampleLanguage = null }
        if (scripts.size == 1) sampleScript = scripts[0]              // nothing to choose: select it

        val pb = PopupSampleBinding.inflate(LayoutInflater.from(requireContext()))
        val density = resources.displayMetrics.density
        val screenW = resources.displayMetrics.widthPixels
        val margin = (4 * density).toInt()
        // 80% of the former 300dp, growing with the font scale so larger text still fits
        val scale = maxOf(1f, resources.configuration.fontScale)
        val width = minOf((240 * density * scale).toInt(), screenW - 2 * margin)
        val popup = PopupWindow(pb.root, width, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.isOutsideTouchable = true
        popup.elevation = 12f * density
        popup.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.TRANSPARENT))

        fun renderFields() {
            pb.fieldScript.text = sampleScript?.let { scriptDisplayName(it) }.orEmpty()
            pb.fieldLanguage.text = sampleLanguage.orEmpty()
            pb.fieldLanguage.alpha = if (sampleScript == null) 0.5f else 1f
        }
        renderFields()

        pb.fieldScript.setOnClickListener {
            chooseFrom(pb.fieldScript, scripts.map { scriptDisplayName(it) }) { i ->
                if (sampleScript != scripts[i]) { sampleScript = scripts[i]; sampleLanguage = null }
                renderFields()
            }
        }
        pb.fieldLanguage.setOnClickListener {
            val code = sampleScript ?: run { toast(getString(R.string.sample_choose_script)); return@setOnClickListener }
            val options = sampleOptions(f, code)
            if (options.isEmpty()) { toast(getString(R.string.no_results_short)); return@setOnClickListener }
            chooseFrom(pb.fieldLanguage, options.map { it.first }) { i ->
                sampleLanguage = options[i].first
                _binding?.etPreview?.setText(options[i].second)
                renderFields()
                popup.dismiss()
            }
        }

        // Keep the button lit while the dialog hangs from it
        val p = ThemeManager.activePalette
        binding.btnSample.imageTintList = ColorStateList.valueOf(p.accent)
        popup.setOnDismissListener { _binding?.btnSample?.imageTintList = ColorStateList.valueOf(p.textMuted) }

        // Directly under the button, centred on it, never closer than 4dp to a screen edge
        val loc = IntArray(2)
        anchor.getLocationOnScreen(loc)
        val centre = loc[0] + anchor.width / 2
        val left = (centre - width / 2).coerceIn(margin, screenW - margin - width)
        popup.showAsDropDown(anchor, left - loc[0], 0)
        samplePopup = popup
    }

    /** Languages of [scriptCode] that the font supports and that have a sample text: (name, sample). */
    private fun sampleOptions(f: FontItem, scriptCode: String): List<Pair<String, String>> {
        val visible = FontRepository.visibleIsos()
        val langs = supportedLanguages(scriptCode, f.meta.coverage, FontRepository.settings.langOrder)
            .filter { it.isoCode in visible }
            .mapNotNull { l -> FontRepository.getSampleForIso(l.isoCode)?.let { l.name to it } }
        if (langs.isNotEmpty()) return langs
        // Script without its own language list: offer the script's default sample under the script name
        return FontRepository.getDefaultSampleForScript(f, scriptCode)?.let { listOf(scriptDisplayName(scriptCode) to it) } ?: emptyList()
    }

    private fun chooseFrom(anchor: View, items: List<String>, onPick: (Int) -> Unit) {
        val density = resources.displayMetrics.density
        ListPopupWindow(requireContext()).also { pw ->
            pw.anchorView = anchor
            pw.isModal = true
            pw.width = anchor.width
            pw.height = (minOf(items.size, 6) * 44 * density).toInt()
            pw.setBackgroundDrawable(androidx.core.content.ContextCompat.getDrawable(requireContext(), R.drawable.bg_popup))
            pw.setAdapter(ArrayAdapter(requireContext(), R.layout.item_suggestion, items))
            pw.setOnItemClickListener { _, _, pos, _ -> pw.dismiss(); onPick(pos) }
            pw.show()
        }
    }

    private fun tooltip(v: View, res: Int) {
        val text = getString(res)
        v.contentDescription = text
        TooltipCompat.setTooltipText(v, text)
    }

    // ── styling ─────────────────────────────────────────────────────────────

    private fun fontColor() = PreviewState.fontColor ?: ThemeManager.activePalette.textPrimary
    private fun bgColor() = PreviewState.bgColor ?: ThemeManager.activePalette.bgPrimary

    private fun resetStyle() = with(PreviewState) {
        isBold = false; isItalic = false; fontSize = DEFAULT_SIZE
        font?.let { axisValues.remove(it.id) }
        fontColor = null; bgColor = null; textAlign = ALIGN_LEFT; bgImageUri = null
        bgKind = PreviewState.BgKind.SOLID; bgGradient = null; bgTexture = null; fontGradient = null
    }

    private fun applyAll() {
        setSize(PreviewState.fontSize)
        applyColors()
        applyAlign()
        updateStyleButtons()
        applyTypeface()
    }

    private fun setSize(raw: Int) {
        val size = raw.coerceIn(PreviewState.MIN_SIZE, PreviewState.MAX_SIZE)
        PreviewState.fontSize = size
        sizeThumb?.text = size.toString()
        binding.dropSize.text = size.toString()
        binding.etPreview.textSize = size.toFloat()          // sp
        binding.seekbarSize.progress = size - PreviewState.MIN_SIZE
    }

    private var sizeThumb: SizeThumbDrawable? = null

    /** Puts the waterdrop right above the slider thumb, kept inside the screen. */
    private fun positionDrop() {
        val b = _binding ?: return
        val sb = b.seekbarSize
        val root = IntArray(2); val at = IntArray(2)
        b.root.getLocationInWindow(root); sb.getLocationInWindow(at)
        val dp = resources.displayMetrics.density
        val span = sb.width - sb.paddingLeft - sb.paddingRight
        val ratio = if (sb.max > 0) sb.progress.toFloat() / sb.max else 0f
        val cx = (at[0] - root[0]) + sb.paddingLeft + ratio * span
        val thumbTop = (at[1] - root[1]) + sb.height / 2f - 13 * dp
        val dropW = 56 * dp; val dropH = 68 * dp
        b.dropSize.translationX = (cx - dropW / 2f).coerceIn(4 * dp, b.root.width - dropW - 4 * dp)
        b.dropSize.translationY = thumbTop - dropH - 2 * dp
    }

    private fun applyColors() {
        val b = binding
        val fc = fontColor()
        b.etPreview.setTextColor(fc)
        b.etPreview.gradient = PreviewState.fontGradient
        val fg = PreviewState.fontGradient
        b.fontColorIndicator.background = fg?.drawable() ?: android.graphics.drawable.ColorDrawable(fc)
        applyBackground()
    }

    /** The background layer ([FragmentPreviewBinding.ivBgImage]) sits behind the transparent text view. */
    private fun applyBackground() {
        val b = binding
        val ps = PreviewState
        bgImageJob?.cancel()
        val ctx = requireContext()
        var kind = ps.bgKind
        var layerBg: android.graphics.drawable.Drawable? = null
        when (kind) {
            PreviewState.BgKind.GRADIENT -> layerBg = ps.bgGradient?.drawable()
            PreviewState.BgKind.TEXTURE -> layerBg = ps.bgTexture?.let { TextureStore.drawable(ctx, it) }
            PreviewState.BgKind.IMAGE -> if (ps.bgImageUri == null) kind = PreviewState.BgKind.SOLID
            else -> {}
        }
        if (kind == PreviewState.BgKind.GRADIENT || kind == PreviewState.BgKind.TEXTURE) {
            if (layerBg == null) kind = PreviewState.BgKind.SOLID
        }
        val indicator = bgIndicatorDrawable(kind)
        b.bgColorIndicator.background = indicator
        b.scrollPreview.setBackgroundColor(Color.TRANSPARENT)
        b.etPreview.setBackgroundColor(Color.TRANSPARENT)
        b.ivBgImage.visibility = View.VISIBLE
        if (kind == PreviewState.BgKind.IMAGE) {
            b.ivBgImage.background = android.graphics.drawable.ColorDrawable(bgColor())
            applyBgImage(ps.bgImageUri!!)
        } else {
            b.ivBgImage.setImageDrawable(null)
            b.ivBgImage.background = layerBg ?: android.graphics.drawable.ColorDrawable(bgColor())
        }
        pinBackgroundHeight()
    }

    private var bgPinW = 0
    private var bgPinH = 0

    /**
     * The window shrinks when the keyboard opens (adjustResize keeps the button row above it). The background layer
     * is therefore pinned to the largest height seen at the current width, so it never gets squeezed.
     */
    private fun pinBackgroundHeight() {
        val b = _binding ?: return
        val w = b.scrollPreview.width; val h = b.scrollPreview.height
        if (w <= 0 || h <= 0) return
        if (w != bgPinW) { bgPinW = w; bgPinH = h } else if (h > bgPinH) bgPinH = h
        val lp = b.ivBgImage.layoutParams as androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
        if (lp.height != bgPinH || lp.bottomToTop != androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET) {
            lp.height = bgPinH
            lp.bottomToTop = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
            lp.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
            b.ivBgImage.post { _binding?.ivBgImage?.layoutParams = lp }
        }
    }

    private fun bgIndicatorDrawable(kind: PreviewState.BgKind): android.graphics.drawable.Drawable = when (kind) {
        PreviewState.BgKind.GRADIENT -> PreviewState.bgGradient?.drawable()
        PreviewState.BgKind.TEXTURE -> PreviewState.bgTexture?.let { TextureStore.drawable(requireContext(), it) }
        else -> null
    } ?: android.graphics.drawable.ColorDrawable(
        if (kind == PreviewState.BgKind.IMAGE) ThemeManager.activePalette.accent else bgColor())

    // Layout.JUSTIFICATION_MODE_* are the right constants below API 29 (minSdk is 26); lint only knows LineBreaker.
    @android.annotation.SuppressLint("WrongConstant")
    private fun applyAlign() {
        val a = PreviewState.textAlign
        val h = when (a) {
            PreviewState.ALIGN_CENTER -> Gravity.CENTER_HORIZONTAL
            PreviewState.ALIGN_RIGHT -> Gravity.END
            else -> Gravity.START
        }
        binding.etPreview.gravity = h or Gravity.TOP
        binding.etPreview.justificationMode =
            if (a == PreviewState.ALIGN_JUSTIFY) Layout.JUSTIFICATION_MODE_INTER_WORD else Layout.JUSTIFICATION_MODE_NONE
        val p = ThemeManager.activePalette
        // The toolbar button always shows the generic alignment icon; the tint shows whether a non-default alignment is active
        binding.btnAlign.imageTintList = ColorStateList.valueOf(if (a != PreviewState.ALIGN_LEFT) p.accent else p.textMuted)
    }

    private fun alignIcon(a: Int) = when (a) {
        PreviewState.ALIGN_CENTER -> R.drawable.ic_align_center
        PreviewState.ALIGN_RIGHT -> R.drawable.ic_align_right
        PreviewState.ALIGN_JUSTIFY -> R.drawable.ic_align_justify
        else -> R.drawable.ic_align_left
    }

    private fun updateStyleButtons() {
        val p = ThemeManager.activePalette
        val bold = PreviewState.isBold
        val italic = PreviewState.isItalic
        val vrActive = axes.any { axisValue(it) != it.default }
        binding.btnVr.imageTintList = ColorStateList.valueOf(if (vrActive) p.accent else p.textMuted)
        binding.btnVr.setBackgroundResource(if (vrActive) R.drawable.bg_style_btn_active else R.drawable.bg_style_btn)
        binding.btnBold.imageTintList = ColorStateList.valueOf(if (bold) p.accent else p.textMuted)
        binding.btnItalic.imageTintList = ColorStateList.valueOf(if (italic) p.accent else p.textMuted)
        binding.btnBold.setBackgroundResource(if (bold) R.drawable.bg_style_btn_active else R.drawable.bg_style_btn)
        binding.btnItalic.setBackgroundResource(if (italic) R.drawable.bg_style_btn_active else R.drawable.bg_style_btn)
    }

    private fun loadTypeface(f: FontItem) {
        updateButtonVisibility()
        loadAxes(f)
        if (TypefaceLoader.getTypeface(f.id) != null) { applyTypeface(); return }
        viewLifecycleOwner.lifecycleScope.launch {
            val tf = TypefaceLoader.load(requireContext().applicationContext, f.id, f.uri)
            if (tf == null) toast(getString(R.string.font_load_failed))
            _binding?.let { applyTypeface() }
        }
    }

    /** Variable fonts are detected from the real fvar table; static fonts never touch the file again. */
    private fun loadAxes(f: FontItem) {
        FontAxes.cached(f.id)?.let { setAxes(it); return }
        if ("fvar" !in f.meta.tables) { setAxes(emptyList()); return }
        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = FontAxes.load(requireContext().applicationContext, f.id, f.uri)
            _binding?.let { setAxes(loaded) }
        }
    }

    private fun setAxes(list: List<FontAxis>) {
        axes = list
        binding.btnVr.visibility = if (list.isEmpty()) View.GONE else View.VISIBLE
        updateGroupDivider()
        updateButtonVisibility()
        applyTypeface()
        updateStyleButtons()
    }

    private fun axis(tag: String) = axes.firstOrNull { it.tag == tag }

    private fun axisValue(a: FontAxis): Float =
        font?.let { PreviewState.axisValues[it.id]?.get(a.tag) }?.let { a.clamp(it) } ?: a.default

    private fun showAxes(anchor: View, list: List<FontAxis>) {
        val f = font ?: return
        axisPopup?.dismiss()
        val values = PreviewState.axisValues.getOrPut(f.id) { HashMap() }
        axisPopup = AxisPopup.show(anchor, list, values) { applyVariations(); updateStyleButtons() }
    }

    /**
     * Bold/Italic buttons are hidden when they would do nothing useful: the font has a weight / italic-or-slant axis
     * (use the VR panel instead) or the static font already is bold / italic.
     */
    private fun boldHidden(): Boolean {
        val m = font?.meta ?: return false
        return axis("wght") != null || m.boldSupport || m.weight >= 700
    }

    private fun italicHidden(): Boolean {
        val m = font?.meta ?: return false
        return axis("ital") != null || axis("slnt") != null || m.italicSupport || Math.abs(m.italicAngle) > 0.01f
    }

    private fun updateButtonVisibility() {
        binding.btnBold.visibility = if (boldHidden()) View.GONE else View.VISIBLE
        binding.btnItalic.visibility = if (italicHidden()) View.GONE else View.VISIBLE
        updateGroupDivider()
    }

    /** The separator between the style group and the size group only makes sense when the first group has a button. */
    /**
     * Wide, short windows (landscape phones) don't have the height for two button rows, so the two rows sit side by side
     * as one row. Portrait / narrow windows keep the stacked layout.
     */
    private fun applyBottomPanelLayout() {
        val b = binding
        val cfg = resources.configuration
        val wide = cfg.screenWidthDp >= 560 && cfg.screenWidthDp > cfg.screenHeightDp
        if (!wide) return
        val dp = resources.displayMetrics.density
        b.bottomPanel.orientation = LinearLayout.HORIZONTAL
        b.dividerPanelTop.visibility = View.GONE
        b.rowMain.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 3f)
        b.rowActions.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f)
        val v = (8 * dp).toInt()
        b.rowMain.setPadding(b.rowMain.paddingLeft, v, b.rowMain.paddingRight, v)
        b.rowActions.setPadding(b.rowActions.paddingLeft, v, b.rowActions.paddingRight, v)
        b.bottomPanel.gravity = android.view.Gravity.CENTER_VERTICAL
    }

    private fun updateGroupDivider() {
        val b = _binding ?: return
        val any = b.btnVr.visibility == View.VISIBLE || b.btnBold.visibility == View.VISIBLE || b.btnItalic.visibility == View.VISIBLE
        b.dividerGroup.visibility = if (any) View.VISIBLE else View.GONE
        b.groupStyle.visibility = if (any) View.VISIBLE else View.GONE     // size group then takes the full width
        // Share of the row: 3 style buttons 50/50, 2 → 36/64, 1 → 20/80, none → size group alone (100%)
        val n = listOf(b.btnVr, b.btnBold, b.btnItalic).count { it.visibility == View.VISIBLE }
        val style = when (n) { 3 -> 50f; 2 -> 36f; 1 -> 20f; else -> 0f }
        (b.groupStyle.layoutParams as LinearLayout.LayoutParams).weight = style
        (b.groupSize.layoutParams as LinearLayout.LayoutParams).weight = 100f - style
        b.groupStyle.requestLayout()
    }

    private fun applyTypeface() {
        val f = font ?: return
        val tf = TypefaceLoader.getTypeface(f.id) ?: return
        // No synthetic bold/italic when an axis exists or the font already is bold/italic.
        val bold = PreviewState.isBold && !boldHidden()
        val italic = PreviewState.isItalic && !italicHidden()
        val style = when {
            bold && italic -> Typeface.BOLD_ITALIC
            bold -> Typeface.BOLD
            italic -> Typeface.ITALIC
            else -> Typeface.NORMAL
        }
        binding.etPreview.setTypeface(tf, style)
        applyVariations()
    }

    /** Combined settings of every axis the user has touched; must be re-applied after any setTypeface. */
    private fun applyVariations() {
        val f = font ?: return
        val values = PreviewState.axisValues[f.id]
        val settings = if (axes.isEmpty() || values.isNullOrEmpty()) null else
            axes.filter { it.tag in values }
                .joinToString(", ") { "'${it.tag}' ${axisValue(it)}" }
                .ifEmpty { null }
        binding.etPreview.fontVariationSettings = settings
    }

    private fun showAlignPopup(anchor: View) {
        val ctx = requireContext()
        val dp = resources.displayMetrics.density
        val p = ThemeManager.activePalette
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundResource(R.drawable.bg_style_btn)
            val pad = (6 * dp).toInt(); setPadding(pad, pad, pad, pad)
        }
        val popup = PopupWindow(row, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true)
        popup.elevation = 8f * dp
        val names = mapOf(
            PreviewState.ALIGN_LEFT to R.string.align_left, PreviewState.ALIGN_CENTER to R.string.align_center,
            PreviewState.ALIGN_RIGHT to R.string.align_right, PreviewState.ALIGN_JUSTIFY to R.string.align_justify)
        for (a in listOf(PreviewState.ALIGN_LEFT, PreviewState.ALIGN_CENTER, PreviewState.ALIGN_RIGHT, PreviewState.ALIGN_JUSTIFY)) {
            val active = PreviewState.textAlign == a
            row.addView(ImageView(ctx).apply {
                setImageResource(alignIcon(a))
                contentDescription = getString(names.getValue(a))
                val size = (44 * dp).toInt()
                layoutParams = LinearLayout.LayoutParams(size, size).apply { setMargins((2 * dp).toInt(), 0, (2 * dp).toInt(), 0) }
                setBackgroundResource(if (active) R.drawable.bg_style_btn_active else R.drawable.bg_style_btn)
                imageTintList = ColorStateList.valueOf(if (active) p.accent else p.textMuted)
                val ip = (10 * dp).toInt(); setPadding(ip, ip, ip, ip)
                setOnClickListener { PreviewState.textAlign = a; applyAlign(); popup.dismiss() }
            })
        }
        popup.showAsDropDown(anchor, 0, -(anchor.height + (52 * dp).toInt()))
    }

    // ── background image ────────────────────────────────────────────────────

    private fun applyBgImage(uri: Uri) {
        val b = binding
        bgImageJob?.cancel()
        b.scrollPreview.doOnLayout { ref ->
            val w = ref.width; val h = maxOf(ref.height, bgPinH)
            if (w <= 0 || h <= 0 || _binding == null) return@doOnLayout
            val ctx = requireContext().applicationContext
            bgImageJob = viewLifecycleOwner.lifecycleScope.launch {
                val bmp = withContext(Dispatchers.IO) { decodeCropped(ctx, uri, w, h) }
                if (bmp == null) {
                    toast(getString(R.string.image_load_failed))
                    PreviewState.bgImageUri = null
                    PreviewState.bgKind = PreviewState.BgKind.SOLID
                    _binding?.let { applyColors() }
                } else _binding?.let {
                    it.ivBgImage.scaleType = ImageView.ScaleType.FIT_XY
                    it.ivBgImage.setImageBitmap(bmp)
                }
            }
        }
    }

    /** Decodes [uri] at a sensible sample size and centre-crops it to exactly w × h. */
    private fun decodeCropped(ctx: android.content.Context, uri: Uri, w: Int, h: Int): Bitmap? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        var sw = bounds.outWidth; var sh = bounds.outHeight
        while (sw / 2 >= w && sh / 2 >= h) { sample *= 2; sw /= 2; sh /= 2 }
        val bmp = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }
        if (bmp == null) null else {
            val scale = maxOf(w.toFloat() / bmp.width, h.toFloat() / bmp.height)
            val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(w), (bmp.height * scale).toInt().coerceAtLeast(h), true)
            if (scaled !== bmp) bmp.recycle()
            val x = ((scaled.width - w) / 2).coerceAtLeast(0)
            val y = ((scaled.height - h) / 2).coerceAtLeast(0)
            val out = Bitmap.createBitmap(scaled, x, y, minOf(w, scaled.width), minOf(h, scaled.height))
            if (out !== scaled) scaled.recycle()
            out
        }
    } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }

    // ── capture ─────────────────────────────────────────────────────────────

    private fun capture() {
        val f = font ?: return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            requestStorage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE); return
        }
        // Rendered off-screen at a fixed reference size (full portrait screen), so the picture no longer depends on the
        // keyboard, split-screen or rotation. Text is laid out by a detached copy of the preview view.
        val ctx0 = requireContext()
        val dm = ctx0.resources.displayMetrics
        val w = minOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
        val h = maxOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
        val src = binding.etPreview
        val textView = GradientEditText(ctx0).apply {
            setBackgroundColor(Color.TRANSPARENT)
            inputType = src.inputType
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, src.textSize)
            typeface = src.typeface
            letterSpacing = src.letterSpacing
            fontVariationSettings = src.fontVariationSettings
            fontFeatureSettings = src.fontFeatureSettings
            setLineSpacing(src.lineSpacingExtra, src.lineSpacingMultiplier)
            gravity = src.gravity
            textAlignment = src.textAlignment
            justificationMode = src.justificationMode
            setPadding(src.paddingLeft, src.paddingTop, src.paddingRight, src.paddingBottom)
            setTextColor(fontColor())
            setText(src.text?.toString().orEmpty())
            isCursorVisible = false
            gradient = PreviewState.fontGradient
            measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            layout(0, 0, w, h)
        }
        val ps = PreviewState
        val color = bgColor()
        val layerBg: android.graphics.drawable.Drawable? = when (ps.bgKind) {
            PreviewState.BgKind.GRADIENT -> ps.bgGradient?.drawable()
            PreviewState.BgKind.TEXTURE -> ps.bgTexture?.let { TextureStore.drawable(ctx0, it) }
            else -> null
        }
        val imageUri = if (ps.bgKind == PreviewState.BgKind.IMAGE) ps.bgImageUri else null
        val appCtx = ctx0.applicationContext
        val safe = (f.meta.family.ifEmpty { f.displayName }).replace(Regex("[^A-Za-z0-9_\\-]"), "_").take(40)
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(java.util.Date())
        val name = "FontLens_${safe}_$stamp.png"
        viewLifecycleOwner.lifecycleScope.launch {
            val photo = imageUri?.let { withContext(Dispatchers.IO) { decodeCropped(appCtx, it, w, h) } }
            val bmp = try { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888) } catch (_: OutOfMemoryError) {
                photo?.recycle(); toast(getString(R.string.capture_failed, "not enough memory")); return@launch
            }
            // Views are drawn on the main thread; only decoding and saving run in the background.
            val canvas = Canvas(bmp)
            canvas.drawColor(color)
            if (photo != null) { canvas.drawBitmap(photo, 0f, 0f, null); photo.recycle() }
            else layerBg?.let { it.setBounds(0, 0, w, h); it.draw(canvas) }
            textView.draw(canvas)
            val error = withContext(Dispatchers.IO) { try { savePng(appCtx, bmp, name) } finally { bmp.recycle() } }
            if (error == null) toast(getString(R.string.capture_saved)) else toast(getString(R.string.capture_failed, error))
        }
    }

    /** @return null on success, otherwise a short error message. */
    private fun savePng(ctx: android.content.Context, bmp: Bitmap, name: String): String? {
        val resolver = ctx.contentResolver
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/FontLens")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return "insert failed"
                try {
                    resolver.openOutputStream(uri)?.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } ?: error("no stream")
                    values.clear(); values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                } catch (e: Exception) {
                    resolver.delete(uri, null, null)     // don't leave a pending/empty entry behind
                    throw e
                }
            } else {
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "FontLens").apply { mkdirs() }
                val file = File(dir, name)
                file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                android.media.MediaScannerConnection.scanFile(ctx, arrayOf(file.absolutePath), arrayOf("image/png"), null)
            }
            null
        } catch (e: Exception) { e.message ?: "error" }
    }

    override fun onDestroyView() {
        axisPopup?.dismiss(); axisPopup = null
        samplePopup?.dismiss(); samplePopup = null
        bgImageJob?.cancel()
        _binding = null
        super.onDestroyView()
    }
}

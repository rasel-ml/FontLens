package app.mrm.fontlens.ui.info

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import app.mrm.fontlens.R
import app.mrm.fontlens.data.FontRepository
import app.mrm.fontlens.databinding.FragmentFontInfoBinding
import app.mrm.fontlens.databinding.ItemInfoRowBinding
import app.mrm.fontlens.utils.FontAxes
import app.mrm.fontlens.utils.FontFeatures
import app.mrm.fontlens.utils.FontFeaturesLoader
import app.mrm.fontlens.ui.glyph.title
import app.mrm.fontlens.utils.FontAxis
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class FontInfoFragment : Fragment() {

    private var _binding: FragmentFontInfoBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentFontInfoBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val font = requireArguments().getString("fontId")?.let { FontRepository.getById(it) }
            ?: run { findNavController().popBackStack(); return }
        val m = font.meta
        binding.toolbar.setNavigationOnClickListener { findNavController().popBackStack() }

        fun bool(row: ItemInfoRowBinding, label: Int, value: Boolean) {
            row.tvInfoKey.setText(label)
            row.tvInfoValue.setText(if (value) R.string.yes else R.string.no_str)
            row.tvInfoValue.setTextColor(ContextCompat.getColor(requireContext(), if (value) R.color.success else R.color.error_red))
        }
        fun text(row: ItemInfoRowBinding, label: Int, value: String) {
            row.tvInfoKey.setText(label); row.tvInfoValue.text = value
        }

        bool(binding.rowBold, R.string.bold_support, m.boldSupport)
        bool(binding.rowItalic, R.string.italic_support, m.italicSupport)
        bool(binding.rowCondensed, R.string.condensed_support, m.condensedSupport)
        bool(binding.rowExtended, R.string.extended_support, m.extendedSupport)
        bool(binding.rowMono, R.string.monospaced, m.isFixedPitch)
        text(binding.rowGlyphs, R.string.num_glyphs, "%,d".format(m.numGlyphs))
        text(binding.rowWeight, R.string.weight_class, if (m.weightName.isEmpty()) "${m.weight}" else "${m.weight} (${m.weightName})")
        text(binding.rowUpm, R.string.units_per_em, m.unitsPerEm.toString())
        text(binding.rowItalicAngle, R.string.italic_angle, "%.2f°".format(m.italicAngle))
        text(binding.rowChars, R.string.supported_chars, "%,d".format(m.coverage.size))
        text(binding.rowTables, R.string.font_tables, m.tables.joinToString(", "))

        showMiscSection(binding.sectionMisc, font.uri, font.folderPath)

        // OpenType features: counts of what the font declares (shown only when something was found).
        viewLifecycleOwner.lifecycleScope.launch {
            val feats = FontFeaturesLoader.load(requireContext().applicationContext, font.id, font.uri)
            if (feats != null) _binding?.let {
                showFeaturesSection(it.sectionFeatures, feats)
                text(it.rowEmptyGlyphs, R.string.empty_glyphs, "%,d".format(feats.empty.count))
                it.rowEmptyGlyphs.root.visibility = View.VISIBLE
                text(it.rowWhitespaceGlyphs, R.string.whitespace_glyphs, "%,d".format(feats.empty.whitespaceCount))
                it.rowWhitespaceGlyphs.root.visibility = View.VISIBLE
            }
        }

        // Variable-font details: only for fonts that really have an fvar table; static fonts are unchanged.
        if ("fvar" in m.tables) {
            viewLifecycleOwner.lifecycleScope.launch {
                val axes = FontAxes.load(requireContext().applicationContext, font.id, font.uri)
                _binding?.let { showVariableSection(it.sectionVariable, axes, ::bool, ::text) }
            }
        }
    }

    /** File size and location; always the last section. */
    private fun showMiscSection(section: android.widget.LinearLayout, uri: android.net.Uri, folderPath: String) {
        val ctx = requireContext()
        val dp = resources.displayMetrics.density
        val p = app.mrm.fontlens.utils.ThemeManager.activePalette
        val size = app.mrm.fontlens.utils.FontFileRenamer.fileSize(ctx, uri)
        val path = app.mrm.fontlens.utils.FontFileRenamer.displayPath(ctx, uri, folderPath)
        section.removeAllViews()
        section.addView(android.widget.TextView(ctx).apply {
            setText(R.string.misc_section)
            setTextColor(p.accent); textSize = 11f; letterSpacing = 0.12f
            setPadding((16 * dp).toInt(), (20 * dp).toInt(), (16 * dp).toInt(), (6 * dp).toInt())
        })
        section.addView(View(ctx).apply {
            setBackgroundColor(p.divider)
            layoutParams = android.widget.LinearLayout.LayoutParams(-1, (1 * dp).toInt()).apply { marginStart = (16 * dp).toInt() }
        })
        val inflater = LayoutInflater.from(ctx)
        fun row(label: Int, value: String, copyable: Boolean = false) {
            val r = ItemInfoRowBinding.inflate(inflater, section, false)
            r.tvInfoKey.setText(label); r.tvInfoValue.text = value
            if (copyable) {                                        // single tap copies the value
                r.tvInfoValue.setOnClickListener { app.mrm.fontlens.ui.meta.copyToClipboard(ctx, value) }
            }
            section.addView(r.root)
        }
        row(R.string.misc_font_size, if (size >= 0) android.text.format.Formatter.formatFileSize(ctx, size) + " (" + "%,d".format(size) + " B)" else getString(R.string.misc_unknown))
        row(R.string.misc_font_path, path.ifEmpty { getString(R.string.misc_unknown) }, copyable = path.isNotEmpty())
        section.visibility = View.VISIBLE
    }

    private fun showFeaturesSection(section: android.widget.LinearLayout, f: FontFeatures) {
        val ctx = requireContext()
        val rows = ArrayList<Pair<String, String>>()
        if (f.combiningMarks.isNotEmpty()) rows.add(getString(R.string.feat_combining_marks) to f.combiningMarks.size.toString())
        if (f.unencodedGlyphs > 0) rows.add(getString(R.string.feat_unencoded) to f.unencodedGlyphs.toString())
        for ((cat, r) in f.categories) {
            val detail = r.tagCounts.entries.take(10).joinToString(", ") { "${it.key} ${it.value}" } +
                if (r.tagCounts.size > 10) ", …" else ""
            rows.add(cat.title(ctx) to "${r.total} · $detail")
        }
        if (f.gsubTags.isNotEmpty()) rows.add(getString(R.string.feat_substitution_tags) to f.gsubTags.joinToString(", "))
        if (f.gposTags.isNotEmpty()) rows.add(getString(R.string.feat_positioning_tags) to f.gposTags.joinToString(", "))
        if (rows.isEmpty()) return

        val inflater = LayoutInflater.from(ctx)
        val dp = resources.displayMetrics.density
        val p = app.mrm.fontlens.utils.ThemeManager.activePalette
        section.removeAllViews()
        section.addView(android.widget.TextView(ctx).apply {
            setText(R.string.feat_section)
            setTextColor(p.accent); textSize = 11f; letterSpacing = 0.12f
            setPadding((16 * dp).toInt(), (20 * dp).toInt(), (16 * dp).toInt(), (6 * dp).toInt())
        })
        section.addView(View(ctx).apply {
            setBackgroundColor(p.divider)
            layoutParams = android.widget.LinearLayout.LayoutParams(-1, (1 * dp).toInt()).apply { marginStart = (16 * dp).toInt() }
        })
        rows.forEach { (k, v) ->
            val r = ItemInfoRowBinding.inflate(inflater, section, false)
            r.tvInfoKey.text = k
            r.tvInfoValue.text = v
            section.addView(r.root)
        }
        section.visibility = View.VISIBLE
    }

    private fun showVariableSection(
        section: android.widget.LinearLayout, axes: List<FontAxis>,
        bool: (ItemInfoRowBinding, Int, Boolean) -> Unit, text: (ItemInfoRowBinding, Int, String) -> Unit
    ) {
        if (axes.isEmpty()) return
        val inflater = LayoutInflater.from(requireContext())
        val dp = resources.displayMetrics.density
        fun row() = ItemInfoRowBinding.inflate(inflater, section, false).also { section.addView(it.root) }

        section.removeAllViews()
        section.addView(android.widget.TextView(requireContext()).apply {
            setText(R.string.variable_font)
            setTextColor(app.mrm.fontlens.utils.ThemeManager.activePalette.accent)
            textSize = 11f; letterSpacing = 0.12f
            setPadding((16 * dp).toInt(), (20 * dp).toInt(), (16 * dp).toInt(), (6 * dp).toInt())
        })
        section.addView(View(requireContext()).apply {
            setBackgroundColor(app.mrm.fontlens.utils.ThemeManager.activePalette.divider)
            layoutParams = android.widget.LinearLayout.LayoutParams(-1, (1 * dp).toInt()).apply { marginStart = (16 * dp).toInt() }
        })
        bool(row(), R.string.variable_font_label, true)
        text(row(), R.string.axes_count, axes.size.toString())
        axes.forEach { a ->
            val r = row()
            r.tvInfoKey.text = "${a.label} (${a.tag})"
            r.tvInfoValue.text = getString(R.string.axis_range, FontAxis.format(a.min), FontAxis.format(a.default), FontAxis.format(a.max))
        }
        section.visibility = View.VISIBLE
    }

    override fun onDestroyView() { _binding = null; super.onDestroyView() }
}

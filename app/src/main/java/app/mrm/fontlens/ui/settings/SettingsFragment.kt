package app.mrm.fontlens.ui.settings

import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.graphics.ColorUtils
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import app.mrm.fontlens.R
import app.mrm.fontlens.data.AppSettings
import app.mrm.fontlens.data.ColorTheme
import app.mrm.fontlens.data.FontRepository
import app.mrm.fontlens.data.ThemeMode
import app.mrm.fontlens.databinding.FragmentSettingsBinding
import app.mrm.fontlens.utils.FolderScanner
import app.mrm.fontlens.utils.ThemeManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class SettingsFragment : Fragment() {

    private var _binding: FragmentSettingsBinding? = null
    private val binding get() = _binding!!

    private val createBackup = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/xml")
    ) { uri -> if (uri != null) writeBackup(uri) }

    private val openBackup = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
    ) { uri -> if (uri != null) readBackup(uri) }

    private fun writeBackup(uri: android.net.Uri) {
        val ctx = requireContext().applicationContext
        val xml = app.mrm.fontlens.utils.BackupXml.write(
            FontRepository.settings,
            FontRepository.getAll().filter { it.id in FontRepository.favorites.value }
                .map { app.mrm.fontlens.utils.FontFileRenamer.stablePath(it) })
        viewLifecycleOwner.lifecycleScope.launch {
            val err = withContext(Dispatchers.IO) {
                try {
                    ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(xml.toByteArray(Charsets.UTF_8)) }
                        ?: return@withContext "cannot open the file"
                    null
                } catch (e: Exception) { e.message ?: e.javaClass.simpleName }
            }
            Toast.makeText(ctx, if (err == null) ctx.getString(R.string.backup_saved) else ctx.getString(R.string.backup_failed, err), Toast.LENGTH_LONG).show()
        }
    }

    private fun readBackup(uri: android.net.Uri) {
        val ctx = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            // Read + validate off the main thread; nothing is applied unless the whole file is valid.
            val parsed = withContext(Dispatchers.IO) {
                try {
                    val max = app.mrm.fontlens.utils.BackupXml.MAX_BYTES
                    val bytes = ctx.contentResolver.openInputStream(uri)?.use { ins ->
                        val buf = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(8192); var total = 0
                        while (true) {
                            val n = ins.read(chunk); if (n < 0) break
                            total += n; if (total > max) return@use null
                            buf.write(chunk, 0, n)
                        }
                        buf.toByteArray()
                    }
                    if (bytes == null) app.mrm.fontlens.utils.BackupXml.Parsed.Invalid("file is too large or unreadable")
                    else app.mrm.fontlens.utils.BackupXml.parse(bytes, FontRepository.settings)
                } catch (e: Exception) {
                    app.mrm.fontlens.utils.BackupXml.Parsed.Invalid(e.message ?: "unreadable file")
                }
            }
            when (parsed) {
                is app.mrm.fontlens.utils.BackupXml.Parsed.Invalid ->
                    Toast.makeText(ctx, ctx.getString(R.string.restore_invalid, parsed.reason), Toast.LENGTH_LONG).show()
                is app.mrm.fontlens.utils.BackupXml.Parsed.Ok -> {
                    val before = FontRepository.settings
                    val (keep, skipped) = app.mrm.fontlens.utils.BackupXml.resolveFavorites(
                        parsed.backup, FontRepository.getAll().map { it.id to app.mrm.fontlens.utils.FontFileRenamer.stablePath(it) })
                    FontRepository.updateSettings { parsed.backup.settings }
                    FontRepository.setFavorite(keep.filter { !FontRepository.isFavorite(it) }, true)   // set semantics: no duplicates
                    // Language support is decided when a font is parsed, so a changed threshold needs a re-analysis;
                    // it runs after the restart below (nothing scans while the app is half-switched).
                    if (parsed.backup.settings.langCoverageThreshold != before.langCoverageThreshold) FontRepository.setPendingReanalyse()
                    FontRepository.persistNow()
                    Toast.makeText(ctx, ctx.getString(R.string.restore_done, keep.size, skipped), Toast.LENGTH_LONG).show()
                    // Restart so theme, night mode and every cached setting are rebuilt from the restored values.
                    activity?.let { app.mrm.fontlens.utils.AppRestart.restart(it) }
                }
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val s = FontRepository.settings
        renderColorChips(s)
        renderThemeModeSpinner(s)
        renderSwitches(s)
        renderThreshold(s)
        binding.rowEditSamples.setOnClickListener { findNavController().navigate(R.id.sampleManagerFragment) }
        binding.btnReanalyse.setOnClickListener { reanalyse() }
        binding.rowBackup.setOnClickListener {
            val stamp = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
            createBackup.launch("fontlens-backup-$stamp.xml")
        }
        binding.rowRestore.setOnClickListener { openBackup.launch(arrayOf("text/xml", "application/xml", "text/plain", "*/*")) }
        binding.tvVersion.text = getString(R.string.settings_version, appVersion())
    }

    private fun appVersion(): String = try {
        requireContext().packageManager.getPackageInfo(requireContext().packageName, 0).versionName ?: "?"
    } catch (_: Exception) { "?" }

    // ── theme colour chips ──────────────────────────────────────────────────

    private var chipsWidth = -1

    private fun renderColorChips(s: AppSettings) {
        val ctx = requireContext()
        val container = binding.colorChipContainer
        if (container.width == 0) {                       // not laid out yet: render once the width is known
            container.post { if (isAdded && _binding != null) renderColorChips(FontRepository.settings) }
            return
        }
        chipsWidth = container.width
        if (container.getTag(R.id.color_chip_container) == null) {
            container.setTag(R.id.color_chip_container, true)
            container.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                if (v.width != chipsWidth && v.width > 0 && isAdded && _binding != null) renderColorChips(FontRepository.settings)
            }
        }
        container.removeAllViews()
        val p = ThemeManager.activePalette
        val dp = ctx.resources.displayMetrics.density

        val options = listOf(
            Triple(ColorTheme.MONO, R.string.color_mono, ThemeManager.bulletColor(ctx, ColorTheme.MONO)),
            Triple(ColorTheme.GREEN, R.string.color_green, ThemeManager.bulletColor(ctx, ColorTheme.GREEN)),
            Triple(ColorTheme.BLUE, R.string.color_blue, ThemeManager.bulletColor(ctx, ColorTheme.BLUE)),
            Triple(ColorTheme.RED, R.string.color_red, ThemeManager.bulletColor(ctx, ColorTheme.RED)),
            Triple(ColorTheme.YELLOW, R.string.color_yellow, ThemeManager.bulletColor(ctx, ColorTheme.YELLOW)),
            Triple(ColorTheme.PURPLE, R.string.color_purple, ThemeManager.bulletColor(ctx, ColorTheme.PURPLE))
        )
        val chips = options.map { (theme, label, color) ->
            val selected = theme == s.colorTheme
            TextView(ctx).apply {
                text = getString(label)
                textSize = 13f
                minHeight = (48 * dp).toInt()
                gravity = android.view.Gravity.CENTER_VERTICAL
                setTextColor(if (selected) color else p.textPrimary)
                background = GradientDrawable().apply {
                    cornerRadius = 10f * dp
                    if (selected) { setColor(ColorUtils.setAlphaComponent(color, 30)); setStroke((2 * dp).toInt(), color) }
                    else { setColor(p.bgElevated); setStroke(dp.toInt().coerceAtLeast(1), p.border) }
                }
                val dot = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color); setSize((22 * dp).toInt(), (22 * dp).toInt()) }
                val check = if (selected) GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color); setSize((18 * dp).toInt(), (18 * dp).toInt()) } else null
                setCompoundDrawablesWithIntrinsicBounds(dot, null, check, null)
                compoundDrawablePadding = (8 * dp).toInt()
                setPadding((14 * dp).toInt(), (8 * dp).toInt(), (14 * dp).toInt(), (8 * dp).toInt())
                isClickable = true; isFocusable = true
                setOnClickListener {
                    if (theme == FontRepository.settings.colorTheme) return@setOnClickListener
                    FontRepository.updateSettings { it.copy(colorTheme = theme) }
                    requireActivity().recreate()
                }
            }
        }

        // Natural width of the widest chip (dot + padding + label + check + insets) at the current font/display scale.
        val gap = (6 * dp).toInt()
        val chipW = chips.maxOf {
            (it.paint.measureText(it.text.toString()) + (22 + 8 + 8 + 18 + 28) * dp + 4 * dp).toInt()
        }
        val cols = ((chipsWidth + gap) / (chipW + gap)).coerceIn(1, chips.size)
        for (rowChips in chips.chunked(cols)) {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            for (c in 0 until cols) {
                val chip: View = rowChips.getOrNull(c) ?: View(ctx)     // spacer keeps every column the same width
                chip.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = if (c < cols - 1) gap else 0
                    bottomMargin = gap
                }
                row.addView(chip)
            }
            container.addView(row)
        }
    }

    // ── theme mode ──────────────────────────────────────────────────────────

    private fun renderThemeModeSpinner(s: AppSettings) {
        val modes = listOf(ThemeMode.SYSTEM, ThemeMode.DAY, ThemeMode.NIGHT)
        val labels = listOf(R.string.theme_system, R.string.theme_day, R.string.theme_night).map { getString(it) }
        val adapter = ArrayAdapter(requireContext(), android.R.layout.simple_spinner_item, labels)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerThemeMode.adapter = adapter
        binding.spinnerThemeMode.setSelection(modes.indexOf(s.themeMode))
        var ready = false
        binding.spinnerThemeMode.post { ready = true }          // ignore the initial programmatic selection
        binding.spinnerThemeMode.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, v: View?, pos: Int, id: Long) {
                if (!ready) return
                val mode = modes[pos]
                if (mode == FontRepository.settings.themeMode) return
                FontRepository.updateSettings { it.copy(themeMode = mode) }
                requireActivity().recreate()
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
    }

    // ── switches ────────────────────────────────────────────────────────────

    private fun renderSwitches(s: AppSettings) {
        binding.switchGlyphAll.isChecked = s.glyphShowAll
        binding.switchGlyphAll.setOnCheckedChangeListener { _, on -> FontRepository.updateSettings { it.copy(glyphShowAll = on) } }
        binding.switchGlyphEmpty.isChecked = s.glyphShowEmpty
        binding.switchGlyphEmpty.setOnCheckedChangeListener { _, on -> FontRepository.updateSettings { it.copy(glyphShowEmpty = on) } }
        binding.switchGlyphWhitespace.isChecked = s.glyphShowWhitespace
        binding.switchGlyphWhitespace.setOnCheckedChangeListener { _, on -> FontRepository.updateSettings { it.copy(glyphShowWhitespace = on) } }

        binding.switchHideFavorites.isChecked = s.hideFavoritesFromLibrary
        binding.switchHideFavorites.setOnCheckedChangeListener { _, on -> FontRepository.updateSettings { it.copy(hideFavoritesFromLibrary = on) } }
        binding.switchHideAddButton.isChecked = s.hideFloatingAddButton
        binding.switchHideAddButton.setOnCheckedChangeListener { _, on -> FontRepository.updateSettings { it.copy(hideFloatingAddButton = on) } }

        binding.switchPreferMeta.isChecked = s.preferMetaSample
        updateBuiltinDesc(s.preferMetaSample)
        binding.switchPreferMeta.setOnCheckedChangeListener { _, on ->
            FontRepository.updateSettings { it.copy(preferMetaSample = on) }
            updateBuiltinDesc(on)
        }

        binding.switchDedicatedExternal.isChecked = s.dedicatedExternalSample
        binding.inputDedicatedExternal.visibility = if (s.dedicatedExternalSample) View.VISIBLE else View.GONE
        binding.etDedicatedExternal.setText(s.dedicatedExternalSampleText)
        binding.switchDedicatedExternal.setOnCheckedChangeListener { _, on ->
            FontRepository.updateSettings { it.copy(dedicatedExternalSample = on) }
            binding.inputDedicatedExternal.visibility = if (on) View.VISIBLE else View.GONE
        }
        binding.etDedicatedExternal.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun onTextChanged(c: CharSequence?, a: Int, b: Int, d: Int) {}
            override fun afterTextChanged(e: android.text.Editable?) {
                val text = e?.toString().orEmpty()
                if (text != FontRepository.settings.dedicatedExternalSampleText)
                    FontRepository.updateSettings { it.copy(dedicatedExternalSampleText = text) }
            }
        })

        binding.switchRecursive.isChecked = s.folderRecursive
        binding.switchRecursive.setOnCheckedChangeListener { _, on -> FontRepository.updateSettings { it.copy(folderRecursive = on) } }
    }

    private fun updateBuiltinDesc(on: Boolean) {
        binding.tvBuiltinSampleDesc.setText(if (on) R.string.settings_builtin_sample_on else R.string.settings_builtin_sample_off)
    }

    // ── language threshold ──────────────────────────────────────────────────

    /** Slider 0..18 → 10%..100% in steps of 5. */
    private fun renderThreshold(s: AppSettings) {
        fun pct(progress: Int) = 10 + progress * 5
        binding.seekThreshold.progress = ((s.langCoverageThreshold - 10) / 5).coerceIn(0, 18)
        binding.tvThresholdTitle.text = getString(R.string.settings_threshold_title, pct(binding.seekThreshold.progress))
        binding.seekThreshold.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                binding.tvThresholdTitle.text = getString(R.string.settings_threshold_title, pct(progress))
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {
                val v = pct(binding.seekThreshold.progress)
                FontRepository.updateSettings { it.copy(langCoverageThreshold = v) }
            }
        })
    }

    /** Re-parses every font with the current threshold: folder fonts via the scanner, imported ones here. */
    private fun reanalyse() {
        Toast.makeText(requireContext(), R.string.settings_reanalyse_started, Toast.LENGTH_SHORT).show()
        FolderScanner.reanalyseAll(requireContext())
    }

    override fun onDestroyView() { _binding = null; super.onDestroyView() }
}

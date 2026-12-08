package app.mrm.fontlens.ui.meta

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import app.mrm.fontlens.R
import app.mrm.fontlens.data.FontRepository
import app.mrm.fontlens.data.META_FIELDS
import app.mrm.fontlens.data.fieldValue
import app.mrm.fontlens.databinding.FragmentMetaEditBinding
import app.mrm.fontlens.databinding.ItemEditFieldBinding
import app.mrm.fontlens.utils.EditResult
import app.mrm.fontlens.utils.FontMetadataEditor
import app.mrm.fontlens.utils.TypefaceLoader
import kotlinx.coroutines.launch

class MetaEditFragment : Fragment() {

    private var _binding: FragmentMetaEditBinding? = null
    private val binding get() = _binding!!
    private val fields = ArrayList<Pair<String, ItemEditFieldBinding>>()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentMetaEditBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val id = requireArguments().getString("fontId")
        val font = id?.let { FontRepository.getById(it) } ?: run { findNavController().popBackStack(); return }
        val original = font.meta

        binding.toolbar.setNavigationOnClickListener { findNavController().popBackStack() }

        fields.clear()
        val inflater = LayoutInflater.from(requireContext())

        // File name (without extension): renames the real file when saved
        val currentFileName = app.mrm.fontlens.utils.FontFileRenamer.fileName(requireContext(), font.uri)
        val (fileBase, fileExt) = currentFileName?.let { app.mrm.fontlens.utils.FileNames.split(it) } ?: ("" to "")
        val nameEditable = FontRepository.isInLibrary(font.id)
        var fileRow: ItemEditFieldBinding? = null
        if (currentFileName != null) {
            val row = ItemEditFieldBinding.inflate(inflater, binding.formContainer, false)
            row.tvFieldLabel.text = getString(R.string.meta_file_name)
            row.etFieldValue.setText(fileBase)
            row.etFieldValue.inputType = android.text.InputType.TYPE_CLASS_TEXT
            if (!nameEditable) {                       // fonts opened from other apps: shown, but never renamed
                row.etFieldValue.isEnabled = false
                row.inputLayout.isEnabled = false
            } else if (fileExt.isNotEmpty()) row.inputLayout.helperText = getString(R.string.meta_file_name_hint, fileExt)
            binding.formContainer.addView(row.root)
            fileRow = row
        }
        for ((key, _) in META_FIELDS) {
            val row = ItemEditFieldBinding.inflate(inflater, binding.formContainer, false)
            val value = original.fieldValue(key)
            row.tvFieldLabel.text = metaLabel(requireContext(), key)
            row.etFieldValue.setText(value)
            row.etFieldValue.hint = value.ifEmpty { "—" }
            binding.formContainer.addView(row.root)
            fields.add(key to row)
        }

        binding.btnSave.setOnClickListener {
            val updates = HashMap<String, String>()
            for ((key, row) in fields) {
                val text = row.etFieldValue.text?.toString().orEmpty()
                if (text != original.fieldValue(key)) updates[key] = text
            }
            val newBase = fileRow?.etFieldValue?.text?.toString()?.trim().orEmpty()
            val renameWanted = nameEditable && fileRow != null && newBase != fileBase
            if (renameWanted && app.mrm.fontlens.utils.FileNames.sanitizeBase(newBase) == null) {
                fileRow?.inputLayout?.error = getString(R.string.meta_invalid_filename)
                return@setOnClickListener
            }
            fileRow?.inputLayout?.error = null
            if (updates.isEmpty() && !renameWanted) { findNavController().popBackStack(); return@setOnClickListener }

            binding.btnSave.isEnabled = false
            val ctx = requireContext().applicationContext
            val appScope = viewLifecycleOwner.lifecycleScope
            appScope.launch {
                // Rename first so the metadata write targets the file's new location
                if (renameWanted) {
                    val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                        app.mrm.fontlens.utils.FontFileRenamer.rename(ctx, font.uri, currentFileName!!, newBase)
                    }
                    when (r) {
                        is app.mrm.fontlens.utils.FontFileRenamer.Result.Success -> {
                            if (r.newUri != font.uri) {
                                FontRepository.updateFontUri(font.id, r.newUri)
                                TypefaceLoader.invalidate(font.id)
                            }
                        }
                        is app.mrm.fontlens.utils.FontFileRenamer.Result.Failure -> {
                            Toast.makeText(ctx, ctx.getString(R.string.meta_rename_failed, r.reason), Toast.LENGTH_LONG).show()
                            _binding?.btnSave?.isEnabled = true
                            return@launch
                        }
                    }
                    if (updates.isEmpty()) {
                        Toast.makeText(ctx, R.string.meta_saved, Toast.LENGTH_SHORT).show()
                        if (_binding != null) findNavController().popBackStack()
                        return@launch
                    }
                }
                val target = FontRepository.getById(font.id)?.uri ?: font.uri
                val result = FontMetadataEditor.write(ctx, target, updates, FontRepository.settings.langCoverageThreshold)
                when (result) {
                    is EditResult.Success -> {
                        TypefaceLoader.invalidate(font.id)
                        FontRepository.updateFontMeta(font.id, result.meta)
                        Toast.makeText(ctx, R.string.meta_saved, Toast.LENGTH_SHORT).show()
                        if (_binding != null) findNavController().popBackStack()
                    }
                    is EditResult.Failure -> {
                        Toast.makeText(ctx, ctx.getString(R.string.meta_save_failed, result.reason), Toast.LENGTH_LONG).show()
                        _binding?.btnSave?.isEnabled = true
                    }
                }
            }
        }
    }

    override fun onDestroyView() { fields.clear(); _binding = null; super.onDestroyView() }
}

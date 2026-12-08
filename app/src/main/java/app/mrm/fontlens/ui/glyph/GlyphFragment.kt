package app.mrm.fontlens.ui.glyph

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import app.mrm.fontlens.data.FontRepository
import app.mrm.fontlens.databinding.FragmentGlyphBinding
import app.mrm.fontlens.utils.TypefaceLoader
import kotlinx.coroutines.launch

class GlyphFragment : Fragment() {

    private var _binding: FragmentGlyphBinding? = null
    private val binding get() = _binding!!
    private var helper: GlyphUiHelper? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentGlyphBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val font = requireArguments().getString("fontId")?.let { FontRepository.getById(it) }
            ?: run { findNavController().popBackStack(); return }

        fun start() {
            if (_binding == null) return
            helper = GlyphUiHelper(binding, font, viewLifecycleOwner.lifecycleScope) { findNavController().popBackStack() }.also { it.setup() }
        }
        if (TypefaceLoader.getTypeface(font.id) != null) start()
        else viewLifecycleOwner.lifecycleScope.launch {
            TypefaceLoader.load(requireContext().applicationContext, font.id, font.uri)
            start()
        }
    }

    override fun onDestroyView() { helper = null; _binding = null; super.onDestroyView() }
}

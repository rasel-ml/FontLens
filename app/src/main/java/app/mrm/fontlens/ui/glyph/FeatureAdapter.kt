package app.mrm.fontlens.ui.glyph

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Toast
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import app.mrm.fontlens.R
import app.mrm.fontlens.databinding.ItemFeatureCellBinding
import app.mrm.fontlens.utils.ThemeManager

/** Grid of [FeatureCell]s (ligatures, small caps, swashes, …) drawn with the font and the feature switched on. */
class FeatureAdapter(private var typeface: Typeface?) : ListAdapter<FeatureCell, FeatureAdapter.VH>(DIFF) {

    class VH(val b: ItemFeatureCellBinding) : RecyclerView.ViewHolder(b.root)

    fun update(cells: List<FeatureCell>, tf: Typeface?) {
        typeface = tf
        submitList(cells)
        notifyItemRangeChanged(0, itemCount)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(ItemFeatureCellBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val cell = getItem(position)
        val b = holder.b
        val p = ThemeManager.activePalette
        b.tvGlyph.typeface = typeface ?: Typeface.DEFAULT
        b.tvGlyph.fontFeatureSettings = cell.settings          // null resets (combining marks)
        b.tvGlyph.text = cell.text
        b.tvGlyph.setTextColor(p.textPrimary)
        b.tvSubtitle.text = cell.subtitle
        b.tvSubtitle.setTextColor(p.textMuted)
        b.tvTag.text = cell.tag.orEmpty()
        b.tvTag.setTextColor(p.accent)
        b.root.contentDescription = cell.subtitle
        val ctx = b.root.context
        b.root.setOnClickListener { copy(ctx, cell.text.removePrefix("\u25CC")) }
        b.root.setOnLongClickListener { copy(ctx, cell.subtitle); true }
    }

    private fun copy(ctx: Context, text: String) {
        val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText("glyph", text))
        Toast.makeText(ctx, ctx.getString(R.string.copied, text), Toast.LENGTH_SHORT).show()
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<FeatureCell>() {
            override fun areItemsTheSame(a: FeatureCell, b: FeatureCell) = a == b
            override fun areContentsTheSame(a: FeatureCell, b: FeatureCell) = a == b
        }
    }
}

package app.mrm.fontlens.ui.meta

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import app.mrm.fontlens.R
import app.mrm.fontlens.databinding.ItemMetaRowBinding

/** Localised label for a [app.mrm.fontlens.data.META_FIELDS] key. */
fun metaLabel(ctx: Context, key: String): String = ctx.getString(when (key) {
    "family" -> R.string.meta_family
    "subfamily" -> R.string.meta_subfamily
    "fullName" -> R.string.meta_full_name
    "version" -> R.string.meta_version
    "postscript" -> R.string.meta_postscript
    "manufacturer" -> R.string.meta_manufacturer
    "designer" -> R.string.meta_designer
    "description" -> R.string.meta_description
    "trademark" -> R.string.meta_trademark
    "license" -> R.string.meta_license
    "licenseURL" -> R.string.meta_license_url
    "vendorURL" -> R.string.meta_vendor_url
    "designerURL" -> R.string.meta_designer_url
    "sampleText" -> R.string.meta_sample_text
    else -> R.string.meta_unknown
})

fun copyToClipboard(ctx: Context, text: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("metadata", text))
    val shown = if (text.length > 40) text.take(40) + "…" else text
    Toast.makeText(ctx, ctx.getString(R.string.meta_copied, shown), Toast.LENGTH_SHORT).show()
}

class MetaAdapter(private val items: List<Pair<String, String>>) : RecyclerView.Adapter<MetaAdapter.VH>() {

    class VH(val binding: ItemMetaRowBinding) : RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(ItemMetaRowBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val (key, value) = items[holder.bindingAdapterPosition.coerceAtLeast(0)]
        holder.binding.tvKey.text = key
        holder.binding.tvValue.text = value
        // Each part copies only itself; neither opens the editor.
        holder.binding.tvKey.setOnClickListener { copyToClipboard(it.context, key) }
        holder.binding.tvValue.setOnClickListener { copyToClipboard(it.context, value) }
    }

    override fun getItemCount() = items.size
}

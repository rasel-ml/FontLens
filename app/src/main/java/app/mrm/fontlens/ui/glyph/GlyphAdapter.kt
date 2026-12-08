package app.mrm.fontlens.ui.glyph

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.Toast
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.core.graphics.ColorUtils
import app.mrm.fontlens.R
import app.mrm.fontlens.data.CharCoverage
import app.mrm.fontlens.databinding.ItemGlyphCellBinding
import app.mrm.fontlens.utils.ThemeManager

class GlyphAdapter(
    private var typeface: Typeface?,
    private val coverage: CharCoverage,
    private var showAll: Boolean = false
) : ListAdapter<Int, GlyphAdapter.VH>(DIFF) {

    private var circleTypeface: Typeface? = null
    private var circleOk = true

    /**
     * Combining marks have zero advance. Alone in a wrap_content TextView they get width 0, are drawn left of the origin
     * and the TextView clips them away, so they look empty (or sit oddly low/high). Like the Unicode charts, show them on
     * a dotted circle (or a no-break space when the font has no circle); copying still copies the bare character.
     */
    private fun displayText(cp: Int, ch: String): String {
        when (Character.getType(cp).toByte()) {
            Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK -> {
                if (circleTypeface !== typeface) {
                    circleTypeface = typeface
                    circleOk = android.graphics.Paint().apply { typeface = this@GlyphAdapter.typeface ?: Typeface.DEFAULT }.hasGlyph("\u25CC")
                }
                return (if (circleOk) "\u25CC" else "\u00A0") + ch
            }
        }
        return ch
    }

    private var cellDrawables: Array<android.graphics.drawable.Drawable.ConstantState?>? = null
    private var drawablesForAccent = 0

    fun update(codepoints: List<Int>, showAllMode: Boolean, tf: Typeface?) {
        showAll = showAllMode
        typeface = tf
        submitList(codepoints)
        notifyItemRangeChanged(0, itemCount)
    }

    class VH(val b: ItemGlyphCellBinding) : RecyclerView.ViewHolder(b.root)

    companion object {
        val DIFF = object : DiffUtil.ItemCallback<Int>() {
            override fun areItemsTheSame(a: Int, b: Int) = a == b
            override fun areContentsTheSame(a: Int, b: Int) = a == b
        }
        private const val NORMAL = 0
        private const val PRESENT = 1
        private const val MISSING = 2
    }

    /** Three cell backgrounds, built once per accent colour instead of once per bind. */
    private fun cellBackground(kind: Int, dp: Float, accent: Int): android.graphics.drawable.Drawable {
        if (cellDrawables == null || drawablesForAccent != accent) {
            drawablesForAccent = accent
            fun make(fill: Int, stroke: Int) = GradientDrawable().apply {
                cornerRadius = 8f * dp
                setColor(fill); setStroke(dp.toInt().coerceAtLeast(1), stroke)
            }.constantState
            val red = Color.rgb(220, 60, 60)
            cellDrawables = arrayOf(
                make(ColorUtils.setAlphaComponent(accent, 15), ColorUtils.setAlphaComponent(accent, 45)),
                make(ColorUtils.setAlphaComponent(accent, 18), ColorUtils.setAlphaComponent(accent, 60)),
                make(ColorUtils.setAlphaComponent(red, 12), ColorUtils.setAlphaComponent(red, 40))
            )
        }
        return cellDrawables!![kind]!!.newDrawable()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(ItemGlyphCellBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) {
        val cp = getItem(position)
        val ch = String(Character.toChars(cp))
        val b = holder.b
        val ctx = b.root.context
        val p = ThemeManager.activePalette
        val dp = ctx.resources.displayMetrics.density
        val present = coverage.contains(cp)
        val hex = "U+%04X".format(cp)

        b.tvGlyph.text = displayText(cp, ch)
        b.tvGlyph.typeface = typeface ?: Typeface.DEFAULT
        b.tvCodepoint.text = hex

        val missing = showAll && !present
        b.root.background = cellBackground(if (missing) MISSING else if (showAll) PRESENT else NORMAL, dp, p.accent)
        b.tvGlyph.setTextColor(if (missing) Color.argb(130, 220, 60, 60) else p.textPrimary)
        b.tvCodepoint.setTextColor(if (missing) Color.argb(80, 200, 60, 60) else p.textMuted)
        b.root.alpha = if (missing) 0.65f else 1f
        b.root.contentDescription = hex

        b.root.setOnClickListener { copy(ctx, "glyph", ch, ch) }
        b.root.setOnLongClickListener { copy(ctx, "unicode", hex, hex); true }
    }

    private fun copy(ctx: Context, label: String, text: String, shown: String) {
        val cb = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cb.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(ctx, ctx.getString(R.string.copied, shown), Toast.LENGTH_SHORT).show()
    }
}

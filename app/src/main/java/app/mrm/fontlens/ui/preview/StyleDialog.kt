package app.mrm.fontlens.ui.preview

import android.content.DialogInterface
import androidx.appcompat.app.AlertDialog
import androidx.core.graphics.ColorUtils
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.mrm.fontlens.R
import app.mrm.fontlens.utils.ThemeManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Tabbed style dialogs for the preview screen.
 *  - Background: Solid | Gradient | Texture (the texture grid ends with a "+" that opens the image picker)
 *  - Font colour: Solid | Gradient
 * The solid tab embeds the existing [ColorPickerDialog] content unchanged.
 */
object StyleDialog {

    private val PALETTE = longArrayOf(
        0xFFF44336, 0xFFFF5722, 0xFFFF9800, 0xFFFFC107, 0xFFFFEB3B, 0xFFCDDC39,
        0xFF8BC34A, 0xFF4CAF50, 0xFF009688, 0xFF00BCD4, 0xFF03A9F4, 0xFF2196F3,
        0xFF3F51B5, 0xFF673AB7, 0xFF9C27B0, 0xFFE91E63, 0xFF795548, 0xFF607D8B,
        0xFFFFFFFF, 0xFFBDBDBD, 0xFF424242, 0xFF000000
    ).map { it.toInt() }

    fun showBackground(
        ctx: Context, scope: CoroutineScope, initialColor: Int, initialGradient: GradientSpec?, selectedTexture: String?,
        onSolid: (Int) -> Unit, onGradient: (GradientSpec) -> Unit, onTexture: (String) -> Unit, onCustomImage: () -> Unit
    ) = show(
        ctx, scope, ctx.getString(R.string.background), initialColor, initialGradient, true, selectedTexture,
        onSolid, onGradient, onTexture, onCustomImage
    )

    fun showFontColor(
        ctx: Context, initialColor: Int, initialGradient: GradientSpec?,
        onSolid: (Int) -> Unit, onGradient: (GradientSpec) -> Unit
    ) = show(
        ctx, null, ctx.getString(R.string.font_color), initialColor, initialGradient, false, null,
        onSolid, onGradient, {}, {}
    )

    private fun show(
        ctx: Context, scope: CoroutineScope?, title: String, initialColor: Int, initialGradient: GradientSpec?,
        withTexture: Boolean, selectedTexture: String?,
        onSolid: (Int) -> Unit, onGradient: (GradientSpec) -> Unit, onTexture: (String) -> Unit, onCustomImage: () -> Unit
    ) {
        val dp = ctx.resources.displayMetrics.density
        val p = ThemeManager.activePalette
        fun px(v: Int) = (v * dp).toInt()

        val solid = ColorPickerDialog.createContent(ctx, initialColor)
        val gradient = GradientPane(ctx, initialGradient)
        var dialogRef: AlertDialog? = null
        val texture: View? = if (withTexture) texturePane(ctx, scope!!, selectedTexture, { name ->
            onTexture(name); dialogRef?.dismiss()
        }, { onCustomImage(); dialogRef?.dismiss() }) else null

        val body = FrameLayout(ctx)
        val panes = buildList {
            add(ctx.getString(R.string.tab_solid) to solid.view)
            add(ctx.getString(R.string.tab_gradient) to gradient.view)
            if (texture != null) add(ctx.getString(R.string.tab_texture) to texture)
        }
        panes.forEach { body.addView(it.second, FrameLayout.LayoutParams(-1, -2)) }

        // Segmented tabs: equal-width cells that grow with the label/font scale, wrapping into rows instead of clipping.
        val tabRow = OptionFlow(ctx, px(8)).apply { setPadding(px(24), px(0), px(24), px(12)) }
        val tabViews = panes.map { (label, _) -> optionChip(ctx, label).also { tabRow.addView(it) } }
        var current = 0
        fun select(i: Int) {
            current = i
            panes.forEachIndexed { idx, pane -> pane.second.visibility = if (idx == i) View.VISIBLE else View.GONE }
            tabViews.forEachIndexed { idx, tv -> styleOption(tv, idx == i) }
            // the texture tab applies on tap, so it has no Apply button
            dialogRef?.getButton(DialogInterface.BUTTON_POSITIVE)?.visibility =
                if (texture != null && i == panes.lastIndex) View.GONE else View.VISIBLE
        }
        tabViews.forEachIndexed { i, tv -> tv.setOnClickListener { select(i) } }

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(tabRow)
            addView(android.widget.ScrollView(ctx).apply { addView(body) }, LinearLayout.LayoutParams(-1, -2))
        }

        val dialog = MaterialAlertDialogBuilder(ctx)
            .setCustomTitle(TextView(ctx).apply {
                text = title; textSize = 20f; setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(p.textPrimary); gravity = Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(px(24), px(22), px(24), px(14))
                textAlignment = View.TEXT_ALIGNMENT_VIEW_START
            })
            .setView(root)
            .setBackground(GradientDrawable().apply { cornerRadius = 28f * dp; setColor(ColorUtils.compositeColors(ColorUtils.setAlphaComponent(p.accent, 14), p.bgSurface)) })
            .setPositiveButton(R.string.apply, null)   // overridden below so invalid input keeps the dialog open
            .setNegativeButton(R.string.cancel, null)
            .create()
        dialogRef = dialog
        dialog.setOnShowListener {
            select(current)
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                if (current == 0) { onSolid(solid.color()); dialog.dismiss() }
                else {
                    val spec = gradient.spec()
                    if (spec == null) Toast.makeText(ctx, R.string.gradient_need_two, Toast.LENGTH_SHORT).show()
                    else { onGradient(spec); dialog.dismiss() }
                }
            }
        }
        select(0)
        dialog.show()
    }

    /** A selectable option label that takes the width it needs (single line, never shrunk or cut off). */
    private fun optionChip(ctx: Context, label: String, compact: Boolean = false): TextView {
        val dp = ctx.resources.displayMetrics.density
        return TextView(ctx).apply {
            text = label; textSize = if (compact) 13f else 14f; gravity = Gravity.CENTER
            maxLines = 1; ellipsize = null
            minHeight = ((if (compact) 34 else 44) * dp).toInt()          // compact = second-level (gradient type) chips
            val v = ((if (compact) 5 else 8) * dp).toInt()
            setPadding(((if (compact) 12 else 16) * dp).toInt(), v, ((if (compact) 12 else 16) * dp).toInt(), v)
            isClickable = true; isFocusable = true
        }
    }

    /** Tonal selected state (accent tint + accent outline) vs. quiet outlined state; all colours come from the theme. */
    private fun styleOption(tv: TextView, on: Boolean) {
        val dp = tv.resources.displayMetrics.density
        val p = ThemeManager.activePalette
        tv.background = GradientDrawable().apply {
            cornerRadius = (if (tv.minHeight < 40 * dp) 10f else 14f) * dp
            if (on) { setColor(ColorUtils.setAlphaComponent(p.accent, 36)); setStroke((2 * dp).toInt(), p.accent) }
            else { setColor(p.bgElevated); setStroke((1 * dp).toInt().coerceAtLeast(1), p.border) }
        }
        tv.setTextColor(if (on) p.accent else p.textSecondary)
        tv.setTypeface(null, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        tv.isSelected = on
    }

    /**
     * Lays out options as equal-width cells. Columns = as many as fit the widest label's natural width, so at normal
     * sizes everything shares one row and at large font/display scale it drops to more rows (down to one per row);
     * labels are never narrowed, and the height grows as needed.
     */
    private class OptionFlow(ctx: Context, private val gap: Int) : ViewGroup(ctx) {
        private var cols = 1
        private var cellW = 0

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val total = View.MeasureSpec.getSize(widthSpec)
            val avail = (total - paddingLeft - paddingRight).coerceAtLeast(1)
            val n = childCount
            val unspec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            var widest = 0
            for (i in 0 until n) { val c = getChildAt(i); c.measure(unspec, unspec); widest = maxOf(widest, c.measuredWidth) }
            cols = ((avail + gap) / (widest + gap)).coerceIn(1, maxOf(n, 1))
            cellW = (avail - gap * (cols - 1)) / cols
            var h = 0; var rowH = 0
            for (i in 0 until n) {
                val c = getChildAt(i)
                c.measure(View.MeasureSpec.makeMeasureSpec(cellW, View.MeasureSpec.EXACTLY), unspec)
                rowH = maxOf(rowH, c.measuredHeight)
                if (i % cols == cols - 1 || i == n - 1) { h += rowH + (if (h > 0) gap else 0); rowH = 0 }
            }
            setMeasuredDimension(resolveSize(total, widthSpec), h + paddingTop + paddingBottom)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            var y = paddingTop; var rowH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                val x = paddingLeft + (i % cols) * (cellW + gap)
                c.layout(x, y, x + cellW, y + c.measuredHeight)
                rowH = maxOf(rowH, c.measuredHeight)
                if (i % cols == cols - 1) { y += rowH + gap; rowH = 0 }
            }
        }
    }

    /** Fixed-size cells wrapped into rows by available width; the block of cells is centred horizontally. */
    private class ChipGrid(ctx: Context, private val cell: Int) : ViewGroup(ctx) {
        private var cols = 1

        override fun onMeasure(widthSpec: Int, heightSpec: Int) {
            val avail = View.MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight
            cols = (avail / cell).coerceAtLeast(1)
            val n = childCount
            val cellSpec = View.MeasureSpec.makeMeasureSpec(cell, View.MeasureSpec.EXACTLY)
            for (i in 0 until n) getChildAt(i).measure(cellSpec, cellSpec)
            val rows = (n + cols - 1) / cols
            val wanted = minOf(cols, n).coerceAtLeast(1) * cell + paddingLeft + paddingRight
            setMeasuredDimension(resolveSize(wanted, widthSpec), rows * cell + paddingTop + paddingBottom)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val n = childCount
            val used = minOf(cols, n) * cell
            val left = paddingLeft + ((r - l) - paddingLeft - paddingRight - used) / 2
            for (i in 0 until n) {
                val x = left + (i % cols) * cell
                val y = paddingTop + (i / cols) * cell
                getChildAt(i).layout(x, y, x + cell, y + cell)
            }
        }
    }

    // ── gradient tab ────────────────────────────────────────────────────────

    private class GradientPane(val ctx: Context, initial: GradientSpec?) {
        private val dp = ctx.resources.displayMetrics.density
        private val p = ThemeManager.activePalette
        private fun px(v: Int) = (v * dp).toInt()

        private val colors = mutableListOf<Int>()         // chip colours (palette + custom ones)
        private val selected = mutableListOf<Int>()       // selection order = gradient order
        private var type = initial?.type ?: GradientType.LINEAR
        /** Chips flow into as many columns as fit the width the dialog really offers, centred, never clipped. */
        private val grid = ChipGrid(ctx, (50 * ctx.resources.displayMetrics.density).toInt())
        private val strip = View(ctx)
        private val typeViews = mutableMapOf<GradientType, TextView>()

        val view = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL; setPadding(px(24), px(8), px(24), px(8)) }

        init {
            colors += PALETTE
            initial?.colors?.forEach { c -> if (c !in colors) colors.add(0, c); selected += c }
            view.addView(TextView(ctx).apply { setText(R.string.gradient_hint); textSize = 12f; setTextColor(p.textMuted) })
            view.addView(strip, LinearLayout.LayoutParams(-1, px(36)).apply { topMargin = px(8); bottomMargin = px(8) })
            view.addView(grid, LinearLayout.LayoutParams(-1, -2))
            val types = OptionFlow(ctx, px(8))
            GradientType.values().forEach { t ->
                val tv = optionChip(ctx, ctx.getString(t.label), compact = true).apply { setOnClickListener { type = t; refresh() } }
                typeViews[t] = tv
                types.addView(tv)
            }
            view.addView(types, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(12) })
            refresh()
        }

        /** The chosen gradient, or null when fewer than two colours are selected. */
        fun spec() = if (selected.size >= 2) GradientSpec(selected.toIntArray(), type) else null

        private fun chip(color: Int?, on: Boolean): View = FrameLayout(ctx).apply {
            val size = px(38)
            val dot = TextView(ctx).apply {
                gravity = Gravity.CENTER; textSize = 16f
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    if (color != null) setColor(color) else setColor(Color.TRANSPARENT)
                    setStroke(if (on) px(3) else px(1), if (on) p.accent else p.textMuted)
                }
                if (color == null) { text = "+"; setTextColor(p.textMuted); textSize = 20f }
                else if (on) {
                    text = (selected.indexOf(color) + 1).toString()
                    setTextColor(if (Color.luminance(color) > 0.5f) Color.BLACK else Color.WHITE)
                    textSize = 13f
                }
            }
            addView(dot, FrameLayout.LayoutParams(size, size, Gravity.CENTER))
        }

        private fun refresh() {
            grid.removeAllViews()
            colors.forEach { c ->
                grid.addView(chip(c, c in selected).apply {
                    setOnClickListener { if (c in selected) selected.remove(c) else selected.add(c); refresh() }
                })
            }
            grid.addView(chip(null, false).apply {
                contentDescription = ctx.getString(R.string.add_custom_color)
                setOnClickListener {
                    ColorPickerDialog.show(ctx, ctx.getString(R.string.add_custom_color), Color.WHITE) { c ->
                        if (c !in colors) colors.add(c)
                        if (c !in selected) selected.add(c)
                        refresh()
                    }
                }
            })
            typeViews.forEach { (t, tv) -> styleOption(tv, t == type) }
            // live preview strip (needs ≥ 2 colours; one colour shows flat)
            val s = spec()
            strip.background = when {
                s != null -> s.drawable()
                selected.size == 1 -> android.graphics.drawable.ColorDrawable(selected[0])
                else -> GradientDrawable().apply { setStroke(px(1), p.textMuted) }
            }
        }
    }

    // ── texture tab ─────────────────────────────────────────────────────────

    private class SquareImageView(ctx: Context) : androidx.appcompat.widget.AppCompatImageView(ctx) {
        override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, w)
    }

    private fun texturePane(
        ctx: Context, scope: CoroutineScope, selected: String?, onPick: (String) -> Unit, onCustom: () -> Unit
    ): View {
        val dp = ctx.resources.displayMetrics.density
        val p = ThemeManager.activePalette
        val names = TextureStore.list(ctx)
        val appCtx = ctx.applicationContext
        val cellMin = (96 * dp).toInt()

        val adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = names.size + 1
            override fun getItemViewType(position: Int) = if (position == names.size) 1 else 0
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val m = (4 * dp).toInt()
                val iv = SquareImageView(parent.context).apply {
                    layoutParams = RecyclerView.LayoutParams(-1, -2).apply { setMargins(m, m, m, m) }
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    isClickable = true; isFocusable = true
                }
                return object : RecyclerView.ViewHolder(iv) {}
            }

            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                val iv = holder.itemView as ImageView
                iv.setImageDrawable(null); iv.tag = position
                if (position == names.size) {                       // custom image
                    iv.scaleType = ImageView.ScaleType.CENTER
                    iv.setImageResource(R.drawable.ic_add_image)
                    iv.imageTintList = ColorStateList.valueOf(p.textMuted)
                    iv.contentDescription = ctx.getString(R.string.texture_custom_image)
                    // Same size/shape as the texture cells, grey dashed border, icon centred (CENTER scale type)
                    iv.background = GradientDrawable().apply {
                        cornerRadius = 8 * dp; setColor(Color.TRANSPARENT)
                        setStroke((1.5f * dp).toInt(), p.textMuted, 6 * dp, 4 * dp)
                    }
                    iv.setOnClickListener { onCustom() }
                    return
                }
                val name = names[position]
                iv.scaleType = ImageView.ScaleType.CENTER_CROP
                iv.imageTintList = null
                iv.contentDescription = TextureStore.label(name)
                iv.background = GradientDrawable().apply {
                    cornerRadius = 8 * dp; setColor(p.bgPrimary)
                    setStroke(if (name == selected) (3 * dp).toInt() else (1 * dp).toInt(), if (name == selected) p.accent else p.textMuted)
                }
                iv.setOnClickListener { onPick(name) }
                scope.launch {
                    val bmp = withContext(Dispatchers.IO) { TextureStore.thumb(appCtx, name) }
                    if (iv.tag == position && bmp != null) iv.setImageBitmap(bmp)
                }
            }
        }

        val lm = GridLayoutManager(ctx, 3)
        return RecyclerView(ctx).apply {
            layoutManager = lm
            this.adapter = adapter
            setPadding((12 * dp).toInt(), (8 * dp).toInt(), (12 * dp).toInt(), (8 * dp).toInt())
            clipToPadding = false
            layoutParams = FrameLayout.LayoutParams(-1, (340 * dp).toInt())
            // responsive: as many columns as fit the measured width
            addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
                val usable = (r - l) - v.paddingLeft - v.paddingRight
                val span = (usable / cellMin).coerceAtLeast(1)
                if (lm.spanCount != span) lm.spanCount = span
            }
        }
    }
}

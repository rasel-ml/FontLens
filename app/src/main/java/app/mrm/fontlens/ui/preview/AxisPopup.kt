package app.mrm.fontlens.ui.preview

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import app.mrm.fontlens.utils.FontAxis
import app.mrm.fontlens.utils.ThemeManager

/**
 * Floating slider panel for variable-font axes, anchored above a toolbar button.
 * It is not focusable, so the keyboard and the preview stay usable; it fades while a slider is being dragged so the
 * text and background behind it remain visible.
 */
object AxisPopup {

    private const val STEPS = 1000
    private const val DRAG_ALPHA = 0.35f

    /**
     * @param values current value per axis tag (axes missing from it use their default); updated in place.
     * @param onChange called on every slider movement with the tag that changed.
     */
    fun show(anchor: View, axes: List<FontAxis>, values: MutableMap<String, Float>, onChange: (String) -> Unit): PopupWindow {
        val ctx = anchor.context
        val dm = ctx.resources.displayMetrics
        val dp = dm.density
        val p = ThemeManager.activePalette
        fun px(v: Int) = (v * dp).toInt()

        val column = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        axes.forEach { column.addView(row(ctx, it, values, onChange, ::px)) }

        val scroll = ScrollView(ctx).apply { addView(column); isVerticalScrollBarEnabled = false }
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16), px(10), px(16), px(10))
            background = GradientDrawable().apply {
                cornerRadius = 16f * dp
                setColor(p.bgSurface)
                setStroke(px(1), p.border)
            }
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }

        // "More below" indicator: its own row under the scroll area, so it never covers a slider or label.
        // The row is added only once we know the axes don't fit; the arrow shows while more content is below.
        val arrow = android.widget.ImageView(ctx).apply {
            setImageResource(app.mrm.fontlens.R.drawable.ic_arrow_down)
            imageTintList = ColorStateList.valueOf(p.accent)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            visibility = View.GONE
        }
        panel.addView(arrow, LinearLayout.LayoutParams(px(24), px(20)).apply { gravity = Gravity.CENTER_HORIZONTAL })
        fun updateArrow() {
            val child = scroll.getChildAt(0) ?: return
            val overflow = child.height > scroll.height - scroll.paddingTop - scroll.paddingBottom
            if (!overflow) { if (arrow.visibility != View.GONE) arrow.visibility = View.GONE; return }
            if (arrow.visibility == View.GONE) arrow.visibility = View.INVISIBLE      // reserve the row, then re-measure
            val more = scroll.canScrollVertically(1)
            val want = if (more) View.VISIBLE else View.INVISIBLE
            if (arrow.visibility != want) arrow.visibility = want
        }
        scroll.setOnScrollChangeListener { _, _, _, _, _ -> updateArrow() }
        scroll.viewTreeObserver.addOnGlobalLayoutListener { updateArrow() }
        scroll.post { updateArrow() }

        val width = minOf(dm.widthPixels - px(24), px(340))
        val rowHeight = px(74)
        val height = minOf(axes.size * rowHeight + px(20), (dm.heightPixels * 0.5f).toInt())
        val popup = PopupWindow(panel, width, height, false).apply {
            isOutsideTouchable = true
            elevation = 12f * dp
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
        }
        panel.tag = popup          // marks the view that [fade] animates
        popup.showAsDropDown(anchor, 0, -(anchor.height + height + px(8)), Gravity.START)
        return popup
    }

    private fun row(ctx: Context, axis: FontAxis, values: MutableMap<String, Float>, onChange: (String) -> Unit, px: (Int) -> Int): View {
        val p = ThemeManager.activePalette
        val value = values[axis.tag]?.let { axis.clamp(it) } ?: axis.default
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, px(6), 0, px(6))
        }

        val name = TextView(ctx).apply { text = axis.label; textSize = 13f; setTextColor(p.textPrimary); setTypeface(typeface, android.graphics.Typeface.BOLD) }
        val current = TextView(ctx).apply { text = FontAxis.format(value); textSize = 13f; setTextColor(p.accent) }
        box.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            addView(current)
        })

        val range = axis.max - axis.min
        val bar = SeekBar(ctx).apply {
            max = STEPS
            progress = if (range > 0f) (((value - axis.min) / range) * STEPS).toInt() else 0
            isEnabled = range > 0f
            progressTintList = ColorStateList.valueOf(p.accent)
            thumbTintList = ColorStateList.valueOf(p.accent)
            progressBackgroundTintList = ColorStateList.valueOf(p.border)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    val v = axis.clamp(axis.min + range * progress / STEPS)
                    values[axis.tag] = v
                    current.text = FontAxis.format(v)
                    onChange(axis.tag)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) = fade(box, true)
                override fun onStopTrackingTouch(sb: SeekBar?) = fade(box, false)
            })
        }
        box.addView(bar, LinearLayout.LayoutParams(-1, -2))

        box.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(TextView(ctx).apply { text = FontAxis.format(axis.min); textSize = 11f; setTextColor(p.textMuted) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(ctx).apply { text = FontAxis.format(axis.max); textSize = 11f; setTextColor(p.textMuted) })
        })
        return box
    }

    /** Fades the whole panel (found by walking up from a row) toward [DRAG_ALPHA] while dragging, back to opaque after. */
    private fun fade(from: View, dragging: Boolean) {
        var v: View? = from
        while (v != null && v.tag !is PopupWindow) v = v.parent as? View
        v?.animate()?.alpha(if (dragging) DRAG_ALPHA else 1f)?.setDuration(if (dragging) 400L else 250L)?.start()
    }
}

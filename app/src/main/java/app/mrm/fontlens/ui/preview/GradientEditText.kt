package app.mrm.fontlens.ui.preview

import android.content.Context
import android.graphics.Canvas
import android.graphics.Shader
import android.util.AttributeSet
import androidx.appcompat.widget.AppCompatEditText

/**
 * EditText whose text can be filled with a [GradientSpec]. The shader is (re)applied to the paint on every draw,
 * sized to the text layout, so it can never go stale after a text, size, typeface or rotation change.
 */
class GradientEditText @JvmOverloads constructor(
    ctx: Context, attrs: AttributeSet? = null, defStyle: Int = androidx.appcompat.R.attr.editTextStyle
) : AppCompatEditText(ctx, attrs, defStyle) {

    var gradient: GradientSpec? = null
        set(value) {
            field = value; cached = null
            // EditText caches its drawn text in a display list that plain invalidate() does not rebuild, which is why
            // the new gradient only showed after something else (e.g. the size) changed. Nudging the size by a
            // fraction of a pixel and back forces that cache to be rebuilt right away.
            val px = textSize
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px + 0.5f)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px)
            invalidate()
        }

    private var cached: Shader? = null
    private var cachedW = -1
    private var cachedH = -1

    override fun onDraw(canvas: Canvas) {
        val g = gradient
        val l = layout
        if (g == null || l == null || text.isNullOrEmpty()) {
            if (paint.shader != null) paint.shader = null
        } else {
            val w = (width - totalPaddingLeft - totalPaddingRight).coerceAtLeast(1)
            val h = l.height.coerceAtLeast(1)
            if (cached == null || w != cachedW || h != cachedH) {
                cached = g.shader(w.toFloat(), h.toFloat()); cachedW = w; cachedH = h
            }
            paint.shader = cached
        }
        super.onDraw(canvas)
    }
}

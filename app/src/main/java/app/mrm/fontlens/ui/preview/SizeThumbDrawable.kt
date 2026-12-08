package app.mrm.fontlens.ui.preview

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import androidx.core.graphics.ColorUtils

/** Round slider thumb that shows the current font size (number only, no unit). */
class SizeThumbDrawable(private val sizePx: Int, private val accent: Int) : Drawable() {

    var text: String = ""
        set(value) { if (field != value) { field = value; invalidateSelf() } }

    /** False while the user is dragging; the number then lives only in the floating drop. */
    var showText: Boolean = true
        set(value) { if (field != value) { field = value; invalidateSelf() } }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = accent }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; isFakeBoldText = true
        color = if (ColorUtils.calculateLuminance(accent) > 0.5) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }

    override fun getIntrinsicWidth() = sizePx
    override fun getIntrinsicHeight() = sizePx

    override fun draw(canvas: Canvas) {
        val b = bounds
        val cx = b.exactCenterX(); val cy = b.exactCenterY()
        val r = minOf(b.width(), b.height()) / 2f
        canvas.drawCircle(cx, cy, r, fill)
        if (!showText) return
        ink.textSize = r * if (text.length >= 3) 0.78f else 0.95f
        canvas.drawText(text, cx, cy - (ink.descent() + ink.ascent()) / 2f, ink)
    }

    override fun setAlpha(alpha: Int) { fill.alpha = alpha; ink.alpha = alpha }
    override fun setColorFilter(cf: ColorFilter?) { fill.colorFilter = cf; ink.colorFilter = cf }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

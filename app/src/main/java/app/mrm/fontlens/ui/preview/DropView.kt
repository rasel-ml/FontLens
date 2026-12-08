package app.mrm.fontlens.ui.preview

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import app.mrm.fontlens.utils.ThemeManager
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.sin

/** A waterdrop (round head, pointed tip at the bottom) with a number in its head. */
class DropView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    var text: String = ""
        set(value) { if (field != value) { field = value; invalidate() } }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; isFakeBoldText = true }
    private val path = Path()
    private val oval = RectF()

    override fun onDraw(canvas: Canvas) {
        val accent = ThemeManager.activePalette.accent
        fill.color = accent
        ink.color = if (androidx.core.graphics.ColorUtils.calculateLuminance(accent) > 0.5) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        val w = width.toFloat(); val h = height.toFloat()
        val r = w / 2f - 1f
        val cx = w / 2f; val cy = r + 1f
        val d = h - 1f - cy                        // head centre -> tip
        val phi = Math.toDegrees(acos((r / d).toDouble().coerceIn(-1.0, 1.0))).toFloat()
        val rad = Math.toRadians(phi.toDouble())
        oval.set(cx - r, cy - r, cx + r, cy + r)
        path.reset()
        path.moveTo(cx, h - 1f)
        path.lineTo(cx + r * sin(rad).toFloat(), cy + r * cos(rad).toFloat())
        path.arcTo(oval, 90f - phi, -(360f - 2f * phi))
        path.close()
        canvas.drawPath(path, fill)
        ink.textSize = r * if (text.length >= 3) 0.78f else 0.95f
        val baseline = cy - (ink.descent() + ink.ascent()) / 2f
        canvas.drawText(text, cx, baseline, ink)
    }
}

package app.mrm.fontlens.ui.preview

import android.graphics.LinearGradient
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RectShape
import androidx.annotation.StringRes
import app.mrm.fontlens.R

enum class GradientType(@StringRes val label: Int) {
    LINEAR(R.string.grad_linear),          // top → bottom
    HORIZONTAL(R.string.grad_horizontal),  // left → right
    DIAGONAL(R.string.grad_diagonal),      // top-left → bottom-right
    RADIAL(R.string.grad_radial),
    SWEEP(R.string.grad_sweep)
}

/** Immutable colours + type. One definition is used for the backgrounds, the font fill and the previews. */
class GradientSpec(colors: IntArray, val type: GradientType) {

    val colors: IntArray = colors.copyOf()

    /** Builds the shader for a w × h box. */
    fun shader(w: Float, h: Float): Shader {
        val width = w.coerceAtLeast(1f)
        val height = h.coerceAtLeast(1f)
        return when (type) {
            GradientType.LINEAR -> LinearGradient(0f, 0f, 0f, height, colors, null, Shader.TileMode.CLAMP)
            GradientType.HORIZONTAL -> LinearGradient(0f, 0f, width, 0f, colors, null, Shader.TileMode.CLAMP)
            GradientType.DIAGONAL -> LinearGradient(0f, 0f, width, height, colors, null, Shader.TileMode.CLAMP)
            GradientType.RADIAL -> RadialGradient(width / 2f, height / 2f, maxOf(width, height) / 2f, colors, null, Shader.TileMode.CLAMP)
            // repeat the first colour at the end so the seam where the sweep closes is invisible
            GradientType.SWEEP -> SweepGradient(width / 2f, height / 2f, colors + colors.first(), null)
        }
    }

    /** A drawable that re-creates the shader whenever its bounds change (rotation, keyboard, …). */
    fun drawable(): ShapeDrawable = ShapeDrawable(RectShape()).apply {
        paint.isDither = true
        shaderFactory = object : ShapeDrawable.ShaderFactory() {
            override fun resize(width: Int, height: Int): Shader = shader(width.toFloat(), height.toFloat())
        }
    }

    override fun equals(other: Any?) =
        other is GradientSpec && other.type == type && other.colors.contentEquals(colors)

    override fun hashCode() = 31 * type.hashCode() + colors.contentHashCode()
}

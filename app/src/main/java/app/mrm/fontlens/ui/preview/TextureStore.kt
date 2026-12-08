package app.mrm.fontlens.ui.preview

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache

/** Packaged seamless 512 × 512 tiles in `assets/textures/`. Drop a file in that folder to add a texture. */
object TextureStore {

    private const val DIR = "textures"
    private val EXT = setOf("jpg", "jpeg", "png", "webp")

    private val tiles = LruCache<String, Bitmap>(4)
    private val thumbs = LruCache<String, Bitmap>(32)
    @Volatile private var names: List<String>? = null

    fun list(ctx: Context): List<String> = names ?: try {
        ctx.assets.list(DIR).orEmpty()
            .filter { it.substringAfterLast('.', "").lowercase() in EXT }
            .sorted()
    } catch (_: Exception) { emptyList() }.also { names = it }

    fun label(name: String) = name.substringBeforeLast('.').replace('_', ' ')
        .split(' ').joinToString(" ") { it.replaceFirstChar { c -> c.uppercase() } }

    fun exists(ctx: Context, name: String?) = name != null && name in list(ctx)

    private fun decode(ctx: Context, name: String, sample: Int): Bitmap? = try {
        ctx.assets.open("$DIR/$name").use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }

    /** Small preview for the picker grid (128 px). Safe to call from any thread. */
    fun thumb(ctx: Context, name: String): Bitmap? =
        thumbs.get(name) ?: decode(ctx, name, 4)?.also { thumbs.put(name, it) }

    /** A new drawable that repeats the tile over whatever area it is given, at 1 tile pixel = 1 screen pixel. */
    fun drawable(ctx: Context, name: String): BitmapDrawable? {
        val bmp = tiles.get(name) ?: decode(ctx, name, 1)?.also {
            it.density = Bitmap.DENSITY_NONE          // never rescale: keeps tiles seamless and sharp
            tiles.put(name, it)
        } ?: return null
        return BitmapDrawable(ctx.resources, bmp).apply { setTileModeXY(Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
    }
}

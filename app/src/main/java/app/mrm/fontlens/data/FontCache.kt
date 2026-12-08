package app.mrm.fontlens.data

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * Persists parsed [FontItem]s so the library appears instantly on the next launch.
 *
 * - File name is versioned. v1 (`font_cache.json`, boxed codepoint lists) is deleted on first load;
 *   the folder scan then rebuilds the library.
 * - Streams JSON in/out (no giant String) and writes through [AtomicFile] so a crash mid-write
 *   can never leave a truncated cache.
 * - Call from a background thread only.
 */
object FontCache {

    private const val FILE_NAME = "font_cache_v2.json"
    private const val OLD_FILE_NAME = "font_cache.json"
    private val gson = Gson()
    private val listType = object : TypeToken<List<CachedFont>>() {}.type

    /** Serializable FontItem (Uri as string). Defaults let Gson use the no-arg constructor. */
    data class CachedFont(
        val id: String = "",
        val displayName: String = "",
        val uriString: String = "",
        val addedAt: Long = 0L,
        val folderPath: String = "",
        val sourceFolder: String = "",
        val meta: FontMeta = FontMeta()
    )

    @Synchronized
    fun save(context: Context, fonts: List<FontItem>) {
        val file = AtomicFile(File(context.filesDir, FILE_NAME))
        val out = file.startWrite()
        try {
            val cached = fonts.map { f ->
                CachedFont(f.id, f.displayName, f.uri.toString(), f.addedAt, f.folderPath, f.sourceFolder, f.meta)
            }
            val writer = JsonWriter(OutputStreamWriter(out, Charsets.UTF_8))
            gson.toJson(cached, listType, writer)
            writer.flush()
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
        }
    }

    @Synchronized
    fun load(context: Context): List<FontItem> {
        try { context.deleteFile(OLD_FILE_NAME) } catch (_: Exception) {}
        val file = AtomicFile(File(context.filesDir, FILE_NAME))
        return try {
            file.openRead().use { stream ->
                val cached: List<CachedFont>? = gson.fromJson(JsonReader(InputStreamReader(stream, Charsets.UTF_8)), listType)
                (cached ?: emptyList()).filter { it.id.isNotEmpty() && it.uriString.isNotEmpty() }.map { c ->
                    FontItem(
                        id = c.id, displayName = c.displayName, uri = Uri.parse(c.uriString),
                        meta = c.meta, addedAt = c.addedAt, folderPath = c.folderPath,
                        sourceFolder = c.sourceFolder
                    )
                }
            }
        } catch (_: Exception) { emptyList() }
    }

    @Synchronized
    fun clear(context: Context) {
        AtomicFile(File(context.filesDir, FILE_NAME)).delete()
    }
}

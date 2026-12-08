package app.mrm.fontlens.utils

import android.content.Context
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileInputStream

/** Loads (and memoises) [FontFeatures] for a font. Null when the file cannot be read as an sfnt. */
object FontFeaturesLoader {
    private val cache = LruCache<String, FontFeatures>(16)

    fun cached(id: String): FontFeatures? = cache.get(id)

    suspend fun load(context: Context, id: String, uri: Uri): FontFeatures? {
        cache.get(id)?.let { return it }
        val result = withContext(Dispatchers.IO) {
            try {
                context.applicationContext.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    FileInputStream(pfd.fileDescriptor).use { OpenTypeFeatures.parse(ChannelSource(it.channel)) }
                }
            } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
        }
        if (result != null) cache.put(id, result)
        return result
    }
}

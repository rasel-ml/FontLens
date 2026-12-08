package app.mrm.fontlens.utils

import android.content.Context
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.FileInputStream

/** Loads (and memoises) the variation axes of a font by URI. Only fonts with an `fvar` table ever reach the file. */
object FontAxes {
    private val cache = LruCache<String, List<FontAxis>>(64)

    fun cached(id: String): List<FontAxis>? = cache.get(id)

    suspend fun load(context: Context, id: String, uri: Uri): List<FontAxis> {
        cache.get(id)?.let { return it }
        val axes = withContext(Dispatchers.IO) {
            try {
                context.applicationContext.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    FileInputStream(pfd.fileDescriptor).use { FontParser.parseAxes(ChannelSource(it.channel)) }
                } ?: emptyList()
            } catch (_: Exception) { emptyList() }
        }
        cache.put(id, axes)
        return axes
    }
}

package app.mrm.fontlens.utils

import android.content.Context
import android.graphics.Typeface
import android.net.Uri
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe, bounded Typeface cache with de-duplicated loading.
 * - LRU (not unbounded): only recently used fonts stay in memory.
 * - A load that was cancelled by the caller never poisons later loads (the work runs in our own scope).
 * - Fonts that fail to load are remembered so rows don't retry on every bind.
 */
object TypefaceLoader {

    private const val MAX_CACHED = 64

    private val cache = LruCache<String, Typeface>(MAX_CACHED)
    private val failed: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private val inFlight = ConcurrentHashMap<String, Deferred<Typeface?>>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun getTypeface(id: String): Typeface? = cache.get(id)
    fun hasFailed(id: String): Boolean = id in failed

    /** Forget a font (e.g. after its file was rewritten). */
    fun invalidate(id: String) { cache.remove(id); failed.remove(id) }

    suspend fun load(context: Context, id: String, uri: Uri): Typeface? {
        cache.get(id)?.let { return it }
        if (id in failed) return null
        val appContext = context.applicationContext ?: context
        val deferred: Deferred<Typeface?>
        synchronized(inFlight) {
            val existing = inFlight[id]
            if (existing != null) {
                deferred = existing
            } else {
                val d = scope.async { build(appContext, id, uri) }
                inFlight[id] = d
                d.invokeOnCompletion { inFlight.remove(id) }
                deferred = d
            }
        }
        return deferred.await()
    }

    private fun build(context: Context, id: String, uri: Uri): Typeface? {
        val tf = try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                Typeface.Builder(pfd.fileDescriptor).build()
            }
        } catch (_: Exception) { null }
        if (tf != null) cache.put(id, tf) else failed.add(id)
        return tf
    }
}

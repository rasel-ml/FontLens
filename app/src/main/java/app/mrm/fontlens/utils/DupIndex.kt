package app.mrm.fontlens.utils

import android.content.Context
import app.mrm.fontlens.data.FontRepository
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File
import java.security.MessageDigest

/**
 * Library-wide duplicate index, built lazily the first time the `:dup:` filter is used.
 * Stage 1 (instant): metadata matches. Stage 2 (background): content hashes for fonts whose file sizes collide.
 * Sizes/hashes are cached in `dup_cache_v1.json`, valid per font while its id and URI are unchanged.
 */
object DupIndex {

    private class Rec(val uri: String = "", val size: Long = -1, val hash: String? = null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gson = Gson()
    private val type = object : TypeToken<HashMap<String, Rec>>() {}.type
    private val _entries = MutableStateFlow<Map<String, Duplicates.Entry>>(emptyMap())
    val entries: StateFlow<Map<String, Duplicates.Entry>> = _entries
    private val _busy = MutableStateFlow(false)
    /** True while content hashes are still being computed. */
    val busy: StateFlow<Boolean> = _busy

    private var job: Job? = null
    private var signature = 0

    /** Cheap to call repeatedly; recomputes only when the library changed. */
    @Synchronized
    fun ensure(ctx: Context) {
        val fonts = FontRepository.getAll()
        val sig = fonts.fold(fonts.size) { a, f -> 31 * a + f.id.hashCode() + 7 * f.uri.toString().hashCode() }
        if (sig == signature && job != null) return
        signature = sig
        job?.cancel()
        val app = ctx.applicationContext
        job = scope.launch { run(app, fonts) }
    }

    private suspend fun run(ctx: Context, fonts: List<app.mrm.fontlens.data.FontItem>) {
        _busy.value = true
        try {
            val file = File(ctx.filesDir, "dup_cache_v1.json")
            val cache: HashMap<String, Rec> = try {
                if (file.exists()) gson.fromJson(file.readText(), type) ?: HashMap() else HashMap()
            } catch (_: Exception) { HashMap() }
            val live = HashMap<String, Rec>()
            val keys = fonts.associate { f ->
                val m = f.meta
                f.id to Duplicates.metaKey(m.family, m.subfamily, m.version, m.numGlyphs)
            }
            fun publish() {
                _entries.value = Duplicates.classify(fonts.map { f ->
                    val r = live[f.id]
                    Duplicates.Input(f.id, keys[f.id].orEmpty(), r?.size ?: -1, r?.hash)
                })
            }
            for (f in fonts) {
                val uri = f.uri.toString()
                cache[f.id]?.takeIf { it.uri == uri }?.let { live[f.id] = it }
            }
            publish()                                            // stage 1: metadata (plus any cached hashes)

            for (f in fonts) {                                   // sizes for fonts not cached yet
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                if (live[f.id] == null) live[f.id] = Rec(f.uri.toString(), FontFileRenamer.fileSize(ctx, f.uri))
            }
            val byId = fonts.associateBy { it.id }
            val candidates = Duplicates.hashCandidates(fonts.map { f ->
                val r = live[f.id]!!; Duplicates.Input(f.id, keys[f.id].orEmpty(), r.size, r.hash)
            })
            var n = 0
            for (id in candidates) {                             // stage 2: content hashes
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val f = byId[id] ?: continue
                val old = live[id]!!
                live[id] = Rec(old.uri, old.size, sha256(ctx, f.uri))
                if (++n % 10 == 0) publish()
            }
            publish()
            try { file.writeText(gson.toJson(live)) } catch (_: Exception) {}
        } finally { _busy.value = false }
    }

    private fun sha256(ctx: Context, uri: android.net.Uri): String? {
        return try {
            val md = MessageDigest.getInstance("SHA-256")
            val stream = ctx.contentResolver.openInputStream(uri) ?: return null
            stream.use { ins ->
                val buf = ByteArray(64 * 1024)
                while (true) { val r = ins.read(buf); if (r < 0) break; md.update(buf, 0, r) }
            }
            md.digest().joinToString("") { "%02x".format(it) }
        } catch (_: Exception) { null }
    }
}

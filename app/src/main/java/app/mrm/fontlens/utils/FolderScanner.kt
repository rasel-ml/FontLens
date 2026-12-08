package app.mrm.fontlens.utils

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import app.mrm.fontlens.data.FontRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Scans saved folders. Lives outside any fragment so rotation, navigation or drawer actions never lose
 * progress. Only NEW files are parsed on normal scans (cheap on every launch); files that disappeared are
 * pruned from the library; a "reload" re-parses everything in that folder.
 */
object FolderScanner {

    data class State(val active: Boolean = false, val done: Int = 0, val total: Int = 0, val folder: String = "")

    sealed class Event {
        data class Loaded(val folder: String, val added: Int, val found: Int) : Event()
        data class Unreadable(val folder: String) : Event()
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val _events = MutableSharedFlow<Event>(extraBufferCapacity = 16)
    val events: SharedFlow<Event> = _events.asSharedFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private const val PARALLEL_PARSES = 3
    private const val BATCH = 25

    private class Entry(val uri: Uri, val name: String)
    private class Listing(val entries: List<Entry>, val complete: Boolean)

    /** True when the document sits below the folder's top level (relative document id contains a '/'). */
    private fun isNested(font: Uri, tree: Uri): Boolean = try {
        val root = if (DocumentsContract.isTreeUri(tree)) DocumentsContract.getTreeDocumentId(tree) else DocumentsContract.getDocumentId(tree)
        DocumentsContract.getDocumentId(font).removePrefix(root).trimStart('/').contains('/')
    } catch (_: Exception) { true }       // can't tell → keep the font

    /** Re-parses every font with the current settings (threshold etc.): saved folders, plus fonts that were imported. */
    fun reanalyseAll(context: Context) {
        val app = context.applicationContext ?: context
        for (folder in FontRepository.getSavedFolderUris()) scanFolder(app, folder, reparseAll = true)
        val imported = FontRepository.getAll().filter { it.sourceFolder.isEmpty() }
        if (imported.isEmpty()) return
        scope.launch {
            FontRepository.ready.first { it }
            val threshold = FontRepository.settings.langCoverageThreshold
            for (f in imported) FontLoader.parseMeta(app, f.uri, threshold)?.let { FontRepository.updateFontMeta(f.id, it) }
        }
    }

    /** "/Fonts" label for a tree uri (display only). */
    fun folderLabel(uri: Uri) = "/" + (uri.lastPathSegment ?: "").substringAfter(":")

    /** Startup: add new fonts / prune removed ones for every saved folder, silently. */
    fun scanAll(context: Context) {
        val app = context.applicationContext ?: context
        scope.launch {
            FontRepository.ready.first { it }
            for (folder in FontRepository.getSavedFolderUris()) scan(app, folder, reparseAll = false, silent = true)
        }
    }

    /** User action (new folder / drawer reload). Emits an [Event] when done. */
    fun scanFolder(context: Context, uri: Uri, reparseAll: Boolean = false) {
        val app = context.applicationContext ?: context
        scope.launch {
            FontRepository.ready.first { it }
            scan(app, uri, reparseAll, silent = false)
        }
    }

    private suspend fun scan(context: Context, folder: Uri, reparseAll: Boolean, silent: Boolean) = mutex.withLock {
        val key = folder.toString()
        val label = folderLabel(folder)
        try {
            if (reparseAll) FontRepository.clearHidden()
            val listing = withContext(Dispatchers.IO) { collect(context, folder, FontRepository.settings.folderRecursive) }
            if (listing == null) {
                if (!silent) _events.tryEmit(Event.Unreadable(label))
                return@withLock
            }
            val found = listing.entries.size
            if (listing.complete) {
                // With "scan subfolders" off the listing only holds the top level, so fonts living in sub-folders must not be
                // mistaken for deleted files (this wiped the library after a restore that switched the option off).
                val recursive = FontRepository.settings.folderRecursive
                FontRepository.pruneFolder(key, listing.entries.mapTo(HashSet()) { it.uri.toString() }) { font ->
                    !recursive && isNested(font.uri, folder)
                }
            }

            val known = FontRepository.getAll().mapTo(HashSet()) { it.uri.toString() }
            val toParse = listing.entries.filter {
                val u = it.uri.toString()
                !FontRepository.isHidden(u) && (reparseAll || u !in known)
            }
            if (toParse.isEmpty()) {
                if (!silent) _events.tryEmit(Event.Loaded(label, 0, found))
                return@withLock
            }

            val threshold = FontRepository.settings.langCoverageThreshold
            var added = 0
            var done = 0
            _state.value = State(true, 0, toParse.size, label)
            try {
                coroutineScope {
                    val sem = Semaphore(PARALLEL_PARSES)
                    val jobs = toParse.map { e ->
                        async(Dispatchers.IO) {
                            sem.withPermit { FontLoader.load(context, e.uri, e.name, label, key, threshold) }
                        }
                    }
                    val batch = ArrayList<app.mrm.fontlens.data.FontItem>()
                    fun flush() {
                        if (batch.isEmpty()) return
                        if (reparseAll) { FontRepository.upsertFonts(batch); added += batch.size }
                        else added += FontRepository.addFonts(batch)
                        batch.clear()
                    }
                    for (j in jobs) {
                        j.await()?.let { batch.add(it) }
                        done++
                        _state.value = State(true, done, toParse.size, label)
                        if (batch.size >= BATCH) flush()
                    }
                    flush()
                }
            } finally {
                _state.value = State()
            }
            if (!silent) _events.tryEmit(Event.Loaded(label, added, found))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            _state.value = State()
            if (!silent) _events.tryEmit(Event.Unreadable(label))
        }
    }

    /** Walks the tree. Returns null if the root can't be read; [Listing.complete] false if any sub-folder failed. */
    private fun collect(context: Context, tree: Uri, recursive: Boolean): Listing? {
        val resolver = context.contentResolver
        val rootId = try {
            if (DocumentsContract.isTreeUri(tree)) DocumentsContract.getTreeDocumentId(tree)
            else DocumentsContract.getDocumentId(tree)
        } catch (_: Exception) { return null }

        val out = ArrayList<Entry>()
        var complete = true
        val stack = ArrayDeque<String>()
        stack.addLast(rootId)
        var first = true
        while (stack.isNotEmpty()) {
            val dirId = stack.removeLast()
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirId)
            try {
                val cursor = resolver.query(
                    children,
                    arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                        DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                        DocumentsContract.Document.COLUMN_MIME_TYPE),
                    null, null, null
                )
                if (cursor == null) { if (first) return null else { complete = false; continue } }
                cursor.use { c ->
                    while (c.moveToNext()) {
                        val id = c.getString(0) ?: continue
                        val name = c.getString(1) ?: continue
                        val mime = c.getString(2)
                        if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                            if (recursive) stack.addLast(id)
                        } else if (FontLoader.isFontFileName(name)) {
                            out.add(Entry(DocumentsContract.buildDocumentUriUsingTree(tree, id), name))
                        }
                    }
                }
            } catch (_: Exception) {
                if (first) return null
                complete = false
            }
            first = false
        }
        return Listing(out, complete)
    }
}

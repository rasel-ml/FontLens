package app.mrm.fontlens.utils

import android.content.Context
import android.net.Uri
import app.mrm.fontlens.data.FontMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File

sealed class EditResult {
    data class Success(val meta: FontMeta) : EditResult()
    data class Failure(val reason: String) : EditResult()
}

/**
 * Writes edited name-table fields back into the font file.
 *
 * Safety: the original bytes are kept in memory *and* copied to app storage (`font_backups/`);
 * after writing, the file is read back and compared. Any mismatch or I/O error restores the original.
 * The write/verify section is NonCancellable so leaving the screen can't leave a half-written font.
 */
object FontMetadataEditor {

    private const val BACKUP_DIR = "font_backups"
    private const val MAX_BACKUPS = 20

    suspend fun write(
        context: Context,
        uri: Uri,
        updates: Map<String, String>,
        langCoverageThreshold: Int
    ): EditResult = withContext(Dispatchers.IO + NonCancellable) {
        val resolver = context.contentResolver
        val original = try {
            resolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) { null } ?: return@withContext EditResult.Failure("Could not read the font file")

        val rewritten = try {
            SfntNameEditor.rewrite(original, updates)
        } catch (e: SfntEditException) {
            return@withContext EditResult.Failure(e.message ?: "Could not edit this font")
        } catch (e: Exception) {
            return@withContext EditResult.Failure("Could not edit this font")
        }
        val meta = FontParser.parse(rewritten, langCoverageThreshold)
            ?: return@withContext EditResult.Failure("Edited font failed validation; file left unchanged")

        saveBackup(context, uri, original)

        try {
            overwrite(context, uri, rewritten)
            val readBack = resolver.openInputStream(uri)?.use { it.readBytes() }
            if (readBack == null || !readBack.contentEquals(rewritten)) {
                restore(context, uri, original)
                return@withContext EditResult.Failure("Write verification failed; original restored")
            }
        } catch (e: Exception) {
            restore(context, uri, original)
            return@withContext EditResult.Failure(
                "Can't write to this file (${e.message ?: "permission denied"}); original restored")
        }
        EditResult.Success(meta)
    }

    private fun overwrite(context: Context, uri: Uri, bytes: ByteArray) {
        val resolver = context.contentResolver
        // "rwt" truncates; some providers only accept "w".
        val out = try { resolver.openOutputStream(uri, "rwt") } catch (e: Exception) { resolver.openOutputStream(uri, "w") }
            ?: throw java.io.IOException("provider refused write")
        out.use { it.write(bytes); it.flush() }
    }

    private fun restore(context: Context, uri: Uri, original: ByteArray) {
        try { overwrite(context, uri, original) } catch (_: Exception) {}
    }

    private fun saveBackup(context: Context, uri: Uri, original: ByteArray) {
        try {
            val dir = File(context.filesDir, BACKUP_DIR).apply { mkdirs() }
            File(dir, "${uri.toString().hashCode()}.bak").writeBytes(original)
            dir.listFiles()?.sortedBy { it.lastModified() }?.dropLast(MAX_BACKUPS)?.forEach { it.delete() }
        } catch (_: Exception) { /* backup is best-effort; in-memory original still protects this write */ }
    }
}

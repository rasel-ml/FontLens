package app.mrm.fontlens.utils

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File

/** Reads and changes the real file name behind a font URI. */
object FontFileRenamer {

    sealed class Result {
        data class Success(val newUri: Uri, val newFileName: String) : Result()
        data class Failure(val reason: String) : Result()
    }

    /** Full original file name including extension, or null when unknown. */
    fun fileName(ctx: Context, uri: Uri): String? = try {
        when (uri.scheme) {
            "file" -> uri.path?.let { File(it).name }
            "content" -> ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) it.getString(0) else null
            }
            else -> null
        }?.takeIf { it.isNotBlank() }
    } catch (_: Exception) { null }

    /** File size in bytes, or -1 when unknown. */
    fun fileSize(ctx: Context, uri: Uri): Long = try {
        when (uri.scheme) {
            "file" -> uri.path?.let { File(it).length() } ?: -1L
            "content" -> ctx.contentResolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else -1L
            } ?: -1L
            else -> -1L
        }
    } catch (_: Exception) { -1L }

    /**
     * Best-effort readable location. External-storage document ids ("primary:Fonts/a.ttf") become real paths;
     * other providers fall back to the stored folder label plus the file name, then to the decoded URI.
     */
    fun displayPath(ctx: Context, uri: Uri, folderLabel: String): String {
        if (uri.scheme == "file") return uri.path.orEmpty()
        try {
            if (uri.authority == "com.android.externalstorage.documents") {
                val id = DocumentsContract.getDocumentId(uri)
                val vol = id.substringBefore(':'); val rel = id.substringAfter(':', "")
                val root = if (vol.equals("primary", true)) "/storage/emulated/0" else "/storage/$vol"
                return if (rel.isEmpty()) root else "$root/$rel"
            }
        } catch (_: Exception) {}
        val name = fileName(ctx, uri)
        if (folderLabel.isNotBlank() && name != null) return folderLabel.trimEnd('/') + "/" + name
        return Uri.decode(uri.toString())
    }

    /**
     * Stable, query-free identity of the font FILE for backups: the real path for file URIs and external-storage
     * documents ("/storage/emulated/0/Fonts/a.ttf"), otherwise folder label + file name. Unlike the font id it does
     * not depend on how the URI happens to be spelled.
     */
    fun stablePath(font: app.mrm.fontlens.data.FontItem): String {
        val uri = font.uri
        if (uri.scheme == "file") return uri.path.orEmpty()
        if (uri.authority == "com.android.externalstorage.documents") {
            val id = uri.lastPathSegment.orEmpty()                    // decoded document id, e.g. "primary:Fonts/a.ttf"
            if (id.contains(':')) {
                val vol = id.substringBefore(':'); val rel = id.substringAfter(':')
                val root = if (vol.equals("primary", true)) "/storage/emulated/0" else "/storage/$vol"
                return if (rel.isEmpty()) root else "$root/$rel"
            }
        }
        return font.folderPath.trimEnd('/') + "/" + font.displayName
    }

    /** Renames the file itself; the extension of [currentFileName] is always preserved. Blocking: call off the main thread. */
    fun rename(ctx: Context, uri: Uri, currentFileName: String, newBase: String): Result {
        val base = FileNames.sanitizeBase(newBase) ?: return Result.Failure("invalid file name")
        val ext = FileNames.split(currentFileName).second
        val target = base + ext
        if (target == currentFileName) return Result.Success(uri, currentFileName)
        return try {
            when (uri.scheme) {
                "file" -> {
                    val src = File(uri.path ?: return Result.Failure("no path"))
                    val dst = File(src.parentFile, target)
                    if (dst.exists()) return Result.Failure("a file named \"$target\" already exists")
                    if (!src.renameTo(dst)) return Result.Failure("rename refused by the file system")
                    Result.Success(Uri.fromFile(dst), target)
                }
                "content" -> {
                    val flags = ctx.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)
                        ?.use { if (it.moveToFirst()) it.getInt(0) else 0 } ?: 0
                    if (flags and DocumentsContract.Document.FLAG_SUPPORTS_RENAME == 0)
                        return Result.Failure("this location doesn't allow renaming")
                    val renamed = DocumentsContract.renameDocument(ctx.contentResolver, uri, target)
                        ?: return Result.Failure("rename refused by the file provider")
                    Result.Success(renamed, fileName(ctx, renamed) ?: target)
                }
                else -> Result.Failure("unsupported location")
            }
        } catch (e: Exception) { Result.Failure(e.message ?: e.javaClass.simpleName) }
    }
}

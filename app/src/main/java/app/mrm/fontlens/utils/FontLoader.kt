package app.mrm.fontlens.utils

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import app.mrm.fontlens.data.FontItem
import java.io.FileInputStream

/** Reads and parses single font files from content/file URIs. */
object FontLoader {

    /** Formats Android can both parse and render. (WOFF/WOFF2 are intentionally NOT supported.) */
    val FONT_EXTENSIONS = setOf("ttf", "otf", "ttc")

    fun isFontFileName(name: String): Boolean =
        name.substringAfterLast('.', "").lowercase() in FONT_EXTENSIONS

    fun getFileName(context: Context, uri: Uri): String {
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0)?.let { return it }
            }
        } catch (_: Exception) {}
        return uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':') ?: "Unknown"
    }

    /** Parses only the needed tables through a seekable channel; falls back to reading the stream. */
    fun parseMeta(context: Context, uri: Uri, threshold: Int) = try {
        var result: app.mrm.fontlens.data.FontMeta? = null
        var seekable = false
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                FileInputStream(pfd.fileDescriptor).use { fis ->
                    val channel = fis.channel
                    if (channel.size() > 0) {
                        seekable = true
                        result = FontParser.parse(ChannelSource(channel), threshold)
                    }
                }
            }
        } catch (_: Exception) { seekable = false }
        if (!seekable) {
            result = context.contentResolver.openInputStream(uri)?.use { FontParser.parse(it.readBytes(), threshold) }
        }
        result
    } catch (_: Exception) { null }

    /** Stable id: file name + uri hash (kept identical to earlier versions so favorites survive upgrades). */
    fun makeId(name: String, uri: Uri) = "${name}_${uri.hashCode()}"

    /** @return null when the file is not a parsable TTF/OTF/TTC. */
    fun load(
        context: Context, uri: Uri, fileName: String, folderLabel: String, sourceFolder: String, threshold: Int
    ): FontItem? {
        val meta = parseMeta(context, uri, threshold) ?: return null
        return FontItem(
            id = makeId(fileName, uri),
            displayName = meta.family.ifEmpty { fileName.substringBeforeLast('.') },
            uri = uri, meta = meta, folderPath = folderLabel, sourceFolder = sourceFolder
        )
    }
}

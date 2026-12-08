package app.mrm.fontlens.utils

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import java.io.File

/** Whether this app really holds write access to a font's URI (not merely whether the file can be read). */
object UriAccess {

    fun canWrite(ctx: Context, uri: Uri): Boolean = try {
        when (uri.scheme) {
            "file" -> uri.path?.let { val f = File(it); f.exists() && f.canWrite() } ?: false
            "content" -> hasPersistedWrite(ctx, uri) || hasGrantedWrite(ctx, uri)
            else -> false
        }
    } catch (_: Exception) { false }

    /** Permission taken with takePersistableUriPermission (document-picker fonts, library folders). */
    private fun hasPersistedWrite(ctx: Context, uri: Uri) =
        ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isWritePermission }

    /** Grant that came with the VIEW intent (FLAG_GRANT_WRITE_URI_PERMISSION) or an own-provider URI. */
    private fun hasGrantedWrite(ctx: Context, uri: Uri) =
        ctx.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
}

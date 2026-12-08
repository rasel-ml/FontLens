package app.mrm.fontlens.utils

import android.app.Activity
import android.app.RecoverableSecurityException
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Deletes font files and reports exactly which ones were really deleted.
 *
 * IMPORTANT: construct as a property of the Fragment (`private val deleter = StorageDeleteHelper(this) { ... }`)
 * so the result launcher is registered once, before the fragment is STARTED.
 *
 * [onResult] receives the URIs that are gone and the number requested. Callers must only update the
 * library for the returned URIs (never before) so a cancelled/failed delete leaves state untouched.
 */
class StorageDeleteHelper(
    private val fragment: Fragment,
    private val onResult: (deleted: List<Uri>, requested: Int) -> Unit
) {
    private var pendingRequested = 0
    private var pendingDone: List<Uri> = emptyList()
    private var pendingAskedFor: List<Uri> = emptyList()

    private val launcher: ActivityResultLauncher<IntentSenderRequest> =
        fragment.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
            val confirmed = if (result.resultCode == Activity.RESULT_OK) pendingAskedFor else emptyList()
            val all = pendingDone + confirmed
            val requested = pendingRequested
            pendingDone = emptyList(); pendingAskedFor = emptyList(); pendingRequested = 0
            onResult(all, requested)
        }

    fun delete(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val ctx = fragment.requireContext().applicationContext
        fragment.lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) { deleteDirect(ctx, uris) }
            if (outcome.needsConfirmation.isEmpty()) {
                onResult(outcome.deleted, uris.size)
                return@launch
            }
            pendingDone = outcome.deleted
            pendingAskedFor = outcome.needsConfirmation
            pendingRequested = uris.size
            try {
                launcher.launch(IntentSenderRequest.Builder(outcome.intentSender!!).build())
            } catch (_: Exception) {
                pendingAskedFor = emptyList()
                val done = pendingDone; pendingDone = emptyList(); pendingRequested = 0
                onResult(done, uris.size)
            }
        }
    }

    private class Outcome(
        val deleted: List<Uri>,
        val needsConfirmation: List<Uri>,
        val intentSender: android.content.IntentSender?
    )

    private fun deleteDirect(ctx: Context, uris: List<Uri>): Outcome {
        val resolver = ctx.contentResolver
        val deleted = ArrayList<Uri>()
        val media = ArrayList<Uri>()
        var recoverable: android.content.IntentSender? = null
        val recoverableUris = ArrayList<Uri>()

        for (uri in uris) {
            try {
                when {
                    uri.scheme == "file" -> if (File(uri.path ?: "").delete()) deleted.add(uri)
                    DocumentsContract.isDocumentUri(ctx, uri) ->
                        if (DocumentsContract.deleteDocument(resolver, uri)) deleted.add(uri)
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> media.add(uri)
                    else -> if (resolver.delete(uri, null, null) > 0) deleted.add(uri)
                }
            } catch (e: Exception) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException && recoverable == null) {
                    recoverable = e.userAction.actionIntent.intentSender
                    recoverableUris.add(uri)
                }
            }
        }
        if (media.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return try {
                Outcome(deleted, media, MediaStore.createDeleteRequest(resolver, media).intentSender)
            } catch (_: Exception) { Outcome(deleted, emptyList(), null) }
        }
        if (recoverable != null) return Outcome(deleted, recoverableUris, recoverable)
        return Outcome(deleted, emptyList(), null)
    }
}

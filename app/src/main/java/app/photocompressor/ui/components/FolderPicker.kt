package app.photocompressor.ui.components

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.documentfile.provider.DocumentFile
import app.photocompressor.R
import app.photocompressor.model.SaveDestination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TAG = "FolderPicker"

/**
 * Returns a launcher for choosing a destination folder with the system folder picker (OpenDocumentTree).
 * The chosen tree gets a persisted read+write grant so later and background jobs can write to it.
 * [onError] is called when the picker is unavailable or the grant could not be persisted.
 */
@Composable
internal fun rememberFolderPicker(
    onPicked: (SaveDestination.Folder) -> Unit,
    onError: () -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val currentOnPicked by rememberUpdatedState(onPicked)
    val currentOnError by rememberUpdatedState(onError)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult // User backed out: keep the current choice.
        scope.launch {
            val folder = withContext(Dispatchers.IO) { persistFolder(context.applicationContext, uri) }
            if (folder != null) currentOnPicked(folder) else currentOnError()
        }
    }
    return remember(launcher) {
        {
            try {
                launcher.launch(null)
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "No folder picker available", e)
                currentOnError()
            }
        }
    }
}

/** Takes a persistable read+write grant and resolves a display name. Null when the grant can't be kept. */
private fun persistFolder(context: Context, uri: Uri): SaveDestination.Folder? {
    try {
        context.contentResolver.takePersistableUriPermission(
            uri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
    } catch (e: SecurityException) {
        Log.w(TAG, "Could not persist access to $uri", e)
        return null
    }
    return SaveDestination.Folder(treeUri = uri.toString(), displayName = folderDisplayName(context, uri))
}

internal fun folderDisplayName(context: Context, treeUri: Uri): String {
    val fromProvider = try {
        DocumentFile.fromTreeUri(context, treeUri)?.name
    } catch (e: Exception) {
        Log.w(TAG, "Could not read folder name", e)
        null
    }
    if (!fromProvider.isNullOrBlank()) return fromProvider
    // Fall back to the document id, e.g. "primary:Pictures/Small" -> "Small".
    val docId = try {
        DocumentsContract.getTreeDocumentId(treeUri)
    } catch (_: IllegalArgumentException) {
        null
    }
    val tail = docId?.substringAfter(':', docId)?.trimEnd('/')?.substringAfterLast('/')
    return if (tail.isNullOrBlank()) context.getString(R.string.shell_folder_root_name) else tail
}

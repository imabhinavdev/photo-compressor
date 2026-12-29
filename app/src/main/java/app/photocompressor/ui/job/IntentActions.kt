package app.photocompressor.ui.job

import app.photocompressor.mediaRes
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import app.photocompressor.R

/**
 * Explicit, user-initiated hand-offs to other apps (open / share / show folder). Every launch is guarded:
 * each function returns false when no app can handle the intent (or the launch is refused) so the caller can
 * show a Snackbar instead of crashing.
 */
object IntentActions {

    /** Opens an image (or a video, given its MIME type) in the user's viewer with a temporary read grant. */
    fun openImage(context: Context, uri: Uri, mimeType: String?): Boolean {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType ?: "image/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return launch(context, intent)
    }

    /** Opens the system share sheet for one image. */
    fun shareImage(context: Context, uri: Uri, mimeType: String?): Boolean {
        val type = mimeType ?: "image/*"
        val send = Intent(Intent.ACTION_SEND).apply {
            this.type = type
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newUri(context.contentResolver, "image", uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, context.getString(mediaRes(R.string.flows_share_chooser_title, type.startsWith("video/"))))
        return launch(context, chooser)
    }

    /**
     * Opens a folder chosen through the Storage Access Framework in a file manager. Many devices have no
     * activity for directory documents, in which case this returns false.
     */
    fun openTreeFolder(context: Context, treeUri: Uri): Boolean {
        val directoryUri = try {
            DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri))
        } catch (_: IllegalArgumentException) {
            return false
        }
        val withType = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(directoryUri, DocumentsContract.Document.MIME_TYPE_DIR)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        if (launch(context, withType)) return true
        val plain = Intent(Intent.ACTION_VIEW, directoryUri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return launch(context, plain)
    }

    private fun launch(context: Context, intent: Intent): Boolean = try {
        if (context !is android.app.Activity) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        context.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }
}

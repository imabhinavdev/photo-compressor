package app.photocompressor.storage

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import app.photocompressor.engine.EncodedOutput
import app.photocompressor.engine.codec.FileNaming
import app.photocompressor.model.ItemReason
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Creates new documents inside a Storage Access Framework tree. Used for custom-folder copies and for
 * format-changed replacements saved next to the original. Callers must already be on a background dispatcher.
 */
internal class SafDocumentWriter(private val context: Context) {
    private val resolver: ContentResolver get() = context.contentResolver

    /** Document URI of the tree's root directory. */
    fun rootDocumentUri(tree: Uri): Uri =
        DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))

    /** Display name of a document, or null if it can't be queried. */
    fun displayNameOf(documentUri: Uri): String? = try {
        resolver.queryOne(documentUri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)) {
            it.stringOrNull(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        }
    } catch (e: Exception) {
        null
    }

    /** True if [documentUri] is a directory whose provider allows creating children in it. */
    fun canCreateIn(documentUri: Uri): Boolean = try {
        resolver.queryOne(
            documentUri,
            arrayOf(DocumentsContract.Document.COLUMN_MIME_TYPE, DocumentsContract.Document.COLUMN_FLAGS),
        ) { c ->
            val isDir = c.stringOrNull(DocumentsContract.Document.COLUMN_MIME_TYPE) == DocumentsContract.Document.MIME_TYPE_DIR
            val flags = c.intOrZero(DocumentsContract.Document.COLUMN_FLAGS)
            isDir && (flags and DocumentsContract.Document.FLAG_DIR_SUPPORTS_CREATE) != 0
        } ?: false
    } catch (e: Exception) {
        false
    }

    /** Case-insensitive keys of every child name of [parentDocumentId] in [tree]. */
    private fun childNameKeys(tree: Uri, parentDocumentId: String): Set<String> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentDocumentId)
        val keys = HashSet<String>()
        resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { c ->
            val col = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            while (col >= 0 && c.moveToNext()) {
                c.getString(col)?.let { keys += StorageRules.nameKey(it) }
            }
        }
        return keys
    }

    /**
     * Publishes [output] as a new document named (a unique variant of) [desiredName] in the directory
     * [parentDocumentId] of [tree]. Never overwrites: collisions are resolved against a child-name query, and
     * the provider's own renaming is respected by reading the final name back. On any failure or cancellation
     * the created document is deleted.
     */
    suspend fun saveNew(
        tree: Uri,
        parentDocumentId: String,
        desiredName: String,
        output: EncodedOutput,
        location: String,
    ): SaveResult {
        if (!outputIsIntact(output.file, output.sizeBytes)) {
            return SaveResult.Failed(ItemReason.UNKNOWN, StorageMessages.OUTPUT_MISSING)
        }
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(tree, parentDocumentId)
        var created: Uri? = null
        try {
            var chosenName = desiredName
            created = StorageLocks.naming.withLock {
                val existing = childNameKeys(tree, parentDocumentId)
                chosenName = FileNaming.uniqueName(desiredName) { StorageRules.nameKey(it) in existing }
                DocumentsContract.createDocument(resolver, parentUri, output.format.mimeType, chosenName)
            } ?: return SaveResult.Failed(ItemReason.DESTINATION_UNAVAILABLE, StorageMessages.FOLDER_UNAVAILABLE)

            currentCoroutineContext().ensureActive()
            resolver.writeFile(created, "w", output.file)
            currentCoroutineContext().ensureActive()

            val (finalName, reportedSize) = resolver.queryOne(
                created,
                arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_SIZE),
            ) { c ->
                c.stringOrNull(DocumentsContract.Document.COLUMN_DISPLAY_NAME) to
                    c.longOrNull(DocumentsContract.Document.COLUMN_SIZE)
            } ?: (null to null)

            val size = if (reportedSize == output.sizeBytes) reportedSize else resolver.measureSize(created)
            if (size != output.sizeBytes) {
                deleteQuietly(created)
                created = null
                return SaveResult.Failed(ItemReason.UNKNOWN, StorageMessages.SIZE_MISMATCH)
            }
            return SaveResult.Saved(SavedOutput(created, finalName ?: chosenName, location, size))
        } catch (t: Throwable) {
            created?.let { uri -> withContext(NonCancellable) { deleteQuietly(uri) } }
            if (t is CancellationException) throw t
            if (t is Error) throw t
            return t.toSaveFailure(StorageMessages.FOLDER_UNAVAILABLE)
        }
    }

    private fun deleteQuietly(document: Uri) {
        try {
            DocumentsContract.deleteDocument(resolver, document)
        } catch (_: Exception) {
            // Best effort: the provider may already have dropped the partial document.
        }
    }
}

package app.photocompressor.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import app.photocompressor.model.SelectedSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/**
 * Lists eligible images in a persisted SAF tree with raw DocumentsContract child queries (one query per
 * directory, minimal projection), traversing subfolders iteratively so deep trees can't overflow the stack.
 * Results are delivered in pages of [StorageRules.ENUMERATION_BATCH_SIZE].
 */
class SafFolderEnumerator(private val context: Context) : FolderEnumerator {

    override suspend fun enumerate(
        folder: SelectedSource.Folder,
        onBatch: suspend (List<FolderEntry>) -> Unit,
    ): Int = withContext(Dispatchers.IO) {
        val tree = try {
            Uri.parse(folder.treeUri)
        } catch (e: Exception) {
            throw SecurityException("Invalid folder URI")
        }
        val rootId = try {
            DocumentsContract.getTreeDocumentId(tree)
        } catch (e: IllegalArgumentException) {
            throw SecurityException("Not a folder tree URI: $tree")
        }

        val resolver = context.contentResolver
        val pending = ArrayDeque<String>().apply { addLast(rootId) }
        val visited = HashSet<String>()
        val batch = ArrayList<FolderEntry>(StorageRules.ENUMERATION_BATCH_SIZE)
        var total = 0

        while (pending.isNotEmpty()) {
            currentCoroutineContext().ensureActive()
            val dirId = pending.removeLast()
            if (!visited.add(dirId)) continue // guards against providers exposing cycles
            val isRoot = dirId == rootId
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, dirId)
            val cursor = try {
                resolver.query(childrenUri, PROJECTION, null, null, null)
            } catch (e: SecurityException) {
                if (isRoot) throw e else null
            } catch (e: Exception) {
                if (isRoot) throw SecurityException("Folder can't be read: ${e.message}", e) else null
            }
            if (cursor == null) {
                if (isRoot) throw SecurityException("Folder can't be read")
                continue // an unreadable subfolder doesn't stop the rest of the scan
            }
            cursor.use { c ->
                val idCol = c.getColumnIndex(Document.COLUMN_DOCUMENT_ID)
                val nameCol = c.getColumnIndex(Document.COLUMN_DISPLAY_NAME)
                val mimeCol = c.getColumnIndex(Document.COLUMN_MIME_TYPE)
                val sizeCol = c.getColumnIndex(Document.COLUMN_SIZE)
                if (idCol < 0) return@use
                while (c.moveToNext()) {
                    val id = c.getString(idCol) ?: continue
                    val name = if (nameCol >= 0) c.getString(nameCol) else null
                    val mime = if (mimeCol >= 0) c.getString(mimeCol) else null
                    if (mime == Document.MIME_TYPE_DIR) {
                        if (folder.includeSubfolders && !StorageRules.isHidden(name)) pending.addLast(id)
                        continue
                    }
                    if (!StorageRules.isEligibleImage(name, mime)) continue
                    val size = if (sizeCol >= 0 && !c.isNull(sizeCol)) c.getLong(sizeCol).takeIf { it >= 0 } else null
                    batch += FolderEntry(
                        uri = DocumentsContract.buildDocumentUriUsingTree(tree, id),
                        displayName = name ?: StorageRules.fallbackDisplayName(id),
                        sizeBytes = size,
                        mimeType = mime,
                    )
                    if (batch.size >= StorageRules.ENUMERATION_BATCH_SIZE) {
                        total += flush(batch, onBatch)
                    }
                }
            }
        }
        total += flush(batch, onBatch)
        total
    }

    private suspend fun flush(batch: MutableList<FolderEntry>, onBatch: suspend (List<FolderEntry>) -> Unit): Int {
        if (batch.isEmpty()) return 0
        currentCoroutineContext().ensureActive()
        val page = batch.toList()
        batch.clear()
        onBatch(page)
        return page.size
    }

    private companion object {
        val PROJECTION = arrayOf(
            Document.COLUMN_DOCUMENT_ID,
            Document.COLUMN_DISPLAY_NAME,
            Document.COLUMN_MIME_TYPE,
            Document.COLUMN_SIZE,
        )
    }
}

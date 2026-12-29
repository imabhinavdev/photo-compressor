package app.photocompressor.storage

import app.photocompressor.model.VideoFormat
import android.media.MediaMetadataRetriever
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.DocumentsContract
import app.photocompressor.engine.EncodedOutput
import app.photocompressor.engine.SourceImage
import app.photocompressor.engine.codec.FileNaming
import app.photocompressor.model.MediaContainer
import app.photocompressor.model.ItemReason
import app.photocompressor.model.SaveDestination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

/**
 * Replaces originals only where the platform offers a safe, consented write path: SAF documents with
 * FLAG_SUPPORTS_WRITE and a write grant. Photo Picker and plain MediaStore URIs are never modified.
 * In-place writes are protected by an app-private backup, a durable journal, read-back verification and
 * automatic restore.
 */
class SafOriginalReplacer(
    private val context: Context,
    private val saver: OutputSaver,
    private val space: StorageSpace,
) : OriginalReplacer {
    private val resolver: ContentResolver get() = context.contentResolver
    private val backups = ReplaceBackupStore(context)
    private val documents = SafDocumentWriter(context)

    @Volatile
    private var recoveryDone = false

    /** Finer-grained classification than [ReplaceSupport], used to pick the right NotReplaced reason. */
    private enum class Writability { WRITABLE, PICKER, PROVIDER_READ_ONLY, NO_PERMISSION }

    override suspend fun replaceSupport(uri: Uri): ReplaceSupport = withContext(Dispatchers.IO) {
        when (classify(uri)) {
            Writability.WRITABLE -> ReplaceSupport.DOCUMENT_WRITABLE
            Writability.PICKER -> ReplaceSupport.PICKER_READ_ONLY
            Writability.PROVIDER_READ_ONLY, Writability.NO_PERMISSION -> ReplaceSupport.UNSUPPORTED
        }
    }

    override suspend fun replace(
        source: SourceImage,
        originalFormatMime: String,
        output: EncodedOutput,
        parentTreeUri: Uri?,
        fallbackDestination: SaveDestination,
        allowLarger: Boolean,
    ): ReplaceResult {
        val result = replaceImpl(source, originalFormatMime, output, parentTreeUri, fallbackDestination, allowLarger)
        return if (result is ReplaceResult.NotReplaced) {
            result.copy(message = StorageMessages.worded(result.message, output.format is VideoFormat))
        } else {
            result
        }
    }

    private suspend fun replaceImpl(
        source: SourceImage,
        originalFormatMime: String,
        output: EncodedOutput,
        parentTreeUri: Uri?,
        fallbackDestination: SaveDestination,
        allowLarger: Boolean,
    ): ReplaceResult = withContext(Dispatchers.IO) {
        StorageLocks.replace.withLock {
            recoverOnce()
            if (!outputIsIntact(output.file, output.sizeBytes) || !outputDecodes(output)) {
                return@withLock ReplaceResult.NotReplaced(ItemReason.CORRUPT, StorageMessages.REPLACE_INVALID_OUTPUT)
            }
            val originalFormat = MediaContainer.fromMimeType(originalFormatMime)
            if (originalFormat != output.format) {
                replaceWithNewFormat(source, output, parentTreeUri, fallbackDestination, allowLarger)
            } else {
                replaceInPlace(source, output, allowLarger)
            }
        }
    }

    override suspend fun recoverInterrupted() = withContext(Dispatchers.IO) {
        StorageLocks.replace.withLock { recoverOnce() }
    }

    override suspend fun deleteOriginals(uris: List<Uri>): List<Uri> = withContext(Dispatchers.IO) {
        uris.filter { uri ->
            if (StorageRules.isPickerUri(uri.authority, uri.pathSegments)) return@filter false
            try {
                DocumentsContract.isDocumentUri(context, uri) && DocumentsContract.deleteDocument(resolver, uri)
            } catch (e: Exception) {
                // Revoked grant, provider refusal or already gone: report as not deleted and keep going.
                false
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Same format: in-place replacement
    // ---------------------------------------------------------------------------------------------------------

    private suspend fun replaceInPlace(source: SourceImage, output: EncodedOutput, allowLarger: Boolean): ReplaceResult {
        val uri = source.uri
        when (classify(uri)) {
            Writability.PICKER -> return notReplaced(ItemReason.REPLACE_NOT_SUPPORTED, StorageMessages.PICKER_READ_ONLY)
            Writability.PROVIDER_READ_ONLY -> return notReplaced(ItemReason.REPLACE_NOT_SUPPORTED, StorageMessages.REPLACE_UNSUPPORTED)
            Writability.NO_PERMISSION -> return notReplaced(ItemReason.REPLACE_PERMISSION_DENIED, StorageMessages.REPLACE_DENIED)
            Writability.WRITABLE -> Unit
        }

        val originalSize = try {
            resolver.measureSize(uri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return notReplaced(ItemReason.ACCESS_DENIED, StorageMessages.REPLACE_SOURCE_UNREADABLE)
        }
        if (!allowLarger && output.sizeBytes >= originalSize) {
            return notReplaced(ItemReason.NOT_SMALLER, StorageMessages.REPLACE_NOT_SMALLER)
        }
        if (!StorageRules.canStageBackup(originalSize, space.availableInternalBytes())) {
            return notReplaced(ItemReason.INSUFFICIENT_STORAGE, StorageMessages.REPLACE_NO_SPACE)
        }

        // 1) Stage a verified backup of the original (cancellable; nothing has been touched yet).
        val (backup, original) = try {
            backups.stageBackup(resolver, uri)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return if (e.isOutOfSpace()) {
                notReplaced(ItemReason.INSUFFICIENT_STORAGE, StorageMessages.REPLACE_NO_SPACE)
            } else {
                notReplaced(ItemReason.ACCESS_DENIED, StorageMessages.REPLACE_SOURCE_UNREADABLE)
            }
        }
        if (original.bytes != originalSize) {
            backups.discard(backup)
            return notReplaced(ItemReason.ACCESS_DENIED, StorageMessages.REPLACE_SOURCE_UNREADABLE)
        }

        val entry = try {
            val newContent = output.file.hashed()
            if (newContent.bytes != output.sizeBytes) {
                backups.discard(backup)
                return notReplaced(ItemReason.CORRUPT, StorageMessages.REPLACE_INVALID_OUTPUT)
            }
            backups.writeJournal(uri, backup, original, newContent.bytes, newContent.sha256)
        } catch (t: Throwable) {
            backups.discard(backup)
            if (t is CancellationException || t is Error) throw t
            return if (t.isOutOfSpace()) {
                notReplaced(ItemReason.INSUFFICIENT_STORAGE, StorageMessages.REPLACE_NO_SPACE)
            } else {
                notReplaced(ItemReason.UNKNOWN, StorageMessages.REPLACE_FAILED_RESTORED)
            }
        }

        // 2) From here on the original may change: finish (or undo) without honouring cancellation.
        return withContext(NonCancellable) { writeVerifyOrRestore(source, entry, output, originalSize) }
    }

    private suspend fun writeVerifyOrRestore(
        source: SourceImage,
        entry: ReplaceBackupStore.Entry,
        output: EncodedOutput,
        originalSize: Long,
    ): ReplaceResult {
        val uri = entry.uri
        val opened = runCatching { resolver.openFileDescriptor(uri, "wt") }
        val pfd = opened.getOrNull()
        if (pfd == null) {
            // Nothing was written: the provider refuses a truncating write. Never fall back to "w" (it could leave
            // stale trailing bytes) — keep the original.
            backups.discard(entry.backup)
            return if (opened.exceptionOrNull() is SecurityException) {
                notReplaced(ItemReason.REPLACE_PERMISSION_DENIED, StorageMessages.REPLACE_DENIED)
            } else {
                notReplaced(ItemReason.REPLACE_NOT_SUPPORTED, StorageMessages.REPLACE_UNSUPPORTED)
            }
        }

        var failure: Throwable? = null
        val verified = try {
            writeFile(pfd, output.file, checkCancel = false)
            val readBack = resolver.hashUri(uri, checkCancel = false)
            readBack.bytes == entry.newSize && readBack.sha256.contentEquals(entry.newSha)
        } catch (t: Throwable) {
            failure = t
            false
        }
        if (verified) {
            backups.discard(entry.backup)
            return ReplaceResult.Replaced(uri, output.sizeBytes, originalSize - output.sizeBytes)
        }

        if (backups.restore(resolver, uri, entry.backup, entry.original)) {
            backups.discard(entry.backup)
            val reason = if (failure?.isOutOfSpace() == true) ItemReason.INSUFFICIENT_STORAGE else ItemReason.REPLACE_NOT_SUPPORTED
            return notReplaced(reason, StorageMessages.REPLACE_FAILED_RESTORED)
        }

        // In-place restore failed: rescue the original bytes as a new album file so nothing is lost.
        val format = output.format // same-format path: the backup has the output's format
        val rescue = albumSaver().publishToAlbum(
            entry.backup,
            format.mimeType,
            entry.original.bytes,
            FileNaming.withExtension(source.displayName, format.extension),
        )
        return when (rescue) {
            is SaveResult.Saved -> {
                backups.discard(entry.backup)
                notReplaced(
                    ItemReason.REPLACE_NOT_SUPPORTED,
                    StorageMessages.replaceFailedRecoveryCopy(rescue.output.location, rescue.output.displayName, format is VideoFormat),
                )
            }
            // Keep backup + journal: the next replacement run retries the in-place restore.
            is SaveResult.Failed -> notReplaced(ItemReason.REPLACE_NOT_SUPPORTED, StorageMessages.REPLACE_FAILED_BACKUP_KEPT)
        }
    }

    private fun albumSaver(): MediaStoreOutputSaver = saver as? MediaStoreOutputSaver ?: MediaStoreOutputSaver(context)

    private suspend fun recoverOnce() {
        if (recoveryDone) return
        recoveryDone = true
        try {
            withContext(NonCancellable) { backups.recoverInterrupted(resolver) }
        } catch (e: Exception) {
            // Recovery is best effort; entries stay on disk and are retried by the next process.
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Format changed: save a new file, never write into the old one
    // ---------------------------------------------------------------------------------------------------------

    private suspend fun replaceWithNewFormat(
        source: SourceImage,
        output: EncodedOutput,
        parentTreeUri: Uri?,
        fallbackDestination: SaveDestination,
        allowLarger: Boolean,
    ): ReplaceResult {
        // The original can only be removed later (after explicit confirmation) if the provider allows deleting
        // it; otherwise this is not a replacement at all, so keep the original and let the user save a copy.
        when (classify(source.uri, DocumentsContract.Document.FLAG_SUPPORTS_DELETE)) {
            Writability.PICKER -> return notReplaced(ItemReason.REPLACE_NOT_SUPPORTED, StorageMessages.PICKER_READ_ONLY)
            Writability.PROVIDER_READ_ONLY -> return notReplaced(ItemReason.REPLACE_NOT_SUPPORTED, StorageMessages.REPLACE_UNSUPPORTED)
            Writability.NO_PERMISSION -> return notReplaced(ItemReason.REPLACE_PERMISSION_DENIED, StorageMessages.REPLACE_DENIED)
            Writability.WRITABLE -> Unit
        }
        if (!allowLarger) {
            val originalSize = try {
                resolver.measureSize(source.uri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                source.sizeBytes
            }
            if (originalSize != null && originalSize >= 0 && output.sizeBytes >= originalSize) {
                return notReplaced(ItemReason.NOT_SMALLER, StorageMessages.REPLACE_NOT_SMALLER)
            }
        }

        if (parentTreeUri != null) {
            val parentId = parentDocumentId(parentTreeUri, source.uri)
            if (parentId != null) {
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(parentTreeUri, parentId)
                if (documents.canCreateIn(parentUri)) {
                    val name = FileNaming.withExtension(source.displayName, output.format.extension)
                    val location = documents.displayNameOf(parentUri).orEmpty()
                    val saved = documents.saveNew(parentTreeUri, parentId, name, output, location)
                    if (saved is SaveResult.Saved) return ReplaceResult.SavedNewFormat(saved.output)
                }
            }
        }
        return when (val saved = saver.saveCopy(output, source, fallbackDestination)) {
            is SaveResult.Saved -> ReplaceResult.SavedNewFormat(saved.output)
            is SaveResult.Failed -> ReplaceResult.NotReplaced(saved.reason, saved.message)
        }
    }

    /**
     * Directory holding [document] inside [tree]: DocumentsContract.findDocumentPath when the provider supports
     * it, then the ExternalStorageProvider "volume:path" convention, then the tree root (the caller only passes
     * a tree for items discovered by scanning that tree).
     */
    private fun parentDocumentId(tree: Uri, document: Uri): String? {
        val treeId = try {
            DocumentsContract.getTreeDocumentId(tree)
        } catch (e: Exception) {
            return null
        }
        val documentId = try {
            DocumentsContract.getDocumentId(document)
        } catch (e: Exception) {
            null
        }
        if (documentId != null && document.authority == tree.authority) {
            try {
                val inTree = DocumentsContract.buildDocumentUriUsingTree(tree, documentId)
                val path = DocumentsContract.findDocumentPath(resolver, inTree)?.path
                if (path != null && path.size >= 2) return path[path.size - 2]
            } catch (e: Exception) {
                // Unsupported by this provider or not a descendant of the tree.
            }
            if (tree.authority == StorageRules.EXTERNAL_STORAGE_AUTHORITY) {
                StorageRules.parentDocumentIdByPath(documentId, treeId)?.let { return it }
            }
        }
        return treeId
    }

    // ---------------------------------------------------------------------------------------------------------
    // Checks
    // ---------------------------------------------------------------------------------------------------------

    /**
     * Classifies [uri] for modification. [requiredFlag] is FLAG_SUPPORTS_WRITE for in-place replacement and
     * FLAG_SUPPORTS_DELETE when the original will later be removed after a format change.
     */
    private fun classify(uri: Uri, requiredFlag: Int = DocumentsContract.Document.FLAG_SUPPORTS_WRITE): Writability {
        if (StorageRules.isPickerUri(uri.authority, uri.pathSegments)) return Writability.PICKER
        val isDocument = try {
            DocumentsContract.isDocumentUri(context, uri)
        } catch (e: Exception) {
            false
        }
        if (!isDocument) return Writability.PROVIDER_READ_ONLY
        val flags = try {
            resolver.queryOne(uri, arrayOf(DocumentsContract.Document.COLUMN_FLAGS)) {
                it.intOrZero(DocumentsContract.Document.COLUMN_FLAGS)
            }
        } catch (e: SecurityException) {
            return Writability.NO_PERMISSION
        } catch (e: Exception) {
            null
        } ?: return Writability.PROVIDER_READ_ONLY
        if (flags and requiredFlag == 0) return Writability.PROVIDER_READ_ONLY
        val grant = context.checkCallingOrSelfUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        return if (grant == PackageManager.PERMISSION_GRANTED) Writability.WRITABLE else Writability.NO_PERMISSION
    }

    /** Cheap decode check of the staged output (bounds only), matching the engine's visual dimensions. */
    private fun outputDecodes(output: EncodedOutput): Boolean {
        val (w, h) = (if (output.format is VideoFormat) videoBoundsOf(output.file) else boundsOf(output.file)) ?: return false
        return (w == output.width && h == output.height) || (w == output.height && h == output.width)
    }

    private fun videoBoundsOf(file: File): Pair<Int, Int>? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.path)
            val w = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
            val h = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
            if (w != null && h != null && w > 0 && h > 0) w to h else null
        } catch (_: Exception) {
            null
        } finally {
            retriever.release()
        }
    }

    private fun boundsOf(file: File): Pair<Int, Int>? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        try {
            BitmapFactory.decodeFile(file.path, opts)
        } catch (e: Exception) {
            // Fall through to ImageDecoder.
        }
        if (opts.outWidth > 0 && opts.outHeight > 0) return opts.outWidth to opts.outHeight
        // HEIF on some devices is only readable through ImageDecoder: read the header and abort the decode.
        var size: Pair<Int, Int>? = null
        try {
            ImageDecoder.decodeDrawable(ImageDecoder.createSource(file)) { _, info, _ ->
                size = info.size.width to info.size.height
                throw HeaderOnly()
            }
        } catch (_: HeaderOnly) {
        } catch (_: FileNotFoundException) {
        } catch (_: Exception) {
        }
        return size?.takeIf { it.first > 0 && it.second > 0 }
    }

    private class HeaderOnly : RuntimeException() {
        override fun fillInStackTrace(): Throwable = this
    }

    private fun notReplaced(reason: ItemReason, message: String) = ReplaceResult.NotReplaced(reason, message)
}

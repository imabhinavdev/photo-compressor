package app.photocompressor.storage

import app.photocompressor.model.VideoFormat
import android.media.MediaMetadataRetriever
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.UriPermission
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.exifinterface.media.ExifInterface
import app.photocompressor.engine.EncodedOutput
import app.photocompressor.engine.SourceImage
import app.photocompressor.engine.codec.FileNaming
import app.photocompressor.model.ItemReason
import app.photocompressor.model.SaveDestination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Publishes engine outputs as new files: to the shared "Pictures/Compressed Photos" (or, for videos, "Movies/Compressed Videos") album through MediaStore,
 * or into a user-chosen SAF folder. Never overwrites anything; removes partial entries on failure/cancellation.
 */
class MediaStoreOutputSaver(private val context: Context) : OutputSaver {
    private val resolver: ContentResolver get() = context.contentResolver
    private val documents = SafDocumentWriter(context)

    /** Photos and videos live in separate MediaStore collections and albums. */
    private enum class Album(val path: String, val label: String) {
        PHOTOS(StorageRules.ALBUM_RELATIVE_PATH, StorageRules.ALBUM_LOCATION_LABEL),
        VIDEOS(StorageRules.VIDEO_ALBUM_RELATIVE_PATH, StorageRules.VIDEO_ALBUM_LOCATION_LABEL);

        val collection: Uri
            get() = when (this) {
                PHOTOS -> MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                VIDEOS -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            }

        companion object {
            fun of(mimeType: String): Album = if (mimeType.startsWith("video/")) VIDEOS else PHOTOS
        }
    }

    override suspend fun saveCopy(output: EncodedOutput, source: SourceImage, destination: SaveDestination): SaveResult {
        val result = saveCopyImpl(output, source, destination)
        return if (result is SaveResult.Failed) {
            result.copy(message = StorageMessages.worded(result.message, output.format is VideoFormat))
        } else {
            result
        }
    }

    private suspend fun saveCopyImpl(output: EncodedOutput, source: SourceImage, destination: SaveDestination): SaveResult =
        withContext(Dispatchers.IO) {
            if (!outputIsIntact(output.file, output.sizeBytes)) {
                return@withContext SaveResult.Failed(ItemReason.UNKNOWN, StorageMessages.OUTPUT_MISSING)
            }
            val desired = FileNaming.compressedName(source.displayName, output.format.extension)
            when (destination) {
                SaveDestination.Album -> publishToAlbum(output.file, output.format.mimeType, output.sizeBytes, desired)
                is SaveDestination.Folder -> saveToFolder(output, desired, destination)
            }
        }

    override suspend fun isDestinationAvailable(destination: SaveDestination): Boolean = withContext(Dispatchers.IO) {
        when (destination) {
            SaveDestination.Album -> Environment.getExternalStorageState() == Environment.MEDIA_MOUNTED
            is SaveDestination.Folder -> {
                val tree = runCatching { Uri.parse(destination.treeUri) }.getOrNull() ?: return@withContext false
                hasPersistedWrite(tree) && runCatching { documents.canCreateIn(documents.rootDocumentUri(tree)) }
                    .getOrDefault(false)
            }
        }
    }

    override suspend fun cleanupOrphans() = withContext(Dispatchers.IO) {
        Album.entries.forEach(::cleanupOrphans)
    }

    private fun cleanupOrphans(album: Album) {
        val ids = try {
            queryOwnPendingIds(album)
        } catch (e: Exception) {
            // MediaStore unavailable or query rejected: nothing we can safely clean now.
            emptyList()
        }
        for (id in ids) {
            val uri = ContentUris.withAppendedId(album.collection, id)
            if (uri in StorageLocks.inFlightAlbumRows) continue
            try {
                resolver.delete(uri, null, null)
            } catch (_: Exception) {
                // Row vanished or is no longer ours; the system expires stale pending rows anyway.
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------
    // Album
    // ---------------------------------------------------------------------------------------------------------

    /**
     * Publishes [file] (exactly [sizeBytes] long) as a new album entry named a unique variant of [desiredName].
     * Also used by [SafOriginalReplacer] to rescue an original's backup.
     */
    internal suspend fun publishToAlbum(file: File, mimeType: String, sizeBytes: Long, desiredName: String): SaveResult =
        withContext(Dispatchers.IO) { saveToAlbum(file, mimeType, sizeBytes, desiredName) }

    private suspend fun saveToAlbum(file: File, mimeType: String, sizeBytes: Long, desiredName: String): SaveResult {
        if (!outputIsIntact(file, sizeBytes)) {
            return SaveResult.Failed(ItemReason.UNKNOWN, StorageMessages.OUTPUT_MISSING)
        }
        if (Environment.getExternalStorageState() != Environment.MEDIA_MOUNTED) {
            return SaveResult.Failed(ItemReason.DESTINATION_UNAVAILABLE, StorageMessages.ALBUM_UNAVAILABLE)
        }
        val album = Album.of(mimeType)
        var row: Uri? = null
        try {
            var chosenName = desiredName
            row = StorageLocks.naming.withLock {
                val taken = existingAlbumNameKeys(album, StorageRules.baseName(desiredName))
                chosenName = FileNaming.uniqueName(desiredName) { StorageRules.nameKey(it) in taken }
                resolver.insert(album.collection, pendingValues(album, chosenName, mimeType, file))?.also { StorageLocks.inFlightAlbumRows += it }
            } ?: return SaveResult.Failed(ItemReason.DESTINATION_UNAVAILABLE, StorageMessages.ALBUM_UNAVAILABLE)

            currentCoroutineContext().ensureActive()
            resolver.writeFile(row, "w", file)
            currentCoroutineContext().ensureActive()

            val publish = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            if (resolver.update(row, publish, null, null) <= 0) {
                throw IllegalStateException("MediaStore refused to publish $row")
            }

            val (finalName, reportedSize) = resolver.queryOne(
                row,
                arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE),
            ) { c ->
                c.stringOrNull(MediaStore.MediaColumns.DISPLAY_NAME) to c.longOrNull(MediaStore.MediaColumns.SIZE)
            } ?: (null to null)

            // The SIZE column can lag behind the scan; only trust a mismatch after measuring the actual file.
            val size = if (reportedSize == sizeBytes) reportedSize else resolver.measureSize(row)
            if (size != sizeBytes) {
                withContext(NonCancellable) { deleteQuietly(row) }
                row = null
                return SaveResult.Failed(ItemReason.UNKNOWN, StorageMessages.SIZE_MISMATCH)
            }
            val published = row
            row = null
            StorageLocks.inFlightAlbumRows -= published
            return SaveResult.Saved(
                SavedOutput(published, finalName ?: chosenName, album.label, size),
            )
        } catch (t: Throwable) {
            row?.let { uri -> withContext(NonCancellable) { deleteQuietly(uri) } }
            if (t is CancellationException || t is Error) throw t
            return t.toSaveFailure(StorageMessages.ALBUM_UNAVAILABLE)
        }
    }

    private fun deleteQuietly(row: Uri) {
        try {
            resolver.delete(row, null, null)
        } catch (_: Exception) {
            // Best effort; a leftover pending row is removed by cleanupOrphans() or expires automatically.
        } finally {
            StorageLocks.inFlightAlbumRows -= row
        }
    }

    private fun pendingValues(album: Album, name: String, mimeType: String, file: File): ContentValues {
        val nowMillis = System.currentTimeMillis()
        return ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
            put(MediaStore.MediaColumns.RELATIVE_PATH, album.path)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
            put(MediaStore.MediaColumns.DATE_ADDED, nowMillis / 1000)
            put(MediaStore.MediaColumns.DATE_MODIFIED, nowMillis / 1000)
            // Keep the photo in its place on the gallery timeline: use the capture time when metadata was kept.
            val taken = if (album == Album.VIDEOS) videoCaptureTimeMillis(file) else captureTimeMillis(file)
            taken?.let { put(MediaStore.MediaColumns.DATE_TAKEN, it) }
            // WIDTH/HEIGHT/ORIENTATION are filled in by the media scanner from the file itself.
        }
    }

    private fun videoCaptureTimeMillis(file: File): Long? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.path)
            StorageRules.parseVideoDate(retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE))
        } catch (_: Exception) {
            null
        } finally {
            retriever.release()
        }
    }

    private fun captureTimeMillis(file: File): Long? = try {
        val exif = ExifInterface(file)
        StorageRules.parseExifDateTime(
            exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL),
            exif.getAttribute(ExifInterface.TAG_OFFSET_TIME_ORIGINAL),
            exif.getAttribute(ExifInterface.TAG_SUBSEC_TIME_ORIGINAL),
        )
    } catch (_: Exception) {
        null
    }

    /**
     * Lower-cased names of album entries starting with [baseName], including pending (and trashed) rows that
     * still occupy their file names. Without media permissions only our own entries are visible; MediaStore
     * itself renames on collision with other apps' files, which we read back.
     */
    private fun existingAlbumNameKeys(album: Album, baseName: String): Set<String> {
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND " +
            "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? ESCAPE '${StorageRules.LIKE_ESCAPE}'"
        val args = arrayOf(album.path, StorageRules.likePrefixPattern(baseName))
        val projection = arrayOf(MediaStore.MediaColumns.DISPLAY_NAME)
        val keys = HashSet<String>()
        queryAlbum(album, projection, selection, args, matchPendingOnly = false)?.use { c ->
            val col = c.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
            while (col >= 0 && c.moveToNext()) c.getString(col)?.let { keys += StorageRules.nameKey(it) }
        }
        return keys
    }

    private fun queryOwnPendingIds(album: Album): List<Long> {
        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND " +
            "${MediaStore.MediaColumns.IS_PENDING} = 1 AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ?"
        val args = arrayOf(album.path, context.packageName)
        val ids = ArrayList<Long>()
        queryAlbum(album, arrayOf(MediaStore.MediaColumns._ID), selection, args, matchPendingOnly = true)?.use { c ->
            val col = c.getColumnIndex(MediaStore.MediaColumns._ID)
            while (col >= 0 && c.moveToNext()) ids += c.getLong(col)
        }
        return ids
    }

    /** Album query that sees pending rows on every supported API level. */
    @Suppress("DEPRECATION")
    private fun queryAlbum(
        album: Album,
        projection: Array<String>,
        selection: String,
        args: Array<String>,
        matchPendingOnly: Boolean,
    ): Cursor? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        val queryArgs = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
            putInt(
                MediaStore.QUERY_ARG_MATCH_PENDING,
                if (matchPendingOnly) MediaStore.MATCH_ONLY else MediaStore.MATCH_INCLUDE,
            )
            if (!matchPendingOnly) putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE)
        }
        resolver.query(album.collection, projection, queryArgs, null)
    } else {
        // API 29: setIncludePending exposes our own pending rows (the only ones we may see anyway).
        resolver.query(MediaStore.setIncludePending(album.collection), projection, selection, args, null)
    }

    // ---------------------------------------------------------------------------------------------------------
    // Custom SAF folder
    // ---------------------------------------------------------------------------------------------------------

    private suspend fun saveToFolder(output: EncodedOutput, desiredName: String, destination: SaveDestination.Folder): SaveResult {
        val tree = try {
            Uri.parse(destination.treeUri).also { DocumentsContract.getTreeDocumentId(it) }
        } catch (e: Exception) {
            return SaveResult.Failed(ItemReason.DESTINATION_UNAVAILABLE, StorageMessages.FOLDER_UNAVAILABLE)
        }
        val root = documents.rootDocumentUri(tree)
        if (!documents.canCreateIn(root)) {
            return SaveResult.Failed(ItemReason.DESTINATION_UNAVAILABLE, StorageMessages.FOLDER_UNAVAILABLE)
        }
        val location = documents.displayNameOf(root) ?: destination.displayName
        return documents.saveNew(tree, DocumentsContract.getTreeDocumentId(tree), desiredName, output, location)
    }

    private fun hasPersistedWrite(tree: Uri): Boolean =
        resolver.persistedUriPermissions.any { p: UriPermission -> p.uri == tree && p.isWritePermission }
}

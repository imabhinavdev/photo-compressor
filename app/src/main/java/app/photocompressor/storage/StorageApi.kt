package app.photocompressor.storage

import android.net.Uri
import app.photocompressor.engine.EncodedOutput
import app.photocompressor.engine.SourceImage
import app.photocompressor.model.ItemReason
import app.photocompressor.model.SaveDestination
import app.photocompressor.model.SelectedSource

/*
 * CONTRACT FILE: public API of file access / saving. Do not change names or signatures.
 * Implementations never touch an original unless OriginalReplacer is explicitly invoked.
 */

/** A file that was published to shared storage or a user folder. */
data class SavedOutput(
    val uri: Uri,
    val displayName: String,
    /** Human-readable location, e.g. "Pictures/Compressed Photos" or "Downloads/Edited". */
    val location: String,
    /** Size measured from the published file (must equal the engine's verified size). */
    val sizeBytes: Long,
)

sealed interface SaveResult {
    data class Saved(val output: SavedOutput) : SaveResult
    data class Failed(val reason: ItemReason, val message: String) : SaveResult
}

interface OutputSaver {
    /**
     * Publishes [output] (a verified file in the private work dir) as a NEW file in [destination], named
     * FileNaming.compressedName(source.displayName, output.format.extension) made unique so nothing existing is
     * overwritten. Album: MediaStore insert with RELATIVE_PATH=Pictures/Compressed Photos and IS_PENDING
     * staging; Folder: SAF DocumentFile/DocumentsContract createDocument in the persisted tree. Removes the
     * partially written destination entry on any failure or cancellation. MIME/extension from output.format.
     */
    suspend fun saveCopy(output: EncodedOutput, source: SourceImage, destination: SaveDestination): SaveResult

    /** True if the destination is currently writable (e.g. persisted tree permission still held). */
    suspend fun isDestinationAvailable(destination: SaveDestination): Boolean

    /**
     * Deletes this app's own still-IS_PENDING MediaStore entries in the album (left behind if the process died
     * mid-write). Called by the job worker before (re)starting a job. Never touches non-pending or foreign files.
     */
    suspend fun cleanupOrphans()
}

/** Whether a source URI can be replaced in place. */
enum class ReplaceSupport {
    /** SAF document (single document or inside a granted tree) that advertises FLAG_SUPPORTS_WRITE. */
    DOCUMENT_WRITABLE,

    /** Photo Picker URIs are read-only. */
    PICKER_READ_ONLY,

    /** Any other case (no write grant, provider without write support, unknown). */
    UNSUPPORTED,
}

sealed interface ReplaceResult {
    /** Original bytes replaced in place by the verified output (same format). [freedBytes] = old - new. */
    data class Replaced(val uri: Uri, val newSizeBytes: Long, val freedBytes: Long) : ReplaceResult

    /**
     * Output format differs: a new format-correct file was saved (next to the original when the parent folder
     * is writable, else in the fallback destination). The original is untouched and awaits explicit deletion.
     */
    data class SavedNewFormat(val saved: SavedOutput) : ReplaceResult

    /** Original kept unchanged. */
    data class NotReplaced(val reason: ItemReason, val message: String) : ReplaceResult
}

interface OriginalReplacer {
    suspend fun replaceSupport(uri: Uri): ReplaceSupport

    /**
     * Safely replaces [source] with [output]:
     * 1) requires output.sizeBytes < original size (else NotReplaced(NOT_SMALLER)) unless [allowLarger];
     * 2) verifies the output decodes; 3) stages a backup copy of the original bytes in app-private storage
     * (checking free space first); 4) writes the new bytes via openOutputStream(uri, "wt"); 5) reads back and
     * verifies length + hash; 6) on any failure restores the backup and returns NotReplaced; 7) deletes the backup.
     * If [output].format differs from the original's format, never writes into the old file: saves a new file
     * (parent tree if [parentTreeUri] writable, else [fallbackDestination]) and returns SavedNewFormat.
     */
    suspend fun replace(
        source: SourceImage,
        originalFormatMime: String,
        output: EncodedOutput,
        parentTreeUri: Uri?,
        fallbackDestination: SaveDestination,
        allowLarger: Boolean,
    ): ReplaceResult

    /**
     * Restores originals whose replacement was cut short because the app was killed. Must run before such an
     * original is read again. Does its work once per process; best effort.
     */
    suspend fun recoverInterrupted()

    /**
     * Deletes originals the user explicitly confirmed (converted-format case). Returns the URIs actually deleted.
     * Uses DocumentsContract.deleteDocument for SAF document URIs; never touches anything else.
     */
    suspend fun deleteOriginals(uris: List<Uri>): List<Uri>
}

/** One eligible image discovered inside a folder. */
data class FolderEntry(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long?,
    val mimeType: String?,
)

interface FolderEnumerator {
    /**
     * Streams eligible images (MIME in ImageFormat.INPUT_MIME_TYPES, or a generic image MIME with a supported extension) from a
     * persisted SAF tree using DocumentsContract child queries (not DocumentFile.listFiles per entry).
     * Recurses when [includeSubfolders]. Emits in pages via [onBatch] so huge folders are never held in memory.
     * Returns total count, or throws SecurityException if the tree is no longer accessible.
     */
    suspend fun enumerate(
        folder: SelectedSource.Folder,
        onBatch: suspend (List<FolderEntry>) -> Unit,
    ): Int
}

/** Queries providers for name/size/MIME of picked URIs, and manages persisted URI grants. */
interface SourceResolver {
    /** Resolves display name, size and MIME for a picked URI; never throws (falls back to URI segment). */
    suspend fun describe(uri: Uri): SelectedSource.Image

    /** Attempts takePersistableUriPermission (read, plus write when [write]); returns false if not persistable. */
    fun persistAccess(uri: Uri, write: Boolean): Boolean

    /** Releases a persisted grant if held. */
    fun releaseAccess(uri: Uri)

    /** True if the URI can currently be opened for reading. */
    suspend fun canRead(uri: Uri): Boolean
}

interface StorageSpace {
    /** Usable bytes on the volume backing the app's private files (where staging happens). */
    fun availableInternalBytes(): Long

    /** Usable bytes on primary shared storage (where the album lives). */
    fun availableSharedBytes(): Long

    /** True if there is room to process an image of [originalBytes]: needs ~2x original + 32 MiB margin. */
    fun hasRoomFor(originalBytes: Long): Boolean
}

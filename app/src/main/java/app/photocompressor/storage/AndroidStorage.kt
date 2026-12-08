package app.photocompressor.storage

import android.content.Context
import android.net.Uri
import app.photocompressor.engine.EncodedOutput
import app.photocompressor.engine.SourceImage
import app.photocompressor.model.SaveDestination
import app.photocompressor.model.SelectedSource

/* Production implementations. CONTRACT: keep class names and constructors; fill in bodies. */

class MediaStoreOutputSaver(private val context: Context) : OutputSaver {
    override suspend fun saveCopy(output: EncodedOutput, source: SourceImage, destination: SaveDestination): SaveResult = TODO()
    override suspend fun isDestinationAvailable(destination: SaveDestination): Boolean = TODO()
    override suspend fun cleanupOrphans(): Unit = TODO()
}

class SafOriginalReplacer(
    private val context: Context,
    private val saver: OutputSaver,
    private val space: StorageSpace,
) : OriginalReplacer {
    override suspend fun replaceSupport(uri: Uri): ReplaceSupport = TODO()
    override suspend fun replace(
        source: SourceImage,
        originalFormatMime: String,
        output: EncodedOutput,
        parentTreeUri: Uri?,
        fallbackDestination: SaveDestination,
        allowLarger: Boolean,
    ): ReplaceResult = TODO()
    override suspend fun deleteOriginals(uris: List<Uri>): List<Uri> = TODO()
}

class SafFolderEnumerator(private val context: Context) : FolderEnumerator {
    override suspend fun enumerate(folder: SelectedSource.Folder, onBatch: suspend (List<FolderEntry>) -> Unit): Int = TODO()
}

class ContentSourceResolver(private val context: Context) : SourceResolver {
    override suspend fun describe(uri: Uri): SelectedSource.Image = TODO()
    override fun persistAccess(uri: Uri, write: Boolean): Boolean = TODO()
    override fun releaseAccess(uri: Uri): Unit = TODO()
    override suspend fun canRead(uri: Uri): Boolean = TODO()
}

class AndroidStorageSpace(private val context: Context) : StorageSpace {
    override fun availableInternalBytes(): Long = TODO()
    override fun availableSharedBytes(): Long = TODO()
    override fun hasRoomFor(originalBytes: Long): Boolean = TODO()
}

package app.photocompressor.ui.batch

import android.net.Uri
import app.photocompressor.model.SelectedSource
import app.photocompressor.ui.gallery.galleryIdOf
import app.photocompressor.ui.job.isPhotoPickerUri

/** One row of the batch selection. [key] (the URI string) is unique and used for de-duplication and list keys. */
sealed interface BatchEntry {
    val key: String

    data class Photo(
        val uri: Uri,
        val name: String,
        val sizeBytes: Long?,
        val mimeType: String?,
        /** False until the provider was queried for name/size. */
        val resolved: Boolean,
    ) : BatchEntry {
        override val key: String get() = uri.toString()
        /** Chosen with the system photo picker or the in-app gallery: read-only, so it can't be replaced. */
        val isFromPhotoPicker: Boolean get() = isPhotoPickerUri(uri) || galleryIdOf(uri) != null
    }

    data class Folder(
        val treeUri: Uri,
        val name: String,
        val includeSubfolders: Boolean,
    ) : BatchEntry {
        override val key: String get() = treeUri.toString()
    }
}

/** Aggregates shown in the list header. */
data class BatchTotals(
    val photoCount: Int = 0,
    val folderCount: Int = 0,
    val knownBytes: Long = 0L,
    val unknownSizeCount: Int = 0,
    val pickerPhotoCount: Int = 0,
) {
    val isEmpty: Boolean get() = photoCount == 0 && folderCount == 0

    companion object {
        fun of(entries: Collection<BatchEntry>): BatchTotals {
            var photos = 0
            var folders = 0
            var bytes = 0L
            var unknown = 0
            var picker = 0
            for (entry in entries) {
                when (entry) {
                    is BatchEntry.Photo -> {
                        photos++
                        val size = entry.sizeBytes
                        if (size != null && size >= 0) bytes += size else unknown++
                        if (entry.isFromPhotoPicker) picker++
                    }
                    is BatchEntry.Folder -> folders++
                }
            }
            return BatchTotals(photos, folders, bytes, unknown, picker)
        }
    }
}

internal fun BatchEntry.toSelectedSource(): SelectedSource = when (this) {
    is BatchEntry.Photo -> SelectedSource.Image(uri.toString(), name, sizeBytes, mimeType)
    is BatchEntry.Folder -> SelectedSource.Folder(treeUri.toString(), name, includeSubfolders)
}

internal fun SelectedSource.toEntry(): BatchEntry = when (this) {
    is SelectedSource.Image -> BatchEntry.Photo(Uri.parse(uri), displayName, sizeBytes, mimeType, resolved = sizeBytes != null)
    is SelectedSource.Folder -> BatchEntry.Folder(Uri.parse(treeUri), displayName, includeSubfolders)
}

/** Placeholder name used until the provider reports the real display name. */
internal fun Uri.fallbackName(): String = lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() } ?: toString()

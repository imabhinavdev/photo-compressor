package app.photocompressor.storage

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import app.photocompressor.model.SelectedSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Describes picked content URIs and manages their persisted grants. */
class ContentSourceResolver(private val context: Context) : SourceResolver {
    private val resolver: ContentResolver get() = context.contentResolver

    override suspend fun describe(uri: Uri): SelectedSource.Image = withContext(Dispatchers.IO) {
        var name: String? = null
        var size: Long? = null
        try {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    name = c.stringOrNull(OpenableColumns.DISPLAY_NAME)?.takeIf { it.isNotBlank() }
                    size = c.longOrNull(OpenableColumns.SIZE)?.takeIf { it >= 0 }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Provider without OpenableColumns support or revoked access: fall back below.
        }
        val displayName = name ?: StorageRules.fallbackDisplayName(safeLastSegment(uri))
        val mime = try {
            resolver.getType(uri)
        } catch (e: Exception) {
            null
        } ?: guessMime(displayName)
        SelectedSource.Image(uri = uri.toString(), displayName = displayName, sizeBytes = size, mimeType = mime)
    }

    /**
     * Persists read (and write when [write]) access. If a read+write grant can't be persisted, a read-only grant
     * is still attempted so background reading keeps working, but false is returned.
     */
    override fun persistAccess(uri: Uri, write: Boolean): Boolean {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        val flags = if (write) read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION else read
        return try {
            resolver.takePersistableUriPermission(uri, flags)
            true
        } catch (e: SecurityException) {
            if (write) {
                try {
                    resolver.takePersistableUriPermission(uri, read)
                } catch (_: SecurityException) {
                }
            }
            false
        } catch (e: Exception) {
            false
        }
    }

    override fun releaseAccess(uri: Uri) {
        try {
            val held = resolver.persistedUriPermissions.firstOrNull { it.uri == uri } ?: return
            var flags = 0
            if (held.isReadPermission) flags = flags or Intent.FLAG_GRANT_READ_URI_PERMISSION
            if (held.isWritePermission) flags = flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            if (flags != 0) resolver.releasePersistableUriPermission(uri, flags)
        } catch (e: Exception) {
            // Already released or never persistable: nothing to do.
        }
    }

    override suspend fun canRead(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        try {
            resolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
    }

    private fun safeLastSegment(uri: Uri): String? = try {
        uri.lastPathSegment
    } catch (e: Exception) {
        null
    }

    private fun guessMime(displayName: String): String? {
        val ext = StorageRules.extensionOf(displayName) ?: return null
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext)
    }
}

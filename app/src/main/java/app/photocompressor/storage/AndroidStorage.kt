package app.photocompressor.storage

import android.content.ContentResolver
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.OsConstants
import app.photocompressor.model.ItemReason
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import java.io.File
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SyncFailedException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/*
 * Shared plumbing for the storage implementations (MediaStoreOutputSaver, SafOriginalReplacer,
 * SafFolderEnumerator, ContentSourceResolver, AndroidStorageSpace each live in their own file).
 */

/** Process-wide coordination between saver/replacer instances. */
internal object StorageLocks {
    /** Serialises "pick a unique name + create the entry" so two concurrent saves never choose the same name. */
    val naming: Mutex = Mutex()

    /** Serialises in-place replacements and the recovery of interrupted ones. */
    val replace: Mutex = Mutex()

    /** Album rows currently being written by this process; cleanupOrphans() must not delete them. */
    val inFlightAlbumRows: MutableSet<Uri> = ConcurrentHashMap.newKeySet()
}

private const val COPY_BUFFER_BYTES = 256 * 1024
private const val CANCEL_CHECK_INTERVAL_BYTES = 4L * 1024 * 1024

/** Result of streaming a source while hashing it. */
internal class HashedCopy(val bytes: Long, val sha256: ByteArray)

/**
 * Copies [input] to [output] (if non-null) computing SHA-256 on the way. Checks for coroutine cancellation
 * every few MiB, so very large files stop promptly.
 */
internal suspend fun copyHashing(input: InputStream, output: OutputStream?, checkCancel: Boolean = true): HashedCopy {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(COPY_BUFFER_BYTES)
    var total = 0L
    var sinceCheck = 0L
    while (true) {
        val read = input.read(buffer)
        if (read < 0) break
        if (read == 0) continue
        output?.write(buffer, 0, read)
        digest.update(buffer, 0, read)
        total += read
        sinceCheck += read
        if (checkCancel && sinceCheck >= CANCEL_CHECK_INTERVAL_BYTES) {
            sinceCheck = 0
            currentCoroutineContext().ensureActive()
        }
    }
    output?.flush()
    return HashedCopy(total, digest.digest())
}

/** SHA-256 and length of a local file. */
internal suspend fun File.hashed(): HashedCopy = FileInputStream(this).use { copyHashing(it, null) }

/**
 * Writes [source] into [uri] opened with [mode] ("w" for fresh entries, "wt" for in-place replacement),
 * flushing and fsync-ing where the provider hands us a real file descriptor.
 */
internal suspend fun ContentResolver.writeFile(uri: Uri, mode: String, source: File, checkCancel: Boolean = true): HashedCopy {
    val pfd = openFileDescriptor(uri, mode) ?: throw FileNotFoundException("Provider returned no descriptor for $uri")
    return writeFile(pfd, source, checkCancel)
}

/** Writes [source] into an already opened [pfd] (which is closed afterwards), with flush + fsync. */
internal suspend fun writeFile(pfd: ParcelFileDescriptor, source: File, checkCancel: Boolean = true): HashedCopy =
    ParcelFileDescriptor.AutoCloseOutputStream(pfd).use { out ->
        val copied = FileInputStream(source).use { input -> copyHashing(input, out, checkCancel) }
        out.flush()
        try {
            pfd.fileDescriptor.sync()
        } catch (_: SyncFailedException) {
            // Pipes / socket-backed descriptors from some providers cannot be synced; the provider flushes on close.
        }
        copied
    }

/** Reads [uri] fully, returning its length and SHA-256. */
internal suspend fun ContentResolver.hashUri(uri: Uri, checkCancel: Boolean = true): HashedCopy {
    val input = openInputStream(uri) ?: throw FileNotFoundException("Provider returned no stream for $uri")
    return input.use { copyHashing(it, null, checkCancel) }
}

/**
 * Size of the content behind [uri] as stored by the provider: the descriptor's stat size, or a byte count when
 * the provider only offers a pipe.
 */
internal suspend fun ContentResolver.measureSize(uri: Uri): Long {
    val stat = try {
        openFileDescriptor(uri, "r")?.use { it.statSize } ?: -1L
    } catch (e: IOException) {
        -1L
    } catch (e: IllegalArgumentException) {
        -1L
    } catch (e: UnsupportedOperationException) {
        -1L
    }
    if (stat >= 0) return stat
    return hashUri(uri).bytes
}

/** Runs [block] with a cursor from [query], returning null when the provider returned no cursor. */
internal inline fun <T> ContentResolver.queryOne(
    uri: Uri,
    projection: Array<String>,
    block: (Cursor) -> T,
): T? = query(uri, projection, null, null, null)?.use { c -> if (c.moveToFirst()) block(c) else null }

internal fun Cursor.stringOrNull(column: String): String? {
    val i = getColumnIndex(column)
    return if (i >= 0 && !isNull(i)) getString(i) else null
}

internal fun Cursor.longOrNull(column: String): Long? {
    val i = getColumnIndex(column)
    return if (i >= 0 && !isNull(i)) getLong(i) else null
}

internal fun Cursor.intOrZero(column: String): Int {
    val i = getColumnIndex(column)
    return if (i >= 0 && !isNull(i)) getInt(i) else 0
}

/** True if this failure (or one of its causes) is a "no space left on device" error. */
internal fun Throwable.isOutOfSpace(): Boolean {
    var t: Throwable? = this
    var depth = 0
    while (t != null && depth < 8) {
        if (t is ErrnoException && (t.errno == OsConstants.ENOSPC || t.errno == OsConstants.EDQUOT)) return true
        if (StorageRules.looksLikeOutOfSpace(t.message)) return true
        t = t.cause
        depth++
    }
    return false
}

/** Maps an exception thrown while publishing a file to a user-facing save failure. */
internal fun Throwable.toSaveFailure(unavailableMessage: String): SaveResult.Failed = when {
    isOutOfSpace() -> SaveResult.Failed(ItemReason.INSUFFICIENT_STORAGE, StorageMessages.NO_SPACE)
    this is SecurityException || this is FileNotFoundException || this is IllegalArgumentException ->
        SaveResult.Failed(ItemReason.DESTINATION_UNAVAILABLE, unavailableMessage)
    else -> SaveResult.Failed(ItemReason.UNKNOWN, StorageMessages.SAVE_FAILED)
}

/** Checks the engine output still exists with the size the engine measured. */
internal fun outputIsIntact(file: File, expectedBytes: Long): Boolean =
    file.isFile && expectedBytes > 0 && file.length() == expectedBytes

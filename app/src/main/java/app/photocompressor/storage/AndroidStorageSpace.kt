package app.photocompressor.storage

import android.content.Context
import android.os.Environment
import android.os.StatFs
import java.io.File

/**
 * Free-space checks via StatFs on the app-private volume (staging, backups) and primary shared storage
 * (album). A volume whose stats can't be read is reported as [Long.MAX_VALUE] so an unreadable statistic never
 * pauses a job by itself; real write failures are still reported as INSUFFICIENT_STORAGE by the savers.
 */
class AndroidStorageSpace(private val context: Context) : StorageSpace {

    override fun availableInternalBytes(): Long = available(context.filesDir)

    @Suppress("DEPRECATION") // Read-only StatFs of the primary shared volume; no file access is performed.
    override fun availableSharedBytes(): Long = available(Environment.getExternalStorageDirectory())

    override fun hasRoomFor(originalBytes: Long): Boolean =
        StorageRules.hasRoom(originalBytes, availableInternalBytes(), availableSharedBytes())

    private fun available(dir: File?): Long = try {
        if (dir == null) Long.MAX_VALUE else StatFs(dir.path).availableBytes
    } catch (e: IllegalArgumentException) {
        Long.MAX_VALUE
    }
}

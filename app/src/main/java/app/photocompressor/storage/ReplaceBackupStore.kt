package app.photocompressor.storage

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID

/**
 * App-private staging of original bytes while an original is being replaced in place
 * (`filesDir/replace-backup/`). Each replacement gets `<id>.bak` (original bytes) and, once the backup is
 * complete, `<id>.journal` describing the operation. If the process dies mid-write, [recoverInterrupted]
 * inspects the original on the next replacement run and restores it from the backup when it is neither the
 * old nor the new content. Callers must hold [StorageLocks.replace] and be on a background thread.
 */
internal class ReplaceBackupStore(context: Context) {
    private val dir = File(context.filesDir, DIR_NAME)

    /** A staged backup plus its journal. */
    class Entry(
        val id: String,
        val uri: Uri,
        val backup: File,
        val journal: File,
        val original: HashedCopy,
        val newSize: Long,
        val newSha: ByteArray,
    )

    /** Copies the current content of [uri] into a new backup file; the caller deletes it via [discard] on failure. */
    suspend fun stageBackup(resolver: ContentResolver, uri: Uri): Pair<File, HashedCopy> {
        ensureDir()
        val id = UUID.randomUUID().toString()
        val backup = File(dir, "$id$BACKUP_EXT")
        try {
            val copied = (resolver.openInputStream(uri) ?: throw IOException("No stream for $uri")).use { input ->
                FileOutputStream(backup).use { out ->
                    val c = copyHashing(input, out)
                    out.fd.sync()
                    c
                }
            }
            return backup to copied
        } catch (t: Throwable) {
            backup.delete()
            throw t
        }
    }

    /** Records the pending operation durably. After this, a crash leads to automatic recovery. */
    fun writeJournal(uri: Uri, backup: File, original: HashedCopy, newSize: Long, newSha: ByteArray): Entry {
        val id = backup.name.removeSuffix(BACKUP_EXT)
        val journal = File(dir, "$id$JOURNAL_EXT")
        val tmp = File(dir, "$id$JOURNAL_EXT.tmp")
        val text = ReplaceJournalFormat.encode(
            ReplaceJournalFormat.Record(
                uri = uri.toString(),
                originalSize = original.bytes,
                originalSha = original.sha256.toHex(),
                newSize = newSize,
                newSha = newSha.toHex(),
                createdAtMillis = System.currentTimeMillis(),
            ),
        )
        FileOutputStream(tmp).use { out ->
            out.write(text.toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        if (!tmp.renameTo(journal)) {
            tmp.delete()
            throw IOException("Could not record replacement journal")
        }
        return Entry(id, uri, backup, journal, original, newSize, newSha)
    }

    /** Deletes a finished (or abandoned before writing) backup and its journal. */
    fun discard(backup: File) {
        val id = backup.name.removeSuffix(BACKUP_EXT)
        File(dir, "$id$JOURNAL_EXT").delete()
        File(dir, "$id$JOURNAL_EXT.tmp").delete()
        backup.delete()
    }

    /**
     * Writes [backup] back into [uri] (truncating) and verifies the result hashes to [expected].
     * Returns true only when the original content is verifiably back in place.
     */
    suspend fun restore(resolver: ContentResolver, uri: Uri, backup: File, expected: HashedCopy): Boolean = try {
        resolver.writeFile(uri, "wt", backup, checkCancel = false)
        val check = resolver.hashUri(uri, checkCancel = false)
        check.bytes == expected.bytes && check.sha256.contentEquals(expected.sha256)
    } catch (e: Exception) {
        false
    }

    /**
     * Finishes replacements interrupted by process death. Unknown/partial files are removed; entries whose URI
     * is currently inaccessible are kept for a later attempt (up to [MAX_KEEP_MILLIS]).
     */
    suspend fun recoverInterrupted(resolver: ContentResolver) {
        val files = dir.listFiles() ?: return
        val journals = files.filter { it.name.endsWith(JOURNAL_EXT) }
        val journalIds = journals.map { it.name.removeSuffix(JOURNAL_EXT) }.toSet()
        // Backups without a journal were never acted on (crash while staging): the original is untouched.
        files.filter { it.name.endsWith(BACKUP_EXT) && it.name.removeSuffix(BACKUP_EXT) !in journalIds }
            .forEach { it.delete() }
        files.filter { it.name.endsWith(".tmp") }.forEach { it.delete() }

        for (journal in journals) {
            val id = journal.name.removeSuffix(JOURNAL_EXT)
            val backup = File(dir, "$id$BACKUP_EXT")
            val record = runCatching { ReplaceJournalFormat.decode(journal.readText(Charsets.UTF_8)) }.getOrNull()
            if (record == null || !backup.isFile) {
                discard(backup)
                continue
            }
            val uri = Uri.parse(record.uri)
            val current = try {
                resolver.hashUri(uri, checkCancel = false)
            } catch (e: Exception) {
                if (System.currentTimeMillis() - record.createdAtMillis > MAX_KEEP_MILLIS) discard(backup)
                continue
            }
            val currentHex = current.sha256.toHex()
            val done = current.bytes == record.newSize && currentHex == record.newSha
            val untouched = current.bytes == record.originalSize && currentHex == record.originalSha
            if (done || untouched) {
                discard(backup)
                continue
            }
            val expected = HashedCopy(record.originalSize, record.originalSha.hexToBytes())
            if (restore(resolver, uri, backup, expected)) discard(backup)
        }
    }

    private fun ensureDir() {
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not create backup directory")
    }

    companion object {
        const val DIR_NAME = "replace-backup"
        private const val BACKUP_EXT = ".bak"
        private const val JOURNAL_EXT = ".journal"
        private const val MAX_KEEP_MILLIS = 30L * 24 * 60 * 60 * 1000
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xff) }

internal fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0) { "Odd hex length" }
    return ByteArray(length / 2) { i -> substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}

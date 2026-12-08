package app.photocompressor.jobs

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import app.photocompressor.jobs.JobSchema.Items
import app.photocompressor.jobs.JobSchema.Jobs
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.ItemReason
import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobItem
import app.photocompressor.model.JobKind
import app.photocompressor.model.JobSettings
import app.photocompressor.model.JobStatus
import app.photocompressor.model.SelectedSource
import kotlinx.serialization.json.Json

/* Row types and cursor/ContentValues mapping for the job database. */

/** JSON codec for settings and sources stored in the database. Tolerates fields added in later versions. */
internal val JobJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal fun encodeSettings(settings: JobSettings): String = JobJson.encodeToString(JobSettings.serializer(), settings)

internal fun decodeSettings(json: String?): JobSettings =
    json?.let { runCatching { JobJson.decodeFromString(JobSettings.serializer(), it) }.getOrNull() } ?: JobSettings()

internal fun encodeSource(source: SelectedSource): String = JobJson.encodeToString(SelectedSource.serializer(), source)

internal fun decodeSource(json: String): SelectedSource? =
    runCatching { JobJson.decodeFromString(SelectedSource.serializer(), json) }.getOrNull()

/** An item plus the internal columns the worker needs. */
internal data class WorkItem(
    val item: JobItem,
    /** Tree URI of the folder the item was found in; passed to the replacer as the parent tree. */
    val sourceTreeUri: String?,
    /** True for a synthetic row standing for a folder that could not be read. */
    val isFolderPlaceholder: Boolean,
)

/** A folder source that still has to be enumerated. */
internal data class UnscannedFolder(val sourceId: Long, val folder: SelectedSource.Folder)

/** An item whose converted original awaits user-confirmed deletion. */
internal data class PendingDeletion(val itemId: Long, val sourceUri: String, val originalBytes: Long?)

/** Outcome of re-queuing items for a retry. */
internal data class RequeueResult(val requeued: Int, val previousStatus: JobStatus)

internal inline fun <T> SQLiteDatabase.inTransaction(block: SQLiteDatabase.() -> T): T {
    beginTransaction()
    try {
        val result = block()
        setTransactionSuccessful()
        return result
    } finally {
        endTransaction()
    }
}

internal fun Cursor.stringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)
internal fun Cursor.longOrNull(index: Int): Long? = if (isNull(index)) null else getLong(index)
internal fun Cursor.intOrNull(index: Int): Int? = if (isNull(index)) null else getInt(index)

internal inline fun <T> Cursor.mapRows(block: (Cursor) -> T): List<T> = use {
    val out = ArrayList<T>(count.coerceAtLeast(0))
    while (moveToNext()) out += block(this)
    out
}

internal inline fun <reified E : Enum<E>> enumOr(name: String?, fallback: E): E =
    name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: fallback

/** Reads [JobHeader]s; column indices are resolved once per cursor. */
internal class JobHeaderReader(cursor: Cursor) {
    private val id = cursor.getColumnIndexOrThrow(Jobs.ID)
    private val kind = cursor.getColumnIndexOrThrow(Jobs.KIND)
    private val status = cursor.getColumnIndexOrThrow(Jobs.STATUS)
    private val settings = cursor.getColumnIndexOrThrow(Jobs.SETTINGS_JSON)
    private val created = cursor.getColumnIndexOrThrow(Jobs.CREATED_AT)
    private val message = cursor.getColumnIndexOrThrow(Jobs.STATUS_MESSAGE)
    private val current = cursor.getColumnIndexOrThrow(Jobs.CURRENT_ITEM_NAME)

    fun read(c: Cursor): JobHeader = JobHeader(
        id = c.getLong(id),
        kind = enumOr(c.getString(kind), JobKind.BATCH),
        status = enumOr(c.getString(status), JobStatus.INTERRUPTED),
        settings = decodeSettings(c.stringOrNull(settings)),
        createdAtMillis = c.getLong(created),
        statusMessage = c.stringOrNull(message),
        currentItemName = c.stringOrNull(current),
    )
}

/** Reads [WorkItem]s; column indices are resolved once per cursor. */
internal class ItemReader(cursor: Cursor) {
    private val id = cursor.getColumnIndexOrThrow(Items.ID)
    private val jobId = cursor.getColumnIndexOrThrow(Items.JOB_ID)
    private val position = cursor.getColumnIndexOrThrow(Items.POSITION)
    private val sourceUri = cursor.getColumnIndexOrThrow(Items.SOURCE_URI)
    private val treeUri = cursor.getColumnIndexOrThrow(Items.SOURCE_TREE_URI)
    private val placeholder = cursor.getColumnIndexOrThrow(Items.IS_FOLDER_PLACEHOLDER)
    private val displayName = cursor.getColumnIndexOrThrow(Items.DISPLAY_NAME)
    private val mime = cursor.getColumnIndexOrThrow(Items.MIME_TYPE)
    private val origBytes = cursor.getColumnIndexOrThrow(Items.ORIGINAL_BYTES)
    private val origW = cursor.getColumnIndexOrThrow(Items.ORIGINAL_WIDTH)
    private val origH = cursor.getColumnIndexOrThrow(Items.ORIGINAL_HEIGHT)
    private val origFmt = cursor.getColumnIndexOrThrow(Items.ORIGINAL_FORMAT)
    private val status = cursor.getColumnIndexOrThrow(Items.STATUS)
    private val reason = cursor.getColumnIndexOrThrow(Items.REASON)
    private val message = cursor.getColumnIndexOrThrow(Items.MESSAGE)
    private val outUri = cursor.getColumnIndexOrThrow(Items.OUTPUT_URI)
    private val outName = cursor.getColumnIndexOrThrow(Items.OUTPUT_DISPLAY_NAME)
    private val outLoc = cursor.getColumnIndexOrThrow(Items.OUTPUT_LOCATION)
    private val outBytes = cursor.getColumnIndexOrThrow(Items.OUTPUT_BYTES)
    private val outW = cursor.getColumnIndexOrThrow(Items.OUTPUT_WIDTH)
    private val outH = cursor.getColumnIndexOrThrow(Items.OUTPUT_HEIGHT)
    private val outFmt = cursor.getColumnIndexOrThrow(Items.OUTPUT_FORMAT)
    private val freed = cursor.getColumnIndexOrThrow(Items.FREED_BYTES)
    private val deletionPending = cursor.getColumnIndexOrThrow(Items.ORIGINAL_DELETION_PENDING)
    private val attempts = cursor.getColumnIndexOrThrow(Items.ATTEMPTS)

    fun read(c: Cursor): WorkItem = WorkItem(
        item = JobItem(
            id = c.getLong(id),
            jobId = c.getLong(jobId),
            position = c.getInt(position),
            sourceUri = c.getString(sourceUri),
            displayName = c.getString(displayName),
            mimeType = c.stringOrNull(mime),
            originalBytes = c.longOrNull(origBytes),
            originalWidth = c.intOrNull(origW),
            originalHeight = c.intOrNull(origH),
            originalFormat = c.stringOrNull(origFmt)?.let { enumOr<ImageFormat>(it, ImageFormat.JPEG) },
            status = enumOr(c.getString(status), ItemStatus.FAILED),
            reason = enumOr(c.getString(reason), ItemReason.UNKNOWN),
            message = c.stringOrNull(message),
            outputUri = c.stringOrNull(outUri),
            outputDisplayName = c.stringOrNull(outName),
            outputLocation = c.stringOrNull(outLoc),
            outputBytes = c.longOrNull(outBytes),
            outputWidth = c.intOrNull(outW),
            outputHeight = c.intOrNull(outH),
            outputFormat = c.stringOrNull(outFmt)?.let { enumOr<ImageFormat>(it, ImageFormat.JPEG) },
            freedBytes = c.getLong(freed),
            originalDeletionPending = c.getInt(deletionPending) != 0,
            attempts = c.getInt(attempts),
        ),
        sourceTreeUri = c.stringOrNull(treeUri),
        isFolderPlaceholder = c.getInt(placeholder) != 0,
    )
}

/** ContentValues for persisting a processed item's terminal state. Original facts are only overwritten if known. */
internal fun ItemUpdate.toContentValues(): ContentValues = ContentValues().apply {
    put(Items.STATUS, status.name)
    put(Items.REASON, reason.name)
    putOrNull(Items.MESSAGE, message)
    originalBytes?.let { put(Items.ORIGINAL_BYTES, it) }
    originalWidth?.let { put(Items.ORIGINAL_WIDTH, it) }
    originalHeight?.let { put(Items.ORIGINAL_HEIGHT, it) }
    originalFormat?.let { put(Items.ORIGINAL_FORMAT, it.name) }
    putOrNull(Items.OUTPUT_URI, outputUri)
    putOrNull(Items.OUTPUT_DISPLAY_NAME, outputDisplayName)
    putOrNull(Items.OUTPUT_LOCATION, outputLocation)
    putOrNull(Items.OUTPUT_BYTES, outputBytes)
    putOrNull(Items.OUTPUT_WIDTH, outputWidth?.toLong())
    putOrNull(Items.OUTPUT_HEIGHT, outputHeight?.toLong())
    putOrNull(Items.OUTPUT_FORMAT, outputFormat?.name)
    put(Items.FREED_BYTES, freedBytes)
    put(Items.ORIGINAL_DELETION_PENDING, if (originalDeletionPending) 1 else 0)
}

private fun ContentValues.putOrNull(key: String, value: String?) = if (value == null) putNull(key) else put(key, value)
private fun ContentValues.putOrNull(key: String, value: Long?) = if (value == null) putNull(key) else put(key, value)

package app.photocompressor.jobs

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteStatement
import app.photocompressor.jobs.JobSchema.Items
import app.photocompressor.jobs.JobSchema.Jobs
import app.photocompressor.jobs.JobSchema.Sources
import app.photocompressor.model.ItemReason
import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobItem
import app.photocompressor.model.JobKind
import app.photocompressor.model.JobSettings
import app.photocompressor.model.JobSnapshot
import app.photocompressor.model.JobStatus
import app.photocompressor.model.SaveDestination
import app.photocompressor.model.SelectedSource
import app.photocompressor.storage.FolderEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext

/**
 * Local SQLite persistence (android.database.sqlite, no Room) for jobs, sources and items.
 *
 * Every operation runs on [Dispatchers.IO]. Each write emits the affected job id (or [ALL_JOBS]) on
 * [invalidations] so observers can re-query; the flow is lossy by design (observers only need "something
 * changed", not every change).
 */
class JobStore(private val context: Context) {

    private val helper by lazy { JobDatabase(context) }

    private val invalidationFlow = MutableSharedFlow<Long>(
        extraBufferCapacity = 64,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )

    /** Emits a job id whenever that job or its items/sources change; [ALL_JOBS] for job-list changes. */
    internal val invalidations: SharedFlow<Long> = invalidationFlow.asSharedFlow()

    private fun invalidate(jobId: Long) {
        invalidationFlow.tryEmit(jobId)
    }

    private suspend fun <T> io(block: SQLiteDatabase.() -> T): T =
        withContext(Dispatchers.IO) { helper.writableDatabase.block() }

    private fun now() = System.currentTimeMillis()

    // region Creation and scanning

    /**
     * Inserts a job with its sources in one transaction. Image sources become PENDING items right away
     * (positions in selection order, duplicates by URI ignored); folders are stored unscanned for the worker.
     */
    internal suspend fun createJob(kind: JobKind, settings: JobSettings, sources: List<SelectedSource>): Long {
        val jobId = io {
            inTransaction {
                val time = now()
                val jobId = insertOrThrow(
                    Jobs.TABLE,
                    null,
                    ContentValues().apply {
                        put(Jobs.KIND, kind.name)
                        put(Jobs.STATUS, JobStatus.QUEUED.name)
                        put(Jobs.SETTINGS_JSON, encodeSettings(settings))
                        put(Jobs.CREATED_AT, time)
                        put(Jobs.UPDATED_AT, time)
                        put(Jobs.NEXT_POSITION, 0)
                    },
                )
                var position = 0
                val insertItem = compileItemInsert()
                try {
                    sources.forEachIndexed { index, source ->
                        val sourceId = insertOrThrow(
                            Sources.TABLE,
                            null,
                            ContentValues().apply {
                                put(Sources.JOB_ID, jobId)
                                put(Sources.POSITION, index)
                                put(Sources.JSON, encodeSource(source))
                                put(Sources.URI, source.grantUri)
                                put(Sources.SCANNED, if (source is SelectedSource.Image) 1 else 0)
                            },
                        )
                        if (source is SelectedSource.Image) {
                            val inserted = insertItem.bindItem(
                                jobId, sourceId, position, source.uri, null,
                                source.displayName, source.mimeType, source.sizeBytes,
                            )
                            if (inserted) position++
                        }
                    }
                } finally {
                    insertItem.close()
                }
                setNextPosition(jobId, position)
                jobId
            }
        }
        invalidate(ALL_JOBS)
        return jobId
    }

    internal suspend fun unscannedFolders(jobId: Long): List<UnscannedFolder> = io {
        query(
            Sources.TABLE, arrayOf(Sources.ID, Sources.JSON),
            "${Sources.JOB_ID} = ? AND ${Sources.SCANNED} = 0", arrayOf(jobId.toString()),
            null, null, Sources.POSITION,
        ).mapRows { c ->
            (decodeSource(c.getString(1)) as? SelectedSource.Folder)?.let { UnscannedFolder(c.getLong(0), it) }
        }.filterNotNull()
    }

    /**
     * Appends a page of enumerated folder entries as PENDING items in one transaction. Entries whose URI is
     * already in the job are ignored, which makes re-scanning a half-scanned folder safe. Returns the number
     * of new items.
     */
    internal suspend fun insertFolderEntries(jobId: Long, sourceId: Long, treeUri: String, entries: List<FolderEntry>): Int {
        if (entries.isEmpty()) return 0
        val inserted = io {
            inTransaction {
                var position = nextPosition(jobId)
                val start = position
                val insertItem = compileItemInsert()
                try {
                    for (entry in entries) {
                        val ok = insertItem.bindItem(
                            jobId, sourceId, position, entry.uri.toString(), treeUri,
                            entry.displayName, entry.mimeType, entry.sizeBytes,
                        )
                        if (ok) position++
                    }
                } finally {
                    insertItem.close()
                }
                setNextPosition(jobId, position)
                position - start
            }
        }
        if (inserted > 0) invalidate(jobId)
        return inserted
    }

    internal suspend fun markSourceScanned(jobId: Long, sourceId: Long) {
        io {
            update(Sources.TABLE, ContentValues().apply { put(Sources.SCANNED, 1) }, "${Sources.ID} = ?", arrayOf(sourceId.toString()))
        }
        invalidate(jobId)
    }

    /**
     * Records a folder that could not be enumerated as a FAILED placeholder item (so the problem is visible in
     * the result list) and marks its source scanned. Retrying the placeholder re-scans the folder.
     */
    internal suspend fun insertFolderFailure(jobId: Long, source: UnscannedFolder, reason: ItemReason, message: String) {
        io {
            inTransaction {
                val position = nextPosition(jobId)
                val id = insertWithOnConflict(
                    Items.TABLE,
                    null,
                    ContentValues().apply {
                        put(Items.JOB_ID, jobId)
                        put(Items.SOURCE_ID, source.sourceId)
                        put(Items.POSITION, position)
                        put(Items.SOURCE_URI, source.folder.treeUri)
                        put(Items.SOURCE_TREE_URI, source.folder.treeUri)
                        put(Items.IS_FOLDER_PLACEHOLDER, 1)
                        put(Items.DISPLAY_NAME, source.folder.displayName)
                        put(Items.STATUS, ItemStatus.FAILED.name)
                        put(Items.REASON, reason.name)
                        put(Items.MESSAGE, message)
                    },
                    SQLiteDatabase.CONFLICT_IGNORE,
                )
                if (id != -1L) setNextPosition(jobId, position + 1)
                update(Sources.TABLE, ContentValues().apply { put(Sources.SCANNED, 1) }, "${Sources.ID} = ?", arrayOf(source.sourceId.toString()))
            }
        }
        invalidate(jobId)
    }

    // endregion

    // region Reads

    internal suspend fun header(jobId: Long): JobHeader? = io { readHeader(jobId) }

    internal suspend fun jobStatus(jobId: Long): JobStatus? = io {
        query(Jobs.TABLE, arrayOf(Jobs.STATUS), "${Jobs.ID} = ?", arrayOf(jobId.toString()), null, null, null)
            .mapRows { enumOr(it.getString(0), JobStatus.INTERRUPTED) }.firstOrNull()
    }

    internal suspend fun snapshot(jobId: Long): JobSnapshot? = io {
        val header = readHeader(jobId) ?: return@io null
        buildSnapshot(header, aggregateGroups(readGroups(listOf(jobId))[jobId].orEmpty()))
    }

    internal suspend fun totals(jobId: Long): ItemTotals = io {
        aggregateGroups(readGroups(listOf(jobId))[jobId].orEmpty())
    }

    internal suspend fun recentSnapshots(limit: Int): List<JobSnapshot> = io {
        val headers = query(
            Jobs.TABLE, null, null, null, null, null,
            "${Jobs.CREATED_AT} DESC, ${Jobs.ID} DESC", limit.coerceAtLeast(1).toString(),
        ).use { c ->
            val reader = JobHeaderReader(c)
            val out = ArrayList<JobHeader>()
            while (c.moveToNext()) out += reader.read(c)
            out
        }
        val groups = readGroups(headers.map { it.id })
        headers.map { buildSnapshot(it, aggregateGroups(groups[it.id].orEmpty())) }
    }

    internal suspend fun items(jobId: Long): List<JobItem> = io {
        readItems("${Items.JOB_ID} = ?", arrayOf(jobId.toString()), "${Items.POSITION}, ${Items.ID}").map { it.item }
    }

    internal suspend fun item(itemId: Long): JobItem? = io {
        readItems("${Items.ID} = ?", arrayOf(itemId.toString()), null).firstOrNull()?.item
    }

    internal suspend fun nextPendingItem(jobId: Long): WorkItem? = io {
        readItems(
            "${Items.JOB_ID} = ? AND ${Items.STATUS} = ?",
            arrayOf(jobId.toString(), ItemStatus.PENDING.name),
            "${Items.POSITION}, ${Items.ID}",
            limit = "1",
        ).firstOrNull()
    }

    /** How much is still waiting to be processed, for the time estimate. */
    internal suspend fun queuedWork(jobId: Long): QueuedWork = io {
        rawQuery(
            "SELECT COUNT(*), COALESCE(SUM(MAX(COALESCE(${Items.ORIGINAL_BYTES}, 0), 0)), 0), " +
                "COALESCE(SUM(COALESCE(${Items.ORIGINAL_BYTES}, 0) <= 0), 0) " +
                "FROM ${Items.TABLE} WHERE ${Items.JOB_ID} = ? AND ${Items.STATUS} = ?",
            arrayOf(jobId.toString(), ItemStatus.PENDING.name),
        ).use { if (it.moveToFirst()) QueuedWork(it.getInt(0), it.getLong(1), it.getInt(2)) else QueuedWork.NONE }
    }

    internal suspend fun activeJobs(): List<Pair<Long, JobStatus>> = io {
        val active = JobStatus.entries.filter { it.isActive }
        query(
            Jobs.TABLE, arrayOf(Jobs.ID, Jobs.STATUS),
            "${Jobs.STATUS} IN (${active.joinToString { "?" }})", active.map { it.name }.toTypedArray(),
            null, null, null,
        ).mapRows { it.getLong(0) to enumOr(it.getString(1), JobStatus.INTERRUPTED) }
    }

    /** URIs this job holds persisted grants for (picked images and folder trees). */
    internal suspend fun sourceGrantUris(jobId: Long): List<String> = io {
        query(Sources.TABLE, arrayOf(Sources.URI), "${Sources.JOB_ID} = ?", arrayOf(jobId.toString()), null, null, null)
            .mapRows { it.getString(0) }.distinct()
    }

    internal suspend fun pendingDeletions(jobId: Long): List<PendingDeletion> = io {
        query(
            Items.TABLE, arrayOf(Items.ID, Items.SOURCE_URI, Items.ORIGINAL_BYTES, Items.OUTPUT_URI),
            "${Items.JOB_ID} = ? AND ${Items.ORIGINAL_DELETION_PENDING} = 1", arrayOf(jobId.toString()),
            null, null, Items.POSITION,
        ).mapRows { PendingDeletion(it.getLong(0), it.getString(1), it.longOrNull(2), if (it.isNull(3)) null else it.getString(3)) }
    }

    // endregion

    // region Worker state changes

    /** Sets the job status unless the user already canceled it. Returns false if nothing was updated. */
    internal suspend fun setStatus(jobId: Long, status: JobStatus, message: String?): Boolean {
        val changed = io {
            update(
                Jobs.TABLE,
                ContentValues().apply {
                    put(Jobs.STATUS, status.name)
                    if (message == null) putNull(Jobs.STATUS_MESSAGE) else put(Jobs.STATUS_MESSAGE, message)
                    put(Jobs.UPDATED_AT, now())
                },
                "${Jobs.ID} = ? AND ${Jobs.STATUS} != ?",
                arrayOf(jobId.toString(), JobStatus.CANCELED.name),
            )
        }
        invalidate(jobId)
        return changed > 0
    }

    internal suspend fun setCurrentItemName(jobId: Long, name: String?) {
        io {
            update(
                Jobs.TABLE,
                ContentValues().apply { if (name == null) putNull(Jobs.CURRENT_ITEM_NAME) else put(Jobs.CURRENT_ITEM_NAME, name) },
                "${Jobs.ID} = ?", arrayOf(jobId.toString()),
            )
        }
        invalidate(jobId)
    }

    /** PENDING → PROCESSING. Returns false if the item is no longer pending (e.g. canceled meanwhile). */
    internal suspend fun markProcessing(jobId: Long, itemId: Long): Boolean {
        val changed = io {
            update(
                Items.TABLE,
                ContentValues().apply { put(Items.STATUS, ItemStatus.PROCESSING.name) },
                "${Items.ID} = ? AND ${Items.STATUS} = ?",
                arrayOf(itemId.toString(), ItemStatus.PENDING.name),
            )
        }
        invalidate(jobId)
        return changed > 0
    }

    /** PROCESSING → PENDING for one item (e.g. paused for low storage). A canceled item stays canceled. */
    internal suspend fun returnToPending(jobId: Long, itemId: Long) {
        io {
            update(
                Items.TABLE,
                ContentValues().apply { put(Items.STATUS, ItemStatus.PENDING.name) },
                "${Items.ID} = ? AND ${Items.STATUS} = ?",
                arrayOf(itemId.toString(), ItemStatus.PROCESSING.name),
            )
        }
        invalidate(jobId)
    }

    /** All PROCESSING items of the job back to PENDING (stale state after a crash or stop). */
    internal suspend fun resetProcessing(jobId: Long) {
        io { resetProcessingLocked(jobId) }
        invalidate(jobId)
    }

    internal suspend fun applyItemUpdate(jobId: Long, itemId: Long, update: ItemUpdate) {
        io { update(Items.TABLE, update.toContentValues(), "${Items.ID} = ?", arrayOf(itemId.toString())) }
        invalidate(jobId)
    }

    /**
     * Marks the job CANCELED (unless already COMPLETED) and every PENDING/PROCESSING item CANCELED, in one
     * transaction. Returns false if the job is missing or was already completed.
     */
    internal suspend fun cancelJob(jobId: Long): Boolean {
        val changed = io {
            inTransaction {
                val status = readHeader(jobId)?.status ?: return@inTransaction false
                if (status == JobStatus.COMPLETED) return@inTransaction false
                update(
                    Jobs.TABLE,
                    ContentValues().apply {
                        put(Jobs.STATUS, JobStatus.CANCELED.name)
                        putNull(Jobs.STATUS_MESSAGE)
                        putNull(Jobs.CURRENT_ITEM_NAME)
                        put(Jobs.UPDATED_AT, now())
                    },
                    "${Jobs.ID} = ?", arrayOf(jobId.toString()),
                )
                val cancelable = CANCELABLE_ITEM_STATUSES.map { it.name }
                update(
                    Items.TABLE,
                    ContentValues().apply {
                        put(Items.STATUS, ItemStatus.CANCELED.name)
                        put(Items.REASON, ItemReason.NONE.name)
                    },
                    "${Items.JOB_ID} = ? AND ${Items.STATUS} IN (?, ?)",
                    arrayOf(jobId.toString(), cancelable[0], cancelable[1]),
                )
                true
            }
        }
        invalidate(jobId)
        return changed
    }

    /**
     * Records an OS stop / unexpected stop: PROCESSING items back to PENDING, job INTERRUPTED (unless canceled)
     * with a message from [message] (remaining item count, whether folders are still unscanned). If nothing
     * is left at all the job is COMPLETED instead. Returns true if work remains.
     */
    internal suspend fun interrupt(jobId: Long, message: (remaining: Int, scanningUnfinished: Boolean) -> String): Boolean {
        val workLeft = io {
            inTransaction {
                resetProcessingLocked(jobId)
                val remaining = countRemainingLocked(jobId)
                val unscanned = countUnscannedLocked(jobId)
                val status = completionStatus(remaining + unscanned)
                update(
                    Jobs.TABLE,
                    ContentValues().apply {
                        put(Jobs.STATUS, status.name)
                        if (status == JobStatus.COMPLETED) {
                            putNull(Jobs.STATUS_MESSAGE)
                        } else {
                            put(Jobs.STATUS_MESSAGE, message(remaining, unscanned > 0))
                        }
                        putNull(Jobs.CURRENT_ITEM_NAME)
                        put(Jobs.UPDATED_AT, now())
                    },
                    "${Jobs.ID} = ? AND ${Jobs.STATUS} != ?",
                    arrayOf(jobId.toString(), JobStatus.CANCELED.name),
                )
                status != JobStatus.COMPLETED
            }
        }
        invalidate(jobId)
        return workLeft
    }

    /**
     * Marks the job COMPLETED if no item is pending/processing and no folder is left to scan (atomically, so
     * work re-queued by a retry racing with the end of the run is never reported complete). Returns the amount
     * of outstanding work (items + unscanned folders); 0 means the job was completed.
     */
    internal suspend fun completeIfDone(jobId: Long): Int {
        val remaining = io {
            inTransaction {
                val remaining = countRemainingLocked(jobId) + countUnscannedLocked(jobId)
                if (remaining == 0) {
                    update(
                        Jobs.TABLE,
                        ContentValues().apply {
                            put(Jobs.STATUS, JobStatus.COMPLETED.name)
                            putNull(Jobs.STATUS_MESSAGE)
                            putNull(Jobs.CURRENT_ITEM_NAME)
                            put(Jobs.UPDATED_AT, now())
                        },
                        "${Jobs.ID} = ? AND ${Jobs.STATUS} != ?",
                        arrayOf(jobId.toString(), JobStatus.CANCELED.name),
                    )
                }
                remaining
            }
        }
        invalidate(jobId)
        return remaining
    }

    // endregion

    // region Repository state changes

    /** For a resumable job: PROCESSING → PENDING and status QUEUED. Returns false if the job is not resumable. */
    internal suspend fun prepareResume(jobId: Long): Boolean {
        val ok = io {
            inTransaction {
                val status = readHeader(jobId)?.status ?: return@inTransaction false
                if (!status.isResumable) return@inTransaction false
                resetProcessingLocked(jobId)
                update(
                    Jobs.TABLE,
                    ContentValues().apply {
                        put(Jobs.STATUS, JobStatus.QUEUED.name)
                        putNull(Jobs.STATUS_MESSAGE)
                        put(Jobs.UPDATED_AT, now())
                    },
                    "${Jobs.ID} = ?", arrayOf(jobId.toString()),
                )
                true
            }
        }
        invalidate(jobId)
        return ok
    }

    /**
     * Re-queues retryable items (all, or only [itemIds]) in one transaction: results cleared, attempts + 1.
     * Folder placeholders are removed and their folder re-scanned. [newSettings] replaces the job settings.
     * The job becomes QUEUED unless it is currently scanning/running (the running worker picks the items up).
     */
    internal suspend fun requeueForRetry(jobId: Long, itemIds: List<Long>?, newSettings: JobSettings?): RequeueResult? {
        val result = io {
            inTransaction {
                val header = readHeader(jobId) ?: return@inTransaction null
                data class Candidate(val id: Long, val status: ItemStatus, val placeholder: Boolean, val sourceId: Long?)
                val candidates = query(
                    Items.TABLE,
                    arrayOf(Items.ID, Items.STATUS, Items.IS_FOLDER_PLACEHOLDER, Items.SOURCE_ID),
                    "${Items.JOB_ID} = ? AND ${Items.STATUS} IN (${RETRYABLE.joinToString { "?" }})",
                    arrayOf(jobId.toString()) + RETRYABLE.map { it.name },
                    null, null, null,
                ).mapRows {
                    Candidate(it.getLong(0), enumOr(it.getString(1), ItemStatus.FAILED), it.getInt(2) != 0, it.longOrNull(3))
                }
                val targets = selectRetryTargets(candidates, itemIds, { it.id }, { it.status })
                val requeue = compileStatement(
                    "UPDATE ${Items.TABLE} SET ${Items.STATUS} = ?, ${Items.REASON} = ?, ${Items.MESSAGE} = NULL, " +
                        "${Items.OUTPUT_URI} = NULL, ${Items.OUTPUT_DISPLAY_NAME} = NULL, ${Items.OUTPUT_LOCATION} = NULL, " +
                        "${Items.OUTPUT_BYTES} = NULL, ${Items.OUTPUT_WIDTH} = NULL, ${Items.OUTPUT_HEIGHT} = NULL, " +
                        "${Items.OUTPUT_FORMAT} = NULL, ${Items.FREED_BYTES} = 0, ${Items.ORIGINAL_DELETION_PENDING} = 0, " +
                        "${Items.ATTEMPTS} = ${Items.ATTEMPTS} + 1 WHERE ${Items.ID} = ?",
                )
                try {
                    for (t in targets) {
                        if (t.placeholder) {
                            delete(Items.TABLE, "${Items.ID} = ?", arrayOf(t.id.toString()))
                            t.sourceId?.let { sid ->
                                update(Sources.TABLE, ContentValues().apply { put(Sources.SCANNED, 0) }, "${Sources.ID} = ?", arrayOf(sid.toString()))
                            }
                        } else {
                            requeue.clearBindings()
                            requeue.bindString(1, ItemStatus.PENDING.name)
                            requeue.bindString(2, ItemReason.NONE.name)
                            requeue.bindLong(3, t.id)
                            requeue.executeUpdateDelete()
                        }
                    }
                } finally {
                    requeue.close()
                }
                val values = ContentValues().apply {
                    newSettings?.let { put(Jobs.SETTINGS_JSON, encodeSettings(it)) }
                    if (targets.isNotEmpty()) {
                        put(Jobs.STATUS, statusOnRequeue(header.status).name)
                        putNull(Jobs.STATUS_MESSAGE)
                    }
                    put(Jobs.UPDATED_AT, now())
                }
                update(Jobs.TABLE, values, "${Jobs.ID} = ?", arrayOf(jobId.toString()))
                RequeueResult(targets.size, header.status)
            }
        }
        invalidate(jobId)
        return result
    }

    /** Adds the original size to freedBytes and clears the pending flag for originals that were deleted. */
    internal suspend fun markOriginalsDeleted(jobId: Long, itemIds: List<Long>) {
        if (itemIds.isEmpty()) return
        io {
            inTransaction {
                val stmt = compileStatement(
                    "UPDATE ${Items.TABLE} SET ${Items.FREED_BYTES} = ${Items.FREED_BYTES} + COALESCE(${Items.ORIGINAL_BYTES}, 0), " +
                        "${Items.ORIGINAL_DELETION_PENDING} = 0 WHERE ${Items.ID} = ? AND ${Items.ORIGINAL_DELETION_PENDING} = 1",
                )
                try {
                    for (id in itemIds) {
                        stmt.clearBindings()
                        stmt.bindLong(1, id)
                        stmt.executeUpdateDelete()
                    }
                } finally {
                    stmt.close()
                }
            }
        }
        invalidate(jobId)
    }

    internal suspend fun clearDeletionFlags(jobId: Long) {
        io {
            update(
                Items.TABLE,
                ContentValues().apply { put(Items.ORIGINAL_DELETION_PENDING, 0) },
                "${Items.JOB_ID} = ? AND ${Items.ORIGINAL_DELETION_PENDING} = 1", arrayOf(jobId.toString()),
            )
        }
        invalidate(jobId)
    }

    /**
     * Deletes the job (sources and items cascade). Returns the grant URIs it held that no remaining job still
     * needs (neither as a source nor as a save destination), so the caller can release them.
     */
    internal suspend fun deleteJob(jobId: Long): List<String> {
        val releasable = io {
            inTransaction {
                val held = query(Sources.TABLE, arrayOf(Sources.URI), "${Sources.JOB_ID} = ?", arrayOf(jobId.toString()), null, null, null)
                    .mapRows { it.getString(0) }.toSet()
                delete(Jobs.TABLE, "${Jobs.ID} = ?", arrayOf(jobId.toString()))
                if (held.isEmpty()) return@inTransaction emptyList()
                val stillUsed = HashSet<String>()
                query(true, Sources.TABLE, arrayOf(Sources.URI), null, null, null, null, null, null)
                    .mapRows { it.getString(0) }.let(stillUsed::addAll)
                query(Jobs.TABLE, arrayOf(Jobs.SETTINGS_JSON), null, null, null, null, null)
                    .mapRows { decodeSettings(it.getString(0)).save.destination }
                    .filterIsInstance<SaveDestination.Folder>()
                    .mapTo(stillUsed) { it.treeUri }
                held.filter { it !in stillUsed }
            }
        }
        invalidate(jobId)
        invalidate(ALL_JOBS)
        return releasable
    }

    // endregion

    // region Internals (call inside io {})

    private fun SQLiteDatabase.readHeader(jobId: Long): JobHeader? =
        query(Jobs.TABLE, null, "${Jobs.ID} = ?", arrayOf(jobId.toString()), null, null, null).use { c ->
            if (c.moveToFirst()) JobHeaderReader(c).read(c) else null
        }

    private fun SQLiteDatabase.readItems(
        selection: String,
        args: Array<String>,
        orderBy: String?,
        limit: String? = null,
    ): List<WorkItem> = query(Items.TABLE, null, selection, args, null, null, orderBy, limit).use { c ->
        val reader = ItemReader(c)
        val out = ArrayList<WorkItem>(c.count.coerceAtLeast(0))
        while (c.moveToNext()) out += reader.read(c)
        out
    }

    /** One aggregate query for several jobs: counts and byte sums grouped by job, status and comparability. */
    private fun SQLiteDatabase.readGroups(jobIds: List<Long>): Map<Long, List<ItemGroup>> {
        if (jobIds.isEmpty()) return emptyMap()
        val comparable = "(${Items.OUTPUT_URI} IS NOT NULL AND ${Items.ORIGINAL_BYTES} IS NOT NULL AND ${Items.OUTPUT_BYTES} IS NOT NULL)"
        val sql = """
            SELECT ${Items.JOB_ID}, ${Items.STATUS}, $comparable AS cmp, COUNT(*),
                   SUM(COALESCE(${Items.ORIGINAL_BYTES}, 0)), SUM(COALESCE(${Items.OUTPUT_BYTES}, 0)),
                   SUM(${Items.FREED_BYTES}), SUM(${Items.ORIGINAL_DELETION_PENDING})
            FROM ${Items.TABLE}
            WHERE ${Items.JOB_ID} IN (${jobIds.joinToString { "?" }})
            GROUP BY ${Items.JOB_ID}, ${Items.STATUS}, cmp
        """.trimIndent()
        return rawQuery(sql, jobIds.map { it.toString() }.toTypedArray()).mapRows { c ->
            c.getLong(0) to ItemGroup(
                status = enumOr(c.getString(1), ItemStatus.FAILED),
                hasComparableOutput = c.getInt(2) != 0,
                count = c.getInt(3),
                originalBytes = c.getLong(4),
                outputBytes = c.getLong(5),
                freedBytes = c.getLong(6),
                pendingDeletions = c.getInt(7),
            )
        }.groupBy({ it.first }, { it.second })
    }

    private fun SQLiteDatabase.resetProcessingLocked(jobId: Long) {
        update(
            Items.TABLE,
            ContentValues().apply { put(Items.STATUS, ItemStatus.PENDING.name) },
            "${Items.JOB_ID} = ? AND ${Items.STATUS} = ?",
            arrayOf(jobId.toString(), ItemStatus.PROCESSING.name),
        )
    }

    private fun SQLiteDatabase.countRemainingLocked(jobId: Long): Int =
        rawQuery(
            "SELECT COUNT(*) FROM ${Items.TABLE} WHERE ${Items.JOB_ID} = ? AND ${Items.STATUS} IN (?, ?)",
            arrayOf(jobId.toString(), ItemStatus.PENDING.name, ItemStatus.PROCESSING.name),
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    private fun SQLiteDatabase.countUnscannedLocked(jobId: Long): Int =
        rawQuery(
            "SELECT COUNT(*) FROM ${Sources.TABLE} WHERE ${Sources.JOB_ID} = ? AND ${Sources.SCANNED} = 0",
            arrayOf(jobId.toString()),
        ).use { if (it.moveToFirst()) it.getInt(0) else 0 }

    private fun SQLiteDatabase.nextPosition(jobId: Long): Int =
        rawQuery("SELECT ${Jobs.NEXT_POSITION} FROM ${Jobs.TABLE} WHERE ${Jobs.ID} = ?", arrayOf(jobId.toString()))
            .use { if (it.moveToFirst()) it.getInt(0) else 0 }

    private fun SQLiteDatabase.setNextPosition(jobId: Long, position: Int) {
        update(Jobs.TABLE, ContentValues().apply { put(Jobs.NEXT_POSITION, position) }, "${Jobs.ID} = ?", arrayOf(jobId.toString()))
    }

    private fun SQLiteDatabase.compileItemInsert(): SQLiteStatement = compileStatement(
        "INSERT OR IGNORE INTO ${Items.TABLE} (${Items.JOB_ID}, ${Items.SOURCE_ID}, ${Items.POSITION}, ${Items.SOURCE_URI}, " +
            "${Items.SOURCE_TREE_URI}, ${Items.DISPLAY_NAME}, ${Items.MIME_TYPE}, ${Items.ORIGINAL_BYTES}, " +
            "${Items.STATUS}, ${Items.REASON}) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
    )

    /** Binds and executes the item insert; returns false if the URI was already part of the job. */
    private fun SQLiteStatement.bindItem(
        jobId: Long,
        sourceId: Long,
        position: Int,
        uri: String,
        treeUri: String?,
        displayName: String,
        mimeType: String?,
        sizeBytes: Long?,
    ): Boolean {
        clearBindings()
        bindLong(1, jobId)
        bindLong(2, sourceId)
        bindLong(3, position.toLong())
        bindString(4, uri)
        if (treeUri == null) bindNull(5) else bindString(5, treeUri)
        bindString(6, displayName.ifBlank { uri.substringAfterLast('/') })
        if (mimeType == null) bindNull(7) else bindString(7, mimeType)
        if (sizeBytes == null || sizeBytes < 0) bindNull(8) else bindLong(8, sizeBytes)
        bindString(9, ItemStatus.PENDING.name)
        bindString(10, ItemReason.NONE.name)
        return executeInsert() != -1L
    }

    // endregion

    internal companion object {
        /** Invalidation key meaning "the job list changed". */
        const val ALL_JOBS: Long = -1L

        private val RETRYABLE = ItemStatus.entries.filter { it.isRetryable }
    }
}

/** URI whose persisted grant a source holds. */
internal val SelectedSource.grantUri: String
    get() = when (this) {
        is SelectedSource.Image -> uri
        is SelectedSource.Folder -> treeUri
    }

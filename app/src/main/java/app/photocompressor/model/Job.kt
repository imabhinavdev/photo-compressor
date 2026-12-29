package app.photocompressor.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * CONTRACT FILE: job / item state shared by jobs, UI and storage. Do not change names or signatures.
 */

@Serializable
enum class JobKind { SINGLE, BATCH }

/** A user selection that becomes job items. Folders are enumerated by the worker (SCANNING state). */
@Serializable
sealed interface SelectedSource {
    /** A single photo or video (see JobSettings.video) chosen via Photo Picker or Storage Access Framework. */
    @Serializable @SerialName("image")
    data class Image(
        val uri: String,
        val displayName: String,
        val sizeBytes: Long?,
        val mimeType: String?,
    ) : SelectedSource

    /** An SAF tree chosen with OpenDocumentTree. Eligible images are enumerated at job start. */
    @Serializable @SerialName("folder")
    data class Folder(
        val treeUri: String,
        val displayName: String,
        val includeSubfolders: Boolean = false,
    ) : SelectedSource
}

enum class JobStatus {
    /** Created, worker not yet running. */
    QUEUED,

    /** Enumerating folder sources. */
    SCANNING,
    RUNNING,

    /** Stopped by the app because free space is too low; user may Resume after freeing space. */
    PAUSED_LOW_STORAGE,

    /** Stopped by Android (process death, FGS timeout, constraints) before finishing; user may Resume. */
    INTERRUPTED,

    /** Canceled by the user; completed outputs are kept. Pending items are marked CANCELED. */
    CANCELED,

    /** Every item reached a terminal state. */
    COMPLETED;

    val isActive: Boolean get() = this == QUEUED || this == SCANNING || this == RUNNING
    val isResumable: Boolean get() = this == PAUSED_LOW_STORAGE || this == INTERRUPTED
}

enum class ItemStatus {
    PENDING,
    PROCESSING,

    /** A smaller copy was saved (SaveMode.COPY), or a new-format file was saved in REPLACE mode. */
    COMPRESSED,

    /** The original was replaced in place (REPLACE mode, same format). */
    REPLACED,

    /** Nothing suitable/smaller could be produced ("already optimized") or item intentionally not processed. */
    SKIPPED,

    /** A manual size target could not be met. outputUri set only if TargetUnmetPolicy.SAVE_CLOSEST saved something. */
    TARGET_NOT_MET,

    /** REPLACE mode only: compression succeeded but the original could not be safely replaced; original kept. */
    NOT_REPLACED,
    FAILED,
    CANCELED;

    val isTerminal: Boolean get() = this != PENDING && this != PROCESSING

    /** Items a "Retry" action may re-queue. */
    val isRetryable: Boolean get() = this == FAILED || this == TARGET_NOT_MET || this == NOT_REPLACED || this == CANCELED
}

/** Machine-readable reason accompanying SKIPPED / FAILED / TARGET_NOT_MET / NOT_REPLACED. */
enum class ItemReason {
    NONE,
    ALREADY_OPTIMIZED,
    UNSUPPORTED_FORMAT,
    ANIMATED_NOT_SUPPORTED,
    CORRUPT,
    TOO_LARGE,
    ACCESS_DENIED,
    NOT_AVAILABLE_OFFLINE,
    FORMAT_UNAVAILABLE,
    TARGET_UNREACHABLE,
    INSUFFICIENT_STORAGE,
    DESTINATION_UNAVAILABLE,
    REPLACE_NOT_SUPPORTED,
    REPLACE_PERMISSION_DENIED,
    NOT_SMALLER,
    OUT_OF_MEMORY,
    UNKNOWN,
}

/** One row of a job. Sizes are actual byte counts. Dimensions are visual (orientation-applied). */
data class JobItem(
    val id: Long,
    val jobId: Long,
    val position: Int,
    val sourceUri: String,
    val displayName: String,
    val mimeType: String?,
    val originalBytes: Long?,
    val originalWidth: Int?,
    val originalHeight: Int?,
    val originalFormat: MediaContainer?,
    val status: ItemStatus,
    val reason: ItemReason,
    /** Human-readable message (error details, notes about conversions or metadata limitations). */
    val message: String?,
    val outputUri: String?,
    val outputDisplayName: String?,
    /** Human-readable location, e.g. "Pictures/Compressed Photos" or the folder name. */
    val outputLocation: String?,
    val outputBytes: Long?,
    val outputWidth: Int?,
    val outputHeight: Int?,
    val outputFormat: MediaContainer?,
    /** Bytes actually freed on the device (only for REPLACED items or originals deleted after conversion). */
    val freedBytes: Long,
    /** REPLACE mode + format changed: new file saved, original awaits explicit user-confirmed deletion. */
    val originalDeletionPending: Boolean,
    val attempts: Int,
)

/** Aggregate view of a job for progress / summary screens and notifications. */
data class JobSnapshot(
    val jobId: Long,
    val kind: JobKind,
    val status: JobStatus,
    val settings: JobSettings,
    val createdAtMillis: Long,
    /** Total items known so far (grows while SCANNING). */
    val total: Int,
    val pending: Int,
    val processing: Int,
    val compressed: Int,
    val replaced: Int,
    val skipped: Int,
    val targetNotMet: Int,
    val notReplaced: Int,
    val failed: Int,
    val canceled: Int,
    /** Display name of the item currently being processed, or folder being scanned. */
    val currentItemName: String?,
    /** Sum of original bytes of items with a saved output (COMPRESSED/REPLACED/TARGET_NOT_MET with output). */
    val comparableOriginalBytes: Long,
    /** Sum of output bytes of the same items. */
    val comparableOutputBytes: Long,
    /** Bytes actually freed (replaced originals + confirmed deletions of converted originals). */
    val freedBytes: Long,
    /** Count of converted originals awaiting user-confirmed deletion. */
    val pendingOriginalDeletions: Int,
    /** Human-readable explanation for PAUSED_LOW_STORAGE / INTERRUPTED / failures at job level. */
    val statusMessage: String?,
) {
    val processed: Int get() = total - pending - processing
    val potentialSavedBytes: Long get() = Savings.bytesSaved(comparableOriginalBytes, comparableOutputBytes)
    val reductionPercent: Double get() = Savings.reductionPercent(comparableOriginalBytes, comparableOutputBytes)
}

/** Savings arithmetic from the spec, on actual bytes. */
object Savings {
    /** original - compressed (may be negative for non-Smart conversions; callers decide how to show it). */
    fun bytesSaved(original: Long, compressed: Long): Long = original - compressed

    /** bytesSaved / original * 100; 0.0 when original <= 0. */
    fun reductionPercent(original: Long, compressed: Long): Double =
        if (original <= 0L) 0.0 else (original - compressed).toDouble() / original.toDouble() * 100.0
}

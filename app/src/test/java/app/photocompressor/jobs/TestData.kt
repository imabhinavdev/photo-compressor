package app.photocompressor.jobs

import app.photocompressor.engine.EncodedOutput
import app.photocompressor.engine.ImageInfo
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.ItemReason
import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobItem
import java.io.File

internal fun info(
    format: ImageFormat = ImageFormat.JPEG,
    sizeBytes: Long = 1_000_000,
    width: Int = 4000,
    height: Int = 3000,
) = ImageInfo(
    format = format,
    sizeBytes = sizeBytes,
    storedWidth = width,
    storedHeight = height,
    width = width,
    height = height,
    exifOrientation = 1,
    hasAlpha = false,
    isAnimated = false,
    isLosslessWebp = null,
    estimatedJpegQuality = 92,
    isWideGamutOrHdr = false,
    colorSpaceName = "sRGB",
    hasExif = true,
)

internal fun output(
    format: ImageFormat = ImageFormat.JPEG,
    sizeBytes: Long = 400_000,
    width: Int = 4000,
    height: Int = 3000,
    notes: List<String> = emptyList(),
) = EncodedOutput(
    file = File("out.${format.extension}"),
    format = format,
    width = width,
    height = height,
    sizeBytes = sizeBytes,
    quality = 80,
    lossless = false,
    notes = notes,
)

internal fun item(
    id: Long,
    status: ItemStatus,
    originalBytes: Long? = 1_000,
    outputUri: String? = null,
    outputBytes: Long? = null,
    freedBytes: Long = 0,
    deletionPending: Boolean = false,
) = JobItem(
    id = id,
    jobId = 1,
    position = id.toInt(),
    sourceUri = "content://src/$id",
    displayName = "IMG_$id.jpg",
    mimeType = "image/jpeg",
    originalBytes = originalBytes,
    originalWidth = null,
    originalHeight = null,
    originalFormat = null,
    status = status,
    reason = ItemReason.NONE,
    message = null,
    outputUri = outputUri,
    outputDisplayName = null,
    outputLocation = null,
    outputBytes = outputBytes,
    outputWidth = null,
    outputHeight = null,
    outputFormat = null,
    freedBytes = freedBytes,
    originalDeletionPending = deletionPending,
    attempts = 0,
)

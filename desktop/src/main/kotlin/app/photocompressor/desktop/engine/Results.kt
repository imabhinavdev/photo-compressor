package app.photocompressor.desktop.engine

import app.photocompressor.model.ItemReason
import app.photocompressor.model.MediaContainer
import java.io.File

/** What is known about a source file once it has been read. Dimensions are as displayed. */
data class SourceInfo(val format: MediaContainer, val sizeBytes: Long, val width: Int, val height: Int, val durationMs: Long = 0)

sealed interface Result {
    /** [file] is a checked result in the work directory, waiting to be saved. */
    data class Compressed(
        val info: SourceInfo,
        val file: File,
        val format: MediaContainer,
        val width: Int,
        val height: Int,
        val notes: List<String>,
        /** Set when the result lacks something the original has, so the original must stay. */
        val keepOriginalReason: String? = null,
    ) : Result

    data class Skipped(val message: String) : Result
    data class Failed(val reason: ItemReason, val message: String) : Result
}

/** Smaller by at least 3% and 2 KB, the same rule as the Android app. */
internal fun isMeaningfullySmaller(size: Long, original: Long): Boolean =
    size <= original * 97 / 100 && original - size >= 2048

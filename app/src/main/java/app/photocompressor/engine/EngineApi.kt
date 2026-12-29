package app.photocompressor.engine

import android.net.Uri
import app.photocompressor.model.CompressionSettings
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.ItemReason
import app.photocompressor.model.MediaContainer
import app.photocompressor.model.OutputFormatChoice
import app.photocompressor.model.VideoFormat
import app.photocompressor.model.VideoSettings
import java.io.File

/*
 * CONTRACT FILE: public API of the compression engine. Do not change names or signatures.
 * The engine knows nothing about jobs, UI, MediaStore or SAF destinations: it reads a source URI and
 * produces a verified output file inside a caller-provided private work directory.
 */

/** A readable input image. [sizeBytes]/[mimeType] are hints from the provider and may be null/wrong. */
data class SourceImage(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long?,
    val mimeType: String?,
)

/** What saving and reporting need to know about a source, photo or video. Dimensions are visual. */
interface MediaInfo {
    val format: MediaContainer
    val sizeBytes: Long
    val width: Int
    val height: Int
}

/** Facts about a readable source video. */
data class VideoInfo(
    override val format: VideoFormat,
    override val sizeBytes: Long,
    override val width: Int,
    override val height: Int,
    val durationMs: Long,
    val hasAudio: Boolean,
) : MediaInfo

/** Facts about a decodable source image, determined from file content (not just extension/MIME). */
data class ImageInfo(
    override val format: ImageFormat,
    /** Actual byte size of the source (measured when the provider did not report it). */
    override val sizeBytes: Long,
    /** Stored (encoded) pixel dimensions, before EXIF orientation. */
    val storedWidth: Int,
    val storedHeight: Int,
    /** Visual dimensions after applying EXIF orientation. */
    override val width: Int,
    override val height: Int,
    /** EXIF orientation tag value (1..8), 1 when absent. */
    val exifOrientation: Int,
    val hasAlpha: Boolean,
    val isAnimated: Boolean,
    /** For WebP: true if the bitstream is VP8L (lossless). Null for other formats. */
    val isLosslessWebp: Boolean?,
    /** Estimated JPEG quality (1..100) from quantization tables, null if not JPEG/unknown. */
    val estimatedJpegQuality: Int?,
    /** True if the source looks wide-gamut/HDR/>8-bit (e.g. Display P3, BT.2020, 10-bit HEIF, gainmap). */
    val isWideGamutOrHdr: Boolean,
    /** Name of the color space reported by the decoder, if any. */
    val colorSpaceName: String?,
    val hasExif: Boolean,
) : MediaInfo

sealed interface InspectResult {
    data class Ok(val info: ImageInfo) : InspectResult
    data class Unsupported(val reason: ItemReason, val message: String) : InspectResult
}

/** Output produced by the engine: a fully written, decode-verified file in the work directory. */
data class EncodedOutput(
    val file: File,
    val format: MediaContainer,
    /** Visual output dimensions. */
    val width: Int,
    val height: Int,
    /** Final size of [file] in bytes, measured after metadata was written. */
    val sizeBytes: Long,
    /** Encoder quality used for lossy output, null for lossless. */
    val quality: Int?,
    val lossless: Boolean,
    /** User-facing notes: conversions, metadata limitations, transparency/HDR disclosures, quality warnings. */
    val notes: List<String>,
    /** Set when this output lacks something the original has, so it may only be saved as a copy. */
    val keepOriginalReason: String? = null,
)

sealed interface EngineResult {
    val info: MediaInfo?

    /** A smaller (or explicitly requested) output was produced. */
    data class Compressed(override val info: MediaInfo, val output: EncodedOutput) : EngineResult

    /** Nothing written. Typically ALREADY_OPTIMIZED (no suitable smaller result) — never a failure. */
    data class Skipped(override val info: MediaInfo, val reason: ItemReason, val message: String) : EngineResult

    /**
     * A manual size target could not be met. [closest] is the smallest acceptable attempt (or null if none was
     * smaller than the original). [targetBytes] is the per-photo byte target that was requested.
     */
    data class TargetNotMet(
        override val info: MediaInfo,
        val targetBytes: Long,
        val closest: EncodedOutput?,
        val message: String,
    ) : EngineResult

    data class Failed(override val info: MediaInfo?, val reason: ItemReason, val message: String) : EngineResult
}

interface CompressionEngine {
    /** Reads only headers/metadata (cheap). Used by the UI for single-photo details and by the engine itself. */
    suspend fun inspect(source: SourceImage): InspectResult

    /**
     * Compresses one image according to [settings]. Writes candidate/temporary files only inside [workDir]
     * and deletes every file except the returned output(s). Must be cooperative with coroutine cancellation
     * (check between candidate encodes) and must clean its temp files when cancelled or failing.
     * Never throws for per-image problems: those are returned as [EngineResult.Failed].
     * [onProgress] receives 0f..1f for the current image.
     */
    suspend fun compress(
        source: SourceImage,
        settings: CompressionSettings,
        workDir: File,
        onProgress: (Float) -> Unit = {},
    ): EngineResult
}

sealed interface VideoInspectResult {
    data class Ok(val info: VideoInfo) : VideoInspectResult
    data class Unsupported(val reason: ItemReason, val message: String) : VideoInspectResult
}

/** Video counterpart of [CompressionEngine], with the same work directory, cancellation and error rules. */
interface VideoEngine {
    /** False when only a software encoder exists, which makes compression very slow. */
    val hasFastEncoder: Boolean

    suspend fun inspect(source: SourceImage): VideoInspectResult

    suspend fun compress(
        source: SourceImage,
        settings: VideoSettings,
        workDir: File,
        /** True when the original will be replaced, which needs room for a backup of it. */
        replacing: Boolean = false,
        onProgress: (Float) -> Unit = {},
    ): EngineResult
}

/** What this device can encode/decode. Used by the UI to enable/disable options with an explanation. */
interface CodecCapabilities {
    val canDecodeHeic: Boolean
    val canEncodeHeic: Boolean

    /** True on API 30+ where WEBP_LOSSY / WEBP_LOSSLESS are distinct; on API 29 lossless is quality 100 of WEBP. */
    val hasExplicitWebpModes: Boolean

    fun canEncode(format: ImageFormat): Boolean

    /** Resolves a requested output choice for a given source format (ORIGINAL -> source format if encodable). */
    fun resolveOutputFormat(choice: OutputFormatChoice, source: ImageFormat): ImageFormat?
}

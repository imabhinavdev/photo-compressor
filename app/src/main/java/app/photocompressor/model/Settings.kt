package app.photocompressor.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * CONTRACT FILE: compression and save settings shared by UI, engine, storage and jobs.
 * Do not change names or signatures. All types are kotlinx.serialization-serializable because
 * job settings are persisted as JSON in the local job database and in DataStore.
 */

@Serializable
enum class Preset { HIGH_QUALITY, BALANCED, MAXIMUM }

/** Output format requested by the user. ORIGINAL = keep source format when possible (automatic). */
@Serializable
enum class OutputFormatChoice { ORIGINAL, JPEG, PNG, WEBP, HEIC }

@Serializable
enum class MetadataPolicy {
    /** Keep supported metadata (EXIF incl. camera/GPS) when the output format can carry it. */
    PRESERVE,

    /** Strip optional/personal metadata (EXIF, GPS, camera, XMP). Orientation is still honoured (baked into pixels). */
    REMOVE,
}

/** What to do with an item whose manual size target could not be met. */
@Serializable
enum class TargetUnmetPolicy {
    /** Do not save anything for the item; report TARGET_NOT_MET with the closest attainable size. */
    SKIP,

    /** Save the closest attainable result (only if smaller than the original), still reported as TARGET_NOT_MET. */
    SAVE_CLOSEST,
}

@Serializable
sealed interface ResizeSpec {
    /** Keep original pixel dimensions (default for every mode). */
    @Serializable @SerialName("none")
    data object None : ResizeSpec

    /** Scale both dimensions by [percent] (1..100; >100 only honoured if upscaling is allowed). */
    @Serializable @SerialName("percent")
    data class Percent(val percent: Int) : ResizeSpec

    /** Fit inside the box; null side = unconstrained. Aspect ratio is always preserved. */
    @Serializable @SerialName("max")
    data class MaxDimensions(val maxWidth: Int?, val maxHeight: Int?) : ResizeSpec

    /**
     * Explicit dimensions (in visual/display orientation). If [keepAspectRatio] the image is fitted inside
     * width x height preserving aspect ratio; otherwise it is stretched to exactly width x height.
     */
    @Serializable @SerialName("exact")
    data class Exact(val width: Int, val height: Int, val keepAspectRatio: Boolean = true) : ResizeSpec
}

@Serializable
sealed interface ManualObjective {
    /** Encoder quality 1..100 for lossy codecs. Ignored (with a note) for lossless outputs. */
    @Serializable @SerialName("quality")
    data class Quality(val percent: Int) : ManualObjective

    /** Maximum final file size in bytes (including metadata), per photo. */
    @Serializable @SerialName("target_size")
    data class TargetSize(val maxBytes: Long) : ManualObjective

    /** Desired reduction relative to each original file size, 1..99 percent. */
    @Serializable @SerialName("reduction")
    data class Reduction(val percent: Int) : ManualObjective
}

@Serializable
sealed interface CompressionMode {
    /** Per-photo analysis, perceptual-quality guarded, never increases size, never resizes on its own. */
    @Serializable @SerialName("smart")
    data object SmartAuto : CompressionMode

    @Serializable @SerialName("preset")
    data class PresetMode(val preset: Preset) : CompressionMode

    @Serializable @SerialName("manual")
    data class Manual(val objective: ManualObjective) : CompressionMode
}

@Serializable
data class CompressionSettings(
    val mode: CompressionMode = CompressionMode.SmartAuto,
    val outputFormat: OutputFormatChoice = OutputFormatChoice.ORIGINAL,
    val resize: ResizeSpec = ResizeSpec.None,
    val allowUpscale: Boolean = false,
    val metadata: MetadataPolicy = MetadataPolicy.REMOVE,
    val targetUnmet: TargetUnmetPolicy = TargetUnmetPolicy.SKIP,
    /**
     * Smart Auto / presets only, and only while [resize] is [ResizeSpec.None]: scale very large photos down to a
     * screen-friendly size (long side 1600 px for Smart Auto, aspect ratio preserved) for much smaller files. User-visible switch,
     * on by default; turn off to always keep the original resolution.
     */
    val smartResize: Boolean = true,
)

@Serializable
sealed interface SaveDestination {
    /** Shared gallery album Pictures/[ALBUM_NAME] via MediaStore. */
    @Serializable @SerialName("album")
    data object Album : SaveDestination

    /** A user-chosen SAF tree (persisted permission). [displayName] is for UI only. */
    @Serializable @SerialName("folder")
    data class Folder(val treeUri: String, val displayName: String) : SaveDestination

    companion object {
        const val ALBUM_NAME = "Compressed Photos"

        /** Album used instead of [ALBUM_NAME] by video jobs, under Movies/. */
        const val VIDEO_ALBUM_NAME = "Compressed Videos"
    }
}

@Serializable
enum class SaveMode {
    /** Default and the only mode ever persisted as a default: originals untouched. */
    COPY,

    /** Replace originals (explicit per-job opt-in + confirmation; never a persisted default). */
    REPLACE,
}

@Serializable
data class SaveSettings(
    val mode: SaveMode = SaveMode.COPY,
    /** Where copies go. In REPLACE mode, used as the fallback location for format-changed outputs. */
    val destination: SaveDestination = SaveDestination.Album,
)

/** Largest allowed short side of the output, in pixels. Videos are never enlarged. */
@Serializable
enum class VideoResolution(val shortSide: Int?) { ORIGINAL(null), P1080(1080), P720(720), P480(480) }

@Serializable
data class VideoSettings(
    val preset: Preset = Preset.BALANCED,
    val maxResolution: VideoResolution = VideoResolution.ORIGINAL,
    val removeAudio: Boolean = false,
)

@Serializable
data class JobSettings(
    val compression: CompressionSettings = CompressionSettings(),
    val save: SaveSettings = SaveSettings(),
    /** Non-null makes this a video job; [compression] is then ignored. Absent in jobs stored by older versions. */
    val video: VideoSettings? = null,
) {
    val isVideo: Boolean get() = video != null
}

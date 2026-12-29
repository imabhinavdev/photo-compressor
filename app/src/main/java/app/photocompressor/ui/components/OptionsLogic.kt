package app.photocompressor.ui.components

import app.photocompressor.engine.android.SmartThresholds
import app.photocompressor.model.CompressionMode
import app.photocompressor.model.CompressionSettings
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.ManualObjective
import app.photocompressor.model.OutputFormatChoice
import app.photocompressor.model.Preset
import app.photocompressor.model.ResizeSpec
import java.math.BigDecimal
import java.math.RoundingMode

/*
 * Pure decision/validation helpers for the options UI (no Android or Compose dependencies; unit-tested).
 */

internal enum class SizeUnit(val bytes: Long) { KB(1024L), MB(1024L * 1024L) }

internal sealed interface TargetSizeInput {
    data class Valid(val bytes: Long) : TargetSizeInput
    data object Empty : TargetSizeInput
    data object NotANumber : TargetSizeInput
    data object OutOfRange : TargetSizeInput
}

internal object OptionsLogic {
    /** Smallest / largest per-photo target we accept (1 KB .. 1024 MB). */
    const val MIN_TARGET_BYTES: Long = 1024L
    const val MAX_TARGET_BYTES: Long = 1024L * 1024L * 1024L

    const val DEFAULT_QUALITY = 80
    const val LOW_QUALITY_THRESHOLD = 60
    const val HIGH_QUALITY_THRESHOLD = 85
    const val DEFAULT_TARGET_BYTES: Long = 500L * 1024L
    const val DEFAULT_REDUCTION = 50
    const val MIN_REDUCTION = 5
    const val MAX_REDUCTION = 95

    const val DEFAULT_RESIZE_PERCENT = 50
    const val MIN_RESIZE_PERCENT = 5
    const val DEFAULT_MAX_SIDE = 2048
    const val DEFAULT_EXACT_WIDTH = 1920
    const val DEFAULT_EXACT_HEIGHT = 1080

    /** Upper bound for typed pixel dimensions; far above any camera output, guards against typos. */
    const val MAX_DIMENSION = 50_000

    val DEFAULT_PRESET = Preset.BALANCED

    /** Accepts "1.5", "1,5", " 200 ". Returns the per-photo byte target or why it is invalid. */
    fun parseTargetSize(text: String, unit: SizeUnit): TargetSizeInput {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return TargetSizeInput.Empty
        val number = trimmed.replace(',', '.').toBigDecimalOrNull() ?: return TargetSizeInput.NotANumber
        if (number.signum() <= 0) return TargetSizeInput.OutOfRange
        val bytes = number.multiply(BigDecimal.valueOf(unit.bytes)).setScale(0, RoundingMode.HALF_UP)
        if (bytes < BigDecimal.valueOf(MIN_TARGET_BYTES) || bytes > BigDecimal.valueOf(MAX_TARGET_BYTES)) {
            return TargetSizeInput.OutOfRange
        }
        return TargetSizeInput.Valid(bytes.toLong())
    }

    /** Chooses a natural unit for showing [bytes] in the target field (MB from 1 MB up), up to 2 decimals. */
    fun formatTargetSize(bytes: Long): Pair<String, SizeUnit> {
        val unit = if (bytes >= SizeUnit.MB.bytes) SizeUnit.MB else SizeUnit.KB
        return formatInUnit(bytes, unit) to unit
    }

    fun formatInUnit(bytes: Long, unit: SizeUnit): String =
        BigDecimal.valueOf(bytes)
            .divide(BigDecimal.valueOf(unit.bytes), 2, RoundingMode.HALF_UP)
            .stripTrailingZeros()
            .toPlainString()

    /** Parses a positive pixel dimension, or null if blank/invalid/out of range. */
    fun parseDimension(text: String): Int? =
        text.trim().toIntOrNull()?.takeIf { it in 1..MAX_DIMENSION }

    /**
     * Whether the manual quality/size controls can apply.
     * PNG output is lossless (no quality knob, no arbitrary size target). With ORIGINAL output, PNG sources
     * stay PNG, so the controls do not apply when every selected photo is PNG and apply only partly when some are.
     */
    fun lossyControls(outputFormat: OutputFormatChoice, sourceFormats: Set<ImageFormat>): LossyControls = when {
        outputFormat == OutputFormatChoice.PNG -> LossyControls.UNAVAILABLE_PNG_OUTPUT
        outputFormat != OutputFormatChoice.ORIGINAL -> LossyControls.AVAILABLE
        sourceFormats.isNotEmpty() && sourceFormats.all { it == ImageFormat.PNG } ->
            LossyControls.UNAVAILABLE_PNG_SOURCES
        ImageFormat.PNG in sourceFormats -> LossyControls.PARTIAL_SOME_PNG
        else -> LossyControls.AVAILABLE
    }

    /**
     * True when the chosen output can't store transparency and some sources may have it (PNG/WebP sources, or
     * unknown sources).
     */
    fun mayLoseTransparency(outputFormat: OutputFormatChoice, sourceFormats: Set<ImageFormat>): Boolean {
        val dropsAlpha = outputFormat == OutputFormatChoice.JPEG || outputFormat == OutputFormatChoice.HEIC
        return dropsAlpha && (sourceFormats.isEmpty() || sourceFormats.any { it.supportsAlpha })
    }

    /** HEIC photos kept in their own format can't be re-encoded without a HEIC encoder. */
    fun heicSourcesBlocked(
        outputFormat: OutputFormatChoice,
        sourceFormats: Set<ImageFormat>,
        canEncodeHeic: Boolean?,
    ): Boolean = canEncodeHeic == false && ImageFormat.HEIC in sourceFormats &&
        outputFormat == OutputFormatChoice.ORIGINAL

    /** Long side large photos are reduced to when the size is left automatic; null in Manual mode, which never does. */
    fun autoLongSide(mode: CompressionMode): Int? = when (mode) {
        CompressionMode.SmartAuto -> SmartThresholds.SMART_LONG_SIDE
        is CompressionMode.PresetMode -> SmartThresholds.longSideFor(mode.preset)
        is CompressionMode.Manual -> null
    }

    fun isAutoResize(compression: CompressionSettings): Boolean =
        compression.smartResize && compression.resize == ResizeSpec.None && autoLongSide(compression.mode) != null

    fun modeKind(mode: CompressionMode): ModeKind = when (mode) {
        CompressionMode.SmartAuto -> ModeKind.SMART
        is CompressionMode.PresetMode -> ModeKind.PRESET
        is CompressionMode.Manual -> ModeKind.MANUAL
    }

    fun objectiveKind(objective: ManualObjective): ObjectiveKind = when (objective) {
        is ManualObjective.Quality -> ObjectiveKind.QUALITY
        is ManualObjective.TargetSize -> ObjectiveKind.TARGET_SIZE
        is ManualObjective.Reduction -> ObjectiveKind.REDUCTION
    }

    fun resizeKind(spec: ResizeSpec): ResizeKind = when (spec) {
        ResizeSpec.None -> ResizeKind.NONE
        is ResizeSpec.Percent -> ResizeKind.PERCENT
        is ResizeSpec.MaxDimensions -> ResizeKind.MAX
        is ResizeSpec.Exact -> ResizeKind.EXACT
    }

    fun qualityLevel(percent: Int): QualityLevel = when {
        percent < LOW_QUALITY_THRESHOLD -> QualityLevel.LOW
        percent < HIGH_QUALITY_THRESHOLD -> QualityLevel.MEDIUM
        else -> QualityLevel.HIGH
    }
}

internal enum class LossyControls { AVAILABLE, PARTIAL_SOME_PNG, UNAVAILABLE_PNG_OUTPUT, UNAVAILABLE_PNG_SOURCES }

internal enum class ModeKind { SMART, PRESET, MANUAL }

internal enum class ObjectiveKind { QUALITY, TARGET_SIZE, REDUCTION }

internal enum class ResizeKind { NONE, PERCENT, MAX, EXACT }

internal enum class QualityLevel { LOW, MEDIUM, HIGH }

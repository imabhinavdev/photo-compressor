package app.photocompressor.ui.components

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.JobSettings
import java.util.Locale
import kotlin.math.abs

/*
 * CONTRACT FILE (owned by the app-shell UI module; used by setup/job screens). Keep signatures; implement bodies.
 * Implementations may live in other files of this package; these declarations must remain the public entry points.
 */

/**
 * Full options editor for one job: mode (Smart Auto / Preset / Manual), preset choice, manual objective
 * (quality slider | target size KB/MB | reduction %; mutually exclusive), resize (keep / percent / max box /
 * exact, keep-aspect, no-upscale default), output format (Original/automatic, JPEG, PNG, WebP, HEIC — HEIC
 * disabled with explanation when !capabilities.canEncodeHeic; quality/size controls disabled with an
 * explanation when the chosen output is lossless PNG), metadata (preserve/remove), target-unmet policy,
 * save mode (copy default / replace originals — opt-in, explained), and destination (album or custom folder
 * picked with OpenDocumentTree + persisted grant).
 * [sourceFormats] = formats of the selected photos (empty when unknown) used to tailor explanations.
 */
@Composable
fun CompressionOptionsPanel(
    settings: JobSettings,
    onSettingsChange: (JobSettings) -> Unit,
    capabilities: CodecCapabilities,
    sourceFormats: Set<ImageFormat>,
    isBatch: Boolean,
    modifier: Modifier = Modifier,
    showSaveOptions: Boolean = true,
) {
    CompressionOptionsPanelImpl(
        settings = settings,
        onSettingsChange = onSettingsChange,
        capabilities = capabilities,
        sourceFormats = sourceFormats,
        isBatch = isBatch,
        modifier = modifier,
        showSaveOptions = showSaveOptions,
    )
}

/**
 * Final confirmation before starting a REPLACE job: explains that replacing can permanently discard original
 * quality/metadata, shows [count] originals, and that converted-format originals need a further confirmation.
 */
@Composable
fun ReplaceConfirmDialog(count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    ReplaceConfirmDialogImpl(count = count, onConfirm = onConfirm, onDismiss = onDismiss)
}

/**
 * Asynchronously loads a display-sized, orientation-correct thumbnail for a content URI (off the main thread,
 * small in-memory LRU cache), with a neutral placeholder and an error icon on failure.
 */
@Composable
fun UriThumbnail(uri: Uri?, contentDescription: String?, modifier: Modifier = Modifier, targetSizePx: Int = 256) {
    UriThumbnailImpl(uri = uri, contentDescription = contentDescription, modifier = modifier, targetSizePx = targetSizePx)
}

/** Human-readable formatting helpers shared across screens. */
object Fmt {
    /** 1536 -> "1.5 KB"; 1048576 -> "1.0 MB" (1024-based, one decimal; bytes < 1024 -> "512 B"). Negative keeps sign. */
    fun bytes(bytes: Long): String {
        val sign = if (bytes < 0) "-" else ""
        // Work in Double so Long.MIN_VALUE cannot overflow when taking the magnitude.
        var value = abs(bytes.toDouble())
        if (value < 1024.0) return "$sign${value.toLong()} B"
        var unit = 0
        value /= 1024.0
        // Promote when one-decimal rounding would print "1024.0 KB" instead of "1.0 MB".
        while (value >= 1023.95 && unit < BYTE_UNITS.lastIndex) {
            value /= 1024.0
            unit++
        }
        return sign + String.format(Locale.getDefault(), "%.1f %s", value, BYTE_UNITS[unit])
    }

    private val BYTE_UNITS = arrayOf("KB", "MB", "GB", "TB", "PB")

    /** 12.345 -> "12.3%". */
    fun percent(value: Double): String = String.format(Locale.getDefault(), "%.1f%%", value)

    /** 4032 x 3024 -> "4032 × 3024". */
    fun dimensions(width: Int?, height: Int?): String =
        if (width == null || height == null) "Unknown" else "$width × $height"
}

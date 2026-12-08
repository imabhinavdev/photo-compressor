package app.photocompressor.ui.components

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.JobSettings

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
): Unit = TODO()

/**
 * Final confirmation before starting a REPLACE job: explains that replacing can permanently discard original
 * quality/metadata, shows [count] originals, and that converted-format originals need a further confirmation.
 */
@Composable
fun ReplaceConfirmDialog(count: Int, onConfirm: () -> Unit, onDismiss: () -> Unit): Unit = TODO()

/**
 * Asynchronously loads a display-sized, orientation-correct thumbnail for a content URI (off the main thread,
 * small in-memory LRU cache), with a neutral placeholder and an error icon on failure.
 */
@Composable
fun UriThumbnail(uri: Uri?, contentDescription: String?, modifier: Modifier = Modifier, targetSizePx: Int = 256): Unit = TODO()

/** Human-readable formatting helpers shared across screens. */
object Fmt {
    /** 1536 -> "1.5 KB"; 1048576 -> "1.0 MB" (1024-based, one decimal; bytes < 1024 -> "512 B"). Negative keeps sign. */
    fun bytes(bytes: Long): String = TODO()

    /** 12.345 -> "12.3%". */
    fun percent(value: Double): String = TODO()

    /** 4032 x 3024 -> "4032 × 3024". */
    fun dimensions(width: Int?, height: Int?): String = TODO()
}

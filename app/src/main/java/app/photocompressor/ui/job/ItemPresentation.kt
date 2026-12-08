package app.photocompressor.ui.job

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.HourglassEmpty
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.model.ItemReason
import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobItem

@StringRes
fun ItemStatus.labelRes(): Int = when (this) {
    ItemStatus.PENDING -> R.string.flows_status_pending
    ItemStatus.PROCESSING -> R.string.flows_status_processing
    ItemStatus.COMPRESSED -> R.string.flows_status_compressed
    ItemStatus.REPLACED -> R.string.flows_status_replaced
    ItemStatus.SKIPPED -> R.string.flows_status_skipped
    ItemStatus.TARGET_NOT_MET -> R.string.flows_status_target_not_met
    ItemStatus.NOT_REPLACED -> R.string.flows_status_not_replaced
    ItemStatus.FAILED -> R.string.flows_status_failed
    ItemStatus.CANCELED -> R.string.flows_status_canceled
}

@StringRes
fun ItemFilter.labelRes(): Int = when (this) {
    ItemFilter.ALL -> R.string.flows_filter_all
    ItemFilter.DONE -> R.string.flows_filter_done
    ItemFilter.SKIPPED -> R.string.flows_filter_skipped
    ItemFilter.TARGET_NOT_MET -> R.string.flows_filter_target_not_met
    ItemFilter.NOT_REPLACED -> R.string.flows_filter_not_replaced
    ItemFilter.FAILED -> R.string.flows_filter_failed
    ItemFilter.CANCELED -> R.string.flows_filter_canceled
    ItemFilter.IN_PROGRESS -> R.string.flows_filter_in_progress
}

/** Generic explanation used when the pipeline gave no message for [this] reason. */
@StringRes
fun ItemReason.fallbackRes(): Int = when (this) {
    ItemReason.NONE, ItemReason.UNKNOWN -> R.string.flows_reason_unknown
    ItemReason.ALREADY_OPTIMIZED -> R.string.flows_reason_already_optimized
    ItemReason.UNSUPPORTED_FORMAT -> R.string.flows_reason_unsupported
    ItemReason.ANIMATED_NOT_SUPPORTED -> R.string.flows_reason_animated
    ItemReason.CORRUPT -> R.string.flows_reason_corrupt
    ItemReason.TOO_LARGE -> R.string.flows_reason_too_large
    ItemReason.ACCESS_DENIED -> R.string.flows_reason_access_denied
    ItemReason.NOT_AVAILABLE_OFFLINE -> R.string.flows_reason_offline
    ItemReason.FORMAT_UNAVAILABLE -> R.string.flows_reason_format_unavailable
    ItemReason.TARGET_UNREACHABLE -> R.string.flows_reason_target_unreachable
    ItemReason.INSUFFICIENT_STORAGE -> R.string.flows_reason_storage
    ItemReason.DESTINATION_UNAVAILABLE -> R.string.flows_reason_destination
    ItemReason.REPLACE_NOT_SUPPORTED -> R.string.flows_reason_replace_not_supported
    ItemReason.REPLACE_PERMISSION_DENIED -> R.string.flows_reason_replace_denied
    ItemReason.NOT_SMALLER -> R.string.flows_reason_not_smaller
    ItemReason.OUT_OF_MEMORY -> R.string.flows_reason_out_of_memory
}

/** What the user can do about [this] reason, or null when there is nothing useful to suggest. */
@StringRes
fun ItemReason.suggestionRes(): Int? = when (this) {
    ItemReason.TARGET_UNREACHABLE -> R.string.flows_suggest_target
    ItemReason.TOO_LARGE, ItemReason.OUT_OF_MEMORY -> R.string.flows_suggest_resize
    ItemReason.ACCESS_DENIED -> R.string.flows_suggest_reselect
    ItemReason.NOT_AVAILABLE_OFFLINE -> R.string.flows_suggest_offline
    ItemReason.FORMAT_UNAVAILABLE -> R.string.flows_suggest_format
    ItemReason.INSUFFICIENT_STORAGE -> R.string.flows_suggest_storage
    ItemReason.DESTINATION_UNAVAILABLE -> R.string.flows_suggest_destination
    ItemReason.REPLACE_NOT_SUPPORTED, ItemReason.REPLACE_PERMISSION_DENIED -> R.string.flows_suggest_copy
    ItemReason.NOT_SMALLER -> R.string.flows_suggest_not_smaller
    ItemReason.UNSUPPORTED_FORMAT, ItemReason.ANIMATED_NOT_SUPPORTED, ItemReason.CORRUPT -> R.string.flows_suggest_other_photo
    ItemReason.NONE, ItemReason.UNKNOWN, ItemReason.ALREADY_OPTIMIZED -> null
}

/** The item's own message when present, otherwise a generic explanation of its reason. */
@Composable
fun JobItem.reasonText(): String = message?.takeIf { it.isNotBlank() } ?: stringResource(reason.fallbackRes())

private data class ChipStyle(val icon: ImageVector, val container: Color, val content: Color)

@Composable
private fun ItemStatus.chipStyle(): ChipStyle {
    val c = MaterialTheme.colorScheme
    return when (this) {
        ItemStatus.COMPRESSED, ItemStatus.REPLACED -> ChipStyle(Icons.Outlined.CheckCircle, c.primaryContainer, c.onPrimaryContainer)
        ItemStatus.SKIPPED -> ChipStyle(Icons.Outlined.Info, c.secondaryContainer, c.onSecondaryContainer)
        ItemStatus.TARGET_NOT_MET, ItemStatus.NOT_REPLACED ->
            ChipStyle(Icons.Outlined.WarningAmber, c.tertiaryContainer, c.onTertiaryContainer)
        ItemStatus.FAILED -> ChipStyle(Icons.Outlined.ErrorOutline, c.errorContainer, c.onErrorContainer)
        ItemStatus.CANCELED -> ChipStyle(Icons.Outlined.Block, c.surfaceVariant, c.onSurfaceVariant)
        ItemStatus.PENDING -> ChipStyle(Icons.Outlined.HourglassEmpty, c.surfaceVariant, c.onSurfaceVariant)
        ItemStatus.PROCESSING -> ChipStyle(Icons.Outlined.Sync, c.surfaceVariant, c.onSurfaceVariant)
    }
}

/** Status shown with icon + text (never color alone). */
@Composable
fun StatusChip(status: ItemStatus, modifier: Modifier = Modifier) {
    val style = status.chipStyle()
    Surface(color = style.container, contentColor = style.content, shape = RoundedCornerShape(8.dp), modifier = modifier) {
        Row(
            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(style.icon, contentDescription = null, modifier = Modifier.size(14.dp))
            Text(stringResource(status.labelRes()), style = MaterialTheme.typography.labelMedium)
        }
    }
}


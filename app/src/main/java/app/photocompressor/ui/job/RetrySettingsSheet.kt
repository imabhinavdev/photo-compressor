package app.photocompressor.ui.job

import app.photocompressor.ui.video.VideoOptionsPanel
import app.photocompressor.mediaString
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.JobSettings
import app.photocompressor.ui.components.CompressionOptionsPanel

/**
 * Lets the user change compression options and retry a photo that failed or missed its target. Save options
 * are hidden: the retry keeps the job's save mode and destination.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RetrySettingsSheet(
    settings: JobSettings,
    capabilities: CodecCapabilities,
    sourceFormats: Set<ImageFormat>,
    busy: Boolean,
    onSettingsChange: (JobSettings) -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(mediaString(R.string.flows_adjust_title), style = MaterialTheme.typography.titleLarge)
            if (settings.video != null) VideoOptionsPanel(settings.video, onChange = { onSettingsChange(settings.copy(video = it)) })
            else CompressionOptionsPanel(
                settings = settings,
                onSettingsChange = onSettingsChange,
                capabilities = capabilities,
                sourceFormats = sourceFormats,
                isBatch = false,
                showSaveOptions = false,
            )
            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onDismiss) { Text(mediaString(R.string.flows_cancel)) }
                Button(onClick = onRetry, enabled = !busy) { Text(mediaString(R.string.flows_retry_with_settings)) }
            }
        }
    }
}

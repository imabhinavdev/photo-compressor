package app.photocompressor.ui.job

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.photocompressor.R

/**
 * Inline warning shown in REPLACE mode when some selected photos came from the Photo Picker (read-only):
 * those originals will be kept unchanged. Offers switching the job to "save copies".
 */
@Composable
fun PickerReplaceWarning(pickerCount: Int, totalCount: Int, onSwitchToCopies: () -> Unit, modifier: Modifier = Modifier) {
    WarningCard(
        title = stringResource(R.string.flows_replace_picker_title),
        body = if (pickerCount >= totalCount) {
            pluralStringResource(R.plurals.flows_replace_picker_all, pickerCount, pickerCount)
        } else {
            pluralStringResource(R.plurals.flows_replace_picker_some, pickerCount, pickerCount)
        },
        actionLabel = stringResource(R.string.flows_replace_picker_switch),
        onAction = onSwitchToCopies,
        modifier = modifier,
    )
}

/** A tonal card with a warning icon, a short explanation and an optional single action. */
@Composable
fun WarningCard(
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.WarningAmber, contentDescription = null, modifier = Modifier.size(20.dp))
                Text(title, style = MaterialTheme.typography.titleSmall)
            }
            Text(body, style = MaterialTheme.typography.bodyMedium)
            if (actionLabel != null && onAction != null) {
                TextButton(onClick = onAction, modifier = Modifier.align(Alignment.End)) { Text(actionLabel) }
            }
        }
    }
}

package app.photocompressor.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.update.UpdateState

/** Small card on the home screen announcing a newer release; nothing when there is none. */
@Composable
fun UpdateBanner(state: UpdateState, onUpdate: () -> Unit, onDismiss: () -> Unit) {
    val update = when (state) {
        UpdateState.None -> return
        is UpdateState.Available -> state.update
        is UpdateState.Downloading -> state.update
        is UpdateState.ReadyToInstall -> state.update
        is UpdateState.Failed -> state.update
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        ),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.SystemUpdate, contentDescription = null, modifier = Modifier.size(24.dp))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.shell_update_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        when (state) {
                            is UpdateState.Downloading -> stringResource(R.string.shell_update_downloading)
                            is UpdateState.Failed -> stringResource(R.string.shell_update_failed)
                            else -> stringResource(R.string.shell_update_version, update.versionName)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
            if (state is UpdateState.Downloading) {
                val progress = state.progress
                if (progress != null) {
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) {
                    Text(stringResource(if (state is UpdateState.Downloading) R.string.shell_cancel else R.string.shell_update_later))
                }
                if (state !is UpdateState.Downloading) {
                    Spacer(Modifier.width(8.dp))
                    Button(onClick = onUpdate) {
                        Text(
                            stringResource(
                                when (state) {
                                    is UpdateState.ReadyToInstall -> R.string.shell_update_install
                                    is UpdateState.Failed -> R.string.shell_update_retry
                                    else -> R.string.shell_update_action
                                },
                            ),
                        )
                    }
                }
            }
        }
    }
}

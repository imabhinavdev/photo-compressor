package app.photocompressor.ui.home

import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.photocompressor.PhotoCompressorApp
import app.photocompressor.R
import app.photocompressor.update.UpdateState
import androidx.compose.ui.platform.LocalContext

/** CONTRACT (owned by the app-shell UI module). */
@Composable
fun HomeScreen(
    onCompressPhoto: () -> Unit,
    onCompressMultiple: () -> Unit,
    onCompressVideos: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenJob: (Long) -> Unit,
) {
    val viewModel: HomeViewModel = viewModel(factory = HomeViewModel.Factory)
    val recent by viewModel.recentJobs.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val currentOnOpenJob by rememberUpdatedState(onOpenJob)
    LaunchedEffect(viewModel) { viewModel.openJob.collect { currentOnOpenJob(it) } }
    val updater = PhotoCompressorApp.graph(LocalContext.current).updater
    val update by updater.state.collectAsStateWithLifecycle()

    HomeContent(
        recent = recent,
        state = state,
        update = update,
        onUpdate = updater::startUpdate,
        onDismissUpdate = updater::dismiss,
        onCompressPhoto = onCompressPhoto,
        onCompressMultiple = onCompressMultiple,
        onCompressVideos = onCompressVideos,
        onOpenSettings = onOpenSettings,
        onOpenJob = onOpenJob,
        onResume = viewModel::resume,
        onResumeErrorShown = viewModel::resumeErrorShown,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeContent(
    recent: HomeRecent,
    state: HomeUiState,
    update: UpdateState,
    onUpdate: () -> Unit,
    onDismissUpdate: () -> Unit,
    onCompressPhoto: () -> Unit,
    onCompressMultiple: () -> Unit,
    onCompressVideos: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenJob: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onResumeErrorShown: () -> Unit,
) {
    val snackbar = remember { SnackbarHostState() }
    val resumeError = stringResource(R.string.shell_home_resume_failed)
    LaunchedEffect(state.resumeFailed) {
        if (state.resumeFailed) {
            snackbar.showSnackbar(resumeError)
            onResumeErrorShown()
        }
    }
    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Outlined.Settings, contentDescription = stringResource(R.string.shell_settings_title))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    stringResource(R.string.shell_home_tagline),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp),
                )
                UpdateBanner(state = update, onUpdate = onUpdate, onDismiss = onDismissUpdate)
                PrimaryAction(
                    icon = Icons.Outlined.AddPhotoAlternate,
                    title = stringResource(R.string.shell_home_single),
                    description = stringResource(R.string.shell_home_single_desc),
                    onClick = onCompressPhoto,
                )
                PrimaryAction(
                    icon = Icons.Outlined.PhotoLibrary,
                    title = stringResource(R.string.shell_home_batch),
                    description = stringResource(R.string.shell_home_batch_desc),
                    onClick = onCompressMultiple,
                )
                PrimaryAction(
                    icon = Icons.Outlined.VideoLibrary,
                    title = stringResource(R.string.video_home),
                    description = stringResource(R.string.video_home_desc),
                    onClick = onCompressVideos,
                )
                if (!recent.isEmpty) {
                    RecentJobsCard(
                        recent = recent,
                        resuming = state.resuming,
                        onOpenJob = onOpenJob,
                        onResume = onResume,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
            Text(
                stringResource(R.string.shell_home_footer),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
            )
        }
    }
}

/** A large, full-width primary action with an icon, title and one-line description. */
@Composable
private fun PrimaryAction(icon: ImageVector, title: String, description: String, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 96.dp),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(56.dp),
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.padding(14.dp))
            }
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleLarge)
                Text(description, style = MaterialTheme.typography.bodyMedium)
            }
            Icon(Icons.AutoMirrored.Outlined.ArrowForward, contentDescription = null)
        }
    }
}


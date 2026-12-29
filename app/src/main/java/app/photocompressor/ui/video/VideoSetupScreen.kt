package app.photocompressor.ui.video

import android.net.Uri
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.photocompressor.LocalIsVideo
import app.photocompressor.PhotoCompressorApp
import app.photocompressor.R
import app.photocompressor.model.SaveMode
import app.photocompressor.ui.SharedVideoInbox
import app.photocompressor.ui.components.AddAction
import app.photocompressor.ui.components.EmptySelection
import app.photocompressor.ui.components.Fmt
import app.photocompressor.ui.components.InfoNote
import app.photocompressor.ui.components.NoteTone
import app.photocompressor.ui.components.ReplaceConfirmDialog
import app.photocompressor.ui.components.SELECTION_PREVIEW
import app.photocompressor.ui.components.SelectionHeader
import app.photocompressor.ui.components.UriThumbnail
import app.photocompressor.ui.job.PickerReplaceWarning
import app.photocompressor.ui.job.SnackbarMessages
import app.photocompressor.ui.job.rememberNotificationPermissionGate
import app.photocompressor.ui.job.tryLaunch
import kotlinx.coroutines.launch

/** Choose one or more videos and how to compress them, then start the job. */
@Composable
fun VideoSetupScreen(onBack: () -> Unit, onJobStarted: (Long) -> Unit) {
    CompositionLocalProvider(LocalIsVideo provides true) { VideoSetup(onBack, onJobStarted) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun VideoSetup(onBack: () -> Unit, onJobStarted: (Long) -> Unit) {
    val vm: VideoSetupViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val graph = PhotoCompressorApp.graph(this[APPLICATION_KEY]!!)
                VideoSetupViewModel(graph.videoEngine, graph.sourceResolver, graph.jobRepository, graph.settings, createSavedStateHandle())
            }
        },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val currentOnJobStarted by rememberUpdatedState(onJobStarted)
    SnackbarMessages(vm.messages, snackbar)
    LaunchedEffect(vm) { vm.jobStarted.collect { currentOnJobStarted(it) } }
    LaunchedEffect(vm) { SharedVideoInbox.pending.collect { if (it.isNotEmpty()) vm.add(SharedVideoInbox.take()) } }

    val onPicked = { uris: List<Uri> -> if (uris.isNotEmpty()) vm.add(uris) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(), onPicked)
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), onPicked)
    val launchError: () -> Unit = { scope.launch { snackbar.showSnackbar(resources.getString(R.string.video_no_picker)) } }
    val browse = { if (!files.tryLaunch(arrayOf("video/*"))) launchError() }
    val replacing = state.settings.save.mode == SaveMode.REPLACE
    val addVideos = {
        // Picker videos are read-only, so when originals should be replaced only files can be offered.
        if (replacing) {
            browse()
        } else if (!picker.tryLaunch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))) {
            launchError()
        }
    }

    var showAll by rememberSaveable { mutableStateOf(false) }
    var confirmReplace by rememberSaveable { mutableStateOf(false) }
    val start = rememberNotificationPermissionGate(onReady = vm::start)
    if (confirmReplace) {
        ReplaceConfirmDialog(
            count = state.usable.size,
            onConfirm = {
                confirmReplace = false
                start()
            },
            onDismiss = { confirmReplace = false },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.video_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.flows_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (state.entries.isNotEmpty()) {
                Surface(tonalElevation = 3.dp) {
                    Button(
                        onClick = { if (replacing) confirmReplace = true else start() },
                        enabled = state.canStart,
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).heightIn(min = 52.dp),
                    ) {
                        if (state.starting) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            val count = state.usable.size
                            Text(if (count == 0) stringResource(R.string.video_title) else pluralStringResource(R.plurals.video_start, count, count))
                        }
                    }
                }
            }
        },
    ) { padding ->
        val browseAction = AddAction(stringResource(R.string.flows_browse_files), Icons.Outlined.FolderOpen, browse)
        if (state.entries.isEmpty()) {
            EmptySelection(
                icon = Icons.Outlined.VideoLibrary,
                title = stringResource(R.string.video_empty_title),
                body = stringResource(R.string.video_empty),
                actions = listOf(AddAction(stringResource(R.string.video_add), Icons.Outlined.VideoLibrary, addVideos), browseAction),
                modifier = Modifier.padding(padding),
            )
            return@Scaffold
        }
        // Videos that can't be used come first, so the short list never hides them.
        val shown = if (showAll) state.entries else state.entries.sortedBy { it.problem == null }.take(SELECTION_PREVIEW)
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "header") {
                val count = state.entries.size
                SelectionHeader(
                    title = pluralStringResource(R.plurals.video_count, count, count),
                    subtitle = if (state.entries.any { it.isLoading }) stringResource(R.string.video_reading)
                    else stringResource(R.string.flows_batch_size_total, Fmt.bytes(state.usable.sumOf { it.info?.sizeBytes ?: 0L })),
                    addActions = listOf(AddAction(stringResource(R.string.video_add), Icons.Outlined.VideoLibrary, addVideos), browseAction),
                )
            }
            items(shown, key = { it.uri.toString() }, contentType = { "video" }) { entry ->
                VideoRow(entry, onRemove = { vm.remove(entry.uri) }, modifier = Modifier.animateItem())
            }
            if (state.entries.size > SELECTION_PREVIEW) {
                item(key = "show_all") {
                    TextButton(onClick = { showAll = !showAll }, contentPadding = PaddingValues(end = 12.dp)) {
                        Text(if (showAll) stringResource(R.string.flows_show_fewer) else stringResource(R.string.flows_show_all, state.entries.size))
                    }
                }
            }
            if (state.slowDevice) {
                item(key = "slow") { InfoNote(stringResource(R.string.video_slow_device), tone = NoteTone.WARNING) }
            }
            if (state.settingsLoaded) {
                item(key = "options") {
                    VideoSetupCard(state.settings, onChange = vm::updateSettings, isBatch = state.entries.size > 1)
                }
            }
            if (replacing && state.pickerCount > 0) {
                item(key = "picker_warning") {
                    PickerReplaceWarning(state.pickerCount, state.usable.size, onSwitchToCopies = vm::switchToCopies)
                }
            }
        }
    }
}

@Composable
private fun VideoRow(entry: VideoEntry, onRemove: () -> Unit, modifier: Modifier = Modifier) {
    val name = entry.source?.displayName.orEmpty()
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        UriThumbnail(entry.uri, contentDescription = null, modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val info = entry.info
            Text(
                when {
                    info != null -> stringResource(
                        R.string.video_facts,
                        Fmt.bytes(info.sizeBytes),
                        DateUtils.formatElapsedTime(info.durationMs / 1000),
                        Fmt.dimensions(info.width, info.height),
                    )
                    entry.problem != null -> entry.problem
                    else -> stringResource(R.string.video_reading)
                },
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.flows_batch_remove_item, name))
        }
    }
}

package app.photocompressor.ui.job

import androidx.compose.runtime.CompositionLocalProvider
import app.photocompressor.model.VideoFormat
import app.photocompressor.model.ImageFormat
import app.photocompressor.jobs.ItemProgress
import app.photocompressor.mediaRes
import app.photocompressor.LocalIsVideo
import app.photocompressor.mediaString
import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.photocompressor.PhotoCompressorApp
import app.photocompressor.R
import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobItem
import app.photocompressor.model.JobKind
import app.photocompressor.model.JobSnapshot
import app.photocompressor.model.JobStatus
import app.photocompressor.model.SaveDestination
import app.photocompressor.model.SaveMode
import app.photocompressor.model.TargetUnmetPolicy
import kotlinx.coroutines.launch

/**
 * CONTRACT (owned by the setup/job UI module): progress while active; single result or batch summary when done;
 * interrupted/paused state with Resume; cancel; retry; before/after comparison; open/share; pending deletions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JobScreen(jobId: Long, onBack: () -> Unit, onCompressAnother: (kind: JobKind, video: Boolean) -> Unit) {
    val vm: JobViewModel = viewModel(
        key = "job-$jobId",
        factory = viewModelFactory {
            initializer {
                val graph = PhotoCompressorApp.graph(this[APPLICATION_KEY]!!)
                JobViewModel(jobId, graph.jobRepository, graph.capabilities, createSavedStateHandle())
            }
        },
    )
    val load by vm.job.collectAsStateWithLifecycle()
    val isVideo = (load as? JobLoad.Present)?.snapshot?.settings?.isVideo == true
    CompositionLocalProvider(LocalIsVideo provides isVideo) {
        JobScreenContent(vm, load, onBack, onCompressAnother = { onCompressAnother(it, isVideo) })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun JobScreenContent(vm: JobViewModel, load: JobLoad, onBack: () -> Unit, onCompressAnother: (JobKind) -> Unit) {
    val itemProgress by vm.itemProgress.collectAsStateWithLifecycle()
    val itemsView by vm.items.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val selectedId by vm.selectedItemId.collectAsStateWithLifecycle()
    val retrySettings by vm.retrySettings.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val context = LocalContext.current
    SnackbarMessages(vm.messages, snackbarHostState)
    val snack: (Int) -> Unit = { res -> scope.launch { snackbarHostState.showSnackbar(resources.getString(res)) } }

    var showCancel by rememberSaveable { mutableStateOf(false) }
    var showDeleteConfirm by rememberSaveable { mutableStateOf(false) }

    val snapshot = (load as? JobLoad.Present)?.snapshot
    val actions = remember(vm, context, snapshot?.settings) {
        ItemActions(
            onOpen = { item -> openOutput(context, item, snack) },
            onShare = { item -> shareOutput(context, item, snack) },
            onRetry = { item -> vm.retry(listOf(item.id)) },
            onKeepClosest = { item -> snapshot?.let { vm.keepClosest(it.settings, listOf(item.id)) } },
            onSaveCopy = { item -> snapshot?.let { vm.saveCopiesInstead(it.settings, listOf(item.id)) } },
        )
    }

    if (showCancel) {
        CancelJobDialog(
            onConfirm = {
                showCancel = false
                vm.cancel()
            },
            onDismiss = { showCancel = false },
        )
    }
    if (showDeleteConfirm && snapshot != null) {
        ConfirmDeleteOriginalsDialog(
            count = snapshot.pendingOriginalDeletions,
            onConfirm = {
                showDeleteConfirm = false
                vm.confirmOriginalDeletions()
            },
            onDismiss = { showDeleteConfirm = false },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(mediaString(titleRes(snapshot))) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = mediaString(R.string.flows_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { padding ->
        val contentModifier = Modifier.padding(padding).fillMaxSize()
        when (val state = load) {
            JobLoad.Loading -> Box(contentModifier, contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            JobLoad.Missing -> MissingJob(onBack, contentModifier)
            is JobLoad.Present -> {
                val snap = state.snapshot
                val pendingCard: @Composable () -> Unit = {
                    if (snap.pendingOriginalDeletions > 0 && !snap.status.isActive) {
                        PendingDeletionCard(
                            count = snap.pendingOriginalDeletions,
                            busy = busy,
                            onDelete = { showDeleteConfirm = true },
                            onKeep = vm::keepOriginals,
                        )
                    }
                }
                if (snap.kind == JobKind.SINGLE) {
                    SingleJobBody(
                        snapshot = snap,
                        itemProgress = itemProgress,
                        item = itemsView.all.firstOrNull(),
                        busy = busy,
                        actions = actions,
                        pendingCard = pendingCard,
                        onCancel = { showCancel = true },
                        onResume = vm::resume,
                        onAdjustSettings = { vm.openRetryEditor(snap.settings) },
                        onCompressAnother = { onCompressAnother(JobKind.SINGLE) },
                        modifier = contentModifier,
                    )
                } else {
                    BatchJobBody(
                        snapshot = snap,
                        itemProgress = itemProgress,
                        view = itemsView,
                        busy = busy,
                        pendingCard = pendingCard,
                        onCancel = { showCancel = true },
                        onResume = vm::resume,
                        onRetryFailed = vm::retryFailed,
                        onSaveCopies = { vm.saveCopiesInstead(snap.settings) },
                        onKeepClosest = { vm.keepClosest(snap.settings) },
                        onOpenSaved = { openSavedLocation(context, snap, itemsView.all, snack) },
                        onDone = onBack,
                        onFilter = vm::setFilter,
                        onItemClick = { vm.selectItem(it.id) },
                        modifier = contentModifier,
                    )
                }

                val selected = selectedId?.let { id -> itemsView.all.firstOrNull { it.id == id } }
                if (selected != null) {
                    ItemDetailSheet(
                        item = selected,
                        snapshot = snap,
                        busy = busy || snap.status.isActive,
                        actions = actions,
                        onDismiss = { vm.selectItem(null) },
                    )
                }
                val editing = retrySettings
                val singleItem = itemsView.all.firstOrNull()
                if (editing != null && singleItem != null) {
                    RetrySettingsSheet(
                        settings = editing,
                        capabilities = vm.capabilities,
                        sourceFormats = setOfNotNull(singleItem.originalFormat as? ImageFormat),
                        busy = busy,
                        onSettingsChange = vm::updateRetrySettings,
                        onRetry = { vm.retryWithEditedSettings(listOf(singleItem.id)) },
                        onDismiss = vm::closeRetryEditor,
                    )
                }
            }
        }
    }
}

@StringRes
private fun titleRes(snapshot: JobSnapshot?): Int = when {
    snapshot == null -> R.string.flows_job_title
    snapshot.status.isActive -> R.string.flows_job_title_active
    snapshot.status == JobStatus.PAUSED_LOW_STORAGE -> R.string.flows_job_title_paused
    snapshot.status == JobStatus.INTERRUPTED -> R.string.flows_job_title_interrupted
    snapshot.kind == JobKind.SINGLE -> R.string.flows_job_title_result
    else -> R.string.flows_job_title_summary
}

@Composable
private fun MissingJob(onBack: () -> Unit, modifier: Modifier) {
    Column(
        modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Outlined.Info, contentDescription = null)
        Text(mediaString(R.string.flows_job_missing), style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onBack) { Text(mediaString(R.string.flows_back)) }
    }
}

@Composable
private fun SingleJobBody(
    snapshot: JobSnapshot,
    itemProgress: ItemProgress?,
    item: JobItem?,
    busy: Boolean,
    actions: ItemActions,
    pendingCard: @Composable () -> Unit,
    onCancel: () -> Unit,
    onResume: () -> Unit,
    onAdjustSettings: () -> Unit,
    onCompressAnother: () -> Unit,
    modifier: Modifier,
) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        when {
            snapshot.status.isActive -> ProgressHeader(snapshot, itemProgress, onCancel = onCancel, cancelEnabled = !busy)
            snapshot.status.isResumable -> ResumableCard(snapshot, busy, onResume = onResume, onStop = onCancel)
            // The job row and the item rows are separate flows, so the job can report "finished" a moment before
            // the item's final status arrives. Wait for it instead of rendering a still-PROCESSING item, which
            // would otherwise fall through to the generic "Couldn't compress this photo" card for a split second.
            item == null || !item.status.isTerminal ->
                Box(Modifier.padding(24.dp).align(Alignment.CenterHorizontally)) { CircularProgressIndicator() }
            else -> {
                pendingCard()
                SingleResultContent(
                    snapshot = snapshot,
                    item = item,
                    busy = busy,
                    actions = actions,
                    onAdjustSettings = onAdjustSettings,
                    onCompressAnother = onCompressAnother,
                )
            }
        }
    }
}

@Composable
private fun BatchJobBody(
    snapshot: JobSnapshot,
    itemProgress: ItemProgress?,
    view: ItemsView,
    busy: Boolean,
    pendingCard: @Composable () -> Unit,
    onCancel: () -> Unit,
    onResume: () -> Unit,
    onRetryFailed: () -> Unit,
    onSaveCopies: () -> Unit,
    onKeepClosest: () -> Unit,
    onOpenSaved: () -> Unit,
    onDone: () -> Unit,
    onFilter: (ItemFilter) -> Unit,
    onItemClick: (JobItem) -> Unit,
    modifier: Modifier,
) {
    LazyColumn(modifier, contentPadding = PaddingValues(16.dp)) {
        item(key = "status", contentType = "status") {
            when {
                snapshot.status.isActive -> ProgressHeader(snapshot, itemProgress, onCancel = onCancel, cancelEnabled = !busy)
                snapshot.status.isResumable -> ResumableCard(snapshot, busy, onResume = onResume, onStop = onCancel)
                else -> BatchSummaryCard(snapshot)
            }
        }
        if (!snapshot.status.isActive) {
            item(key = "pending", contentType = "pending") {
                Box(Modifier.padding(top = 12.dp)) { pendingCard() }
            }
        }
        if (!snapshot.status.isActive && !snapshot.status.isResumable) {
            item(key = "actions", contentType = "actions") {
                val keepClosestCount = remember(view.all, snapshot.settings.compression.targetUnmet) {
                    if (snapshot.settings.compression.targetUnmet == TargetUnmetPolicy.SAVE_CLOSEST) 0
                    else view.all.count { it.status == ItemStatus.TARGET_NOT_MET && it.outputUri == null }
                }
                val hasOutput = remember(view.all) { view.all.any { it.outputUri != null } }
                val destination = snapshot.settings.save.destination
                val folderCopies = snapshot.settings.save.mode == SaveMode.COPY && destination is SaveDestination.Folder
                BatchActions(
                    retryFailedCount = (view.counts[ItemFilter.FAILED] ?: 0) + (view.counts[ItemFilter.CANCELED] ?: 0),
                    notReplacedCount = view.counts[ItemFilter.NOT_REPLACED] ?: 0,
                    keepClosestCount = keepClosestCount,
                    canOpenSaved = hasOutput,
                    openSavedLabel = mediaString(if (folderCopies) R.string.flows_open_folder else R.string.flows_open_saved),
                    busy = busy,
                    onRetryFailed = onRetryFailed,
                    onSaveCopies = onSaveCopies,
                    onKeepClosest = onKeepClosest,
                    onOpenSaved = onOpenSaved,
                    onDone = onDone,
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
        }
        if (view.all.isNotEmpty()) {
            item(key = "filters", contentType = "filters") {
                FilterChipsRow(view, onSelect = onFilter, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
            }
        }
        items(view.visible, key = { it.id }, contentType = { "item" }) { item ->
            Column {
                BatchItemRow(item, onClick = { onItemClick(item) })
                HorizontalDivider()
            }
        }
    }
}

private fun openOutput(context: Context, item: JobItem, snack: (Int) -> Unit) {
    val uri = item.outputUri?.let(Uri::parse) ?: return
    if (!IntentActions.openImage(context, uri, item.outputFormat?.mimeType)) snack(R.string.flows_error_no_viewer)
}

private fun shareOutput(context: Context, item: JobItem, snack: (Int) -> Unit) {
    val uri = item.outputUri?.let(Uri::parse) ?: return
    if (!IntentActions.shareImage(context, uri, item.outputFormat?.mimeType)) snack(mediaRes(R.string.flows_error_no_share, item.outputFormat is VideoFormat))
}

/**
 * Folder copies: open the chosen folder in a file manager (falls back to the first saved photo).
 * Album/replaced: there is no reliable "open album" intent, so open the first saved photo.
 */
private fun openSavedLocation(context: Context, snapshot: JobSnapshot, items: List<JobItem>, snack: (Int) -> Unit) {
    val destination = snapshot.settings.save.destination
    if (snapshot.settings.save.mode == SaveMode.COPY && destination is SaveDestination.Folder) {
        if (IntentActions.openTreeFolder(context, Uri.parse(destination.treeUri))) return
    }
    val first = items.firstOrNull { it.outputUri != null } ?: return
    openOutput(context, first, snack)
}

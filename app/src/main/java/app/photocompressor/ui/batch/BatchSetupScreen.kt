package app.photocompressor.ui.batch

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.photocompressor.PhotoCompressorApp
import app.photocompressor.R
import app.photocompressor.ui.SharedPhotoInbox
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.SaveMode
import app.photocompressor.ui.components.CompressionOptionsPanel
import app.photocompressor.ui.components.ReplaceConfirmDialog
import app.photocompressor.ui.gallery.GalleryAccess
import app.photocompressor.ui.gallery.GalleryPickerScreen
import app.photocompressor.ui.gallery.galleryAccess
import app.photocompressor.ui.gallery.galleryIdOf
import app.photocompressor.ui.gallery.galleryPermissions
import app.photocompressor.ui.job.PickerReplaceWarning
import app.photocompressor.ui.job.SnackbarMessages
import app.photocompressor.ui.job.rememberNotificationPermissionGate
import app.photocompressor.ui.job.tryLaunch
import kotlinx.coroutines.launch
import java.util.UUID

/**
 * CONTRACT (owned by the setup/job UI module): build a batch from repeated Photo Picker selections, "Browse
 * files" (OpenMultipleDocuments) and folders (OpenDocumentTree); count + total size; remove/clear/add more;
 * options panel; Start -> createAndStart(BATCH).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BatchSetupScreen(onBack: () -> Unit, onJobStarted: (Long) -> Unit) {
    val vm: BatchSetupViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val app = this[APPLICATION_KEY]!!
                val graph = PhotoCompressorApp.graph(app)
                BatchSetupViewModel(
                    appContext = app,
                    sourceResolver = graph.sourceResolver,
                    jobRepository = graph.jobRepository,
                    settingsRepository = graph.settings,
                    capabilities = graph.capabilities,
                    savedState = createSavedStateHandle(),
                )
            }
        },
    )
    val state by vm.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val currentOnJobStarted by rememberUpdatedState(onJobStarted)

    SnackbarMessages(vm.messages, snackbarHostState)
    LaunchedEffect(vm) { vm.jobStarted.collect { currentOnJobStarted(it) } }
    // Photos shared from another app are added to the selection.
    LaunchedEffect(vm) {
        SharedPhotoInbox.pending.collect { if (it.isNotEmpty()) vm.addPhotos(SharedPhotoInbox.take()) }
    }

    val showLaunchError: () -> Unit = {
        scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.flows_error_no_picker)) }
    }
    // "Add photos" opens the in-app gallery, which has no selection limit. It needs photo access; without it we fall
    // back to the system photo picker, which Android caps per pick (usually at 100). Picks add up either way.
    val context = LocalContext.current
    var galleryToken by rememberSaveable { mutableStateOf<String?>(null) }
    var galleryAccessVersion by remember { mutableIntStateOf(0) }
    val pickPhotos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) vm.addPhotos(uris)
        val limit = photoPickerLimit()
        if (limit != null && uris.size >= limit) {
            scope.launch {
                val result = snackbarHostState.showSnackbar(
                    message = resources.getString(R.string.flows_batch_picker_limit, limit),
                    actionLabel = resources.getString(R.string.flows_batch_picker_limit_action),
                    duration = SnackbarDuration.Long,
                )
                if (result == SnackbarResult.ActionPerformed) openAppSettings(context)
            }
        }
    }
    val launchSystemPicker = {
        if (!pickPhotos.tryLaunch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))) showLaunchError()
    }
    val requestGalleryAccess = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        val granted = galleryAccess(context) != GalleryAccess.NONE
        when {
            galleryToken != null -> galleryAccessVersion++
            granted -> galleryToken = UUID.randomUUID().toString()
            else -> launchSystemPicker()
        }
    }
    val addPhotos = {
        if (galleryAccess(context) == GalleryAccess.NONE) {
            if (!requestGalleryAccess.tryLaunch(galleryPermissions())) launchSystemPicker()
        } else {
            galleryToken = UUID.randomUUID().toString()
        }
    }
    val browseFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) vm.addPhotos(uris)
    }
    val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) vm.addFolder(uri)
    }

    var confirmClear by rememberSaveable { mutableStateOf(false) }
    var showReplaceConfirm by rememberSaveable { mutableStateOf(false) }
    val startWithPermission = rememberNotificationPermissionGate(onReady = vm::start)

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.flows_batch_clear_title)) },
            text = { Text(stringResource(R.string.flows_batch_clear_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    vm.clearAll()
                }) { Text(stringResource(R.string.flows_batch_clear_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.flows_cancel)) } },
        )
    }
    if (showReplaceConfirm) {
        ReplaceConfirmDialog(
            count = state.totals.photoCount,
            onConfirm = {
                showReplaceConfirm = false
                startWithPermission()
            },
            onDismiss = { showReplaceConfirm = false },
        )
    }

    galleryToken?.let { token ->
        val alreadyAdded = remember(token) {
            state.entries.mapNotNullTo(HashSet()) { (it as? BatchEntry.Photo)?.uri?.let(::galleryIdOf) }
        }
        GalleryPickerScreen(
            sessionToken = token,
            alreadyAdded = alreadyAdded,
            accessVersion = galleryAccessVersion,
            onDone = { added, removed ->
                galleryToken = null
                if (removed.isNotEmpty()) vm.removePhotos(removed)
                if (added.isNotEmpty()) vm.addPhotos(added)
            },
            onCancel = { galleryToken = null },
            onRequestAccess = { requestGalleryAccess.tryLaunch(galleryPermissions()) },
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.flows_batch_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.flows_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Button(
                    onClick = {
                        if (state.settings.save.mode == SaveMode.REPLACE) showReplaceConfirm = true else startWithPermission()
                    },
                    enabled = state.canStart,
                    modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
                ) {
                    when {
                        state.starting -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        state.totals.folderCount > 0 -> Text(stringResource(R.string.flows_batch_start))
                        else -> Text(
                            pluralStringResource(R.plurals.flows_batch_start_count, state.totals.photoCount, state.totals.photoCount),
                        )
                    }
                }
            }
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            item(key = "actions", contentType = "actions") {
                BatchAddActions(
                    onAddPhotos = addPhotos,
                    onBrowseFiles = { if (!browseFiles.tryLaunch(ImageFormat.INPUT_MIME_TYPES.toTypedArray())) showLaunchError() },
                    onAddFolder = { if (!pickFolder.tryLaunch(null)) showLaunchError() },
                )
            }
            item(key = "header", contentType = "header") {
                BatchSelectionHeader(
                    totals = state.totals,
                    resolvingDone = state.resolvingDone,
                    resolvingTotal = state.resolvingTotal,
                    onClearAll = { confirmClear = true },
                    modifier = Modifier.padding(top = 12.dp),
                )
            }
            if (state.settings.save.mode == SaveMode.REPLACE && state.totals.pickerPhotoCount > 0) {
                item(key = "picker_warning", contentType = "warning") {
                    PickerReplaceWarning(
                        pickerCount = state.totals.pickerPhotoCount,
                        totalCount = state.totals.photoCount + state.totals.folderCount,
                        onSwitchToCopies = vm::switchToCopies,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
            }
            item(key = "options", contentType = "options") {
                Box(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    if (state.capabilitiesReady && state.settingsLoaded) {
                        CompressionOptionsPanel(
                            settings = state.settings,
                            onSettingsChange = vm::updateSettings,
                            capabilities = vm.capabilities,
                            sourceFormats = state.sourceFormats,
                            isBatch = true,
                        )
                    } else {
                        CircularProgressIndicator(Modifier.align(Alignment.Center).padding(16.dp))
                    }
                }
            }
            item(key = "list_title", contentType = "title") {
                Text(
                    if (state.totals.isEmpty) stringResource(R.string.flows_batch_empty) else stringResource(R.string.flows_batch_selected_title),
                    style = if (state.totals.isEmpty) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.titleSmall,
                    modifier = Modifier.padding(top = 8.dp).semantics { if (!state.totals.isEmpty) heading() },
                )
                HorizontalDivider(Modifier.padding(top = 8.dp))
            }
            items(
                items = state.entries,
                key = { it.key },
                contentType = { if (it is BatchEntry.Folder) "folder" else "photo" },
            ) { entry ->
                when (entry) {
                    is BatchEntry.Photo -> BatchPhotoRow(entry, onRemove = { vm.remove(entry.key) }, modifier = Modifier.animateItem())
                    is BatchEntry.Folder -> BatchFolderRow(
                        entry,
                        onIncludeSubfoldersChange = { vm.setIncludeSubfolders(entry.key, it) },
                        onRemove = { vm.remove(entry.key) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
}

/** The system photo picker's per-pick maximum, or null where it is unknown (older picker backports). */
private fun photoPickerLimit(): Int? =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) MediaStore.getPickImagesMaxLimit() else null

private fun openAppSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // No settings screen: nothing else to offer.
    }
}

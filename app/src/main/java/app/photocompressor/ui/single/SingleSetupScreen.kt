package app.photocompressor.ui.single

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.AddPhotoAlternate
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import app.photocompressor.PhotoCompressorApp
import app.photocompressor.R
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.SaveMode
import app.photocompressor.ui.SharedPhotoInbox
import app.photocompressor.ui.components.AddAction
import app.photocompressor.ui.components.CompressionOptionsPanel
import app.photocompressor.ui.components.EmptySelection
import app.photocompressor.ui.components.ReplaceConfirmDialog
import app.photocompressor.ui.job.PickerReplaceWarning
import app.photocompressor.ui.job.SnackbarMessages
import app.photocompressor.ui.job.rememberNotificationPermissionGate
import app.photocompressor.ui.job.tryLaunch
import kotlinx.coroutines.launch

/**
 * CONTRACT (owned by the setup/job UI module): pick one photo (Photo Picker, "Browse files" fallback), show
 * thumbnail, name, size, dimensions, format; options panel (Smart Auto default); Start -> createAndStart(SINGLE).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SingleSetupScreen(onBack: () -> Unit, onJobStarted: (Long) -> Unit) {
    val vm: SingleSetupViewModel = viewModel(
        factory = viewModelFactory {
            initializer {
                val graph = PhotoCompressorApp.graph(this[APPLICATION_KEY]!!)
                SingleSetupViewModel(
                    engine = graph.engine,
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

    val showLaunchError: () -> Unit = {
        scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.flows_error_no_picker)) }
    }
    val pickPhoto = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) vm.select(uri)
    }
    val browseFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) vm.select(uri)
    }
    val launchPicker = {
        if (!pickPhoto.tryLaunch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))) showLaunchError()
    }
    val launchBrowse = {
        if (!browseFiles.tryLaunch(ImageFormat.INPUT_MIME_TYPES.toTypedArray())) showLaunchError()
    }

    // A single photo shared from another app replaces the selection (several go to the batch screen instead).
    LaunchedEffect(vm) {
        SharedPhotoInbox.pending.collect { pending ->
            if (pending.size == 1) {
                SharedPhotoInbox.take().firstOrNull()?.let {
                    vm.markAutoPickerDone()
                    vm.select(it)
                }
            }
        }
    }

    // Open the picker straight away on first entry only (not after rotation or process recreation).
    LaunchedEffect(Unit) {
        if (SharedPhotoInbox.pending.value.isNotEmpty()) return@LaunchedEffect
        if (!vm.autoPickerDone && state.source == null && state.details == null) {
            vm.markAutoPickerDone()
            launchPicker()
        }
    }

    var showReplaceConfirm by rememberSaveable { mutableStateOf(false) }
    val startWithPermission = rememberNotificationPermissionGate(onReady = vm::start)
    val onCompress = {
        if (state.settings.save.mode == SaveMode.REPLACE) showReplaceConfirm = true else startWithPermission()
    }

    if (showReplaceConfirm) {
        ReplaceConfirmDialog(
            count = 1,
            onConfirm = {
                showReplaceConfirm = false
                startWithPermission()
            },
            onDismiss = { showReplaceConfirm = false },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.flows_single_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.flows_back))
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            if (state.source != null || state.details != null) {
                Surface(tonalElevation = 3.dp) {
                    Button(
                        onClick = onCompress,
                        enabled = state.canStart,
                        modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).heightIn(min = 52.dp),
                    ) {
                        if (state.starting) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Text(stringResource(R.string.flows_single_compress))
                        }
                    }
                }
            }
        },
    ) { padding ->
        if (state.source == null && state.details == null) {
            EmptySelection(
                icon = Icons.Outlined.Image,
                title = stringResource(R.string.flows_single_empty_title),
                body = stringResource(R.string.flows_single_empty_body),
                actions = listOf(
                    AddAction(stringResource(R.string.flows_choose_photo), Icons.Outlined.AddPhotoAlternate, launchPicker),
                    AddAction(stringResource(R.string.flows_browse_files), Icons.Outlined.FolderOpen, launchBrowse),
                ),
                modifier = Modifier.padding(padding),
            )
        } else {
            Column(
                modifier = Modifier
                    .padding(padding)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SelectedPhotoCard(
                    source = state.source,
                    details = state.details,
                    onChoosePhoto = launchPicker,
                    onBrowseFiles = launchBrowse,
                )
                if (state.settings.save.mode == SaveMode.REPLACE && state.isPickerSource) {
                    PickerReplaceWarning(pickerCount = 1, totalCount = 1, onSwitchToCopies = vm::switchToCopies)
                }
                if (state.capabilitiesReady && state.settingsLoaded) {
                    val format = (state.details as? PhotoDetails.Ready)?.info?.format
                    CompressionOptionsPanel(
                        settings = state.settings,
                        onSettingsChange = vm::updateSettings,
                        capabilities = vm.capabilities,
                        sourceFormats = setOfNotNull(format),
                        isBatch = false,
                    )
                } else {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
            }
        }
    }
}

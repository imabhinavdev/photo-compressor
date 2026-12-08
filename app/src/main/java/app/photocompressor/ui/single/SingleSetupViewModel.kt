package app.photocompressor.ui.single

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.photocompressor.R
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.engine.CompressionEngine
import app.photocompressor.engine.ImageInfo
import app.photocompressor.engine.InspectResult
import app.photocompressor.engine.SourceImage
import app.photocompressor.jobs.JobRepository
import app.photocompressor.model.JobKind
import app.photocompressor.model.JobSettings
import app.photocompressor.model.SaveMode
import app.photocompressor.model.SelectedSource
import app.photocompressor.settings.SettingsRepository
import app.photocompressor.storage.SourceResolver
import app.photocompressor.ui.job.FlowsJson
import app.photocompressor.ui.job.UiMessage
import app.photocompressor.ui.job.isPhotoPickerUri
import app.photocompressor.ui.job.withSafeSaveMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Details of the chosen photo as far as they are known. */
sealed interface PhotoDetails {
    data object Loading : PhotoDetails
    data class Ready(val info: ImageInfo) : PhotoDetails
    data class Unsupported(val message: String) : PhotoDetails
    data object Unreadable : PhotoDetails
}

data class SingleSetupState(
    val source: SelectedSource.Image? = null,
    val details: PhotoDetails? = null,
    val settings: JobSettings = JobSettings(),
    val settingsLoaded: Boolean = false,
    val capabilitiesReady: Boolean = false,
    val starting: Boolean = false,
) {
    val isPickerSource: Boolean get() = source?.let { isPhotoPickerUri(Uri.parse(it.uri)) } == true
    val canStart: Boolean get() = source != null && details is PhotoDetails.Ready && settingsLoaded && !starting
}

/**
 * Holds the single-photo selection and per-job settings. The picked URI and edited settings are mirrored into
 * [SavedStateHandle] so process death does not lose them; details are re-read on restore.
 */
class SingleSetupViewModel(
    private val engine: CompressionEngine,
    private val sourceResolver: SourceResolver,
    private val jobRepository: JobRepository,
    private val settingsRepository: SettingsRepository,
    val capabilities: CodecCapabilities,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val _state = MutableStateFlow(SingleSetupState())
    val state: StateFlow<SingleSetupState> = _state.asStateFlow()

    private val messageChannel = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = messageChannel.receiveAsFlow()

    private val startedChannel = Channel<Long>(Channel.BUFFERED)

    /** Emits the id of a job once it has been created and enqueued. */
    val jobStarted: Flow<Long> = startedChannel.receiveAsFlow()

    private var inspectJob: Job? = null

    /** True once the automatic first-entry picker launch happened (survives rotation and process death). */
    val autoPickerDone: Boolean get() = savedState[KEY_AUTO_PICKER] ?: false

    init {
        warmUpCapabilities()
        loadSettings()
        savedState.get<String>(KEY_URI)?.let { select(Uri.parse(it)) }
    }

    fun markAutoPickerDone() {
        savedState[KEY_AUTO_PICKER] = true
    }

    /** Called with the result of the Photo Picker or "Browse files". */
    fun select(uri: Uri) {
        savedState[KEY_URI] = uri.toString()
        inspectJob?.cancel()
        _state.update { it.copy(source = null, details = PhotoDetails.Loading) }
        inspectJob = viewModelScope.launch {
            val described = try {
                withContext(Dispatchers.IO) { sourceResolver.describe(uri) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                SelectedSource.Image(uri.toString(), uri.lastPathSegment ?: uri.toString(), null, null)
            }
            _state.update { it.copy(source = described) }
            val details = try {
                val result = withContext(Dispatchers.IO) {
                    engine.inspect(SourceImage(uri, described.displayName, described.sizeBytes, described.mimeType))
                }
                when (result) {
                    is InspectResult.Ok -> PhotoDetails.Ready(result.info)
                    is InspectResult.Unsupported -> PhotoDetails.Unsupported(result.message)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PhotoDetails.Unreadable
            }
            _state.update { it.copy(details = details) }
        }
    }

    fun updateSettings(settings: JobSettings) {
        _state.update { it.copy(settings = settings) }
        savedState[KEY_SETTINGS] = FlowsJson.encodeToString(JobSettings.serializer(), settings)
    }

    fun switchToCopies() {
        val current = _state.value.settings
        updateSettings(current.copy(save = current.save.copy(mode = SaveMode.COPY)))
    }

    /** Creates and enqueues the SINGLE job. Confirmation and permission prompts happen in the UI before this. */
    fun start() {
        val snapshot = _state.value
        val source = snapshot.source ?: return
        if (!snapshot.canStart) return
        _state.update { it.copy(starting = true) }
        viewModelScope.launch {
            try {
                val id = jobRepository.createAndStart(JobKind.SINGLE, listOf(source), snapshot.settings)
                startedChannel.send(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                messageChannel.send(UiMessage.Text(R.string.flows_error_start_failed))
            } finally {
                _state.update { it.copy(starting = false) }
            }
        }
    }

    private fun loadSettings() {
        val saved = savedState.get<String>(KEY_SETTINGS)?.let {
            runCatching { FlowsJson.decodeFromString(JobSettings.serializer(), it) }.getOrNull()
        }
        if (saved != null) {
            _state.update { it.copy(settings = saved, settingsLoaded = true) }
            return
        }
        viewModelScope.launch {
            val defaults = try {
                settingsRepository.preferences.first().defaultSettings.withSafeSaveMode()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                JobSettings()
            }
            // Edits made before defaults arrived (unlikely) win over defaults.
            if (savedState.get<String>(KEY_SETTINGS) == null) {
                _state.update { it.copy(settings = defaults, settingsLoaded = true) }
            } else {
                _state.update { it.copy(settingsLoaded = true) }
            }
        }
    }

    /** Device codec probing may encode a tiny test image; do it off the main thread before showing options. */
    private fun warmUpCapabilities() {
        viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) {
                    capabilities.canEncodeHeic
                    capabilities.canDecodeHeic
                    capabilities.hasExplicitWebpModes
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The options panel queries the same properties and handles its own fallbacks.
            }
            _state.update { it.copy(capabilitiesReady = true) }
        }
    }

    private companion object {
        const val KEY_URI = "single_uri"
        const val KEY_SETTINGS = "single_settings"
        const val KEY_AUTO_PICKER = "single_auto_picker"
    }
}

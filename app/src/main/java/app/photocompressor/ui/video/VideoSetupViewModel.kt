package app.photocompressor.ui.video

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.photocompressor.R
import app.photocompressor.engine.SourceImage
import app.photocompressor.engine.VideoEngine
import app.photocompressor.engine.VideoInfo
import app.photocompressor.engine.VideoInspectResult
import app.photocompressor.jobs.JobRepository
import app.photocompressor.model.JobKind
import app.photocompressor.model.JobSettings
import app.photocompressor.model.SaveMode
import app.photocompressor.model.SelectedSource
import app.photocompressor.model.VideoSettings
import app.photocompressor.settings.SettingsRepository
import app.photocompressor.storage.SourceResolver
import app.photocompressor.ui.job.FlowsJson
import app.photocompressor.ui.job.MAX_SAVED_SELECTION
import app.photocompressor.ui.job.UiMessage
import app.photocompressor.ui.job.isPhotoPickerUri
import app.photocompressor.ui.job.withSafeSaveMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** One selected video. Still being read while both [info] and [problem] are null. */
data class VideoEntry(
    val uri: Uri,
    val source: SelectedSource.Image? = null,
    val info: VideoInfo? = null,
    val problem: String? = null,
) {
    val isLoading: Boolean get() = info == null && problem == null
}

data class VideoSetupState(
    val entries: List<VideoEntry> = emptyList(),
    val settings: JobSettings = JobSettings(video = VideoSettings()),
    val settingsLoaded: Boolean = false,
    val slowDevice: Boolean = false,
    val starting: Boolean = false,
) {
    val usable: List<VideoEntry> get() = entries.filter { it.info != null }
    val pickerCount: Int get() = usable.count { isPhotoPickerUri(it.uri) }
    val canStart: Boolean get() = settingsLoaded && !starting && usable.isNotEmpty() && entries.none { it.isLoading }
}

/** Holds the selected videos and job settings; both are mirrored into [SavedStateHandle]. */
class VideoSetupViewModel(
    private val engine: VideoEngine,
    private val sourceResolver: SourceResolver,
    private val jobRepository: JobRepository,
    private val settingsRepository: SettingsRepository,
    private val savedState: SavedStateHandle,
) : ViewModel() {
    private val _state = MutableStateFlow(VideoSetupState())
    val state: StateFlow<VideoSetupState> = _state.asStateFlow()

    private val messageChannel = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = messageChannel.receiveAsFlow()

    private val startedChannel = Channel<Long>(Channel.BUFFERED)
    val jobStarted: Flow<Long> = startedChannel.receiveAsFlow()

    /** Each read opens media extractors, which devices have few of. More than one, so a slow cloud file doesn't hold up the rest. */
    private val reading = Semaphore(3)

    init {
        loadSettings()
        viewModelScope.launch {
            val slow = withContext(Dispatchers.Default) { !engine.hasFastEncoder }
            _state.update { it.copy(slowDevice = slow) }
        }
        savedState.get<ArrayList<String>>(KEY_URIS)?.let { saved -> add(saved.map(Uri::parse)) }
    }

    fun add(uris: List<Uri>) {
        val known = _state.value.entries.mapTo(HashSet()) { it.uri }
        val fresh = uris.distinct().filter { it !in known }
        if (fresh.isEmpty()) {
            if (uris.isNotEmpty()) messageChannel.trySend(UiMessage.Text(R.string.video_already_added))
            return
        }
        _state.update { s -> s.copy(entries = s.entries + fresh.map { VideoEntry(it) }) }
        saveSelection()
        fresh.forEach { uri -> viewModelScope.launch { reading.withPermit { read(uri) } } }
    }

    fun remove(uri: Uri) {
        _state.update { s -> s.copy(entries = s.entries.filter { it.uri != uri }) }
        saveSelection()
    }

    private suspend fun read(uri: Uri) {
        if (_state.value.entries.none { it.uri == uri }) return
        val source = sourceResolver.describe(uri)
        val result = engine.inspect(SourceImage(uri, source.displayName, source.sizeBytes, source.mimeType))
        _state.update { s ->
            s.copy(
                entries = s.entries.map { e ->
                    if (e.uri != uri) {
                        e
                    } else {
                        when (result) {
                            is VideoInspectResult.Ok -> e.copy(source = source.copy(sizeBytes = result.info.sizeBytes), info = result.info)
                            is VideoInspectResult.Unsupported -> e.copy(source = source, problem = result.message)
                        }
                    }
                },
            )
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

    fun start() {
        val snapshot = _state.value
        if (!snapshot.canStart) return
        val sources = snapshot.usable.mapNotNull { it.source }
        _state.update { it.copy(starting = true) }
        viewModelScope.launch {
            try {
                val kind = if (sources.size == 1) JobKind.SINGLE else JobKind.BATCH
                startedChannel.send(jobRepository.createAndStart(kind, sources, snapshot.settings))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                messageChannel.send(UiMessage.Text(R.string.flows_error_start_failed))
            } finally {
                _state.update { it.copy(starting = false) }
            }
        }
    }

    private fun saveSelection() {
        savedState[KEY_URIS] = ArrayList(_state.value.entries.take(MAX_SAVED_SELECTION).map { it.uri.toString() })
    }

    private fun loadSettings() {
        val saved = savedState.get<String>(KEY_SETTINGS)
            ?.let { runCatching { FlowsJson.decodeFromString(JobSettings.serializer(), it) }.getOrNull() }
        if (saved?.video != null) {
            _state.update { it.copy(settings = saved, settingsLoaded = true) }
            return
        }
        viewModelScope.launch {
            // Only the save location is shared with photo defaults.
            val save = try {
                settingsRepository.preferences.first().defaultSettings.withSafeSaveMode().save
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                JobSettings().save
            }
            _state.update {
                val untouched = savedState.get<String>(KEY_SETTINGS) == null
                it.copy(settings = if (untouched) it.settings.copy(save = save) else it.settings, settingsLoaded = true)
            }
        }
    }

    private companion object {
        const val KEY_URIS = "video_uris"
        const val KEY_SETTINGS = "video_settings"
    }
}

package app.photocompressor.ui.batch

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.photocompressor.R
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.jobs.JobRepository
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.JobKind
import app.photocompressor.model.JobSettings
import app.photocompressor.model.SaveDestination
import app.photocompressor.model.SaveMode
import app.photocompressor.model.SelectedSource
import app.photocompressor.settings.SettingsRepository
import app.photocompressor.storage.SourceResolver
import app.photocompressor.ui.job.FlowsJson
import app.photocompressor.ui.job.MAX_SAVED_SELECTION
import app.photocompressor.ui.job.UiMessage
import app.photocompressor.ui.job.withSafeSaveMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer

data class BatchSetupState(
    val entries: List<BatchEntry> = emptyList(),
    val totals: BatchTotals = BatchTotals(),
    /** Formats inferred from provider MIME types, used to tailor option explanations. */
    val sourceFormats: Set<ImageFormat> = emptySet(),
    val resolvingDone: Int = 0,
    val resolvingTotal: Int = 0,
    val settings: JobSettings = JobSettings(),
    val settingsLoaded: Boolean = false,
    val capabilitiesReady: Boolean = false,
    val starting: Boolean = false,
) {
    val isResolving: Boolean get() = resolvingDone < resolvingTotal
    val canStart: Boolean get() = !totals.isEmpty && settingsLoaded && !starting
}

/**
 * Owns the batch selection. Entries are kept in insertion order and de-duplicated by URI; names and sizes are
 * resolved in the background in small chunks so even thousands of picks never block the UI. Selections of up
 * to [MAX_SAVED_SELECTION] entries are mirrored into [SavedStateHandle] to survive process death.
 *
 * All mutations of [entries] happen on the main thread (viewModelScope), so no locking is needed.
 */
class BatchSetupViewModel(
    private val appContext: Context,
    private val sourceResolver: SourceResolver,
    private val jobRepository: JobRepository,
    private val settingsRepository: SettingsRepository,
    val capabilities: CodecCapabilities,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val entries = LinkedHashMap<String, BatchEntry>()
    private val resolveJobs = mutableListOf<Job>()
    private var resolvingDone = 0
    private var resolvingTotal = 0

    private val _state = MutableStateFlow(BatchSetupState())
    val state: StateFlow<BatchSetupState> = _state.asStateFlow()

    private val messageChannel = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = messageChannel.receiveAsFlow()

    private val startedChannel = Channel<Long>(Channel.BUFFERED)
    val jobStarted: Flow<Long> = startedChannel.receiveAsFlow()

    init {
        warmUpCapabilities()
        loadSettings()
        restoreSelection()
    }

    /** Appends picked photos (Photo Picker or "Browse files"), skipping URIs already in the list. */
    fun addPhotos(uris: List<Uri>) {
        val fresh = uris.filter { entries[it.toString()] == null }.distinctBy { it.toString() }
        val duplicates = uris.size - fresh.size
        if (fresh.isEmpty()) {
            if (duplicates > 0) messageChannel.trySend(UiMessage.Text(R.string.flows_batch_already_added))
            return
        }
        for (uri in fresh) {
            entries[uri.toString()] = BatchEntry.Photo(uri, uri.fallbackName(), null, null, resolved = false)
        }
        resolvingTotal += fresh.size
        publish()
        if (duplicates > 0) messageChannel.trySend(UiMessage.Plural(R.plurals.flows_batch_duplicates_skipped, duplicates))
        resolve(fresh)
    }

    /** Adds a folder picked with OpenDocumentTree; persists read/write access so the background job can use it. */
    fun addFolder(treeUri: Uri) {
        if (entries.containsKey(treeUri.toString())) {
            messageChannel.trySend(UiMessage.Text(R.string.flows_batch_folder_already_added))
            return
        }
        viewModelScope.launch {
            val (persisted, name) = withContext(Dispatchers.IO) {
                val ok = runCatching { sourceResolver.persistAccess(treeUri, write = true) }.getOrDefault(false) ||
                    runCatching { sourceResolver.persistAccess(treeUri, write = false) }.getOrDefault(false)
                val displayName = runCatching { DocumentFile.fromTreeUri(appContext, treeUri)?.name }.getOrNull()
                ok to (displayName ?: treeUri.fallbackName())
            }
            if (!persisted) messageChannel.send(UiMessage.Text(R.string.flows_batch_folder_access_temporary))
            entries[treeUri.toString()] = BatchEntry.Folder(treeUri, name, includeSubfolders = false)
            publish()
        }
    }

    fun setIncludeSubfolders(key: String, include: Boolean) {
        val folder = entries[key] as? BatchEntry.Folder ?: return
        entries[key] = folder.copy(includeSubfolders = include)
        publish()
    }

    fun remove(key: String) {
        val removed = entries.remove(key) ?: return
        if (removed is BatchEntry.Folder) releaseFolder(removed)
        publish()
    }

    /** Removes several photos at once (e.g. unselected in the gallery) with a single list update. */
    fun removePhotos(uris: Collection<Uri>) {
        var changed = false
        for (uri in uris) {
            if (entries.remove(uri.toString()) != null) changed = true
        }
        if (changed) publish()
    }

    fun clearAll() {
        resolveJobs.forEach { it.cancel() }
        resolveJobs.clear()
        entries.values.filterIsInstance<BatchEntry.Folder>().forEach(::releaseFolder)
        entries.clear()
        resolvingDone = 0
        resolvingTotal = 0
        publish()
    }

    fun updateSettings(settings: JobSettings) {
        _state.update { it.copy(settings = settings) }
        savedState[KEY_SETTINGS] = FlowsJson.encodeToString(JobSettings.serializer(), settings)
    }

    fun switchToCopies() {
        val current = _state.value.settings
        updateSettings(current.copy(save = current.save.copy(mode = SaveMode.COPY)))
    }

    /** Waits for pending name/size lookups, then creates and enqueues the BATCH job. */
    fun start() {
        if (!_state.value.canStart) return
        _state.update { it.copy(starting = true) }
        viewModelScope.launch {
            try {
                resolveJobs.toList().joinAll()
                val sources = entries.values.map { it.toSelectedSource() }
                if (sources.isEmpty()) return@launch
                val id = jobRepository.createAndStart(JobKind.BATCH, sources, _state.value.settings)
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

    private fun resolve(uris: List<Uri>) {
        val job = viewModelScope.launch {
            for (chunk in uris.chunked(RESOLVE_CHUNK)) {
                val pending = chunk.filter { (entries[it.toString()] as? BatchEntry.Photo)?.resolved == false }
                val described = if (pending.isEmpty()) emptyList() else withContext(Dispatchers.IO) {
                    coroutineScope {
                        pending.map { uri ->
                            async {
                                uri to try {
                                    sourceResolver.describe(uri)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    null
                                }
                            }
                        }.awaitAll()
                    }
                }
                for ((uri, image) in described) {
                    val key = uri.toString()
                    val existing = entries[key] as? BatchEntry.Photo ?: continue
                    entries[key] = existing.copy(
                        name = image?.displayName?.takeIf { it.isNotBlank() } ?: existing.name,
                        sizeBytes = image?.sizeBytes,
                        mimeType = image?.mimeType,
                        resolved = true,
                    )
                }
                resolvingDone += chunk.size
                publish()
            }
        }
        resolveJobs += job
        job.invokeOnCompletion { viewModelScope.launch { resolveJobs.remove(job) } }
    }

    private fun publish() {
        if (resolvingDone >= resolvingTotal) {
            resolvingDone = 0
            resolvingTotal = 0
        }
        val list = entries.values.toList()
        val formats = list.mapNotNullTo(mutableSetOf()) { (it as? BatchEntry.Photo)?.mimeType?.let(ImageFormat::fromMimeType) }
        _state.update {
            it.copy(
                entries = list,
                totals = BatchTotals.of(list),
                sourceFormats = formats,
                resolvingDone = resolvingDone,
                resolvingTotal = resolvingTotal,
            )
        }
        saveSelection(list)
    }

    private fun saveSelection(list: List<BatchEntry>) {
        if (list.isEmpty() || list.size > MAX_SAVED_SELECTION) {
            savedState.remove<String>(KEY_SELECTION)
            return
        }
        savedState[KEY_SELECTION] = FlowsJson.encodeToString(
            ListSerializer(SelectedSource.serializer()),
            list.map { it.toSelectedSource() },
        )
    }

    private fun restoreSelection() {
        val json = savedState.get<String>(KEY_SELECTION) ?: return
        val restored = runCatching {
            FlowsJson.decodeFromString(ListSerializer(SelectedSource.serializer()), json)
        }.getOrNull() ?: return
        restored.map { it.toEntry() }.forEach { entries[it.key] = it }
        val unresolved = entries.values.filterIsInstance<BatchEntry.Photo>().filter { !it.resolved }.map { it.uri }
        resolvingTotal += unresolved.size
        publish()
        if (unresolved.isNotEmpty()) resolve(unresolved)
    }

    /** Gives back a folder grant unless the same tree is also the chosen save destination. */
    private fun releaseFolder(folder: BatchEntry.Folder) {
        val destination = _state.value.settings.save.destination
        if (destination is SaveDestination.Folder && destination.treeUri == folder.treeUri.toString()) return
        viewModelScope.launch(Dispatchers.IO) { runCatching { sourceResolver.releaseAccess(folder.treeUri) } }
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
            if (savedState.get<String>(KEY_SETTINGS) == null) {
                _state.update { it.copy(settings = defaults, settingsLoaded = true) }
            } else {
                _state.update { it.copy(settingsLoaded = true) }
            }
        }
    }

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
        const val KEY_SELECTION = "batch_selection"
        const val KEY_SETTINGS = "batch_settings"
        const val RESOLVE_CHUNK = 24
    }
}

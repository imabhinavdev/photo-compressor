package app.photocompressor.ui.job

import app.photocompressor.model.VideoSettings
import app.photocompressor.jobs.ItemProgress
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.photocompressor.R
import app.photocompressor.engine.CodecCapabilities
import app.photocompressor.jobs.JobRepository
import app.photocompressor.model.CompressionSettings
import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobItem
import app.photocompressor.model.JobSettings
import app.photocompressor.model.JobSnapshot
import app.photocompressor.model.SaveMode
import app.photocompressor.model.SaveSettings
import app.photocompressor.model.TargetUnmetPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Loading state of the observed job. */
sealed interface JobLoad {
    data object Loading : JobLoad
    data object Missing : JobLoad
    data class Present(val snapshot: JobSnapshot) : JobLoad
}

/** Status buckets for the batch item list filter chips. */
enum class ItemFilter {
    ALL, DONE, SKIPPED, TARGET_NOT_MET, NOT_REPLACED, FAILED, CANCELED, IN_PROGRESS;

    fun matches(status: ItemStatus): Boolean = when (this) {
        ALL -> true
        DONE -> status == ItemStatus.COMPRESSED || status == ItemStatus.REPLACED
        SKIPPED -> status == ItemStatus.SKIPPED
        TARGET_NOT_MET -> status == ItemStatus.TARGET_NOT_MET
        NOT_REPLACED -> status == ItemStatus.NOT_REPLACED
        FAILED -> status == ItemStatus.FAILED
        CANCELED -> status == ItemStatus.CANCELED
        IN_PROGRESS -> status == ItemStatus.PENDING || status == ItemStatus.PROCESSING
    }
}

/** Filtered list plus per-filter counts, computed off the main thread. */
data class ItemsView(
    val all: List<JobItem> = emptyList(),
    val visible: List<JobItem> = emptyList(),
    val counts: Map<ItemFilter, Int> = emptyMap(),
    val filter: ItemFilter = ItemFilter.ALL,
)

/**
 * Observes one job. The progress header is driven by [job] (aggregate snapshot) only; the item list is
 * a separate flow so large batches never force the header to recompose from list work and vice versa.
 */
class JobViewModel(
    val jobId: Long,
    private val repository: JobRepository,
    val capabilities: CodecCapabilities,
    private val savedState: SavedStateHandle,
) : ViewModel() {

    private val messageChannel = Channel<UiMessage>(Channel.BUFFERED)
    val messages: Flow<UiMessage> = messageChannel.receiveAsFlow()

    val job: StateFlow<JobLoad> = repository.observeJob(jobId)
        .map { if (it == null) JobLoad.Missing else JobLoad.Present(it) }
        .catch { emit(JobLoad.Missing) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), JobLoad.Loading)

    val itemProgress: StateFlow<ItemProgress?> = repository.observeItemProgress(jobId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), null)

    private val filter = MutableStateFlow(
        savedState.get<String>(KEY_FILTER)?.let { name -> ItemFilter.entries.firstOrNull { it.name == name } } ?: ItemFilter.ALL,
    )

    val items: StateFlow<ItemsView> = combine(
        repository.observeItems(jobId).catch { emit(emptyList()) },
        filter,
    ) { all, f -> buildView(all, f) }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), ItemsView())

    private val _selectedItemId = MutableStateFlow(savedState.get<Long>(KEY_SELECTED))
    val selectedItemId: StateFlow<Long?> = _selectedItemId.asStateFlow()

    /** Settings being edited for "adjust settings and retry" (single photo). Null when the editor is closed. */
    private val _retrySettings = MutableStateFlow<JobSettings?>(null)
    val retrySettings: StateFlow<JobSettings?> = _retrySettings.asStateFlow()

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    fun setFilter(value: ItemFilter) {
        filter.value = value
        savedState[KEY_FILTER] = value.name
    }

    fun selectItem(id: Long?) {
        _selectedItemId.value = id
        savedState[KEY_SELECTED] = id
    }

    fun openRetryEditor(current: JobSettings) {
        _retrySettings.value = current
    }

    fun updateRetrySettings(settings: JobSettings) {
        _retrySettings.update { if (it == null) null else settings }
    }

    fun closeRetryEditor() {
        _retrySettings.value = null
    }

    fun cancel() = act(R.string.flows_msg_cancel_failed) { repository.cancel(jobId) }

    fun resume() = act(R.string.flows_msg_resume_failed) { repository.resume(jobId) }

    /** Re-queues failed and canceled items with the job's original settings. */
    fun retryFailed() {
        val ids = currentItems().filter { it.status == ItemStatus.FAILED || it.status == ItemStatus.CANCELED }.map { it.id }
        retry(ids)
    }

    /** NOT_REPLACED items: save a copy in the job's destination instead of replacing. */
    fun saveCopiesInstead(settings: JobSettings, itemIds: List<Long>? = null) {
        val ids = itemIds ?: currentItems().filter { it.status == ItemStatus.NOT_REPLACED }.map { it.id }
        retry(ids, saveOverride = settings.save.copy(mode = SaveMode.COPY))
    }

    /** TARGET_NOT_MET items without a saved output: save the closest attainable result. */
    fun keepClosest(settings: JobSettings, itemIds: List<Long>? = null) {
        val ids = itemIds ?: currentItems().filter { it.status == ItemStatus.TARGET_NOT_MET && it.outputUri == null }.map { it.id }
        retry(ids, compressionOverride = settings.compression.copy(targetUnmet = TargetUnmetPolicy.SAVE_CLOSEST))
    }

    /** Retries with settings edited in the retry editor (compression only; save settings unchanged). */
    fun retryWithEditedSettings(itemIds: List<Long>) {
        val edited = _retrySettings.value ?: return
        _retrySettings.value = null
        retry(itemIds, compressionOverride = edited.compression, videoOverride = edited.video)
    }

    fun retry(
        itemIds: List<Long>,
        saveOverride: SaveSettings? = null,
        compressionOverride: CompressionSettings? = null,
        videoOverride: VideoSettings? = null,
    ) {
        if (itemIds.isEmpty()) return
        act(R.string.flows_msg_retry_failed) {
            repository.retry(jobId, itemIds, saveOverride, compressionOverride, videoOverride)
            selectItem(null)
            setFilter(ItemFilter.ALL)
        }
    }

    fun confirmOriginalDeletions() = act(R.string.flows_msg_delete_failed) {
        val deleted = repository.confirmOriginalDeletions(jobId)
        messageChannel.send(
            if (deleted == 0) UiMessage.Text(R.string.flows_msg_no_original_deleted) else UiMessage.Plural(R.plurals.flows_msg_originals_deleted, deleted),
        )
    }

    fun keepOriginals() = act(R.string.flows_msg_keep_failed) { repository.keepOriginals(jobId) }

    private fun currentItems(): List<JobItem> = items.value.all

    private fun act(errorRes: Int, block: suspend () -> Unit) {
        if (_busy.value) return
        _busy.value = true
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                messageChannel.send(UiMessage.Text(errorRes))
            } finally {
                _busy.value = false
            }
        }
    }

    private companion object {
        const val KEY_FILTER = "job_filter"
        const val KEY_SELECTED = "job_selected_item"
        const val STOP_TIMEOUT_MS = 5_000L

        fun buildView(all: List<JobItem>, filter: ItemFilter): ItemsView {
            val counts = IntArray(ItemFilter.entries.size)
            for (item in all) {
                for (f in ItemFilter.entries) if (f.matches(item.status)) counts[f.ordinal]++
            }
            val countMap = ItemFilter.entries.associateWith { counts[it.ordinal] }
            // Fall back to "All" if the chosen bucket became empty (e.g. after a retry).
            val effective = if (filter != ItemFilter.ALL && countMap[filter] == 0) ItemFilter.ALL else filter
            val visible = if (effective == ItemFilter.ALL) all else all.filter { effective.matches(it.status) }
            return ItemsView(all = all, visible = visible, counts = countMap, filter = effective)
        }
    }
}

package app.photocompressor.ui.home

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import app.photocompressor.PhotoCompressorApp
import app.photocompressor.jobs.JobRepository
import app.photocompressor.model.JobSnapshot
import app.photocompressor.model.JobStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the home screen's compact "recent" card shows. Empty when there is nothing worth showing. */
data class HomeRecent(
    val active: List<JobSnapshot> = emptyList(),
    val resumable: List<JobSnapshot> = emptyList(),
    /** Most recent finished job, shown only when nothing is active or resumable. */
    val lastFinished: JobSnapshot? = null,
) {
    val isEmpty: Boolean get() = active.isEmpty() && resumable.isEmpty() && lastFinished == null

    companion object {
        /** At most this many rows of active + resumable jobs keep the card compact. */
        const val MAX_ROWS = 3

        /** [jobs] are newest first. */
        fun from(jobs: List<JobSnapshot>): HomeRecent {
            val active = jobs.filter { it.status.isActive }.take(MAX_ROWS)
            val resumable = jobs.filter { it.status.isResumable }.take(MAX_ROWS - active.size)
            val lastFinished = if (active.isEmpty() && resumable.isEmpty()) {
                jobs.firstOrNull { it.status == JobStatus.COMPLETED || it.status == JobStatus.CANCELED }
            } else {
                null
            }
            return HomeRecent(active, resumable, lastFinished)
        }
    }
}

data class HomeUiState(
    val recent: HomeRecent = HomeRecent(),
    /** Job ids with a Resume request in flight (button disabled meanwhile). */
    val resuming: Set<Long> = emptySet(),
    val resumeFailed: Boolean = false,
)

class HomeViewModel(private val jobs: JobRepository) : ViewModel() {
    private val transient = MutableStateFlow(HomeUiState())

    private val recent: StateFlow<HomeRecent> = jobs.observeRecentJobs(limit = 10)
        .map(HomeRecent::from)
        .catch { e ->
            // The card is optional: never let a database problem break the home screen.
            Log.w(TAG, "Could not load recent jobs", e)
            emit(HomeRecent())
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeRecent())

    val recentJobs: StateFlow<HomeRecent> get() = recent
    val state: StateFlow<HomeUiState> = transient.asStateFlow()

    private val openJobEvents = Channel<Long>(Channel.BUFFERED)

    /** One-shot "open this job" events emitted after a successful resume. */
    val openJob: Flow<Long> = openJobEvents.receiveAsFlow()

    /** Resumes [jobId]; on success emits it on [openJob] so the UI can show its progress screen. */
    fun resume(jobId: Long) {
        if (jobId in transient.value.resuming) return
        transient.update { it.copy(resuming = it.resuming + jobId, resumeFailed = false) }
        viewModelScope.launch {
            val ok = try {
                jobs.resume(jobId)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Resume failed for job $jobId", e)
                false
            }
            transient.update { it.copy(resuming = it.resuming - jobId, resumeFailed = !ok) }
            if (ok) openJobEvents.send(jobId)
        }
    }

    fun resumeErrorShown() = transient.update { it.copy(resumeFailed = false) }

    companion object {
        private const val TAG = "HomeViewModel"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                HomeViewModel(PhotoCompressorApp.graph(app).jobRepository)
            }
        }
    }
}

package app.photocompressor.ui.gallery

import android.app.Application
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * State of the in-app photo gallery. Unlike the system photo picker it has no selection limit.
 *
 * A gallery "session" starts each time the gallery is opened; the screen passes a token that survives rotation, so
 * the selection is kept across configuration changes but starts fresh (from what's already in the batch) next time.
 */
class GalleryViewModel(application: Application) : AndroidViewModel(application) {
    sealed interface Load {
        data object Loading : Load
        data class Loaded(val content: GalleryContent) : Load
        data object Failed : Load
    }

    var load by mutableStateOf<Load>(Load.Loading)
        private set

    /** Selected MediaStore ids. */
    val selected = mutableStateSetOf<Long>()

    /** Album filter; null shows all photos. */
    var album by mutableStateOf<Long?>(null)

    /** Ids that were already in the batch when the session started (pre-selected). */
    var initiallySelected: Set<Long> = emptySet()
        private set

    var access by mutableStateOf(GalleryAccess.NONE)
        private set

    private var session: String? = null
    private var loadJob: Job? = null

    fun startSession(token: String, alreadyAdded: Set<Long>) {
        if (session == token) return
        session = token
        initiallySelected = alreadyAdded
        selected.clear()
        selected.addAll(alreadyAdded)
        album = null
        reload()
    }

    fun reload() {
        val context = getApplication<Application>()
        access = galleryAccess(context)
        loadJob?.cancel()
        if (load !is Load.Loaded) load = Load.Loading
        loadJob = viewModelScope.launch {
            load = try {
                Load.Loaded(withContext(Dispatchers.IO) { queryGallery(context) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Couldn't read the photo library", e)
                Load.Failed
            }
        }
    }

    fun visiblePhotos(content: GalleryContent): List<GalleryPhoto> =
        album?.let { bucket -> content.photos.filter { it.bucketId == bucket } } ?: content.photos

    fun toggle(id: Long) {
        if (!selected.remove(id)) selected.add(id)
    }

    /** Selects every photo in [photos], or clears them all if they're already all selected. */
    fun toggleAll(photos: List<GalleryPhoto>) {
        if (photos.all { it.id in selected }) {
            selected.removeAll(photos.map { it.id }.toSet())
        } else {
            selected.addAll(photos.map { it.id })
        }
    }

    private companion object {
        const val TAG = "GalleryViewModel"
    }
}

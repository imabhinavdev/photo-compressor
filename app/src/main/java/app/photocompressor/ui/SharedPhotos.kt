package app.photocompressor.ui

import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate

/**
 * Photos shared into the app from another app's share sheet (ACTION_SEND / ACTION_SEND_MULTIPLE), waiting to
 * be picked up by the setup screen that MainActivity navigates to. Process-wide so the hand-off survives the
 * navigation; a setup screen takes them exactly once with [take].
 */
object SharedPhotoInbox : SharedInbox()

/** Same hand-off for shared videos, taken by the video setup screen. */
object SharedVideoInbox : SharedInbox()

abstract class SharedInbox {
    private val _pending = MutableStateFlow<List<Uri>>(emptyList())
    val pending: StateFlow<List<Uri>> = _pending.asStateFlow()

    fun offer(uris: List<Uri>) {
        if (uris.isNotEmpty()) _pending.value = uris
    }

    /** Returns the pending items and clears the inbox. */
    fun take(): List<Uri> = _pending.getAndUpdate { emptyList() }
}

/** Files shared from another app, split by the screen that handles them. */
class SharedMedia(val photos: List<Uri>, val videos: List<Uri>)

/** The photos and videos carried by a share [intent]. [typeOf] is asked only when the intent mixes types. */
fun sharedMedia(intent: Intent, typeOf: (Uri) -> String?): SharedMedia {
    val uris = sharedUris(intent)
    val type = intent.type
    return when {
        type?.startsWith("video/") == true -> SharedMedia(emptyList(), uris)
        type == null || type.startsWith("image/") -> SharedMedia(uris, emptyList())
        else -> {
            val types = uris.associateWith { typeOf(it).orEmpty() }
            SharedMedia(uris.filter { types.getValue(it).startsWith("image/") }, uris.filter { types.getValue(it).startsWith("video/") })
        }
    }
}

private fun sharedUris(intent: Intent): List<Uri> {
    val uris = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
        Intent.ACTION_SEND_MULTIPLE ->
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
        else -> return emptyList()
    }
    // Some senders put the URIs only in ClipData.
    val fromClip = if (uris.isEmpty()) {
        intent.clipData?.let { clip -> (0 until clip.itemCount).mapNotNull { clip.getItemAt(it).uri } }.orEmpty()
    } else {
        emptyList()
    }
    return (uris + fromClip).filter { it.scheme == "content" }.distinct()
}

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
object SharedPhotoInbox {
    private val _pending = MutableStateFlow<List<Uri>>(emptyList())
    val pending: StateFlow<List<Uri>> = _pending.asStateFlow()

    fun offer(uris: List<Uri>) {
        if (uris.isNotEmpty()) _pending.value = uris
    }

    /** Returns the pending photos and clears the inbox. */
    fun take(): List<Uri> = _pending.getAndUpdate { emptyList() }
}

/** The image URIs carried by a share intent, or an empty list if [intent] isn't an image share. */
fun sharedImageUris(intent: Intent): List<Uri> {
    val type = intent.type
    if (type != null && !type.startsWith("image/")) return emptyList()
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

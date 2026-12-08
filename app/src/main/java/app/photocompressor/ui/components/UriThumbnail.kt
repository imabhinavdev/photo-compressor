package app.photocompressor.ui.components

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BrokenImage
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.photocompressor.R

private sealed interface ThumbState {
    data object Loading : ThumbState
    data class Loaded(val bitmap: Bitmap) : ThumbState
    data object Failed : ThumbState
}

/**
 * Implementation of [UriThumbnail]. Cached thumbnails show immediately; otherwise a neutral placeholder is shown
 * while decoding off the main thread. Leaving composition cancels the load.
 */
@Composable
internal fun UriThumbnailImpl(uri: Uri?, contentDescription: String?, modifier: Modifier, targetSizePx: Int) {
    val context = LocalContext.current.applicationContext
    val initial = remember(uri, targetSizePx) {
        when (val cached = uri?.let { ThumbnailLoader.cached(it, targetSizePx) }) {
            null -> if (uri == null) ThumbState.Failed else ThumbState.Loading
            else -> ThumbState.Loaded(cached)
        }
    }
    val state by produceState(initialValue = initial, uri, targetSizePx) {
        if (uri == null || initial is ThumbState.Loaded) {
            value = initial
            return@produceState
        }
        value = ThumbState.Loading
        val bitmap = ThumbnailLoader.load(context, uri, targetSizePx)
        value = if (bitmap != null) ThumbState.Loaded(bitmap) else ThumbState.Failed
    }

    val semanticsModifier = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription }
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .clipToBounds()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .then(semanticsModifier),
        contentAlignment = Alignment.Center,
    ) {
        when (val s = state) {
            is ThumbState.Loaded -> Image(
                bitmap = remember(s.bitmap) { s.bitmap.asImageBitmap() },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
            ThumbState.Loading -> Icon(
                Icons.Outlined.Image,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f),
            )
            ThumbState.Failed -> Icon(
                Icons.Outlined.BrokenImage,
                contentDescription = stringResource(R.string.shell_thumbnail_error),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

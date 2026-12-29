package app.photocompressor.ui.video

import android.net.Uri
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.ui.components.UriThumbnail
import app.photocompressor.ui.job.IntentActions

/** Thumbnails of the original (unless it was replaced) and the result, each opening in the user's video player. */
@Composable
fun VideoResultPreview(original: Uri?, compressed: Uri) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (original != null) Playable(original, R.string.video_play_original, Modifier.weight(1f))
        Playable(compressed, R.string.video_play_compressed, Modifier.weight(1f))
    }
}

@Composable
private fun Playable(uri: Uri, @StringRes label: Int, modifier: Modifier) {
    val context = LocalContext.current
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        UriThumbnail(uri, contentDescription = null, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)), targetSizePx = 512)
        OutlinedButton(
            onClick = {
                if (!IntentActions.openImage(context, uri, "video/*")) {
                    Toast.makeText(context, R.string.video_cannot_play, Toast.LENGTH_SHORT).show()
                }
            },
            modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(label)) }
    }
}

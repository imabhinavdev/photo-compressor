package app.photocompressor.ui.job

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.UnfoldMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import app.photocompressor.R
import app.photocompressor.ui.components.Fmt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private sealed interface Preview {
    data object Loading : Preview
    data object Unavailable : Preview
    data class Ready(val bitmap: Bitmap) : Preview
}

private const val MAX_ZOOM = 6f
private const val MAX_PREVIEW_SIDE = 2048

/**
 * Interactive before/after view: the original ("Before", left of the divider) over the result ("After"),
 * a draggable vertical divider (also adjustable with an accessible slider), and pinch-to-zoom + pan shared by
 * both layers (double-tap resets). Both images are decoded at display size off the main thread and recycled
 * when this leaves the composition.
 *
 * [beforeUri] may be null or unreadable (e.g. the original was replaced in place); then only the result is
 * shown together with [beforeUnavailableNote] or a generic note.
 */
@Composable
fun BeforeAfterComparison(
    beforeUri: Uri?,
    afterUri: Uri?,
    beforeBytes: Long?,
    afterBytes: Long?,
    modifier: Modifier = Modifier,
    beforeUnavailableNote: String? = null,
) {
    val context = LocalContext.current.applicationContext
    val windowWidth = LocalWindowInfo.current.containerSize.width
    // Constant for the lifetime of a configuration, so previews are decoded once per screen.
    val targetPx = (windowWidth * 3 / 2).coerceIn(512, MAX_PREVIEW_SIDE)
    var fraction by rememberSaveable { mutableFloatStateOf(0.5f) }

    // Keyed so a different item replaces the whole subtree: bitmaps are recycled together with the nodes
    // drawing them, never while still on screen.
    key(beforeUri, afterUri, targetPx) {
        var scale by remember { mutableFloatStateOf(1f) }
        var pan by remember { mutableStateOf(Offset.Zero) }
        val before by rememberPreview(context, beforeUri, targetPx)
        val after by rememberPreview(context, afterUri, targetPx)
        val ref = (after as? Preview.Ready)?.bitmap ?: (before as? Preview.Ready)?.bitmap
        val ratio = ref?.let { it.width.toFloat() / it.height }?.coerceIn(0.6f, 2.5f) ?: (4f / 3f)
        val showBefore = before is Preview.Ready
        val currentScale by rememberUpdatedState(scale)
        val description = stringResource(R.string.flows_compare_description)

        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BoxWithConstraints(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(ratio)
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clipToBounds()
                    .semantics { contentDescription = description }
                    .pointerInput(showBefore) {
                        if (!showBefore) return@pointerInput
                        detectHorizontalDragGestures { change, dragAmount ->
                            if (currentScale <= 1f) {
                                fraction = (fraction + dragAmount / size.width).coerceIn(0f, 1f)
                                change.consume()
                            }
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(onDoubleTap = {
                            scale = 1f
                            pan = Offset.Zero
                        })
                    }
                    .pointerInput(Unit) {
                        // Pinch always zooms; one-finger pan only while zoomed, so page scrolling still works.
                        awaitEachGesture {
                            awaitFirstDown(requireUnconsumed = false)
                            do {
                                val event = awaitPointerEvent()
                                if (event.changes.any { it.isConsumed }) break
                                val pointers = event.changes.count { it.pressed }
                                if (pointers >= 2 || scale > 1f) {
                                    val newScale = (scale * event.calculateZoom()).coerceIn(1f, MAX_ZOOM)
                                    val maxX = size.width * (newScale - 1f) / 2f
                                    val maxY = size.height * (newScale - 1f) / 2f
                                    val moved = pan + event.calculatePan()
                                    scale = newScale
                                    pan = Offset(moved.x.coerceIn(-maxX, maxX), moved.y.coerceIn(-maxY, maxY))
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                }
                            } while (event.changes.any { it.pressed })
                        }
                    },
            ) {
                val widthPx = constraints.maxWidth.toFloat()
                val layer = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                        translationX = pan.x
                        translationY = pan.y
                    }
                when (val a = after) {
                    is Preview.Ready -> Image(a.bitmap.asImageBitmap(), null, layer, contentScale = ContentScale.Fit)
                    Preview.Loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    Preview.Unavailable -> Text(
                        stringResource(R.string.flows_compare_after_unavailable),
                        Modifier.align(Alignment.Center).padding(16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                val b = before
                if (b is Preview.Ready) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .drawWithContent {
                                clipRect(right = size.width * fraction) { this@drawWithContent.drawContent() }
                            },
                    ) {
                        Image(b.bitmap.asImageBitmap(), null, layer, contentScale = ContentScale.Fit)
                    }
                    DividerHandle(fractionPx = widthPx * fraction)
                }
                CornerLabel(
                    text = labelWithSize(stringResource(R.string.flows_compare_before), beforeBytes),
                    visible = showBefore,
                    modifier = Modifier.align(Alignment.TopStart),
                )
                CornerLabel(
                    text = labelWithSize(stringResource(R.string.flows_compare_after), afterBytes),
                    visible = true,
                    modifier = Modifier.align(Alignment.TopEnd),
                )
            }
            if (showBefore) {
                val sliderLabel = stringResource(R.string.flows_compare_slider)
                val stateText = stringResource(R.string.flows_compare_slider_state, (fraction * 100).roundToInt())
                Slider(
                    value = fraction,
                    onValueChange = { fraction = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .semantics {
                            contentDescription = sliderLabel
                            stateDescription = stateText
                        },
                )
            } else if (before is Preview.Unavailable) {
                Text(
                    beforeUnavailableNote ?: stringResource(R.string.flows_compare_before_unavailable),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                stringResource(R.string.flows_compare_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun rememberPreview(context: android.content.Context, uri: Uri?, targetPx: Int) =
    produceState<Preview>(initialValue = if (uri == null) Preview.Unavailable else Preview.Loading, uri, targetPx) {
        if (uri == null) {
            value = Preview.Unavailable
            return@produceState
        }
        value = Preview.Loading
        val bitmap = withContext(Dispatchers.IO) { PreviewDecoder.decode(context, uri, targetPx) }
        value = if (bitmap != null) Preview.Ready(bitmap) else Preview.Unavailable
        awaitDispose { bitmap?.recycle() }
    }

@Composable
private fun DividerHandle(fractionPx: Float) {
    val density = LocalDensity.current
    val x = with(density) { fractionPx.toDp() }
    Box(Modifier.fillMaxHeight().offset(x = x - 1.dp).width(2.dp).background(Color.White.copy(alpha = 0.9f)))
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
        Surface(
            shape = CircleShape,
            color = Color.White,
            contentColor = Color.Black,
            shadowElevation = 2.dp,
            modifier = Modifier.offset(x = x - 16.dp).size(32.dp),
        ) {
            Icon(
                Icons.Outlined.UnfoldMore,
                contentDescription = null,
                modifier = Modifier.padding(4.dp).graphicsLayer { rotationZ = 90f },
            )
        }
    }
}

@Composable
private fun CornerLabel(text: String, visible: Boolean, modifier: Modifier) {
    if (!visible) return
    Surface(
        color = Color.Black.copy(alpha = 0.55f),
        contentColor = Color.White,
        shape = RoundedCornerShape(6.dp),
        modifier = modifier.padding(8.dp),
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    }
}

private fun labelWithSize(label: String, bytes: Long?): String = if (bytes != null) "$label · ${Fmt.bytes(bytes)}" else label

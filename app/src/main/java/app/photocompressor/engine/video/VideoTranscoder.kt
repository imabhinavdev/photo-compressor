package app.photocompressor.engine.video

import androidx.media3.transformer.EditedMediaItemSequence
import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.container.Mp4TimestampData
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** Runs one Media3 export with the device's own encoder. */
@OptIn(UnstableApi::class)
class VideoTranscoder(private val context: Context) {

    /**
     * Writes [plan]'s result for [uri] to [out]. Throws [ExportException] on failure. Cancelling the coroutine
     * stops the encoder; the caller deletes the partial file. Location and other personal metadata are not
     * copied; the capture date is.
     */
    suspend fun run(uri: Uri, plan: VideoPlan, removeAudio: Boolean, out: File, toneMap: Boolean = false, onProgress: (Float) -> Unit): ExportResult =
        // Transformer must be used from one looper thread; its decoding and encoding run on threads of its own.
        withContext(Dispatchers.Main) {
            val finished = CompletableDeferred<ExportResult>()
            val transformer = build(plan, object : Transformer.Listener {
                override fun onCompleted(composition: Composition, result: ExportResult) {
                    finished.complete(result)
                }

                override fun onError(composition: Composition, result: ExportResult, exception: ExportException) {
                    finished.completeExceptionally(exception)
                }
            })
            val shortSide = (plan as? VideoPlan.Encode)?.shortSide
            val item = EditedMediaItem.Builder(MediaItem.fromUri(uri)).setRemoveAudio(removeAudio)
            if (shortSide != null) {
                val resize = Presentation.createForShortSide(shortSide)
                item.setEffects(Effects(emptyList(), listOf(resize)))
            }
            try {
                val composition = Composition.Builder(EditedMediaItemSequence.Builder(item.build()).build())
                if (toneMap) composition.setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                transformer.start(composition.build(), out.path)
                val holder = ProgressHolder()
                while (true) {
                    val result = withTimeoutOrNull(PROGRESS_INTERVAL_MS) { finished.await() }
                    if (result != null) return@withContext result
                    if (transformer.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) {
                        onProgress(holder.progress / 100f)
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                error("unreachable")
            } finally {
                if (!finished.isCompleted) transformer.cancel()
            }
        }

    private fun build(plan: VideoPlan, listener: Transformer.Listener): Transformer {
        val muxer = InAppMp4Muxer.Factory { entries -> entries.retainAll { it is Mp4TimestampData } }
            // Streamable files reserve several hundred KB up front, which can outweigh the savings on short clips.
            .setAttemptStreamableOutputEnabled(false)
        val builder = Transformer.Builder(context).setMuxerFactory(muxer).addListener(listener)
            // The default of 10 s fails slow phones and videos still being downloaded, which only pause for a while.
            .setMaxDelayBetweenMuxerSamplesMs(STALL_LIMIT_MS)
        if (plan is VideoPlan.Encode) {
            // Non-default settings also force a real re-encode instead of a stream copy.
            val settings = VideoEncoderSettings.Builder()
                .setBitrate(plan.bitrate)
                .setiFrameIntervalSeconds(KEYFRAME_SECONDS)
                .build()
            builder
                .setVideoMimeType(if (plan.codec == VideoCodec.HEVC) MimeTypes.VIDEO_H265 else MimeTypes.VIDEO_H264)
                .setEncoderFactory(
                    DefaultEncoderFactory.Builder(context).setRequestedVideoEncoderSettings(settings).build(),
                )
        }
        return builder.build()
    }

    private companion object {
        const val PROGRESS_INTERVAL_MS = 250L
        const val STALL_LIMIT_MS = 60_000L
        const val KEYFRAME_SECONDS = 2f
    }
}

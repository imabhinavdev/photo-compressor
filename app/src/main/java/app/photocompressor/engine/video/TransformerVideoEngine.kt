package app.photocompressor.engine.video

import android.content.Context
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.text.format.Formatter
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.ExportException
import app.photocompressor.engine.EncodedOutput
import app.photocompressor.engine.EngineResult
import app.photocompressor.engine.SourceImage
import app.photocompressor.engine.VideoEngine
import app.photocompressor.engine.VideoInfo
import app.photocompressor.engine.VideoInspectResult
import app.photocompressor.model.ItemReason
import app.photocompressor.model.VideoFormat
import app.photocompressor.model.VideoSettings
import app.photocompressor.storage.AndroidStorageSpace
import app.photocompressor.storage.StorageRules
import app.photocompressor.storage.StorageSpace
import app.photocompressor.storage.isOutOfSpace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** Compresses videos to MP4 with the device's own encoder. See [VideoPlanner] for what it decides to do. */
class TransformerVideoEngine(
    private val context: Context,
    private val space: StorageSpace = AndroidStorageSpace(context),
) : VideoEngine {
    private val inspector = VideoInspector(context)
    private val transcoder = VideoTranscoder(context)

    /** Phones have few hardware encoders, so jobs running side by side take turns. */
    private val encoding = Mutex()

    override val hasFastEncoder: Boolean by lazy { hasHardwareEncoder(MediaFormat.MIMETYPE_VIDEO_AVC) }
    private val canEncodeHevc: Boolean by lazy { hasHardwareEncoder(MediaFormat.MIMETYPE_VIDEO_HEVC) }

    private class Source(val info: VideoInfo, val probe: VideoProbe)
    private class Unreadable(val reason: ItemReason, message: String) : Exception(message)

    override suspend fun inspect(source: SourceImage): VideoInspectResult = withContext(Dispatchers.IO) {
        try {
            VideoInspectResult.Ok(open(source).info)
        } catch (e: Unreadable) {
            VideoInspectResult.Unsupported(e.reason, e.message.orEmpty())
        }
    }

    override suspend fun compress(
        source: SourceImage,
        settings: VideoSettings,
        workDir: File,
        replacing: Boolean,
        onProgress: (Float) -> Unit,
    ): EngineResult = withContext(Dispatchers.IO) {
        workDir.mkdirs()
        val src = try {
            open(source)
        } catch (e: Unreadable) {
            return@withContext EngineResult.Failed(null, e.reason, e.message.orEmpty())
        }
        val out = File(workDir, "output.mp4")
        var keep = false
        try {
            val result = encoding.withLock { run(source.uri, src, settings, out, replacing, onProgress) }
            keep = result is EngineResult.Compressed
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failure(src, settings, e)
        } finally {
            if (!keep) out.delete()
        }
    }

    private suspend fun run(uri: Uri, src: Source, settings: VideoSettings, out: File, replacing: Boolean, onProgress: (Float) -> Unit): EngineResult {
        val info = src.info
        val probe = src.probe
        val facts = probe.facts(info.sizeBytes)
        val plan = VideoPlanner.plan(
            facts, settings.preset, settings.maxResolution.shortSide, settings.removeAudio, canEncodeHevc,
        )
        if (plan == VideoPlan.AlreadySmall) return alreadySmall(info)

        // Checked before the work starts, so a video that can't fit doesn't fail after minutes of encoding.
        val needed = StorageRules.requiredVideoBytes(info.sizeBytes, VideoPlanner.estimateOutputBytes(plan, facts, settings.removeAudio), replacing)
        val free = minOf(space.availableInternalBytes(), space.availableSharedBytes())
        if (free < needed) return EngineResult.Failed(info, ItemReason.INSUFFICIENT_STORAGE, notEnoughSpace(needed, free))

        val toneMap = probe.isHdr && plan is VideoPlan.Encode && plan.codec == VideoCodec.H264
        transcoder.run(uri, plan, settings.removeAudio, out, toneMap, onProgress)
        onProgress(1f)

        val size = out.length()
        val smaller = if (plan == VideoPlan.DropAudioOnly) {
            size < info.sizeBytes
        } else {
            size <= info.sizeBytes * MAX_SHARE && info.sizeBytes - size >= MIN_SAVED_BYTES
        }
        if (!smaller) return alreadySmall(info)

        val result = verified(out, probe) ?: return EngineResult.Failed(info, ItemReason.CORRUPT, "The compressed video didn't pass its check, so it was discarded.")
        val lowered = VideoPlanner.resolutionWasLowered(
            minOf(probe.width, probe.height), settings.maxResolution.shortSide, minOf(result.width, result.height),
        )
        val notes = buildList {
            if (lowered) add("This device can't encode video at the resolution you chose, so it was lowered to ${result.width} × ${result.height}.")
            if (settings.removeAudio && info.hasAudio) add("Audio was removed.")
            if (probe.location != null) add("The location stored in the video was removed.")
            if (probe.isHdr && !result.isHdr) add("HDR colors were converted to standard colors.")
            if (losesAudioTracks(probe, settings)) add("Only the first audio track was kept.")
            if (probe.losesPictureOrText) add("Extra tracks such as subtitles were not kept.")
        }
        return EngineResult.Compressed(
            info,
            EncodedOutput(
                file = out,
                format = VideoFormat.MP4,
                width = result.width,
                height = result.height,
                sizeBytes = size,
                quality = null,
                lossless = plan == VideoPlan.DropAudioOnly,
                notes = notes,
                keepOriginalReason = when {
                    probe.losesPictureOrText || losesAudioTracks(probe, settings) ->
                        "This video has extra audio, video or subtitle tracks that would be lost, so the original was kept. You can save a copy instead."
                    lowered ->
                        "This device can only encode this video at a lower resolution (${result.width} × ${result.height}), so the original was kept. Choose a lower maximum resolution, or save a copy instead."
                    probe.isHdr && !result.isHdr ->
                        "This device can't keep this video's HDR colors, so the original was kept. You can save a copy instead."
                    else -> null
                },
            ),
        )
    }

    private fun losesAudioTracks(probe: VideoProbe, settings: VideoSettings) = !settings.removeAudio && probe.audioTracks > 1

    private fun alreadySmall(info: VideoInfo) =
        EngineResult.Skipped(info, ItemReason.ALREADY_OPTIMIZED, "This video is already about as small as these settings would make it.")

    /** Facts of [out] if it opens, shows a picture and is as long as the source; null otherwise. */
    private fun verified(out: File, source: VideoProbe): VideoProbe? {
        val probe = inspector.probe(Uri.fromFile(out), out.length()) ?: return null
        val tolerance = maxOf(1_000L, source.videoDurationMs / 50)
        if (probe.durationMs < source.videoDurationMs - tolerance) return null
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(out.path)
            // Near the end, so a file cut short is caught as well as one that doesn't decode.
            val nearEndUs = (probe.durationMs - 500).coerceAtLeast(0) * 1000
            retriever.getScaledFrameAtTime(nearEndUs, MediaMetadataRetriever.OPTION_PREVIOUS_SYNC, 64, 64)?.let { probe }
        } finally {
            retriever.release()
        }
    }

    private fun open(source: SourceImage): Source {
        try {
            val size = context.contentResolver.openAssetFileDescriptor(source.uri, "r")?.use { it.length }?.takeIf { it > 0 }
                ?: source.sizeBytes?.takeIf { it > 0 }
                ?: throw Unreadable(ItemReason.NOT_AVAILABLE_OFFLINE, "This video isn't fully stored on the device. Download it first, then try again.")
            val header = context.contentResolver.openInputStream(source.uri)?.use { it.readUpTo(HEADER_BYTES) } ?: ByteArray(0)
            val probe = inspector.probe(source.uri, size) ?: throw unsupported()
            val format = VideoFormat.sniff(header) ?: VideoFormat.fromMimeType(probe.containerMime) ?: throw unsupported()
            return Source(VideoInfo(format, size, probe.width, probe.height, probe.durationMs, probe.audioTracks > 0), probe)
        } catch (e: Unreadable) {
            throw e
        } catch (e: FileNotFoundException) {
            throw accessDenied()
        } catch (e: SecurityException) {
            throw accessDenied()
        } catch (e: IOException) {
            throw unsupported()
        } catch (e: RuntimeException) {
            // MediaExtractor and MediaMetadataRetriever report unreadable files this way.
            throw unsupported()
        }
    }

    private fun unsupported() = Unreadable(ItemReason.UNSUPPORTED_FORMAT, "This video can't be read. It may be damaged or use a format this device doesn't support.")
    private fun accessDenied() = Unreadable(ItemReason.ACCESS_DENIED, "This video can't be opened. It may have been moved or deleted, or access expired. Select it again.")

    @OptIn(UnstableApi::class)
    private fun failure(src: Source, settings: VideoSettings, e: Exception): EngineResult.Failed {
        val info = src.info
        Log.w(TAG, "Video export failed: ${(e as? ExportException)?.errorCodeName ?: e.javaClass.simpleName}")
        if (e.isOutOfSpace()) {
            return EngineResult.Failed(info, ItemReason.INSUFFICIENT_STORAGE, "Your device ran out of storage while compressing this video.")
        }
        // Sound tracks Android can't read are missing from the probe, so the exporter's own report is what tells.
        if (!settings.removeAudio && (e as? ExportException)?.codecInfo?.isVideo == false) {
            return EngineResult.Failed(info, ItemReason.UNSUPPORTED_FORMAT, "This device can't read this video's sound. Turn on Remove audio to compress it without sound.")
        }
        return when ((e as? ExportException)?.errorCode) {
            ExportException.ERROR_CODE_VIDEO_FRAME_PROCESSING_FAILED -> EngineResult.Failed(
                info, ItemReason.UNSUPPORTED_FORMAT,
                if (src.probe.isHdr) "This device can't convert this HDR video, so it can't be compressed here." else "This device couldn't process the video's picture.",
            )
            ExportException.ERROR_CODE_IO_FILE_NOT_FOUND, ExportException.ERROR_CODE_IO_NO_PERMISSION ->
                EngineResult.Failed(info, ItemReason.ACCESS_DENIED, accessDenied().message.orEmpty())
            ExportException.ERROR_CODE_DECODER_INIT_FAILED, ExportException.ERROR_CODE_DECODING_FAILED,
            ExportException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED,
            -> EngineResult.Failed(info, ItemReason.UNSUPPORTED_FORMAT, "This device can't play back this video, so it can't be compressed here.")
            ExportException.ERROR_CODE_ENCODER_INIT_FAILED, ExportException.ERROR_CODE_ENCODING_FAILED,
            ExportException.ERROR_CODE_ENCODING_FORMAT_UNSUPPORTED,
            -> EngineResult.Failed(info, ItemReason.FORMAT_UNAVAILABLE, "This device couldn't encode the video at this size. Try a lower maximum resolution.")
            ExportException.ERROR_CODE_MUXING_TIMEOUT ->
                EngineResult.Failed(info, ItemReason.UNKNOWN, "Compression stopped making progress. Close other apps, then try again or choose a lower maximum resolution.")
            else -> EngineResult.Failed(info, ItemReason.UNKNOWN, "Something went wrong while compressing this video.")
        }
    }

    private fun notEnoughSpace(needed: Long, free: Long): String =
        "This video needs about ${Formatter.formatShortFileSize(context, needed)} of free storage, and ${Formatter.formatShortFileSize(context, free)} is free."

    private fun hasHardwareEncoder(mime: String): Boolean = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { c ->
            c.isEncoder && c.isHardwareAccelerated && c.supportedTypes.any { it.equals(mime, ignoreCase = true) }
        }
    } catch (_: RuntimeException) {
        false
    }

    private fun java.io.InputStream.readUpTo(n: Int): ByteArray {
        val buffer = ByteArray(n)
        var read = 0
        while (read < n) {
            val r = read(buffer, read, n - read)
            if (r < 0) break
            read += r
        }
        return buffer.copyOf(read)
    }

    private companion object {
        const val TAG = "VideoEngine"
        const val HEADER_BYTES = 512
        const val MAX_SHARE = 0.97
        const val MIN_SAVED_BYTES = 2_048L
    }
}

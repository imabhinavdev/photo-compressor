package app.photocompressor.engine.video

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri

/** What is inside a video file, read from its headers. Dimensions are visual (rotation applied). */
data class VideoProbe(
    val containerMime: String?,
    val videoMime: String,
    val width: Int,
    val height: Int,
    val frameRate: Float,
    val durationMs: Long,
    val videoBitrate: Long,
    val audioBitrate: Long,
    val audioTracks: Int,
    /** A second picture or subtitles, which the output can't keep. Camera sensor data is not counted. */
    val losesPictureOrText: Boolean,
    val videoDurationMs: Long,
    val isHdr: Boolean,
    /** Location string stored in the file, if any. */
    val location: String?,
    val captureDate: String?,
) {
    fun facts(sizeBytes: Long) = VideoFacts(
        width, height, frameRate, durationMs, sizeBytes, videoBitrate, audioBitrate,
        isHevc = videoMime == MediaFormat.MIMETYPE_VIDEO_HEVC || videoMime == MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION,
    )
}

class VideoInspector(private val context: Context) {

    /** Reads headers only. Returns null when the file has no readable video track; I/O errors propagate. */
    fun probe(uri: Uri, sizeBytes: Long): VideoProbe? {
        var videoFormat: MediaFormat? = null
        var audioFormat: MediaFormat? = null
        var audioTracks = 0
        var extras = false
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME).orEmpty()
                when {
                    mime.startsWith("video/") -> if (videoFormat == null) videoFormat = f else extras = true
                    mime.startsWith("audio/") -> {
                        audioTracks++
                        if (audioFormat == null) audioFormat = f
                    }
                    mime.startsWith("text/") || mime in SUBTITLE_MIMES -> extras = true
                }
            }
        } finally {
            extractor.release()
        }
        val video = videoFormat ?: return null

        val retriever = MediaMetadataRetriever()
        try {
            retriever.setDataSource(context, uri)
            fun meta(key: Int): String? = retriever.extractMetadata(key)
            val storedW = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
            val storedH = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
            if (storedW <= 0 || storedH <= 0) return null
            val rotation = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            val sideways = rotation % 180 != 0
            val durationMs = meta(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 }
                ?: (video.longOr(MediaFormat.KEY_DURATION, 0L) / 1000)
            val total = if (durationMs > 0) sizeBytes * 8_000 / durationMs else 0L
            val audioRate = audioFormat?.let { it.longOr(MediaFormat.KEY_BIT_RATE, DEFAULT_AUDIO_BITRATE) } ?: 0L
            val videoRate = video.longOr(MediaFormat.KEY_BIT_RATE, 0L).takeIf { it in 1..total }
                ?: (total - audioRate).coerceAtLeast(0L)
            val frames = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_FRAME_COUNT)?.toLongOrNull()
            val fps = if (frames != null && durationMs > 0) {
                frames * 1000f / durationMs
            } else {
                video.longOr(MediaFormat.KEY_FRAME_RATE, 30L).toFloat()
            }
            val transfer = video.longOr(MediaFormat.KEY_COLOR_TRANSFER, 0L).toInt()
            return VideoProbe(
                containerMime = meta(MediaMetadataRetriever.METADATA_KEY_MIMETYPE),
                videoMime = video.getString(MediaFormat.KEY_MIME).orEmpty(),
                width = if (sideways) storedH else storedW,
                height = if (sideways) storedW else storedH,
                frameRate = fps,
                durationMs = durationMs,
                videoBitrate = videoRate,
                audioBitrate = audioRate,
                audioTracks = audioTracks,
                losesPictureOrText = extras,
                videoDurationMs = video.longOr(MediaFormat.KEY_DURATION, durationMs * 1000) / 1000,
                isHdr = transfer == MediaFormat.COLOR_TRANSFER_HLG || transfer == MediaFormat.COLOR_TRANSFER_ST2084,
                location = meta(MediaMetadataRetriever.METADATA_KEY_LOCATION),
                captureDate = meta(MediaMetadataRetriever.METADATA_KEY_DATE),
            )
        } finally {
            retriever.release()
        }
    }

    private fun MediaFormat.longOr(key: String, fallback: Long): Long = try {
        if (containsKey(key)) getNumber(key)?.toLong() ?: fallback else fallback
    } catch (_: ClassCastException) {
        fallback
    }

    private companion object {
        val SUBTITLE_MIMES = setOf("application/x-subrip", "application/ttml+xml", "application/x-quicktime-tx3g", "application/pgs", "application/vobsub", "application/x-mp4-vtt")
        const val DEFAULT_AUDIO_BITRATE = 128_000L
    }
}

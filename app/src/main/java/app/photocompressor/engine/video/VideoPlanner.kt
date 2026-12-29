package app.photocompressor.engine.video

import app.photocompressor.model.Preset
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

enum class VideoCodec { H264, HEVC }

/** Facts the planner needs. Dimensions are visual (rotation applied). */
data class VideoFacts(
    val width: Int,
    val height: Int,
    val frameRate: Float,
    val durationMs: Long,
    val sizeBytes: Long,
    /** Bits per second of the video track alone (measured or estimated). */
    val videoBitrate: Long,
    val audioBitrate: Long,
    val isHevc: Boolean,
)

sealed interface VideoPlan {
    /** Encoding would not make the file meaningfully smaller. */
    data object AlreadySmall : VideoPlan

    /** Keep the picture untouched and only drop the audio track. */
    data object DropAudioOnly : VideoPlan

    /** Re-encode. [shortSide] is null when the resolution is kept. */
    data class Encode(val codec: VideoCodec, val bitrate: Int, val shortSide: Int?) : VideoPlan
}

/** Decides how to compress a video. Pure Kotlin, so every rule is unit-tested on the JVM. */
object VideoPlanner {
    /** Below this share of the current size, re-encoding is worth the time and the quality cost. */
    const val WORTHWHILE = 0.90
    private const val PIXELS_1080P = 1920.0 * 1080.0
    private const val HEVC_FACTOR = 0.65
    private const val MIN_BITRATE = 150_000.0
    /** Encoders treat the bitrate as a goal, not a limit. */
    private const val ESTIMATE_HEADROOM = 1.25

    fun plan(facts: VideoFacts, preset: Preset, maxShortSide: Int?, removeAudio: Boolean, canEncodeHevc: Boolean): VideoPlan {
        val short = min(facts.width, facts.height)
        val target = maxShortSide?.takeIf { it in 1 until short }
        val scale = if (target == null) 1.0 else target.toDouble() / short
        val pixels = facts.width.toDouble() * facts.height * scale * scale
        // HEVC only when the source already is: such a video plays wherever the original did.
        val codec = if (facts.isHevc && canEncodeHevc) VideoCodec.HEVC else VideoCodec.H264

        val fps = facts.frameRate.takeIf { it > 0f }?.toDouble() ?: 30.0
        val wanted = base(preset) * (pixels / PIXELS_1080P).pow(0.75) * (fps / 30.0).pow(0.5) *
            (if (codec == VideoCodec.HEVC) HEVC_FACTOR else 1.0)
        // What the source spends at the output resolution, in output-codec terms: never spend more than that.
        val codecPenalty = if (facts.isHevc && codec == VideoCodec.H264) 1 / HEVC_FACTOR else 1.0
        val sourceEquivalent = facts.videoBitrate * scale.pow(1.5) * codecPenalty
        // Some recordings don't say how long they are, so their bitrate is unknown: encode and compare the sizes after.
        if (facts.videoBitrate <= 0) return VideoPlan.Encode(codec, wanted.coerceAtLeast(MIN_BITRATE).roundToInt(), target)
        val bitrate = min(wanted, sourceEquivalent).coerceAtLeast(MIN_BITRATE)

        if (bitrate <= facts.videoBitrate * WORTHWHILE) {
            return VideoPlan.Encode(codec, bitrate.roundToInt(), target)
        }
        return if (removeAudio && facts.audioBitrate > 0) VideoPlan.DropAudioOnly else VideoPlan.AlreadySmall
    }

    /** Roughly how large [plan]'s output will be, with some headroom, and never more than the source. */
    fun estimateOutputBytes(plan: VideoPlan, facts: VideoFacts, removeAudio: Boolean): Long {
        if (plan !is VideoPlan.Encode || facts.durationMs <= 0) return facts.sizeBytes
        val rate = plan.bitrate + if (removeAudio) 0L else facts.audioBitrate
        return min(facts.sizeBytes.toDouble(), rate / 8_000.0 * facts.durationMs * ESTIMATE_HEADROOM).toLong()
    }

    /**
     * True when the encoder fell back to a clearly lower resolution than asked for ([maxShortSide], or the
     * source's own). Encoders may round to a multiple of 16, which doesn't count.
     */
    fun resolutionWasLowered(sourceShortSide: Int, maxShortSide: Int?, outputShortSide: Int): Boolean {
        val expected = min(sourceShortSide, maxShortSide ?: sourceShortSide)
        return outputShortSide <= expected - 16
    }

    /** H.264 bits per second for 1080p at 30 frames per second. */
    private fun base(preset: Preset): Double = when (preset) {
        Preset.HIGH_QUALITY -> 8_000_000.0
        Preset.BALANCED -> 5_000_000.0
        Preset.MAXIMUM -> 2_500_000.0
    }
}

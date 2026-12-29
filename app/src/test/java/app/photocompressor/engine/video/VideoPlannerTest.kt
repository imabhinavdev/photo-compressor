package app.photocompressor.engine.video

import app.photocompressor.model.Preset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoPlannerTest {
    private fun facts(w: Int = 1920, h: Int = 1080, fps: Float = 30f, video: Long = 17_000_000, audio: Long = 128_000, hevc: Boolean = false) =
        VideoFacts(w, h, fps, 60_000, (video + audio) * 60 / 8, video, audio, hevc)

    private fun plan(f: VideoFacts, p: Preset = Preset.BALANCED, max: Int? = null, mute: Boolean = false, hevcOk: Boolean = true) =
        VideoPlanner.plan(f, p, max, mute, hevcOk)

    private fun encode(p: VideoPlan) = p as VideoPlan.Encode

    @Test fun phoneVideoUsesPresetBitrate() {
        assertEquals(VideoPlan.Encode(VideoCodec.H264, 5_000_000, null), plan(facts()))
        assertTrue(encode(plan(facts(), Preset.HIGH_QUALITY)).bitrate > encode(plan(facts(), Preset.MAXIMUM)).bitrate)
    }

    @Test fun portraitAndLandscapeArePlannedAlike() =
        assertEquals(plan(facts(), max = 720), plan(facts(w = 1080, h = 1920), max = 720))

    @Test fun neverUpscales() {
        assertEquals(null, encode(plan(facts(w = 1280, h = 720), max = 1080)).shortSide)
        assertEquals(null, encode(plan(facts(), max = 1080)).shortSide)
        assertEquals(480, encode(plan(facts(), max = 480)).shortSide)
    }

    @Test fun smallVideoIsSkippedOrOnlyMuted() {
        val small = facts(video = 3_000_000)
        assertEquals(VideoPlan.AlreadySmall, plan(small))
        assertEquals(VideoPlan.DropAudioOnly, plan(small, mute = true))
        assertEquals(VideoPlan.AlreadySmall, plan(facts(video = 3_000_000, audio = 0), mute = true))
    }

    @Test fun downscalingNeverSpendsMoreThanTheSource() {
        val p = encode(plan(facts(video = 3_000_000), Preset.HIGH_QUALITY, max = 720))
        assertTrue(p.bitrate < 3_000_000 * 0.6)
    }

    @Test fun hevcOnlyForHevcSourcesOnCapablePhones() {
        assertEquals(VideoCodec.HEVC, encode(plan(facts(hevc = true))).codec)
        assertEquals(VideoCodec.H264, encode(plan(facts(hevc = true), hevcOk = false)).codec)
        assertEquals(VideoCodec.H264, encode(plan(facts())).codec)
    }


    private val hourOf4k = VideoFacts(3840, 2160, 30f, 3_600_000, 20_000_000_000, 44_000_000, 128_000, isHevc = false)

    @Test
    fun `the expected size follows the bitrate and never exceeds the source`() {
        val plan = VideoPlan.Encode(VideoCodec.H264, 8_000_000, null)
        // 8.128 Mbps for an hour is 3.66 GB; a quarter is added as headroom.
        assertEquals(4_572_000_000, VideoPlanner.estimateOutputBytes(plan, hourOf4k, removeAudio = false))
        assertEquals(1_000_000, VideoPlanner.estimateOutputBytes(plan, hourOf4k.copy(sizeBytes = 1_000_000), removeAudio = false))
        assertEquals(1_000_000, VideoPlanner.estimateOutputBytes(plan, hourOf4k.copy(sizeBytes = 1_000_000, durationMs = 0), removeAudio = false))
    }

    @Test
    fun `a video of unknown length is encoded instead of being called small already`() {
        val plan = VideoPlanner.plan(hourOf4k.copy(durationMs = 0, videoBitrate = 0), Preset.BALANCED, null, removeAudio = false, canEncodeHevc = true)
        assertTrue(plan is VideoPlan.Encode && plan.bitrate > 5_000_000)
    }

    @Test
    fun `a resolution lowered by the encoder is noticed, but rounding is not`() {
        assertEquals(true, VideoPlanner.resolutionWasLowered(2160, null, 1080))
        assertEquals(true, VideoPlanner.resolutionWasLowered(2160, 1080, 720))
        assertEquals(false, VideoPlanner.resolutionWasLowered(2160, 1080, 1080))
        assertEquals(false, VideoPlanner.resolutionWasLowered(1080, null, 1072))
        assertEquals(false, VideoPlanner.resolutionWasLowered(480, 1080, 480))
    }
}

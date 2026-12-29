package app.photocompressor.model

import app.photocompressor.jobs.decodeSettings
import app.photocompressor.jobs.encodeSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoModelTest {
    private fun header(brand: String, type: String = "ftyp") = byteArrayOf(0, 0, 0, 24) + (type + brand).toByteArray(Charsets.ISO_8859_1)

    @Test fun containersAreToldApartByContent() {
        assertEquals(VideoFormat.MP4, VideoFormat.sniff(header("isom")))
        assertEquals(VideoFormat.MP4, VideoFormat.sniff(header("mp42")))
        assertEquals(VideoFormat.MOV, VideoFormat.sniff(header("qt  ")))
        assertEquals(VideoFormat.MOV, VideoFormat.sniff(header("", type = "wide")))
        assertEquals(VideoFormat.THREE_GP, VideoFormat.sniff(header("3gp4")))
        val ebml = byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte())
        assertEquals(VideoFormat.WEBM, VideoFormat.sniff(ebml + "..B..webm..".toByteArray()))
        assertEquals(VideoFormat.MKV, VideoFormat.sniff(ebml + "..B..matroska..".toByteArray()))
        assertNull(VideoFormat.sniff(ByteArray(0)))
        assertNull(VideoFormat.sniff("not a video at all".toByteArray()))
    }

    @Test fun storedFormatNamesRoundTripAndAreUnique() {
        val all: List<MediaContainer> = ImageFormat.entries + VideoFormat.entries
        assertEquals(all.size, all.map { it.name }.toSet().size)
        for (f in all) assertEquals(f, MediaContainer.fromName(f.name))
        assertNull(MediaContainer.fromName("NOPE"))
    }

    @Test fun jobsFromOlderVersionsStayPhotoJobs() {
        val old = decodeSettings("""{"compression":{"mode":{"type":"preset","preset":"MAXIMUM"}},"save":{"mode":"REPLACE"}}""")
        assertFalse(old.isVideo)
        assertEquals(CompressionMode.PresetMode(Preset.MAXIMUM), old.compression.mode)
        assertEquals(SaveMode.REPLACE, old.save.mode)
    }

    @Test fun videoSettingsSurviveStorage() {
        val s = JobSettings(video = VideoSettings(Preset.HIGH_QUALITY, VideoResolution.P720, removeAudio = true))
        assertEquals(s, decodeSettings(encodeSettings(s)))
        assertTrue(s.isVideo)
    }
}

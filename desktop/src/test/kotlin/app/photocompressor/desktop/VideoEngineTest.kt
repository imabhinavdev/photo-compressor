package app.photocompressor.desktop

import app.photocompressor.desktop.engine.Encoders
import app.photocompressor.desktop.engine.Result
import app.photocompressor.desktop.engine.VideoEngine
import app.photocompressor.model.Preset
import app.photocompressor.model.VideoResolution
import app.photocompressor.model.VideoSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class VideoEngineTest {
    private val dir = Media.dir()
    private val engine = VideoEngine()

    @Test fun videoGetsSmallerAndReportsProgress() = runBlocking {
        val file = Media.video(File(dir, "-odd name's.mov"), extra = listOf("-metadata", "creation_time=2024-05-06T07:08:09Z", "-metadata", "location=+12.9+77.5/"))
        val seen = ArrayList<Float>()
        val r = assertIs<Result.Compressed>(engine.compress(file, VideoSettings(), Media.dir()) { synchronized(seen) { seen += it } })
        assertTrue(r.file.length() < file.length() * 0.6)
        val p = assertNotNull(engine.probe(r.file))
        assertEquals("h264", p.codec)
        assertEquals(1, p.audioTracks)
        assertTrue(assertNotNull(p.captureDate).startsWith("2024-05-06T07:08:09"))
        assertFalse(p.hasLocation)
        assertEquals(seen.sorted(), seen)
        assertEquals(1f, seen.last())
    }

    @Test fun rotationSizeAndAudioSettingsAreFollowed() = runBlocking {
        val plain = Media.video(File(dir, "p.mp4"))
        val turned = File(dir, "turned.mp4")
        app.photocompressor.desktop.engine.runProgram(
            listOf(app.photocompressor.desktop.engine.Tools.ffmpeg, "-v", "error", "-display_rotation", "90", "-i", plain.path, "-c", "copy", turned.path),
        )
        assertEquals(720, assertNotNull(engine.probe(turned)).width)
        val r = assertIs<Result.Compressed>(
            engine.compress(turned, VideoSettings(Preset.MAXIMUM, VideoResolution.P480, removeAudio = true), Media.dir()) {},
        )
        val p = assertNotNull(engine.probe(r.file))
        assertEquals(480 to 854, p.width to p.height)
        assertEquals(0, p.audioTracks)
    }

    @Test fun hevcAndHdrStayHevc() = runBlocking {
        assumeTrue(Encoders.hevc() != null)
        val hdr = Media.video(
            File(dir, "hdr.mov"),
            extra = listOf("-tag:v", "hvc1"), encoder = Encoders.hevc(),
            filter = "format=p010le,setparams=color_trc=arib-std-b67:color_primaries=bt2020:colorspace=bt2020nc",
        )
        assertTrue(assertNotNull(engine.probe(hdr)).isHdr)
        val r = assertIs<Result.Compressed>(engine.compress(hdr, VideoSettings(), Media.dir()) {})
        val p = assertNotNull(engine.probe(r.file))
        assertEquals("hevc", p.codec)
        assertTrue(p.isHdr)
    }

    @Test fun smallAndBrokenVideosAreLeftAlone() = runBlocking {
        assertIs<Result.Skipped>(engine.compress(Media.video(File(dir, "s.mp4"), size = "640x360", rate = "300k", grain = 0), VideoSettings(), Media.dir()) {})
        assertIs<Result.Failed>(engine.compress(File(dir, "x.mp4").apply { writeText("not a video") }, VideoSettings(), Media.dir()) {})
        Unit
    }

    @Test fun stoppingEndsTheEncoder() = runBlocking {
        val file = Media.video(File(dir, "long.mp4"), seconds = 40, size = "1920x1080")
        val started = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.Default) { engine.compress(file, VideoSettings(), Media.dir()) { started.complete(Unit) } }
        started.await()
        job.cancelAndJoin()
        assertTrue(ProcessHandle.current().descendants().noneMatch { it.info().command().orElse("").contains("ffmpeg") })
    }
}

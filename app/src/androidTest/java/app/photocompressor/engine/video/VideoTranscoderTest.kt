package app.photocompressor.engine.video

import android.net.Uri
import androidx.media3.transformer.ExportResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class VideoTranscoderTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private val dir = File(context.cacheDir, "video-test").apply { mkdirs() }
    private val inspector = VideoInspector(context)

    @After fun clean() { dir.deleteRecursively() }

    private fun asset(name: String) = File(dir, name).also { f ->
        inst.context.assets.open(name).use { i -> f.outputStream().use(i::copyTo) }
    }

    private fun probe(f: File) = inspector.probe(Uri.fromFile(f), f.length())!!

    private fun run(input: File, plan: VideoPlan, mute: Boolean = false): Pair<File, ExportResult> {
        val out = File(dir, "out.mp4")
        return out to runBlocking { VideoTranscoder(context).run(Uri.fromFile(input), plan, mute, out) {} }
    }

    @Test fun bitrateIsHonouredAndDateKeptWithoutLocation() {
        val input = asset("with_location.mov")
        assertNotNull("fixture must contain a location", probe(input).location)
        val (out, result) = run(input, VideoPlan.Encode(VideoCodec.H264, 400_000, null))
        val p = probe(out)
        assertEquals(ExportResult.CONVERSION_PROCESS_TRANSCODED, result.videoConversionProcess)
        assertTrue("size ${out.length()} of ${input.length()}", out.length() < input.length() * 0.6)
        assertTrue(abs(p.durationMs - 2000) < 200)
        assertEquals(640 to 360, p.width to p.height)
        assertEquals(1, p.audioTracks)
        assertNull(p.location)
        assertTrue("date ${p.captureDate}", p.captureDate!!.startsWith("20240305"))
    }

    @Test fun portraitStaysPortraitWhenResized() {
        val (out, _) = run(asset("portrait.mp4"), VideoPlan.Encode(VideoCodec.H264, 300_000, 240))
        val p = probe(out)
        assertTrue("${p.width}x${p.height}", p.height > p.width && abs(p.width - 240) <= 8)
    }

    @Test fun audioOnlyRemovalCopiesThePicture() {
        val (out, result) = run(asset("with_location.mov"), VideoPlan.DropAudioOnly, mute = true)
        assertEquals(0, probe(out).audioTracks)
        assertTrue(result.videoConversionProcess != ExportResult.CONVERSION_PROCESS_TRANSCODED)
        assertNull(probe(out).location)
    }

    @Test fun movWithoutAudioWorks() {
        val (out, _) = run(asset("no_audio.mov"), VideoPlan.Encode(VideoCodec.H264, 400_000, null))
        assertEquals(0, probe(out).audioTracks)
    }

    @Test fun cancelStopsPromptlyAndNextExportWorks() = runBlocking {
        val input = asset("landscape.mp4")
        val plan = VideoPlan.Encode(VideoCodec.H264, 400_000, null)
        val job = launch(Dispatchers.Default) { VideoTranscoder(context).run(Uri.fromFile(input), plan, false, File(dir, "c.mp4")) {} }
        delay(150)
        job.cancelAndJoin()
        assertTrue(job.isCancelled)
        assertTrue(run(input, plan).first.length() > 0)
    }
}

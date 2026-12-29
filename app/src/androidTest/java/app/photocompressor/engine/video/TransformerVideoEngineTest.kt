package app.photocompressor.engine.video

import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.photocompressor.engine.EngineResult
import app.photocompressor.engine.SourceImage
import app.photocompressor.engine.VideoInspectResult
import app.photocompressor.model.ItemReason
import app.photocompressor.model.Preset
import app.photocompressor.model.SaveDestination
import app.photocompressor.model.VideoFormat
import app.photocompressor.model.VideoResolution
import app.photocompressor.model.VideoSettings
import app.photocompressor.storage.MediaStoreOutputSaver
import app.photocompressor.storage.SaveResult
import app.photocompressor.storage.StorageSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class TransformerVideoEngineTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val context = inst.targetContext
    private val dir = File(context.cacheDir, "engine-test").apply { mkdirs() }
    private val work = File(dir, "work")
    private val engine = TransformerVideoEngine(context)

    @After fun clean() { dir.deleteRecursively() }

    private fun source(name: String): SourceImage {
        val f = File(dir, name)
        inst.context.assets.open(name).use { i -> f.outputStream().use(i::copyTo) }
        return SourceImage(Uri.fromFile(f), name, null, null)
    }

    private fun compress(name: String, settings: VideoSettings) = runBlocking { engine.compress(source(name), settings, work) }

    private val small = VideoSettings(Preset.MAXIMUM)

    @Test fun movBecomesSmallerMp4AndDisclosesTheRemovedLocation() {
        val r = compress("with_location.mov", small) as EngineResult.Compressed
        assertEquals(VideoFormat.MOV, r.info.format)
        assertEquals(VideoFormat.MP4, r.output.format)
        assertTrue(r.output.sizeBytes < r.info.sizeBytes)
        assertTrue(r.output.notes.any { "location" in it })
        assertEquals(null, r.output.keepOriginalReason)
    }

    @Test fun portraitDimensionsAreReportedUpright() {
        val r = compress("portrait.mp4", small.copy(maxResolution = VideoResolution.P480)) as EngineResult.Compressed
        assertEquals(360 to 640, r.info.width to r.info.height)
        assertTrue(r.output.height > r.output.width)
    }

    @Test fun smallVideoIsSkippedAndLeavesNothingBehind() {
        val r = compress("already_small.mp4", VideoSettings()) as EngineResult.Skipped
        assertEquals(ItemReason.ALREADY_OPTIMIZED, r.reason)
        assertEquals(0, work.listFiles().orEmpty().size)
    }

    @Test fun removingAudioFromASmallVideoKeepsThePicture() {
        val r = compress("already_small.mp4", VideoSettings(removeAudio = true)) as EngineResult.Compressed
        assertTrue(r.output.lossless)
    }

    @Test fun damagedFileIsReportedNotThrown() = runBlocking {
        val f = File(dir, "broken.mp4").apply { writeBytes(ByteArray(5_000) { it.toByte() }) }
        val s = SourceImage(Uri.fromFile(f), f.name, null, "video/mp4")
        assertEquals(ItemReason.UNSUPPORTED_FORMAT, (engine.inspect(s) as VideoInspectResult.Unsupported).reason)
        assertTrue(engine.compress(s, small, work) is EngineResult.Failed)
    }

    @Test fun cancelLeavesNoFiles() = runBlocking {
        val s = source("landscape.mp4")
        val job = launch(Dispatchers.Default) { engine.compress(s, small, work) }
        delay(200)
        job.cancelAndJoin()
        assertEquals(0, work.listFiles().orEmpty().size)
    }

    @Test fun copyIsPublishedToTheVideoAlbumWithItsCaptureDate() {
        val s = source("with_location.mov")
        val saver = MediaStoreOutputSaver(context)
        runBlocking {
            val r = engine.compress(s, small, work) as EngineResult.Compressed
            val saved = (saver.saveCopy(r.output, s, SaveDestination.Album) as SaveResult.Saved).output
            try {
                assertEquals("Movies/Compressed Videos", saved.location)
                assertEquals(r.output.sizeBytes, saved.sizeBytes)
                assertTrue(saved.displayName, saved.displayName.endsWith(".mp4"))
                context.contentResolver.query(saved.uri, arrayOf(MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.IS_PENDING), null, null, null)!!.use { c ->
                    assertTrue(c.moveToFirst())
                    assertEquals(1709634030000L, c.getLong(0))
                    assertEquals(0, c.getInt(1))
                }
            } finally {
                context.contentResolver.delete(saved.uri, null, null)
            }
        }
    }

    @Test fun aVideoThatCannotFitFailsBeforeEncodingAndSaysHowMuchIsNeeded() {
        val full = object : StorageSpace {
            override fun availableInternalBytes() = 5_000_000L
            override fun availableSharedBytes() = 5_000_000L
            override fun hasRoomFor(originalBytes: Long) = false
        }
        var progressed = false
        val r = runBlocking { TransformerVideoEngine(context, full).compress(source("landscape.mp4"), small, work) { progressed = true } }
        assertEquals(ItemReason.INSUFFICIENT_STORAGE, (r as EngineResult.Failed).reason)
        assertTrue(r.message, "free storage" in r.message)
        assertEquals(false, progressed)
    }

    @Test fun twoJobsAtOnceBothFinish() = runBlocking {
        val a = async(Dispatchers.Default) { engine.compress(source("landscape.mp4"), small, File(dir, "w1")) }
        val b = async(Dispatchers.Default) { engine.compress(source("portrait.mp4"), small, File(dir, "w2")) }
        assertTrue(a.await() is EngineResult.Compressed)
        assertTrue(b.await() is EngineResult.Compressed)
    }
}

package app.photocompressor.jobs

import app.photocompressor.engine.EngineResult
import app.photocompressor.engine.VideoInfo
import app.photocompressor.model.ImageFormat
import app.photocompressor.model.ItemStatus
import app.photocompressor.model.JobSettings
import app.photocompressor.model.SaveMode
import app.photocompressor.model.SaveSettings
import app.photocompressor.model.VideoFormat
import app.photocompressor.model.VideoSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoOutcomesTest {
    private val mov = VideoInfo(VideoFormat.MOV, 10_000_000, 1920, 1080, 5_000, true)
    private val mp4Out = output(width = 1280, height = 720).copy(format = VideoFormat.MP4)

    @Test fun convertedOrResizedVideoMayNeverReplaceWithALargerFile() {
        assertFalse(isExplicitAlteration(mov, mp4Out))
        assertTrue(isExplicitAlteration(info(), output(format = ImageFormat.WEBP)))
    }

    @Test fun convertedVideoKeepsItsOriginalUntilConfirmed() {
        val settings = JobSettings(save = SaveSettings(SaveMode.REPLACE), video = VideoSettings())
        val plan = planEngineResult(EngineResult.Compressed(mov, mp4Out), settings) as EnginePlan.Save
        assertEquals(SaveKind.REPLACE, plan.kind)
        val done = finishAfterSave(plan, SaveOutcome.SavedNewFormat(SaveOutcome.Saved("content://x", "a.mp4", "Movies", 400_000)), "a.mov")
        assertEquals(ItemStatus.COMPRESSED, done.status)
        assertTrue(done.originalDeletionPending)
        assertEquals(VideoFormat.MOV, done.originalFormat)
        assertEquals(VideoFormat.MP4, done.outputFormat)
    }

    @Test fun remainingTimeWaitsForEnoughEvidence() {
        assertNull(estimateRemainingMs(500, 0.5f))
        assertNull(estimateRemainingMs(10_000, 0.01f))
        assertEquals(30_000L, estimateRemainingMs(10_000, 0.25f))
        assertEquals(0L, estimateRemainingMs(10_000, 1f))
    }
}

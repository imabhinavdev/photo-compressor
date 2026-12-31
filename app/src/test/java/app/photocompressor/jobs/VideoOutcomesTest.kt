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

    @Test fun jobTimeCoversTheVideosStillWaiting() {
        val pace = JobPace()
        val queued = QueuedWork(count = 2, knownBytes = 300, unknownSizes = 0)
        assertNull(pace.remainingMs(500, 0.5f, 100, queued))
        // 25 of 100 bytes took 10 s: 30 s for the rest of this video and 120 s for the other two.
        assertEquals(150_000L, pace.remainingMs(10_000, 0.25f, 100, queued))
        assertEquals(30_000L, pace.remainingMs(10_000, 0.25f, 100, QueuedWork.NONE))
    }

    @Test fun jobTimeIsKnownAtOnceAfterTheFirstVideo() {
        val pace = JobPace()
        pace.finished(40_000, 100, QueuedWork(2, 300, 0))
        assertEquals(120_000L, pace.remainingMs(0, 0f, 200, QueuedWork(1, 100, 0)))
    }

    @Test fun videosOfUnknownSizeCountAsAverageOnes() {
        assertEquals(110_000L, JobPace().remainingMs(10_000, 0.25f, 100, QueuedWork(2, 100, 1)))
        assertEquals(110_000L, JobPace().remainingMs(10_000, 0.25f, null, QueuedWork(2, 0, 2)))
    }
}

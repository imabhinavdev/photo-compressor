package app.photocompressor.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoStorageRulesTest {
    @Test fun parsesVideoDates() {
        assertEquals(1709634030000L, StorageRules.parseVideoDate("20240305T102030.000Z"))
        assertNull(StorageRules.parseVideoDate("19040101T000000.000Z"))
        assertNull(StorageRules.parseVideoDate("20241399T000000.000Z"))
        assertNull(StorageRules.parseVideoDate(null))
        assertNull(StorageRules.parseVideoDate("yesterday"))
    }

    @Test fun messagesNameVideosButNeverTouchFileNames() {
        assertEquals(
            "Videos chosen with the video picker can't be replaced. The original was kept — you can save a copy instead.",
            StorageMessages.worded(StorageMessages.PICKER_READ_ONLY, video = true),
        )
        assertEquals(StorageMessages.NO_SPACE, StorageMessages.worded(StorageMessages.NO_SPACE, video = false))
        val built = StorageMessages.replaceFailedRecoveryCopy("Movies", "photo of dog.mp4", video = true)
        assertEquals(built, StorageMessages.worded(built, video = true))
    }

    @Test
    fun `a video needs room for its output twice, or for a backup when replacing`() {
        val margin = StorageRules.SPACE_MARGIN_BYTES
        assertEquals(2_000 + margin, StorageRules.requiredVideoBytes(10_000, 1_000, replacing = false))
        assertEquals(11_000 + margin, StorageRules.requiredVideoBytes(10_000, 1_000, replacing = true))
    }
}

package app.photocompressor.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TimeZone

class StorageRulesTest {

    @Test
    fun pickerUrisAreDetected() {
        assertTrue(StorageRules.isPickerUri("media", listOf("picker", "0", "com.android.providers.media.photopicker", "media", "1000")))
        assertTrue(StorageRules.isPickerUri("media", listOf("picker_get_content", "0", "x", "media", "12")))
        assertTrue(StorageRules.isPickerUri("com.android.providers.media.photopicker", listOf("media", "1")))
        assertTrue(StorageRules.isPickerUri("com.google.android.providers.media.photopicker", listOf("media", "1")))
        assertTrue(StorageRules.isPickerUri("MEDIA", listOf("Picker", "0")))
    }

    @Test
    fun nonPickerUrisAreNotPicker() {
        assertFalse(StorageRules.isPickerUri("media", listOf("external", "images", "media", "42")))
        assertFalse(StorageRules.isPickerUri("com.android.externalstorage.documents", listOf("document", "primary:DCIM/a.jpg")))
        assertFalse(StorageRules.isPickerUri("com.android.providers.media.documents", listOf("document", "image:42")))
        assertFalse(StorageRules.isPickerUri(null, emptyList()))
        assertFalse(StorageRules.isPickerUri("media", emptyList()))
    }

    @Test
    fun eligibilityByMime() {
        assertTrue(StorageRules.isEligibleImage("a.jpg", "image/jpeg"))
        assertTrue(StorageRules.isEligibleImage("a", "image/png"))
        assertTrue(StorageRules.isEligibleImage("a.heif", "image/heif"))
        assertTrue(StorageRules.isEligibleImage("a.webp", "IMAGE/WEBP"))
        assertFalse(StorageRules.isEligibleImage("a.gif", "image/gif"))
        assertFalse(StorageRules.isEligibleImage("a.mp4", "video/mp4"))
        assertFalse(StorageRules.isEligibleImage("a.pdf", "application/pdf"))
    }

    @Test
    fun eligibilityByExtensionWhenMimeIsGeneric() {
        assertTrue(StorageRules.isEligibleImage("photo.JPG", "application/octet-stream"))
        assertTrue(StorageRules.isEligibleImage("photo.heic", null))
        assertTrue(StorageRules.isEligibleImage("photo.jpeg", "image/*"))
        assertTrue(StorageRules.isEligibleImage("photo.png", "image/x-unknown"))
        assertFalse(StorageRules.isEligibleImage("photo.gif", "application/octet-stream"))
        assertFalse(StorageRules.isEligibleImage("photo", null))
        assertFalse(StorageRules.isEligibleImage("photo.jpg", "text/plain"))
    }

    @Test
    fun hiddenFilesAreSkipped() {
        assertFalse(StorageRules.isEligibleImage(".hidden.jpg", "image/jpeg"))
        assertFalse(StorageRules.isEligibleImage(".trashed-123-a.jpg", "image/jpeg"))
        assertFalse(StorageRules.isEligibleImage(null, "image/jpeg"))
        assertTrue(StorageRules.isHidden(".thumbnails"))
        assertFalse(StorageRules.isHidden("Camera"))
    }

    @Test
    fun extensionParsing() {
        assertEquals("jpg", StorageRules.extensionOf("A.B.JPG"))
        assertNull(StorageRules.extensionOf("noext"))
        assertNull(StorageRules.extensionOf(".jpg"))
        assertNull(StorageRules.extensionOf("trailing."))
    }

    @Test
    fun fallbackDisplayNames() {
        assertEquals("a.jpg", StorageRules.fallbackDisplayName("primary:DCIM/Camera/a.jpg"))
        assertEquals("1234", StorageRules.fallbackDisplayName("image:1234"))
        assertEquals("1000", StorageRules.fallbackDisplayName("1000"))
        assertEquals("image", StorageRules.fallbackDisplayName(null))
        assertEquals("image", StorageRules.fallbackDisplayName("primary:"))
    }

    @Test
    fun likePatternEscapesWildcards() {
        assertEquals("IMG\\_1%", StorageRules.likePrefixPattern("IMG_1"))
        assertEquals("50\\%\\\\x%", StorageRules.likePrefixPattern("50%\\x"))
        assertEquals("IMG_1_compressed", StorageRules.baseName("IMG_1_compressed.jpg"))
        assertEquals(".hidden", StorageRules.baseName(".hidden"))
    }

    @Test
    fun albumPaths() {
        assertEquals("Pictures/Compressed Photos/", StorageRules.ALBUM_RELATIVE_PATH)
        assertEquals("Pictures/Compressed Photos", StorageRules.ALBUM_LOCATION_LABEL)
    }

    @Test
    fun spaceMath() {
        val mib = 1024L * 1024
        assertEquals(2 * 10 * mib + 32 * mib, StorageRules.requiredBytes(10 * mib))
        assertEquals(2 * 20 * mib + 32 * mib, StorageRules.requiredBytes(0))
        assertEquals(2 * 20 * mib + 32 * mib, StorageRules.requiredBytes(-1))
        assertEquals(Long.MAX_VALUE, StorageRules.requiredBytes(Long.MAX_VALUE / 2))
        assertTrue(StorageRules.hasRoom(10 * mib, 52 * mib, 52 * mib))
        assertFalse(StorageRules.hasRoom(10 * mib, 52 * mib - 1, 100 * mib))
        assertFalse(StorageRules.hasRoom(10 * mib, 100 * mib, 52 * mib - 1))
        assertTrue(StorageRules.canStageBackup(10 * mib, 42 * mib))
        assertFalse(StorageRules.canStageBackup(10 * mib, 42 * mib - 1))
        assertFalse(StorageRules.canStageBackup(-1, Long.MAX_VALUE))
    }

    @Test
    fun outOfSpaceMessages() {
        assertTrue(StorageRules.looksLikeOutOfSpace("write failed: ENOSPC (No space left on device)"))
        assertTrue(StorageRules.looksLikeOutOfSpace("No space left on device"))
        assertFalse(StorageRules.looksLikeOutOfSpace("Permission denied"))
        assertFalse(StorageRules.looksLikeOutOfSpace(null))
    }

    @Test
    fun parentDocumentIds() {
        assertEquals("primary:DCIM/Camera", StorageRules.parentDocumentIdByPath("primary:DCIM/Camera/a.jpg", "primary:DCIM"))
        assertEquals("primary:DCIM", StorageRules.parentDocumentIdByPath("primary:DCIM/a.jpg", "primary:DCIM"))
        assertEquals("primary:", StorageRules.parentDocumentIdByPath("primary:a.jpg", "primary:"))
        assertEquals("primary:DCIM", StorageRules.parentDocumentIdByPath("primary:DCIM/a.jpg", "primary:"))
        assertNull(StorageRules.parentDocumentIdByPath("primary:Pictures/a.jpg", "primary:DCIM"))
        assertNull(StorageRules.parentDocumentIdByPath("primary:DCIMX/a.jpg", "primary:DCIM"))
        assertNull(StorageRules.parentDocumentIdByPath("image:42", "primary:"))
        assertNull(StorageRules.parentDocumentIdByPath("noColon", "primary:"))
    }

    @Test
    fun exifDates() {
        val utc = StorageRules.parseExifDateTime("2024:01:02 03:04:05", "+00:00")
        assertEquals(1704164645000L, utc)
        assertEquals(1704164645000L - 5L * 3600 * 1000 - 30L * 60 * 1000, StorageRules.parseExifDateTime("2024:01:02 03:04:05", "+05:30"))
        assertEquals(1704164645120L, StorageRules.parseExifDateTime("2024:01:02 03:04:05", "+00:00", "12"))
        assertNull(StorageRules.parseExifDateTime("0000:00:00 00:00:00"))
        assertNull(StorageRules.parseExifDateTime("garbage"))
        assertNull(StorageRules.parseExifDateTime(null))
        val previous = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
            assertEquals(1704164645000L, StorageRules.parseExifDateTime("2024:01:02 03:04:05"))
        } finally {
            TimeZone.setDefault(previous)
        }
    }
}

package app.photocompressor.storage

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReplaceJournalFormatTest {
    private val sha = "ab".repeat(32)
    private val record = ReplaceJournalFormat.Record(
        uri = "content://com.android.externalstorage.documents/tree/primary%3ADCIM/document/primary%3ADCIM%2Fa.jpg",
        originalSize = 1234,
        originalSha = sha,
        newSize = 99,
        newSha = "0f".repeat(32),
        createdAtMillis = 1_700_000_000_000,
    )

    @Test
    fun roundTrip() {
        assertEquals(record, ReplaceJournalFormat.decode(ReplaceJournalFormat.encode(record)))
    }

    @Test
    fun rejectsIncompleteOrMalformed() {
        val text = ReplaceJournalFormat.encode(record)
        assertNull(ReplaceJournalFormat.decode(""))
        assertNull(ReplaceJournalFormat.decode(text.replace("version=1", "version=2")))
        assertNull(ReplaceJournalFormat.decode(text.lines().filterNot { it.startsWith("newSha=") }.joinToString("\n")))
        assertNull(ReplaceJournalFormat.decode(text.replace("originalSize=1234", "originalSize=-5")))
        assertNull(ReplaceJournalFormat.decode(text.replace(sha, "xyz")))
        // Truncated write (crash while writing the journal).
        assertNull(ReplaceJournalFormat.decode(text.substring(0, text.length / 2)))
    }

    @Test
    fun hexRoundTrip() {
        val bytes = byteArrayOf(0, 1, 0x7f, -128, -1)
        assertEquals("00017f80ff", bytes.toHex())
        assertArrayEquals(bytes, "00017f80ff".hexToBytes())
    }
}

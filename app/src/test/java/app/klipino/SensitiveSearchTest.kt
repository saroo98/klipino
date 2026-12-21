package app.klipino

import app.klipino.core.*
import app.klipino.ui.AppSettings
import org.junit.Assert.*
import org.junit.Test

/** How sensitive text is searched and shown, numbers typed without their spaces, the update rule for Hide sensitive text and copies from apps that cannot be named. */
class SensitiveSearchTest {
    private class MemorySlot : Slot {
        var bytes = byteArrayOf()
        override fun read() = bytes.copyOf()
        override fun writeAndSync(bytes: ByteArray) { this.bytes = bytes.copyOf() }
    }
    private class Clock : HistoryClock { override fun now() = HistoryTime(3, 1000) }
    private fun history(): HistoryRepository = HistoryRepository(MemorySlot(), MemorySlot(), Clock()).apply { setLimit(UNLIMITED) }

    @Test fun aNumberTypedWithoutSpacesFindsItWithSpaces() {
        fun found(query: String, text: String) = TextQuery(query).inside(text)
        assertTrue(found("79460958", "Call the front desk on +44 20 7946 0958"))
        assertTrue(found("442079460958", "+44 20 7946 0958"))
        // No-break spaces, the narrow one and the figure space, as phones and documents write numbers.
        assertTrue(found("79460958", "7946\u00A00958"))
        assertTrue(found("79460958", "7946\u202F0958"))
        assertTrue(found("79460958", "7946\u20070958"))
        assertTrue(found("0140339822", "JJD0140 3398 2217 50"))
        assertTrue(found("79460958", "7 9 4 6  0 9 5 8"))
        // The usual match still comes first and still works.
        assertTrue(found("79460958", "ref 79460958"))
        // Only on one line, and only spaces: a line break, a dash or a dot is no gap.
        assertFalse(found("79460958", "7946\n0958"))
        assertFalse(found("79460958", "7946\r0958"))
        assertFalse(found("79460958", "7946-0958"))
        assertFalse(found("79460958", "7946.0958"))
        assertFalse(found("79460958", "7946 0957"))
        // 7 to 15 digits and nothing else; shorter, longer or mixed queries match only as typed.
        assertFalse(found("794609", "7946 09"))
        assertTrue(found("7946095", "7946 095"))
        assertTrue(found("123456789012345", "12345 67890 12345"))
        assertFalse(found("1234567890123456", "1234 5678 9012 3456"))
        assertFalse(found("a7946095", "a7946 095"))
        assertFalse(found("79460958", ""))
        // A gap before the first digit or after the last is not part of the match.
        assertTrue(found("79460958", " 7946 0958 "))
    }

    @Test fun everySearchPathFindsSpacedNumbersAndTitles() {
        val repo = history()
        repo.importEntries(listOf(ImportItem("Call +44 20 7946 0958", 1, false), ImportItem("Parcel", 2, false, title = "JJD0140 3398 2217 50"),
            ImportItem("7946\n0958", 3, false)), raiseLimit = true)
        assertEquals(listOf("Call +44 20 7946 0958"), repo.search("79460958").map { it.text })
        assertEquals(listOf("Parcel"), repo.search("01403398221750").map { it.text })
    }

    @Test fun sensitiveTextIsSearchableUnlessExcludedAndAnEmptySearchListsIt() {
        val repo = history()
        repo.capture("ordinary note 4242", 1)
        assertEquals(CaptureResult.SAVED, repo.capture("password 4242", 2, sensitive = true))
        assertEquals(CaptureResult.SAVED, repo.capture("card 1234 5678 9012", 3, sensitive = true))
        // Visible and searchable by default.
        assertEquals(listOf("password 4242", "ordinary note 4242"), repo.search("4242").map { it.text })
        assertEquals(listOf("card 1234 5678 9012"), repo.search("123456789012").map { it.text })
        // Excluded: left out of every search that is not empty, the spaced-number one too.
        assertEquals(listOf("ordinary note 4242"), repo.search("4242", noSensitive = true).map { it.text })
        assertTrue(repo.search("123456789012", noSensitive = true).isEmpty())
        assertTrue(repo.search("PASSWORD", noSensitive = true).isEmpty())
        // An empty search is the ordinary history, with its sensitive entries.
        assertEquals(3, repo.search("", noSensitive = true).size)
        assertEquals(3, repo.search("").size)
    }

    @Test fun sensitiveTextTravelsOnlyToAListThatShowsIt() {
        assertEquals("", listPreview("ExamplePassword123", "", sensitive = true))
        assertEquals("", listPreview("ExamplePassword123", "Example", sensitive = true, shown = false))
        assertEquals("ExamplePassword123", listPreview("ExamplePassword123", "", sensitive = true, shown = true))
        assertEquals("ordinary", listPreview("ordinary", "", sensitive = false))
        // The flags a page may carry: every other bit is refused by the recorder.
        assertEquals(7, VIEW_FLAGS)
        assertEquals(0, VIEW_PINNED and VIEW_NO_SENSITIVE and VIEW_SENSITIVE_TEXT)
    }

    @Test fun anUpdateKeepsSensitiveTextHiddenAndANewInstallShowsIt() {
        // Nothing saved before: a new install, which shows sensitive text.
        assertFalse(AppSettings.savedBefore(null, history = false))
        assertFalse(AppSettings.savedBefore(emptyArray(), history = false))
        // Any settings file of the app's own, or saved history: an update from a version that always hid it.
        assertTrue(AppSettings.savedBefore(arrayOf("appearance.xml"), history = false))
        assertTrue(AppSettings.savedBefore(arrayOf("recorder_recovery.xml"), history = false))
        assertTrue(AppSettings.savedBefore(emptyArray(), history = true))
        assertFalse(AppSettings.savedBefore(arrayOf("appearance.xml.bak.tmp"), history = false))
        // The timer: off for a new history, kept as it was for one saved before the choice existed.
        assertFalse(Snapshot().autoDeleteSensitive)
        assertFalse(DEFAULT_AUTO_DELETE_SENSITIVE)
        val kept = SnapshotCodec.decode(SnapshotCodec.encode(Snapshot(generation = 2, autoDeleteSensitive = true, sensitiveMinutes = 9)))
        assertTrue(kept.autoDeleteSensitive);assertEquals(9, kept.sensitiveMinutes)
    }

    @Test fun copiesFromAnUnknownAppAreSkippedOnlyWhileAppsAreSkipped() {
        // No skipped apps: every copy is saved, whatever is known of its app.
        assertNull(skippedSource(emptyList(), null))
        assertNull(skippedSource(emptyList(), "com.example.notes"))
        val excluded = listOf("com.example.bank")
        assertEquals(CaptureResult.EXCLUDED, skippedSource(excluded, "com.example.bank"))
        assertNull(skippedSource(excluded, "com.example.notes"))
        // The phone did not say which app copied (only the app on screen may be known): it may be a skipped one.
        assertEquals(CaptureResult.UNKNOWN_SOURCE, skippedSource(excluded, null))
    }
}

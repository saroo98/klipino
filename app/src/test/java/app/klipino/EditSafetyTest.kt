package app.klipino

import app.klipino.core.*
import app.klipino.ui.FolderOrder
import org.junit.Assert.*
import org.junit.Test

/** Edits, copies, merges, duplicate modes and folders never lose what the owner kept without saying so. */
class EditSafetyTest {
    private class MemorySlot : Slot {
        var bytes = byteArrayOf()
        override fun read() = bytes.copyOf()
        override fun writeAndSync(bytes: ByteArray) { this.bytes = bytes.copyOf() }
    }
    private class Clock(var time: HistoryTime = HistoryTime(7, 1000)) : HistoryClock { override fun now() = time }
    private class Store {
        val a = MemorySlot(); val b = MemorySlot(); val clock = Clock()
        fun open() = HistoryRepository(a, b, clock).also { if (it.state.generation == 0L) it.initialize(true) }
    }
    private fun reason(action: () -> Unit): String = try { action(); "" } catch (error: StoreException) { error.reason }

    @Test fun anEditTheStorageLimitWouldRemoveIsRefusedAndTheOriginalStays() {
        val store = Store(); val repo = store.open()
        repo.setRetention(0, 5)
        val first = repo.addNote("small", 1, pinned = false)
        // 81 texts of 64,021 encoded bytes leave less room under 5 MiB than the edit adds.
        repeat(81) { repo.addNote("$it".padEnd(64_000, 'x'), 2L + it, pinned = false) }
        val before = repo.state.entries
        val longer = "y".repeat(64_000)
        assertEquals("EDIT_NO_ROOM", reason { repo.edit(first, longer, "Title", updateTitle = true) })
        assertEquals(before, repo.state.entries)
        assertEquals("small", store.open().entry(first)?.text)
        // Pinned first, as the editor does when the pin is switched on, the same edit is kept whole.
        assertTrue(repo.setPinned(first, true))
        assertTrue(repo.edit(first, longer, "Title", updateTitle = true))
        val reopened = store.open().entry(first)
        assertEquals(longer, reopened?.text); assertEquals("Title", reopened?.title); assertEquals(true, reopened?.pinned)
    }

    @Test fun anEditThatFitsStillTrimsOlderEntriesAsACopyWould() {
        val repo = Store().open()
        repo.setRetention(0, 5)
        repeat(81) { repo.addNote("$it".padEnd(64_000, 'x'), 1L + it, pinned = false) }
        val newest = repo.state.entries.first().id
        assertTrue(repo.edit(newest, "z".repeat(64_000)))
        assertEquals("z".repeat(64_000), repo.entry(newest)?.text)
    }

    @Test fun changingDuplicateModeKeepsThePinTitleAndFolderOfAnOlderCopy() {
        val store = Store(); val repo = store.open()
        repo.setDuplicateMode(DuplicateMode.CONSECUTIVE_ONLY)
        repo.addNote("A", 1, title = "Keep", folder = "Work", pinned = true)
        assertEquals(CaptureResult.SAVED, repo.capture("B", 2))
        assertEquals(CaptureResult.SAVED, repo.capture("A", 3))
        assertEquals(3, repo.state.entries.size)
        repo.setDuplicateMode(DuplicateMode.UNIQUE_TEXT)
        val kept = store.open().state.entries
        assertEquals(listOf("A", "B"), kept.map { it.text })
        val a = kept.first()
        assertTrue(a.pinned); assertEquals("Keep", a.title); assertEquals("Work", a.folder)
        assertTrue(kept.zipWithNext().all { (x, y) -> x.id > y.id })
        repo.clear(keepProtected = true)
        assertEquals(listOf("A"), store.open().state.entries.map { it.text })
    }

    @Test fun aPrivateCopyNeverTakesANotesLabelsAndNeverReplacesAPinnedNote() {
        val repo = Store().open()
        repo.setDuplicateMode(DuplicateMode.CONSECUTIVE_ONLY)
        // Private copies, each with a note of the same text saved after it; then each private copy is moved above its note.
        assertEquals(CaptureResult.SAVED, repo.capture("secret", 1, sensitive = true))
        assertEquals(CaptureResult.SAVED, repo.capture("note", 2, sensitive = true))
        val note = repo.addNote("note", 3, title = "Old title", folder = "Home", pinned = false)
        assertEquals(CaptureResult.SAVED, repo.capture("pinned", 4, sensitive = true))
        val pinned = repo.addNote("pinned", 5, title = "Mine", pinned = true)
        fun privateCopy(text: String) = repo.state.entries.single { it.text == text && it.sensitive }.id
        assertTrue(repo.moveEntry(privateCopy("note"), note) >= 0)
        assertTrue(repo.moveEntry(privateCopy("pinned"), pinned) >= 0)
        assertTrue(repo.state.entries.first().sensitive)
        val noteBefore = repo.state.entries.single { it.text == "pinned" && !it.sensitive }
        repo.setDuplicateMode(DuplicateMode.UNIQUE_TEXT)
        val byText = repo.state.entries.associateBy { it.text }
        assertEquals(3, repo.state.entries.size)
        // The newest copy of "note" is private, but the note is in a folder: like a pinned note, it keeps its labels and the private copy goes.
        byText.getValue("note").let { assertFalse(it.sensitive); assertEquals("Old title", it.title); assertEquals("Home", it.folder); assertFalse(it.pinned) }
        // A pinned note keeps its place, id and time against a private copy of its text, as it does at capture.
        assertEquals(noteBefore, byText.getValue("pinned"))
        assertTrue(repo.state.entries.zipWithNext().all { (x, y) -> x.id > y.id })
        assertTrue(byText.getValue("secret").sensitive)
    }

    @Test fun aCopyWithTheSameTextIsRefusedInOneEntryPerTextModeAndTheOriginalIsUnchanged() {
        val repo = Store().open()
        val original = repo.addNote("same body", 1, title = "Original", folder = "Home", pinned = true)
        repo.addNote("third", 2, title = "Third", folder = "Other", pinned = false)
        val before = repo.state
        assertEquals("NOTE_TEXT_SAVED", reason { repo.addNote("same body", 3, "Alternate", "Work", true, keep = listOf(original)) })
        assertEquals("NOTE_TEXT_SAVED", reason { repo.addNote("third", 3, "Alternate", "Work", true, keep = listOf(original)) })
        assertEquals(before, repo.state)
        val copy = repo.addNote("new body", 3, "Alternate", "Work", true, keep = listOf(original))
        assertNotEquals(original, copy)
        assertEquals("Original", repo.entry(original)?.title); assertEquals("Home", repo.entry(original)?.folder)
        // With every copy kept, the same text makes a second entry of its own.
        repo.setDuplicateMode(DuplicateMode.CONSECUTIVE_ONLY)
        val second = repo.addNote("same body", 4, "Alternate", "Work", true, keep = listOf(original))
        assertNotEquals(original, second)
        assertEquals("Original", repo.entry(original)?.title); assertEquals("Alternate", repo.entry(second)?.title)
    }

    @Test fun aMergeThatWouldPushAnOriginalOutIsRefused() {
        fun history(count: Int): Pair<HistoryRepository, List<Long>> {
            val repo = Store().open()
            repo.setLimit(50)
            val ids = (1..count).map { repo.addNote("entry $it", it.toLong(), title = "Title $it", pinned = false) }
            return repo to ids
        }
        val (full, ids) = history(50)
        val oldest = ids.take(2)
        val before = full.state
        assertEquals("NOTE_NO_ROOM", reason { full.addNote("entry 1\nentry 2", 99, "", null, false, keep = oldest) })
        assertEquals(before, full.state)
        // Without anything to keep, a new note goes in and the oldest entry leaves, as with any copy.
        full.addNote("entry 1\nentry 2", 99, "", null, false)
        assertNull(full.entry(ids[0]))
        val (roomy, roomyIds) = history(49)
        roomy.addNote("entry 1\nentry 2", 99, "", null, false, keep = roomyIds.take(2))
        assertEquals(50, roomy.state.entries.size)
        assertEquals("Title 1", roomy.entry(roomyIds[0])?.title); assertEquals("Title 2", roomy.entry(roomyIds[1])?.title)
    }

    @Test fun aFolderIsOneFolderWhateverItsCapitals() {
        val repo = Store().open()
        val older = repo.addNote("older", 1, folder = "TRAVEL", pinned = true)
        val newer = repo.addNote("newer", 2, folder = "Travel", pinned = true)
        repo.addNote("elsewhere", 3, folder = "Home", pinned = true)
        assertEquals(listOf(newer, older), repo.search("", folder = "Travel").map { it.id })
        assertEquals(listOf(newer, older), repo.search("", folder = "travel").map { it.id })
        // Moving within the folder takes in every spelling of it.
        assertEquals(older, repo.moveEntry(newer, older, folder = "Travel"))
        assertTrue(repo.movePinned(repo.search("", folder = "Travel").first().id, up = false, folder = "Travel") >= 0)
    }

    @Test fun theSavedFolderOrderFindsAFolderWhoseCapitalsChanged() {
        assertEquals(listOf("TRAVEL", "Home"), FolderOrder.arrange(listOf("Travel", "Home"), listOf("Home", "TRAVEL")))
    }
}

package app.klipino

import app.klipino.core.*
import app.klipino.ui.WidgetRow
import org.junit.Assert.*
import org.junit.Test

/** A widget row is tapped by id, and ids are places in the list: the mark it carries must stop a tap from copying another entry. */
class WidgetRowTest {
    private class MemorySlot : Slot {
        var bytes = byteArrayOf()
        override fun read() = bytes.copyOf()
        override fun writeAndSync(bytes: ByteArray) { this.bytes = bytes.copyOf() }
    }

    @Test fun theMarkIsTheSameFromTheRecordersRowTheFileAndTheWholeText() {
        val long = "Synthetic long text ".repeat(400) + "end"
        // The recorder sends the start of a long text; the file read keeps up to 4096 characters; a tap reads the whole text.
        assertEquals(WidgetRow.mark(long, null), WidgetRow.mark(listPreview(long, "", false), null))
        assertEquals(WidgetRow.mark(long, "Title"), WidgetRow.mark(long.take(4096), "Title"))
        assertEquals(WidgetRow.mark("short", null), WidgetRow.mark(listPreview("short", "", false), null))
        assertNotEquals(WidgetRow.mark("red", null), WidgetRow.mark("blue", null))
        assertNotEquals(WidgetRow.mark("red", null), WidgetRow.mark("red", "Title"))
    }

    @Test fun aRowDrawnBeforePinnedEntriesMovedNoLongerMatchesTheEntryAtItsId() {
        val repo = HistoryRepository(MemorySlot(), MemorySlot())
        repo.capture("Synthetic red", 1_000); repo.capture("Synthetic blue", 2_000)
        repo.state.entries.forEach { repo.setPinned(it.id, true) }
        val blue = repo.state.entries.first { it.text == "Synthetic blue" }
        val drawn = WidgetRow.mark(blue.text, blue.title)
        val red = repo.state.entries.first { it.text == "Synthetic red" }
        // Blue moves to red's place and takes its id; the id the row was drawn with now names red.
        repo.moveEntry(blue.id, red.id, pinnedOnly = true)
        val atOldId = repo.entry(blue.id)!!
        assertEquals("Synthetic red", atOldId.text)
        assertNotEquals("The stale row must not copy red", drawn, WidgetRow.mark(atOldId.text, atOldId.title))
        // A redrawn row matches again.
        val moved = repo.state.entries.first { it.text == "Synthetic blue" }
        assertEquals(drawn, WidgetRow.mark(repo.entry(moved.id)!!.text, moved.title))
    }
}

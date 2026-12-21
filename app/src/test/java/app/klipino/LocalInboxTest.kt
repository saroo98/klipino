package app.klipino

import app.klipino.client.LocalInbox
import app.klipino.client.LocalInbox.Item
import app.klipino.core.StoreException
import org.junit.Assert.*
import org.junit.Test

/** The offline inbox's file format and how a new text joins the texts already waiting. */
class LocalInboxTest {
    private val key = ByteArray(32) { it.toByte() }
    private val storage = ByteArray(16) { (it * 5).toByte() }

    @Test fun waitingItemsRoundTrip() {
        val items = listOf(Item("note", 2, true, "Title", "Work"), Item("shared", 1))
        assertEquals(items, LocalInbox.decode(LocalInbox.encode(items, key, storage), key, storage))
    }

    @Test fun anInboxThatDoesNotOpenIsNeverReadAsEmpty() {
        val bytes = LocalInbox.encode(listOf(Item("waiting", 1)), key, storage)
        val damaged = listOf(bytes.copyOf(20), bytes.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() },
            bytes.copyOf().also { it[0] = 0 })
        for (bytesRead in damaged) try { LocalInbox.decode(bytesRead, key, storage); fail("damaged inbox read") }
            catch (error: StoreException) { assertEquals("INBOX_UNREADABLE", error.reason) }
        try { LocalInbox.decode(bytes, ByteArray(32), storage); fail("opened with another key") } catch (_: StoreException) { }
    }

    @Test fun theSameTextKeepsItsPinTitleAndFolder() {
        val waiting = listOf(Item("other", 3), Item("same", 2, true, "Title", "Work"))
        val next = LocalInbox.added(waiting, Item("same", 9))!!
        assertEquals(listOf(Item("same", 9, true, "Title", "Work"), Item("other", 3)), next)
        // New labels win over the old ones.
        assertEquals(Item("same", 10, true, "New", "Work"), LocalInbox.added(waiting, Item("same", 10, title = "New"))!!.first())
    }

    @Test fun aFullInboxRefusesInsteadOfDroppingAWaitingNote() {
        val full = List(LocalInbox.MAX_ITEMS) { Item("pin $it", it.toLong(), pinned = true) }
        assertNull(LocalInbox.added(full, Item("one more", 999, pinned = true)))
        // A text that is already waiting still saves: it takes no new place.
        val again = LocalInbox.added(full, Item("pin 0", 1000))!!
        assertEquals(LocalInbox.MAX_ITEMS, again.size)
        assertEquals(Item("pin 0", 1000, pinned = true), again.first())
    }
}

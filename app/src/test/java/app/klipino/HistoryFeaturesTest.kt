package app.klipino

import app.klipino.core.*
import org.junit.Assert.*
import org.junit.Test

/** Journal, pins, notes, edits, bulk actions, import and retention against real repository code. */
class HistoryFeaturesTest {
    private class MemorySlot : Slot {
        var bytes = byteArrayOf()
        var fail = false
        override fun read() = bytes.copyOf()
        override fun writeAndSync(bytes: ByteArray) { if (fail) throw java.io.IOException("fail"); this.bytes = bytes.copyOf() }
    }
    private class MemoryFile : RandomAccess {
        var bytes = ByteArray(0)
        var syncs = 0
        var failWrites = false
        /** How many of the next reads fail, as a read of a real file can once in a while. */
        var failReads = 0
        override fun size() = bytes.size.toLong()
        override fun read(offset: Long, destination: ByteArray, start: Int, count: Int): Int {
            if (failReads > 0) { failReads--; throw java.io.IOException("read failed") }
            if (offset >= bytes.size) return -1
            val n = minOf(count, bytes.size - offset.toInt()); bytes.copyInto(destination, start, offset.toInt(), offset.toInt() + n); return n
        }
        override fun write(offset: Long, source: ByteArray, start: Int, count: Int): Int {
            if (failWrites) throw java.io.IOException("write failed")
            val end = offset.toInt() + count
            if (end > bytes.size) bytes = bytes.copyOf(end)
            source.copyInto(bytes, offset.toInt(), start, start + count); return count
        }
        override fun sync() { syncs++ }
        override fun close() {}
    }
    private val key = ByteArray(32) { it.toByte() }
    private val storage = ByteArray(16) { (it * 3).toByte() }
    private inner class Store(var wall: Long = 1_000_000L) {
        val a = MemorySlot(); val b = MemorySlot(); val log = MemoryFile()
        fun open() = HistoryRepository(a, b, journal = HistoryJournal(log, key, storage, "app.klipino"), wallMillis = { wall })
            .also { if (it.state.generation == 0L) it.initialize(true) }
    }

    @Test fun capturesAreJournaledAndReplayAfterRestart() {
        val store = Store(); val repo = store.open()
        val slotA = store.a.bytes.copyOf(); val slotB = store.b.bytes.copyOf()
        repeat(5) { assertEquals(CaptureResult.SAVED, repo.capture("copy $it", it.toLong())) }
        // Snapshots untouched: each copy cost one small journal append.
        assertArrayEquals(slotA, store.a.bytes); assertArrayEquals(slotB, store.b.bytes)
        assertTrue(repo.verifyDurable())
        assertEquals((0 until 5).map { "copy $it" }.reversed(), store.open().state.entries.map { it.text })
    }

    @Test fun tornJournalTailLosesOnlyTheUnacknowledgedCopy() {
        val store = Store(); val repo = store.open()
        repo.capture("kept", 1)
        val before = store.log.bytes.size
        repo.capture("torn", 2)
        store.log.bytes = store.log.bytes.copyOf(before + (store.log.bytes.size - before) / 2)
        val reopened = store.open()
        assertEquals(listOf("kept"), reopened.state.entries.map { it.text })
        // The next save after a damaged tail writes a full snapshot.
        reopened.capture("next", 3)
        assertEquals(listOf("next", "kept"), store.open().state.entries.map { it.text })
    }

    @Test fun aJournalReadThatFailsOnceIsReadAgain() {
        val store = Store(); val repo = store.open()
        repeat(5) { repo.capture("copy $it", it.toLong()) }
        store.log.failReads = 1
        val reopened = store.open()
        assertEquals(5, reopened.state.entries.size)
        reopened.initialize(true)
        assertEquals(5, store.open().state.entries.size)
    }

    @Test fun aJournalThatCannotBeReadStopsTheStartAndChangesNothing() {
        val store = Store(); val repo = store.open()
        repeat(5) { repo.capture("copy $it", it.toLong()) }
        val slotA = store.a.bytes.copyOf(); val slotB = store.b.bytes.copyOf(); val log = store.log.bytes.copyOf()
        store.log.failReads = 100
        try { store.open(); fail("started without its journal") } catch (error: StoreException) { assertEquals("JOURNAL_UNREADABLE", error.reason) }
        assertArrayEquals(slotA, store.a.bytes); assertArrayEquals(slotB, store.b.bytes); assertArrayEquals(log, store.log.bytes)
        // Once the file reads again, every acknowledged copy is there.
        store.log.failReads = 0
        store.open().initialize(true)
        assertEquals((0 until 5).map { "copy $it" }.reversed(), store.open().state.entries.map { it.text })
    }

    @Test fun deleteErasesTheJournal() {
        val store = Store(); val repo = store.open()
        repo.capture("secret note", 1); repo.capture("other", 2)
        repo.delete(repo.state.entries.last().id)
        val text = String(store.log.bytes, Charsets.ISO_8859_1)
        assertFalse(text.contains("secret"))
        assertTrue(store.log.bytes.drop(HistoryJournal.HEADER).all { it == 0.toByte() })
        assertEquals(listOf("other"), store.open().state.entries.map { it.text })
    }

    @Test fun failedJournalWriteFallsBackToFullSnapshot() {
        val store = Store(); val repo = store.open()
        store.log.failWrites = true
        try { repo.capture("lost", 1); fail("write acknowledged") } catch (_: java.io.IOException) { }
        assertTrue(repo.state.entries.isEmpty())
        store.log.failWrites = false
        repo.capture("saved", 2)
        assertEquals(listOf("saved"), store.open().state.entries.map { it.text })
    }

    @Test fun journalCompactsWhenFull() {
        val store = Store(); val repo = store.open()
        repo.setLimit(UNLIMITED)
        repeat(HistoryJournal.MAX_RECORDS + 3) { repo.capture("n$it", it.toLong()) }
        assertTrue(store.log.bytes.size < HistoryJournal.MAX_BYTES + 70_000)
        assertEquals(HistoryJournal.MAX_RECORDS + 3, store.open().state.entries.size)
    }

    @Test fun pinnedEntriesSurviveLimitsAgeAndClear() {
        val store = Store(); val repo = store.open()
        repo.setLimit(MIN_LIMIT)
        val keep = repo.addNote("snippet", 1, title = "Address", folder = "Work")
        repeat(40) { repo.capture("copy $it", 10L + it) }
        assertEquals(MIN_LIMIT + 1, repo.state.entries.size)
        assertEquals("snippet", repo.entry(keep)!!.text)
        store.wall = 400L * 86_400_000L
        repo.setRetention(30, 0)
        assertEquals(listOf("snippet"), repo.state.entries.map { it.text })
        repo.capture("fresh", store.wall)
        repo.clear()
        assertEquals(listOf("snippet"), store.open().state.entries.map { it.text })
        repo.clear(keepProtected = false)
        assertTrue(store.open().state.entries.isEmpty())
    }

    @Test fun copyingAPinnedTextKeepsItPinned() {
        val repo = Store().open()
        val note = repo.addNote("hello", 1, folder = "Greetings")
        repo.capture("other", 2); assertEquals(CaptureResult.SAVED, repo.capture("hello", 3))
        // The pinned entry stays below the newer copy, with its pin, folder and id, and takes the new copy's time.
        assertEquals(listOf("other", "hello"), repo.state.entries.map { it.text })
        val hello = repo.state.entries[1]
        assertTrue(hello.pinned); assertEquals("Greetings", hello.folder); assertEquals(note, hello.id); assertEquals(3L, hello.timestamp)
    }

    /** Pinned A, B, C arranged by hand between unpinned x, y, z: the list reads A z B y C x. */
    private fun arranged(store: Store): HistoryRepository {
        val repo = store.open()
        repo.capture("x", 10); repo.addNote("A", 11); repo.capture("y", 12); repo.addNote("B", 13); repo.capture("z", 14); repo.addNote("C", 15)
        fun id(text: String) = repo.state.entries.first { it.text == text }.id
        assertEquals(listOf("C", "z", "B", "y", "A", "x"), repo.state.entries.map { it.text })
        repo.moveEntry(id("A"), id("C"), pinnedOnly = true); repo.moveEntry(id("B"), id("C"), pinnedOnly = true)
        assertEquals(listOf("A", "z", "B", "y", "C", "x"), repo.state.entries.map { it.text })
        return repo
    }

    @Test fun pinnedEntryCopiedAgainKeepsItsPlaceAndIsNotSavedTwice() {
        val store = Store(); val repo = arranged(store)
        val before = repo.state.entries
        assertEquals(CaptureResult.SAVED, repo.capture("B", 20))
        val after = repo.state.entries
        assertEquals(listOf("A", "z", "B", "y", "C", "x"), after.map { it.text })
        assertEquals(before.map { it.id }, after.map { it.id })
        assertEquals(before[2].copy(timestamp = 20), after[2])
        assertEquals("B", repo.latestCopy?.text)
        // The same copy again (the clipboard echoing it, or a second tap) changes and saves nothing.
        val revision = repo.revision; val state = repo.state
        assertEquals(CaptureResult.DUPLICATE, repo.capture("B", 21))
        assertSame(state, repo.state); assertEquals(revision, repo.revision)
        // It was journaled like any copy, and a fresh start replays it to the same list.
        assertEquals(listOf("B"), HistoryJournal(store.log, key, storage, "app.klipino").peek(repo.state.generation).map { it.text })
        assertTrue(repo.verifyDurable())
        assertEquals(repo.state, store.open().state)
    }

    @Test fun copiesBetweenPinnedCopiesStillCountAsNew() {
        val store = Store(); val repo = arranged(store)
        repo.capture("y", 30)
        assertEquals(listOf("y", "A", "z", "B", "C", "x"), repo.state.entries.map { it.text })
        assertEquals(CaptureResult.SAVED, repo.capture("B", 31))
        // y is still on top, but B was copied after it, so copying y again is a new copy, as it always was.
        val y = repo.state.entries.first()
        assertEquals(CaptureResult.SAVED, repo.capture("y", 32))
        assertEquals(32L, repo.state.entries.first().timestamp); assertTrue(repo.state.entries.first().id > y.id)
        assertEquals(CaptureResult.DUPLICATE, repo.capture("y", 33))
        assertEquals(listOf("y", "A", "z", "B", "C", "x"), repo.state.entries.map { it.text })
        assertTrue(repo.state.entries.zipWithNext().all { (newer, older) -> newer.id > older.id })
        assertEquals(repo.state, store.open().state)
    }

    @Test fun unpinnedTextCopiedAgainStillMovesToTheTop() {
        val repo = arranged(Store())
        val x = repo.state.entries.last()
        assertEquals(CaptureResult.SAVED, repo.capture("x", 40))
        assertEquals(listOf("x", "A", "z", "B", "y", "C"), repo.state.entries.map { it.text })
        assertTrue(repo.state.entries.first().id > x.id); assertEquals(40L, repo.state.entries.first().timestamp)
    }

    @Test fun noteWithAPinnedTextKeepsItsPlace() {
        val store = Store(); val repo = arranged(store)
        val b = repo.state.entries[2]
        assertEquals(b.id, repo.addNote("B", 50, title = "Bee"))
        assertEquals(b.copy(timestamp = 50, title = "Bee"), repo.state.entries[2])
        // A note that is not pinned itself still finds the text pinned, and leaves it where it is.
        repo.addNote("C", 51, pinned = false)
        assertEquals(listOf("A", "z", "B", "y", "C", "x"), repo.state.entries.map { it.text }); assertTrue(repo.state.entries[4].pinned)
        assertEquals(repo.state, store.open().state)
    }

    @Test fun deleteAndUndoAroundAPinnedCopyKeepTheOrder() {
        val repo = arranged(Store())
        repo.capture("B", 60)
        val order = repo.state.entries
        repo.delete(order[1].id); repo.undoDelete(repo.undoToken)
        assertEquals(order, repo.state.entries)
    }

    @Test fun consecutiveModeStillAddsTheCopyOnTopAndLeavesThePinnedEntry() {
        val repo = arranged(Store()); repo.setDuplicateMode(DuplicateMode.CONSECUTIVE_ONLY)
        repo.capture("B", 70)
        assertEquals(listOf("B", "A", "z", "B", "y", "C", "x"), repo.state.entries.map { it.text })
        assertFalse(repo.state.entries.first().pinned); assertTrue(repo.state.entries[3].pinned)
    }

    @Test fun editReplacesTextAndMergesDuplicates() {
        val store = Store(); val repo = store.open()
        repo.capture("a", 1); repo.capture("b", 2)
        val a = repo.state.entries.last().id
        assertTrue(repo.edit(a, "b", "Title", updateTitle = true))
        assertEquals(listOf("b"), repo.state.entries.map { it.text })
        assertEquals("Title", store.open().state.entries.single().title)
        try { repo.edit(a, "", null); fail() } catch (_: StoreException) { }
    }

    @Test fun bulkDeleteRestoresTogether() {
        val repo = Store().open()
        repeat(4) { repo.capture("e$it", it.toLong()) }
        val ids = repo.state.entries.take(3).map { it.id }
        assertEquals(3, repo.deleteMany(ids))
        assertEquals(3, repo.undoCount)
        assertEquals(HistoryRepository.UndoResult.RESTORED, repo.undoDelete(repo.undoToken))
        assertEquals(listOf("e3", "e2", "e1", "e0"), repo.state.entries.map { it.text })
    }

    @Test fun bulkPinFolderAndBump() {
        val repo = Store().open()
        repeat(3) { repo.capture("e$it", it.toLong()) }
        val ids = repo.state.entries.map { it.id }
        assertEquals(3, repo.setPinnedMany(ids, true))
        assertEquals(2, repo.moveToFolder(ids.drop(1), "Links"))
        assertEquals(listOf("Links", "Links"), repo.search("", folder = "Links").map { it.folder })
        val oldest = repo.state.entries.last().id
        assertTrue(repo.bump(oldest, 99))
        assertEquals("e0", repo.state.entries.first().text)
        assertEquals(2, repo.locate(repo.state.entries.last().id))
    }

    @Test fun pinnedEntriesMoveOnePlaceAndKeepTheirDetails() {
        val store = Store(); val repo = store.open()
        listOf("a", "b", "c", "d", "e").forEachIndexed { index, text -> repo.capture(text, 100L + index) }
        fun id(text: String) = repo.state.entries.first { it.text == text }.id
        repo.setPinnedMany(listOf(id("a"), id("c"), id("e")), true)
        repo.edit(id("a"), "a", "Title A", updateTitle = true); repo.moveToFolder(listOf(id("a")), "Work")
        fun pinned() = repo.search("", pinnedOnly = true).map { it.text }
        assertEquals(listOf("e", "c", "a"), pinned())
        val ids = repo.state.entries.map { it.id }; val times = repo.state.entries.map { it.timestamp }

        // Up: "a" passes "c", stepping over the unpinned "b" between them.
        val now = repo.movePinned(id("a"), up = true)
        assertEquals(id("a"), now)
        assertEquals(listOf("e", "a", "c"), pinned())
        assertEquals(listOf("e", "d", "a", "b", "c"), repo.state.entries.map { it.text })
        // The places keep their ids, so ids are still in order. Each text keeps the time it was copied at.
        assertEquals(ids, repo.state.entries.map { it.id })
        assertEquals(listOf(104L, 103L, 100L, 101L, 102L), repo.state.entries.map { it.timestamp })
        assertNotEquals(times, repo.state.entries.map { it.timestamp })
        val a = repo.state.entries.first { it.text == "a" }
        assertTrue(a.pinned); assertEquals("Title A", a.title); assertEquals("Work", a.folder)
        assertFalse(repo.state.entries.first { it.text == "b" }.pinned)

        assertEquals(listOf("a", "e", "c"), pinned().also { repo.movePinned(id("a"), up = true) }.let { pinned() })
        // Already first, not pinned, or unknown: nothing changes.
        val generation = repo.state.generation
        assertEquals(-1L, repo.movePinned(id("a"), up = true)); assertEquals(-1L, repo.movePinned(id("c"), up = false))
        assertEquals(-1L, repo.movePinned(id("b"), up = true)); assertEquals(-1L, repo.movePinned(987654L, up = false))
        assertEquals(generation, repo.state.generation)
        assertEquals(listOf("e", "a", "c"), pinned().also { repo.movePinned(id("a"), up = false) }.let { pinned() })

        // Survives a restart.
        assertEquals(listOf("e", "a", "c"), store.open().search("", pinnedOnly = true).map { it.text })
    }
    @Test fun pinnedEntriesMoveWithinTheirFolder() {
        val repo = Store().open()
        listOf("w1", "x", "w2", "w3").forEachIndexed { index, text -> repo.capture(text, 100L + index) }
        fun id(text: String) = repo.state.entries.first { it.text == text }.id
        repo.setPinnedMany(repo.state.entries.map { it.id }, true)
        repo.moveToFolder(listOf(id("w1"), id("w2"), id("w3")), "Work")
        // In the Work folder "w1" moves past "w2"; "x", pinned but in no folder, stays where it is.
        assertEquals(id("w2"), repo.movePinned(id("w1"), up = true, folder = "Work"))
        assertEquals(listOf("w3", "w1", "x", "w2"), repo.state.entries.map { it.text })
        assertEquals(listOf("w3", "w1", "w2"), repo.search("", pinnedOnly = true, folder = "Work").map { it.text })
        assertEquals(-1L, repo.movePinned(id("w2"), up = false, folder = "Work"))
    }

    /** After any move: ids in their old places, every entry otherwise as it was, and a snapshot that validates, round-trips and reloads. */
    private fun assertMoved(store: Store, repo: HistoryRepository, order: List<String>, ids: List<Long>, original: Map<String, Entry>) {
        assertEquals(order, repo.state.entries.map { it.text })
        assertEquals(ids, repo.state.entries.map { it.id })
        for (entry in repo.state.entries) assertEquals(original.getValue(entry.text).copy(id = entry.id), entry)
        assertEquals(repo.state, SnapshotCodec.decode(SnapshotCodec.encode(repo.state)))
        assertTrue(repo.verifyDurable())
        assertEquals(repo.state.entries, store.open().state.entries)
    }
    @Test fun anEntryMovesToThePlaceOfAnotherAndKeepsItsOwnTime() {
        val store = Store(); val repo = store.open()
        listOf("a", "b", "c", "d", "e").forEachIndexed { index, text -> repo.capture(text, 100L + index) }
        fun id(text: String) = repo.state.entries.first { it.text == text }.id
        repo.setPinnedMany(listOf(id("d")), true)
        repo.edit(id("d"), "d", "Title D", updateTitle = true); repo.moveToFolder(listOf(id("d"), id("b")), "Work")
        val ids = repo.state.entries.map { it.id }; val original = repo.state.entries.associateBy { it.text }
        assertEquals(listOf("e", "d", "c", "b", "a"), repo.state.entries.map { it.text })

        // Down from the first place to the middle: the two entries it passes each move up one place.
        val third = id("c")
        assertEquals(third, repo.moveEntry(id("e"), third)); assertEquals(third, id("e"))
        assertMoved(store, repo, listOf("d", "c", "e", "b", "a"), ids, original)
        // Up from the last place to the first: everything else moves down one place.
        val first = id("d")
        assertEquals(first, repo.moveEntry(id("a"), first))
        assertMoved(store, repo, listOf("a", "d", "c", "e", "b"), ids, original)
        // From the middle to the last place.
        val last = id("b")
        assertEquals(last, repo.moveEntry(id("c"), last))
        assertMoved(store, repo, listOf("a", "d", "e", "b", "c"), ids, original)
        // Two neighbours simply trade places.
        assertEquals(id("a"), repo.moveEntry(id("d"), id("a")))
        assertMoved(store, repo, listOf("d", "a", "e", "b", "c"), ids, original)
        // The times now run out of order, each with its own text.
        assertEquals(listOf(103L, 100L, 104L, 101L, 102L), repo.state.entries.map { it.timestamp })

        // The same entry twice, or one that does not exist: nothing is written.
        val generation = repo.state.generation
        assertEquals(-1L, repo.moveEntry(id("a"), id("a"))); assertEquals(-1L, repo.moveEntry(id("a"), 987654L))
        assertEquals(-1L, repo.moveEntry(987654L, id("a")))
        assertEquals(generation, repo.state.generation)

        // A new copy still goes on top with the next id, and a deleted entry comes back to its own place.
        repo.capture("f", 200)
        assertEquals(listOf("f", "d", "a", "e", "b", "c"), repo.state.entries.map { it.text })
        repo.delete(id("e")); val token = repo.undoToken
        repo.moveEntry(id("c"), id("d"))
        repo.undoDelete(token)
        assertEquals(listOf("f", "c", "d", "e", "a", "b"), repo.state.entries.map { it.text })
        assertEquals(repo.state, SnapshotCodec.decode(SnapshotCodec.encode(repo.state)))
    }
    @Test fun aMoveInsideAViewLeavesEveryOtherEntryInItsPlace() {
        val store = Store(); val repo = store.open()
        listOf("p1", "x", "w1", "p2", "y", "w2", "p3", "w3").forEachIndexed { index, text -> repo.capture(text, 100L + index) }
        fun id(text: String) = repo.state.entries.first { it.text == text }.id
        repo.setPinnedMany(listOf("p1", "p2", "p3", "w2").map(::id), true)
        repo.moveToFolder(listOf("w1", "w2", "w3").map(::id), "Work")
        val ids = repo.state.entries.map { it.id }; val original = repo.state.entries.associateBy { it.text }
        assertEquals(listOf("w3", "p3", "w2", "y", "p2", "w1", "x", "p1"), repo.state.entries.map { it.text })

        // Among the pinned entries "p3" goes to the place of "p1": only "w2", "p2" and "p1" make room.
        val place = id("p1")
        assertEquals(place, repo.moveEntry(id("p3"), place, pinnedOnly = true))
        assertMoved(store, repo, listOf("w3", "w2", "p2", "y", "p1", "w1", "x", "p3"), ids, original)
        assertEquals(listOf("w2", "p2", "p1", "p3"), repo.search("", pinnedOnly = true).map { it.text })
        // In the Work folder "w1" goes to the top.
        assertEquals(id("w3"), repo.moveEntry(id("w1"), id("w3"), folder = "Work"))
        assertMoved(store, repo, listOf("w1", "w3", "p2", "y", "p1", "w2", "x", "p3"), ids, original)
        assertEquals(listOf("w1", "w3", "w2"), repo.search("", folder = "Work").map { it.text })
        // Pinned and in the folder at once: "w2" is the only such entry, so it has nowhere to go.
        val generation = repo.state.generation
        assertEquals(-1L, repo.moveEntry(id("w2"), id("w1"), pinnedOnly = true, folder = "Work"))
        // An entry outside the view is neither moved nor moved to.
        assertEquals(-1L, repo.moveEntry(id("x"), id("p2"), pinnedOnly = true)); assertEquals(-1L, repo.moveEntry(id("p2"), id("x"), pinnedOnly = true))
        assertEquals(-1L, repo.moveEntry(id("w1"), id("y"), folder = "Work"))
        assertEquals(generation, repo.state.generation)
    }
    @Test fun aPrivateEntryMovesWithItsDeadline() {
        val a = MemorySlot(); val b = MemorySlot(); var elapsed = 1_000L
        val repo = HistoryRepository(a, b, clock = HistoryClock { HistoryTime(7, elapsed) })
        repo.setSensitivePolicy(true, true, 5)
        repo.capture("plain", 1); repo.capture("private", 2, sensitive = true); repo.capture("top", 3)
        val before = repo.state.entries.first { it.text == "private" }
        assertNotNull(before.expiry)
        assertEquals(3L, repo.moveEntry(before.id, 3L))
        val after = repo.state.entries.first()
        assertEquals(before.copy(id = 3), after)
        assertEquals(repo.state, SnapshotCodec.decode(a.bytes))
        // It still runs out at its own deadline, wherever it stands.
        elapsed = before.expiry!!.elapsed + 1
        assertTrue(repo.expire()); assertEquals(listOf("top", "plain"), repo.state.entries.map { it.text })
    }
    @Test fun limitsFollowTimeAndPlaceAfterAMove() {
        val day = 86_400_000L
        val store = Store(100 * day); val repo = store.open()
        repo.capture("old", 90 * day); repo.capture("mid", 95 * day); repo.capture("new", 99 * day)
        fun id(text: String) = repo.state.entries.first { it.text == text }.id
        // The oldest text is moved to the top; the newest is now last.
        repo.moveEntry(id("old"), id("new"))
        assertEquals(listOf("old", "new", "mid"), repo.state.entries.map { it.text })
        // "Delete after" goes by each entry's own time: the next deadline is that of "old", not of the last entry.
        repo.setRetention(30, 0)
        store.wall = 119 * day + 23 * 3_600_000L + 1_800_000L
        assertEquals(1_800_000L, repo.expiryDelay())
        store.wall = 120 * day + 1
        assertTrue(repo.expire()); assertEquals(listOf("new", "mid"), repo.state.entries.map { it.text })
        // A stricter age limit removes by time as well, whatever the order.
        repo.moveEntry(id("mid"), id("new"))
        store.wall = 105 * day; repo.setRetention(7, 0)
        assertEquals(listOf("new"), repo.state.entries.map { it.text })
    }
    @Test fun importPlacesRestoredEntriesBelowNewerOnesAfterAMove() {
        val repo = Store().open()
        repo.capture("t1", 1_000); repo.capture("t5", 5_000); repo.capture("t10", 10_000)
        fun id(text: String) = repo.state.entries.first { it.text == text }.id
        // The oldest text stands on top, as the owner arranged it.
        repo.moveEntry(id("t1"), id("t10"))
        assertEquals(listOf("t1", "t10", "t5"), repo.state.entries.map { it.text })
        val result = repo.importEntries(listOf(ImportItem("i7", 7_000, false), ImportItem("i20", 20_000, false), ImportItem("i0", 500, false)), raiseLimit = false)
        assertEquals(3, result.added)
        // Existing entries keep their order; each restored one stands below everything newer than itself.
        assertEquals(listOf("i20", "t1", "t10", "i7", "t5", "i0"), repo.state.entries.map { it.text })
        val ids = repo.state.entries.map { it.id }
        assertEquals(ids.sortedDescending(), ids); assertEquals(ids.size, ids.toSet().size)
        assertEquals(mapOf("i20" to 20_000L, "t1" to 1_000L, "t10" to 10_000L, "i7" to 7_000L, "t5" to 5_000L, "i0" to 500L),
            repo.state.entries.associate { it.text to it.timestamp })
    }
    @Test fun aBackupRestoredIntoAnEmptyHistoryKeepsTheOrderTheOwnerArranged() {
        val repo = Store().open()
        repo.capture("first copy", 1_000); repo.capture("second copy", 2_000); repo.capture("third copy", 3_000)
        repo.addNote("older pin", 4_000, title = "Old", folder = "Work"); repo.addNote("newer pin", 5_000)
        repo.capture("latest copy", 6_000)
        fun id(text: String) = repo.state.entries.first { it.text == text }.id
        // The owner drags the older pin above the newer one, and then the first copy to the top.
        repo.moveEntry(id("older pin"), id("newer pin"), pinnedOnly = true)
        repo.moveEntry(id("first copy"), id("latest copy"))
        val arranged = repo.state.entries.map { listOf(it.text, it.timestamp, it.pinned, it.title, it.folder) }
        assertEquals(listOf("first copy", "latest copy", "older pin", "newer pin", "third copy", "second copy"), arranged.map { it[0] })
        // Through an encrypted backup, written and read as the app does.
        val password = "correct horse".toCharArray()
        val file = java.io.ByteArrayOutputStream().also { out ->
            BackupCodec.encrypt(repo.state.entries.filter { !it.sensitive }.map { ExportEntry(it.text, it.timestamp, it.pinned, it.title, it.folder) },
                password, out, 7_000, iterations = 10_000)
        }.toByteArray()
        val items = BackupCodec.decrypt(java.io.ByteArrayInputStream(file), password).map { ImportItem(it.text, it.timestamp, it.pinned, it.title, it.folder) }
        val restored = Store().open()
        assertEquals(6, restored.importEntries(items, raiseLimit = true, inOrder = true).added)
        assertEquals(arranged, restored.state.entries.map { listOf(it.text, it.timestamp, it.pinned, it.title, it.folder) })
        val ids = restored.state.entries.map { it.id }
        assertEquals(ids.sortedDescending(), ids)
        // Without the backup's order, a list of other texts goes by time, newest first.
        val timed = Store().open()
        timed.importEntries(items, raiseLimit = true)
        assertEquals(listOf("latest copy", "newer pin", "older pin", "third copy", "second copy", "first copy"), timed.state.entries.map { it.text })
    }
    @Test fun aBackupRestoredIntoAHistoryKeepsTheOrderOfBothLists() {
        val repo = Store().open()
        repo.capture("t1", 1_000); repo.capture("t5", 5_000); repo.capture("t10", 10_000)
        fun id(text: String) = repo.state.entries.first { it.text == text }.id
        repo.moveEntry(id("t1"), id("t10"))
        // The backup's own order is not by time either: i7 was dragged above i20.
        val result = repo.importEntries(listOf(ImportItem("i7", 7_000, false), ImportItem("i20", 20_000, true), ImportItem("i0", 500, false)),
            raiseLimit = false, inOrder = true)
        assertEquals(3, result.added)
        // Each list keeps its order. The backup's first part holds a newer entry (i20) than any existing one, so it goes first;
        // i0 is older than every existing entry and goes last.
        assertEquals(listOf("i7", "i20", "t1", "t10", "t5", "i0"), repo.state.entries.map { it.text })
        assertTrue(repo.state.entries.single { it.text == "i20" }.pinned)
        val ids = repo.state.entries.map { it.id }
        assertEquals(ids.sortedDescending(), ids)
    }
    @Test fun undoReportsTheTimeItHasLeft() {
        val a = MemorySlot(); val b = MemorySlot(); var monotonic = 50_000L
        val repo = HistoryRepository(a, b, monotonicMillis = { monotonic })
        repo.capture("gone", 1)
        assertEquals(0L, repo.undoLeftMs)
        repo.delete(1)
        assertEquals(30_000L, repo.undoLeftMs)
        monotonic += 12_500; assertEquals(17_500L, repo.undoLeftMs)
        monotonic += 17_500; assertEquals(0L, repo.undoLeftMs); assertTrue(repo.undoToken != 0L)
        monotonic += 1; assertEquals(0L, repo.undoLeftMs); assertEquals(0L, repo.undoToken)
    }

    @Test fun importMergesByTimeAndRaisesLimit() {
        val repo = Store().open()
        repo.setLimit(MIN_LIMIT)
        repo.capture("existing", 10_000)
        val items = (0 until 60).map { ImportItem("imported $it", it * 10L, it == 0, if (it == 1) "T" else null, if (it == 2) "F" else null) } +
            ImportItem("existing", 1, true)
        val result = repo.importEntries(items, raiseLimit = true)
        assertEquals(60, result.added); assertEquals(1, result.merged)
        assertEquals(100, repo.state.limit)
        assertEquals("existing", repo.state.entries.first().text)
        assertTrue(repo.state.entries.first().pinned)
        assertEquals("imported 59", repo.state.entries[1].text)
        val ids = repo.state.entries.map { it.id }
        assertEquals(ids.sortedDescending(), ids); assertEquals(ids.size, ids.toSet().size)
        assertEquals("T", repo.state.entries.first { it.text == "imported 1" }.title)
    }

    @Test fun unlimitedHistoryIsBoundedByStorage() {
        val repo = Store().open()
        repo.setLimit(UNLIMITED)
        repo.setRetention(0, 5)
        val big = "x".repeat(60_000)
        repeat(120) { repo.capture("$it $big", it.toLong()) }
        val size = repo.state.entries.sumOf { it.encodedSize }
        assertTrue(size <= 5 * 1024 * 1024)
        assertEquals("119 $big", repo.state.entries.first().text)
    }

    @Test fun aSmallerStorageLimitIsCountedBeforeItIsSet() {
        val repo = Store().open()
        repo.setLimit(UNLIMITED)
        val big = "x".repeat(60_000)
        repeat(120) { repo.capture("$it $big", it.toLong()) }
        repo.setPinnedMany(listOf(repo.state.entries.last().id), true)
        val before = repo.state.entries
        val counted = repo.retentionDeletes(0, 5)
        // Counting changes nothing; setting the limit then deletes exactly that many, never the pinned one.
        assertEquals(before, repo.state.entries)
        assertTrue(counted > 0)
        repo.setRetention(0, 5)
        assertEquals(counted, before.size - repo.state.entries.size)
        assertTrue(repo.state.entries.any { it.pinned && it.text.startsWith("0 ") })
        assertEquals(0, repo.retentionDeletes(0, 5))
        assertEquals(0, repo.retentionDeletes(0, 10))
    }

    @Test fun formatFourRoundTripsMetadataAndSettings() {
        val snapshot = Snapshot(9, UNLIMITED, 20, false, listOf(
            Entry(12, 5, "text", pinned = true, title = "Café ☕", folder = "Notes"),
            Entry(10, 4, "secret", sensitive = true, expiry = Expiry(3, 1000)),
            Entry(3, 1, "plain")), DuplicateMode.CONSECUTIVE_ONLY, true, true, 7,
            maxAgeDays = 30, storageMb = 10, cleanFlags = 3, excludedApps = listOf("com.bank", "org.secret"))
        assertEquals(snapshot, SnapshotCodec.decode(SnapshotCodec.encode(snapshot)))
        assertThrows(StoreException::class.java) {
            SnapshotCodec.encode(snapshot.copy(entries = listOf(Entry(1, 1, "x", sensitive = true, pinned = true))))
        }
    }

    @Test fun labelsAreSingleLineAndBounded() {
        assertNull(cleanLabel("  \n ", 10))
        assertEquals("a b", cleanLabel("a\nb", 10))
        assertEquals(MAX_FOLDER_LENGTH, cleanLabel("f".repeat(500), MAX_FOLDER_LENGTH)!!.length)
    }

    @Test fun ageRetentionSchedulesARecheck() {
        val store = Store(); val repo = store.open()
        repo.setRetention(1, 0)
        repo.capture("old", store.wall)
        val delay = repo.expiryDelay()!!
        assertTrue(delay in 1..3_600_000)
        store.wall += 2 * 86_400_000L
        assertTrue(repo.expire())
        assertTrue(repo.state.entries.isEmpty())
    }

    @Test fun importKeepsThePinOfATextRepeatedInTheFile() {
        val repo = Store().open()
        val result = repo.importEntries(listOf(ImportItem("twice", 2_000, false), ImportItem("twice", 1_000, true, "T", "F")), raiseLimit = true)
        assertEquals(1, result.added); assertEquals(1, result.merged)
        val entry = repo.state.entries.single()
        assertEquals(2_000L, entry.timestamp)
        assertTrue(entry.pinned); assertEquals("T", entry.title); assertEquals("F", entry.folder)
    }

    @Test fun labelWithALoneSurrogateIsRefusedBeforeItReachesTheJournal() {
        val store = Store(); val repo = store.open()
        try { repo.addNote("note", 1, title = "bad \uD83D title"); fail("accepted") } catch (e: StoreException) { assertEquals("INVALID_TEXT", e.reason) }
        assertTrue(repo.state.entries.isEmpty())
        // Later saves, journaled or full, still work and survive a restart.
        repo.capture("next", 2); repo.setPinned(repo.state.entries.first().id, true)
        assertEquals(listOf("next"), store.open().state.entries.map { it.text })
    }
    @Test fun imagesFollowTheAgeLimitAndItsClockGuard() {
        val day = 86_400_000L; val bootWall = 1_000L * day; val elapsed = 60_000L
        val now = bootWall + elapsed
        // No limit: nothing is ever too old.
        assertEquals(Long.MIN_VALUE, app.klipino.client.imageCutoff(0, now, elapsed, bootWall))
        // One day: an image from 25 hours ago is past it, one from 23 hours ago is not.
        val cutoff = app.klipino.client.imageCutoff(1, now, elapsed, bootWall)
        assertTrue(now - 25 * 3_600_000L < cutoff); assertTrue(now - 23 * 3_600_000L >= cutoff)
        // The date is set 40 days ahead: nothing may be deleted until it returns.
        assertEquals(Long.MIN_VALUE, app.klipino.client.imageCutoff(1, now + 40 * day, elapsed, bootWall))
        // Real time passing moves the clock and the time since boot together, so the limit keeps working.
        assertEquals(now + 3 * day - day, app.klipino.client.imageCutoff(1, now + 3 * day, elapsed + 3 * day, bootWall))
        // A date set back is not a reason to wait.
        assertEquals(now - 2 * day - day, app.klipino.client.imageCutoff(1, now - 2 * day, elapsed, bootWall))
    }

    @Test fun ageLimitPausesWhileTheClockIsAheadOfElapsedTime() {
        val a = MemorySlot(); val b = MemorySlot()
        var wall = 1_000L * 86_400_000L; var elapsed = 60_000L
        val repo = HistoryRepository(a, b, clock = HistoryClock { HistoryTime(7, elapsed) }, wallMillis = { wall })
        repo.initialize(true)
        repo.setRetention(1, 0)
        repo.capture("kept through a wrong date", wall)
        // The date is set 40 days ahead; one real minute has passed.
        wall += 40L * 86_400_000L; elapsed += 60_000
        assertFalse(repo.expire())
        repo.capture("copied under the wrong date", wall)
        assertEquals(2, repo.state.entries.size)
        // The date is set back: nothing was lost, and the limit works again.
        wall -= 40L * 86_400_000L
        assertEquals(2, repo.state.entries.size)
        // Two real days later the age limit applies as usual.
        wall += 2L * 86_400_000L; elapsed += 2L * 86_400_000L
        assertTrue(repo.expire())
        assertEquals(listOf("copied under the wrong date"), repo.state.entries.map { it.text })
    }

    @Test fun restoreCountsOnlyWhatTheLimitsKeep() {
        val day = 86_400_000L
        val repo = Store(100L * day).open()
        repo.setLimit(MIN_LIMIT)
        repo.setRetention(7, 0)
        // Three recent items and seventy older than the week that is kept, one of them pinned.
        val items = (0 until 3).map { ImportItem("recent $it", 100L * day - it * 1_000L, false) } +
            (0 until 70).map { ImportItem("old $it", 50L * day + it, it == 0) }
        val result = repo.importEntries(items, raiseLimit = true)
        assertEquals(4, result.added); assertEquals(69, result.skipped); assertEquals(4, result.total)
        assertEquals(4, repo.state.entries.size)
        assertTrue(repo.state.entries.single { it.text == "old 0" }.pinned)
        // Items that were never kept must not raise the limit.
        assertEquals(MIN_LIMIT, repo.state.limit)
        // The storage limit turns items away too, and they are counted the same way.
        val small = Store().open()
        small.setRetention(0, 5)
        val big = "x".repeat(60_000)
        val full = small.importEntries((0 until 100).map { ImportItem(big + it, 1_000L + it, false) }, raiseLimit = true)
        assertTrue(full.skipped > 0)
        assertEquals(100, full.added + full.skipped)
        assertEquals(full.added, small.state.entries.size)
        assertEquals(big + 99, small.state.entries.first().text)
    }

    @Test fun restoreCountsSavedItemsTheStorageLimitRemoves() {
        val repo = Store().open()
        repo.setRetention(0, 5)
        val big = "x".repeat(60_000)
        repo.capture("short note", 1_000)
        for (i in 0 until 200) repo.capture(big + i, 2_000L + i)
        val before = repo.state.entries.map { it.text }.toSet()
        // One newer item comes in; to make room the storage limit takes older ones already saved.
        val result = repo.importEntries(listOf(ImportItem(big + "new", 9_000, false)), raiseLimit = true, inOrder = true)
        val after = repo.state.entries.map { it.text }.toSet()
        assertEquals(1, result.added); assertEquals(0, result.skipped)
        assertTrue(result.removed > 0)
        assertEquals((before - after).size, result.removed)
        assertEquals(before.size + result.added - result.removed, after.size)
        // Nothing removed, nothing reported.
        assertEquals(0, Store().open().importEntries(listOf(ImportItem("one", 5_000, false)), raiseLimit = true).removed)
    }

    @Test fun restorePreviewCountsImagesAlreadySavedAgainstTheImageLimit() {
        // 20 kept, 1 saved, a backup of 20: one of the 21 goes, and the preview says so.
        assertEquals(app.klipino.ui.ImagesNote.NEWEST_WITH_SAVED, app.klipino.ui.imagesNote(20, 1, 20))
        assertEquals(app.klipino.ui.ImagesNote.ALL, app.klipino.ui.imagesNote(20, 0, 20))
        assertEquals(app.klipino.ui.ImagesNote.ALL, app.klipino.ui.imagesNote(19, 1, 20))
        assertEquals(app.klipino.ui.ImagesNote.NEWEST, app.klipino.ui.imagesNote(50, 0, 20))
        assertEquals(app.klipino.ui.ImagesNote.NEWEST, app.klipino.ui.imagesNote(50, 5, 20))
        assertEquals(app.klipino.ui.ImagesNote.OFF, app.klipino.ui.imagesNote(20, 1, 0))
    }

    @Test fun restoreCountsSavedImagesTheImageLimitRemoves() {
        val before = setOf("saved")
        val backup = (1..20).map { "b$it" }
        // The saved image is the newest: the oldest restored one goes, 19 are new and nothing saved left.
        assertEquals(19 to 0, app.klipino.ui.imagesChanged(before, (setOf("saved") + backup.drop(1)).toSet()))
        // The saved image is the oldest: all 20 are new and the saved one was removed to make room, which is said.
        assertEquals(20 to 1, app.klipino.ui.imagesChanged(before, backup.toSet()))
        // Restored again: nothing new, nothing removed.
        assertEquals(0 to 0, app.klipino.ui.imagesChanged(backup.toSet(), backup.toSet()))
    }

    @Test fun pausedAgeLimitDoesNotAskForAnImmediateRecheck() {
        val a = MemorySlot(); val b = MemorySlot()
        var wall = 1_000L * 86_400_000L; var elapsed = 60_000L
        val repo = HistoryRepository(a, b, clock = HistoryClock { HistoryTime(7, elapsed) }, wallMillis = { wall })
        repo.initialize(true)
        repo.setRetention(1, 0)
        repo.capture("kept through a wrong date", wall)
        // The date is set three days ahead; one real minute has passed. The entry looks overdue but is not deleted.
        wall += 3L * 86_400_000L; elapsed += 60_000
        assertFalse(repo.expire())
        // Nothing is due while the limit waits for the clock. A delay of zero here kept the recorder busy without rest.
        assertEquals(3_600_000L, repo.expiryDelay())
        wall -= 3L * 86_400_000L
        assertEquals(3_600_000L, repo.expiryDelay())
        // A real deadline is still reported: 23 hours on, the entry is due within the hour.
        wall += 23L * 3_600_000L + 1_800_000L; elapsed += 23L * 3_600_000L + 1_800_000L
        assertEquals(1_800_000L, repo.expiryDelay())
    }
}

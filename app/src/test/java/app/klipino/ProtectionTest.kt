package app.klipino

import app.klipino.core.*
import org.junit.Assert.*
import org.junit.Test

/** Pinned entries and entries in folders are protected: no automatic deletion removes them, and they don't count towards the limit. */
class ProtectionTest {
    private class MemorySlot : Slot {
        var bytes = byteArrayOf()
        override fun read() = bytes.copyOf()
        override fun writeAndSync(bytes: ByteArray) { this.bytes = bytes.copyOf() }
    }
    private val day = 86_400_000L
    private inner class Store(var wall: Long = 1_000L * day, private val heapRoom: Long = memoryRoom()) {
        val a = MemorySlot(); val b = MemorySlot()
        /** Starts from [snapshot] as if it had been saved. */
        fun seed(snapshot: Snapshot) = apply { a.bytes = SnapshotCodec.encode(snapshot.copy(generation = 1)) }
        fun open() = HistoryRepository(a, b, wallMillis = { wall }, heapRoom = heapRoom).also { it.initialize(true) }
    }
    /** Newest first, ids falling: [ordinary] plain entries, then [pinned] pinned ones, then [filed] ones in folders, interleaved by time. */
    private fun history(ordinary: Int, pinned: Int, filed: Int, now: Long): Snapshot {
        val total = ordinary + pinned + filed
        val kinds = ArrayList<Char>(total)
        var p = pinned; var f = filed
        // Spread the protected entries through the list, so the count limit has to look past them.
        repeat(total) { i -> kinds.add(when { i % 20 == 7 && p > 0 -> { p--; 'p' }; i % 8 == 3 && f > 0 -> { f--; 'f' }; else -> 'o' }) }
        // Whatever the pattern did not place goes to the end, the oldest place, where a limit would look first.
        for (i in kinds.indices.reversed()) if (kinds[i] == 'o' && p > 0) { kinds[i] = 'p'; p-- } else if (kinds[i] == 'o' && f > 0) { kinds[i] = 'f'; f-- }
        val entries = kinds.mapIndexed { i, kind ->
            Entry((total - i).toLong(), now - i * 1_000L, "$kind entry $i", pinned = kind == 'p', folder = if (kind == 'f') (if (i % 2 == 0) "Work" else "Recipes") else null,
                title = if (kind == 'f') "Title $i" else null)
        }
        return Snapshot(limit = DEFAULT_LIMIT, nextId = total + 1L, entries = entries)
    }
    private fun List<Entry>.kinds() = groupingBy { it.text[0] }.eachCount()

    @Test fun freshInstallsKeepFiveThousandAndASavedLimitStays() {
        assertEquals(5_000, DEFAULT_LIMIT)
        assertEquals(5_000, Snapshot().limit)
        assertTrue(DEFAULT_LIMIT in LIMIT_CHOICES)
        // A history saved with the old default of 100 keeps it: the limit is stored in the snapshot.
        val store = Store().seed(Snapshot(limit = 100, nextId = 1))
        assertEquals(100, store.open().state.limit)
        assertEquals(100, store.open().state.limit)
    }

    @Test fun theSpecExampleKeepsAllSixThousand() {
        val store = Store()
        val repo = store.seed(history(5_000, 300, 700, store.wall)).open()
        assertEquals(6_000, repo.state.entries.size)
        val protectedBefore = repo.state.entries.filter { it.isProtected }
        assertEquals(1_000, protectedBefore.size)
        val oldestOrdinary = repo.state.entries.last { !it.isProtected }
        // A new copy removes one eligible unprotected entry, the oldest; the pinned and filed ones stay untouched.
        assertEquals(CaptureResult.SAVED, repo.capture("a new copy", store.wall + 1))
        assertEquals(6_000, repo.state.entries.size)
        assertEquals(mapOf('o' to 4_999, 'p' to 300, 'f' to 700, 'a' to 1), repo.state.entries.kinds())
        assertEquals(protectedBefore, repo.state.entries.filter { it.isProtected })
        assertNull(repo.state.entries.firstOrNull { it.text == oldestOrdinary.text })
        // And after a restart.
        assertEquals(repo.state.entries, store.open().state.entries)
    }

    @Test fun lowerLimitsNeverDeleteProtectedEntries() {
        val store = Store()
        val repo = store.seed(history(200, 30, 70, store.wall)).open()
        val kept = repo.state.entries.filter { it.isProtected }
        // The count limit: protected entries don't count towards it and stay.
        repo.setLimit(MIN_LIMIT)
        assertEquals(MIN_LIMIT, repo.state.entries.count { !it.isProtected })
        assertEquals(kept, repo.state.entries.filter { it.isProtected })
        // The storage limit, even one smaller than the protected entries take.
        val big = "x".repeat(60_000)
        val ids = (0 until 100).map { repo.addNote("$big $it", store.wall + it, folder = "Big", pinned = false) }
        assertEquals(100, ids.size)
        assertEquals(0, repo.retentionDeletes(0, 5))
        repo.setRetention(0, 5)
        assertEquals(100, repo.state.entries.count { it.folder == "Big" })
        assertEquals(kept, repo.state.entries.filter { it.isProtected && it.folder != "Big" })
        // The age limit.
        store.wall += 400 * day
        repo.setRetention(30, 0)
        assertTrue(repo.state.entries.all { it.isProtected })
        assertEquals(kept.size + 100, repo.state.entries.size)
        repo.expire()
        assertEquals(kept.size + 100, repo.state.entries.size)
        assertNull(repo.expiryDelay())
    }

    @Test fun protectedEntriesPastAHardCapRefuseNewCopiesAndKeepEverything() {
        // A small heap: the protected entries alone fill it.
        val store = Store(heapRoom = 40_000)
        val repo = store.open()
        repeat(4) { repo.addNote("n".repeat(5_000) + it, store.wall + it, folder = "Kept", pinned = false) }
        val before = repo.state
        val error = assertThrows(StoreException::class.java) { repo.capture("c".repeat(30_000), store.wall + 10) }
        assertEquals("HISTORY_STORAGE_FULL", error.reason)
        assertEquals(before.entries, repo.state.entries)
        assertEquals("HISTORY_STORAGE_FULL", issueCode(error))
        assertEquals(Situation.HISTORY_FULL, situation(RecorderState.ATTENTION, issue = issueKind(issueCode(error))))
        // Once the person makes room by hand, copies are saved again.
        repo.deleteMany(listOf(repo.state.entries.last().id))
        assertEquals(CaptureResult.SAVED, repo.capture("p".repeat(15_000), store.wall + 20))
        assertEquals(4, repo.state.entries.size)
    }

    /** The recorder's status after a refused copy, as ClipboardUserService builds it: never "not working" once room is made. */
    @Test fun aFullHistoryIsAnIssueThatGoesOnceRoomIsMadeAndNeverAStorageFault() {
        val error = StoreException("HISTORY_STORAGE_FULL")
        // Nothing was written, so storage stays verified; any other failure still marks it unverified.
        assertTrue(refusedCopy(error))
        assertFalse(refusedCopy(StoreException("STORAGE_WRITE_FAILED")))
        assertFalse(refusedCopy(IllegalStateException("HISTORY_STORAGE_FULL")))
        fun status(storageVerified: Boolean, issue: String): Situation {
            val active = recorderActive(leaseAlive = true, listening = true, connected = true, paused = false, storageVerified = storageVerified, issue = issue)
            return situation(recorderState(ConnectionStage.CONNECTED, active = active, testPassed = true, hasIssue = issue.isNotEmpty()), issue = issueKind(issue))
        }
        // As the capture failure handler does it.
        var storageVerified = true
        if (!refusedCopy(error)) storageVerified = false
        assertEquals(Situation.HISTORY_FULL, status(storageVerified, issueCode(error)))
        // A change the person made cleared the issue: the recorder records again.
        assertEquals(Situation.RECORDING, status(storageVerified, ""))
        // What the old code did: storage marked unverified turned into a fault after the issue was cleared.
        assertEquals(Situation.FAILED, status(false, ""))
    }

    @Test fun clearHistoryKeepsPinnedAndFiledEntries() {
        val store = Store()
        val repo = store.open()
        repo.addNote("pinned", 1, pinned = true)
        repo.addNote("filed", 2, folder = "Work", pinned = false)
        repo.capture("plain", 3)
        repo.clear()
        assertEquals(setOf("pinned", "filed"), store.open().state.entries.map { it.text }.toSet())
        repo.clear(keepProtected = false)
        assertTrue(store.open().state.entries.isEmpty())
    }

    @Test fun aRestoreNeverRemovesProtectedEntries() {
        val store = Store()
        val repo = store.seed(history(MIN_LIMIT, 3, 7, store.wall).copy(limit = MIN_LIMIT)).open()
        val kept = repo.state.entries.filter { it.isProtected }
        val items = (0 until 50).map { ImportItem("restored $it", store.wall - 500_000 + it, pinned = false, folder = if (it < 5) "Restored" else null) }
        val result = repo.importEntries(items, raiseLimit = false)
        // A restore renumbers every entry by its place, so they are compared without their ids.
        fun List<Entry>.bare() = map { it.copy(id = 0) }
        assertTrue(repo.state.entries.bare().containsAll(kept.bare()))
        assertEquals(5, repo.state.entries.count { it.folder == "Restored" })
        assertEquals(MIN_LIMIT, repo.state.entries.count { !it.isProtected })
        assertEquals(MIN_LIMIT + 10 + 5, result.total)
        // Raising the limit counts only what is unprotected.
        val raised = Store().seed(history(10, 0, 30, 1_000L * day).copy(limit = MIN_LIMIT)).open()
            .importEntries((0 until 50).map { ImportItem("more $it", it.toLong(), false) }, raiseLimit = true)
        assertEquals(LIMIT_CHOICES.first { it >= 60 }, raised.limit)
        assertTrue(raised.limitRaised)
        assertEquals(90, raised.total)
        // A restore that fits under the limit says nothing of it.
        assertFalse(Store().seed(history(10, 0, 30, 1_000L * day).copy(limit = MIN_LIMIT)).open()
            .importEntries(listOf(ImportItem("one more", 1, false)), raiseLimit = true).limitRaised)
    }

    @Test fun duplicatesKeepTheProtectedEntryAndItsPlace() {
        val store = Store()
        val repo = store.open()
        val filed = repo.addNote("filed text", 1, title = "Title", folder = "Work", pinned = false)
        repeat(3) { repo.capture("copy $it", 10L + it) }
        val before = repo.state.entries
        // The same text copied again: the entry stays where it is, with its folder, title and id.
        assertEquals(CaptureResult.SAVED, repo.capture("filed text", 100))
        val after = repo.state.entries
        assertEquals(before.map { it.id }, after.map { it.id })
        val entry = after.single { it.text == "filed text" }
        assertEquals(filed, entry.id); assertEquals("Work", entry.folder); assertEquals("Title", entry.title); assertEquals(100L, entry.timestamp)
        assertEquals(entry, repo.latestCopy)
        // A sensitive copy of the same text never takes its place or its labels.
        assertEquals(CaptureResult.DUPLICATE, repo.capture("filed text", 200, sensitive = true))
        assertEquals(entry, repo.state.entries.single { it.text == "filed text" })
        // One entry per text, after a newer sensitive copy: the filed note is the one kept.
        val legacy = Snapshot(entries = listOf(Entry(3, 3, "same", sensitive = true), Entry(2, 2, "same", folder = "Work"), Entry(1, 1, "other")), nextId = 4)
        assertEquals(listOf(Entry(2, 2, "same", folder = "Work"), Entry(1, 1, "other")), legacy.uniqueProjection().entries)
        // An edit into the text of a filed entry keeps the folder.
        val plain = repo.state.entries.first { it.text == "copy 0" }.id
        repo.edit(plain, "filed text")
        assertEquals("Work", repo.state.entries.single { it.text == "filed text" }.folder)
    }

    @Test fun takingAwayTheLastProtectionFollowsTheLimitsAndIsCountedFirst() {
        val store = Store()
        val repo = store.open()
        repo.setLimit(MIN_LIMIT)
        val old = repo.addNote("old note", 5, folder = "Work", pinned = true)
        val oldFiled = repo.addNote("old filed", 6, folder = "Work", pinned = false)
        repeat(MIN_LIMIT) { repo.capture("copy $it", 10L + it) }
        val both = listOf(old, oldFiled)
        // Moving between folders, or unpinning what stays in a folder, keeps the protection.
        assertEquals(0, repo.unprotectDeletes(both, unpin = true, unfile = false))
        assertEquals(2, repo.moveToFolder(both, "Home"))
        assertEquals(1, repo.setPinnedMany(both, false))
        assertEquals(MIN_LIMIT + 2, repo.state.entries.size)
        // Out of every folder they are past the newest MIN_LIMIT copies: the count says so, and the change deletes them.
        assertEquals(2, repo.unprotectDeletes(both, unpin = false, unfile = true))
        assertEquals(MIN_LIMIT + 2, repo.state.entries.size)
        assertEquals(2, repo.moveToFolder(both, null))
        assertEquals(MIN_LIMIT, repo.state.entries.size)
        assertTrue(repo.state.entries.none { it.id in both })
        assertEquals(repo.state.entries, store.open().state.entries)
        // A recent entry that loses its pin counts again: the oldest copy goes instead.
        val recent = repo.addNote("recent note", 1_000)
        assertEquals(1, repo.unprotectDeletes(listOf(recent), unpin = true, unfile = false))
        repo.setPinnedMany(listOf(recent), false)
        assertEquals(MIN_LIMIT, repo.state.entries.size)
        assertNotNull(repo.state.entries.firstOrNull { it.id == recent })
        assertNull(repo.state.entries.firstOrNull { it.text == "copy 0" })
        // The age limit too: an old entry taken out of its folder goes at once.
        val aged = Store(100L * day).open()
        val id = aged.addNote("old note", day, folder = "Work", pinned = false)
        aged.setRetention(30, 0)
        assertEquals(listOf(id), aged.state.entries.map { it.id })
        assertEquals(1, aged.unprotectDeletes(listOf(id), unpin = false, unfile = true))
        aged.moveToFolder(listOf(id), null)
        assertTrue(aged.state.entries.isEmpty())
        // Nothing to take away: nothing counted, nothing changed.
        assertEquals(0, aged.unprotectDeletes(listOf(id), unpin = true, unfile = true))
    }

    @Test fun undoAndOfflineReadsTreatFiledEntriesAsProtected() {
        val store = Store()
        val repo = store.open()
        repo.setLimit(MIN_LIMIT)
        repeat(MIN_LIMIT) { repo.capture("copy $it", 10L + it) }
        val filed = repo.addNote("filed", 100, folder = "Work", pinned = false)
        repo.deleteMany(listOf(filed))
        // The history is full of unprotected copies, but a filed entry doesn't count, so it comes back.
        assertEquals(HistoryRepository.UndoResult.RESTORED, repo.undoDelete(repo.undoToken))
        // Reads made without the recorder leave a filed entry past "Delete after" in place, as the recorder does.
        val snapshot = Snapshot(maxAgeDays = 1, entries = listOf(Entry(2, 0, "filed", folder = "Work"), Entry(1, 0, "plain")))
        assertEquals(listOf("filed"), snapshot.withinAge(10 * day).entries.map { it.text })
    }
}

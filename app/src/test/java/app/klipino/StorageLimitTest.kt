package app.klipino

import app.klipino.core.*
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.*
import org.junit.Test

/**
 * The storage limit counts unpinned text only, pinned text is never removed, and a history far larger
 * than one buffer is saved and loaded in pieces, with the same safety against a torn write as before.
 */
class StorageLimitTest {
    private val mib = 1024 * 1024
    private val key = ByteArray(32) { (it * 7).toByte() }
    private val storage = ByteArray(16) { (it + 9).toByte() }
    private val owner = "app.klipino"

    /** A file in memory that also records the largest single read and write, and can fail part way through a write. */
    private class MemoryFile : RandomAccess {
        var bytes = ByteArray(0)
        var size = 0
        var largest = 0
        var written = 0L
        var failAfter = Long.MAX_VALUE
        override fun size() = size.toLong()
        override fun read(offset: Long, destination: ByteArray, start: Int, count: Int): Int {
            if (offset >= size) return -1
            largest = maxOf(largest, count)
            val n = minOf(count, size - offset.toInt()); bytes.copyInto(destination, start, offset.toInt(), offset.toInt() + n); return n
        }
        override fun write(offset: Long, source: ByteArray, start: Int, count: Int): Int {
            if (failAfter < count) { failAfter = Long.MAX_VALUE; throw java.io.IOException("Simulated power loss") }
            failAfter -= count
            largest = maxOf(largest, count); written += count
            val end = offset.toInt() + count
            if (end > bytes.size) bytes = bytes.copyOf(maxOf(end, bytes.size + bytes.size / 4 + (1 shl 16)))
            if (end > size) size = end
            source.copyInto(bytes, offset.toInt(), start, start + count); return count
        }
        override fun sync() {}
        override fun close() {}
        fun content() = bytes.copyOf(size)
        fun replace(content: ByteArray) { bytes = content.copyOf(); size = content.size }
    }
    /** Lets only the streaming calls through: the history must never pass as one array. */
    private class StreamOnly(private val slot: Slot) : Slot {
        override fun read(): ByteArray = error("The whole slot was read into one array")
        override fun writeAndSync(bytes: ByteArray) = error("The whole slot was written from one array")
        override fun open(): InputStream? = slot.open()
        override fun writeAndSync(fill: (OutputStream) -> Unit) = slot.writeAndSync(fill)
    }
    private class MemorySlot : Slot {
        var bytes = byteArrayOf()
        override fun read() = bytes.copyOf()
        override fun writeAndSync(bytes: ByteArray) { this.bytes = bytes.copyOf() }
    }
    /** The two slot files and the journal, opened the way the recorder opens them. */
    private inner class Files(private val streamedBelow: Boolean = false) {
        val a = MemoryFile(); val b = MemoryFile(); val log = MemoryFile()
        /** The repository may only stream. With [streamedBelow] the encryption may only stream too, which holds for the new format. */
        fun slot(file: MemoryFile, index: Int): Slot = FramedSlot(file, EncryptedSlot.MAX_ENCRYPTED_BYTES).let { framed ->
            StreamOnly(EncryptedSlot(if (streamedBelow) StreamOnly(framed) else framed, key, storage, owner, index))
        }
        fun open(heapRoom: Long = Long.MAX_VALUE, journal: Boolean = true) = HistoryRepository(slot(a, 0), slot(b, 1),
            journal = if (journal) HistoryJournal(log, key, storage, owner) else null, heapRoom = heapRoom)
            .also { if (it.state.generation == 0L) it.initialize(true) }
    }
    private fun plain(heapRoom: Long = Long.MAX_VALUE) = HistoryRepository(MemorySlot(), MemorySlot(),
        journal = HistoryJournal(MemoryFile(), key, storage, owner), heapRoom = heapRoom).also { it.initialize(true) }
    /** Distinct texts of [bytes] encoded bytes each, counting the 21 bytes of a record. */
    private fun text(index: Int, bytes: Int) = index.toString().padEnd(bytes - 21, 'x')
    private fun reason(action: () -> Unit): String = try { action(); "" } catch (error: StoreException) { error.reason }
    private fun unpinnedBytes(repo: HistoryRepository) = repo.state.entries.filterNot { it.pinned }.sumOf { it.encodedSize.toLong() }
    private fun pinnedBytes(repo: HistoryRepository) = repo.state.entries.filter { it.pinned }.sumOf { it.encodedSize.toLong() }

    @Test fun theLargestStorageLimitIs128MiBAndSavedValuesStayValid() {
        assertEquals(128 * mib, HISTORY_BYTES_BUDGET); assertEquals(128 * mib, budgetBytes(0))
        assertEquals(0, STORAGE_CHOICES.last()); assertEquals(STORAGE_CHOICES.dropLast(1).sorted(), STORAGE_CHOICES.dropLast(1))
        // Every value an earlier version offered is still offered, and every offered value is one the store accepts.
        assertTrue(STORAGE_CHOICES.containsAll(listOf(5, 10, 20, 0)))
        val repo = plain()
        for (value in STORAGE_CHOICES + listOf(1, 32, 127, 128)) { repo.setRetention(0, value); assertEquals(value, repo.state.storageMb) }
        for (value in listOf(-1, 129, 4096)) assertEquals("INVALID_RETENTION", reason { repo.setRetention(0, value) })
        // A history that was saved with "maximum" keeps that setting and now has the larger room.
        val saved = SnapshotCodec.decode(SnapshotCodec.encode(Snapshot(3, storageMb = 0)))
        assertEquals(0, saved.storageMb); assertEquals(128 * mib, budgetBytes(saved.storageMb))
        assertEquals(64, SnapshotCodec.decode(SnapshotCodec.encode(Snapshot(3, storageMb = 64))).storageMb)
        try { SnapshotCodec.encode(Snapshot(3, storageMb = 129)); fail("Accepted") } catch (_: StoreException) {}
    }

    @Test fun pinnedTextIsNeverTrimmedAndDoesNotCountTowardTheStorageLimit() {
        val repo = plain()
        repo.setLimit(UNLIMITED); repo.setRetention(0, 5)
        // More pinned text than the whole storage limit.
        repeat(130) { repo.addNote(text(it, 60_000), it.toLong(), pinned = true) }
        assertTrue(pinnedBytes(repo) > 7 * mib)
        // Unpinned text still gets its full limit next to it, and trimming takes only unpinned entries, oldest first.
        repeat(120) { assertEquals(CaptureResult.SAVED, repo.capture(text(1000 + it, 60_000), 1000L + it)) }
        assertEquals(130, repo.state.entries.count { it.pinned })
        val unpinned = repo.state.entries.filterNot { it.pinned }
        assertTrue(unpinned.size in 80..119)
        assertTrue(unpinnedBytes(repo) + 1024 <= 5 * mib); assertTrue(unpinnedBytes(repo) + 1024 + 60_000 > 5 * mib)
        assertEquals((0 until unpinned.size).map { text(1119 - it, 60_000) }, unpinned.map { it.text })
        // A lower count limit, an age limit and a clear leave pinned text alone as well.
        repo.setLimit(MIN_LIMIT); repo.setRetention(1, 5); repo.clear()
        assertEquals(130, repo.state.entries.size); assertTrue(repo.state.entries.all { it.pinned })
    }

    @Test fun pinningMovesTextOutOfTheLimitAndUnpinningNeverDeletes() {
        val repo = plain()
        repo.setLimit(UNLIMITED); repo.setRetention(0, 5)
        repeat(87) { repo.capture(text(it, 60_000), it.toLong()) }
        val before = repo.state.entries.size
        assertEquals(87, before)
        // Pinning half of it makes room for as much again.
        assertEquals(40, repo.setPinnedMany(repo.state.entries.take(40).map { it.id }, true))
        repeat(40) { repo.capture(text(500 + it, 60_000), 500L + it) }
        assertEquals(before + 40, repo.state.entries.size)
        // Unpinning puts them back under the limit without deleting them: Pin and Unpin share one button.
        val pinned = repo.state.entries.filter { it.pinned }.map { it.text }
        repo.setPinnedMany(repo.state.entries.filter { it.pinned }.map { it.id }, false)
        assertTrue(repo.state.entries.map { it.text }.containsAll(pinned))
    }

    @Test fun pinnedTextBeyondItsCeilingIsRefusedAndNothingPinnedIsLost() {
        val files = Files(); val repo = files.open()
        repo.setLimit(UNLIMITED)
        // Just under the ceiling, in one restore: about a thousand of the largest entries.
        val size = MAX_TEXT_BYTES
        val count = (PINNED_BYTES_CEILING - 3 * size) / size
        val result = repo.importEntries((0 until count).map { ImportItem(text(it, size), 1_000L + it, true) }, raiseLimit = true)
        assertEquals(count, result.added)
        assertTrue(pinnedBytes(repo) > 32L * mib); assertTrue(pinnedBytes(repo) <= PINNED_BYTES_CEILING)
        repeat(3) { repo.capture(text(5000 + it, size), 9_000L + it) }
        val extra = repo.addNote(text(6000, size), 9_500, pinned = false)
        val small = repo.addNote("a short pinned note", 9_550, title = "small", pinned = true)
        while (pinnedBytes(repo) + size <= PINNED_BYTES_CEILING) repo.addNote(text(7000 + repo.state.entries.size, size), 9_600, pinned = true)
        // Filled to within a few hundred bytes of the ceiling.
        repo.addNote(text(7999, (PINNED_BYTES_CEILING - pinnedBytes(repo)).toInt() - 300), 9_650, pinned = true)
        assertTrue(PINNED_BYTES_CEILING - pinnedBytes(repo) in 1..300)
        val full = repo.state
        // Every way of adding pinned text is refused once it would pass the ceiling, and changes nothing.
        assertEquals("HISTORY_STORAGE_FULL", reason { repo.addNote(text(8000, size), 9_700, pinned = true) })
        assertEquals("HISTORY_STORAGE_FULL", reason { repo.setPinned(extra, true) })
        assertEquals("HISTORY_STORAGE_FULL", reason { repo.setPinnedMany(full.entries.filterNot { it.pinned }.map { it.id }, true) })
        assertEquals("HISTORY_STORAGE_FULL", reason { repo.importEntries(listOf(ImportItem(text(8001, size), 9_800, true)), raiseLimit = true) })
        assertEquals("HISTORY_STORAGE_FULL", reason { repo.edit(small, text(8002, size)) })
        assertEquals("HISTORY_STORAGE_FULL", reason { repo.moveToFolder(full.entries.filter { it.pinned }.map { it.id }, "a folder for all of them") })
        assertEquals(full, repo.state); assertTrue(repo.verifyDurable())
        // Unpinned text is unaffected by a full pinned store, and what is saved loads again complete.
        assertEquals(CaptureResult.SAVED, repo.capture("still recording", 9_900))
        repo.addNote("an unpinned note", 9_901, pinned = false)
        val reopened = files.open()
        assertEquals(repo.state, reopened.state)
        assertEquals(full.entries.count { it.pinned }, reopened.state.entries.count { it.pinned })
        // Room comes back by unpinning or deleting.
        reopened.delete(reopened.state.entries.first { it.pinned && it.encodedSize == size }.id)
        reopened.addNote(text(8003, size), 9_950, pinned = true)
    }

    @Test fun aHistoryThatDoesNotFitMemoryIsTrimmedAndPinnedTextThatDoesNotFitIsRefused() {
        // 40 entries of about 60 KiB of plain text fit in this room; the heap estimate is close to the text itself.
        val one = Entry(1, 1, text(0, 60_000)).heapSize.toLong()
        assertTrue(one in 60_000..60_200)
        val repo = plain(heapRoom = 40 * one)
        repo.setLimit(UNLIMITED)
        repeat(30) { repo.addNote(text(it, 60_000), it.toLong(), pinned = true) }
        repeat(30) { repo.capture(text(100 + it, 60_000), 100L + it) }
        // The oldest unpinned entries went; nothing pinned did.
        assertEquals(30, repo.state.entries.count { it.pinned }); assertEquals(10, repo.state.entries.count { !it.pinned })
        assertEquals(text(129, 60_000), repo.state.entries.first().text)
        repeat(9) { repo.addNote(text(200 + it, 60_000), 200L + it, pinned = true) }
        assertEquals(39, repo.state.entries.count { it.pinned }); assertEquals(1, repo.state.entries.count { !it.pinned })
        // Text that is not plain ASCII takes two bytes a character in memory, and is counted so.
        assertTrue(Entry(1, 1, "é".repeat(30_000)).heapSize > 60_000)
        val before = repo.state
        repo.addNote(text(300, 60_000), 300, pinned = true)
        assertEquals("HISTORY_STORAGE_FULL", reason { repo.addNote(text(301, 60_000), 301, pinned = true) })
        assertEquals(before.entries.count { it.pinned } + 1, repo.state.entries.count { it.pinned })
    }

    @Test fun aHistoryLargerThanAnyBufferIsSavedAndLoadedInPieces() {
        val files = Files(streamedBelow = true); val repo = files.open()
        repo.setLimit(UNLIMITED)
        // 40 MiB of history: more than the old format could hold at all.
        val items = (0 until 640).map { ImportItem(text(it, MAX_TEXT_BYTES), 1_000L + it, it % 4 == 0, if (it % 7 == 0) "title $it" else null, if (it % 5 == 0) "folder" else null) }
        assertEquals(640, repo.importEntries(items, raiseLimit = true).added)
        assertTrue(files.a.size > 40 * mib); assertTrue(files.b.size > 40 * mib)
        // No single read or write of either file is larger than one chunk.
        assertTrue(maxOf(files.a.largest, files.b.largest) <= mib + 16)
        assertTrue(repo.verifyBothDurable()); assertTrue(repo.verifyDurable())
        assertEquals(CaptureResult.SAVED, repo.capture("one more", 5_000)); assertTrue(repo.verifyDurable())
        val reopened = files.open()
        assertEquals(repo.state, reopened.state); assertEquals(641, reopened.state.entries.size)
        assertTrue(maxOf(files.a.largest, files.b.largest) <= mib + 16)
        // No plaintext reaches the file.
        val needle = "folder".toByteArray()
        assertFalse(contains(files.a.content(), needle)); assertFalse(contains(files.a.content(), "title 7".toByteArray()))
    }

    @Test fun streamingAndArrayFormsOfASnapshotAreTheSameBytes() {
        val snapshot = Snapshot(7, UNLIMITED, 50, true, listOf(
            Entry(40, 9, "کوردی 中文 🙂\n\u0000", pinned = true, title = "T", folder = "F"),
            Entry(30, 8, "secret", sensitive = true, expiry = Expiry(3, 99)),
            Entry(20, 7, "x".repeat(MAX_TEXT_BYTES)), Entry(10, 6, "plain")),
            DuplicateMode.CONSECUTIVE_ONLY, true, false, 9, 30, 64, 3, listOf("com.bank"))
        val bytes = SnapshotCodec.encode(snapshot)
        assertEquals(bytes.size.toLong(), SnapshotCodec.size(snapshot))
        val streamed = ByteArrayOutputStream()
        val checksum = SnapshotCodec.write(snapshot, streamed)
        assertArrayEquals(bytes, streamed.toByteArray()); assertArrayEquals(bytes.copyOfRange(bytes.size - 32, bytes.size), checksum)
        assertEquals(snapshot, SnapshotCodec.decode(bytes))
        // Read a few bytes at a time, as a stream may deliver them.
        val trickle = object : InputStream() {
            private val source = ByteArrayInputStream(bytes)
            override fun read() = source.read()
            override fun read(b: ByteArray, off: Int, len: Int) = source.read(b, off, minOf(len, 7))
        }
        val seen = ArrayList<Entry>()
        val decoded = SnapshotCodec.read(trickle, keep = false) { index, entry -> assertEquals(seen.size, index); seen.add(entry) }
        assertEquals(snapshot.entries, seen); assertEquals(4, decoded.count); assertTrue(decoded.snapshot.entries.isEmpty())
        assertEquals(snapshot.copy(entries = emptyList()), decoded.snapshot); assertArrayEquals(checksum, decoded.checksum)
        assertEquals(7L, SnapshotCodec.generation(ByteArrayInputStream(bytes)))
        // Every cut, every changed byte and anything after the end is refused by the stream reader as well.
        for (cut in listOf(0, 3, 16, 55, 56, 200, bytes.size - 33, bytes.size - 1))
            try { SnapshotCodec.read(ByteArrayInputStream(bytes.copyOf(cut))); fail("Accepted a snapshot cut at $cut") } catch (_: StoreException) {}
        for (at in listOf(9, 40, 70, bytes.size / 2, bytes.size - 40, bytes.size - 1)) {
            val changed = bytes.copyOf().also { it[at] = (it[at].toInt() xor 4).toByte() }
            try { SnapshotCodec.read(ByteArrayInputStream(changed)); fail("Accepted a changed byte at $at") } catch (_: StoreException) {}
        }
        try { SnapshotCodec.read(ByteArrayInputStream(bytes + 0)); fail("Accepted trailing data") } catch (_: StoreException) {}
    }

    @Test fun textThatCannotBeStoredIsRefusedBeforeASlotIsTouched() {
        val files = Files(); val repo = files.open(journal = false)
        repo.capture("kept", 1)
        val a = files.a.content(); val b = files.b.content()
        // Half of a surrogate pair in a label cannot be written back as it is.
        assertFalse(Entry(1, 1, "text", title = "bad \uD83D").storable); assertTrue(Entry(1, 1, "ok 🙂", title = "fine 🙂").storable)
        assertEquals("INVALID_TEXT", reason { repo.addNote("note", 2, title = "bad \uD83D title") })
        assertArrayEquals(a, files.a.content()); assertArrayEquals(b, files.b.content())
        assertEquals(listOf("kept"), files.open(journal = false).state.entries.map { it.text })
    }

    // ---- The format before chunks ----

    /** Exactly what version 1 wrote: one AES-256-GCM message around the whole snapshot. */
    private fun versionOne(snapshot: Snapshot, slotId: Int): ByteArray {
        val ownerBytes = owner.toByteArray()
        val associated = ByteBuffer.allocate(8 + 16 + 1 + 4 + ownerBytes.size).putInt(0x434C4531).putInt(1).put(storage).put(slotId.toByte())
            .putInt(ownerBytes.size).put(ownerBytes).array()
        val nonce = ByteArray(12) { (it + slotId + snapshot.generation).toByte() }
        val sealed = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce)); updateAAD(associated); doFinal(SnapshotCodec.encode(snapshot))
        }
        val envelope = ByteBuffer.allocate(20 + sealed.size).putInt(0x434C4531).putInt(1).put(nonce).put(sealed).array()
        return ByteBuffer.allocate(4 + envelope.size).putInt(envelope.size).put(envelope).array()
    }
    private fun version(file: MemoryFile) = ByteBuffer.wrap(file.bytes, 8, 4).int

    @Test fun aHistoryInTheOldFormatLoadsWithItsJournalAndIsRewrittenInTheNewOne() {
        val old = Snapshot(8, 250, 40, false, listOf(Entry(30, 3, "third", pinned = true, title = "T", folder = "F"), Entry(20, 2, "second"), Entry(10, 1, "first")),
            maxAgeDays = 0, storageMb = 20, cleanFlags = 1, excludedApps = listOf("com.bank"))
        val files = Files()
        files.a.replace(versionOne(old.copy(generation = 7, entries = old.entries.drop(1)), 0)); files.b.replace(versionOne(old, 1))
        // Two copies that went to the journal after that snapshot.
        HistoryJournal(files.log, key, storage, owner).apply { reset(8); append(Entry(40, 4, "journaled one")); append(Entry(41, 5, "journaled two")) }
        val slotA = EncryptedSlot(FramedSlot(files.a, EncryptedSlot.MAX_ENCRYPTED_BYTES), key, storage, owner, 0)
        assertEquals(old.copy(generation = 7, entries = old.entries.drop(1)), SnapshotCodec.decode(slotA.read()))
        assertEquals(7L, slotA.open()!!.use(SnapshotCodec::generation))
        val repo = files.open()
        assertEquals(listOf("journaled two", "journaled one", "third", "second", "first"), repo.state.entries.map { it.text })
        assertEquals(old.copy(nextId = 42, entries = repo.state.entries), repo.state)
        assertFalse(repo.recoveredFromDamagedSlot); assertTrue(repo.verifyDurable())
        assertEquals(1, version(files.a)); assertEquals(1, version(files.b))
        // The first save writes the new format, to the slot that held the older copy.
        repo.initialize()
        assertEquals(2, version(files.a)); assertEquals(1, version(files.b)); assertTrue(repo.verifyDurable())
        assertEquals(repo.state, files.open().state)
        // A torn write of that first new snapshot leaves the old-format copy in charge, journal included.
        files.a.bytes[40] = (files.a.bytes[40].toInt() xor 1).toByte()
        files.open().let { recovered ->
            assertTrue(recovered.recoveredFromDamagedSlot)
            assertEquals(listOf("third", "second", "first"), recovered.state.entries.map { it.text })
        }
        // The recorder's own start rewrites both.
        repo.initialize(forceMirror = true)
        assertEquals(2, version(files.a)); assertEquals(2, version(files.b)); assertTrue(repo.verifyBothDurable())
        // An unknown version, or the old one cut short, is damage and not an empty slot.
        for (damage in listOf<(ByteArray) -> ByteArray>({ it.also { bytes -> bytes[11] = 9 } }, { versionOne(old, 1).copyOf(60).also { bytes -> ByteBuffer.wrap(bytes).putInt(56) } })) {
            val broken = Files(); broken.a.replace(damage(files.a.content())); broken.b.replace(damage(files.b.content()))
            assertEquals("BOTH_SNAPSHOTS_UNREADABLE", reason { broken.open() })
        }
    }

    // ---- Torn writes of the new format ----

    private class Damage(val name: String, val apply: (ByteArray) -> ByteArray)
    private fun flip(at: Int) = { bytes: ByteArray -> bytes.copyOf().also { it[at] = (it[at].toInt() xor 0x20).toByte() } }
    /** Frame length (4) | "CLE1" version (8) | salt (16) | nonce prefix (8) | chunks of flag (1), length (4), ciphertext and tag. */
    private fun damages(file: ByteArray): List<Damage> {
        val frame = ByteBuffer.wrap(file).int
        val chunks = ArrayList<IntRange>()
        var at = 36
        while (at < 4 + frame) { val length = ByteBuffer.wrap(file, at + 1, 4).int; chunks.add(at until at + 5 + length); at += 5 + length }
        assertTrue("The history must span several chunks", chunks.size >= 3)
        fun reframed(bytes: ByteArray, length: Int) = bytes.copyOf().also { ByteBuffer.wrap(it).putInt(length) }
        val first = chunks[0]; val second = chunks[1]; val last = chunks.last()
        return listOf(
            Damage("frame length zero, as while a write is under way") { reframed(it, 0) },
            Damage("frame length one byte short") { reframed(it, frame - 1) },
            Damage("frame length past the file") { reframed(it, frame + 1) },
            Damage("magic", flip(4)), Damage("version", flip(11)), Damage("salt", flip(12)), Damage("salt end", flip(27)), Damage("nonce prefix", flip(30)),
            Damage("first chunk flag", flip(first.first)), Damage("first chunk length", flip(first.first + 4)),
            Damage("first chunk text", flip(first.first + 5)), Damage("first chunk tag", flip(first.last)),
            Damage("middle chunk text", flip(second.first + 500_000)), Damage("last chunk flag", flip(last.first)),
            Damage("last chunk text", flip(last.first + 6)), Damage("last chunk tag", flip(last.last)),
            Damage("file cut in the header") { it.copyOf(20) },
            Damage("file cut in the first chunk") { it.copyOf(first.first + 1000) },
            Damage("file cut before the last chunk") { it.copyOf(last.first) },
            Damage("file cut in the last tag") { it.copyOf(last.last) },
            Damage("last chunk dropped and the frame shortened to match") { reframed(it, last.first - 4) },
            Damage("first two chunks swapped") { bytes ->
                bytes.copyOf().also { out ->
                    val one = bytes.copyOfRange(first.first, first.last + 1); val two = bytes.copyOfRange(second.first, second.last + 1)
                    two.copyInto(out, first.first); one.copyInto(out, first.first + two.size)
                }
            },
            Damage("second chunk repeated in place of the third") { bytes ->
                bytes.copyOf().also { out -> if (chunks[2].count() == second.count()) bytes.copyInto(out, chunks[2].first, second.first, second.last + 1) else out[chunks[2].first + 9] = 0 }
            },
            Damage("middle of the file zeroed") { bytes -> bytes.copyOf().also { java.util.Arrays.fill(it, second.first + 100, second.first + 5000, 0) } },
            Damage("one byte added after the last chunk, inside the frame") { bytes -> reframed(bytes.copyOf(bytes.size + 1), frame + 1) })
    }

    @Test fun everyTornOrDamagedPieceOfTheNewFormatLetsTheOtherSlotWin() {
        val files = Files(); val repo = files.open()
        repo.setLimit(UNLIMITED)
        repo.importEntries((0 until 60).map { ImportItem(text(it, MAX_TEXT_BYTES), 1_000L + it, it % 3 == 0) }, raiseLimit = true)
        val older = repo.state
        // One more full save: the two slots now hold consecutive generations, as after any change that is not mirrored.
        repo.setCleanup(1)
        val newer = repo.state
        val newest = if (files.a.content().size > 0 && SnapshotCodec.generation(files.slot(files.a, 0).open()!!) == newer.generation) files.a else files.b
        val other = if (newest === files.a) files.b else files.a
        val good = newest.content(); val previous = other.content()
        assertEquals(newer, files.open().state)
        for (damage in damages(good)) {
            newest.replace(damage.apply(good)); other.replace(previous)
            val recovered = files.open(journal = false)
            assertEquals(damage.name, older, recovered.state); assertTrue(damage.name, recovered.recoveredFromDamagedSlot)
            // The same damage to the older copy changes nothing but is still reported.
            newest.replace(good); other.replace(damage.apply(previous))
            val kept = files.open(journal = false)
            assertEquals(damage.name, newer, kept.state); assertTrue(damage.name, kept.recoveredFromDamagedSlot)
            // And with both damaged the store says so instead of starting empty.
            newest.replace(damage.apply(good))
            assertEquals(damage.name, "BOTH_SNAPSHOTS_UNREADABLE", reason { files.open(journal = false) })
        }
        // A valid file from the other slot, or from another store or owner, is not accepted either.
        newest.replace(previous); other.replace(previous)
        val wrongPlace = files.open(journal = false)
        assertEquals(older, wrongPlace.state); assertTrue(wrongPlace.recoveredFromDamagedSlot)
        newest.replace(good); other.replace(previous)
        for (slots in listOf(
            listOf(EncryptedSlot(FramedSlot(files.a, EncryptedSlot.MAX_ENCRYPTED_BYTES), ByteArray(32), storage, owner, 0), EncryptedSlot(FramedSlot(files.b, EncryptedSlot.MAX_ENCRYPTED_BYTES), ByteArray(32), storage, owner, 1)),
            listOf(EncryptedSlot(FramedSlot(files.a, EncryptedSlot.MAX_ENCRYPTED_BYTES), key, ByteArray(16), owner, 0), EncryptedSlot(FramedSlot(files.b, EncryptedSlot.MAX_ENCRYPTED_BYTES), key, ByteArray(16), owner, 1)),
            listOf(EncryptedSlot(FramedSlot(files.a, EncryptedSlot.MAX_ENCRYPTED_BYTES), key, storage, "app.other", 0), EncryptedSlot(FramedSlot(files.b, EncryptedSlot.MAX_ENCRYPTED_BYTES), key, storage, "app.other", 1))))
            assertEquals("BOTH_SNAPSHOTS_UNREADABLE", reason { HistoryRepository(slots[0], slots[1]) })
    }

    @Test fun aWriteThatStopsPartWayKeepsThePreviousStateAndTheNextSaveRepairsIt() {
        val files = Files(); val repo = files.open()
        repo.setLimit(UNLIMITED)
        repo.importEntries((0 until 60).map { ImportItem(text(it, MAX_TEXT_BYTES), 1_000L + it, false) }, raiseLimit = true)
        // Power is lost at several points of the next full save: in its first bytes, in the middle and just before its end.
        for (written in listOf(30L, 100_000L, 2L * mib, 3_900_000L)) {
            val committed = repo.state
            // Only one slot is written by this change; whichever it is stops after that many bytes.
            files.a.failAfter = written; files.b.failAfter = written
            try { repo.setCleanup(1 - repo.state.cleanFlags); fail("The interrupted save was acknowledged") } catch (_: java.io.IOException) {}
            files.a.failAfter = Long.MAX_VALUE; files.b.failAfter = Long.MAX_VALUE
            assertEquals(committed, repo.state)
            val restarted = files.open(journal = false)
            assertEquals("after $written bytes", committed, restarted.state); assertTrue(restarted.recoveredFromDamagedSlot)
            // The next save goes to the damaged slot and makes both readable again.
            repo.initialize(forceMirror = true); assertTrue(repo.verifyBothDurable())
            assertFalse(files.open(journal = false).recoveredFromDamagedSlot)
            assertEquals(committed.entries, repo.state.entries)
        }
    }

    @Test fun aNewNonceAndKeyForEveryWriteAndAShorterSnapshotLeavesNoOldBytes() {
        val files = Files(); val repo = files.open(journal = false)
        repo.setLimit(UNLIMITED)
        repo.importEntries((0 until 40).map { ImportItem(text(it, MAX_TEXT_BYTES), 1_000L + it, false) }, raiseLimit = true)
        val first = files.a.content(); val second = files.b.content()
        // The two slots hold the same snapshot under different salts: no chunk of one equals a chunk of the other.
        assertFalse(first.copyOfRange(12, 36).contentEquals(second.copyOfRange(12, 36)))
        assertFalse(first.copyOfRange(41, 141).contentEquals(second.copyOfRange(41, 141)))
        repo.initialize(forceMirror = true)
        assertFalse(first.copyOfRange(12, 36).contentEquals(files.a.content().copyOfRange(12, 36)))
        assertFalse(first.copyOfRange(41, 141).contentEquals(files.a.content().copyOfRange(41, 141)))
        // The file cannot be made shorter, so what a smaller snapshot no longer covers is overwritten with zeros.
        val size = files.a.size
        repo.clear(); repo.dismissUndo(repo.undoToken)
        assertEquals(size, files.a.size); assertEquals(size, files.b.size)
        for (file in listOf(files.a, files.b)) {
            val frame = ByteBuffer.wrap(file.bytes).int
            assertTrue(frame < 200); assertTrue((4 + frame until file.size).all { file.bytes[it] == 0.toByte() })
        }
        assertTrue(files.open(journal = false).state.entries.isEmpty())
    }

    @Test fun aSmallSaveAfterALargeHistoryWritesItsOwnSizeAndStillLeavesNoOldBytes() {
        val file = MemoryFile(); val slot = FramedSlot(file, EncryptedSlot.MAX_ENCRYPTED_BYTES)
        slot.writeAndSync(ByteArray(8 * mib) { 7 })
        val size = file.size
        slot.writeAndSync(ByteArray(1000) { 8 })
        // The file keeps its size and what the smaller snapshot no longer covers is zeros.
        assertEquals(size, file.size); assertTrue((1004 until size).all { file.bytes[it] == 0.toByte() })
        assertArrayEquals(ByteArray(1000) { 8 }, slot.read())
        // Past its end the slot already holds only zeros, so the next small save does not write the whole file again.
        file.written = 0
        slot.writeAndSync(ByteArray(900) { 9 })
        assertTrue(file.written < 4096); assertTrue((904 until size).all { file.bytes[it] == 0.toByte() })
        assertArrayEquals(ByteArray(900) { 9 }, slot.read())
        // A slot whose length cannot be trusted, as after a write that stopped part way, is cleared to its end.
        file.replace(ByteArray(size) { 5 }.also { it.fill(0, 0, 4) })
        slot.writeAndSync(ByteArray(10) { 1 })
        assertTrue((14 until size).all { file.bytes[it] == 0.toByte() })
        assertArrayEquals(ByteArray(10) { 1 }, slot.read())
    }

    @Test fun theJournalIsCheckedAgainstTheSnapshotItExtends() {
        val files = Files(); val repo = files.open()
        repo.capture("first", 1); repo.capture("second", 2)
        assertTrue(repo.verifyDurable())
        // A record that is not the one that was appended is noticed.
        val log = files.log.content()
        files.log.bytes[HistoryJournal.HEADER + 30] = (files.log.bytes[HistoryJournal.HEADER + 30].toInt() xor 1).toByte()
        assertFalse(repo.verifyDurable())
        files.log.replace(log); assertTrue(repo.verifyDurable())
        // So is a snapshot that is not the one the journal was started on, even a valid one of the same generation.
        val other = Files()
        val twin = Snapshot(repo.state.generation, nextId = 2, entries = listOf(Entry(1, 1, "something else")))
        for ((index, file) in listOf(other.a, other.b).withIndex()) other.slot(file, index).writeAndSync { out: OutputStream -> SnapshotCodec.write(twin, out) }
        assertEquals(twin, other.open(journal = false).state)
        val a = files.a.content(); val b = files.b.content()
        files.a.replace(other.a.content()); files.b.replace(other.b.content())
        assertFalse(repo.verifyDurable())
        files.a.replace(a); files.b.replace(b); assertTrue(repo.verifyDurable())
        assertEquals(listOf("second", "first"), files.open().state.entries.map { it.text })
    }

    @Test fun aLargeJsonExportIsReadAsAStreamAndOtherLargeFilesAreStillRefused() {
        // 12 MiB of our own JSON: more than is read whole, so it takes the streaming path.
        val entries = (0 until 200).map { ExportEntry(text(it, MAX_TEXT_BYTES), 1_000L + it, it % 2 == 0, if (it == 3) "T" else null, if (it == 4) "F" else null) }
        val json = ByteArrayOutputStream().also { HistoryExport.write(HistoryExport.Format.JSON, entries, it, 5_000) }.toByteArray()
        assertTrue(json.size > 12 * mib)
        assertEquals(entries, HistoryExport.readAny(ByteArrayInputStream(json)))
        // The stream path keeps the reader's bounds.
        try { HistoryExport.readAny(ByteArrayInputStream(json), maxEntries = 199); fail("Accepted") } catch (error: BackupException) { assertEquals("TOO_LARGE", error.reason) }
        try { HistoryExport.readAny(ByteArrayInputStream(json.copyOf(json.size - 9))); fail("Accepted") } catch (error: BackupException) { assertEquals("NOT_AN_EXPORT", error.reason) }
        // A backup may be as large as the JSON of the largest history, and what it holds is bounded like a history.
        assertTrue(BackupCodec.MAX_PLAINTEXT_BYTES.toLong() >= 2L * MAX_SNAPSHOT_BYTES)
        assertTrue(EncryptedSlot.MAX_ENCRYPTED_BYTES > MAX_SNAPSHOT_BYTES); assertTrue(EncryptedSlot.MAX_ENCRYPTED_BYTES < MAX_SNAPSHOT_BYTES + 64 * 1024)
        assertEquals(HISTORY_BYTES_BUDGET + PINNED_BYTES_CEILING + mib, MAX_SNAPSHOT_BYTES)
    }

    @Test fun textThatIsNotStrictUtf8IsRefusedWhetherOrNotItIsKept() {
        fun snapshot(text: ByteArray): ByteArray {
            val good = SnapshotCodec.encode(Snapshot(2, nextId = 9, entries = listOf(Entry(8, 1, "x".repeat(text.size)), Entry(7, 1, "plain ASCII text"))))
            // The first entry's text starts after the 56-byte header and its own id, time, flags and length.
            text.copyInto(good, 56 + 21)
            java.security.MessageDigest.getInstance("SHA-256").run { update(good, 0, good.size - 32); digest() }.copyInto(good, good.size - 32)
            return good
        }
        fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }
        val wellFormed = listOf("abc".toByteArray(), "a\u0000b".toByteArray(), "é¿".toByteArray(), "کوردی".toByteArray(), "中文 \uFFFD".toByteArray(), "🙂".toByteArray(), "\uFFFDx".toByteArray())
        for (text in wellFormed) for (keep in listOf(true, false)) {
            val decoded = SnapshotCodec.read(ByteArrayInputStream(snapshot(text)), keep)
            assertEquals(2, decoded.count); if (keep) assertEquals(String(text), decoded.snapshot.entries[0].text)
        }
        val malformed = listOf(bytes(0x61, 0xFF, 0x62), bytes(0x80, 0x61), bytes(0xC3), bytes(0x61, 0xC3, 0x28), bytes(0xC0, 0x80), bytes(0xC1, 0xBF), bytes(0xE0, 0x80, 0xAF),
            bytes(0xED, 0xA0, 0x80), bytes(0xED, 0xB0, 0x80), bytes(0xED, 0xA0, 0xBD, 0xED, 0xB9, 0x82), bytes(0xF0, 0x80, 0x80, 0x80), bytes(0xF4, 0x90, 0x80, 0x80),
            bytes(0xF8, 0x88, 0x80, 0x80, 0x80), bytes(0xE4, 0xB8), bytes(0x61, 0x62, 0xF0, 0x9F, 0x99))
        for (text in malformed) for (keep in listOf(true, false)) {
            try { SnapshotCodec.read(ByteArrayInputStream(snapshot(text)), keep); fail("Accepted " + text.joinToString(" ") { "%02x".format(it) }) }
            catch (error: StoreException) { assertEquals("MALFORMED_SNAPSHOT", error.reason) }
        }
        // A slot that is only checked gets the other checks too: here an id that is out of order.
        val order = SnapshotCodec.encode(Snapshot(2, nextId = 9, entries = listOf(Entry(8, 1, "first"), Entry(7, 1, "second"))))
        order[56 + 7] = 6
        java.security.MessageDigest.getInstance("SHA-256").run { update(order, 0, order.size - 32); digest() }.copyInto(order, order.size - 32)
        for (keep in listOf(true, false)) assertEquals("INVALID_ENTRY", reason { SnapshotCodec.read(ByteArrayInputStream(order), keep) })
    }

    @Test fun theFastSearchFindsExactlyWhatTheSimpleOneFinds() {
        val random = java.util.Random(11)
        // Letters with more than two forms, letters whose other form is far away, and characters outside the first plane.
        val alphabet = "abkKsSiIeE zZ09-_.ıİſKKσςΣµΜßẞǅǆǄяЯéÉÿŸ\uD801\uDC00\uD801\uDC28🙂\uD83D中ك"
        fun word(max: Int, from: String = alphabet) = String(CharArray(random.nextInt(max)) { from[random.nextInt(from.length)] })
        var found = 0
        repeat(40_000) {
            val text = word(40); val query = if (random.nextInt(4) == 0 && text.length > 2) text.substring(random.nextInt(text.length - 1)).let { it.take(1 + random.nextInt(it.length)) }.let { if (random.nextBoolean()) it.uppercase() else it.lowercase() } else word(4)
            val expected = text.contains(query, ignoreCase = true)
            assertEquals("'$query' in '$text'", expected, TextQuery(query).inside(text)); if (expected) found++
        }
        assertTrue(found in 4_000..36_000)
        // Through the repository, with enough entries for the search to be shared between cores: same entries, same order.
        val repo = plain(); repo.setLimit(UNLIMITED)
        // Half a surrogate pair cannot be saved, so the saved texts are drawn from the whole characters only.
        val whole = alphabet.filterNot { it.isSurrogate() }
        repo.importEntries((0 until 6_000).map { ImportItem("entry $it " + word(30, whole), 1_000L + it, it % 9 == 0, if (it % 50 == 0) "Title KELVIN" else null) }, raiseLimit = true)
        assertEquals(6_000, repo.state.entries.size)
        for (query in listOf("k", "ENTRY 59", "kelvin", "ſ", "σ", "zz", "no such text anywhere", "ك")) {
            val simple = repo.state.entries.filter { it.text.contains(query, ignoreCase = true) || it.title?.contains(query, ignoreCase = true) == true }
            assertEquals(query, simple, repo.search(query))
            assertEquals(query, simple.filter { it.pinned }, repo.search(query, pinnedOnly = true))
        }
        assertEquals(120, repo.search("kelvin").count { it.title != null })
    }

    @Test fun aConnectionTestWhoseCopyArrivedIsNotCalledLostWhileItsStorageCheckRuns() {
        val nonce = "Klipino self-test 123456789012"
        val late = ProbeTracker(); late.arm(nonce, 0)
        assertEquals("WAITING", late.status(9_999)); assertEquals("NO_CALLBACK_RECEIVED", late.status(10_000))
        // The copy arrives in time; checking a large history then takes longer than the wait for the copy.
        val slow = ProbeTracker(); slow.arm(nonce, 0)
        assertEquals(ProbeTracker.Match.CURRENT, slow.match(nonce, 9_000))
        assertEquals("WAITING", slow.status(25_000)); slow.complete(true); assertEquals("PASS", slow.status(26_000))
        // A new test starts its own wait.
        slow.arm(nonce, 30_000); assertEquals("NO_CALLBACK_RECEIVED", slow.status(40_000))
        assertEquals(ProbeTracker.Match.IGNORE, slow.match(nonce, 41_000))
    }

    private fun contains(haystack: ByteArray, needle: ByteArray): Boolean {
        var i = 0
        outer@ while (i <= haystack.size - needle.size) {
            for (j in needle.indices) if (haystack[i + j] != needle[j]) { i++; continue@outer }
            return true
        }
        return false
    }
}

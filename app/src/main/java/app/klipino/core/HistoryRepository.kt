package app.klipino.core

import java.io.IOException
import java.security.SecureRandom

/**
 * One restored or imported text. Imported entries are not sensitive, unless history keeps the same text as sensitive and the item
 * is not pinned or labelled, or a backup restores them as [sensitive]. Such an entry keeps its [deadline], the wall time its
 * auto-delete falls on (0 for none), and never gets a later one.
 */
data class ImportItem(val text: String, val timestamp: Long, val pinned: Boolean, val title: String? = null, val folder: String? = null,
                      val sensitive: Boolean = false, val deadline: Long = 0)
/**
 * [added] counts restored entries that are kept; [skipped] counts the ones the age or size limits turned away;
 * [removed] counts entries already saved that the limits removed to make room for the restored ones;
 * [expired] counts sensitive entries whose deadline had passed, and [refused] the sensitive ones turned away while sensitive text is skipped.
 * [limitRaised] says the history limit was raised to [limit] so that nothing restored was left out.
 */
data class ImportResult(val added: Int, val merged: Int, val limit: Int, val total: Int, val skipped: Int = 0, val removed: Int = 0,
                        val expired: Int = 0, val refused: Int = 0, val limitRaised: Boolean = false, val keptRepeats: Boolean = false)
/** What [HistoryRepository.restoreSettings] left as it was: protections, by [HistorySettings.KEPT_SKIP] and the like, and limits that would have deleted something. */
data class RestoredSettings(val kept: List<String>, val keptLimit: Boolean, val keptAge: Boolean, val keptStorage: Boolean,
                            val keptSkipOff: Boolean = false, val keptAutoDeleteOff: Boolean = false)

/**
 * Single-writer repository. Mutations run only on the daemon's serial worker. Reads of [state],
 * [revision], [entry], [search] and [locate] are safe from any thread: [state] is an immutable
 * snapshot published through a volatile field after it is durable.
 */
class HistoryRepository(private val a: Slot, private val b: Slot,
    private val clock: HistoryClock = HistoryClock { HistoryTime(-1,0) },
    private val journal: HistoryJournal? = null,
    private val monotonicMillis: () -> Long = { System.nanoTime() / 1_000_000 },
    private val wallMillis: () -> Long = System::currentTimeMillis,
    /** Estimated heap the entries may take, see [memoryRoom]. */
    private val heapRoom: Long = memoryRoom(),
    private val sensitivityChanged: ((List<Entry>) -> Unit)? = null) {
    private data class PendingDelete(val entries: List<Entry>, val token: Long, val createdAt: Long)
    enum class UndoResult { RESTORED, ALREADY_PRESENT }
    @Volatile private var pendingDelete: PendingDelete? = null
    private fun livePending(): PendingDelete? = pendingDelete?.let { pending ->
        if (monotonicMillis() - pending.createdAt > UNDO_WINDOW_MS) null else {
            val now = clock.now()
            val kept = pending.entries.filterNot { it.expired(now) }
            if (kept.isEmpty()) null else if (kept.size == pending.entries.size) pending else pending.copy(entries = kept)
        }
    }
    val undoToken: Long get() = livePending()?.token ?: 0
    val undoEntryId: Long get() = livePending()?.entries?.firstOrNull()?.id ?: -1
    val undoCount: Int get() = livePending()?.entries?.size ?: 0
    /** How long the pending Undo can still be used, in milliseconds; 0 when there is none. */
    val undoLeftMs: Long get() = livePending()?.let { (UNDO_WINDOW_MS - (monotonicMillis() - it.createdAt)).coerceIn(0, UNDO_WINDOW_MS) } ?: 0
    private var cleanupPending=false
    private val slots = arrayOf(a, b)
    private var active = -1
    /** Journal records written since the last full snapshot; -1 means the journal must be reset first. */
    private var appended = -1
    /** The journal records behind [appended], and the checksum of the snapshot they extend: together they are what a fresh start loads. */
    private var journaled: List<Entry> = emptyList()
    private var baseChecksum = byteArrayOf()
    var recoveredFromDamagedSlot = false; private set
    @Volatile var state: Snapshot; private set
    /** Changes with every durable mutation, including journaled ones, and keeps increasing across restarts. */
    @Volatile var revision = 0L; private set
    val available: Snapshot get() = state.available(clock.now())
    /** A protected entry that took the last copy where it stands; null when the last copy went to the top. Memory only. */
    @Volatile private var latestInPlace: Entry? = null
    /**
     * The entry the last copy went to: the first one, unless a protected entry took it in its own place and is still
     * exactly as that copy left it. After a restart the first entry counts, as it always did.
     */
    val latestCopy: Entry? get() = state.entries.let { entries ->
        latestInPlace?.let { latest -> indexOf(entries, latest.id).takeIf { it >= 0 && entries[it] == latest }?.let { entries[it] } } ?: entries.firstOrNull()
    }
    val sensitiveEntries: List<Entry> get() = state.entries.filter { it.sensitive } +
        (pendingDelete?.entries?.filter { it.sensitive } ?: emptyList())

    init { state = loadState(); revision = (state.generation shl 20) + maxOf(appended, 0) }

    /** The generation a slot claims in its first piece: 0 when it is empty, -1 when it cannot be read. */
    private fun claimed(slot: Slot): Long = try { slot.open()?.use(SnapshotCodec::generation) ?: 0 } catch (_: StoreException) { -1 }
    /** Slots that claim a snapshot, the newer claim first and the first slot before the second when both claim the same. */
    private fun candidates(claims: List<Long>) = slots.indices.filter { claims[it] > 0 }.sortedByDescending { claims[it] }

    /**
     * Loads the newer of the two snapshots that is valid as a whole. Only one history is ever held:
     * the slot with the newer claim is read in full, and the other one is checked without being kept.
     */
    private fun newestSnapshot(): Snapshot {
        // An unreadable slot is not silently treated as empty: preserve evidence and stop.
        val claims = slots.map(::claimed)
        var damaged = claims.any { it < 0 }
        var newest: SnapshotCodec.Decoded? = null
        var index = -1
        for (candidate in candidates(claims)) try {
            val decoded = slots[candidate].open()?.use { SnapshotCodec.read(it, keep = newest == null) } ?: throw StoreException("SNAPSHOT_MISSING")
            if (newest == null) { newest = decoded; index = candidate }
        } catch (_: StoreException) { damaged = true }
        val found = newest
        if (found == null) {
            if (claims.any { it != 0L }) throw StoreException("BOTH_SNAPSHOTS_UNREADABLE")
            active = -1
            return Snapshot()
        }
        active = index; recoveredFromDamagedSlot = damaged; baseChecksum = found.checksum
        return found.snapshot
    }

    private fun loadState(): Snapshot {
        val snapshot = newestSnapshot()
        if (journal == null || snapshot.generation < 1) return snapshot
        // A read that fails is not an empty journal: the first save after it would reset the journal and lose every
        // copy in it. Try again a few times, then refuse to start, so nothing is written over history that was not read.
        var loaded: List<Entry>? = null
        for (attempt in 1..JOURNAL_READ_ATTEMPTS) try { loaded = journal.load(snapshot.generation); break } catch (_: IOException) { }
        val records = loaded ?: throw StoreException("JOURNAL_UNREADABLE")
        val replayed = replay(snapshot, records)
        appended = if (replayed.second == records.size && journal.base == snapshot.generation) records.size else -1
        journaled = if (appended > 0) records else emptyList()
        return replayed.first
    }

    /** Applies journal records in order, stopping at the first one that does not fit. */
    private fun replay(snapshot: Snapshot, records: List<Entry>): Pair<Snapshot, Int> {
        var replayed = snapshot
        for ((index, record) in records.withIndex()) {
            if (record.id != replayed.nextId || replayed.nextId == Long.MAX_VALUE) return replayed to index
            replayed = try { applyAdd(replayed, record).snapshot } catch (_: StoreException) { return replayed to index }
        }
        return replayed to records.size
    }

    /** Forces an actual descriptor write and fsync before startup may report ready. */
    fun initialize(forceMirror: Boolean = false) {
        val migrated = retained(state.available(clock.now()).uniqueProjection())
        commit(migrated, mirror = forceMirror || migrated.entries != state.entries)
    }

    /** [stored] is the entry as it was saved; it has [entry]'s id unless a protected entry took the copy in its own place. */
    private class Added(val snapshot: Snapshot, val replaced: List<Entry>, val evicted: List<Entry>, val stored: Entry)

    /**
     * Deterministic insertion shared by capture, notes and journal replay. A new copy goes to the top, replacing an entry
     * with the same text, except when that entry is protected (pinned or in a folder): then it stays where the owner put it,
     * with its pin, title and folder, the new copy's time and its own id, so ids still fall along the list. The copy's id is
     * used up either way, so a journal record is replayed the same way it was saved. Sensitive text never replaces a
     * protected entry ([capture]).
     */
    private fun applyAdd(base: Snapshot, entry: Entry): Added {
        val replaced = if (base.duplicateMode == DuplicateMode.UNIQUE_TEXT) base.entries.filter { it.text == entry.text } else emptyList()
        val kept = if (replaced.isEmpty()) base.entries else base.entries.filterNot { it.text == entry.text }
        val place = replaced.firstOrNull { it.isProtected && it.sensitive == entry.sensitive }
        val previous = place ?: replaced.firstOrNull { !it.sensitive }
        val added = if (entry.sensitive) entry.copy(id = place?.id ?: entry.id, folder = place?.folder ?: entry.folder)
        else entry.copy(id = place?.id ?: entry.id, pinned = entry.pinned || replaced.any { it.pinned },
            title = entry.title ?: previous?.title, folder = entry.folder ?: previous?.folder)
        val candidate = ArrayList<Entry>(kept.size + 1)
        if (place == null) { candidate.add(added); candidate.addAll(kept) }
        else for (old in base.entries) if (old === place) candidate.add(added) else if (old.text != entry.text) candidate.add(old)
        val trimmed = trim(candidate, base.limit, base.storageMb)
        val evicted = if (trimmed.size == candidate.size) emptyList() else {
            val survivors = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Entry, Boolean>()).apply { addAll(trimmed) }
            kept.filterNot { it in survivors }
        }
        return Added(base.copy(nextId = entry.id + 1, entries = trimmed), replaced, evicted, added)
    }

    /**
     * Keeps every protected entry ([Entry.isProtected]) and the first [limit] unprotected ones, then trims unprotected entries
     * from the end to the storage cap. The list runs newest first until the owner rearranges it ([moveEntry]); after that the
     * limits still follow the list as it stands, so what was moved up stays and what was moved to the end goes first.
     *
     * The storage cap counts unprotected entries only. Protected entries are never removed here, however many there are:
     * a list whose protected entries are past their own ceiling, or do not fit this process's memory, is refused instead.
     */
    private fun trim(entries: List<Entry>, limit: Int, storageMb: Int): List<Entry> {
        val budget = budgetBytes(storageMb)
        var unprotected = 0
        var kept = 0
        var total = 1024L
        var protectedBytes = 0L
        var heap = 0L
        var dropped = false
        val keep = BooleanArray(entries.size)
        for ((index, entry) in entries.withIndex()) {
            val safe = entry.isProtected
            if (safe || unprotected < limit) {
                keep[index] = true; kept++; heap += entry.heapSize
                if (safe) protectedBytes += entry.encodedSize else { unprotected++; total += entry.encodedSize }
            } else dropped = true
        }
        if (protectedBytes > PINNED_BYTES_CEILING) throw StoreException("HISTORY_STORAGE_FULL")
        var index = entries.lastIndex
        // The newest entry always stays: a single copy may be up to 64 KiB.
        while ((total > budget || heap > heapRoom || kept > MAX_ENTRY_COUNT) && index > 0) {
            val entry = entries[index]
            if (keep[index] && !entry.isProtected) { keep[index] = false; kept--; total -= entry.encodedSize; heap -= entry.heapSize; dropped = true }
            index--
        }
        if (heap > heapRoom || kept > MAX_ENTRY_COUNT) throw StoreException("HISTORY_STORAGE_FULL")
        return if (!dropped) entries else entries.filterIndexed { i, _ -> keep[i] }
    }
    /** Refuses a list that [trim] would refuse, for changes that must not trim anything. */
    private fun requireRoom(entries: List<Entry>) {
        var protectedBytes = 0L
        var heap = 0L
        for (entry in entries) { heap += entry.heapSize; if (entry.isProtected) protectedBytes += entry.encodedSize }
        if (protectedBytes > PINNED_BYTES_CEILING || heap > heapRoom || entries.size > MAX_ENTRY_COUNT) throw StoreException("HISTORY_STORAGE_FULL")
    }

    /** Wall time of this boot as first seen: wall clock minus time since boot. Null without a boot identity. */
    private val bootWall: Long? = clock.now().let { if (it.boot < 0) null else wallMillis() - it.elapsed }

    /**
     * Timestamps older than this are past the age limit. Deleting by age cannot be undone, so the
     * limit pauses while the device clock is more than a day ahead of where real elapsed time puts
     * it (a date set forward by hand, for example). It resumes when the clock returns or the
     * recorder restarts.
     */
    private fun ageCutoff(days: Int): Long {
        if (days == 0) return Long.MIN_VALUE
        val wall = wallMillis()
        val reference = bootWall
        if (reference != null) {
            val now = clock.now()
            if (now.boot >= 0 && wall - now.elapsed - reference > CLOCK_JUMP_MS) return Long.MIN_VALUE
        }
        return wall - days * DAY_MS
    }

    /** Snapshot without unprotected entries past the age limit. */
    private fun retained(snapshot: Snapshot): Snapshot {
        if (snapshot.maxAgeDays == 0) return snapshot
        val cutoff = ageCutoff(snapshot.maxAgeDays)
        val kept = snapshot.entries.filterNot { !it.isProtected && it.timestamp < cutoff }
        return if (kept.size == snapshot.entries.size) snapshot else snapshot.copy(entries = kept)
    }
    /** [snapshot] with the age, count and storage limits applied, as a change that takes protection away leaves it. */
    private fun limited(snapshot: Snapshot): Snapshot = retained(snapshot).let { it.copy(entries = trim(it.entries, it.limit, it.storageMb)) }

    private fun validText(text: String): CaptureResult? = when {
        text.isEmpty() -> CaptureResult.EMPTY
        text.length > MAX_TEXT_BYTES || utf8Length(text) > MAX_TEXT_BYTES -> CaptureResult.TOO_LARGE
        String(text.toByteArray(Charsets.UTF_8), Charsets.UTF_8) != text -> CaptureResult.INVALID_TEXT
        else -> null
    }

    fun capture(text: String, time: Long, sensitive: Boolean = false, capturedAt: HistoryTime? = null, inheritedExpiry: Expiry? = null): CaptureResult {
        val observed=capturedAt?:clock.now()
        val inherited=sensitiveMatch(sensitiveEntries,text,observed)
        expire()
        if (state.paused) return CaptureResult.PAUSED
        if (sensitive && !state.captureSensitive) return CaptureResult.SENSITIVE
        validText(text)?.let { return it }
        val now=clock.now()
        val marked=sensitive || inherited!=null || inheritedExpiry!=null
        if(marked && !state.captureSensitive)return CaptureResult.SENSITIVE
        // A pinned or filed note is kept as the user saved it; a private copy of the same text doesn't replace it.
        if(marked && state.entries.any { it.isProtected && it.text==text })return CaptureResult.DUPLICATE
        val fresh=if(marked && state.autoDeleteSensitive) {
            val captured=observed
            if(captured.boot!=now.boot)throw StoreException("BOOT_IDENTITY_UNAVAILABLE")
            if(captured.elapsed<0 || captured.elapsed>now.elapsed)throw StoreException("INVALID_CAPTURE_TIME")
            sensitiveDeadline(captured,state.sensitiveMinutes)
        } else null
        // Queue backlog must not extend retention or save an event already expired.
        // Restored text can have a deadline even without a timer for new copies. If it has
        // already expired and left history, the queued copy's deadline still applies.
        val expiry=if(!state.autoDeleteSensitive && inherited!=null)inherited.expiry
            else listOfNotNull(inherited?.expiry,inheritedExpiry,fresh).minByOrNull { it.elapsed }
        if(expiry?.expired(now)==true)return CaptureResult.SENSITIVE
        fun promote(entry:Entry)=if(entry.text==text)entry.copy(sensitive=true,expiry=expiry,pinned=false,title=null,folder=entry.folder.takeIf { entry.sensitive }) else entry
        val promoted=if(!marked)state.entries else state.entries.map(::promote)
        val promotedUndo=pendingDelete?.let { pending -> if(!marked)pending else pending.copy(entries=pending.entries.map(::promote)) }
        // The same text as the last copy: nothing new is saved. A protected entry may have taken that copy where it stands.
        if(latestCopy?.text==text) {
            if(promoted!=state.entries || promotedUndo!=pendingDelete)commit(state.copy(entries=promoted),mirror=true) { pendingDelete=promotedUndo }
            return CaptureResult.DUPLICATE
        }
        if (state.nextId == Long.MAX_VALUE) throw StoreException("ID_EXHAUSTED")
        val entry = Entry(state.nextId, time.coerceAtLeast(0), text,marked,expiry)
        val added = applyAdd(state.copy(entries = promoted), entry)
        if (!marked && added.evicted.none { it.sensitive } && added.replaced.none { it.sensitive }) save(added.snapshot, entry)
        else commit(added.snapshot, mirror = true) { pendingDelete=promotedUndo }
        latestInPlace = added.stored.takeIf { it.id != entry.id }
        return CaptureResult.SAVED
    }

    /**
     * Saves a manual entry, also while recording is paused. Returns its id.
     * With [keep] it must be a new entry of its own (a copy, or a merge), and the entries in [keep] must stay: when its text is
     * already saved in one-entry-per-text mode, or the limits would remove one of them, nothing is saved.
     */
    fun addNote(text: String, time: Long, title: String? = null, folder: String? = null, pinned: Boolean = true, keep: Collection<Long>? = null): Long {
        expire()
        validText(text)?.let { throw StoreException("NOTE_$it") }
        if (state.nextId == Long.MAX_VALUE) throw StoreException("ID_EXHAUSTED")
        val note = Entry(state.nextId, time.coerceAtLeast(0), text, pinned = pinned,
            title = cleanLabel(title, MAX_TITLE_LENGTH), folder = cleanLabel(folder, MAX_FOLDER_LENGTH))
        // A plain share or note of text that history keeps as sensitive stays sensitive, with that text's deadline.
        // A pinned or labelled note is kept as the user saved it, as it is when the sensitive copy comes second ([capture]).
        val secret = if (note.plain) sensitiveMatch(sensitiveEntries, text, clock.now()) else null
        val entry = if (secret != null) note.copy(sensitive = true, expiry = secret.expiry) else note
        val added = applyAdd(state, entry)
        if (keep != null) {
            if (added.replaced.isNotEmpty()) throw StoreException("NOTE_TEXT_SAVED")
            val kept = keep.toHashSet()
            if (added.evicted.any { it.id in kept }) throw StoreException("NOTE_NO_ROOM")
        }
        if (!entry.sensitive && added.evicted.none { it.sensitive } && added.replaced.none { it.sensitive }) save(added.snapshot, entry)
        else commit(added.snapshot, mirror = true)
        latestInPlace = added.stored.takeIf { it.id != entry.id }
        return added.stored.id
    }

    /** Journals [entry] on top of the current snapshot when possible, otherwise writes a full snapshot. */
    private fun save(next: Snapshot, entry: Entry) {
        val log = journal
        if (log != null && appended >= 0 && !cleanupPending && log.base == state.generation && !log.full) {
            try { log.append(entry) } catch (error: IOException) {
                // The record may be partly written; only a full snapshot (which resets the journal) is safe now.
                appended = -1; throw if (error is StoreException) error else StoreException("JOURNAL_WRITE_FAILED")
            }
            appended++; journaled = journaled + entry
            state = next; revision++
            sensitivityChanged?.invoke(sensitiveEntries)
        } else commit(next)
    }

    fun setLimit(limit: Int) {
        expire()
        if (!validLimit(limit)) throw StoreException("INVALID_HISTORY_LIMIT")
        val trimmed = trim(state.entries, limit, state.storageMb)
        commit(state.copy(limit = limit, entries = trimmed), mirror = trimmed.size != state.entries.size)
    }
    /** Age limit in days (0 = keep) and storage cap in MiB (0 = largest). Protected entries are exempt. */
    fun setRetention(maxAgeDays: Int, storageMb: Int) {
        expire()
        if (maxAgeDays !in 0..3650 || !validStorage(storageMb)) throw StoreException("INVALID_RETENTION")
        val next = retained(state.copy(maxAgeDays = maxAgeDays, storageMb = storageMb))
        val trimmed = next.copy(entries = trim(next.entries, next.limit, storageMb))
        commit(trimmed, mirror = trimmed.entries.size != state.entries.size)
    }
    /** How many entries [setRetention] with these limits would delete now, so the owner can be told before choosing. Changes nothing. */
    fun retentionDeletes(maxAgeDays: Int, storageMb: Int): Int {
        if (maxAgeDays !in 0..3650 || !validStorage(storageMb)) throw StoreException("INVALID_RETENTION")
        val now = state
        val next = retained(now.copy(maxAgeDays = maxAgeDays, storageMb = storageMb))
        return now.entries.size - trim(next.entries, next.limit, storageMb).size
    }
    fun setCleanup(flags: Int) {
        if (flags !in 0..3) throw StoreException("INVALID_CLEANUP")
        expire(); commit(state.copy(cleanFlags = flags))
    }
    fun setExcludedApps(packages: List<String>) {
        val cleaned = packages.map { it.trim() }.filter { it.isNotEmpty() && it.length <= 255 && utf8Length(it) <= 255 }.distinct().sorted()
        if (cleaned.size > MAX_EXCLUDED_APPS) throw StoreException("TOO_MANY_EXCLUDED_APPS")
        expire(); commit(state.copy(excludedApps = cleaned))
    }
    fun setPaused(paused: Boolean) { expire();commit(state.copy(paused = paused), mirror = true) }
    fun setDuplicateMode(mode: DuplicateMode) {
        expire()
        // A retry must clean both slots even when the first durable write already
        // changed the selected mode and only the backup cleanup failed.
        commit(state.copy(duplicateMode = mode).uniqueProjection(), mirror = true)
    }

    private fun updateEntries(ids: Collection<Long>, mirror: Boolean, change: (Entry) -> Entry): Int {
        expire()
        val wanted = ids.toHashSet()
        var changed = 0
        val next = state.entries.map { entry ->
            if (entry.id !in wanted) entry else change(entry).also { if (it != entry) changed++ }
        }
        if (changed > 0) { requireRoom(next); commit(state.copy(entries = next), mirror = mirror) }
        return changed
    }
    /**
     * Pinned entries stay until unpinned or deleted, regardless of limits. Sensitive entries can't be pinned.
     * Pinning past [PINNED_BYTES_CEILING] is refused with HISTORY_STORAGE_FULL and changes nothing.
     */
    fun setPinned(id: Long, pinned: Boolean): Boolean {
        val entry = entry(id) ?: return false
        if (entry.sensitive && pinned) throw StoreException("SENSITIVE_ENTRY_CANNOT_BE_PINNED")
        setPinnedMany(listOf(id), pinned)
        return true
    }
    /**
     * An entry that loses its last protection (unpinned and in no folder) follows the limits again at once: one that is past
     * the age or count limit is deleted. The app asks first, with the number [unprotectDeletes] gives.
     */
    fun setPinnedMany(ids: Collection<Long>, pinned: Boolean): Int =
        if (pinned) updateEntries(ids, mirror = false) { if (it.sensitive) it else it.copy(pinned = true) }
        else unprotect(ids, unpin = true, unfile = false)
    /** Moving between folders keeps an entry protected; taking it out of its folder is [setPinnedMany]'s unpinning for folders. */
    fun moveToFolder(ids: Collection<Long>, folder: String?): Int {
        val label = cleanLabel(folder, MAX_FOLDER_LENGTH)
        return if (label == null) unprotect(ids, unpin = false, unfile = true)
            else updateEntries(ids, mirror = false) { it.copy(folder = label) }
    }
    /** The entries with [ids] without their pin ([unpin]) or folder ([unfile]), and how many of them changed. */
    private fun unprotected(entries: List<Entry>, ids: Collection<Long>, unpin: Boolean, unfile: Boolean): Pair<List<Entry>, Int> {
        val wanted = ids.toHashSet()
        var changed = 0
        val next = entries.map { entry ->
            if (entry.id !in wanted || !(unpin && entry.pinned || unfile && entry.folder != null)) entry
            else { changed++; entry.copy(pinned = entry.pinned && !unpin, folder = if (unfile) null else entry.folder) }
        }
        return next to changed
    }
    private fun unprotect(ids: Collection<Long>, unpin: Boolean, unfile: Boolean): Int {
        expire()
        val s = state
        val (next, changed) = unprotected(s.entries, ids, unpin, unfile)
        if (changed == 0) return 0
        val limited = limited(s.copy(entries = next))
        // What the limits delete is erased from both snapshot copies.
        commit(limited, mirror = limited.entries.size != next.size)
        return changed
    }
    /** How many entries the limits would delete at once if [ids] lost their pin ([unpin]) or folder ([unfile]). Changes nothing. */
    fun unprotectDeletes(ids: Collection<Long>, unpin: Boolean, unfile: Boolean): Int {
        val s = state
        val (next, changed) = unprotected(s.entries, ids, unpin, unfile)
        return if (changed == 0) 0 else next.size - limited(s.copy(entries = next)).entries.size
    }
    /** Moves an entry to the top as if copied now, keeping its pin, title and folder. */
    fun bump(id: Long, time: Long): Boolean {
        expire()
        val entry = entry(id) ?: return false
        if (state.entries.firstOrNull()?.id == id) return true
        if (state.nextId == Long.MAX_VALUE) throw StoreException("ID_EXHAUSTED")
        val moved = entry.copy(id = state.nextId, timestamp = time.coerceAtLeast(0))
        val rest = state.entries.filterNot { it.id == id }
        commit(state.copy(nextId = moved.id + 1, entries = listOf(moved) + rest))
        latestInPlace = null
        return true
    }
    /**
     * Moves a pinned entry one place up or down among the pinned entries (those of [folder], when one is given).
     * The two entries trade places. Each place keeps its id, so ids stay in order; each entry keeps its own time,
     * so a text never shows the time another one was copied at.
     * Returns the id the moved entry has afterwards, or -1 if it is not a pinned entry or is already at that end.
     */
    fun movePinned(id: Long, up: Boolean, folder: String? = null): Long {
        expire()
        val entries = state.entries
        val index = indexOf(entries, id)
        if (index < 0 || !entries[index].pinned) return -1
        var other = index
        do other += if (up) -1 else 1
        while (other in entries.indices && !(entries[other].pinned && inFolder(entries[other], folder)))
        if (other !in entries.indices) return -1
        val moved = entries[index]; val neighbour = entries[other]
        val swapped = entries.toMutableList()
        swapped[index] = neighbour.copy(id = moved.id)
        swapped[other] = moved.copy(id = neighbour.id)
        commit(state.copy(entries = swapped))
        return neighbour.id
    }
    /**
     * Moves an entry to the place of another one; the entries between the two each move one place towards the gap it leaves.
     * With [pinnedOnly] or a [folder] only the entries of that view take part and every other entry stays where it is.
     * A place keeps its id, so ids stay in descending order. Every entry keeps its own time, text, title, folder, pin,
     * sensitivity and expiry, so after a move the list is no longer always in order of time.
     * Returns the id the moved entry has afterwards (the one [target] had), or -1 if either entry is not in that view
     * or both are the same.
     */
    fun moveEntry(id: Long, target: Long, pinnedOnly: Boolean = false, folder: String? = null): Long {
        expire()
        val entries = state.entries
        fun shown(entry: Entry) = (!pinnedOnly || entry.pinned) && inFolder(entry, folder)
        val from = indexOf(entries, id); val to = indexOf(entries, target)
        if (from < 0 || to < 0 || from == to || !shown(entries[from]) || !shown(entries[to])) return -1
        val places = (minOf(from, to)..maxOf(from, to)).filter { shown(entries[it]) }
        val contents = places.mapTo(ArrayList()) { entries[it] }
        if (from < to) contents.add(contents.removeAt(0)) else contents.add(0, contents.removeAt(contents.lastIndex))
        val moved = entries.toMutableList()
        places.forEachIndexed { index, place -> moved[place] = contents[index].copy(id = entries[place].id) }
        commit(state.copy(entries = moved))
        return target
    }
    /** Replaces an entry's text and title in place. The old text is erased from both snapshot copies. */
    fun edit(id: Long, text: String, title: String? = null, updateTitle: Boolean = false): Boolean {
        expire()
        validText(text)?.let { throw StoreException("EDIT_$it") }
        val current = state.entries
        val index = indexOf(current, id)
        if (index < 0) return false
        val entry = current[index]
        if (entry.sensitive) throw StoreException("SENSITIVE_ENTRY_READ_ONLY")
        val newTitle = if (updateTitle) cleanLabel(title, MAX_TITLE_LENGTH) else entry.title
        if (entry.text == text && entry.title == newTitle) return true
        val duplicates = if (state.duplicateMode == DuplicateMode.UNIQUE_TEXT) current.filter { it.id != id && it.text == text } else emptyList()
        val duplicateIds = duplicates.mapTo(HashSet()) { it.id }
        val edited = entry.copy(text = text, title = newTitle, pinned = entry.pinned || duplicates.any { it.pinned && !it.sensitive })
        // Check before inheriting the duplicate's folder. A plain edit must not turn a filed secret into ordinary text.
        val secret = if (edited.plain) sensitiveMatch(sensitiveEntries, text, clock.now()) else null
        val updated = edited.copy(sensitive = secret != null, expiry = secret?.expiry,
            folder = edited.folder ?: duplicates.firstNotNullOfOrNull { it.folder })
        val entries = current.mapNotNull { when { it.id == id -> updated; it.id in duplicateIds -> null; else -> it } }
        val trimmed = trim(entries, state.limit, state.storageMb)
        // Longer text that the storage limit would remove at once is refused: the old text stays, and the editor stays open.
        if (indexOf(trimmed, id) < 0) throw StoreException("EDIT_NO_ROOM")
        commit(state.copy(entries = trimmed), mirror = true)
        return true
    }
    fun delete(id: Long): Boolean = deleteMany(listOf(id)) > 0
    /** Deletes entries; one undo restores all of them. */
    fun deleteMany(ids: Collection<Long>): Int {
        expire()
        val wanted = ids.toHashSet()
        val removed = state.entries.filter { it.id in wanted }
        if (removed.isEmpty()) return 0
        val pending = PendingDelete(removed, newUndoToken(), monotonicMillis())
        commit(state.copy(entries = state.entries.filterNot { it.id in wanted }), mirror = true) {
            pendingDelete = pending
        }
        return removed.size
    }
    fun undoDelete(token: Long): UndoResult {
        expire()
        val pending = requirePendingDelete(token)
        val present = if (state.duplicateMode == DuplicateMode.UNIQUE_TEXT) state.entries.mapTo(HashSet()) { it.text } else emptySet()
        val ids = state.entries.mapTo(HashSet()) { it.id }
        val restore = pending.entries.filter { it.text !in present && it.id !in ids }
        if (restore.isEmpty()) { pendingDelete = null; return UndoResult.ALREADY_PRESENT }
        if (restore.any { !it.isProtected } && state.entries.count { !it.isProtected } + restore.count { !it.isProtected } > state.limit)
            throw StoreException("UNDO_HISTORY_FULL")
        val restored = (state.entries + restore).sortedByDescending { it.id }
        requireRoom(restored)
        commit(state.copy(entries = restored), mirror = true) { pendingDelete = null }
        return UndoResult.RESTORED
    }
    fun dismissUndo(token: Long) { requirePendingDelete(token); pendingDelete = null }
    private fun requirePendingDelete(token: Long): PendingDelete = livePending()?.takeIf { it.token == token }
        ?: throw StoreException("UNDO_NOT_AVAILABLE")
    private fun newUndoToken(): Long {
        var token: Long
        do { token = undoTokens.nextLong() and Long.MAX_VALUE } while (token == 0L || token == undoToken)
        return token
    }
    /** Clears history. Pinned entries and entries in folders are kept unless [keepProtected] is false; they go only one by one. */
    fun clear(keepProtected: Boolean = true) {
        val s = state
        val removed = if (keepProtected) s.entries.filterNot { it.isProtected } else s.entries
        // Like any delete, a clear can be undone for a short while; the files are erased at once.
        val pending = if (removed.isEmpty()) null else PendingDelete(removed, newUndoToken(), monotonicMillis())
        commit(s.copy(entries = if (keepProtected) s.entries.filter { it.isProtected } else emptyList()), mirror = true) { pendingDelete = pending }
    }
    private inline fun <T> repeatedText(entries: List<T>, text: (T) -> String): Boolean {
        val seen = HashSet<String>()
        return entries.any { !seen.add(text(it)) }
    }

    /**
     * Merges restored entries into history. Existing entries keep their order and data;
     * in one-entry-per-text mode an existing text only gains the restored pin, title and folder.
     * The restored entries are taken in order of time, newest first, or with [inOrder] in the order of [items]: a backup
     * lists the history as it stood, pins and rearranged entries included, and a restore into an empty history gives
     * back exactly that list.
     * Either list may be out of order of time (the owner may have rearranged it). The two are merged as lists of times
     * are merged, each kept in its own order: at every step the list whose next part holds the newer entry goes first,
     * the existing one when both are as new; a part counts with the newest time at or below its place.
     * Ids are renumbered by place, top highest, so every id stays unique and later copies stay on top.
     */
    fun importEntries(items: List<ImportItem>, raiseLimit: Boolean, inOrder: Boolean = false): ImportResult {
        expire()
        val now = clock.now()
        val unique = state.duplicateMode == DuplicateMode.UNIQUE_TEXT
        val eligible = ArrayList<Entry>(items.size)
        // Count only copies we can restore. An expired repeat must not affect another text's protection.
        val positions = HashMap<String, Int>()
        val repeated = HashSet<String>()
        var merged = 0
        var refused = 0
        var expired = 0
        val wall = wallMillis()
        for (raw in if (inOrder) items else items.sortedByDescending { it.timestamp }) {
            if (validText(raw.text) != null) continue
            // Sensitive text may be filed, but never pinned or titled.
            val item = if (raw.sensitive) raw.copy(pinned = false, title = null) else raw
            var expiry: Expiry? = null
            if (item.sensitive) {
                if (!state.captureSensitive) { refused++; continue }
                // A deadline is kept as the time left until it, and never later than the longest timer; this phone's own timer may come sooner.
                val left = if (item.deadline > 0) minOf(item.deadline - wall, MAX_SENSITIVE_MS) else Long.MAX_VALUE
                if (left <= 0) { expired++; continue }
                expiry = listOfNotNull(if (left != Long.MAX_VALUE) left else null, if (state.autoDeleteSensitive) state.sensitiveMinutes * 60_000L else null)
                    .minOrNull()?.let { Expiry(now.boot, now.elapsed + it) }
                // Without a boot identity no deadline can be kept: the entry is not restored rather than kept for ever.
                if (expiry != null && (now.boot < 0 || now.elapsed < 0)) { expired++; continue }
            }
            val title = cleanLabel(item.title, MAX_TITLE_LENGTH); val folder = cleanLabel(item.folder, MAX_FOLDER_LENGTH)
            eligible.add(Entry(0, item.timestamp.coerceAtLeast(0), item.text, item.sensitive, expiry, item.pinned, title, folder))
            if (inOrder && positions.put(item.text, eligible.lastIndex) != null) repeated.add(item.text)
        }
        // A backup with one matching note on each side must still match on a second restore,
        // even if the first restore changed duplicate handling. Distinct labels stay separate.
        if (inOrder && !unique) for (entry in state.entries) {
            val index = positions.put(entry.text, -1) ?: continue
            if (index < 0 || entry.title != eligible[index].title || entry.folder != eligible[index].folder ||
                entry.pinned != eligible[index].pinned) repeated.add(entry.text)
        }
        positions.clear()
        fun matchesByText(text: String) = if (inOrder) text !in repeated else unique
        val existing = state.entries.toMutableList()
        val incoming = ArrayList<Entry>()
        // A backup can have two copies at the same millisecond, even with the same labels.
        // Pair each with at most one local entry. Plain exports continue to match by text and time.
        fun Entry.key() = if (inOrder) ImportItem(text, timestamp, pinned, title, folder) else ImportItem(text, timestamp, false)
        val copies = HashMap<ImportItem, ArrayDeque<Int>>()
        existing.forEachIndexed { index, entry ->
            if (matchesByText(entry.text)) positions[entry.text] = index
            else copies.getOrPut(entry.key()) { ArrayDeque(1) }.addLast(index)
        }
        for (item in eligible) {
            val byText = matchesByText(item.text)
            val at = if (byText) positions[item.text] else copies[item.key()]?.let {
                if (inOrder) it.removeFirstOrNull() else it.firstOrNull()
            }
            if (at == null) {
                incoming.add(item)
                if (byText) positions[item.text] = -incoming.size
                else if (!inOrder) copies[item.key()] = ArrayDeque<Int>(1).apply { addLast(-incoming.size) }
                continue
            }
            // A match can gain protection, but can never lose a deadline or make it later.
            val target = if (at >= 0) existing else incoming
            val index = if (at >= 0) at else -at - 1
            val entry = target[index]
            target[index] = when {
                entry.sensitive || (item.sensitive && entry.plain) -> entry.copy(sensitive = true,
                    folder = entry.folder ?: item.folder, expiry = listOfNotNull(entry.expiry, item.expiry).minByOrNull { it.elapsed })
                item.sensitive || !byText -> entry
                else -> entry.copy(pinned = entry.pinned || item.pinned, title = entry.title ?: item.title, folder = entry.folder ?: item.folder)
            }
            merged++
        }
        // Only a plain import inherits a matching local secret. Wait for all its copies to
        // contribute their pins and labels, so an implicit mark never replaces an explicit one.
        val localSecrets = sensitiveEntries
        for ((index, entry) in incoming.withIndex()) {
            if (!entry.plain || entry.sensitive) continue
            val secret = sensitiveMatch(localSecrets, entry.text, now) ?: continue
            incoming[index] = entry.copy(sensitive = true, expiry = secret.expiry)
        }
        // Merge by time without reordering either list. newestFrom[i] is the newest time at or below place i,
        // which is the entry's own time while the list is in order of time.
        val newestFrom = LongArray(existing.size + 1) { Long.MIN_VALUE }
        for (index in existing.indices.reversed()) newestFrom[index] = maxOf(existing[index].timestamp, newestFrom[index + 1])
        val newestIn = LongArray(incoming.size + 1) { Long.MIN_VALUE }
        for (index in incoming.indices.reversed()) newestIn[index] = maxOf(incoming[index].timestamp, newestIn[index + 1])
        val combined = ArrayList<Entry>(existing.size + incoming.size)
        var i = 0; var j = 0
        while (i < existing.size || j < incoming.size) {
            if (j >= incoming.size || (i < existing.size && newestFrom[i] >= newestIn[j])) combined.add(existing[i++])
            else combined.add(incoming[j++])
        }
        if (state.nextId > Long.MAX_VALUE - combined.size - 1) throw StoreException("ID_EXHAUSTED")
        val base = state.nextId
        val fresh = HashSet<Long>(incoming.size * 2)
        val renumbered = combined.mapIndexed { index, entry ->
            val id = base + (combined.size - 1 - index)
            if (entry.id == 0L) fresh.add(id)
            entry.copy(id = id)
        }
        // Entries past the age limit are not kept, so they must not raise the count limit either.
        val aged = retained(state.copy(nextId = base + combined.size, entries = renumbered))
        // Protected entries don't count towards the limit, so only the others can raise it.
        val unprotected = aged.entries.count { !it.isProtected }
        val limit = if (raiseLimit && unprotected > state.limit) LIMIT_CHOICES.first { it >= unprotected } else state.limit
        val raised = limit != state.limit
        val trimmed = trim(aged.entries, limit, aged.storageMb)
        val keptRepeats = unique && repeated.isNotEmpty() && repeatedText(trimmed) { it.text }
        val mode = if (keptRepeats) DuplicateMode.CONSECUTIVE_ONLY else state.duplicateMode
        commit(aged.copy(limit = limit, entries = trimmed, duplicateMode = mode), mirror = true) { pendingDelete = null }
        val kept = trimmed.count { it.id in fresh }
        return ImportResult(kept, merged, limit, trimmed.size, incoming.size - kept, existing.size - (trimmed.size - kept), expired, refused, raised, keptRepeats)
    }
    /**
     * The recorder's settings from a backup, restored without weakening a protection that is on here ([HistorySettings.restoredOver])
     * and without deleting anything: a limit, a shorter "Delete after", a smaller storage limit, Skip sensitive text or Auto-delete
     * sensitive text that would delete entries here, now or later, stays as it is on this phone, and that is reported.
     */
    fun restoreSettings(incoming: HistorySettings): RestoredSettings {
        expire()
        val (wanted, kept) = incoming.restoredOver(HistorySettings.of(state))
        // Skip sensitive text deletes the sensitive text here at once, and Auto-delete gives what has no deadline one.
        val keptSkipOff = state.captureSensitive && !wanted.captureSensitive && state.entries.any { it.sensitive }
        val keptAutoDeleteOff = !state.autoDeleteSensitive && wanted.autoDeleteSensitive && state.entries.any { it.sensitive && it.expiry == null }
        val merged = wanted.copy(captureSensitive = if (keptSkipOff) true else wanted.captureSensitive,
            autoDeleteSensitive = if (keptAutoDeleteOff) false else wanted.autoDeleteSensitive,
            sensitiveMinutes = if (keptAutoDeleteOff) state.sensitiveMinutes else wanted.sensitiveMinutes)
        // Changing to one entry per text would silently combine previously saved notes, losing their labels.
        val keptDuplicates = merged.duplicateMode != state.duplicateMode.value &&
            merged.duplicateMode == DuplicateMode.UNIQUE_TEXT.value && repeatedText(state.entries) { it.text }
        if (!keptDuplicates && merged.duplicateMode != state.duplicateMode.value) setDuplicateMode(DuplicateMode.fromValue(merged.duplicateMode))
        if (merged.cleanFlags != state.cleanFlags) setCleanup(merged.cleanFlags)
        if (merged.excludedApps != state.excludedApps) setExcludedApps(merged.excludedApps)
        if (merged.captureSensitive != state.captureSensitive || merged.autoDeleteSensitive != state.autoDeleteSensitive || merged.sensitiveMinutes != state.sensitiveMinutes)
            setSensitivePolicy(merged.captureSensitive, merged.autoDeleteSensitive, merged.sensitiveMinutes)
        /** True when these limits would delete nothing now. */
        fun harmless(limit: Int, days: Int, storage: Int) = try {
            trim(retained(state.copy(maxAgeDays = days)).entries, limit, storage).size == state.entries.size
        } catch (_: StoreException) { false }
        val keptLimit = merged.limit != state.limit && !harmless(merged.limit, state.maxAgeDays, state.storageMb)
        if (merged.limit != state.limit && !keptLimit) setLimit(merged.limit)
        val keptAge = merged.maxAgeDays != state.maxAgeDays && !harmless(state.limit, merged.maxAgeDays, state.storageMb)
        val keptStorage = merged.storageMb != state.storageMb && !harmless(state.limit, if (keptAge) state.maxAgeDays else merged.maxAgeDays, merged.storageMb)
        val days = if (keptAge) state.maxAgeDays else merged.maxAgeDays
        val storage = if (keptStorage) state.storageMb else merged.storageMb
        if (days != state.maxAgeDays || storage != state.storageMb) setRetention(days, storage)
        return RestoredSettings(if (keptDuplicates) kept + HistorySettings.KEPT_DUPLICATES else kept,
            keptLimit, keptAge, keptStorage, keptSkipOff, keptAutoDeleteOff)
    }
    /** Search matches text and title; [folder] filters by label when non-null. A search that is not empty leaves sensitive entries out when [noSensitive] is set. */
    fun search(query: String, pinnedOnly: Boolean = false, folder: String? = null, noSensitive: Boolean = false): List<Entry> {
        val now = clock.now()
        val entries = state.entries
        if (query.isEmpty() && !pinnedOnly && folder == null && entries.none { it.expiry != null }) return entries
        val wanted = TextQuery(query)
        val matches = { entry: Entry ->
            !entry.expired(now) && (!pinnedOnly || entry.pinned) && inFolder(entry, folder) &&
                (query.isEmpty() || !(noSensitive && entry.sensitive) && (wanted.inside(entry.text) || entry.title?.let(wanted::inside) == true))
        }
        // Reading through a long history for a word is shared between the processor's cores; the order of the list is kept.
        return if (query.isEmpty() || entries.size < 2_000) entries.filter(matches)
            else entries.parallelStream().filter { matches(it) }.collect(java.util.stream.Collectors.toList())
    }
    /** Position of an entry in the full, unfiltered history, or -1. */
    fun locate(id: Long): Int {
        val now = clock.now()
        val entries = state.entries
        val index = indexOf(entries, id)
        if (index < 0) return -1
        var hidden = 0
        for (i in 0 until index) if (entries[i].expired(now)) hidden++
        return index - hidden
    }
    fun entry(id:Long):Entry? = state.entries.let { entries -> indexOf(entries, id).takeIf { it >= 0 }?.let { entries[it] } }
        ?.takeUnless { it.expired(clock.now()) }
    fun expire(retryCleanup: Boolean = false): Boolean {
        val now=clock.now()
        // Also drops an expired sensitive entry from a pending Undo, so no deadline is left behind in the past.
        val live=livePending()
        val undoExpired=pendingDelete!==live
        if(undoExpired)pendingDelete=live
        val cutoff=ageCutoff(state.maxAgeDays)
        val stale={ entry:Entry -> (entry.expiry!=null && entry.expired(now)) || (!entry.isProtected && entry.timestamp<cutoff) }
        // Scan without allocating; this runs before every save.
        if(state.entries.any(stale) || (retryCleanup && cleanupPending)) {
            commit(state.copy(entries=state.entries.filterNot(stale)),mirror=true)
            return true
        }
        return undoExpired
    }
    fun expiryDelay():Long? {
        if(cleanupPending)return 1000
        val now=clock.now()
        val undo=pendingDelete?.let { (UNDO_WINDOW_MS - (monotonicMillis() - it.createdAt)).coerceAtLeast(0) }
        // Wall time can change, so an age deadline is rechecked at least hourly.
        // While the age limit is paused for a clock jump nothing is due, so only the hourly recheck applies.
        // The oldest unprotected entry is found by its time: after a move it need not be the last one.
        var oldest=Long.MAX_VALUE
        if(state.maxAgeDays!=0)for(entry in state.entries)if(!entry.isProtected && entry.timestamp<oldest)oldest=entry.timestamp
        val age=if(oldest==Long.MAX_VALUE)null else {
            if(ageCutoff(state.maxAgeDays)==Long.MIN_VALUE)3_600_000L
            else (oldest + state.maxAgeDays * DAY_MS - wallMillis()).coerceIn(0, 3_600_000)
        }
        return (state.entries.filter { it.sensitive }+(pendingDelete?.entries?:emptyList())).mapNotNull { it.expiry }
            .map { if(it.expired(now))0L else (it.elapsed-now.elapsed).coerceAtLeast(0) }.plus(listOfNotNull(undo,age)).minOrNull()
    }
    fun setSensitivePolicy(capture:Boolean,autoDelete:Boolean,minutes:Int) {
        if(minutes !in 1..1440)throw StoreException("SENSITIVE_TIMER_MUST_BE_1_TO_1440")
        expire()
        val now=clock.now()
        val deadline=if(capture && autoDelete && (state.entries.any { it.sensitive } || pendingDelete?.entries?.any { it.sensitive }==true))
            sensitiveDeadline(now,minutes) else null
        fun update(entry:Entry):Entry? = when {
            !entry.sensitive -> entry
            !capture -> null
            // An explicit switch from on to off cancels timers. Restoring preferences while it
            // was already off must not clear individual deadlines brought over from a backup.
            !autoDelete -> if (state.autoDeleteSensitive) entry.copy(expiry=null) else entry
            else -> entry.copy(expiry=listOfNotNull(entry.expiry,deadline).minByOrNull { it.elapsed })
        }
        val pending=pendingDelete?.let { value -> value.copy(entries=value.entries.mapNotNull(::update)).takeIf { it.entries.isNotEmpty() } }
        commit(state.copy(captureSensitive=capture,autoDeleteSensitive=autoDelete,sensitiveMinutes=minutes,
            entries=state.entries.mapNotNull(::update)),mirror=true) { pendingDelete=pending }
    }

    private fun commit(candidate: Snapshot, mirror: Boolean = false, onDurable: () -> Unit = {}) {
        if (state.generation == Long.MAX_VALUE) throw StoreException("GENERATION_EXHAUSTED")
        val next = candidate.copy(generation = state.generation + 1)
        // Checked before a slot is touched: a snapshot that cannot be written must not cost the older copy.
        SnapshotCodec.size(next)
        val target = if (active == 0) 1 else 0
        var checksum = byteArrayOf()
        slots[target].writeAndSync { out: java.io.OutputStream -> checksum = SnapshotCodec.write(next, out) }
        // Do not expose a change until its first durable snapshot has been acknowledged.
        active = target; state = next; revision = next.generation shl 20
        baseChecksum = checksum; journaled = emptyList()
        // The snapshot now holds every journaled entry. Erase the journal so deleted text does not
        // linger in it; if that fails, later saves keep writing full snapshots until it succeeds.
        appended = -1
        journal?.let { log -> try { log.reset(next.generation); appended = 0 } catch (_: IOException) { } }
        // Undo is RAM-only, but must follow the durable mutation even when its mirror fails.
        onDurable()
        // Clipboard callbacks can arrive while the recovery mirror is blocked.
        // Publish the committed classification before that potentially slow I/O.
        sensitivityChanged?.invoke(sensitiveEntries)
        if (mirror) {
            try { slots[1-target].writeAndSync { out: java.io.OutputStream -> SnapshotCodec.write(next, out) } }
            catch (_: IOException) { cleanupPending=true;throw StoreException("CHANGE_SAVED_BUT_BACKUP_CLEANUP_FAILED") }
            cleanupPending=false
        }
    }
    /**
     * True when [slot] holds exactly the published state. Entries are compared as they are read, so no second
     * history is held. Throws when the slot is not a valid snapshot at all.
     */
    private fun holdsState(slot: Slot): Boolean {
        val expected = state
        val entries = expected.entries
        var same = true
        val decoded = (slot.open() ?: throw StoreException("SNAPSHOT_MISSING")).use { input ->
            SnapshotCodec.read(input, keep = false) { index, entry -> if (same && (index >= entries.size || entries[index] != entry)) same = false }
        }
        return same && decoded.count == entries.size && decoded.snapshot == expected.copy(entries = emptyList())
    }
    /** True when what a fresh start would load (newest snapshot plus journal) equals the published state. */
    fun verifyDurable(): Boolean = try {
        val claims = slots.map(::claimed)
        val log = journal
        var result: Boolean? = null
        // A fresh start takes the first of these that is valid as a whole.
        for (candidate in candidates(claims)) {
            result = try {
                if (log == null || appended <= 0) holdsState(slots[candidate])
                // The state is that snapshot with the journal replayed on it: the snapshot must be the very one
                // the journal was started on, and the journal must hold the records that were appended, in order.
                else (slots[candidate].open() ?: throw StoreException("SNAPSHOT_MISSING")).use { SnapshotCodec.read(it, keep = false) }
                    .let { it.snapshot.generation == state.generation && java.security.MessageDigest.isEqual(it.checksum, baseChecksum) } &&
                    log.peek(state.generation) == journaled
            } catch (_: StoreException) { continue }
            break
        }
        result ?: (claims.all { it == 0L } && state == Snapshot())
    } catch (_: IOException) { false }
    fun verifyBothDurable(): Boolean = slots.all { slot ->
        try { holdsState(slot) } catch (_: IOException) { false }
    } && (journal == null || appended == 0)
    private companion object {
        /** Not pinned and without a title or folder: nothing the user organised. Only such text takes a sensitive copy's protection. */
        val Entry.plain get() = !pinned && title == null && folder == null
        val undoTokens = SecureRandom()
        /** Undo stays available this long after a delete; the app shows its bar for less. */
        const val UNDO_WINDOW_MS = 30_000L
        const val DAY_MS = 86_400_000L
        const val CLOCK_JUMP_MS = DAY_MS
        const val JOURNAL_READ_ATTEMPTS = 3
        /** The longest sensitive-text timer: a restored deadline further away than this cannot be one, and is shortened to it. */
        const val MAX_SENSITIVE_MS = 1440 * 60_000L
        /** Ids are strictly descending, so lookups are a binary search. */
        fun indexOf(entries: List<Entry>, id: Long): Int {
            var low = 0; var high = entries.lastIndex
            while (low <= high) {
                val mid = (low + high) ushr 1
                val value = entries[mid].id
                when {
                    value == id -> return mid
                    value > id -> low = mid + 1
                    else -> high = mid - 1
                }
            }
            return -1
        }
    }
}

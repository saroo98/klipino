package app.klipino.core

/** History limit of a fresh install. A limit saved before keeps its value: it is stored in the snapshot. */
const val DEFAULT_LIMIT = 5_000
/** Text that apps mark as private, like passwords, is saved unless the user chooses to skip it. */
const val DEFAULT_CAPTURE_SENSITIVE = true
/** Sensitive text follows the history's own limits unless the user sets a timer for it. A history saved before keeps its own choice. */
const val DEFAULT_AUTO_DELETE_SENSITIVE = false
const val MIN_LIMIT = 20
/** Largest finite history limit. [UNLIMITED] keeps every entry within [HISTORY_BYTES_BUDGET]. */
const val MAX_LIMIT = 100_000
const val UNLIMITED = Int.MAX_VALUE
/** The choices offered in Settings, smallest first. A previously saved custom value stays valid. */
val LIMIT_CHOICES = listOf(50, 100, 250, 500, 1_000, 5_000, 10_000, UNLIMITED)
const val MAX_TEXT_BYTES = 65_536
/** Images taken from one copy; a copy of more keeps the first ones. */
const val MAX_COPIED_IMAGES = 10
/**
 * Encoded size the unprotected entries may reach. Beyond it the oldest unprotected entries are trimmed,
 * the same way a count limit trims them. Protected entries ([Entry.isProtected]) do not count toward it.
 */
const val HISTORY_BYTES_BUDGET = 128 * 1024 * 1024
/**
 * Encoded size the protected entries may reach. Nothing protected is ever removed to make room, so a change
 * that would take them past this is refused instead. Budget and ceiling together bound the file and,
 * because every entry is held in memory while the recorder runs, the heap a history needs: text takes
 * up to two bytes of heap for each stored byte, so a full history fits a 512 MB heap with room to work.
 */
const val PINNED_BYTES_CEILING = 64 * 1024 * 1024
const val MAX_SNAPSHOT_BYTES = HISTORY_BYTES_BUDGET + PINNED_BYTES_CEILING + 1024 * 1024
/** Heap left free for everything that is not the history itself: a save under way, lists being rebuilt, a page for the app. */
const val HEAP_RESERVE_BYTES = 64L * 1024 * 1024
/**
 * Estimated heap ([Entry.heapSize]) the entries of one history may take in this process. Unprotected entries
 * are trimmed to it like to the storage limit, so a phone with a small heap keeps less instead of failing.
 */
fun memoryRoom(): Long = Runtime.getRuntime().maxMemory().let { maxOf(it - HEAP_RESERVE_BYTES, it / 2) }
/** Entry count a snapshot may declare and a history may hold; real histories stay far below it because of the byte budget. */
const val MAX_ENTRY_COUNT = 2_000_000

fun validLimit(limit: Int) = limit == UNLIMITED || limit in MIN_LIMIT..MAX_LIMIT
/** Age choices in days; 0 keeps entries until the count or storage limit removes them. */
val AGE_CHOICES = listOf(0, 1, 7, 30, 90, 365)
/** Largest storage limit in MiB. */
const val MAX_STORAGE_MB = HISTORY_BYTES_BUDGET / (1024 * 1024)
/** Storage choices in MiB; 0 means the largest, [HISTORY_BYTES_BUDGET]. A previously saved value stays valid. */
val STORAGE_CHOICES = listOf(5, 10, 20, 32, 64, 0)
fun validStorage(storageMb: Int) = storageMb in 0..MAX_STORAGE_MB
const val MAX_TITLE_LENGTH = 200
const val MAX_FOLDER_LENGTH = 60
const val MAX_EXCLUDED_APPS = 200
fun budgetBytes(storageMb: Int): Int = if (storageMb == 0) HISTORY_BYTES_BUDGET else storageMb * 1024 * 1024

/** Single-line, trimmed label, or null when blank. Longer labels are cut, never rejected. */
fun cleanLabel(value: String?, max: Int): String? {
    if (value == null) return null
    val line = value.replace('\n', ' ').replace('\r', ' ').replace('\t', ' ').trim()
    if (line.isEmpty()) return null
    var end = minOf(line.length, max)
    if (end < line.length && end > 0 && line[end - 1].isHighSurrogate()) end--
    return line.substring(0, end).trim().ifEmpty { null }
}

/** [name] with its capitals folded one character at a time, the way the list of folders and [inFolder] compare names: "İş" and "iş" fold alike. */
fun foldCase(name: String) = String(CharArray(name.length) { Character.toLowerCase(Character.toUpperCase(name[it])) })

/** True when [entry] is in [folder], or [folder] is null. Capitals don't tell folders apart, as in the list of folders. */
fun inFolder(entry: Entry, folder: String?) = folder == null || entry.folder.equals(folder, ignoreCase = true)

data class Entry(val id: Long, val timestamp: Long, val text: String,
    val sensitive: Boolean = false, val expiry: Expiry? = null, val pinned: Boolean = false,
    val title: String? = null, val folder: String? = null) {
    /** Encoded record size in a snapshot, computed once per Entry. Not part of equality. */
    val encodedSize: Int
    /** Estimated heap this entry takes while it is loaded: the object, its list place and its strings. Not part of equality. */
    val heapSize: Int
    /** False when the text or a label holds half a surrogate pair. A file cannot keep that, so such an entry is never saved. */
    val storable: Boolean
    init {
        val textBytes = utf8Length(text); val titleBytes = title?.let(::utf8Length); val folderBytes = folder?.let(::utf8Length)
        encodedSize = 21 + textBytes + (if (expiry == null) 0 else 12) + (titleBytes?.let { 2 + it } ?: 0) + (folderBytes?.let { 2 + it } ?: 0)
        heapSize = 64 + heapBytes(text, textBytes) + (title?.let { heapBytes(it, titleBytes!!) } ?: 0) + (folder?.let { heapBytes(it, folderBytes!!) } ?: 0)
        storable = wellFormed(text, textBytes) && (title == null || wellFormed(title, titleBytes!!)) && (folder == null || wellFormed(folder, folderBytes!!))
    }
    /**
     * Pins and folders are exempt from count, age and storage limits, including on restore.
     * Sensitive-text expiry and the choice to skip sensitive text still apply.
     */
    val isProtected: Boolean get() = pinned || folder != null
}
data class Snapshot(
    val generation: Long = 0, val limit: Int = DEFAULT_LIMIT,
    val nextId: Long = 1, val paused: Boolean = false,
    val entries: List<Entry> = emptyList(),
    val duplicateMode: DuplicateMode = DuplicateMode.UNIQUE_TEXT,
    val captureSensitive: Boolean = DEFAULT_CAPTURE_SENSITIVE, val autoDeleteSensitive: Boolean = DEFAULT_AUTO_DELETE_SENSITIVE,
    val sensitiveMinutes: Int = 5,
    /** Unprotected entries older than this many days are deleted; 0 never deletes by age. */
    val maxAgeDays: Int = 0,
    /** Storage cap in MiB, see [STORAGE_CHOICES]. */
    val storageMb: Int = 0,
    /** [TextCleanup] flags applied to new copies. */
    val cleanFlags: Int = 0,
    /** Packages whose copies are not saved. */
    val excludedApps: List<String> = emptyList()
)

enum class DuplicateMode(val value: Int) {
    UNIQUE_TEXT(0), CONSECUTIVE_ONLY(1);
    companion object {
        fun fromValue(value: Int): DuplicateMode = entries.firstOrNull { it.value == value }
            ?: throw StoreException("INVALID_DUPLICATE_MODE")
    }
}

/**
 * One entry per text, for a change of duplicate mode and for legacy data until the single writer migrates it. It stands where
 * its newest copy stands, and the copies that go hand on their pin, title and folder, so nothing the owner kept is lost.
 * As at capture, a private copy never takes the place of a pinned or filed note: the note stays where it is, with its own id and time.
 * A private copy never takes a note's labels.
 */
fun Snapshot.uniqueProjection(): Snapshot {
    if (duplicateMode != DuplicateMode.UNIQUE_TEXT) return this
    val seen = HashSet<String>(entries.size * 4 / 3 + 1)
    if (entries.all { seen.add(it.text) }) return this
    // The entry each text keeps, by the copy whose place it takes.
    val kept = java.util.IdentityHashMap<Entry, Entry>()
    for (copies in entries.groupBy { it.text }.values) {
        val first = copies[0]
        val notes = copies.filterNot { it.sensitive }
        if (copies.size == 1) { kept[first] = first; continue }
        if (first.sensitive && notes.none { it.isProtected }) {
            kept[first] = first.copy(folder = copies.firstNotNullOfOrNull { it.folder },
                expiry = copies.mapNotNull { it.expiry }.minByOrNull { it.elapsed })
            continue
        }
        val place = if (first.sensitive) notes.first { it.isProtected } else first
        kept[place] = place.copy(pinned = notes.any { it.pinned },
            title = place.title ?: notes.firstNotNullOfOrNull { it.title }, folder = place.folder ?: notes.firstNotNullOfOrNull { it.folder })
    }
    return copy(entries = entries.mapNotNull { kept[it] })
}
enum class CaptureResult { SAVED, DUPLICATE, EMPTY, SENSITIVE, TOO_LARGE, PAUSED, INVALID_TEXT, EXCLUDED, UNKNOWN_SOURCE }
/**
 * Whether a copy, text or images, made by [source] is skipped because apps are [excluded]: [CaptureResult.EXCLUDED] for one of
 * them, [CaptureResult.UNKNOWN_SOURCE] when the phone did not say which app copied, as that may be one of them; null to save it.
 */
fun skippedSource(excluded: List<String>, source: String?): CaptureResult? = when {
    excluded.isEmpty() -> null
    source == null -> CaptureResult.UNKNOWN_SOURCE
    source in excluded -> CaptureResult.EXCLUDED
    else -> null
}
class StoreException(val reason: String) : java.io.IOException(reason)
interface Slot : java.io.Closeable {
    fun read(): ByteArray
    fun writeAndSync(bytes: ByteArray)
    /** What [read] returns, as a stream that is checked piece by piece while it is read; null for an empty slot. */
    fun open(): java.io.InputStream? = read().let { if (it.isEmpty()) null else java.io.ByteArrayInputStream(it) }
    /** Durably stores whatever [fill] writes, without holding it whole. */
    fun writeAndSync(fill: (java.io.OutputStream) -> Unit) { writeAndSync(java.io.ByteArrayOutputStream().also(fill).toByteArray()) }
    override fun close() {}
}

/** UTF-8 length without allocating; lone surrogates count as the 3-byte replacement. */
fun utf8Length(text: String): Int {
    var i = 0
    val n = text.length
    // Most text is plain ASCII from start to end: one byte a character, counted in a loop that does nothing else.
    while (i < n && text[i].code < 0x80) i++
    var bytes = i
    while (i < n) {
        val c = text[i]
        when {
            c.code < 0x80 -> bytes += 1
            c.code < 0x800 -> bytes += 2
            c.isHighSurrogate() && i + 1 < n && text[i + 1].isLowSurrogate() -> { bytes += 4; i++ }
            else -> bytes += 3
        }
        i++
    }
    return bytes
}

/**
 * Heap a string of [utf8] encoded bytes takes: Android keeps plain ASCII at one byte a character and
 * everything else at two, plus the string object itself.
 */
internal fun heapBytes(text: String, utf8: Int): Int = 24 + if (utf8 == text.length && text.indexOf('\u0000') < 0) utf8 else 2 * text.length

/** False when [text], of [utf8] encoded bytes, holds a surrogate that is not part of a pair. */
internal fun wellFormed(text: String, utf8: Int): Boolean {
    if (utf8 == text.length) return true
    var i = 0
    val n = text.length
    while (i < n) {
        val c = text[i]
        if (c.isHighSurrogate()) { if (i + 1 < n && text[i + 1].isLowSurrogate()) i++ else return false }
        else if (c.isLowSurrogate()) return false
        i++
    }
    return true
}

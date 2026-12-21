package app.klipino.core

import java.io.BufferedWriter
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.io.Reader
import java.io.SequenceInputStream
import java.io.StringReader
import java.io.Writer
import java.nio.charset.CharacterCodingException
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * One entry of an export or backup. [sensitive] marks text an app marked as private, like a password; such an entry has no pin
 * or title, but can have a folder. [expires] is the wall time its auto-delete deadline falls on, 0 for none.
 */
data class ExportEntry(val text: String, val timestamp: Long, val pinned: Boolean, val title: String? = null, val folder: String? = null,
                       val sensitive: Boolean = false, val expires: Long = 0)

class BackupException(val reason: String) : IOException(reason)

/** Plain exports and imports. The JSON form is also the plaintext of encrypted backups ([BackupCodec]). */
object HistoryExport {
    enum class Format(val extension: String, val mime: String) {
        TEXT("txt", "text/plain"), CSV("csv", "text/csv"), JSON("json", "application/json")
    }

    const val MAX_TITLE_CHARS = 200
    const val MAX_FOLDER_CHARS = 60
    /** Largest file that is read into memory as a whole to find out what it is. Our own JSON export is read as a stream and may be larger. */
    const val MAX_IMPORT_BYTES = 80 shl 20
    /** A file up to this size is always read whole, so every format and every fallback is tried on it as before. */
    private const val STREAM_ABOVE_BYTES = 8 shl 20
    private val OWN_JSON = "{\"format\":\"$FORMAT_ID\"".toByteArray()

    /** A fixed part of the file format, kept from the app's former name so older backups and exports still open. */
    private const val FORMAT_ID = "cliphistory-export"
    /** First words of a text export. */
    private const val TEXT_HEADER = "Klipino export"
    /** A fixed part of the file format, kept from the app's former name so older exports still open. */
    private const val OLD_TEXT_HEADER = "ClipHistory export"
    private const val VERSION = 1L
    private const val SEPARATOR = "────────"
    private const val DOT = " · "
    private const val FOLDER_PREFIX = " · Folder: "
    private const val MAX_KEY_CHARS = 65_536
    private val minute = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
    private val spaced = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm[:ss]", Locale.ROOT)
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm", Locale.ROOT)

    /**
     * Streams entries (newest first, as given) to out as UTF-8. Does not close out.
     * [colors], JSON only, go after the entries as "chip_colors"; an empty set writes nothing, so such a file is what it always was.
     * Readers before that field skip it, as they skip every field they do not know. So do they skip [settings] ("settings", JSON only),
     * and "sensitive" and "expires" on a sensitive entry. An entry that is not sensitive is written as it always was.
     */
    fun write(format: Format, entries: List<ExportEntry>, out: OutputStream, exportedAt: Long, zone: ZoneId = ZoneId.systemDefault(),
              colors: ChipColorSet = ChipColorSet(), settings: BackupSettings? = null) {
        val w = BufferedWriter(OutputStreamWriter(out, Charsets.UTF_8), 1 shl 16)
        when (format) {
            Format.TEXT -> {
                val count = if (entries.size == 1) "1 entry" else "${entries.size} entries"
                w.write("$TEXT_HEADER$DOT${local(exportedAt, zone)}$DOT$count\n\n")
                for (e in entries) {
                    w.write(local(e.timestamp, zone))
                    if (e.pinned) w.write("${DOT}Pinned")
                    val title = e.title?.oneLine()
                    title?.let { w.write(DOT + if (pinnedLike.containsMatchIn(it)) "'$it" else it) }
                    // A title that holds " · Folder: " is followed by an empty folder, so it is not read back as one.
                    e.folder?.let { w.write(FOLDER_PREFIX + it.oneLine()) } ?: title?.let { if ((DOT + it).contains(FOLDER_PREFIX)) w.write(FOLDER_PREFIX) }
                    w.write("\n"); w.write(e.text); w.write("\n\n$SEPARATOR\n\n")
                }
            }
            Format.CSV -> {
                w.write("\uFEFF$CSV_HEADER\r\n")
                for (e in entries) {
                    w.write("${iso(e.timestamp, zone)},${e.timestamp},${e.pinned},${csv(e.title?.let(::guard))},${csv(e.folder?.let(::guard))},")
                    w.write(csv(guard(e.text))); w.write("\r\n")
                }
            }
            Format.JSON -> {
                w.write("{\"format\":\"$FORMAT_ID\",\"version\":$VERSION,\"exported_at\":\"${Instant.ofEpochMilli(exportedAt)}\"," +
                    "\"count\":${entries.size},\"entries\":[")
                entries.forEachIndexed { i, e ->
                    w.write(if (i == 0) "\n{\"text\":" else ",\n{\"text\":"); w.jsonString(e.text)
                    w.write(",\"time\":${e.timestamp},\"time_iso\":\"${iso(e.timestamp, zone)}\",\"pinned\":${e.pinned}")
                    e.title?.let { w.write(",\"title\":"); w.jsonString(it) }
                    e.folder?.let { w.write(",\"folder\":"); w.jsonString(it) }
                    if (e.sensitive) { w.write(",\"sensitive\":true"); if (e.expires > 0) w.write(",\"expires\":${e.expires}") }
                    w.write("}")
                }
                w.write("\n]")
                if (!colors.isEmpty) {
                    w.write(",\"chip_colors\":{")
                    var first = true
                    fun key(name: String) { if (!first) w.write(","); first = false; w.jsonString(name); w.write(":") }
                    colors.all?.let { key("all"); w.jsonString(it) }
                    colors.pinned?.let { key("pinned"); w.jsonString(it) }
                    if (colors.folders.isNotEmpty()) {
                        key("folders"); w.write("{")
                        colors.folders.entries.forEachIndexed { i, (name, color) -> if (i > 0) w.write(","); w.jsonString(name); w.write(":"); w.jsonString(color) }
                        w.write("}")
                    }
                    w.write("}")
                }
                settings?.let { w.write(",\"settings\":"); it.writeJson(w) { value -> w.jsonString(value) } }
                w.write("}\n")
            }
        }
        w.flush()
    }

    /** Parses a Klipino JSON export produced by write(JSON, ...). Throws BackupException("NOT_AN_EXPORT") for other JSON, BackupException("TOO_LARGE") past limits. */
    fun readJson(input: InputStream, maxEntries: Int = MAX_ENTRY_COUNT, maxTextBytes: Int = MAX_TEXT_BYTES): List<ExportEntry> =
        readJsonWithColors(input, maxEntries, maxTextBytes).first

    /** Like [readJson], with the chip colours the file carries; a file without them has none. */
    fun readJsonWithColors(input: InputStream, maxEntries: Int = MAX_ENTRY_COUNT, maxTextBytes: Int = MAX_TEXT_BYTES): Pair<List<ExportEntry>, ChipColorSet> =
        readJsonWhole(input, maxEntries, maxTextBytes).let { it.entries to it.colors }

    /** A whole JSON export: its entries, chip colours, settings (null without them) and when it was made (0 if unknown). */
    class Parsed(val entries: List<ExportEntry>, val colors: ChipColorSet, val settings: BackupSettings?, val exportedAt: Long)
    fun readJsonWhole(input: InputStream, maxEntries: Int = MAX_ENTRY_COUNT, maxTextBytes: Int = MAX_TEXT_BYTES): Parsed = try {
        JsonReader(InputStreamReader(input, Charsets.UTF_8.newDecoder())).export(maxEntries, maxTextBytes)
    } catch (_: CharacterCodingException) { throw BackupException("NOT_AN_EXPORT") }

    /** Most folder colours read from one file; more folders than this cannot have been named by hand. */
    private const val MAX_FOLDER_COLORS = 10_000
    /** The chip colours of a parsed "chip_colors" value. Anything malformed in it is left out; it never fails the file. */
    private fun chipColors(value: Any?): ChipColorSet {
        val map = value as? Map<*, *> ?: return ChipColorSet()
        val folders = LinkedHashMap<String, String>()
        (map["folders"] as? Map<*, *>)?.entries?.forEach { (name, color) ->
            if (folders.size >= MAX_FOLDER_COLORS) return@forEach
            val folder = clean(name as? String, MAX_FOLDER_CHARS) ?: return@forEach
            ChipColor.valid(color as? String)?.let { folders[folder] = it }
        }
        return ChipColorSet(ChipColor.valid(map["all"] as? String), ChipColor.valid(map["pinned"] as? String), folders)
    }

    /**
     * Imports any of our exports, or another app's JSON, CSV or plain-text export. Entries keep file order;
     * those without a known time get 0 (the caller assigns times). Blank or oversized entries are dropped.
     * Throws NOT_AN_EXPORT if nothing usable is found, TOO_LARGE past [MAX_IMPORT_BYTES] or [maxEntries].
     *
     * A JSON export of a full history is far larger than what is safe to hold as one text. A large file that
     * starts the way [write] starts its JSON is therefore read entry by entry, like the text of a backup.
     */
    fun readAny(input: InputStream, maxEntries: Int = MAX_ENTRY_COUNT, zone: ZoneId = ZoneId.systemDefault()): List<ExportEntry> {
        val read = ByteArrayOutputStream()
        if (!readUpTo(input, read, STREAM_ABOVE_BYTES)) {
            val start = read.toByteArray()
            if (start.size >= OWN_JSON.size && OWN_JSON.indices.all { start[it] == OWN_JSON[it] })
                return readJson(SequenceInputStream(ByteArrayInputStream(start), input), maxEntries)
            if (!readUpTo(input, read, MAX_IMPORT_BYTES)) throw BackupException("TOO_LARGE")
        }
        val bytes = read.toByteArray()
        val bom = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) 3 else 0
        val text = String(bytes, bom, bytes.size - bom, Charsets.UTF_8)
        val first = text.firstOrNull { !it.isWhitespace() } ?: throw BackupException("NOT_AN_EXPORT")
        if (first == '{') try { return readJson(ByteArrayInputStream(bytes, bom, bytes.size - bom), maxEntries) }
            catch (e: BackupException) { if (e.reason != "NOT_AN_EXPORT") throw e }
        val found = (if (first == '{' || first == '[') fromJson(text, zone) else null)
            ?: (if (text.startsWith(TEXT_HEADER) || text.startsWith(OLD_TEXT_HEADER)) fromOwnText(text, zone) ?: fromOwnText(text.replace("\r\n", "\n"), zone) else null)
            ?: fromCsv(text, zone)
            ?: fromPlainText(text)
        val usable = found.filter { it.text.isNotBlank() && it.text.length <= MAX_TEXT_BYTES && wellFormed(it.text, MAX_TEXT_BYTES) }
        if (usable.isEmpty()) throw BackupException("NOT_AN_EXPORT")
        if (usable.size > maxEntries) throw BackupException("TOO_LARGE")
        return usable
    }

    /** The entries of [entries] that an export or backup of [only] (null: all of them) takes, in history order; sensitive ones only with [sensitive]. */
    fun inScope(entries: List<Entry>, only: Collection<Long>?, sensitive: Boolean): List<Entry> {
        val wanted = only?.toHashSet()
        return entries.filter { (sensitive || !it.sensitive) && (wanted == null || it.id in wanted) }
    }

    /**
     * [entry] as a file holds it. A sensitive entry's deadline counts in time since the phone started, which means nothing on
     * another phone or after a restart; the file gets the wall time it falls on, [wall] being now. One set in another boot has passed.
     */
    fun exported(entry: Entry, now: HistoryTime, wall: Long) = ExportEntry(entry.text, entry.timestamp, entry.pinned, entry.title, entry.folder,
        entry.sensitive, entry.expiry?.let { if (it.boot == now.boot && now.boot >= 0) (wall + it.elapsed - now.elapsed).coerceAtLeast(1) else 1 } ?: 0)

    /**
     * What a restore of [list] hands to history, [now] being the wall time. Entries without a known time count as added now,
     * in file order, instead of dated 1970, where an age limit would delete them at once. A deadline never moves later: when
     * this phone's clock is behind the time the backup was made ([exportedAt]), it moves earlier by as much.
     */
    fun importItems(list: List<ExportEntry>, now: Long, exportedAt: Long = 0): List<ImportItem> {
        val behind = (exportedAt - now).coerceAtLeast(0)
        return list.mapIndexed { index, it ->
            ImportItem(it.text, if (it.timestamp > 0) it.timestamp else (now - index).coerceAtLeast(1), it.pinned, it.title, it.folder,
                it.sensitive, if (it.sensitive && it.expires > 0) (it.expires - behind).coerceAtLeast(1) else 0)
        }
    }

    /** The time in a name this app gives its backups and exports ("…-2026-12-20-1319…"), or null. */
    fun timeInName(name: String, zone: ZoneId = ZoneId.systemDefault()): Long? {
        val found = Regex("(\\d{4}-\\d{2}-\\d{2}-\\d{4})").find(name)?.value ?: return null
        return try { LocalDateTime.parse(found, stamp).atZone(zone).toInstant().toEpochMilli() } catch (_: DateTimeException) { null }
    }

    /** Suggested file name like "Klipino-2026-12-14-0123.txt" */
    fun fileName(format: Format, exportedAt: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        "Klipino-${fileStamp(exportedAt, zone)}.${format.extension}"

    internal fun fileStamp(time: Long, zone: ZoneId): String = stamp.format(Instant.ofEpochMilli(time).atZone(zone))
    private fun local(time: Long, zone: ZoneId) = minute.format(Instant.ofEpochMilli(time).atZone(zone))
    private fun iso(time: Long, zone: ZoneId) =
        DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(Instant.ofEpochMilli(time).truncatedTo(ChronoUnit.SECONDS).atZone(zone))
    private fun csv(s: String?) = if (s == null) "" else "\"" + s.replace("\"", "\"\"") + "\""

    /**
     * Spreadsheets run a cell that starts with = + - or @ as a formula. Our CSV puts an apostrophe
     * in front of such a cell (and of one that already looks guarded), and [unguard] takes exactly
     * that apostrophe off again when our own CSV is read back, so every text returns unchanged.
     */
    private const val CSV_HEADER = "time,time_ms,pinned,title,folder,text"
    private val guarded = Regex("^'*[=+\\-@\t\r]")
    internal fun guard(s: String) = if (guarded.containsMatchIn(s)) "'$s" else s
    internal fun unguard(s: String) = if (s.startsWith('\'') && guarded.containsMatchIn(s)) s.substring(1) else s
    private fun String.oneLine() = replace('\r', ' ').replace('\n', ' ')

    /**
     * Trimmed, blank as null, at most [max] chars without splitting a surrogate pair. A label that holds half a
     * character pair is dropped: the store refuses it, and one bad label must not fail a whole file.
     */
    private fun clean(value: String?, max: Int): String? {
        val t = value?.trim()
        if (t.isNullOrEmpty()) return null
        val cut = if (t.length <= max) t else t.substring(0, if (t[max - 1].isHighSurrogate()) max - 1 else max).trimEnd()
        return cut.takeIf { String(it.toByteArray(Charsets.UTF_8), Charsets.UTF_8) == it }
    }

    /** At most [maxBytes] UTF-8 bytes and no lone surrogates (HistoryRepository rejects those). */
    private fun wellFormed(text: String, maxBytes: Int): Boolean {
        val bytes = text.toByteArray(Charsets.UTF_8)
        return bytes.size <= maxBytes && String(bytes, Charsets.UTF_8) == text
    }

    private const val HEX = "0123456789abcdef"
    private fun Writer.jsonString(s: String) {
        write('"'.code)
        var start = 0
        for (i in s.indices) {
            val c = s[i]
            val escaped = when {
                c == '"' -> "\\\""
                c == '\\' -> "\\\\"
                c == '\n' -> "\\n"
                c == '\r' -> "\\r"
                c == '\t' -> "\\t"
                c < ' ' -> "\\u00" + HEX[c.code shr 4] + HEX[c.code and 15]
                c == '\u2028' -> "\\u2028"
                c == '\u2029' -> "\\u2029"
                else -> continue
            }
            write(s, start, i - start); write(escaped); start = i + 1
        }
        write(s, start, s.length - start); write('"'.code)
    }

    // ---- Import of other apps' exports ----

    private val LIST_KEYS = listOf("entries", "items", "clips", "data", "history", "notes", "clipboard")
    private val TEXT_KEYS = listOf("text", "content", "clip", "value", "body", "note", "data", "string")
    private val CSV_TEXT_KEYS = listOf("text", "content", "clip", "value", "body", "note")
    private val TIME_KEYS = listOf("time", "timestamp", "date", "created", "createdat", "created_at", "lastused", "modified")
    private val PINNED_KEYS = listOf("pinned", "favorite", "favourite", "starred", "star", "isfavorite", "ispinned")
    private val TITLE_KEYS = listOf("title", "name", "label")
    private val FOLDER_KEYS = listOf("folder", "category", "tag", "tags", "group")
    private val separatorLine = Regex("[─=*_-]{3,}")

    /** Adds [input] to [out] up to its end. False when [out] grew past [limit] first; nothing that was read is lost. */
    private fun readUpTo(input: InputStream, out: ByteArrayOutputStream, limit: Int): Boolean {
        val buffer = ByteArray(1 shl 16)
        var n = input.read(buffer)
        while (n >= 0) {
            out.write(buffer, 0, n)
            if (out.size() > limit) return false
            n = input.read(buffer)
        }
        return true
    }

    /** Invalid JSON gives null (try other formats); valid JSON without a recognisable list gives no entries. */
    private fun fromJson(text: String, zone: ZoneId): List<ExportEntry>? {
        val root = try { JsonReader(StringReader(text)).document() } catch (_: BackupException) { return null }
        taggedNotes(root)?.let { return it }
        return findList(root, 0)?.mapNotNull { item ->
            when (item) {
                is String -> ExportEntry(item, 0, false)
                is Map<*, *> -> record(item.entries.associate { (k, v) -> k.toString().lowercase() to v }, zone)
                else -> null
            }
        } ?: emptyList()
    }

    /**
     * A note app's backup file: "notes" that name their tags by id in "tagIds", with the tag names in a separate
     * "filters" list, a "fav" star, times written in UTC without saying so, and "deleted" on notes in its bin.
     * Read as an ordinary list it would get the times wrong by the time zone, lose the star and the tags, and
     * bring binned notes back. Null when the file is not of this shape.
     *
     * A starred note comes in pinned, its first tag becomes its folder, and a note with only a title keeps it as its text.
     */
    private fun taggedNotes(root: Any?): List<ExportEntry>? {
        val top = root as? Map<*, *> ?: return null
        val notes = (top["notes"] as? List<*>)?.filterIsInstance<Map<*, *>>() ?: return null
        if (notes.none { ("tagIds" in it || "fav" in it) && (it["text"] is String || it["title"] is String) }) return null
        val tagNames = (top["filters"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
            .mapNotNull { tag -> (tag["uid"] as? String)?.let { uid -> (tag["name"] as? String)?.let { uid to it } } }.toMap()
        return notes.mapNotNull { note ->
            if (note["deleted"] != null) return@mapNotNull null
            val title = (note["title"] as? String)?.takeIf(String::isNotBlank)
            val text = (note["text"] as? String)?.takeIf(String::isNotBlank) ?: title ?: return@mapNotNull null
            val created = time(note["created"], ZoneOffset.UTC)
            val tag = (note["tagIds"] as? List<*>).orEmpty().firstNotNullOfOrNull { tagNames[it] }
                ?: (note["tags"] as? List<*>).orEmpty().firstNotNullOfOrNull { it as? String }
            ExportEntry(text, created, note["fav"] == true, clean(title.takeIf { it != text }, MAX_TITLE_CHARS), clean(tag, MAX_FOLDER_CHARS))
        }
    }

    private fun findList(node: Any?, depth: Int): List<*>? = when {
        node is List<*> -> node
        node !is Map<*, *> || depth > 3 -> null
        else -> {
            val fields = node.entries.associate { (k, v) -> k.toString().lowercase() to v }
            LIST_KEYS.firstNotNullOfOrNull { fields[it] as? List<*> }
                ?: LIST_KEYS.firstNotNullOfOrNull { findList(fields[it] as? Map<*, *>, depth + 1) }
        }
    }

    /** One JSON object or CSV row, keyed by lower-case field name. */
    private fun record(fields: Map<String, Any?>, zone: ZoneId): ExportEntry? {
        fun first(keys: List<String>): Any? = keys.firstNotNullOfOrNull { key ->
            fields[key].let { if (it is List<*>) it.firstOrNull() else it }.takeUnless { it is String && it.isBlank() }
        }
        val text = TEXT_KEYS.firstNotNullOfOrNull { (fields[it] as? String)?.takeIf(String::isNotBlank) } ?: return null
        val millis = first(listOf("time_ms")) // our own CSV: exact, and never seconds
        val time = if (millis != null) time(millis, zone, alwaysMillis = true) else time(first(TIME_KEYS), zone)
        return ExportEntry(text, time, truthy(first(PINNED_KEYS)),
            clean(first(TITLE_KEYS) as? String, MAX_TITLE_CHARS), clean(first(FOLDER_KEYS) as? String, MAX_FOLDER_CHARS))
    }

    /** Epoch seconds (below 1e11) or millis, as number or numeric string, or a date string; 0 if unknown. */
    private fun time(value: Any?, zone: ZoneId, alwaysMillis: Boolean = false): Long {
        val number = when (value) {
            is Double -> value
            is String -> value.trim().let { it.toDoubleOrNull() ?: return parseDate(it, zone) ?: 0 }
            else -> return 0
        }
        return when {
            !(number >= 0) || number.isInfinite() -> 0
            number < 1e11 && !alwaysMillis -> (number * 1000).toLong()
            else -> number.toLong()
        }
    }

    private fun parseDate(s: String, zone: ZoneId): Long? {
        val parsers = listOf<() -> Instant>(
            { OffsetDateTime.parse(s).toInstant() }, { Instant.parse(s) },
            { LocalDateTime.parse(s).atZone(zone).toInstant() }, { LocalDateTime.parse(s, spaced).atZone(zone).toInstant() })
        for (parse in parsers) try { return parse().toEpochMilli().coerceAtLeast(0) } catch (_: DateTimeException) {} catch (_: ArithmeticException) {}
        return null
    }

    private fun truthy(value: Any?) = when (value) {
        is Boolean -> value
        is Double -> value != 0.0
        is String -> value.trim().lowercase() in setOf("true", "1", "yes", "y")
        else -> false
    }

    private fun fromCsv(text: String, zone: ZoneId): List<ExportEntry>? {
        val headerLine = text.substringBefore('\n')
        val delimiter = listOf(',', ';', '\t').maxBy { d -> headerLine.count { it == d } }
        val rows = csvRows(text, delimiter)?.filter { row -> row.any { it.isNotBlank() } }
        if (rows.isNullOrEmpty()) return null
        val header = rows[0].map { it.trim().lowercase() }
        val own = delimiter == ',' && header.joinToString(",") == CSV_HEADER
        if (header.any { it in CSV_TEXT_KEYS }) return rows.drop(1).mapNotNull { row ->
            val fields = HashMap<String, Any?>()
            header.forEachIndexed { i, name -> fields.putIfAbsent(name, row.getOrNull(i)?.let { if (own) unguard(it) else it }) }
            record(fields, zone)
        }
        // No header: the longest column is the text, and every other column must look like data, not prose.
        val width = rows[0].size
        if (width < 2 || rows.size < 2 || rows.any { it.size != width }) return null
        val textColumn = (0 until width).maxBy { c -> rows.sumOf { it[c].length.toLong() } }
        fun data(v: String) = v.trim().let { it.isEmpty() || it.toDoubleOrNull() != null || it.lowercase() in setOf("true", "false", "yes", "no") || parseDate(it, zone) != null }
        if ((0 until width).any { c -> c != textColumn && !rows.all { data(it[c]) } }) return null
        return rows.map { ExportEntry(it[textColumn], 0, false) }
    }

    /** RFC 4180 records (quoted fields may hold delimiters, line breaks and ""); null on an unterminated quote. */
    private fun csvRows(s: String, delimiter: Char): List<List<String>>? {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < s.length) {
            val c = s[i++]
            if (quoted) {
                if (c != '"') field.append(c) else if (i < s.length && s[i] == '"') { field.append('"'); i++ } else quoted = false
            } else when (c) {
                '"' -> if (field.isEmpty()) quoted = true else field.append(c)
                delimiter -> { row += field.toString(); field.clear() }
                '\r', '\n' -> {
                    if (c == '\r' && i < s.length && s[i] == '\n') i++
                    row += field.toString(); field.clear(); rows += row; row = ArrayList()
                }
                else -> field.append(c)
            }
        }
        if (quoted) return null
        if (field.isNotEmpty() || row.isNotEmpty()) { row += field.toString(); rows += row }
        return rows
    }

    /** Our TEXT export: entries end with "\n\n────────\n\n"; a separator inside a text is kept if no header follows it. */
    private fun fromOwnText(raw: String, zone: ZoneId): List<ExportEntry>? {
        var from = raw.indexOf("\n\n").takeIf { it >= 0 }?.plus(2) ?: return null
        val text = raw.trimEnd() + "\n\n" // tolerate a missing or extra final newline
        val delimiter = "\n\n$SEPARATOR\n\n"
        val out = ArrayList<ExportEntry>()
        while (from < text.length) {
            val end = text.indexOf(delimiter, from).takeIf { it >= 0 } ?: return null
            val block = text.substring(from, end)
            from = end + delimiter.length
            val newline = block.indexOf('\n')
            val head = if (newline < 0) null else entryHeader(block.substring(0, newline), zone)
            when {
                head != null -> out += head.copy(text = block.substring(newline + 1))
                out.isEmpty() -> return null
                else -> out[out.lastIndex] = out.last().let { it.copy(text = it.text + delimiter + block) }
            }
        }
        return out
    }

    /** "yyyy-MM-dd HH:mm[ · Pinned][ · title][ · Folder: folder]" */
    private fun entryHeader(line: String, zone: ZoneId): ExportEntry? {
        if (line.length < 16) return null
        val time = try { LocalDateTime.parse(line.substring(0, 16), minute).atZone(zone).toInstant().toEpochMilli() }
            catch (_: DateTimeException) { return null }
        var rest = line.substring(16)
        val pinned = rest == "${DOT}Pinned" || rest.startsWith("${DOT}Pinned$DOT")
        if (pinned) rest = rest.substring("${DOT}Pinned".length)
        var folder: String? = null
        val f = rest.lastIndexOf(FOLDER_PREFIX)
        if (f >= 0) { folder = rest.substring(f + FOLDER_PREFIX.length); rest = rest.substring(0, f) }
        if (rest.isNotEmpty() && !rest.startsWith(DOT)) return null
        val title = rest.removePrefix(DOT).let { if (it.startsWith('\'') && pinnedLike.containsMatchIn(it)) it.substring(1) else it }
        return ExportEntry("", time, pinned, clean(title, MAX_TITLE_CHARS), clean(folder, MAX_FOLDER_CHARS))
    }
    /**
     * A title that starts like the pin mark would be read back as one. The text export puts an apostrophe in front of such a
     * title (and of one that already looks guarded), and the reader takes exactly that apostrophe off again.
     */
    private val pinnedLike = Regex("^'*Pinned(" + Regex.escape(DOT) + "|$)")

    /** Split on separator lines, else on blank lines, else one entry per line. */
    private fun fromPlainText(text: String): List<ExportEntry> {
        val lines = text.trim().lines()
        val parts = when {
            lines.any { separatorLine.matches(it.trim()) } -> split(lines) { separatorLine.matches(it.trim()) }
            lines.any { it.isBlank() } -> split(lines) { it.isBlank() }
            else -> lines
        }
        return parts.map { it.trim() }.filter { it.isNotEmpty() }.map { ExportEntry(it, 0, false) }
    }

    private fun split(lines: List<String>, isBreak: (String) -> Boolean): List<String> {
        val parts = ArrayList<String>()
        var current = ArrayList<String>()
        for (line in lines) if (isBreak(line)) { parts += current.joinToString("\n"); current = ArrayList() } else current += line
        return parts + current.joinToString("\n")
    }

    /** Minimal JSON reader: the export's known fields, or a generic tree of Map/List/String/Double/Boolean/null. */
    private class JsonReader(private val reader: Reader) {
        private val buffer = CharArray(8192)
        private var pos = 0
        private var filled = 0

        fun export(maxEntries: Int, maxTextBytes: Int): Parsed {
            if (peek() == 0xFEFF) pos++
            var format: String? = null
            var version: Long? = null
            var entries: ArrayList<ExportEntry>? = null
            var colors = ChipColorSet()
            var settings: BackupSettings? = null
            var exportedAt = 0L
            obj { key ->
                when (key) {
                    "format" -> { format = string(MAX_KEY_CHARS); if (format != FORMAT_ID) fail() }
                    "version" -> { version = long(); if (version != VERSION) fail() }
                    "entries" -> {
                        if (entries != null) fail()
                        val list = ArrayList<ExportEntry>().also { entries = it }
                        var bytes = 0L
                        array {
                            if (list.size >= maxEntries) throw BackupException("TOO_LARGE")
                            list += entry(maxTextBytes).also { bytes += utf8Length(it.text) }
                            // More text than the largest history holds cannot be one, and it all waits in memory to be restored.
                            if (bytes > MAX_SNAPSHOT_BYTES) throw BackupException("TOO_LARGE")
                        }
                    }
                    "chip_colors" -> colors = chipColors(value(0))
                    "settings" -> settings = BackupSettings.parse(value(0))
                    "exported_at" -> exportedAt = (value(0) as? String)?.let { try { Instant.parse(it).toEpochMilli() } catch (_: DateTimeException) { null } } ?: 0
                    else -> value(0)
                }
            }
            if (space() != -1 || format != FORMAT_ID || version != VERSION) fail()
            return Parsed(entries ?: fail(), colors, settings, exportedAt)
        }

        fun document(): Any? {
            if (peek() == 0xFEFF) pos++
            return value(0).also { if (space() != -1) fail() }
        }

        private fun entry(maxTextBytes: Int): ExportEntry {
            var text: String? = null
            var time = -1L
            var pinned = false
            var title: String? = null
            var folder: String? = null
            var sensitive = false
            var expires = 0L
            obj { key ->
                when (key) {
                    "text" -> text = string(maxTextBytes)
                    "sensitive" -> sensitive = bool()
                    "expires" -> expires = long()
                    "time" -> time = long()
                    "pinned" -> pinned = bool()
                    "title" -> title = optionalString()
                    "folder" -> folder = optionalString()
                    else -> value(0)
                }
            }
            val value = text ?: fail()
            if (value.isEmpty() || time < 0) fail()
            if (value.toByteArray(Charsets.UTF_8).size > maxTextBytes) throw BackupException("TOO_LARGE")
            if (!wellFormed(value, maxTextBytes)) fail()
            // Sensitive text is never pinned or labelled, as in history.
            return if (sensitive) ExportEntry(value, time, false, folder = clean(folder, MAX_FOLDER_CHARS), sensitive = true, expires = expires.coerceAtLeast(0))
                else ExportEntry(value, time, pinned, clean(title, MAX_TITLE_CHARS), clean(folder, MAX_FOLDER_CHARS))
        }

        private fun fail(): Nothing = throw BackupException("NOT_AN_EXPORT")
        private fun peek(): Int {
            if (pos == filled) { val n = reader.read(buffer); if (n <= 0) return -1; pos = 0; filled = n }
            return buffer[pos].code
        }
        private fun take(): Char { if (peek() < 0) fail(); return buffer[pos++] }
        private fun space(): Int {
            var c = peek()
            while (c == ' '.code || c == '\n'.code || c == '\r'.code || c == '\t'.code) { pos++; c = peek() }
            return c
        }
        private fun expect(c: Char) { if (space() != c.code) fail(); pos++ }
        private fun more(close: Char): Boolean = when (space()) {
            ','.code -> { pos++; true }
            close.code -> { pos++; false }
            else -> fail()
        }
        private fun obj(field: (String) -> Unit) {
            expect('{')
            if (space() == '}'.code) { pos++; return }
            do { val key = string(MAX_KEY_CHARS); expect(':'); field(key) } while (more('}'))
        }
        private fun array(element: () -> Unit) {
            expect('[')
            if (space() == ']'.code) { pos++; return }
            do element() while (more(']'))
        }
        private fun value(depth: Int): Any? {
            if (depth > 64) fail()
            return when (space()) {
                '{'.code -> LinkedHashMap<String, Any?>().also { map -> obj { key -> map[key] = value(depth + 1) } }
                '['.code -> ArrayList<Any?>().also { list -> array { list += value(depth + 1) } }
                '"'.code -> string(Int.MAX_VALUE)
                't'.code -> { literal("true"); true }
                'f'.code -> { literal("false"); false }
                'n'.code -> { literal("null"); null }
                else -> number().toDouble()
            }
        }
        private fun literal(word: String) { space(); for (c in word) if (take() != c) fail() }
        private fun bool(): Boolean = when (space()) {
            't'.code -> { literal("true"); true }
            'f'.code -> { literal("false"); false }
            else -> fail()
        }
        private fun optionalString(): String? = if (space() == 'n'.code) { literal("null"); null } else string(MAX_KEY_CHARS)
        private fun long(): Long = number().toLongOrNull() ?: fail()
        private fun number(): String {
            space()
            val out = StringBuilder()
            fun eat() { out.append(take()); if (out.length > 64) fail() }
            fun digits() { if (peek() !in '0'.code..'9'.code) fail(); while (peek() in '0'.code..'9'.code) eat() }
            if (peek() == '-'.code) eat()
            digits()
            if (peek() == '.'.code) { eat(); digits() }
            if (peek() == 'e'.code || peek() == 'E'.code) { eat(); if (peek() == '+'.code || peek() == '-'.code) eat(); digits() }
            return out.toString()
        }
        /** Reads a string; more than [limit] chars means TOO_LARGE (chars never exceed UTF-8 bytes). */
        private fun string(limit: Int): String {
            expect('"')
            val out = StringBuilder()
            var count = 0L
            while (peek() >= 0) {
                var end = pos
                while (end < filled && buffer[end] != '"' && buffer[end] != '\\' && buffer[end] >= ' ') end++
                if (end > pos) {
                    count += end - pos
                    if (count > limit) throw BackupException("TOO_LARGE")
                    out.append(buffer, pos, end - pos)
                    pos = end
                    continue
                }
                val c = when (val raw = take()) {
                    '"' -> return out.toString()
                    '\\' -> when (take()) {
                        '"' -> '"'; '\\' -> '\\'; '/' -> '/'
                        'b' -> '\b'; 'f' -> '\u000C'; 'n' -> '\n'; 'r' -> '\r'; 't' -> '\t'
                        'u' -> { var v = 0; repeat(4) { v = v * 16 + Character.digit(take(), 16).also { if (it < 0) fail() } }; v.toChar() }
                        else -> fail()
                    }
                    else -> if (raw < ' ') fail() else raw
                }
                if (++count > limit) throw BackupException("TOO_LARGE")
                out.append(c)
            }
            fail() // input ended inside the string
        }
    }
}

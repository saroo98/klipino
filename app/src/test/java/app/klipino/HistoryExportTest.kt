package app.klipino

import app.klipino.core.*
import app.klipino.core.HistoryExport.Format
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.time.OffsetDateTime
import java.time.ZoneOffset

class HistoryExportTest {
    private val zone = ZoneOffset.ofHours(3)
    private val now = OffsetDateTime.of(2026, 12, 14, 1, 23, 45, 678_000_000, zone).toInstant().toEpochMilli()
    private val nowSeconds = now - 678
    private val nowMinute = now / 60_000 * 60_000
    private val password = "correct horse".toCharArray()
    private val tricky = listOf(
        ExportEntry("plain", now, false),
        ExportEntry("quote \" comma , semi ; CRLF\r\nline\nnext\ttab \\ slash / {\"json\":[1]}", now - 1_000, true, "Meeting · notes", "Work"),
        ExportEntry("emoji 🙂👍🏽 中文 کوردی \u2028 \u2029 nul\u0000 us\u001f del\u007f", now - 60_000, false, folder = "Ideas 💡"),
        ExportEntry("x".repeat(MAX_TEXT_BYTES), 0, true, title = "Big"),
        ExportEntry("😀".repeat(MAX_TEXT_BYTES / 4), 1, false)
    )

    private fun export(format: Format, entries: List<ExportEntry> = tricky) =
        ByteArrayOutputStream().also { HistoryExport.write(format, entries, it, now, zone) }.toByteArray()
    private fun backup(entries: List<ExportEntry> = tricky) =
        ByteArrayOutputStream().also { BackupCodec.encrypt(entries, password, it, now, iterations = 10_000) }.toByteArray()
    private fun restore(bytes: ByteArray, secret: CharArray = password, maxEntries: Int = 1_000_000) =
        BackupCodec.decrypt(ByteArrayInputStream(bytes), secret, maxEntries)
    private fun readJson(json: String, maxEntries: Int = 1_000_000, maxTextBytes: Int = MAX_TEXT_BYTES) =
        HistoryExport.readJson(ByteArrayInputStream(json.toByteArray()), maxEntries, maxTextBytes)
    private fun readAny(bytes: ByteArray, maxEntries: Int = 1_000_000) = HistoryExport.readAny(ByteArrayInputStream(bytes), maxEntries, zone)
    private fun readAny(content: String, maxEntries: Int = 1_000_000) = readAny(content.toByteArray(), maxEntries)
    private fun reason(action: () -> Unit): String {
        try { action() } catch (e: BackupException) { return e.reason }
        throw AssertionError("Expected BackupException")
    }
    private fun header(json: String = "[]") = """{"format":"cliphistory-export","version":1,"entries":$json}"""
    private fun texts(vararg values: String) = values.map { ExportEntry(it, 0, false) }

    /** Minimal RFC 4180 reader: records end with CRLF outside quotes. */
    private fun parseCsv(s: String): List<List<String>> {
        val rows = mutableListOf<List<String>>(); var row = mutableListOf<String>(); val field = StringBuilder()
        var quoted = false; var i = 0
        while (i < s.length) {
            val c = s[i]
            if (quoted) {
                if (c != '"') field.append(c) else if (s.getOrNull(i + 1) == '"') { field.append('"'); i++ } else quoted = false
            } else when (c) {
                '"' -> quoted = true
                ',' -> { row += field.toString(); field.clear() }
                '\r' -> { assertEquals('\n', s[++i]); row += field.toString(); field.clear(); rows += row; row = mutableListOf() }
                else -> field.append(c)
            }
            i++
        }
        assertTrue("Unterminated record", row.isEmpty() && field.isEmpty() && !quoted)
        return rows
    }

    @Test fun jsonRoundTripAndEscaping() {
        val bytes = export(Format.JSON); val json = String(bytes, Charsets.UTF_8)
        assertEquals(tricky, HistoryExport.readJson(ByteArrayInputStream(bytes)))
        assertTrue(json.startsWith("""{"format":"cliphistory-export","version":1,"exported_at":"2026-12-13T22:23:45.678Z","count":5,"entries":["""))
        assertTrue(json.contains(""""time":$now,"time_iso":"2026-12-14T01:23:45+03:00","pinned":false}"""))
        assertTrue(json.contains(""""pinned":true,"title":"Meeting · notes","folder":"Work"}"""))
        assertEquals(2, Regex("\"title\"").findAll(json).count()) // only written when present
        for (escaped in listOf("""\"""", """\\""", """\r\n""", """\t""", """\u2028""", """\u2029""", """\u0000""", """\u001f"""))
            assertTrue(escaped, json.contains(escaped))
        assertTrue(json.contains("🙂👍🏽 中文 کوردی")) // non-ASCII stays raw UTF-8
        assertFalse(json.contains('\u2028') || json.contains('\u0000'))
        assertEquals(emptyList<ExportEntry>(), HistoryExport.readJson(ByteArrayInputStream(export(Format.JSON, emptyList()))))
    }

    @Test fun jsonReaderAcceptsWhitespaceKeyOrderAndUnknownKeys() {
        val json = "\uFEFF" + """
            { "extra" : { "nested" : [ 1, -2.5e-3, 0E+2, { "a" : null }, "s\"x\\", true, false, [] ] },
              "entries" : [ { "pinned" : true , "time_iso" : "whatever", "time" : 5, "foo" : [ {} ],
                              "text" : "aé😀\n\/\b\f" },
                            {"time":6,"text":"b"} ] ,
              "version" : 1 , "count" : 99, "format" : "cliphistory-export" }
        """.trimIndent() + "\r\n\t "
        assertEquals(listOf(ExportEntry("aé😀\n/\b\u000C", 5, true), ExportEntry("b", 6, false)), readJson(json))
    }

    @Test fun jsonMetadataIsOptionalTrimmedAndCapped() {
        val json = header("""[{"text":"a","time":1,"title":"  Hi  ","folder":"   "},
            {"text":"b","time":2,"title":null,"folder":"${"f".repeat(70)}"},{"text":"c","time":3,"title":"${"t".repeat(199)}😀"}]""")
        assertEquals(listOf(ExportEntry("a", 1, false, "Hi"), ExportEntry("b", 2, false, folder = "f".repeat(60)),
            ExportEntry("c", 3, false, "t".repeat(199))), readJson(json))
        val plain = String(export(Format.JSON, listOf(ExportEntry("x", 1, false))), Charsets.UTF_8)
        assertFalse(plain.contains("title") || plain.contains("folder"))
    }

    @Test fun labelWithHalfACharacterIsDroppedAndTheTextIsKept() {
        // The store refuses such a label, which used to fail the whole file.
        val json = header("""[{"text":"keep","time":1,"title":"bad \ud83d title","folder":"\ud83d"},{"text":"fine","time":2,"title":"ok 😀"}]""")
        assertEquals(listOf(ExportEntry("keep", 1, false), ExportEntry("fine", 2, false, "ok 😀")), readJson(json))
    }
    @Test fun jsonReaderRejectsOtherJsonAndLimits() {
        val notExports = listOf(
            "", "not json", "[]", "{}", "null", """{"format":"other","version":1,"entries":[]}""",
            """{"format":"cliphistory-export","version":2,"entries":[]}""",
            """{"format":"cliphistory-export","version":1}""", """{"version":1,"entries":[]}""",
            header("""[{"text":"","time":1}]"""), header("""[{"text":"a","time":-1}]"""), header("""[{"text":"a"}]"""),
            header("""[{"time":1}]"""), header("""[{"text":"a","time":1.5}]"""), header("""[{"text":"a","time":1,"pinned":"yes"}]"""),
            header("""[{"text":"a","time":1,"title":5}]"""),
            header("""[{"text":"\ud800","time":1}]"""), header("""[{"text":"bad \x","time":1}]"""), header("""[{"text":"a","time":1},]"""),
            header("[]") + " x", header("[]").dropLast(1), header("""[{"text":"a","time":1}]""").replace("entries", "entries\":[],\"entries"),
            header("[]").replace("\"version\":1", "\"deep\":" + "[".repeat(100) + "]".repeat(100) + ",\"version\":1")
        )
        for (json in notExports) assertEquals(json, "NOT_AN_EXPORT", reason { readJson(json) })
        assertEquals("NOT_AN_EXPORT", reason { HistoryExport.readJson(ByteArrayInputStream(byteArrayOf(0xC3.toByte(), 0x28))) })
        assertEquals("NOT_AN_EXPORT", reason { HistoryExport.readJson(ByteArrayInputStream(export(Format.CSV))) })
        val two = header("""[{"text":"a","time":1},{"text":"b","time":2}]""")
        assertEquals(2, readJson(two, maxEntries = 2).size)
        assertEquals("TOO_LARGE", reason { readJson(two, maxEntries = 1) })
        assertEquals(1, readJson(header("""[{"text":"aé","time":1}]"""), maxTextBytes = 3).size)
        assertEquals("TOO_LARGE", reason { readJson(header("""[{"text":"éé","time":1}]"""), maxTextBytes = 3) })
        assertEquals("TOO_LARGE", reason { readJson(header("""[{"text":"abcd","time":1}]"""), maxTextBytes = 3) })
    }

    @Test fun csvIsRfc4180WithBomAndCrlf() {
        val bytes = export(Format.CSV)
        assertArrayEquals(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()), bytes.copyOf(3))
        val csv = String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        assertTrue(csv.startsWith("time,time_ms,pinned,title,folder,text\r\n2026-12-14T01:23:45+03:00,$now,false,,,\"plain\"\r\n"))
        assertTrue(csv.contains(",true,\"Meeting · notes\",\"Work\",\"quote \"\" comma , semi ; CRLF\r\nline\nnext\ttab \\ slash / {\"\"json\"\":[1]}\"\r\n"))
        val rows = parseCsv(csv)
        assertEquals(listOf("time", "time_ms", "pinned", "title", "folder", "text"), rows.first())
        assertEquals(tricky, rows.drop(1).map { ExportEntry(it[5], it[1].toLong(), it[2].toBooleanStrict(), it[3].ifEmpty { null }, it[4].ifEmpty { null }) })
        assertEquals("1970-01-01T03:00:00+03:00", rows[4][0])
    }

    @Test fun textIsReadableAndKeepsTextExactly() {
        val text = String(export(Format.TEXT), Charsets.UTF_8)
        assertTrue(text.startsWith("Klipino export · 2026-12-14 01:23 · 5 entries\n\n2026-12-14 01:23\nplain\n\n────────\n\n"))
        assertTrue(text.contains("\n2026-12-14 01:23 · Pinned · Meeting · notes · Folder: Work\n${tricky[1].text}\n\n────────\n"))
        assertTrue(text.contains("\n2026-12-14 01:22 · Folder: Ideas 💡\n"))
        assertTrue(text.contains("\n1970-01-01 03:00 · Pinned · Big\n"))
        for (entry in tricky) assertTrue(text.contains("\n${entry.text}\n\n────────\n"))
        assertEquals(tricky.size, Regex("────────").findAll(text).count())
        assertEquals("Klipino export · 2026-12-14 01:23 · 0 entries\n\n", String(export(Format.TEXT, emptyList()), Charsets.UTF_8))
    }

    @Test fun writeDoesNotCloseAndNamesFiles() {
        var closed = false
        val out = object : ByteArrayOutputStream() { override fun close() { closed = true } }
        for (format in Format.entries) HistoryExport.write(format, tricky, out, now, zone)
        assertFalse(closed)
        assertEquals("Klipino-2026-12-14-0123.txt", HistoryExport.fileName(Format.TEXT, now, zone))
        assertEquals("Klipino-2026-12-14-0123.csv", HistoryExport.fileName(Format.CSV, now, zone))
        assertEquals("Klipino-2026-12-14-0123.json", HistoryExport.fileName(Format.JSON, now, zone))
        assertEquals("Klipino-backup-2026-12-14-0123.chbackup", BackupCodec.fileName(now, zone))
        assertEquals(listOf("text/plain", "text/csv", "application/json"), Format.entries.map { it.mime })
    }

    @Test fun readAnyRoundTripsOwnFormats() {
        assertEquals(tricky, readAny(export(Format.JSON)))
        assertEquals(tricky, readAny(export(Format.CSV)))
        assertEquals(tricky.map { it.copy(timestamp = it.timestamp / 60_000 * 60_000) }, readAny(export(Format.TEXT)))
        val separatorInText = listOf(ExportEntry("a\n\n────────\n\nnot a header", now, false, "T"), ExportEntry("b", now, true))
        assertEquals(separatorInText.map { it.copy(timestamp = nowMinute) }, readAny(export(Format.TEXT, separatorInText)))
        val windowsLines = String(export(Format.TEXT, tricky.take(2)), Charsets.UTF_8).replace("\r\n", "\n").replace("\n", "\r\n")
        assertEquals(tricky.take(2).map { it.copy(timestamp = nowMinute, text = it.text.replace("\r\n", "\n")) }, readAny(windowsLines))
        assertEquals("TOO_LARGE", reason { readAny(export(Format.JSON), maxEntries = 2) })
    }

    @Test fun readsMoreThanAMillionEntries() {
        // A history set to Unlimited may hold more than a million entries; its export must open again. Made as it is read.
        val count = 1_000_001
        val chunks = (0..count / 50_000).map { part ->
            val from = part * 50_000; val to = minOf(count, from + 50_000)
            (from until to).joinToString("") { (if (it == 0) "" else ",") + "{\"text\":\"$it\",\"time\":1}" }
        }
        val parts = listOf("{\"format\":\"cliphistory-export\",\"version\":1,\"entries\":[") + chunks + "]}"
        val input = java.io.SequenceInputStream(java.util.Collections.enumeration(parts.map { ByteArrayInputStream(it.toByteArray()) }))
        val entries = HistoryExport.readJson(input)
        assertEquals(count, entries.size); assertEquals("1000000", entries.last().text)
    }

    @Test fun textExportKeepsTitlesThatLookLikeMarks() {
        // Titles that read like the pin mark or a folder come back as titles; real marks still work beside them.
        val titles = listOf("Pinned", "Pinned · more", "'Pinned", "Folder: test", "a · Folder: b", "Pinnedness", "it's")
        val entries = titles.flatMap { listOf(ExportEntry("u $it", nowMinute, false, it), ExportEntry("p $it", nowMinute, true, it, "Work")) }
        assertEquals(entries, readAny(export(Format.TEXT, entries)))
        // An older file is read as before.
        val old = "Klipino export · 2026-12-14 01:23 · 2 entries\n\n2026-12-14 01:23 · Pinned\na\n\n────────\n\n" +
            "2026-12-14 01:23 · Notes · Folder: Work\nb\n\n────────\n\n"
        assertEquals(listOf(ExportEntry("a", nowMinute, true), ExportEntry("b", nowMinute, false, "Notes", "Work")), readAny(old))
    }

    @Test fun readAnyJsonFromOtherApps() {
        assertEquals(texts("first", "  second  ", "third"), readAny("""["first", "  second  ", "", "   ", 42, null, {"content": "third"}, {"other": 1}]"""))
        val clips = """{"version": 3, "clips": [
            {"content": "a", "timestamp": 1702563000, "favorite": true, "tags": ["work", "x"], "name": " Title "},
            {"content": "b", "timestamp": 1702563000123, "favorite": 0},
            {"Text": "c", "createdAt": "2026-12-14T01:23:45+03:00", "isPinned": 1},
            {"body": "d", "date": "2026-12-14 01:23", "category": "Notes"},
            {"value": "e", "modified": "1702563000", "label": "L"},
            {"note": "f", "created_at": "2026-12-13T22:23:45Z", "starred": "yes"},
            {"clip": "g", "lastUsed": "2026-12-14T01:23:45", "group": "G"},
            {"data": {"x": 1}, "string": "h", "time": "yesterday"},
            {"content": "", "timestamp": 5}]}"""
        assertEquals(listOf(
            ExportEntry("a", 1_702_563_000_000, true, "Title", "work"), ExportEntry("b", 1_702_563_000_123, false),
            ExportEntry("c", nowSeconds, true), ExportEntry("d", nowMinute, false, folder = "Notes"),
            ExportEntry("e", 1_702_563_000_000, false, "L"), ExportEntry("f", nowSeconds, true),
            ExportEntry("g", nowSeconds, false, folder = "G"), ExportEntry("h", 0, false)
        ), readAny(clips))
        assertEquals(texts("x"), readAny("""{"meta": {}, "data": {"items": ["x"]}}"""))
    }

    @Test fun readAnyNotesWithTagIdsStarsAndUtcTimes() {
        // The shape of a note app's backup file: one line of JSON, tags by id, a star, UTC times without a zone, a bin.
        val file = """{"created":"2026-12-13T22:30:05","settings":{"theme":1,"notes":"ignored"},"notes":[""" +
            """{"created":"2026-12-13T22:23:45","updated":"2026-12-13T22:23:45","modified":"2026-12-13T22:23:45","type":"0","text":"Plain clip","used":0,"tracked":true,"fav":false,"fileIds":[],"tagIds":[],"objectType":"0","snippetSetsIds":[]},""" +
            """{"created":"2026-12-13T22:23:45","type":"0","title":"Shopping","text":"milk, eggs","used":3,"fav":true,"files":[],"tagIds":["hR4sW8zJ1uE6oT5iN0gA","Q7dLx0aB3nVtY9cK2mPe"],"objectType":"0"},""" +
            """{"created":"2026-12-13T22:23:45","type":"1","text":"Docs\nhttps://example.com/s?q\u003dclip\u0026lang\u003den","fav":false,"tagIds":["gone-tag-id"],"tags":["old style"]},""" +
            """{"created":"2026-12-13T22:23:45","type":"0","title":"Only a title","fav":false,"tagIds":[]},""" +
            """{"created":"2026-12-13T22:23:45","type":"0","title":"Same","text":"Same","fav":false,"tagIds":[]},""" +
            """{"created":"2026-12-13T22:23:45","deleted":"2026-12-13T22:25:00","type":"0","text":"In the bin","fav":true,"tagIds":[]},""" +
            """{"created":"not a date","type":"0","text":"No time","tagIds":[]},""" +
            """{"created":"2026-12-13T22:23:45","type":"0","fav":false,"tagIds":[]}],""" +
            """"filters":[{"updated":"2026-12-13T22:22:31","uid":"Q7dLx0aB3nVtY9cK2mPe","name":"home","type":7,"tagIds":["Q7dLx0aB3nVtY9cK2mPe"]},""" +
            """{"uid":"hR4sW8zJ1uE6oT5iN0gA","name":" todo ","type":7},{"uid":"x","type":10}]}"""
        assertEquals(listOf(
            ExportEntry("Plain clip", nowSeconds, false),
            ExportEntry("milk, eggs", nowSeconds, true, "Shopping", "todo"),
            ExportEntry("Docs\nhttps://example.com/s?q=clip&lang=en", nowSeconds, false, folder = "old style"),
            ExportEntry("Only a title", nowSeconds, false),
            ExportEntry("Same", nowSeconds, false),
            ExportEntry("No time", 0, false)
        ), readAny(file))
        // Without the tag list the notes still come in, only without folders.
        assertEquals(listOf(ExportEntry("a", nowSeconds, true)), readAny("""{"notes":[{"created":"2026-12-13T22:23:45","text":"a","fav":true,"tagIds":["t1"]}]}"""))
        // Notes of another kind keep going through the general reader.
        assertEquals(listOf(ExportEntry("b", 1_702_563_000_000, true)), readAny("""{"notes":[{"note":"b","time":1702563000,"starred":true}]}"""))
        assertEquals(listOf(ExportEntry("hello", 0, false)), readAny("""{"notes":[{"content":"hello","fav":false}]}"""))
        // A date far outside the calendar costs that note its time, not the whole file.
        assertEquals(listOf(ExportEntry("far", 0, false), ExportEntry("near", nowSeconds, false)), readAny(
            """{"notes":[{"created":"+300000000-01-01T00:00:00","text":"far","tagIds":[]},{"created":"2026-12-13T22:23:45","text":"near","tagIds":[]}]}"""))
    }
    @Test fun readAnyCsvFromOtherApps() {
        val semicolons = "\uFEFFContent;Created;Favourite;Category;Name\r\n" +
            "\"line one\nline two; with \"\"quotes\"\"\";2026-12-14T01:23:45+03:00;1;Work;\r\n" +
            "plain;1702563000;0;;Title\n\n" +
            "\"\";1;1;x;y\n"
        assertEquals(listOf(ExportEntry("line one\nline two; with \"quotes\"", nowSeconds, true, folder = "Work"),
            ExportEntry("plain", 1_702_563_000_000, false, "Title")), readAny(semicolons))
        assertEquals(listOf(ExportEntry("a, b", 1_702_563_000_000, true)), readAny("id,TEXT,starred,time\n7,\"a, b\",true,1702563000\n"))
        assertEquals(texts("hello, world", "second clip, longer"), readAny("1702563000,\"hello, world\",1\n1702563001,\"second clip, longer\",0\n"))
        assertEquals(texts("Hello, world", "Bye, now"), readAny("Hello, world\nBye, now\n")) // prose is not headerless CSV
    }

    @Test fun readAnyPlainText() {
        assertEquals(texts("first", "second\nline", "third"), readAny("first\n---\nsecond\nline\n=====\n third \n***\n"))
        assertEquals(texts("a", "b\nc", "d"), readAny("a\n\nb\nc\n\n \n\nd\n"))
        assertEquals(texts("x", "y", "z"), readAny("x\n  y  \r\nz\n"))
        assertEquals(texts("ok"), readAny("${"x".repeat(MAX_TEXT_BYTES + 1)}\n───\nok\n___\n   "))
    }

    @Test fun readAnyRejectsUnusableInput() {
        for (content in listOf("", "  \n\t ", "{}", "[]", """{"settings": {"theme": "dark"}}""", "[1, 2, null]", "\uFEFF"))
            assertEquals(content, "NOT_AN_EXPORT", reason { readAny(content) })
        assertEquals("TOO_LARGE", reason { readAny("a\nb\nc", maxEntries = 2) })
    }

    @Test fun backupRoundTrips() {
        val bytes = backup()
        assertTrue(BackupCodec.isBackup(bytes))
        assertEquals(tricky, restore(bytes))
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("plain"))
        assertFalse(bytes.contentEquals(backup())) // fresh salt and nonce prefix
        val empty = backup(emptyList())
        assertEquals(emptyList<ExportEntry>(), restore(empty))
        assertEquals("TOO_LARGE", reason { restore(bytes, maxEntries = 2) })
    }

    @Test fun backupStreamsMultipleChunks() {
        val many = List(40) { i -> ExportEntry(('a' + i % 26).toString().repeat(MAX_TEXT_BYTES - 16) + "\n\"$i\" 🙂", now - i, i % 3 == 0) }
        val bytes = backup(many)
        assertTrue(bytes.size > (2 shl 20))
        assertEquals(many, restore(bytes))
        // First chunk is full and not final; the 2nd and 3rd chunk are reorder/drop/truncate targets.
        val first = ByteBuffer.wrap(bytes, 34, 4).int
        assertEquals(0, bytes[33].toInt()); assertEquals((1 shl 20) + 16, first)
        val secondStart = 33 + 5 + first
        val third = secondStart + 5 + ByteBuffer.wrap(bytes, secondStart + 1, 4).int
        val dropped = bytes.copyOfRange(0, secondStart) + bytes.copyOfRange(third, bytes.size)
        for (damaged in listOf(dropped, bytes.copyOf(secondStart), bytes.copyOf(third), bytes.copyOf(third + 5)))
            assertEquals("WRONG_PASSWORD_OR_DAMAGED", reason { restore(damaged) })
    }

    @Test fun backupRejectsWrongPasswordTamperingAndTruncation() {
        val bytes = backup()
        assertEquals("WRONG_PASSWORD_OR_DAMAGED", reason { restore(bytes, "correct horsf".toCharArray()) })
        assertEquals("WRONG_PASSWORD_OR_DAMAGED", reason { restore(bytes, CharArray(0)) })
        // iterations low byte, salt, nonce prefix, last flag, length, ciphertext, tag
        for (position in listOf(8, 10, 30, 33, 36, 40, bytes.size / 2, bytes.lastIndex)) {
            val flipped = bytes.copyOf().apply { this[position] = (this[position].toInt() xor 1).toByte() }
            assertEquals("flip at $position", "WRONG_PASSWORD_OR_DAMAGED", reason { restore(flipped) })
        }
        for (size in listOf(33, 34, 38, 100, bytes.size - 1))
            assertEquals("truncated to $size", "WRONG_PASSWORD_OR_DAMAGED", reason { restore(bytes.copyOf(size)) })
        assertEquals("WRONG_PASSWORD_OR_DAMAGED", reason { restore(bytes + byteArrayOf(0)) })
        assertEquals("WRONG_PASSWORD_OR_DAMAGED", reason { restore(bytes + backup(emptyList())) })
    }

    @Test fun recognisesOnlyBackups() {
        val random = ByteArray(4096).also { java.util.Random(1).nextBytes(it) }
        val bytes = backup(emptyList())
        for (other in listOf(random, byteArrayOf(), "CHB".toByteArray(), bytes.copyOf(20), export(Format.JSON)))
            assertEquals("NOT_A_BACKUP", reason { restore(other) })
        for (version in listOf(0, 5, 127)) assertEquals("UNSUPPORTED_VERSION", reason { restore(bytes.copyOf().apply { this[4] = version.toByte() }) })
        // Relabelling a text backup as one with images, or with sensitive text, changes what every chunk is checked against.
        for (version in 2..4) assertEquals("WRONG_PASSWORD_OR_DAMAGED", reason { restore(bytes.copyOf().apply { this[4] = version.toByte() }) })
        for (iterations in listOf(0, 9_999, 10_000_001, -1)) {
            val patched = bytes.copyOf().also { ByteBuffer.wrap(it, 5, 4).putInt(iterations) }
            assertEquals("NOT_A_BACKUP", reason { restore(patched) })
        }
        assertTrue(BackupCodec.isBackup(bytes)); assertTrue(BackupCodec.isBackup("CHBK".toByteArray()))
        for (other in listOf(random, byteArrayOf(), "CHB".toByteArray(), "chbk".toByteArray(), export(Format.JSON)))
            assertFalse(BackupCodec.isBackup(other))
        assertTrue(BackupCodec.EXTENSION == "chbackup" && BackupCodec.MIME == "application/octet-stream")
    }

    @Test fun encryptRejectsShortPassword() {
        try { BackupCodec.encrypt(tricky, "1234567".toCharArray(), ByteArrayOutputStream(), now, iterations = 10_000); fail() }
        catch (_: IllegalArgumentException) {}
    }

    @Test fun newBackupsUseTheStrongerKeyAndOlderOnesStillOpen() {
        assertEquals(600_000, BackupCodec.DEFAULT_ITERATIONS)
        val strong = ByteArrayOutputStream().also { BackupCodec.encrypt(texts("a"), password, it, now) }.toByteArray()
        assertEquals(600_000, ByteBuffer.wrap(strong, 5, 4).int)
        assertEquals("a", restore(strong).single().text)
        val older = ByteArrayOutputStream().also { BackupCodec.encrypt(texts("b"), password, it, now, iterations = 210_000) }.toByteArray()
        assertEquals("b", restore(older).single().text)
    }

    @Test fun csvCellsAreSpreadsheetSafeAndReadBackExactly() {
        val risky = listOf("=1+1", "+44 20 7946 0958", "-5", "@name", "\t=tab", "\r=cr", "'=already", "''+twice", "'plain quote", "= ",
            "=HYPERLINK(\"http://x\",\"y\")", "-", "+", "normal", "' ", "'", " =not first", "'''", "'-'", "@", "=\r\n+multi\n-line")
            .mapIndexed { i, text -> ExportEntry(text, now - i, i % 2 == 0, if (i % 3 == 0) "=title $i" else null, if (i % 4 == 1) "+folder" else null) }
        val bytes = export(Format.CSV, risky)
        val rows = parseCsv(String(bytes, 3, bytes.size - 3, Charsets.UTF_8))
        assertEquals(risky.size + 1, rows.size)
        // No cell a spreadsheet could run as a formula.
        for (row in rows.drop(1)) for (cell in row) assertFalse(cell, cell.isNotEmpty() && cell[0] in "=+-@\t\r")
        assertEquals(risky, readAny(bytes))
        // Another app's CSV is not ours to rewrite.
        assertEquals(texts("'=kept", "=also kept"), readAny("text\n'=kept\n=also kept\n"))
    }

    private fun image(seed: Int, size: Int) = ByteArray(size) { (it * 31 + seed).toByte() }
    private fun backupWithImages(entries: List<ExportEntry>, images: List<Pair<Long, ByteArray>>) =
        ByteArrayOutputStream().also { BackupCodec.encrypt(entries, password, it, now, iterations = 10_000,
            images = images.map { (time, bytes) -> BackupImage(time) { ByteArrayInputStream(bytes) } }) }.toByteArray()

    @Test fun backupCarriesImages() {
        val pictures = listOf(now to image(1, 5), now - 5 to image(2, (2 shl 20) + 77), now - 9 to image(3, 1 shl 16), now - 10 to ByteArray(0))
        val bytes = backupWithImages(tricky, pictures)
        assertEquals(2, bytes[4].toInt()) // the second version is written only when there are images
        assertEquals(1, backup()[4].toInt())
        assertEquals(tricky, restore(bytes))
        val opened = BackupCodec.open(ByteArrayInputStream(bytes), password)
        assertEquals(tricky, opened.entries); assertEquals(4, opened.imageCount)
        val read = ArrayList<Pair<Long, ByteArray>>()
        opened.images { time, stream -> read += time to stream.readBytes() }
        assertEquals(pictures.map { it.first }, read.map { it.first })
        pictures.zip(read).forEach { (written, back) -> assertArrayEquals(written.second, back.second) }
        opened.images { _, _ -> fail() } // read once
        // A reader that stops early still finds the next image in the right place.
        val partial = ArrayList<Int>()
        BackupCodec.open(ByteArrayInputStream(bytes), password).images { _, stream -> partial += stream.read(ByteArray(3)) }
        assertEquals(listOf(3, 3, 3, -1), partial)
        val imagesOnly = BackupCodec.open(ByteArrayInputStream(backupWithImages(emptyList(), pictures.take(1))), password)
        assertEquals(0, imagesOnly.entries.size); assertEquals(1, imagesOnly.imageCount)
        assertFalse(String(bytes, Charsets.ISO_8859_1).contains("plain"))
    }

    @Test fun unreadableImageDoesNotSpoilTheBackup() {
        val cut = object : java.io.InputStream() { var served = 0; override fun read(): Int = if (served++ < 10) 7 else throw java.io.IOException("cut") }
        var whole = -1
        val bytes = ByteArrayOutputStream().also { whole = BackupCodec.encrypt(texts("a"), password, it, now, iterations = 10_000, images = listOf(
            BackupImage(1) { throw java.io.IOException("gone") }, BackupImage(2) { cut }, BackupImage(3) { ByteArrayInputStream(image(4, 100)) })) }.toByteArray()
        assertEquals(1, whole) // the caller is told that only one of the three went in
        val results = ArrayList<String>()
        val opened = BackupCodec.open(ByteArrayInputStream(bytes), password)
        assertEquals("a", opened.entries.single().text)
        opened.images { time, stream -> results += try { "$time:${stream.readBytes().size}" } catch (e: BackupException) { "$time:${e.reason}" } }
        assertEquals(listOf("1:IMAGE_UNREADABLE", "2:IMAGE_UNREADABLE", "3:100"), results)
    }

    @Test fun damagedImageBackupIsRejected() {
        val bytes = backupWithImages(texts("a"), listOf(now to image(1, 3 shl 20)))
        val flipped = bytes.copyOf().also { it[it.size - 100] = (it[it.size - 100] + 1).toByte() }
        val opened = BackupCodec.open(ByteArrayInputStream(flipped), password)
        assertEquals("a", opened.entries.single().text) // the first chunk is intact; the damage is found when its chunk is read
        assertEquals("WRONG_PASSWORD_OR_DAMAGED", reason { opened.images { _, stream -> stream.readBytes() } })
        // A reader that gives up quietly, as the image store does, must not hide the damage from the restore.
        val again = BackupCodec.open(ByteArrayInputStream(flipped), password)
        assertEquals("WRONG_PASSWORD_OR_DAMAGED", reason { again.images { _, stream -> try { stream.readBytes() } catch (_: java.io.IOException) { } } })
        assertEquals("WRONG_PASSWORD_OR_DAMAGED", reason { BackupCodec.open(ByteArrayInputStream(bytes.copyOf(bytes.size - 50)), password).images { _, stream -> stream.readBytes() } })
        assertEquals("WRONG_PASSWORD_OR_DAMAGED", reason { BackupCodec.open(ByteArrayInputStream(bytes + 0), password).images { _, stream -> stream.readBytes() } })
        assertEquals("WRONG_PASSWORD_OR_DAMAGED", reason { BackupCodec.open(ByteArrayInputStream(bytes), "wrong password".toCharArray()) })
    }

    @Test fun sealedSizeIsKnownFromTheFileLength() {
        val key = javax.crypto.spec.SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")
        val header = ByteArray(13) { 9 }
        for (size in listOf(0, 1, (1 shl 20) - 1, 1 shl 20, (1 shl 20) + 1, 3 shl 20)) {
            val out = ByteArrayOutputStream().also { it.write(header) }
            ChunkSealer(out, key, header, Long.MAX_VALUE).apply { write(image(size, size)); finish() }
            assertEquals(size.toLong(), ChunkSealer.plainSize(out.size().toLong(), header.size))
            val stored = out.toByteArray()
            val back = ChunkOpener(java.io.DataInputStream(ByteArrayInputStream(stored, header.size, stored.size - header.size)), key, header, Long.MAX_VALUE).readBytes()
            assertArrayEquals(image(size, size), back)
        }
        assertEquals("TOO_LARGE", reason { ChunkSealer(ByteArrayOutputStream(), key, header, 4).write(ByteArray(5)) })
    }
}

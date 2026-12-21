package app.klipino

import app.klipino.client.ImageStore
import app.klipino.core.*
import app.klipino.core.HistoryExport.Format
import app.klipino.ui.AutoBackup
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime
import java.time.ZoneOffset

/**
 * Files written before the app was renamed from ClipHistory to Klipino must open exactly as before.
 * The files in resources/compat were written by the code of commit 160c704 (ClipHistory 1.5.0-dev), and the
 * expected-*.txt files hold what that code read back from them.
 */
class FormatCompatibilityTest {
    private val zone = ZoneOffset.ofHours(3)
    private val now = OffsetDateTime.of(2026, 12, 14, 1, 23, 45, 678_000_000, zone).toInstant().toEpochMilli()
    private val password = "correct horse".toCharArray()
    private class Memory(var bytes: ByteArray = byteArrayOf()) : Slot {
        override fun read() = bytes.copyOf()
        override fun writeAndSync(bytes: ByteArray) { this.bytes = bytes.copyOf() }
    }

    private fun fixture(name: String): ByteArray =
        javaClass.getResourceAsStream("/compat/$name")?.use { it.readBytes() } ?: throw AssertionError("missing fixture $name")
    private fun expected(name: String): List<ExportEntry> = String(fixture(name), Charsets.UTF_8).split("\n").map { line ->
        val f = line.split(" | ").map { it.replace("\\r", "\r").replace("\\n", "\n") }
        assertEquals(line, 5, f.size)
        ExportEntry(f[0], f[1].toLong(), f[2].toBooleanStrict(), f[3].takeIf { it != "null" }, f[4].takeIf { it != "null" })
    }
    private fun readAny(bytes: ByteArray) = HistoryExport.readAny(ByteArrayInputStream(bytes), 1_000_000, zone)

    @Test fun backupWrittenBeforeTheRenameRestores() {
        val entries = expected("expected-entries.txt")
        assertEquals(4, entries.size)
        assertEquals(entries, BackupCodec.decrypt(ByteArrayInputStream(fixture("backup-v1.chbackup")), password))
        try { BackupCodec.decrypt(ByteArrayInputStream(fixture("backup-v1.chbackup")), "wrong horse".toCharArray()); fail("Wrong password accepted") }
        catch (e: BackupException) { assertEquals("WRONG_PASSWORD_OR_DAMAGED", e.reason) }
        // Files from before backups carried settings restore none.
        BackupCodec.open(ByteArrayInputStream(fixture("backup-v1.chbackup")), password).use { assertNull(it.settings) }
    }

    @Test fun backupWithImagesWrittenBeforeTheRenameRestores() {
        val images = ArrayList<Pair<Long, ByteArray>>()
        val opened = BackupCodec.open(ByteArrayInputStream(fixture("backup-v2-images.chbackup")), password)
        opened.use { backup ->
            assertEquals(expected("expected-entries.txt"), backup.entries)
            assertEquals(2, backup.imageCount)
            assertNull(backup.settings)
            backup.images { time, bytes -> images += time to bytes.readBytes() }
        }
        assertEquals(listOf(now - 5, now - 6), images.map { it.first })
        assertArrayEquals(ByteArray(70_000) { (it * 31).toByte() }, images[0].second)
        assertArrayEquals("tiny image bytes".toByteArray(), images[1].second)
    }

    /** backup-v4-sensitive.chbackup was written by the first code with sensitive text and settings in backups (format version 4). */
    @Test fun backupWithSensitiveTextAndSettingsRestores() {
        val bytes = fixture("backup-v4-sensitive.chbackup")
        assertEquals(4, bytes[4].toInt())
        val at = OffsetDateTime.of(2026, 12, 20, 16, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
        val images = ArrayList<Pair<Long, ByteArray>>()
        BackupCodec.open(ByteArrayInputStream(bytes), password).use { backup ->
            assertEquals(listOf(
                ExportEntry("Meeting moved to 3 pm, room 2", at - 60_000, false, null, "Work"),
                ExportEntry("correct-staple-42", at - 120_000, false, sensitive = true, expires = at + 300_000),
                ExportEntry("Spare key is with the neighbours at number 9", at - 180_000, true, "Key"),
                ExportEntry("4111 2222 3333 4444", at - 240_000, false, sensitive = true)), backup.entries)
            assertEquals(at, backup.exportedAt)
            assertEquals(BackupSettings(
                HistorySettings(limit = 5_000, duplicateMode = 1, captureSensitive = true, autoDeleteSensitive = true, sensitiveMinutes = 30,
                    maxAgeDays = 90, storageMb = 0, cleanFlags = 1, excludedApps = listOf("com.example.bank")),
                mapOf("mode" to "dark", "quick_lines" to "3", "motion" to false), imageLimit = 50, imageQuality = "ORIGINAL",
                recorderAlerts = true, folderOrder = listOf("Work"), autoBackup = true), backup.settings)
            assertEquals(1, backup.imageCount)
            backup.images { time, input -> images += time to input.readBytes() }
        }
        assertEquals(at - 5, images.single().first)
        assertArrayEquals("tiny image bytes".toByteArray(), images.single().second)
        // Restored a minute later, the deadline keeps its wall time, so four minutes are left; an entry without one stays without.
        val items = HistoryExport.importItems(BackupCodec.open(ByteArrayInputStream(bytes), password).use { it.entries }, at + 60_000, at)
        assertEquals(listOf(0L, at + 300_000, 0L, 0L), items.map { it.deadline })
        assertEquals(listOf(false, true, false, true), items.map { it.sensitive })
    }

    @Test fun exportsWrittenBeforeTheRenameImport() {
        assertTrue(String(fixture("export.txt"), Charsets.UTF_8).startsWith("ClipHistory export · "))
        assertEquals(expected("expected-text-export-entries.txt"), readAny(fixture("export.txt")))
        assertEquals(expected("expected-entries.txt"), readAny(fixture("export.json")))
        assertEquals(expected("expected-entries.txt"), readAny(fixture("export.csv")))
        assertEquals(expected("expected-entries.txt"), HistoryExport.readJson(ByteArrayInputStream(fixture("export.json"))))
    }

    @Test fun newExportsUseTheNewNameAndKeepTheirFormat() {
        val entries = expected("expected-entries.txt")
        fun export(format: Format) = ByteArrayOutputStream().also { HistoryExport.write(format, entries, it, now, zone) }.toByteArray()
        val text = export(Format.TEXT)
        assertTrue(String(text, Charsets.UTF_8).startsWith("Klipino export · 2026-12-14 01:23 · 4 entries\n\n"))
        assertEquals(expected("expected-text-export-entries.txt"), readAny(text))
        // The rest of a text export is unchanged: only its first two words differ from the old one.
        assertEquals(String(fixture("export.txt"), Charsets.UTF_8).removePrefix("ClipHistory export"), String(text, Charsets.UTF_8).removePrefix("Klipino export"))
        // JSON and CSV exports are byte for byte what the code before the rename wrote.
        assertArrayEquals(fixture("export.json"), export(Format.JSON))
        assertArrayEquals(fixture("export.csv"), export(Format.CSV))
        assertEquals("Klipino-2026-12-14-0123.txt", HistoryExport.fileName(Format.TEXT, now, zone))
        assertEquals("Klipino-backup-2026-12-14-0123.chbackup", BackupCodec.fileName(now, zone))
    }

    @Test fun storedHistoryWrittenBeforeTheRenameOpens() {
        val memory = Memory(fixture("slot-v2.bin"))
        val slot = EncryptedSlot(memory, ByteArray(32) { it.toByte() }, ByteArray(16) { (it + 50).toByte() }, "app.cliphistory", 0)
        assertArrayEquals(fixture("slot-v2.plain"), slot.read())
        assertEquals("slot text کوردی 🙂", SnapshotCodec.decode(slot.read()).entries.first().text)
    }

    @Test fun formatConstantsKeepTheFormerName() {
        assertEquals("ClipHistory images", ImageStore.KEY_LABEL)
        assertEquals("chbackup", BackupCodec.EXTENSION)
        assertTrue(String(fixture("export.json"), Charsets.UTF_8).startsWith("{\"format\":\"cliphistory-export\",\"version\":1,"))
        assertArrayEquals("CHBK".toByteArray(), fixture("backup-v1.chbackup").copyOf(4))
        assertArrayEquals("CLE1".toByteArray(), fixture("slot-v2.bin").copyOf(4))
    }

    @Test fun automaticBackupFileName() {
        assertEquals("Klipino-auto-2026-12-14-0123.chbackup", AutoBackup.fileName(now, zone))
    }
}

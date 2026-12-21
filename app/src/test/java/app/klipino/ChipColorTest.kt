package app.klipino

import app.klipino.core.*
import app.klipino.core.HistoryExport.Format
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.OffsetDateTime
import java.time.ZoneOffset

/** The colours of the chips under the search field: how they are drawn, kept, backed up and restored. */
class ChipColorTest {
    private val zone = ZoneOffset.ofHours(3)
    private val now = OffsetDateTime.of(2026, 12, 17, 9, 30, 0, 0, zone).toInstant().toEpochMilli()
    private val password = "correct horse".toCharArray()
    private val entries = listOf(
        ExportEntry("Train to Porto, coach 4", now, false, folder = "Travel"),
        ExportEntry("Milk, oats, coffee", now - 1_000, true, "List", "Shopping"),
        ExportEntry("Quarterly figures", now - 2_000, false, folder = "work"),
        ExportEntry("Loose text", now - 3_000, false))
    private val colors = ChipColorSet("#3D7BD9", "#D6B23A", linkedMapOf("Travel" to "#2E9A93", "Work" to "#123ABC"))

    /** Every seed the palette offers, a sweep of the RGB cube and a sweep of the custom picker. */
    private fun seeds(): List<String> {
        val cube = (0..255 step 17).flatMap { r -> (0..255 step 17).flatMap { g -> (0..255 step 17).map { b -> "#%02X%02X%02X".format(r, g, b) } } }
        val custom = (0 until 360 step 5).flatMap { h -> (0..10).map { ChipColor.custom(h.toDouble(), it / 10.0) } }
        return ChipColor.PALETTE.map { it.second } + cube + custom
    }

    @Test fun everyLabelReadsInBothThemesAndBothStates() {
        var worst = 21.0
        for (seed in seeds()) for (dark in listOf(false, true)) {
            val t = ChipColor.tones(seed, dark)
            val plain = ChipColor.contrast(t.fill, t.label); val chosen = ChipColor.contrast(t.chosenFill, t.chosenLabel)
            assertTrue("$seed dark=$dark unchosen label $plain", plain >= 4.5)
            assertTrue("$seed dark=$dark chosen label $chosen", chosen >= 4.5)
            // The chosen chip stands apart from an unchosen one of the same colour as a control does from its surroundings (3:1).
            val apart = ChipColor.contrast(t.fill, t.chosenFill)
            assertTrue("$seed dark=$dark chosen against unchosen $apart", apart >= 3.0)
            worst = minOf(worst, plain, chosen)
        }
        assertTrue("worst $worst", worst >= 6.0)
    }

    @Test fun chosenChipIsStrongInLightAndPaleInDarkLikeTheAppsGreen() {
        for ((_, seed) in ChipColor.PALETTE) {
            val light = ChipColor.tones(seed, false); val dark = ChipColor.tones(seed, true)
            assertTrue(ChipColor.luminance(light.chosenFill) < ChipColor.luminance(light.fill))
            assertEquals(0xFFFFFFFF.toInt(), light.chosenLabel)
            assertTrue(ChipColor.luminance(dark.chosenFill) > ChipColor.luminance(dark.fill))
        }
        // The palette's colours differ from each other on the chosen chip in both themes.
        for (dark in listOf(false, true)) assertEquals(ChipColor.PALETTE.size, ChipColor.PALETTE.map { ChipColor.tones(it.second, dark).chosenFill }.toSet().size)
    }

    @Test fun palettePairsAreFixed() {
        // What the README, the website copy and the tests on the phones describe. A change here is a change of the design.
        fun row(seed: String, dark: Boolean) = ChipColor.tones(seed, dark).let { listOf(it.fill, it.label, it.chosenFill, it.chosenLabel).joinToString(" ") { c -> ChipColor.hex(c) } }
        assertEquals("#DAE8FF #1A417D #295EAE #FFFFFF", row("#3D7BD9", false))
        assertEquals("#2C3D56 #C4DCFF #98C1FF #162235", row("#3D7BD9", true))
    }

    @Test fun onlyAColourIsKept() {
        assertEquals("#C8443C", ChipColor.valid("#c8443c"))
        assertEquals("#C8443C", ChipColor.valid(" #C8443C "))
        for (bad in listOf(null, "", "red", "#12345", "#1234567", "#GGGGGG", "C8443C", "#C8443C;")) assertNull(bad, ChipColor.valid(bad))
        assertEquals("blue", ChipColor.name("#3d7bd9"))
        assertNull(ChipColor.name("#3D7BDA"))
        assertNull(ChipColor.name(null))
    }

    @Test fun customColourComesBackToItsSliders() {
        for (h in 0 until 360 step 15) for (i in listOf(0.3, 0.6, 1.0)) {
            val (hue, intensity) = ChipColor.hueAndIntensity(ChipColor.custom(h.toDouble(), i))
            val off = minOf(kotlin.math.abs(hue - h), 360 - kotlin.math.abs(hue - h))
            assertTrue("hue $h at $i came back as $hue", off <= 3.0)
            assertEquals("intensity of hue $h", i, intensity, 0.08)
        }
        assertEquals(0.0, ChipColor.hueAndIntensity(ChipColor.custom(120.0, 0.0)).second, 0.01)
        assertEquals(ChipColor.custom(10.0, 0.5), ChipColor.custom(370.0, 0.5))
    }

    @Test fun keptColoursRoundTripThroughABackupAndRestore() {
        // Kept as the app keeps them: by key, a folder without regard to capitals.
        val phone = hashMapOf(ChipColorSet.ALL to "#3D7BD9", ChipColorSet.PINNED to "#D6B23A",
            ChipColorSet.folderKey("Travel") to "#2E9A93", ChipColorSet.folderKey("WORK") to "#123ABC", ChipColorSet.folderKey("Gone") to "#808080")
        val set = ChipColorSet.of(phone::get, entries.mapNotNull { it.folder })
        // A folder that no entry is in does not travel; one in two spellings travels once.
        assertEquals(ChipColorSet("#3D7BD9", "#D6B23A", mapOf("Travel" to "#2E9A93", "work" to "#123ABC")), set)
        val file = ByteArrayOutputStream().also { BackupCodec.encrypt(entries, password, it, now, iterations = 10_000, colors = set) }.toByteArray()
        val opened = BackupCodec.open(ByteArrayInputStream(file), password)
        assertEquals(entries, opened.entries)
        assertEquals(set, opened.colors)
        // A new phone takes every colour.
        val fresh = HashMap<String, String>()
        fresh.putAll(opened.colors.restoreInto(fresh::get))
        assertEquals(phone - ChipColorSet.folderKey("Gone"), fresh)
        // A phone that has colours keeps them and takes only the missing ones.
        val kept = hashMapOf(ChipColorSet.ALL to "#808080")
        kept.putAll(opened.colors.restoreInto(kept::get))
        assertEquals("#808080", kept[ChipColorSet.ALL])
        assertEquals("#D6B23A", kept[ChipColorSet.PINNED])
        assertEquals("#2E9A93", kept[ChipColorSet.folderKey("travel")])
    }

    @Test fun backupWithImagesCarriesColours() {
        val image = BackupImage(now - 5) { ByteArrayInputStream("tiny image".toByteArray()) }
        val file = ByteArrayOutputStream().also { BackupCodec.encrypt(entries, password, it, now, iterations = 10_000, images = listOf(image), colors = colors) }.toByteArray()
        BackupCodec.open(ByteArrayInputStream(file), password).use { opened ->
            assertEquals(entries, opened.entries)
            assertEquals(colors, opened.colors)
            val read = ArrayList<String>(); opened.images { _, bytes -> read += String(bytes.readBytes()) }
            assertEquals(listOf("tiny image"), read)
        }
    }

    @Test fun backupsWithoutColoursRestoreWithDefaults() {
        // Written before chip colours existed: the fixtures of the compatibility test.
        for (name in listOf("backup-v1.chbackup", "backup-v2-images.chbackup")) {
            val bytes = javaClass.getResourceAsStream("/compat/$name")!!.use { it.readBytes() }
            BackupCodec.open(ByteArrayInputStream(bytes), password).use { opened ->
                assertEquals(4, opened.entries.size)
                assertTrue(name, opened.colors.isEmpty)
                assertTrue(opened.colors.restoreInto { null }.isEmpty())
            }
        }
        val plain = ByteArrayOutputStream().also { BackupCodec.encrypt(entries, password, it, now, iterations = 10_000) }.toByteArray()
        assertTrue(BackupCodec.open(ByteArrayInputStream(plain), password).colors.isEmpty)
    }

    @Test fun exportWithoutColoursIsUnchangedAndWithThemAddsOneField() {
        fun json(set: ChipColorSet) = String(ByteArrayOutputStream().also { HistoryExport.write(Format.JSON, entries, it, now, zone, set) }.toByteArray())
        val before = String(ByteArrayOutputStream().also { HistoryExport.write(Format.JSON, entries, it, now, zone) }.toByteArray())
        assertEquals(before, json(ChipColorSet()))
        val with = json(colors)
        assertEquals(before.removeSuffix("\n]}\n") + "\n],\"chip_colors\":{\"all\":\"#3D7BD9\",\"pinned\":\"#D6B23A\",\"folders\":{\"Travel\":\"#2E9A93\",\"Work\":\"#123ABC\"}}}\n", with)
        // A reader that only knows the entries reads them as before.
        assertEquals(entries, HistoryExport.readJson(ByteArrayInputStream(with.toByteArray())))
        assertEquals(entries to colors, HistoryExport.readJsonWithColors(ByteArrayInputStream(with.toByteArray())))
        assertEquals(entries, HistoryExport.readAny(ByteArrayInputStream(with.toByteArray()), 1_000_000, zone))
        assertEquals("{\"folders\":{\"Travel\":\"#2E9A93\"}}", json(ChipColorSet(folders = mapOf("Travel" to "#2E9A93"))).substringAfter("\"chip_colors\":").removeSuffix("}\n"))
    }

    @Test fun damagedColoursAreLeftOutWithoutFailingTheFile() {
        val head = "{\"format\":\"cliphistory-export\",\"version\":1,\"entries\":[{\"text\":\"a\",\"time\":1,\"pinned\":false}]"
        for (field in listOf("\"chip_colors\":[1,2]", "\"chip_colors\":null", "\"chip_colors\":\"#3D7BD9\"",
                "\"chip_colors\":{\"all\":7,\"pinned\":\"blue\",\"folders\":[\"x\"]}", "\"chip_colors\":{\"folders\":{\"\":\"#3D7BD9\",\"A\":\"#12\",\"B\":null}}")) {
            val (read, set) = HistoryExport.readJsonWithColors(ByteArrayInputStream("$head,$field}".toByteArray()))
            assertEquals(field, listOf(ExportEntry("a", 1, false)), read)
            assertTrue(field, set.isEmpty)
        }
        // Before the entries, with a field it does not know inside.
        val first = "{\"chip_colors\":{\"pinned\":\"#abcdef\",\"folders\":{\"  Ideas \\n \":\"#3d7bd9\",\"Bad\":\"#xyzxyz\"},\"later\":1}," + head.removePrefix("{") + "}"
        val (_, set) = HistoryExport.readJsonWithColors(ByteArrayInputStream(first.toByteArray()))
        assertEquals(ChipColorSet(null, "#ABCDEF", mapOf("Ideas" to "#3D7BD9")), set)
    }
}

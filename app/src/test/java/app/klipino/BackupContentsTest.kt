package app.klipino

import app.klipino.core.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/** What a comprehensive backup holds and how a restore treats it: sensitive text, settings, deadlines and this phone's protections. */
class BackupContentsTest {
    private val password = "correct horse".toCharArray()
    private val minute = 60_000L
    private val wall = 1_800_000_000_000L
    private class Memory : Slot {
        var bytes = byteArrayOf()
        override fun read() = bytes.copyOf()
        override fun writeAndSync(bytes: ByteArray) { this.bytes = bytes.copyOf() }
    }
    private class Clock(var time: HistoryTime = HistoryTime(7, 1_000_000)) : HistoryClock { override fun now() = time }
    private inner class Phone(val clock: Clock = Clock(), var now: Long = wall) {
        val repo = HistoryRepository(Memory(), Memory(), clock, wallMillis = { now })
    }

    private val settings = BackupSettings(
        HistorySettings(limit = 5_000, duplicateMode = 1, captureSensitive = true, autoDeleteSensitive = true, sensitiveMinutes = 30,
            maxAgeDays = 90, storageMb = 32, cleanFlags = 3, excludedApps = listOf("com.example.bank", "com.example.notes")),
        mapOf("mode" to "dark", "app_lock" to true, "lock_after" to "5", "quick_lines" to "3", "motion" to false, "count" to 7, "big" to (1L shl 40), "scale" to 1.5f),
        imageLimit = 50, imageQuality = "HIGH", recorderAlerts = false, folderOrder = listOf("Work", "Home"), autoBackup = true)
    private val entries = listOf(
        ExportEntry("ordinary", wall - 1_000, false),
        ExportEntry("hunter2", wall - 2_000, false, folder = "Private", sensitive = true, expires = wall + 10 * minute),
        ExportEntry("filed", wall - 3_000, true, "Title", "Work"),
        ExportEntry("123 456", wall - 4_000, false, sensitive = true))
    private fun image(seed: Int, size: Int) = ByteArray(size) { (it * 31 + seed).toByte() }

    private fun encrypt(list: List<ExportEntry>, images: List<ByteArray> = emptyList(), with: BackupSettings? = settings) =
        ByteArrayOutputStream().also { BackupCodec.encrypt(list, password, it, wall, iterations = 10_000,
            images = images.mapIndexed { i, bytes -> BackupImage(wall - i) { ByteArrayInputStream(bytes) } }, settings = with) }.toByteArray()

    @Test fun roundTripWithSensitiveTextPicturesAndSettings() {
        val pictures = listOf(image(1, 70_000), image(2, 10))
        val bytes = encrypt(entries, pictures)
        // Sensitive text marks the file as a version older readers refuse, so they never restore a password as ordinary text.
        assertEquals(4, bytes[4].toInt())
        val read = ArrayList<ByteArray>()
        BackupCodec.open(ByteArrayInputStream(bytes), password).use { opened ->
            assertEquals(entries, opened.entries)
            assertEquals(settings, opened.settings)
            assertEquals(wall, opened.exportedAt)
            assertEquals(2, opened.imageCount)
            opened.images { _, input -> read += input.readBytes() }
        }
        assertArrayEquals(pictures[0], read[0]); assertArrayEquals(pictures[1], read[1])
        assertEquals(3, encrypt(entries)[4].toInt())
    }

    @Test fun roundTripWithoutSensitiveTextOrPicturesKeepsTheOlderVersions() {
        val plain = entries.filterNot { it.sensitive }
        val text = encrypt(plain)
        assertEquals(1, text[4].toInt())
        BackupCodec.open(ByteArrayInputStream(text), password).use { assertEquals(plain, it.entries); assertEquals(settings, it.settings) }
        val withImages = encrypt(plain, listOf(image(3, 100)))
        assertEquals(2, withImages[4].toInt())
        BackupCodec.open(ByteArrayInputStream(withImages), password).use { assertEquals(plain, it.entries); assertEquals(1, it.imageCount) }
        // Without settings or sensitive text the export is written exactly as before them.
        val json = String(ByteArrayOutputStream().also { HistoryExport.write(HistoryExport.Format.JSON, plain, it, wall) }.toByteArray())
        assertFalse(json.contains("settings") || json.contains("sensitive") || json.contains("expires"))
    }

    @Test fun backupsBeforeSettingsOpenWithoutThem() {
        // Older files have no settings: a restore then leaves every setting as it is.
        val old = ByteArrayOutputStream().also { BackupCodec.encrypt(entries.filterNot { it.sensitive }, password, it, wall, iterations = 10_000) }.toByteArray()
        BackupCodec.open(ByteArrayInputStream(old), password).use { assertNull(it.settings) }
        val json = """{"format":"cliphistory-export","version":1,"entries":[{"text":"a","time":1,"pinned":false}]}"""
        assertNull(HistoryExport.readJsonWhole(ByteArrayInputStream(json.toByteArray())).settings)
    }

    @Test fun settingsOfDeviceAndMalformedValuesAreLeftOut() {
        // The keys the app keeps for this phone alone today, and kinds a later key may have; a whole word between underscores decides.
        for (key in listOf("mode_told", "welcome_seen", "background_seen", "notifications_asked", "sensitive_hint_hidden", "tile_enabled",
                "background_suggestion", "background_hint_due", "battery_reviewed", "setup_done", "shizuku_mode", "onboarding_step", "autostart_checked"))
            assertFalse(key, BackupSettings.transferable(key))
        for (key in listOf("mode", "app_lock", "hide_sensitive", "exclude_sensitive_search", "backup_sensitive", "quick_position", "welcome",
                "chinted", "reseen_list", "unshown")) assertTrue(key, BackupSettings.transferable(key))
        val parsed = BackupSettings.parse(mapOf(
            "history" to mapOf("limit" to 5_000.0, "duplicate_mode" to 9.0, "sensitive_minutes" to 99_999.0, "storage_mb" to 1.5, "excluded_apps" to listOf("a", 3.0, "", "a")),
            "app" to mapOf("booleans" to mapOf("welcome_seen" to true, "motion" to "no", "qr_code" to false), "ints" to mapOf("n" to 2.5, "m" to 4.0)),
            "folder_order" to listOf("Work", "work", " Home ", 4.0)))!!
        assertEquals(HistorySettings(limit = 5_000, excludedApps = listOf("a")), parsed.history)
        assertEquals(mapOf("qr_code" to false, "m" to 4), parsed.app)
        assertEquals(listOf("Work", "Home"), parsed.folderOrder)
        assertNull(BackupSettings.parse(mapOf("history" to mapOf("limit" to 3.0)))!!.history)
        assertNull(BackupSettings.parse("not settings"))
    }

    @Test fun mergeKeepsEveryProtectionThatIsOnHere() {
        val here = HistorySettings(captureSensitive = false, autoDeleteSensitive = true, sensitiveMinutes = 10, excludedApps = listOf("com.here"))
        val incoming = HistorySettings(limit = 500, captureSensitive = true, autoDeleteSensitive = true, sensitiveMinutes = 60, excludedApps = listOf("com.there", "com.here"))
        val (merged, kept) = incoming.restoredOver(here)
        assertFalse(merged.captureSensitive); assertTrue(merged.autoDeleteSensitive); assertEquals(10, merged.sensitiveMinutes)
        assertEquals(listOf("com.here", "com.there"), merged.excludedApps); assertEquals(500, merged.limit)
        assertEquals(listOf(HistorySettings.KEPT_SKIP, HistorySettings.KEPT_AUTO_DELETE), kept)
        // A protection only the backup has is turned on, with the backup's timer, and a shorter timer always wins.
        val (stricter, none) = HistorySettings(captureSensitive = false, autoDeleteSensitive = true, sensitiveMinutes = 3)
            .restoredOver(HistorySettings(autoDeleteSensitive = true, sensitiveMinutes = 10))
        assertFalse(stricter.captureSensitive); assertEquals(3, stricter.sensitiveMinutes); assertTrue(none.isEmpty())
        assertEquals(5, HistorySettings(autoDeleteSensitive = true, sensitiveMinutes = 5).restoredOver(HistorySettings(autoDeleteSensitive = false)).first.sensitiveMinutes)
        // A union past the recorder's limit keeps every app skipped here.
        val many = (0 until MAX_EXCLUDED_APPS).map { "b$it" }
        assertTrue(HistorySettings(excludedApps = many).restoredOver(HistorySettings(excludedApps = listOf("mine"))).first.excludedApps.let { it.size == MAX_EXCLUDED_APPS && it[0] == "mine" })

        val stored = mapOf<String, Any?>("app_lock" to true, "allow_screenshots" to false, "hide_recents" to true, "hide_sensitive" to true,
            "exclude_sensitive_search" to true, "backup_sensitive" to false, "lock_after" to "1")
        val app = BackupSettings.mergeApp(stored::get, mapOf("app_lock" to false, "allow_screenshots" to true, "hide_recents" to false, "hide_sensitive" to false,
            "exclude_sensitive_search" to false, "backup_sensitive" to true, "lock_after" to "5", "mode" to "dark", "welcome_seen" to true), screenLock = true)
        assertEquals(mapOf("mode" to "dark"), app.write)
        // A shorter "Lock again" here is kept too, and listed.
        assertEquals(BackupSettings.PROTECTIONS.keys.toList() + "lock_after", app.kept)
        // Off here, they take the backup's value; a shorter "Lock again" is taken while App lock is on.
        val open = BackupSettings.mergeApp(mapOf<String, Any?>("app_lock" to true, "lock_after" to "5")::get,
            mapOf("hide_sensitive" to true, "lock_after" to "0", "allow_screenshots" to false), screenLock = true)
        assertEquals(mapOf("hide_sensitive" to true, "lock_after" to "0", "allow_screenshots" to false), open.write)
        // App lock needs a screen lock first: it is not turned on without one, and that is said.
        val noLock = BackupSettings.mergeApp(mapOf<String, Any?>()::get, mapOf("app_lock" to true), screenLock = false)
        assertTrue(noLock.write.isEmpty() && noLock.lockNeedsScreenLock)
        assertEquals(mapOf("app_lock" to true), BackupSettings.mergeApp(mapOf<String, Any?>()::get, mapOf("app_lock" to true), screenLock = true).write)
        // A value equal to this phone's is not written, so a choice not made here (Include sensitive text, off while automatic
        // backups were on before the switch) stays unmade and its one-time notice still comes. A different value is written.
        val same = BackupSettings.mergeApp(mapOf<String, Any?>("backup_sensitive" to false, "mode" to "dark", "app_lock" to true)::get,
            mapOf("backup_sensitive" to false, "mode" to "dark", "app_lock" to true, "welcome" to "once"), screenLock = false)
        assertEquals(mapOf("welcome" to "once"), same.write)
        assertTrue(same.kept.isEmpty()); assertFalse(same.lockNeedsScreenLock)
        assertEquals(mapOf("backup_sensitive" to false), BackupSettings.mergeApp(mapOf<String, Any?>("backup_sensitive" to true)::get,
            mapOf("backup_sensitive" to false), screenLock = true).write)
    }

    @Test fun recorderSettingsRestoreWithoutDeletingAnything() {
        val phone = Phone()
        repeat(30) { phone.repo.addNote("note $it", wall - it * 86_400_000L, pinned = false) }
        phone.repo.capture("secret", wall, sensitive = true)
        phone.repo.setSensitivePolicy(true, true, 10)
        // A lower limit or a shorter "Delete after" would delete entries now: those stay as they are here, and that is said.
        val result = phone.repo.restoreSettings(HistorySettings(limit = 20, duplicateMode = 1, captureSensitive = true, autoDeleteSensitive = false,
            sensitiveMinutes = 60, maxAgeDays = 7, storageMb = 64, cleanFlags = 2, excludedApps = listOf("com.example")))
        assertEquals(31, phone.repo.state.entries.size)
        assertTrue(result.keptLimit && result.keptAge && !result.keptStorage)
        assertEquals(listOf(HistorySettings.KEPT_AUTO_DELETE), result.kept)
        with(phone.repo.state) {
            assertEquals(DEFAULT_LIMIT, limit); assertEquals(0, maxAgeDays); assertEquals(64, storageMb)
            assertEquals(DuplicateMode.CONSECUTIVE_ONLY, duplicateMode); assertEquals(2, cleanFlags); assertEquals(listOf("com.example"), excludedApps)
            assertTrue(autoDeleteSensitive); assertEquals(10, sensitiveMinutes)
        }
        // Limits that delete nothing are taken as they are.
        val roomy = phone.repo.restoreSettings(HistorySettings(limit = 1_000, captureSensitive = true, autoDeleteSensitive = true, sensitiveMinutes = 5, maxAgeDays = 365))
        assertFalse(roomy.keptLimit || roomy.keptAge); assertEquals(1_000, phone.repo.state.limit); assertEquals(365, phone.repo.state.maxAgeDays)
        assertEquals(5, phone.repo.state.sensitiveMinutes)
        // Skip sensitive text from the backup would delete the sensitive text here: this phone's setting stays, and that is said.
        val skip = phone.repo.restoreSettings(HistorySettings(limit = 1_000, captureSensitive = false, maxAgeDays = 365))
        assertTrue(skip.keptSkipOff); assertTrue(phone.repo.state.captureSensitive); assertEquals(1, phone.repo.state.entries.count { it.sensitive })
        // With no sensitive text here it deletes nothing, so it is taken.
        val empty = Phone(); empty.repo.addNote("plain", wall, pinned = false)
        assertFalse(empty.repo.restoreSettings(HistorySettings(captureSensitive = false)).keptSkipOff); assertFalse(empty.repo.state.captureSensitive)
    }

    @Test fun autoDeleteFromABackupNeverGivesThisPhonesSensitiveTextADeadline() {
        val phone = Phone(); phone.repo.setSensitivePolicy(true, false, 5)
        phone.repo.capture("kept for ever", wall, sensitive = true)
        val result = phone.repo.restoreSettings(HistorySettings(captureSensitive = true, autoDeleteSensitive = true, sensitiveMinutes = 5))
        assertTrue(result.keptAutoDeleteOff); assertFalse(phone.repo.state.autoDeleteSensitive)
        assertNull(phone.repo.state.entries.single().expiry)
        phone.clock.time = HistoryTime(7, phone.clock.time.elapsed + 60 * minute)
        assertEquals("kept for ever", phone.repo.search("").single().text)
        // Sensitive text that already has a deadline gets no new one, so turning it on is safe and taken, with the backup's timer.
        val timed = Phone(); timed.repo.setSensitivePolicy(true, false, 5)
        timed.repo.importEntries(listOf(ImportItem("timed", 1, false, sensitive = true, deadline = wall + 10 * minute)), raiseLimit = true)
        val on = timed.repo.restoreSettings(HistorySettings(captureSensitive = true, autoDeleteSensitive = true, sensitiveMinutes = 30))
        assertFalse(on.keptAutoDeleteOff); assertTrue(timed.repo.state.autoDeleteSensitive); assertEquals(30, timed.repo.state.sensitiveMinutes)
    }

    @Test fun restoringOnePerTextKeepsBothLocalNotesWhenTheyHaveTheSameText() {
        val phone = Phone()
        val repo = phone.repo
        repo.setDuplicateMode(DuplicateMode.CONSECUTIVE_ONLY)
        repo.addNote("same", wall - 2, "First", "Home")
        repo.addNote("same", wall - 1, "Second", "Work")
        repo.importEntries(listOf(ImportItem("another", wall, false)), raiseLimit = true, inOrder = true)
        val before = repo.state.entries
        val report = repo.restoreSettings(HistorySettings(duplicateMode = DuplicateMode.UNIQUE_TEXT.value))
        assertEquals(before, repo.state.entries)
        assertEquals(DuplicateMode.CONSECUTIVE_ONLY, repo.state.duplicateMode)
        assertTrue("The retained setting should be reported", report.kept.isNotEmpty())
    }

    @Test fun backupPreservesRepeatedNotesEvenBeforeItsDuplicateSettingIsRestored() {
        val phone = Phone()
        val saved = listOf(ExportEntry("same", wall, true, "Second", "Work"),
            ExportEntry("another", wall - 1, false), ExportEntry("same", wall - 2, false, "First", "Home"))
        val file = BackupCodec.open(ByteArrayInputStream(encrypt(saved)), password)
        val items = HistoryExport.importItems(file.entries, wall, file.exportedAt)
        val result = phone.repo.importEntries(items, raiseLimit = true, inOrder = true)
        phone.repo.restoreSettings(file.settings!!.history!!)
        assertEquals(3, result.added)
        assertEquals(saved, phone.repo.state.entries.map { HistoryExport.exported(it, phone.clock.time, wall) })
        assertEquals(0, phone.repo.importEntries(items, raiseLimit = true, inOrder = true).added)
    }

    @Test fun repeatsInAnotherFolderNeverLeaveAMatchingPlainEntryExposed() {
        for (deadline in listOf(0L, wall - 1)) {
            val repo = Phone().repo
            repo.capture("private", wall - 1)
            val other = ImportItem("other", wall, false, folder = "Work", sensitive = true, deadline = deadline)
            val file = listOf(ImportItem("private", wall, false, sensitive = true, deadline = wall + minute),
                other, other.copy(folder = "Home"))
            val result = repo.importEntries(file, true, inOrder = true)
            val saved = repo.state.entries.filter { it.text == "private" }
            assertEquals(1, saved.size)
            assertTrue(saved.single().sensitive)
            assertNotNull(saved.single().expiry)
            assertEquals(0, repo.importEntries(file, true, inOrder = true).added)
            if (deadline > 0) {
                assertEquals(2, result.expired)
                assertEquals(DuplicateMode.UNIQUE_TEXT, repo.state.duplicateMode)
            }
        }
    }

    @Test fun partialRestoreMatchesEachSavedCopyOnceEvenAtTheSameTime() {
        val repo = Phone().repo
        val first = ImportItem("same", wall, false, folder = "Work")
        val all = listOf(first, first.copy(folder = "Home"), first)
        repo.importEntries(listOf(first), true, inOrder = true)
        val result = repo.importEntries(all, true, inOrder = true)
        assertEquals(2, result.added)
        assertTrue(result.keptRepeats)
        assertEquals(listOf("Work", "Home", "Work"), repo.state.entries.map { it.folder })
        val again = repo.importEntries(all, true, inOrder = true)
        assertEquals(0, again.added)
        assertFalse(again.keptRepeats)
        assertEquals(3, repo.state.entries.size)
        // A single missing copy has its own folder, even when the other copies already exist.
        val extra = listOf(first.copy(folder = "School"))
        assertEquals(1, repo.importEntries(extra, true, inOrder = true).added)
        assertEquals(0, repo.importEntries(extra, true, inOrder = true).added)
    }

    @Test fun anExactMatchCanGainSensitivityAndOnlyShortenItsDeadline() {
        val repo = Phone().repo
        repo.setDuplicateMode(DuplicateMode.CONSECUTIVE_ONLY)
        repo.capture("private", wall)
        val secret = ImportItem("private", wall, false, sensitive = true, deadline = wall + minute)
        repo.importEntries(listOf(secret), true, inOrder = true)
        assertTrue(repo.state.entries.single().sensitive)
        val before = repo.state.entries.single().expiry!!
        repo.importEntries(listOf(secret.copy(deadline = wall + 2 * minute)), true, inOrder = true)
        assertEquals(before, repo.state.entries.single().expiry)
    }

    @Test fun anImportedTimerSurvivesARepeatWhenTheReceivingPhoneHasNoAutomaticTimer() {
        val phone = Phone()
        val repo = phone.repo
        repo.importEntries(listOf(ImportItem("temporary", wall, false, sensitive = true, deadline = wall + minute)),
            raiseLimit = true, inOrder = true)
        val deadline = repo.state.entries.single().expiry!!
        repo.capture("other", wall + 1)
        repo.capture("temporary", wall + 2)
        assertEquals(deadline, repo.search("temporary").single().expiry)
        phone.clock.time = HistoryTime(7, deadline.elapsed)
        assertTrue(repo.search("temporary").isEmpty())
    }

    @Test fun restoringAnInactiveTimerDoesNotUndoIndividualDeadlines() {
        val phone = Phone()
        val repo = phone.repo
        repo.importEntries(listOf(ImportItem("temporary", wall, false, sensitive = true, deadline = wall + minute)), true)
        val deadline = repo.state.entries.single().expiry!!
        repo.restoreSettings(HistorySettings(autoDeleteSensitive = false, sensitiveMinutes = 30))
        assertEquals(deadline, repo.state.entries.single().expiry)
        // Deliberately turning the switch on and then off still cancels the timer.
        repo.setSensitivePolicy(true, true, 30)
        repo.setSensitivePolicy(true, false, 30)
        assertNull(repo.state.entries.single().expiry)
    }

    @Test fun queuedRepeatCannotBringAnExpiredRestoredSecretBack() {
        val phone = Phone()
        val repo = phone.repo
        repo.importEntries(listOf(ImportItem("temporary", wall, false, sensitive = true, deadline = wall + minute)), true)
        val observed = phone.clock.time
        val deadline = repo.state.entries.single().expiry!!
        phone.clock.time = HistoryTime(observed.boot, deadline.elapsed)
        repo.expire()
        // The clipboard event was already waiting for the recorder when the timer fired.
        assertEquals(CaptureResult.SENSITIVE, repo.capture("temporary", wall + 1, sensitive = true,
            capturedAt = observed, inheritedExpiry = deadline))
        assertTrue(repo.state.entries.isEmpty())
    }

    @Test fun restoringTheImageLimitAccountsForExistingAndIncomingPictures() {
        val keep = app.klipino.ui.imageLimitForRestore(current = 20, requested = 10, saved = 10, incoming = 10)
        assertEquals(20, keep)
        assertEquals(app.klipino.ui.ImagesNote.ALL, app.klipino.ui.imagesNote(10, 10, keep))
        assertEquals(10, app.klipino.ui.imageLimitForRestore(20, 10, 3, 7))
        assertEquals(20, app.klipino.ui.imageLimitForRestore(20, 0, 1, 0))
        assertEquals(50, app.klipino.ui.imageLimitForRestore(20, 50, 0, 50))
        assertEquals(0, app.klipino.ui.imageLimitForRestore(0, 50, 0, 20))
    }

    @Test fun restoringAShorterAgeCannotDeleteSavedPictures() {
        val twoDaysAgo = wall - 2 * 86_400_000L
        assertEquals(0, app.klipino.ui.imageSafeAge(0, 1, twoDaysAgo, wall))
        assertEquals(7, app.klipino.ui.imageSafeAge(7, 1, twoDaysAgo, wall))
        assertEquals(7, app.klipino.ui.imageSafeAge(0, 7, twoDaysAgo, wall))
        assertEquals(1, app.klipino.ui.imageSafeAge(0, 1, null, wall))
        assertEquals(0, app.klipino.ui.imageSafeAge(7, 0, twoDaysAgo, wall))
    }

    @Test fun filingKeepsSensitiveRulesAndTheOriginalDeadline() {
        val phone = Phone()
        val repo = phone.repo
        repo.setSensitivePolicy(true, true, 5)
        repo.capture("secret", wall, sensitive = true)
        val secret = repo.state.entries.single()
        repo.capture("ordinary", wall)
        assertEquals(2, repo.moveToFolder(repo.state.entries.map { it.id }, " Work "))
        assertEquals(secret.copy(folder = "Work"), repo.search("secret", folder = "Work").single())
        assertTrue(repo.search("secret", folder = "Work", noSensitive = true).isEmpty())
        assertEquals(0, repo.setPinnedMany(listOf(secret.id), true))
        assertEquals(1, repo.moveToFolder(listOf(secret.id), null))
        assertEquals(secret, repo.search("secret").single())
        assertEquals(1, repo.moveToFolder(listOf(secret.id), "Private"))
        assertEquals(CaptureResult.DUPLICATE, repo.capture("secret", wall + minute))
        assertEquals(secret.copy(folder = "Private"), SnapshotCodec.decode(SnapshotCodec.encode(repo.state)).entries.single { it.sensitive })
        phone.clock.time = HistoryTime(7, secret.expiry!!.elapsed)
        assertEquals(listOf("ordinary"), repo.search("").map { it.text })
        repo.capture("other secret", wall, sensitive = true)
        repo.moveToFolder(listOf(repo.state.entries.first().id), "Work")
        repo.setSensitivePolicy(false, false, 5)
        assertEquals(listOf("ordinary"), repo.search("").map { it.text })
    }

    @Test fun restoringFiledDuplicatesKeepsTheFolderAndTheEarlierSensitiveDeadline() {
        val earlier = ImportItem("secret", wall, false, sensitive = true, deadline = wall + minute)
        val filed = earlier.copy(folder = "Work", deadline = wall + 2 * minute)
        for (pair in listOf(listOf(earlier, filed), listOf(filed, earlier))) for (separate in listOf(false, true)) {
            val phone = Phone()
            for (batch in pair.chunked(if (separate) 1 else 2)) phone.repo.importEntries(batch, false)
            val item = phone.repo.state.entries.single()
            assertTrue(item.sensitive)
            assertEquals("Work", item.folder)
            assertEquals(phone.clock.time.elapsed + minute, item.expiry!!.elapsed)
        }
    }

    @Test fun sensitiveDeadlinesAreKeptAndNeverExtended() {
        val now = HistoryTime(7, 5_000_000)
        // A deadline counts from when the phone started; a file holds the wall time it falls on.
        val entry = Entry(1, wall, "secret", sensitive = true, expiry = Expiry(7, now.elapsed + 3 * minute))
        assertEquals(wall + 3 * minute, HistoryExport.exported(entry, now, wall).expires)
        assertEquals(1L, HistoryExport.exported(entry.copy(expiry = Expiry(6, 1)), now, wall).expires)
        assertEquals(0L, HistoryExport.exported(entry.copy(expiry = null), now, wall).expires)
        // A phone whose clock is behind the backup moves the deadline earlier by as much, never later.
        val file = listOf(ExportEntry("secret", wall, false, sensitive = true, expires = wall + 10 * minute), ExportEntry("plain", 0, true, "T"))
        assertEquals(wall + 10 * minute, HistoryExport.importItems(file, wall + minute, wall)[0].deadline)
        assertEquals(wall + 6 * minute, HistoryExport.importItems(file, wall - 4 * minute, wall)[0].deadline)
        assertEquals(ImportItem("plain", wall - 1, true, "T"), HistoryExport.importItems(file, wall)[1])

        val phone = Phone(); phone.repo.setSensitivePolicy(true, false, 5)
        val result = phone.repo.importEntries(listOf(
            ImportItem("live", 3, false, sensitive = true, deadline = wall + 2 * minute),
            ImportItem("past", 2, false, sensitive = true, deadline = wall - 1),
            ImportItem("forever", 1, false, sensitive = true),
            ImportItem("far", 4, true, "T", "F", sensitive = true, deadline = wall + 1_000_000 * minute)), raiseLimit = true)
        assertEquals(1, result.expired); assertEquals(3, result.added)
        val saved = phone.repo.state.entries.associateBy { it.text }
        assertTrue(saved.values.all { it.sensitive && !it.pinned && it.title == null })
        assertEquals("F", saved.getValue("far").folder)
        assertNull(saved.getValue("live").folder)
        assertEquals(phone.clock.time.elapsed + 2 * minute, saved.getValue("live").expiry!!.elapsed)
        assertNull(saved.getValue("forever").expiry)
        // A deadline further away than the longest timer cannot be real: it is shortened to it.
        assertEquals(phone.clock.time.elapsed + 1440 * minute, saved.getValue("far").expiry!!.elapsed)
        phone.clock.time = HistoryTime(7, phone.clock.time.elapsed + 2 * minute)
        assertNull(phone.repo.search("").firstOrNull { it.text == "live" })

        // With auto-delete on here, this phone's own timer applies when it comes sooner.
        val strict = Phone(); strict.repo.setSensitivePolicy(true, true, 1)
        strict.repo.importEntries(listOf(ImportItem("a", 2, false, sensitive = true, deadline = wall + 10 * minute), ImportItem("b", 1, false, sensitive = true)), raiseLimit = true)
        assertTrue(strict.repo.state.entries.all { it.expiry!!.elapsed == strict.clock.time.elapsed + minute })
        // While sensitive text is skipped here, none comes back.
        val skipping = Phone(); skipping.repo.setSensitivePolicy(false, false, 5)
        val refused = skipping.repo.importEntries(listOf(ImportItem("a", 2, false, sensitive = true), ImportItem("b", 1, false)), raiseLimit = true)
        assertEquals(1, refused.refused); assertEquals(listOf("b"), skipping.repo.state.entries.map { it.text })
        // Without a boot identity no deadline can be kept, so such an entry is not restored rather than kept for ever.
        val unknown = Phone(Clock(HistoryTime(-1, 0))); unknown.repo.setSensitivePolicy(true, false, 5)
        assertEquals(1, unknown.repo.importEntries(listOf(ImportItem("a", 2, false, sensitive = true, deadline = wall + minute)), raiseLimit = true).expired)
    }

    @Test fun restoredSensitiveTextMarksTheSamePlainTextHere() {
        val phone = Phone(); phone.repo.setSensitivePolicy(true, false, 5)
        phone.repo.addNote("same", 5, pinned = false); phone.repo.addNote("kept", 4, pinned = true)
        val result = phone.repo.importEntries(listOf(ImportItem("same", 1, false, sensitive = true, deadline = wall + minute),
            ImportItem("kept", 1, false, sensitive = true)), raiseLimit = true)
        assertEquals(2, result.merged)
        val saved = phone.repo.state.entries.associateBy { it.text }
        assertTrue(saved.getValue("same").sensitive); assertNotNull(saved.getValue("same").expiry)
        // What the owner organised stays as it is, as with a sensitive copy.
        assertFalse(saved.getValue("kept").sensitive); assertTrue(saved.getValue("kept").pinned)
    }

    @Test fun exportCountsFollowTheScopeAndTheSwitch() {
        val history = listOf(Entry(5, 5, "a"), Entry(4, 4, "pw", sensitive = true), Entry(3, 3, "b", pinned = true), Entry(2, 2, "pin", sensitive = true), Entry(1, 1, "c"))
        assertEquals(listOf("a", "b", "c"), HistoryExport.inScope(history, null, false).map { it.text })
        assertEquals(listOf("a", "pw", "b", "pin", "c"), HistoryExport.inScope(history, null, true).map { it.text })
        // Never anything outside the selection, and the order of history is kept.
        assertEquals(listOf("pw", "c"), HistoryExport.inScope(history, listOf(1L, 4L), true).map { it.text })
        assertEquals(listOf("c"), HistoryExport.inScope(history, listOf(1L, 4L), false).map { it.text })
        assertTrue(HistoryExport.inScope(history, listOf(2L, 4L), false).isEmpty())
        // An ordinary export marks included sensitive text, so a later import keeps it sensitive; the text formats stay as they were.
        val list = HistoryExport.inScope(history, null, true).map { HistoryExport.exported(it, HistoryTime(1, 0), wall) }
        val json = ByteArrayOutputStream().also { HistoryExport.write(HistoryExport.Format.JSON, list, it, wall) }.toByteArray()
        assertEquals(list, HistoryExport.readAny(ByteArrayInputStream(json)))
        val csv = String(ByteArrayOutputStream().also { HistoryExport.write(HistoryExport.Format.CSV, list, it, wall) }.toByteArray())
        assertTrue(csv.startsWith("\uFEFFtime,time_ms,pinned,title,folder,text\r\n") && csv.contains("\"pw\""))
    }

    @Test fun backupFileNamesTellTheirTime() {
        val zone = java.time.ZoneOffset.UTC
        val time = java.time.OffsetDateTime.of(2026, 12, 20, 13, 19, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(time, HistoryExport.timeInName("Klipino-backup-2026-12-20-1319.chbackup", zone))
        assertEquals(time, HistoryExport.timeInName("Klipino-auto-2026-12-20-1319 (1).chbackup", zone))
        assertNull(HistoryExport.timeInName("my backup.chbackup", zone))
        assertNull(HistoryExport.timeInName("Klipino-backup-2026-13-40-9999.chbackup", zone))
    }
}

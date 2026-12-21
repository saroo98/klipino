package app.klipino

import app.klipino.core.*
import java.io.IOException
import org.junit.Assert.*
import org.junit.Test

class SensitivePolicyTest {
    private class MemorySlot:Slot {
        var bytes=byteArrayOf()
        var fail=false
        var beforeWrite:(()->Unit)?=null
        override fun read()=bytes.copyOf()
        override fun writeAndSync(bytes:ByteArray) { beforeWrite?.invoke();if(fail)throw IOException("Synthetic write failure");this.bytes=bytes.copyOf() }
    }
    private class Clock(var time:HistoryTime=HistoryTime(7,1000)):HistoryClock { override fun now()=time }
    private class Fixture {
        val clock=Clock();val a=MemorySlot();val b=MemorySlot();val repo=HistoryRepository(a,b,clock)
        fun enable(minutes:Int=5)=repo.setSensitivePolicy(true,true,minutes)
    }
    @Test fun defaultsSaveSensitiveWithItsProtectionsAndKeepNormalWorkflow() {
        val f=Fixture()
        assertTrue(f.repo.state.captureSensitive);assertFalse(f.repo.state.autoDeleteSensitive);assertEquals(5,f.repo.state.sensitiveMinutes)
        assertEquals(CaptureResult.SAVED,f.repo.capture("private",1,true))
        assertEquals(CaptureResult.SAVED,f.repo.capture("ordinary",2))
        assertEquals(listOf("ordinary","private"),f.repo.available.entries.map { it.text })
        val saved=f.repo.available.entries.single { it.text=="private" }
        // Saved by default, still marked and unpinnable, and kept like other copies: there is no timer until the user sets one.
        assertTrue(saved.sensitive);assertNull(saved.expiry)
        assertThrows(StoreException::class.java) { f.repo.setPinned(saved.id,true) }
        f.clock.time=HistoryTime(7,1000+5*60_000L);assertNotNull(f.repo.entry(saved.id))
        // With Auto-delete sensitive text on, it goes after the chosen five minutes.
        f.enable(5);f.clock.time=HistoryTime(7,1000+10*60_000L);assertNull(f.repo.entry(saved.id))
    }
    @Test fun skippingIsTheOptInAndDropsSensitiveText() {
        val f=Fixture()
        f.repo.capture("kept before skipping",1,true)
        f.repo.setSensitivePolicy(false,true,5)
        assertFalse(f.repo.state.captureSensitive)
        // Turning skipping on deletes what was saved, from both slots.
        assertTrue(f.repo.available.entries.none { it.sensitive })
        assertEquals(CaptureResult.SENSITIVE,f.repo.capture("private",2,true))
        assertEquals(CaptureResult.SAVED,f.repo.capture("ordinary",3))
        assertEquals(listOf("ordinary"),f.repo.available.entries.map { it.text })
        for(slot in listOf(f.a,f.b))assertTrue(SnapshotCodec.decode(slot.bytes).entries.none { it.sensitive })
        assertFalse(HistoryRepository(f.a,f.b,f.clock).state.captureSensitive)
    }
    @Test fun textPastDeleteAfterIsHiddenWithoutTheRecorder() {
        val day=86_400_000L
        val entries=listOf(Entry(3,10*day,"new"),Entry(2,8*day,"old"),Entry(1,1*day,"old pinned",pinned=true))
        // One day kept, read at day 10 and a half: only the unpinned text from day 8 is past it.
        assertEquals(listOf("new","old pinned"),Snapshot(entries=entries,maxAgeDays=1).withinAge(10*day+day/2).entries.map { it.text })
        assertEquals(3,Snapshot(entries=entries,maxAgeDays=0).withinAge(100*day).entries.size)
        assertEquals(3,Snapshot(entries=entries,maxAgeDays=30).withinAge(10*day).entries.size)
    }
    @Test fun exactDeadlineHidesAllReadPathsAndCleansBothSlots() {
        val f=Fixture();f.enable(1);f.repo.capture("private",10,true);f.repo.capture("normal",11)
        f.clock.time=HistoryTime(7,60999);assertEquals("private",f.repo.entry(1)?.text)
        f.clock.time=HistoryTime(7,61000)
        assertNull(f.repo.entry(1));assertTrue(f.repo.search("private").isEmpty())
        assertEquals(1,f.repo.available.entries.size);assertTrue(f.repo.expire())
        assertTrue(f.repo.verifyBothDurable());assertEquals(listOf("normal"),f.repo.state.entries.map { it.text })
    }
    @Test fun restartPreservesDeadlineRebootAndUnknownBootWithholdTimedData() {
        val f=Fixture();f.enable();f.repo.capture("private",1,true)
        val restored=HistoryRepository(f.a,f.b,f.clock)
        assertEquals(f.repo.state,restored.state)
        f.clock.time=HistoryTime(8,1);assertNull(restored.entry(1));restored.initialize(true)
        assertTrue(restored.verifyBothDurable());assertTrue(restored.available.entries.isEmpty())
        f.clock.time=HistoryTime(-1,1)
        try { f.repo.capture("another",2,true);fail("Unknown boot accepted") } catch(e:StoreException) { assertEquals("BOOT_IDENTITY_UNAVAILABLE",e.reason) }
    }
    @Test fun wallClockChangesDoNotExtendDeadline() {
        val f=Fixture();f.enable(1);f.repo.capture("private",Long.MAX_VALUE,true)
        f.clock.time=HistoryTime(7,61000);assertNull(f.repo.entry(1))
    }
    @Test fun queuedCaptureKeepsItsOriginalMonotonicDeadline() {
        val f=Fixture();f.enable(1);f.clock.time=HistoryTime(7,40000)
        assertEquals(CaptureResult.SAVED,f.repo.capture("queued",1,true,HistoryTime(7,1000)))
        assertEquals(Expiry(7,61000),f.repo.entry(1)!!.expiry)
        f.clock.time=HistoryTime(7,61000);assertNull(f.repo.entry(1))
    }
    @Test fun queueDelayCannotSaveAnAlreadyExpiredSensitiveEvent() {
        val f=Fixture();f.enable(1);f.clock.time=HistoryTime(7,61000)
        val committed=f.repo.state
        assertEquals(CaptureResult.SENSITIVE,f.repo.capture("expired in queue",1,true,HistoryTime(7,1000)))
        assertEquals(committed,f.repo.state);assertTrue(f.repo.verifyBothDurable())
    }
    @Test fun invalidQueuedCaptureClockIsRejectedWithoutWriting() {
        val f=Fixture();f.enable(1)
        val committed=f.repo.state
        for(time in listOf(HistoryTime(8,1),HistoryTime(-1,1),HistoryTime(7,-1),HistoryTime(7,1001))) {
            try { f.repo.capture("invalid clock",1,true,time);fail("Invalid capture clock accepted") }
            catch(_:StoreException) { }
            assertEquals(committed,f.repo.state)
        }
    }
    @Test fun recopyAndUnmarkedCopyKeepEarliestDeadlineAndClassification() {
        val f=Fixture();f.enable(1);f.repo.capture("private",1,true)
        val original=f.repo.entry(1)!!.expiry
        f.repo.capture("other",2);f.clock.time=HistoryTime(7,40000);f.repo.capture("private",3)
        assertEquals(2,f.repo.available.entries.size)
        assertTrue(f.repo.available.entries.first().sensitive);assertEquals(original,f.repo.available.entries.first().expiry)
        f.clock.time=HistoryTime(7,61000);assertTrue(f.repo.search("private").isEmpty())
    }
    @Test fun delayedUnmarkedRecopyCannotDowngradeAnExpiredSensitiveMatch() {
        val f=Fixture();f.enable(1);f.repo.capture("private",1,true)
        f.repo.capture("ordinary",2)
        f.clock.time=HistoryTime(7,62000)
        assertEquals(CaptureResult.SENSITIVE,f.repo.capture("private",3,false,HistoryTime(7,60000)))
        assertEquals(listOf("ordinary"),f.repo.available.entries.map { it.text })
        assertTrue(f.repo.verifyBothDurable())
    }
    @Test fun delayedUnmarkedRecopyCannotDowngradeExpiredSensitiveUndo() {
        val f=Fixture();f.enable(1);f.repo.capture("private",1,true);f.repo.delete(1)
        f.clock.time=HistoryTime(7,62000)
        assertEquals(CaptureResult.SENSITIVE,f.repo.capture("private",2,false,HistoryTime(7,60000)))
        assertTrue(f.repo.available.entries.isEmpty());assertEquals(0L,f.repo.undoToken)
        assertTrue(f.repo.verifyBothDurable())
    }
    @Test fun queuedObservationKeepsSensitivityAfterAnotherCaptureExpiresTheMatch() {
        val f=Fixture();f.enable(1);f.repo.capture("private",1,true)
        val observed=HistoryTime(7,60000)
        val retained=f.repo.sensitiveEntries
        f.clock.time=HistoryTime(7,62000)
        f.repo.capture("ordinary",2)
        assertTrue(f.repo.state.entries.none { it.sensitive })
        val inherited=sensitiveMatch(retained,"private",observed)!!
        assertEquals(CaptureResult.SENSITIVE,f.repo.capture("private",3,true,observed,inherited.expiry))
        assertEquals(listOf("ordinary"),f.repo.available.entries.map { it.text })
        assertTrue(listOf(f.a,f.b).all { slot -> SnapshotCodec.decode(slot.bytes).entries.none { it.text=="private" } })
    }
    @Test fun observationAfterExpiryDoesNotInheritAnExpiredClassification() {
        val f=Fixture();f.enable(1);f.repo.capture("private",1,true)
        assertNull(sensitiveMatch(f.repo.sensitiveEntries,"private",HistoryTime(7,61000)))
        assertNull(sensitiveMatch(f.repo.sensitiveEntries,"other",HistoryTime(7,1000)))
        assertNull(sensitiveMatch(f.repo.sensitiveEntries,"private",HistoryTime(8,1000)))
    }
    @Test fun confirmedIndefinitePolicyDoesNotReuseAQueuedDeadline() {
        val f=Fixture();f.enable(1);f.repo.capture("private",1,true)
        val deadline=f.repo.entry(1)!!.expiry
        f.repo.setSensitivePolicy(true,false,1)
        assertEquals(CaptureResult.DUPLICATE,f.repo.capture("private",2,true,HistoryTime(7,1000),deadline))
        assertNull(f.repo.entry(1)!!.expiry)
    }
    @Test fun committedSensitivityIsVisibleWhileItsRecoveryMirrorIsWriting() {
        val a=MemorySlot();val b=MemorySlot();val clock=Clock()
        var published=emptyList<Entry>()
        val repo=HistoryRepository(a,b,clock) { published=it }
        repo.setSensitivePolicy(true,true,1)
        var writes=0
        var observed:Entry?=null
        val duringWrite={ if(++writes==2)observed=sensitiveMatch(published,"private",clock.now());Unit }
        a.beforeWrite=duringWrite;b.beforeWrite=duringWrite
        repo.capture("private",1,true)
        assertEquals(Expiry(7,61000),observed?.expiry)
    }
    @Test fun visibleSensitiveCaptureSurvivesAStopWhileItsRecoveryMirrorIsWritten() {
        val f=Fixture();f.enable()
        // The slots as a fresh start would find them if the recorder stopped just as the second copy began.
        var mirror=-1;var writes=0;var found=emptyList<ByteArray>();var visible=emptyList<Entry>()
        listOf(f.a,f.b).forEachIndexed { index,slot -> slot.beforeWrite={ if(++writes==2) { mirror=index;found=listOf(f.a.bytes,f.b.bytes);visible=f.repo.state.entries } } }
        assertEquals(CaptureResult.SAVED,f.repo.capture("private",1,true))
        assertEquals(listOf("private"),visible.map { it.text })
        // Sensitive text is never journaled, so the first copy alone must bring it back: with the mirror
        // still holding the older snapshot, and with the mirror cut short part way through its write.
        val cut=found.toMutableList().also { it[mirror]=listOf(f.a,f.b)[mirror].bytes.let { bytes -> bytes.copyOf(bytes.size/2) } }
        for(slots in listOf(found,cut)) {
            val restored=HistoryRepository(MemorySlot().apply { bytes=slots[0] },MemorySlot().apply { bytes=slots[1] },f.clock)
            assertEquals(visible,restored.state.entries);assertTrue(restored.state.entries.single().sensitive)
            assertEquals(slots===cut,restored.recoveredFromDamagedSlot)
        }
    }
    @Test fun shortenedDeadlineIsVisibleWhileItsRecoveryMirrorIsWriting() {
        val a=MemorySlot();val b=MemorySlot();val clock=Clock()
        var published=emptyList<Entry>()
        val repo=HistoryRepository(a,b,clock) { published=it }
        repo.setSensitivePolicy(true,true,5);repo.capture("private",1,true)
        published=repo.sensitiveEntries
        var writes=0
        var observed:Entry?=null
        val duringWrite={ if(++writes==2)observed=sensitiveMatch(published,"private",clock.now());Unit }
        a.beforeWrite=duringWrite;b.beforeWrite=duringWrite
        repo.setSensitivePolicy(true,true,1)
        assertEquals(Expiry(7,61000),observed?.expiry)
    }
    @Test fun sensitiveCopyOfAPinnedTextLeavesThePinnedEntryAlone() {
        val f=Fixture();f.enable();f.repo.addNote("code",1);f.repo.capture("other",2)
        val before=f.repo.state
        assertEquals(CaptureResult.DUPLICATE,f.repo.capture("code",3,true))
        assertSame(before,f.repo.state)
    }
    @Test fun pinnedCopyBelowASensitiveEntryIsNotCountedAsSensitive() {
        val f=Fixture();f.enable();f.repo.addNote("pinned",1);f.repo.capture("private",2,true)
        assertEquals(CaptureResult.SAVED,f.repo.capture("pinned",3))
        assertEquals(listOf("private","pinned"),f.repo.state.entries.map { it.text })
        // The recorder counts a sensitive save by the entry the copy went to, not by the first one.
        assertEquals("pinned",f.repo.latestCopy?.text);assertFalse(f.repo.latestCopy!!.sensitive)
    }
    @Test fun newlyMarkedConsecutiveDuplicatesAreAllPromoted() {
        val f=Fixture();f.enable();f.repo.setDuplicateMode(DuplicateMode.CONSECUTIVE_ONLY)
        f.repo.capture("same",1);f.repo.capture("different",2);f.repo.capture("same",3)
        assertEquals(CaptureResult.DUPLICATE,f.repo.capture("same",4,true))
        assertTrue(f.repo.state.entries.filter { it.text=="same" }.all { it.sensitive && it.expiry!=null })
        assertTrue(f.repo.verifyBothDurable())
    }
    @Test fun shorterPolicyCanShortenButLongerPolicyCannotExtendActiveDeadline() {
        val f=Fixture();f.enable(5);f.repo.capture("private",1,true)
        f.clock.time=HistoryTime(7,61000);f.repo.setSensitivePolicy(true,true,15)
        assertEquals(301000L,f.repo.entry(1)!!.expiry!!.elapsed)
        f.repo.setSensitivePolicy(true,true,1);assertEquals(121000L,f.repo.entry(1)!!.expiry!!.elapsed)
    }
    @Test fun autoDeleteTransitionsDoNotResurrectExpiredEntries() {
        val f=Fixture();f.enable(1);f.repo.capture("private",1,true)
        f.clock.time=HistoryTime(7,61000);f.repo.setSensitivePolicy(true,false,5)
        assertTrue(f.repo.available.entries.isEmpty())
        f.repo.capture("indefinite",2,true);assertNull(f.repo.entry(2)!!.expiry)
        f.clock.time=HistoryTime(8,1);assertEquals("indefinite",f.repo.entry(2)!!.text)
        f.repo.setSensitivePolicy(true,true,5);assertEquals(300001L,f.repo.entry(2)!!.expiry!!.elapsed)
    }
    @Test fun disableCapturePurgesSensitiveEntriesAndUndoWithoutTouchingNormal() {
        val f=Fixture();f.enable();f.repo.capture("normal",1);f.repo.capture("private",2,true)
        f.repo.delete(2);val token=f.repo.undoToken;f.repo.setSensitivePolicy(false,true,5)
        assertEquals(0L,f.repo.undoToken);assertEquals(listOf("normal"),f.repo.available.entries.map { it.text })
        try { f.repo.undoDelete(token);fail("Purged Undo restored") } catch(e:StoreException) { assertEquals("UNDO_NOT_AVAILABLE",e.reason) }
        assertTrue(f.repo.verifyBothDurable())
    }
    @Test fun expiryPurgesUndoAndHasNoRestoration() {
        val f=Fixture();f.enable(1);f.repo.capture("private",1,true);f.repo.delete(1);val token=f.repo.undoToken
        // Undo closes after 30 seconds, before the one-minute sensitive deadline.
        assertTrue(f.repo.expiryDelay()!! in 25_000L..30_000L)
        f.clock.time=HistoryTime(7,61000);assertEquals(0L,f.repo.undoToken);assertTrue(f.repo.expire());assertNull(f.repo.expiryDelay())
        try { f.repo.undoDelete(token);fail("Expired Undo restored") } catch(e:StoreException) { assertEquals("UNDO_NOT_AVAILABLE",e.reason) }
    }
    @Test fun failedMirrorHidesExpiredDataAndRetriesBothDurableCopies() {
        val f=Fixture();f.enable(1);f.repo.capture("private",1,true)
        f.clock.time=HistoryTime(7,61000);f.b.fail=true
        try { f.repo.expire();fail("Failed mirror acknowledged") } catch(_:IOException) { }
        assertNull(f.repo.entry(1));assertFalse(f.repo.verifyBothDurable())
        f.b.fail=false;assertTrue(f.repo.expire(true));assertTrue(f.repo.verifyBothDurable())
        assertNull(f.repo.expiryDelay())
    }
    @Test fun metadataRoundTripAndTimerBounds() {
        val f=Fixture();f.enable(1440);f.repo.capture("private 🌿",1,true)
        assertEquals(f.repo.state,SnapshotCodec.decode(SnapshotCodec.encode(f.repo.state)))
        for(minutes in listOf(0,1441))try { f.repo.setSensitivePolicy(true,true,minutes);fail("Invalid timer") } catch(_:StoreException) { }
    }
    @Test fun normalCapacityEvictionRemovesSensitiveTextFromBothRecoverySlots() {
        val f=Fixture();f.enable();f.repo.setLimit(20);f.repo.capture("private",1,true)
        (1..20).forEach { f.repo.capture("normal-$it",it.toLong()) }
        assertTrue(f.repo.state.entries.none { it.sensitive });assertTrue(f.repo.verifyBothDurable())
        assertNull(f.repo.expiryDelay())
    }
    @Test fun markingRecapturedTextAlsoPromotesPendingUndo() {
        val f=Fixture();f.enable(1);f.repo.setDuplicateMode(DuplicateMode.CONSECUTIVE_ONLY)
        f.repo.capture("same",1);f.repo.delete(1);val token=f.repo.undoToken
        f.repo.capture("same",2,true);f.repo.undoDelete(token)
        assertTrue(f.repo.state.entries.all { it.sensitive })
        assertEquals(1,f.repo.state.entries.map { it.expiry }.distinct().size)
        f.clock.time=HistoryTime(7,61000);assertTrue(f.repo.available.entries.isEmpty())
    }
    @Test fun sensitiveEntriesNeverTravelAsListPreviews() {
        assertEquals("",listPreview("424242 one-time code","",true))
        assertEquals("",listPreview("424242 one-time code","4242",true))
        assertEquals("ordinary text",listPreview("ordinary text","",false))
    }
    @Test fun expiryTimerWaitsAtMostOneMinuteOfAwakeTime() {
        assertEquals(60_000L,expiryWait(5*60_000L))
        assertEquals(1_500L,expiryWait(1_500L))
        assertEquals(0L,expiryWait(-5L))
    }
    @Test fun deadlinePassedDuringSleepIsPurgedFromBothSlotsOnTheNextTick() {
        val f=Fixture();f.enable(5)
        assertEquals(CaptureResult.SAVED,f.repo.capture("otp 424242",1,true))
        assertEquals(60_000L,expiryWait(f.repo.expiryDelay()!!))
        f.clock.time=HistoryTime(7,1000+8*60*60_000L) // The phone slept for eight hours.
        assertEquals(0L,f.repo.expiryDelay())
        assertTrue(f.repo.expire(retryCleanup=true))
        for(slot in listOf(f.a,f.b))assertFalse(String(slot.bytes,Charsets.ISO_8859_1).contains("424242"))
    }

    @Test fun expiredSensitiveEntryLeavesAPendingUndoWithoutAZeroDeadline() {
        val f=Fixture();f.enable(1);f.repo.capture("private",1,true);f.repo.capture("ordinary",2)
        assertEquals(2,f.repo.deleteMany(listOf(1L,2L)));val token=f.repo.undoToken
        // The sensitive text reaches its deadline while Undo is still open for the ordinary one.
        f.clock.time=HistoryTime(7,61000)
        assertTrue(f.repo.expire())
        // Its deadline went with it. Left behind, it asked for a recheck every instant until Undo closed.
        assertTrue(f.repo.expiryDelay()!! in 25_000L..30_000L)
        assertFalse(f.repo.expire())
        assertEquals(token,f.repo.undoToken)
        f.repo.undoDelete(token)
        assertEquals(listOf("ordinary"),f.repo.available.entries.map { it.text })
    }
    @Test fun aPlainNoteOrShareOfSensitiveTextKeepsItsDeadlineAndStaysSensitive() {
        for(mode in DuplicateMode.values()) {
            val f=Fixture();f.enable();f.repo.setDuplicateMode(mode)
            f.repo.capture("secret",1,true)
            val deadline=f.repo.state.entries.single().expiry!!
            // A share, and a note saved without a pin, title or folder.
            f.repo.addNote("secret",2,pinned=false);f.repo.addNote("secret",3,pinned=false)
            assertTrue(mode.name,f.repo.state.entries.all { it.sensitive && it.expiry==deadline })
            val reopened=HistoryRepository(f.a,f.b,f.clock)
            assertTrue(reopened.state.entries.all { it.sensitive && it.expiry==deadline })
            f.clock.time=HistoryTime(7,deadline.elapsed);f.repo.expire()
            assertTrue(mode.name,f.repo.state.entries.isEmpty())
        }
    }
    @Test fun aPinnedOrLabelledNoteOfSensitiveTextIsKeptAsSaved() {
        for(mode in DuplicateMode.values()) for(note in listOf(Triple(true,null,null),Triple(false,"Mine",null),Triple(false,null,"Work"))) {
            val f=Fixture();f.enable();f.repo.setDuplicateMode(mode)
            f.repo.capture("secret",1,true)
            val id=f.repo.addNote("secret",2,title=note.second,folder=note.third,pinned=note.first)
            val saved=f.repo.state.entries.single { it.id==id }
            assertEquals("$mode $note",Entry(id,2,"secret",pinned=note.first,title=note.second,folder=note.third),saved)
            f.clock.time=HistoryTime(7,10*60_000L);f.repo.expire()
            assertEquals("$mode $note",listOf(saved),f.repo.state.entries)
        }
    }
    @Test fun editingAPlainEntryIntoSensitiveTextMakesItSensitive() {
        for(mode in DuplicateMode.values()) {
            val f=Fixture();f.enable();f.repo.setDuplicateMode(mode)
            val plain=f.repo.addNote("ordinary",1,pinned=false)
            val kept=f.repo.addNote("organised",2,title="Mine",pinned=false)
            f.repo.capture("secret",3,true)
            val deadline=f.repo.state.entries.first { it.sensitive }.expiry!!
            assertTrue(f.repo.edit(plain,"secret"))
            val edited=f.repo.state.entries.single { it.id==plain }
            assertTrue(mode.name,edited.sensitive);assertEquals(deadline,edited.expiry)
            // A titled entry edited into the same text stays as the user saved it.
            assertTrue(f.repo.edit(kept,"secret"))
            assertEquals(Entry(kept,2,"secret",title="Mine"),f.repo.state.entries.single { it.id==kept })
            f.clock.time=HistoryTime(7,deadline.elapsed);f.repo.expire()
            assertEquals(mode.name,listOf(kept),f.repo.state.entries.map { it.id })
        }
    }
    @Test fun editingPlainTextIntoAFiledSecretKeepsItsProtection() {
        val f=Fixture();f.enable()
        val plain=f.repo.addNote("other",1,pinned=false)
        f.repo.capture("secret",2,true)
        val secret=f.repo.state.entries.first()
        f.repo.moveToFolder(listOf(secret.id),"Private")
        assertTrue(f.repo.edit(plain,"secret"))
        val edited=f.repo.state.entries.single()
        assertTrue(edited.sensitive);assertEquals(secret.expiry,edited.expiry);assertEquals("Private",edited.folder)
    }
    @Test fun sharingTheSameTextPreservesItsSensitiveFolder() {
        val f=Fixture();f.enable()
        f.repo.capture("secret",1,true)
        val secret=f.repo.state.entries.single()
        f.repo.moveToFolder(listOf(secret.id),"Private")
        f.repo.addNote("secret",2,pinned=false)
        val saved=f.repo.state.entries.single()
        assertTrue(saved.sensitive);assertEquals(secret.expiry,saved.expiry);assertEquals("Private",saved.folder)
    }
    @Test fun combiningRepeatedSecretsKeepsTheirFolderAndFirstDeadline() {
        val first=Entry(1,1,"secret",true,Expiry(7,60_000),folder="Private")
        val newer=Entry(2,2,"secret",true,Expiry(7,120_000))
        val one=Snapshot(nextId=3,entries=listOf(newer,first)).uniqueProjection().entries.single()
        assertEquals(newer.copy(folder=first.folder,expiry=first.expiry),one)
    }
    @Test fun sensitiveTextWaitingForUndoOrComingBackOfflineStaysSensitive() {
        val f=Fixture();f.enable()
        f.repo.capture("secret",1,true)
        val deadline=f.repo.state.entries.single().expiry!!
        f.repo.delete(f.repo.state.entries.single().id)
        f.repo.addNote("secret",2,pinned=false)
        assertEquals(deadline,f.repo.state.entries.single().expiry)
        // The offline inbox is imported like a restore: plain items take the protection, pinned or labelled ones are kept.
        val g=Fixture();g.enable();g.repo.setDuplicateMode(DuplicateMode.CONSECUTIVE_ONLY)
        g.repo.capture("secret",1,true)
        val gDeadline=g.repo.state.entries.single().expiry!!
        g.repo.importEntries(listOf(ImportItem("secret",6,pinned=false),ImportItem("secret",5,pinned=true,title="T"),ImportItem("secret",4,pinned=false,folder="Work")),raiseLimit=false)
        val imported=g.repo.state.entries.filter { it.timestamp>1 }.sortedByDescending { it.timestamp }
        assertTrue(imported[0].sensitive);assertEquals(gDeadline,imported[0].expiry)
        assertEquals(listOf(false,false),imported.drop(1).map { it.sensitive })
        assertEquals(Entry(imported[1].id,5,"secret",pinned=true,title="T"),imported[1])
        // In one-entry-per-text mode a plain copy in the file gives up the protection when another copy of it is pinned.
        val h=Fixture();h.enable()
        h.repo.capture("secret",1,true);h.repo.delete(h.repo.state.entries.single().id)
        h.repo.importEntries(listOf(ImportItem("secret",6,pinned=false),ImportItem("secret",5,pinned=true)),raiseLimit=false)
        assertEquals(listOf(Triple(false,true,null as Expiry?)),h.repo.state.entries.map { Triple(it.sensitive,it.pinned,it.expiry) })
    }
}

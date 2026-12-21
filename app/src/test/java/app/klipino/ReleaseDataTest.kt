package app.klipino

import app.klipino.core.*
import app.klipino.ui.AutoBackup
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class ReleaseDataTest {
    @Test fun legacyVersionsDecodeAndVersionThreeRoundTrips() {
        // Versions 1 and 2 stored no sensitive choices and keep the timer they always had, also now that a new history starts without it.
        val snapshot=Snapshot(42,100,4,true,listOf(Entry(3,12,"مرحبا 🌿\nnotes"),Entry(1,0,"old text")),autoDeleteSensitive=true)
        val stream=ByteArrayOutputStream()
        DataOutputStream(stream).use { out ->
            out.writeInt(0x434C4831);out.writeInt(1);out.writeLong(42);out.writeInt(100)
            out.writeLong(4);out.writeBoolean(true);out.writeInt(2)
            snapshot.entries.forEach {
                val bytes=it.text.toByteArray(Charsets.UTF_8)
                out.writeLong(it.id);out.writeLong(it.timestamp);out.writeInt(bytes.size);out.write(bytes)
            }
        }
        val body=stream.toByteArray()
        val legacy=body+MessageDigest.getInstance("SHA-256").digest(body)
        assertEquals(snapshot,SnapshotCodec.decode(legacy))
        val versionTwoBody=body.copyOfRange(0,29)+byteArrayOf(0)+body.copyOfRange(29,body.size)
        java.nio.ByteBuffer.wrap(versionTwoBody).putInt(4,2)
        assertEquals(snapshot,SnapshotCodec.decode(versionTwoBody+MessageDigest.getInstance("SHA-256").digest(versionTwoBody)))
        assertEquals(4,java.nio.ByteBuffer.wrap(SnapshotCodec.encode(snapshot)).getInt(4))
        assertEquals(snapshot,SnapshotCodec.decode(SnapshotCodec.encode(snapshot)))
    }
    @Test fun maximumHistorySurvivesRoundTrip() {
        val entries=(500L downTo 1L).map { Entry(it,it,"x".repeat(MAX_TEXT_BYTES)) }
        val snapshot=Snapshot(1,500,501,false,entries,DuplicateMode.CONSECUTIVE_ONLY)
        assertEquals(snapshot,SnapshotCodec.decode(SnapshotCodec.encode(snapshot)))
    }
    @Test fun malformedUtf8WithAValidChecksumIsRejected() {
        val bytes=SnapshotCodec.encode(Snapshot(1,20,2,false,listOf(Entry(1,0,"a"))))
        bytes[bytes.size-33]=0x80.toByte() // Final text byte, before the checksum.
        MessageDigest.getInstance("SHA-256").run { update(bytes,0,bytes.size-32);digest() }.copyInto(bytes,bytes.size-32)
        try { SnapshotCodec.decode(bytes);fail("Malformed UTF-8 accepted") }
        catch(e:StoreException) { assertEquals("MALFORMED_SNAPSHOT",e.reason) }
    }
    @Test fun searchShowsMatchesBeyondTheFirstPreview() {
        val snippet=SearchPreview.snippet("a".repeat(2000)+"Needle"+"z".repeat(400),"needle")
        assertTrue(snippet.contains("Needle"));assertTrue(snippet.startsWith("… "));assertTrue(snippet.length<=180)
    }
    @Test fun previewsDoNotSplitSurrogatePairs() {
        val text="🌿".repeat(1000)+"match"+"🌿".repeat(100)
        for(query in listOf("","match")) {
            val snippet=SearchPreview.snippet(text,query)
            assertTrue(snippet.length<=180)
            assertEquals(snippet,String(snippet.toByteArray(Charsets.UTF_8),Charsets.UTF_8))
        }
    }
    @Test fun shortTextRemainsExact() { assertEquals("one\ntwo",SearchPreview.snippet("one\ntwo","two")) }
    /** A row shows two or three lines of its preview: a match further down must still be in them, and marked. */
    @Test fun aRowShowsTheMatchOfALaterLine() {
        val booking="Your stay at Hotel Miradouro is confirmed.\n\nBooking: LX7K2Q\nCheck-in: Fri 18 Dec, from 15:00\n"+
            "Check-out: Mon 21 Dec, by 11:00\nGuests: 2\n\nQuestions: stay@example.org\nDirections: https://example.org/stay/LX7K2Q"
        val address="Hotel Miradouro\nTravessa do Sol 14\n1100-321 Lisbon, Portugal"
        val long="Notes from the call. "+"Nothing else here. ".repeat(6)+"The code word is needle, and then more words follow."
        for((text,query) in listOf(booking to "example",address to "lisbon",address to "1100",long to "needle",booking.take(150) to "guests")) {
            val shown=SearchPreview.shown(SearchPreview.snippet(text,query),query)
            val first=shown.indexOf(query,ignoreCase=true)
            // On the first line of what is drawn, close enough to its start to fit a narrow phone's first row.
            assertTrue("$query in <$shown>",first in 0..24 && '\n' !in shown.substring(0,first))
            assertTrue(shown.startsWith("… "))
        }
        // The shown part starts with a whole word, on the match's own line.
        assertEquals("… Questions: stay@example.org\nDirections: https://example.org/stay/LX7K2Q",SearchPreview.shown(booking,"example"))
        assertEquals("… The code word is needle, and then more words follow.",SearchPreview.shown(long,"needle").replace(Regex(" …$"),""))
        // A match already in the first lines changes nothing, nor does no search or no match.
        val email="Please send the signed copy to accounts@example.org before Friday, and copy in studio@example.org."
        for((text,query) in listOf(email to "example","one\ntwo" to "two",address to "Travessa",booking to "",booking to "absent",booking to "your"))
            assertEquals(text,SearchPreview.shown(text,query))
    }

    /** The file every 1.4.9 user has: built here byte for byte the way 1.4.9 wrote it. */
    @Test fun versionThreeFromRelease149Decodes() {
        val entries=listOf(Entry(9,5_000,"newest"),Entry(7,4_000,"secret",sensitive=true,expiry=Expiry(3,90_000)),
            Entry(4,3_000,"hidden for good",sensitive=true),Entry(2,1_000,"مرحبا 🌿\nnotes"))
        val texts=entries.map { it.text.toByteArray(Charsets.UTF_8) }
        val bodyLength=40+entries.indices.sumOf { 21+texts[it].size+(if(entries[it].expiry==null)0 else 12) }
        val bytes=ByteArray(bodyLength+32)
        java.nio.ByteBuffer.wrap(bytes).apply {
            putInt(0x434C4831);putInt(3);putLong(77);putInt(250);putLong(10)
            put(1);put(DuplicateMode.CONSECUTIVE_ONLY.value.toByte());putInt(entries.size)
            put(1);put(0);putInt(15)
            entries.forEachIndexed { index,entry ->
                putLong(entry.id);putLong(entry.timestamp)
                put(((if(entry.sensitive)1 else 0) or (if(entry.expiry!=null)2 else 0)).toByte())
                entry.expiry?.let { putInt(it.boot);putLong(it.elapsed) }
                putInt(texts[index].size);put(texts[index])
            }
        }
        MessageDigest.getInstance("SHA-256").run { update(bytes,0,bodyLength);digest() }.copyInto(bytes,bodyLength)
        // Everything 1.4.9 stored comes back; what 1.5.0 added starts at its default.
        val expected=Snapshot(77,250,10,true,entries,DuplicateMode.CONSECUTIVE_ONLY,true,false,15)
        val decoded=SnapshotCodec.decode(bytes)
        assertEquals(expected,decoded)
        assertEquals(0,decoded.maxAgeDays);assertEquals(0,decoded.storageMb);assertEquals(0,decoded.cleanFlags);assertTrue(decoded.excludedApps.isEmpty())
        assertTrue(decoded.entries.none { it.pinned || it.title!=null || it.folder!=null })
        // Saved again it is the current format, and nothing changes on the way.
        assertEquals(expected,SnapshotCodec.decode(SnapshotCodec.encode(decoded)))
    }
    /**
     * A folder of automatic backups in memory: document ids in the order they were made, each with its name, and what this
     * app recorded. [listedAs] is the id the folder lists a document under; [loading] marks a listing still loading.
     */
    private class BackupFolder {
        val files=java.util.Collections.synchronizedList(ArrayList<String>())
        val names=java.util.concurrent.ConcurrentHashMap<String,String>()
        var made=AutoBackup.Made(null,emptyList(),emptyList())
        val deleted=ArrayList<String>()
        var listedAs:(String)->String={ it }
        var loading=false
        var hidden=false
        private var next=0
        fun add(id:String,name:String=id) { names[id]=name;files.add(id) }
        fun recorded()=made.complete.map { it.id }
        /** [killed]: the app dies while it writes, after the file is made: nothing of the run cleans up after it. */
        fun run(digest:String,complete:Boolean=true,stopped:Boolean=false,slow:Long=0,killed:Boolean=false,failing:Boolean=false)=AutoBackup.once(digest,load={ made },store={ made=it },
            list={ AutoBackup.Listing(if(hidden) emptyList() else synchronized(files) { files.map { AutoBackup.Doc(listedAs(it),names.getValue(it)) } },!loading) },
            delete={ listed -> deleted.add(listed);files.removeIf { listedAs(it)==listed } }) { started ->
            if(stopped) null else {
                if(failing) throw Killed()
                Thread.sleep(slow);val id="doc${synchronized(this) { next++ }}";add(id,"Klipino-auto-$id.chbackup")
                started(AutoBackup.Doc(id,names.getValue(id)))
                if(killed) throw Killed()
                AutoBackup.Doc(id,names.getValue(id)) to complete
            }
        }
        class Killed:RuntimeException()
    }
    @Test fun twoAutomaticBackupsStartedTogetherWriteOneFile() {
        // Turning automatic backup on starts two jobs at once. Both find the same history; only one may write it.
        val folder=BackupFolder()
        val start=java.util.concurrent.CountDownLatch(1)
        val jobs=(1..2).map { Thread { start.await();folder.run("same history",slow=200) }.apply { start() } }
        start.countDown();jobs.forEach { it.join(5_000) }
        assertEquals(1,folder.files.size)
        // A later run with the same history writes nothing; a changed one writes again.
        assertEquals(AutoBackup.Outcome.UNCHANGED,folder.run("same history"))
        assertEquals(AutoBackup.Outcome.COMPLETE,folder.run("changed history"))
        assertEquals(2,folder.files.size);assertEquals("changed history",folder.made.digest)
        // A job Android stopped before it began writes nothing and records nothing.
        assertEquals(AutoBackup.Outcome.STOPPED,folder.run("stopped",stopped=true))
        assertEquals(2,folder.files.size);assertEquals("changed history",folder.made.digest)
    }
    @Test fun backupsMissingAnImageNeverPushOutCompleteOnes() {
        val folder=BackupFolder()
        for(day in 1..7)folder.run("day $day")
        val complete=folder.files.toList()
        // An image fails to read for weeks: each day's file is kept apart and replaces the one before; no complete backup goes.
        for(day in 8..20)assertEquals(AutoBackup.Outcome.PARTIAL,folder.run("day 8",complete=false))
        assertEquals(complete+"doc19",folder.files.toList())
        assertEquals("day 7",folder.made.digest)
        // Once the image reads again, a complete backup comes, the incomplete one goes, and seven complete ones are kept.
        assertEquals(AutoBackup.Outcome.COMPLETE,folder.run("day 8"))
        assertEquals(complete.drop(1)+"doc20",folder.files.toList())
        assertEquals(folder.files.toList(),folder.recorded());assertTrue(folder.made.partial.isEmpty())
    }
    @Test fun automaticBackupDeletesOnlyFilesItMade() {
        val folder=BackupFolder()
        // A file named like an automatic backup, but put there by hand or by another phone, is not this app's.
        folder.add("archive","Klipino-auto-2025-archive.chbackup")
        for(day in 1..10)folder.run("day $day")
        assertTrue(folder.files.contains("archive"));assertFalse(folder.deleted.contains("archive"))
        assertEquals(7,folder.recorded().size)
        // A backup moved out of the folder is not deleted elsewhere, and no longer counted.
        val moved=folder.recorded().first();folder.files.remove(moved)
        folder.run("day 11")
        assertFalse(folder.deleted.contains(moved));assertFalse(folder.recorded().contains(moved))
        assertEquals(7,folder.recorded().size)
        // A backup renamed by hand is no longer the app's either.
        val renamed=folder.recorded().first();folder.names[renamed]="keep this.chbackup"
        for(day in 12..20)folder.run("day $day")
        assertTrue(folder.files.contains(renamed));assertFalse(folder.deleted.contains(renamed))
    }
    @Test fun aMissingLatestBackupIsMadeAgain() {
        val folder=BackupFolder()
        folder.run("old");folder.run("latest")
        // The newest backup is moved away while the history stays the same: an older one does not stand in for it.
        folder.files.remove(folder.recorded().last())
        assertEquals(AutoBackup.Outcome.COMPLETE,folder.run("latest"))
        assertEquals(AutoBackup.Outcome.UNCHANGED,folder.run("latest"))
    }
    @Test fun backupsListedUnderOtherIdsAreStillFoundByName() {
        // Some providers list a document under another id than the one they gave when it was made.
        val folder=BackupFolder();folder.listedAs={ "listed-$it" }
        for(day in 1..10)folder.run("day $day")
        assertEquals(AutoBackup.Outcome.UNCHANGED,folder.run("day 10"))
        assertEquals(7,folder.files.size);assertEquals(7,folder.recorded().size)
        assertTrue(folder.deleted.all { it.startsWith("listed-") })
        // Two files of the same name: neither is taken by name, so a copy is never deleted in place of the backup.
        val folder2=BackupFolder();folder2.listedAs={ "listed-$it" }
        folder2.run("day 1");folder2.add("copy",folder2.names.getValue("doc0"))
        for(day in 2..10)folder2.run("day $day")
        assertTrue(folder2.files.contains("copy"));assertTrue(folder2.files.contains("doc0"))
    }
    @Test fun aBackupTheAppNeverFinishedIsDeletedByTheNextRun() {
        val folder=BackupFolder()
        folder.add("archive","Klipino-auto-2025-archive.chbackup")
        folder.run("day 1")
        // The app is killed while it writes: the files it made stay, recorded as unfinished, until a backup is written.
        repeat(3) { assertThrows(BackupFolder.Killed::class.java) { folder.run("day 2",killed=true) } }
        assertEquals(listOf("archive","doc0","doc1","doc2","doc3"),folder.files.toList())
        assertEquals(listOf("doc1","doc2","doc3"),folder.made.unfinished.map { it.id })
        // A run that is stopped, or fails before it writes, deletes none of them: one may be a whole backup whose record was lost.
        assertEquals(AutoBackup.Outcome.STOPPED,folder.run("day 2",stopped=true))
        assertThrows(BackupFolder.Killed::class.java) { folder.run("day 2",failing=true) }
        assertEquals(listOf("archive","doc0","doc1","doc2","doc3"),folder.files.toList())
        assertEquals(AutoBackup.Outcome.COMPLETE,folder.run("day 2"))
        assertEquals(listOf("archive","doc0","doc4"),folder.files.toList())
        assertTrue(folder.made.unfinished.isEmpty());assertEquals(listOf("doc0","doc4"),folder.recorded())
        // A run that finds the history unchanged deletes an unfinished file too, and one the folder no longer lists is forgotten.
        assertThrows(BackupFolder.Killed::class.java) { folder.run("day 3",killed=true) }
        assertEquals(AutoBackup.Outcome.UNCHANGED,folder.run("day 2"))
        assertEquals(listOf("archive","doc0","doc4"),folder.files.toList());assertTrue(folder.made.unfinished.isEmpty())
        assertThrows(BackupFolder.Killed::class.java) { folder.run("day 3",killed=true) }
        folder.files.remove("doc6")
        assertEquals(AutoBackup.Outcome.COMPLETE,folder.run("day 3"))
        assertTrue(folder.made.unfinished.isEmpty());assertFalse(folder.deleted.contains("doc6"))
        // The record of a backup written in full could not be saved: it stays recorded as unfinished. The next backup is
        // written before it goes, so the folder never lacks the newest backup.
        val whole=folder.recorded().last();folder.made=folder.made.copy(complete=folder.made.complete.dropLast(1),unfinished=listOf(folder.made.complete.last()))
        assertThrows(BackupFolder.Killed::class.java) { folder.run("day 4",failing=true) }
        assertTrue(folder.files.contains(whole))
        assertEquals(AutoBackup.Outcome.COMPLETE,folder.run("day 4"))
        assertFalse(folder.files.contains(whole));assertTrue(folder.made.unfinished.isEmpty())
        // Only files this app made were deleted.
        assertTrue(folder.files.contains("archive"))
    }
    @Test fun aLoadingListingForgetsNothing() {
        val folder=BackupFolder()
        for(day in 1..3)folder.run("day $day")
        val before=folder.recorded()
        // The provider is still loading and lists nothing yet: no record is dropped, and no backup is written again.
        folder.hidden=true;folder.loading=true
        assertEquals(AutoBackup.Outcome.UNCHANGED,folder.run("day 3"))
        assertEquals(AutoBackup.Outcome.COMPLETE,folder.run("day 4"))
        assertEquals(before,folder.recorded().take(3))
        // Listed in full again, the old records are found, and the rotation goes on as before.
        folder.hidden=false;folder.loading=false
        for(day in 5..12)folder.run("day $day")
        assertEquals(7,folder.files.size);assertEquals(folder.files.toList(),folder.recorded())
    }
}

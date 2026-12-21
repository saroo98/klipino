package app.klipino.client

import android.content.Context
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import app.klipino.core.*
import app.klipino.daemon.FdAccess
import java.io.File

object PrivateHistory {
    private data class Stamp(val device:Long,val inode:Long,val size:Long,val modified:Long,val modifiedNanos:Long,val changed:Long,val changedNanos:Long)
    private var cachedPath=""
    private var cachedStamps=emptyList<Stamp?>()
    // Softly held: a full history is large, and the app must be able to let it go when it needs the memory for something else.
    @Volatile private var cachedSnapshot=java.lang.ref.SoftReference<Snapshot>(null)
    /**
     * Screens of the app that are started. The process's own importance cannot say whether one can be seen: while the
     * recovery service runs it stays at foreground importance with every screen closed, and Android then never sends
     * the trim that would let a kept history go.
     */
    private val screens=java.util.concurrent.atomic.AtomicInteger()
    private fun stamps(context:Context)=(files(context)+journalFile(context)+LocalInbox.file(context)+File(context.noBackupFilesDir,"history-key.bin")).map { file ->
        if(!file.exists())null else Os.stat(file.absolutePath).let {
            Stamp(it.st_dev,it.st_ino,it.st_size,it.st_mtim.tv_sec,it.st_mtim.tv_nsec,it.st_ctim.tv_sec,it.st_ctim.tv_nsec)
        }
    }
    @Synchronized fun invalidate() { cachedSnapshot.clear();cachedStamps=emptyList();cachedPath="" }
    private fun onScreen()=screens.get()>0
    /**
     * Lets go of the history kept from the last read. Nothing else changes: the next read loads it again.
     * It takes no lock, so the main thread never waits for a read of a large history to finish.
     */
    fun release() { cachedSnapshot.clear() }
    fun screenStarted() { screens.incrementAndGet() }
    /** Once no screen is left the kept history goes, unless the screen is only being rebuilt ([turning], as after a rotation). */
    fun screenStopped(turning:Boolean) { if(screens.decrementAndGet()<=0 && !turning)release() }
    private fun files(context: Context): List<File> = listOf("history-a.bin","history-b.bin").map { File(context.noBackupFilesDir,it) }
    private fun journalFile(context: Context) = File(context.noBackupFilesDir,"history-log.bin")
    /** Moves a journal this app cannot read to history-log.unreadable-<time>.bin, kept until history is cleared. */
    @Synchronized fun setAsideUnreadableJournal(context: Context) {
        val journal=journalFile(context)
        try { journal.readBytes() } catch (_: java.io.IOException) {
            if(journal.exists())journal.renameTo(File(context.noBackupFilesDir,"history-log.unreadable-${System.currentTimeMillis()}.bin"))
        }
    }
    /** Deletes the journals and inboxes that were set aside because they could not be read: nothing of a cleared history stays. */
    fun deleteSetAside(context: Context) {
        context.noBackupFilesDir.listFiles { file -> file.name.matches(Regex("history-(log|inbox)\\.unreadable-\\d+\\.bin")) }?.forEach { it.delete() }
    }
    fun hasHistory(context: Context) = files(context).any { it.exists() && it.length() > 0 }
    /** The caller must establish exclusive ownership before a pending migration writes. */
    @Synchronized fun prepare(context: Context, stopPreviousWriter: () -> Unit): HistoryKeys.Material {
        val existing = if(HistoryKeys.exists(context)) HistoryKeys.load(context) else null
        if(existing != null && !existing.pending) return existing
        stopPreviousWriter()
        val (first,second)=openForDaemon(context)
        val raw=listOf(first,second).map { FramedSlot(FdAccess(it,context.applicationInfo.uid),EncryptedSlot.MAX_ENCRYPTED_BYTES) }
        var encrypted=emptyList<Slot>()
        try {
            val material=existing ?: run {
                if(raw.any { slot -> try { EncryptedSlot.isEncrypted(slot.read()) } catch (_:java.io.IOException) { false } })
                    throw StoreException("HISTORY_KEY_UNAVAILABLE")
                HistoryRepository(raw[0],raw[1]) // Validate legacy data before creating a key.
                HistoryKeys.createPending(context)
            }
            encrypted=raw.mapIndexed { index,slot -> EncryptedSlot(slot,material.bytes,material.storageId,context.packageName,index,true) }
            val repository=HistoryRepository(encrypted[0],encrypted[1],AndroidHistoryClock(context))
            repository.initialize(forceMirror=true)
            if(!repository.verifyBothDurable())throw StoreException("ENCRYPTED_MIGRATION_NOT_VERIFIED")
            val completed=HistoryKeys.complete(context,material)
            invalidate()
            return completed
        } finally {
            (if(encrypted.isEmpty())raw else encrypted).forEach { try { it.close() } catch (_:Exception) {} }
        }
    }
    fun encryptedSlot(context:Context,descriptor:ParcelFileDescriptor,index:Int,material:HistoryKeys.Material=HistoryKeys.load(context)):Slot {
        if(material.pending)throw StoreException("HISTORY_MIGRATION_REQUIRED")
        return EncryptedSlot(FramedSlot(FdAccess(descriptor,context.applicationInfo.uid),EncryptedSlot.MAX_ENCRYPTED_BYTES),
            material.bytes,material.storageId,context.packageName,index)
    }
    fun openForDaemon(context: Context): Pair<ParcelFileDescriptor,ParcelFileDescriptor> =
        open(context,files(context)).let { it[0] to it[1] }
    /** Both snapshot slots and the journal, for the recorder. */
    fun openAllForDaemon(context: Context): List<ParcelFileDescriptor> = open(context,files(context)+journalFile(context))
    private fun open(context: Context,files:List<File>): List<ParcelFileDescriptor> {
        val opened=ArrayList<ParcelFileDescriptor>()
        try {
            var created=false
            for(file in files) {
                val existed=file.exists()
                val descriptor=ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_READ_WRITE)
                opened.add(descriptor)
                if(!existed || Os.fstat(descriptor.fileDescriptor).st_mode and 0x1ff!=384) {
                    Os.chmod(file.absolutePath, 384) // 0600, owner read/write only.
                    created=true
                }
            }
            // Make new directory entries durable while still running as the app UID.
            if(created) {
                val directory=Os.open(context.noBackupFilesDir.absolutePath,OsConstants.O_RDONLY,0)
                try {
                    check(OsConstants.S_ISDIR(Os.fstat(directory).st_mode)) { "PRIVATE_DIRECTORY_REQUIRED" }
                    Os.fsync(directory)
                } finally { Os.close(directory) }
            }
            return opened
        } catch(t:Throwable) { opened.forEach { try { it.close() } catch (_:Exception) {} };throw t }
    }
    /** [aged] leaves out unprotected text past "Delete after", which only the recorder removes for good. */
    @Synchronized fun readOffline(context:Context,aged:Boolean=true):Snapshot {
        val material=HistoryKeys.load(context)
        if(material.pending)throw StoreException("HISTORY_MIGRATION_REQUIRED")
        val path=context.noBackupFilesDir.absolutePath
        var before=stamps(context)
        val clock=AndroidHistoryClock(context)
        fun view(state:Snapshot)=state.available(clock.now()).let { if(aged)it.withinAge(System.currentTimeMillis()) else it }
        cachedSnapshot.get()?.takeIf { cachedPath==path && cachedStamps==before }?.let { return view(it) }
        // The files have changed. The old history goes before the new one is read, so two are not held at once.
        cachedSnapshot.clear()
        // A disconnected helper may still be completing one write. Cache only a
        // stable, fully validated read; file replacement and nanosecond writes invalidate it.
        repeat(3) {
            val state=try { readUncached(context) } catch(e:Exception) {
                val after=stamps(context)
                if(before==after)throw e
                before=after;return@repeat
            }
            val after=stamps(context)
            // Kept only while a screen of the app is started: a read for the widget or a daily backup would leave a whole history behind in a hidden app.
            // Checked again after it is kept, so a screen that stops meanwhile cannot leave it behind either.
            if(before==after){cachedPath=path;cachedStamps=after;cachedSnapshot=java.lang.ref.SoftReference(state);if(!onScreen())release();return view(state)}
            before=after
        }
        throw StoreException("HISTORY_CHANGING_TRY_AGAIN")
    }
    private fun readUncached(context: Context): Snapshot {
        val opened=ArrayList<java.io.Closeable>()
        try {
            val slots=files(context).mapIndexed { index,file ->
                (if(!file.exists()) object:Slot {
                    override fun read()=byteArrayOf()
                    override fun writeAndSync(bytes:ByteArray) { error("READ_ONLY") }
                } else encryptedSlot(context,ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY),index)).also(opened::add)
            }
            val material=HistoryKeys.load(context)
            val journal=journalFile(context).takeIf { it.exists() }?.let { file ->
                val descriptor=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY)
                HistoryJournal(FdAccess(descriptor,context.applicationInfo.uid),material.bytes,material.storageId,context.packageName).also(opened::add)
            }
            // Without a readable journal the last full snapshot is still shown; only the recorder decides what happens to the journal.
            val state=try { HistoryRepository(slots[0],slots[1],journal=journal).state }
                catch (error: StoreException) { if(error.reason!="JOURNAL_UNREADABLE")throw error;HistoryRepository(slots[0],slots[1]).state }
            // A completed migration always has a durable nonzero generation,
            // including an intentionally empty history. Missing files are damage.
            if(state.generation==0L)throw StoreException("BOTH_SNAPSHOTS_UNREADABLE")
            return LocalInbox.merge(context,state.uniqueProjection())
        } finally { opened.forEach { try { it.close() } catch (_:Exception) {} } }
    }
}

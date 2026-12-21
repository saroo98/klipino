package app.klipino.daemon

import android.content.Context
import android.os.*
import android.os.Process
import app.klipino.core.*
import app.klipino.BuildConfig
import app.klipino.ipc.IClipboardDaemon
import app.klipino.ipc.IHistoryObserver
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/** Shizuku creates this Binder in a distinct shell-UID process, not an Android Service. */
class ClipboardUserService(context: Context) : IClipboardDaemon.Stub() {
    private val ownerUid = context.applicationInfo.uid
    private val ownerStop=OwnerStopGuard(context,ownerUid)
    private val userId = ownerUid / 100000
    private val callbacks = RemoteCallbackList<IHistoryObserver>()
    private val worker = ThreadPoolExecutor(1,1,0L,TimeUnit.MILLISECONDS,
        ArrayBlockingQueue<Runnable>(256), { task -> Thread(task,"Klipino-store") }, ThreadPoolExecutor.AbortPolicy())
    @Volatile private var lease: IBinder? = null
    @Volatile private var leaseAlive = false
    private var leaseDeath: IBinder.DeathRecipient? = null
    private val stopping = AtomicBoolean(false)
    @Volatile private var historyBoot=-1
    // App-owned Settings attribution is unavailable in shell. The authorized
    // app supplies its verified boot count at attachment; reboot kills the lease.
    private val clock=HistoryClock { HistoryTime(historyBoot,SystemClock.elapsedRealtime()) }
    private val deadlines=ScheduledThreadPoolExecutor(1) { task -> Thread(task,"Klipino-expiry") }
        .apply { removeOnCancelPolicy=true }
    @Volatile private var expiryTask:ScheduledFuture<*>?=null
    private var expiryFailures=0
    @Volatile private var captureSensitive=false
    @Volatile private var retainedSensitive=emptyList<Entry>()
    private var attachedFileIds: List<Pair<Long,Long>> = emptyList()
    @Volatile private var attachedStorageId=byteArrayOf()
    private var attachedKeyDigest=byteArrayOf()
    private var captureEpoch=0L
    // Written only on the serial worker. Reads (status, pages, text) use the published immutable
    // snapshot from binder threads, so a list refresh or copy never waits behind a save.
    @Volatile private var repository: HistoryRepository? = null
    private var slots: List<java.io.Closeable> = emptyList()
    @Volatile private var bridge: PlatformClipboardBridge? = null
    @Volatile private var lastIssue = ""
    @Volatile private var saved = 0L
    @Volatile private var lastSaved = 0L
    @Volatile private var sensitive = 0L
    @Volatile private var sensitiveSaved = 0L
    @Volatile private var oversized = 0L
    @Volatile private var unsupported = 0L
    private val queueDrops = AtomicLong(0)
    private val probe = ProbeTracker()
    @Volatile private var storageVerified = false
    private class Matches(val revision:Long,val query:String,val pinnedOnly:Boolean,val folder:String?,val entries:List<Entry>,val noSensitive:Boolean)
    @Volatile private var matches:Matches?=null
    private class Counts(val revision:Long,val total:Int,val pinned:Int,val folders:Array<String>,val newest:Long,
        val oldestUnprotected:Long,val bytes:Long,val protectedCount:Int,val protectedBytes:Long)
    @Volatile private var counts:Counts?=null
    @Volatile private var excluded=0L
    /** Copies skipped while apps are skipped, because the phone did not say which app made them. */
    @Volatile private var unknownSource=0L
    @Volatile private var saveImages=false
    private val imageAuthority=BuildConfig.APPLICATION_ID+".images"
    // One image at a time; a burst of copies keeps the newest few rather than queueing without bound.
    private val imageWorker=ThreadPoolExecutor(1,1,0L,TimeUnit.MILLISECONDS,ArrayBlockingQueue<Runnable>(2),
        { task -> Thread(task,"Klipino-image") },ThreadPoolExecutor.DiscardOldestPolicy())
    private val waitingImages=ArrayDeque<Pair<android.content.res.AssetFileDescriptor,Long>>()
    private var importSession=0L
    private val staged=ArrayList<ImportItem>()
    private var stagedBytes=0L
    private var stagedRoom=0L
    private var savedTexts=HashMap<String,String>()
    private fun endImport() { staged.clear();stagedBytes=0;importSession=0;savedTexts=HashMap() }
    init {
        require(context.packageName == BuildConfig.APPLICATION_ID && ownerUid >= 10000) { "INVALID_OWNER_CONTEXT" }
        // Every entry is held in memory here, and a full history needs more than the heap an ordinary app starts
        // with. Like an app that asks for a large heap, take the phone's full heap size. Where that is refused the
        // limit stays as it was, and the history is trimmed to what fits it (memoryRoom).
        val before=Runtime.getRuntime().maxMemory()
        try { Class.forName("dalvik.system.VMRuntime").let { it.getMethod("clearGrowthLimit").invoke(it.getMethod("getRuntime").invoke(null)) } }
        catch(_:Throwable) {}
        trace("heap limit ${Runtime.getRuntime().maxMemory() shr 20} MiB, was ${before shr 20} MiB")
    }
    /** Numbers only, and only in a debug build: how long the slow steps take and how much memory is in use. */
    private fun trace(event:String) { if(BuildConfig.DEBUG)android.util.Log.d("KlipinoRecorder",event) }
    private inline fun <T> timed(name:String,action:()->T):T {
        if(!BuildConfig.DEBUG)return action()
        val start=SystemClock.elapsedRealtime()
        try { return action() } finally {
            val runtime=Runtime.getRuntime()
            // A restore arrives in thousands of small pieces; only the ones that did real work are worth a line.
            if(name!="importBatch" || SystemClock.elapsedRealtime()-start>=5)trace("$name ${SystemClock.elapsedRealtime()-start} ms, heap ${(runtime.totalMemory()-runtime.freeMemory()) shr 20} of ${runtime.maxMemory() shr 20} MiB")
        }
    }
    private fun requireOwner() {
        if (Binder.getCallingUid() != ownerUid) throw SecurityException("OWNER_UID_REQUIRED")
    }

    override fun attach(first: ParcelFileDescriptor, second: ParcelFileDescriptor, shizukuServer: IBinder): Bundle {
        requireOwner()
        first.close();second.close()
        return failure("ENCRYPTION_REQUIRED")
    }
    override fun attachEncrypted(first: ParcelFileDescriptor, second: ParcelFileDescriptor, shizukuServer: IBinder,
        dataKey: ByteArray, storageIdentity: ByteArray, bootCount:Int): Bundle {
        requireOwner();return attachInternal(first,second,null,shizukuServer,dataKey,storageIdentity,bootCount)
    }
    override fun attachJournaled(first: ParcelFileDescriptor, second: ParcelFileDescriptor, journal: ParcelFileDescriptor,
        shizukuServer: IBinder, dataKey: ByteArray, storageIdentity: ByteArray, bootCount:Int): Bundle {
        requireOwner();return attachInternal(first,second,journal,shizukuServer,dataKey,storageIdentity,bootCount)
    }
    private fun attachInternal(first: ParcelFileDescriptor, second: ParcelFileDescriptor, journal: ParcelFileDescriptor?,
        shizukuServer: IBinder, dataKey: ByteArray, storageIdentity: ByteArray, bootCount:Int): Bundle {
        requireOwner()
        // Starting reads the whole history, writes it to both files and reads both back. With the largest history that
        // took 16 seconds on a slow phone (3 of the usual 20 when a history could hold 32 MB), so it gets longer to finish.
        return serial(ATTACH_SECONDS) {
            var transferred = false
            try {
                // Never relax: a root helper makes Android clear the clipboard (see serviceStage).
                check(Process.myUid()==SHELL_UID) { "START_SHIZUKU_USING_WIRELESS_DEBUGGING" }
                if(dataKey.size!=32 || storageIdentity.size!=16 || bootCount< -1)throw StoreException("INVALID_ENCRYPTION_KEY")
                check(userId==0) { "PRIMARY_PHONE_PROFILE_REQUIRED" }
                ownerStop.verify()
                attachLease(shizukuServer)
                val accessA=FdAccess(first,ownerUid);val accessB=FdAccess(second,ownerUid)
                val accessJournal=journal?.let { FdAccess(it,ownerUid) }
                val incomingIds=listOfNotNull(accessA.identity,accessB.identity,accessJournal?.identity)
                check(incomingIds.distinct().size==incomingIds.size) { "DISTINCT_PRIVATE_FILES_REQUIRED" }
                if(repository!=null && attachedFileIds!=incomingIds) {
                    // Android's Clear storage can replace files without killing a shell process.
                    // Never resurrect the daemon's old in-memory history after that explicit wipe.
                    captureEpoch++;bridge?.close();bridge=null
                    slots.forEach { try { it.close() } catch (_:Exception) {} }
                    slots=emptyList();repository=null;storageVerified=false
                }
                if(repository==null) {
                    historyBoot=bootCount
                    val firstSlot = EncryptedSlot(FramedSlot(accessA,EncryptedSlot.MAX_ENCRYPTED_BYTES),dataKey,storageIdentity,BuildConfig.APPLICATION_ID,0)
                    val secondSlot = EncryptedSlot(FramedSlot(accessB,EncryptedSlot.MAX_ENCRYPTED_BYTES),dataKey,storageIdentity,BuildConfig.APPLICATION_ID,1)
                    val createdJournal=accessJournal?.let { HistoryJournal(it,dataKey,storageIdentity,BuildConfig.APPLICATION_ID) }
                    val created = timed("load") { HistoryRepository(firstSlot,secondSlot,clock,journal=createdJournal) { retainedSensitive=it } }
                    if(created.state.generation==0L)throw StoreException("BOTH_SNAPSHOTS_UNREADABLE")
                    timed("save both") { created.initialize(forceMirror=true) }
                    check(timed("verify both") { created.verifyBothDurable() }) { "STORAGE_VERIFICATION_FAILED" }
                    repository = created; slots = listOfNotNull(firstSlot,secondSlot,createdJournal);attachedFileIds=incomingIds; transferred = true
                    attachedStorageId=storageIdentity.copyOf()
                    attachedKeyDigest=java.security.MessageDigest.getInstance("SHA-256").digest(dataKey)
                    storageVerified = true
                } else if(!java.security.MessageDigest.isEqual(attachedStorageId,storageIdentity) ||
                    !java.security.MessageDigest.isEqual(attachedKeyDigest,java.security.MessageDigest.getInstance("SHA-256").digest(dataKey)) || (historyBoot>=0 && historyBoot!=bootCount)) {
                    throw StoreException("ENCRYPTION_IDENTITY_CHANGED")
                }
                // The authorized owner may recover a temporarily unavailable
                // clock. A surviving lease must never change a known boot ID.
                historyBoot=bootCount
                captureSensitive=repo().state.captureSensitive
                publishSensitivity()
                if(bridge?.registered!=true) {
                    bridge?.close()
                    val epoch=++captureEpoch
                    val createdBridge=PlatformClipboardBridge(userId, { packet -> received(packet,epoch) }, {
                        if(ownerStop.check())true else { shutdownProcess();false }
                    }, { captureSensitive },{ retainedSensitive },clock,{ repository?.state?.excludedApps?.isNotEmpty()==true },
                        imageAuthority,{ saveImages },{ uris,source -> imagesCopied(uris,source,epoch) }) { issue ->
                        enqueue { if(epoch==captureEpoch) { lastIssue=issue;notifyChanged() } }
                    }
                    bridge=createdBridge
                    createdBridge.start()
                }
                // Retry can clear an old storage/read fault only after a new durable write.
                if(lastIssue.isNotEmpty()) {
                    repo().initialize(forceMirror=true); storageVerified=repo().verifyBothDurable()
                    check(storageVerified) { "STORAGE_VERIFICATION_FAILED" }
                }
                lastIssue=""
                statusInternal()
            } finally {
                dataKey.fill(0)
                if(!transferred) listOfNotNull(first,second,journal).forEach { try { it.close() } catch (_: Exception) {} }
            }
        }
    }
    override fun setSensitivePolicy(captureSensitive:Boolean,autoDelete:Boolean,durationMinutes:Int):Bundle {
        requireOwner()
        return serial {
            try { repo().setSensitivePolicy(captureSensitive,autoDelete,durationMinutes) }
            finally { this.captureSensitive=repo().state.captureSensitive }
            notifyChanged();statusInternal()
        }
    }

    /** A Shizuku-server lease, NOT a UI-process lease. Closing the UI does not stop capture. */
    private fun attachLease(server: IBinder) {
        check(!stopping.get() && server.isBinderAlive) { "SHIZUKU_STOPPED" }
        if(lease === server && leaseAlive)return
        check(server.interfaceDescriptor=="moe.shizuku.server.IShizukuService") { "INVALID_SHIZUKU_SERVER" }
        val old=lease;val oldDeath=leaseDeath
        if(old!=null && oldDeath!=null)try { old.unlinkToDeath(oldDeath,0) } catch (_:Exception) {}
        lease=server;leaseAlive=true
        val recipient=IBinder.DeathRecipient { if(lease === server) shutdownProcess() }
        leaseDeath=recipient
        try { server.linkToDeath(recipient,0) } catch(t:Throwable) { leaseAlive=false;throw t }
    }

    private fun received(packet: PlatformClipboardBridge.CopiedText,epoch:Long) = enqueue {
        if(!leaseAlive || stopping.get() || epoch!=captureEpoch)return@enqueue
        if(!ownerStop.check()){shutdownProcess();return@enqueue}
        when(synchronized(probe) { probe.match(packet.text,SystemClock.elapsedRealtime()) }) {
            ProbeTracker.Match.IGNORE -> return@enqueue
            ProbeTracker.Match.CURRENT -> {
                try { repo().initialize();storageVerified=repo().verifyDurable() }
                catch (_:Throwable) { storageVerified=false }
                synchronized(probe) { probe.complete(storageVerified) };notifyChanged();return@enqueue
            }
            ProbeTracker.Match.NOT_TEST -> Unit
        }
        try {
            when {
                packet.sensitive && !repo().state.captureSensitive -> sensitive++
                packet.oversized -> oversized++
                packet.text==null -> unsupported++
                skippedSource(repo().state.excludedApps,packet.source)!=null -> skipped(packet.source)
                else -> when(timed("copy") { repo().capture(TextCleanup.apply(packet.text,if(packet.sensitive)0 else repo().state.cleanFlags),
                    packet.time,packet.sensitive,packet.capturedAt,packet.inheritedExpiry) }) {
                    CaptureResult.SAVED -> { saved++; if(repo().latestCopy?.sensitive==true)sensitiveSaved++
                        lastSaved=packet.time; storageVerified=true; lastIssue="" }
                    CaptureResult.SENSITIVE -> sensitive++
                    CaptureResult.TOO_LARGE -> oversized++
                    CaptureResult.INVALID_TEXT -> unsupported++
                    else -> Unit
                }
            }
        } catch(t:Throwable) {
            // The user removed app storage; discard this helper's memory along with it.
            if(t is FdAccess.DetachedFile)kotlin.system.exitProcess(0)
            if(!refusedCopy(t))storageVerified=false
            lastIssue=safeIssue(t)
        }
        scheduleExpiry();notifyChanged()
    }
    /** Counts a copy that was not saved because of the apps the user skips; nothing of it is kept. */
    private fun skipped(source:String?) { if(source==null)unknownSource++ else excluded++ }
    /** Copied images go straight to the owner's storage; this process never holds them. */
    private fun imagesCopied(uris:List<android.net.Uri>,source:String?,epoch:Long) {
        val state=repository?.state ?: return
        if(!saveImages || !leaseAlive || stopping.get() || epoch!=captureEpoch || state.paused)return
        if(skippedSource(state.excludedApps,source)!=null) { skipped(source);return }
        val time=System.currentTimeMillis()
        imageWorker.execute {
            // Opened at once, while Android's grant lasts. Earlier times for later images keep the order of the copy.
            uris.forEachIndexed { index,uri ->
                try { ShellActions.openImage(uri,userId,imageAuthority)?.let { waitingImages.addLast(it to time-index) } } catch(_:Throwable) {}
            }
            deliverImages()
        }
    }
    /** Runs on the image worker. An image the app cannot take right now (its process may be gone) waits for the next try. */
    private fun deliverImages() {
        while(waitingImages.size>WAITING_IMAGES || (!saveImages && waitingImages.isNotEmpty()))try { waitingImages.removeFirst().first.close() } catch(_:Exception) {}
        while(waitingImages.isNotEmpty()) {
            val (file,time)=waitingImages.first()
            try { ShellActions.deliverImage(file,time,userId,imageAuthority) } catch(_:Throwable) { null } ?: return
            waitingImages.removeFirst();try { file.close() } catch(_:Exception) {}
        }
    }
    private fun repo()=repository ?: error("STORAGE_NOT_CONNECTED")
    private fun enqueue(action: () -> Unit):Boolean {
        return try { worker.execute(action);true } catch (_: RejectedExecutionException) { queueDrops.incrementAndGet();false }
    }
    /** One deadline, no periodic work when there are no timed entries. */
    private fun scheduleExpiry(failed:Boolean=false) {
        expiryTask?.cancel(false);expiryTask=null
        if(stopping.get())return
        val delay=repository?.expiryDelay() ?: return
        val retries=longArrayOf(1000,3000,10_000)
        if(!failed)expiryFailures=0
        else if(expiryFailures>=retries.size)return
        // An early tick finds nothing expired and simply schedules the next one.
        val wait=if(failed)retries[expiryFailures++] else expiryWait(delay)
        fun submit(attempt:Int) {
            if(stopping.get())return
            if(!enqueue {
                var error=false
                try {
                    if(repo().expire(retryCleanup=true)) {
                        if(lastIssue=="EXPIRY_CLEANUP_INCOMPLETE")lastIssue=""
                        notifyChanged()
                    }
                } catch (_:Exception) { error=true;lastIssue="EXPIRY_CLEANUP_INCOMPLETE";notifyChanged() }
                finally { scheduleExpiry(error) }
            } && attempt<retries.size) {
                expiryTask=deadlines.schedule({submit(attempt+1)},retries[attempt],TimeUnit.MILLISECONDS)
            }
        }
        expiryTask=deadlines.schedule({submit(0)},wait,TimeUnit.MILLISECONDS)
    }
    private fun safeIssue(t: Throwable): String = issueCode(t)
    private fun serial(wait:Long=20, action: () -> Bundle): Bundle {
        // The trace names the request by the method that asked for it.
        val name=if(BuildConfig.DEBUG)Throwable().stackTrace.firstOrNull { !it.methodName.startsWith("serial") && it.methodName!="mutate" }?.methodName ?: "change" else "change"
        return try {
            worker.submit<Bundle> {
                try {
                    val before=repository?.revision
                    timed(name,action).also { result ->
                        // History full was a refused copy: a change the owner made may have made room, and the next copy tells.
                        if(lastIssue=="HISTORY_STORAGE_FULL" && repository?.revision!=before) {
                            lastIssue=""
                            // The mutation already sent its notice while the issue was still set.
                            // Publish the recovery too, including in the command's returned status.
                            if(result.getBoolean("ok") && result.containsKey("active")) {
                                result.putString("issue","")
                                result.putBoolean("active",statusInternal().getBoolean("active"))
                            }
                            notifyChanged()
                        }
                    }
                } catch(t:Throwable) {
                    // A change turned away because pinned text is full, or a restore that is too large, was refused
                    // before anything was written. The recorder is well, so that is an answer and not a fault of its own.
                    if(t is StoreException && t.reason in REFUSALS)statusInternal().apply { putBoolean("ok",false);putString("issue",t.reason) }
                    else { lastIssue=safeIssue(t); notifyChanged(); statusInternal().apply { putBoolean("ok",false) } }
                } finally { publishSensitivity();scheduleExpiry() }
            }.get(wait,TimeUnit.SECONDS)
        } catch (_: TimeoutException) { failure("BUSY_OPERATION_MAY_STILL_COMPLETE")
        } catch (_: Exception) { failure("DAEMON_BUSY_OR_UNAVAILABLE") }
    }
    private fun failure(issue: String)=Bundle().apply { putBoolean("ok",false);putString("issue",issue) }
    private fun countsFor(repo:HistoryRepository):Counts {
        val revision=repo.revision
        counts?.takeIf { it.revision==revision }?.let { return it }
        val entries=repo.state.entries
        val folders=java.util.TreeSet(String.CASE_INSENSITIVE_ORDER)
        var pinned=0;var newest=0L;var oldest=Long.MAX_VALUE;var bytes=1024L;var safe=0;var safeBytes=0L
        // The oldest unprotected time and the size of the unprotected text let Settings ask before a stricter limit only when it
        // would delete something. Pinned and filed entries are protected: no limit deletes them.
        for(entry in entries) {
            entry.folder?.let(folders::add)
            if(entry.timestamp>newest)newest=entry.timestamp
            if(entry.pinned)pinned++
            if(entry.isProtected) { safe++;safeBytes+=entry.encodedSize } else { bytes+=entry.encodedSize;if(entry.timestamp<oldest)oldest=entry.timestamp }
        }
        return Counts(revision,entries.size,pinned,folders.toTypedArray(),newest,if(oldest==Long.MAX_VALUE)-1 else oldest,bytes,safe,safeBytes).also { counts=it }
    }
    private fun statusInternal(): Bundle {
        val testState=synchronized(probe) { probe.status(SystemClock.elapsedRealtime()) }
        val repo=repository
        val snapshot=repo?.state
        val counted=repo?.let(::countsFor)
        // A past missed event is irreversible history, not a current storage or
        // listener failure. Keep the counter visible without claiming capture stopped.
        val problem=lastIssue
        return Bundle().apply {
            putBoolean("ok",true); putInt("uid",Process.myUid());putInt("sdk",Build.VERSION.SDK_INT)
            putInt("encryptionVersion",1);putByteArray("storageIdentity",attachedStorageId.copyOf())
            putBoolean("listening",bridge?.registered==true);putBoolean("connected",snapshot!=null)
            putBoolean("paused",snapshot?.paused?:false);putBoolean("storageVerified",storageVerified)
            putBoolean("leaseAlive",leaseAlive)
            putBoolean("active",recorderActive(leaseAlive,bridge?.registered==true,snapshot!=null,snapshot?.paused==true,storageVerified,problem))
            putInt("count",counted?.total?:0);putInt("pinnedCount",counted?.pinned?:0);putInt("limit",snapshot?.limit?:DEFAULT_LIMIT)
            putStringArray("folders",counted?.folders?: emptyArray());putLong("undoCount",repo?.undoCount?.toLong()?:0)
            putInt("maxAgeDays",snapshot?.maxAgeDays?:0);putInt("storageMb",snapshot?.storageMb?:0)
            putInt("cleanFlags",snapshot?.cleanFlags?:0);putStringArray("excludedApps",snapshot?.excludedApps?.toTypedArray()?: emptyArray())
            putLong("excludedSkipped",excluded);putLong("unknownSourceSkipped",unknownSource);putString("sourceDetection",bridge?.sourceMethod?:"")
            putInt("duplicateMode",snapshot?.duplicateMode?.value?:DuplicateMode.UNIQUE_TEXT.value)
            // The sensitive policy only once the history is loaded: until then Settings shows it as not known, not as the defaults.
            if(snapshot!=null) {
                putBoolean("captureSensitive",snapshot.captureSensitive);putBoolean("autoDeleteSensitive",snapshot.autoDeleteSensitive)
                putInt("sensitiveMinutes",snapshot.sensitiveMinutes)
            }
            putBoolean("bootIdentityKnown",clock.now().boot>=0)
            putLong("generation",repo?.revision?:0);putLong("saved",saved);putLong("lastSaved",lastSaved)
            putLong("newestTime",counted?.newest?:0)
            // The key names are older than folders: both now leave out every protected entry, pinned or filed.
            putLong("oldestUnpinned",counted?.oldestUnprotected?:-1);putLong("historyBytes",counted?.bytes?:0)
            putInt("protectedCount",counted?.protectedCount?:0);putLong("protectedBytes",counted?.protectedBytes?:0)
            putLong("undoToken",repo?.undoToken?:0);putLong("undoEntryId",repo?.undoEntryId?:-1)
            // The time the Undo can still be used, so its notice can show what is really left.
            putLong("undoLeftMs",repo?.undoLeftMs?:0)
            putLong("sensitiveSkipped",sensitive);putLong("oversizedSkipped",oversized);putLong("unsupportedSkipped",unsupported)
            putLong("sensitiveSaved",sensitiveSaved)
            putLong("queueDrops",queueDrops.get());putString("issue",problem);putString("selfTest",testState)
            putString("signature",bridge?.signature?:"Not connected")
            putBoolean("recovered",repo?.recoveredFromDamagedSlot?:false)
            putBoolean("ownerStopVerified",ownerStop.issue.isEmpty())
        }
    }
    private fun publishSensitivity() { retainedSensitive=repository?.sensitiveEntries?:emptyList() }
    private fun notifyChanged() {
        publishSensitivity()
        val count=callbacks.beginBroadcast()
        try { for(i in 0 until count) try { callbacks.getBroadcastItem(i).onChanged() } catch (_: RemoteException) {} }
        finally { callbacks.finishBroadcast() }
    }
    override fun status():Bundle { requireOwner(); return read { statusInternal() } }
    /** Lock-free read of the published snapshot; never queued behind a save. */
    private fun read(action:()->Bundle):Bundle = try { action() } catch(t:Throwable) { failure(safeIssue(t)) }
    private fun matching(repo:HistoryRepository,query:String,pinnedOnly:Boolean,folder:String?,noSensitive:Boolean):Pair<Long,List<Entry>> {
        // Revision first: the snapshot read after it is the same or newer, never older.
        val revision=repo.revision
        matches?.takeIf { it.revision==revision && it.query==query && it.pinnedOnly==pinnedOnly && it.folder==folder && it.noSensitive==noSensitive }?.let { return revision to it.entries }
        val found=timed("search") { repo.search(query,pinnedOnly,folder,noSensitive) }
        matches=Matches(revision,query,pinnedOnly,folder,found,noSensitive)
        return revision to found
    }
    private fun pageInto(bundle:Bundle,query:String,offset:Int,count:Int,flags:Int,folder:String?=null):Bundle {
        require(query.length<=512 && offset>=0 && count in 1..200 && flags and VIEW_FLAGS.inv()==0 && (folder?.length?:0)<=MAX_FOLDER_LENGTH) { "INVALID_PAGE_REQUEST" }
        val (revision,entries)=matching(repo(),query,flags and VIEW_PINNED!=0,folder,flags and VIEW_NO_SENSITIVE!=0)
        val page=if(offset>=entries.size)emptyList() else entries.subList(offset,minOf(entries.size,offset+count))
        // Sensitive text travels only to a list that asked to show it; the widget never asks.
        val shown=flags and VIEW_SENSITIVE_TEXT!=0
        return bundle.apply {
            putBoolean("ok",true);putLong("generation",revision);putInt("total",entries.size)
            putLongArray("ids",LongArray(page.size) { page[it].id });putLongArray("times",LongArray(page.size) { page[it].timestamp })
            putStringArray("previews",Array(page.size) { listPreview(page[it].text,query,page[it].sensitive,shown) })
            // Short texts travel whole, so copying them needs no second call.
            putBooleanArray("complete",BooleanArray(page.size) { !page[it].sensitive && page[it].text.length<=PREVIEW_LENGTH })
            putBooleanArray("pinned",BooleanArray(page.size) { page[it].pinned })
            putStringArray("titles",Array(page.size) { page[it].title })
            putStringArray("entryFolders",Array(page.size) { page[it].folder })
            putBooleanArray("sensitive",BooleanArray(page.size) { page[it].sensitive })
            putIntArray("expiryBoots",IntArray(page.size) { page[it].expiry?.boot?:-1 })
            putLongArray("expiryTimes",LongArray(page.size) { page[it].expiry?.elapsed?:0 })
        }
    }
    override fun page(query:String,offset:Int,count:Int):Bundle {
        requireOwner()
        return read { pageInto(Bundle(),query,offset,count,0) }
    }
    /** Status and one page in a single call. */
    override fun view(query:String,offset:Int,count:Int,flags:Int,folder:String?):Bundle {
        requireOwner()
        return read {
            val status=statusInternal()
            if(repository==null)status.apply { putBoolean("ok",false);putString("issue","STORAGE_NOT_CONNECTED") }
            else pageInto(status,query,offset,count,flags,folder)
        }
    }
    override fun locate(id:Long):Bundle { requireOwner();return read {
        Bundle().apply { putBoolean("ok",true);putInt("position",repo().locate(id)) }
    } }
    override fun text(id:Long):String? {
        requireOwner()
        return try { repository?.entry(id)?.text } catch (_: Exception) { null }
    }
    override fun entry(id:Long):Bundle {
        requireOwner()
        return read {
            val entry=repo().entry(id)
            Bundle().apply {
                putBoolean("ok",true);putString("text",entry?.text);putBoolean("sensitive",entry?.sensitive?:false)
                putBoolean("pinned",entry?.pinned?:false);putString("title",entry?.title);putString("folder",entry?.folder)
                putInt("expiryBoot",entry?.expiry?.boot?:-1);putLong("expiryTime",entry?.expiry?.elapsed?:0)
            }
        }
    }
    private fun mutate(action:(HistoryRepository)->Unit):Bundle = serial { action(repo());notifyChanged();statusInternal() }
    private fun ids(values:LongArray):List<Long> { require(values.size in 1..MAX_BULK) { "INVALID_SELECTION" };return values.toList() }
    /** An entry that loses its last protection follows the limits at once; the app asks first ([protectionPreview]). */
    override fun setPinned(ids:LongArray,pinned:Boolean):Bundle { requireOwner();return mutate { it.setPinnedMany(ids(ids),pinned) } }
    override fun deleteEntries(ids:LongArray):Bundle { requireOwner();return serial {
        if(repo().deleteMany(ids(ids))==0) failure("ENTRY_MISSING") else { notifyChanged();statusInternal() }
    } }
    override fun moveToFolder(ids:LongArray,folder:String?):Bundle { requireOwner();return serial {
        val selection=ids(ids)
        val history=repo()
        // An unchanged folder is valid. An entire selection that expired while the sheet was open is gone.
        if(history.moveToFolder(selection,folder)==0 && selection.none { history.entry(it)!=null })failure("ENTRY_MISSING")
        else { notifyChanged();statusInternal() }
    } }
    override fun bumpEntry(id:Long):Bundle { requireOwner();return mutate { it.bump(id,System.currentTimeMillis()) } }
    /** One place up or down among the pinned entries. entryId is the id the moved entry has afterwards; "moved" is false at either end. */
    override fun movePinned(id:Long,up:Boolean,folder:String?):Bundle { requireOwner();return serial {
        require((folder?.length?:0)<=MAX_FOLDER_LENGTH) { "INVALID_FOLDER" }
        val now=repo().movePinned(id,up,folder)
        if(now>=0)notifyChanged()
        statusInternal().apply { putBoolean("moved",now>=0);putLong("entryId",if(now>=0)now else id) }
    } }
    /**
     * Moves an entry to the place of another one within the view the list shows: flags and folder as in [view].
     * entryId is the id the moved entry has afterwards; "moved" is false when nothing changed.
     */
    override fun moveEntry(id:Long,target:Long,flags:Int,folder:String?):Bundle { requireOwner();return serial {
        require(flags in 0..1 && (folder?.length?:0)<=MAX_FOLDER_LENGTH) { "INVALID_VIEW" }
        val now=repo().moveEntry(id,target,flags and VIEW_PINNED!=0,folder)
        if(now>=0)notifyChanged()
        statusInternal().apply { putBoolean("moved",now>=0);putLong("entryId",if(now>=0)now else id) }
    } }
    override fun editEntry(id:Long,text:String,title:String?):Bundle { requireOwner();return serial {
        if(!repo().edit(id,text,title,updateTitle=true)) failure("ENTRY_MISSING") else { notifyChanged();statusInternal() }
    } }
    override fun addNote(text:String,title:String?,folder:String?,pinned:Boolean):Bundle { requireOwner();return serial {
        // Shared text gets the same cleanup as copies; typed notes are kept exactly.
        val saved=if(pinned || title!=null) text else TextCleanup.apply(text,repo().state.cleanFlags)
        val id=repo().addNote(saved,System.currentTimeMillis(),title,folder,pinned)
        notifyChanged();statusInternal().apply { putLong("noteId",id) }
    } }
    /** A copy or a merge: a new entry of its own, kept exactly as written, that removes none of [keep]; otherwise nothing is saved. */
    override fun addCopy(text:String,title:String?,folder:String?,pinned:Boolean,keep:LongArray):Bundle { requireOwner();return serial {
        val id=repo().addNote(text,System.currentTimeMillis(),title,folder,pinned,keep=ids(keep))
        notifyChanged();statusInternal().apply { putLong("noteId",id) }
    } }
    override fun clearHistoryKeeping(keepPinned:Boolean):Bundle { requireOwner();return mutate { it.clear(keepPinned) } }
    override fun setRetention(maxAgeDays:Int,storageMb:Int):Bundle { requireOwner();return mutate { it.setRetention(maxAgeDays,storageMb) } }
    /** What a new age or storage limit would delete, for the question asked before it is set. */
    override fun retentionPreview(maxAgeDays:Int,storageMb:Int):Bundle { requireOwner();return read {
        Bundle().apply { putBoolean("ok",true);putInt("deletes",repo().retentionDeletes(maxAgeDays,storageMb)) }
    } }
    /** What unpinning [ids] ([unpin]) or taking them out of their folder ([unfile]) would delete, for the question asked first. */
    override fun protectionPreview(ids:LongArray,unpin:Boolean,unfile:Boolean):Bundle { requireOwner();return read {
        Bundle().apply { putBoolean("ok",true);putInt("deletes",repo().unprotectDeletes(ids(ids),unpin,unfile)) }
    } }
    override fun setCleanup(flags:Int):Bundle { requireOwner();return mutate { it.setCleanup(flags) } }
    override fun setExcludedApps(packages:Array<String>):Bundle { requireOwner();return mutate { it.setExcludedApps(packages.toList()) } }
    override fun setImages(enabled:Boolean):Bundle {
        requireOwner();saveImages=enabled
        // The owner is here now: hand over anything that was waiting for it.
        try { imageWorker.execute(::deliverImages) } catch(_:RejectedExecutionException) {}
        return read { statusInternal() }
    }
    /** Paste after picking: the owner calls this as its picker closes, so the key reaches the app underneath. */
    override fun paste():Bundle {
        requireOwner()
        deadlines.schedule({ try { ShellActions.paste() } catch(_:Throwable) {} },PASTE_DELAY_MS,TimeUnit.MILLISECONDS)
        return Bundle().apply { putBoolean("ok",true) }
    }
    /** Restores arrive in Binder-sized batches and are merged in one durable write at the end; [inOrder] keeps the order they came in. */
    override fun importBatch(session:Long,texts:Array<String>,times:LongArray,pinned:BooleanArray,titles:Array<String?>,folders:Array<String?>,
        sensitive:BooleanArray,deadlines:LongArray,last:Boolean,raiseLimit:Boolean,inOrder:Boolean):Bundle {
        requireOwner()
        return serial {
            require(texts.size==times.size && texts.size==pinned.size && texts.size==titles.size && texts.size==folders.size &&
                texts.size==sensitive.size && texts.size==deadlines.size && texts.size<=10_000) { "INVALID_IMPORT_BATCH" }
            if(session==0L) {
                importSession=(System.nanoTime() and Long.MAX_VALUE).coerceAtLeast(1);staged.clear();stagedBytes=0
                // What waits to be merged is held next to the history itself, so it may take the memory the history leaves,
                // and never more than a whole history: the merge would turn the rest away again. A text that is already
                // saved is not held a second time, so restoring a backup over the history it was made from costs nothing.
                val entries=repo().state.entries
                savedTexts=HashMap<String,String>(entries.size*4/3+1).also { known -> for(entry in entries)known[entry.text]=entry.text }
                stagedRoom=minOf(IMPORT_BYTES,memoryRoom()-entries.sumOf { it.heapSize+48L })
            }
            else if(session!=importSession) throw StoreException("IMPORT_SESSION_EXPIRED")
            for(i in texts.indices) {
                val saved=savedTexts[texts[i]]
                stagedBytes+=64+(if(saved!=null)0 else heapBytes(texts[i],utf8Length(texts[i])))+2L*((titles[i]?.length?:0)+(folders[i]?.length?:0))
                if(stagedBytes>stagedRoom) { endImport();throw StoreException("IMPORT_TOO_LARGE") }
                staged.add(ImportItem(saved?:texts[i],times[i],pinned[i],titles[i],folders[i],sensitive[i],deadlines[i]))
            }
            if(!last) Bundle().apply { putBoolean("ok",true);putLong("session",importSession) }
            else {
                val items=ArrayList(staged);endImport()
                val result=repo().importEntries(items,raiseLimit,inOrder)
                notifyChanged()
                statusInternal().apply { putInt("added",result.added);putInt("merged",result.merged);putInt("skipped",result.skipped);putInt("removed",result.removed);putInt("expired",result.expired);putInt("refused",result.refused)
                    putBoolean("limitRaised",result.limitRaised);putBoolean("keptRepeats",result.keptRepeats) }
            }
        }
    }
    /** A backup's recorder settings, merged with this phone's protections; says what stayed as it was here. */
    override fun restoreSettings(limit:Int,duplicateMode:Int,captureSensitive:Boolean,autoDelete:Boolean,sensitiveMinutes:Int,maxAgeDays:Int,
        storageMb:Int,cleanFlags:Int,excludedApps:Array<String>):Bundle {
        requireOwner()
        // Checked in full before anything changes. The array comes over Binder, so its entries can be null.
        @Suppress("SENSELESS_COMPARISON")
        require(validLimit(limit) && DuplicateMode.entries.any { it.value==duplicateMode } && cleanFlags in 0..3 && sensitiveMinutes in 1..1440 &&
            maxAgeDays in 0..3650 && validStorage(storageMb) && excludedApps.size<=MAX_EXCLUDED_APPS && excludedApps.all { it!=null }) { "INVALID_SETTINGS" }
        return serial {
            val result=try {
                repo().restoreSettings(HistorySettings(limit,duplicateMode,captureSensitive,autoDelete,sensitiveMinutes,maxAgeDays,storageMb,cleanFlags,excludedApps.toList()))
            } finally { this.captureSensitive=repo().state.captureSensitive }
            notifyChanged()
            statusInternal().apply {
                putStringArrayList("kept",ArrayList(result.kept));putBoolean("keptLimit",result.keptLimit);putBoolean("keptAge",result.keptAge)
                putBoolean("keptStorage",result.keptStorage);putBoolean("keptSkipOff",result.keptSkipOff);putBoolean("keptAutoDeleteOff",result.keptAutoDeleteOff)
            }
        }
    }
    override fun deleteEntry(id:Long):Bundle { requireOwner();return serial {
        if(!repo().delete(id)) failure("ENTRY_MISSING") else { notifyChanged();statusInternal() }
    } }
    override fun undoDelete(token:Long):Bundle { requireOwner();return serial {
        try {
            val result=repo().undoDelete(token);notifyChanged()
            statusInternal().apply { putBoolean("undoAlreadyPresent",result==HistoryRepository.UndoResult.ALREADY_PRESENT) }
        } catch(error:StoreException) {
            if(error.reason!="UNDO_HISTORY_FULL" && error.reason!="UNDO_NOT_AVAILABLE")throw error
            statusInternal().apply { putBoolean("ok",false);putString("issue",error.reason) }
        }
    } }
    override fun dismissUndo(token:Long):Bundle { requireOwner();return serial {
        try { repo().dismissUndo(token);notifyChanged();statusInternal() }
        catch(error:StoreException) {
            if(error.reason!="UNDO_NOT_AVAILABLE")throw error
            statusInternal().apply { putBoolean("ok",false);putString("issue",error.reason) }
        }
    } }
    override fun clearHistory():Bundle { requireOwner();return serial { repo().clear(keepProtected=true);notifyChanged();statusInternal() } }
    override fun setLimit(limit:Int):Bundle { requireOwner();return serial { repo().setLimit(limit);notifyChanged();statusInternal() } }
    override fun setPaused(paused:Boolean):Bundle { requireOwner();return serial { repo().setPaused(paused);notifyChanged();statusInternal() } }
    override fun setDuplicateMode(mode:Int):Bundle { requireOwner();return serial {
        repo().setDuplicateMode(DuplicateMode.fromValue(mode));notifyChanged();statusInternal()
    } }
    override fun registerObserver(observer:IHistoryObserver) { requireOwner();callbacks.register(observer) }
    override fun unregisterObserver(observer:IHistoryObserver) { requireOwner();callbacks.unregister(observer) }
    override fun armTest(nonce:String):Bundle {
        requireOwner()
        return serial {
            check(bridge?.registered==true && repository!=null) { "CONNECT_FIRST" }
            synchronized(probe) { probe.arm(nonce,SystemClock.elapsedRealtime()) };statusInternal()
        }
    }
    override fun verifyStorage():Bundle {
        requireOwner()
        return serial {
            val verified=repo().verifyDurable()
            if(storageVerified!=verified) { storageVerified=verified;notifyChanged() }
            statusInternal()
        }
    }
    override fun destroy() {
        val caller=Binder.getCallingUid()
        if(caller!=ownerUid && caller!=2000 && caller!=0)throw SecurityException("SHIZUKU_OR_OWNER_REQUIRED")
        shutdownProcess()
    }
    private companion object {
        const val PREVIEW_LENGTH=180
        /** Memory one restore may take while it waits: two bytes for each stored byte of the largest history, as before. */
        const val IMPORT_BYTES=2L*MAX_SNAPSHOT_BYTES
        /** How long a start may take before the app is told it is still going on. */
        const val ATTACH_SECONDS=90L
        /** Answers that leave the history exactly as it was. */
        val REFUSALS=setOf("HISTORY_STORAGE_FULL","IMPORT_TOO_LARGE","EDIT_NO_ROOM","NOTE_NO_ROOM","NOTE_TEXT_SAVED")
        const val MAX_BULK=100_000
        /** Long enough for the picker's window to hand focus back. */
        const val PASTE_DELAY_MS=250L
        const val WAITING_IMAGES=app.klipino.core.MAX_COPIED_IMAGES
    }
    private fun shutdownProcess() {
        if(!stopping.compareAndSet(false,true))return
        // This also gates already-queued captures before draining the worker.
        leaseAlive=false
        expiryTask?.cancel(false);deadlines.shutdownNow()
        Thread({
            bridge?.close();worker.shutdown()
            val finished=try { worker.awaitTermination(5,TimeUnit.SECONDS) } catch (_:InterruptedException) { false }
            if(finished)slots.forEach { try { it.close() } catch (_:Exception) {} }
            callbacks.kill()
            // Never wait for the worker from the worker itself or race a live writer's FDs.
            kotlin.system.exitProcess(0)
        },"Klipino-stop").start()
    }
}

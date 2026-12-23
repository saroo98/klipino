package app.klipino.client

import android.content.*
import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.pm.PackageManager
import android.os.*
import app.klipino.BuildConfig
import app.klipino.R
import app.klipino.core.*
import app.klipino.daemon.ClipboardUserService
import app.klipino.ipc.IClipboardDaemon
import app.klipino.ipc.IHistoryObserver
import rikka.shizuku.Shizuku
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Preserve policy fields the user is not changing, rather than trusting an old UI page. */
internal fun IClipboardDaemon.changeSensitivePolicy(capture:Boolean?=null,autoDelete:Boolean?=null,minutes:Int?=null):Bundle {
    val current=status()
    // Before the history is loaded the recorder names no policy: nothing is written from guessed values.
    return if(!current.getBoolean("ok") || !current.containsKey("captureSensitive"))current else setSensitivePolicy(
        capture?:current.getBoolean("captureSensitive"),
        autoDelete?:current.getBoolean("autoDeleteSensitive"),
        minutes?:current.getInt("sensitiveMinutes"))
}

class DaemonClient(private val context: Context) {
    data class Row(val id:Long,val time:Long,val preview:String,val sensitive:Boolean=false,val expiry:Expiry?=null,
        val pinned:Boolean=false,val title:String?=null,val folder:String?=null,
        /** The preview is the whole text, so it can be copied without another read. */
        val complete:Boolean=false)
    data class Page(val status:Bundle,val rows:List<Row>,val total:Int,val generation:Long,val offline:Boolean,val issue:String="")
    data class TextResult(val text:String?,val issue:String="",val sensitive:Boolean=false,val expiry:Expiry?=null,
        val pinned:Boolean=false,val title:String?=null,val folder:String?=null)
    /** Which entries a page shows. */
    data class Filter(val pinnedOnly:Boolean=false,val folder:String?=null)
    // Asynchronous messages are not held behind a pending layout pass, so history updates show a frame sooner.
    private val main=Handler.createAsync(Looper.getMainLooper())
    /** Connection and changes run in order here; reads have their own thread so a save never delays the list. */
    private val io=Executors.newSingleThreadExecutor { r -> Thread(r,"Klipino-client") }
    private val reads=Executors.newSingleThreadExecutor { r -> Thread(r,"Klipino-reads") }
    private val changePosted=java.util.concurrent.atomic.AtomicBoolean(false)
    private val widgetPosted=java.util.concurrent.atomic.AtomicBoolean(false)
    /** When the widget was last asked to redraw after a change, in uptime. */
    @Volatile private var widgetAt=-10_000L
    private val listeners=LinkedHashSet<() -> Unit>()
    @Volatile private var remote:IClipboardDaemon?=null
    private var attaching:IClipboardDaemon?=null
    @Volatile var message="Not connected yet.";private set
    /** The label of the button a state shows, from the same table as the pages, so a message never names another one. */
    private fun button(state:Situation)=app.klipino.ui.RecorderWords.action(context,state).orEmpty()
    private var connectionIssue=""
    private var connecting=false
    private var manualApproval=false
    private var connectionEpoch=0
    val preferences=RecorderPreferences(context)
    @Volatile private var options=RecoveryOptions()
    private var boot:Int?=null
    @Volatile private var historyBoot=-1
    private var ready=false
    private var storageReady=false
    @Volatile var encryptionSecurity="Not confirmed";private set
    private var activatedThisSession=false
    private var pendingStop=false
    private var resumeOnConnect=false
    @Volatile private var resumed=false
    private var recoveryActive=false
    /** When Android was asked to start the recovery service, which has not reported back yet; 0 when it was not. Not asked twice meanwhile. */
    private var recoveryRequestedAt=0L
    private var retries=0
    private val retry=Runnable { connect(false) }
    var recoveryMessage="";private set
    private val args=Shizuku.UserServiceArgs(ComponentName(context,ClipboardUserService::class.java))
        .daemon(true).processNameSuffix("clipboard").debuggable(false).version(BuildConfig.VERSION_CODE).tag("klipino-v1")
    private val observer=object:IHistoryObserver.Stub() {
        // A burst of copies becomes one refresh.
        override fun onChanged() {
            if(changePosted.compareAndSet(false,true))main.post { changePosted.set(false);changed();refreshRecorderStatus() }
            // Home screen widgets show a copy within a quarter of a second, and redraw at most once every few seconds: a burst
            // of copies waits for the next turn, and the last change of a burst always gets its own redraw.
            if(widgetPosted.compareAndSet(false,true))main.postDelayed({
                widgetAt=SystemClock.uptimeMillis();widgetPosted.set(false);app.klipino.ui.HistoryWidget.refresh(context)
            },maxOf(250L,widgetAt+3_000-SystemClock.uptimeMillis()))
        }
    }
    private val connection:ServiceConnection=object:ServiceConnection {
        override fun onServiceConnected(name:ComponentName,binder:IBinder) {
            if(pendingStop || (!activatedThisSession && options.explicitlyStopped))return
            val service=IClipboardDaemon.Stub.asInterface(binder)
            attaching=service
            val epoch=connectionEpoch
            io.execute {
                var response:Bundle
                try {
                    binder.linkToDeath({ main.post { if(remote?.asBinder()===binder) disconnected("Recorder stopped.") } },0)
                    val material=HistoryKeys.load(context)
                    fun attach():Bundle {
                        val files=PrivateHistory.openAllForDaemon(context)
                        val transferredKey=material.bytes.copyOf()
                        return try {
                            historyBoot=AndroidHistoryClock(context).now().boot
                            service.attachJournaled(files[0],files[1],files[2],Shizuku.getBinder() ?: error("SHIZUKU_STOPPED"),transferredKey,material.storageId,historyBoot)
                        } finally { transferredKey.fill(0);files.forEach { it.close() } }
                    }
                    response=attach()
                    // A journal the recorder cannot read: once more with fresh files. When this app cannot read it either, it is
                    // kept aside first, and recording goes on from the last full snapshot.
                    if(!response.getBoolean("ok") && response.getString("issue")=="JOURNAL_UNREADABLE") {
                        PrivateHistory.setAsideUnreadableJournal(context);response=attach()
                    }
                    if(response.getBoolean("ok") && (response.getInt("encryptionVersion")!=1 ||
                        !java.security.MessageDigest.isEqual(response.getByteArray("storageIdentity"),material.storageId)))
                        throw StoreException("ENCRYPTION_IDENTITY_CHANGED")
                    // Kept on disk as well: a second Start, or a restart of the app, while the service is still down must not lose it.
                    // Once per process at most from the saved flag, so a failed write of it cannot undo a later Pause.
                    if(response.getBoolean("ok") && (resumeOnConnect || (!resumed && preferences.resumeOnConnect))) {
                        response=service.setPaused(false)
                        if(response.getBoolean("ok")) { resumed=true;preferences.markResumed() }
                    }
                    if(response.getBoolean("ok") && !recordConnected()) {
                        // Attach may already have registered the privileged listener. A failed
                        // setup or connection write must not leave an unreported recorder, and an
                        // unsaved connection must not let a later force stop look like a restart.
                        try { service.setPaused(true) } finally { Shizuku.unbindUserService(args,connection,true) }
                        response=Bundle().apply { putBoolean("ok",false);putString("issue","PREFERENCES_NOT_SAVED") }
                    }
                    if(response.getBoolean("ok")) {
                        // Not saved only means the next connection replaces this recorder once more.
                        try { preferences.markRecorderInstall(installTime()) } catch (_:Exception) { }
                        service.registerObserver(observer);flushInbox(service);syncImages(service)
                    }
                } catch(t:Throwable) {
                    val code=if(t is StoreException)t.reason else "CONNECT_FAILED_${t.javaClass.simpleName}"
                    response=Bundle().apply { putBoolean("ok",false);putString("issue",code) }
                }
                main.post {
                    if(attaching===service)attaching=null
                    if(epoch!=connectionEpoch || pendingStop) {
                        io.execute { try { service.unregisterObserver(observer) } catch (_:Exception) {} }
                        return@post
                    }
                    connecting=false
                    if(response.getBoolean("ok")) {
                        options=preferences.options();remote=service;message="Connected";connectionIssue="";resumeOnConnect=false
                        rememberRecorderStatus(response)
                        cancelRetries();startRecoveryIfAllowed();RecorderAlerts.cancel(context)
                        // Include changes between attachment and observer registration.
                        refreshRecorderStatus()
                        // A text shared while this connection was being made went to the inbox after it was
                        // emptied above. Shares queued before this point run first, so this pass takes them.
                        io.execute { flushInbox(service) }
                    } else {
                        remote=null;connectionIssue=response.getString("issue").orEmpty()
                        message="Connection failed: $connectionIssue";cancelRetries()
                    }
                    changed()
                }
            }
        }
        override fun onServiceDisconnected(name:ComponentName) { disconnected("Recorder disconnected.") }
    }
    init {
        Shizuku.addBinderReceivedListenerSticky { main.post {
            if(ready){cancelRetries();startRecoveryIfAllowed();connect(false)} else changed()
        } }
        Shizuku.addBinderDeadListener { main.post { disconnected("Service stopped. Start it again, then reconnect.") } }
        Shizuku.addRequestPermissionResultListener { requestCode, grant ->
            if(requestCode==71)main.post {
                val granted=grant==PackageManager.PERMISSION_GRANTED
                // Shizuku and Shizuku-Next also return a one-time refusal when the phone limits ADB.
                manualApproval=!granted && (serviceIsSui() || managerPackage()!=SHIZUKU_MANAGER)
                if(granted && !pendingStop && activatedThisSession && !options.explicitlyStopped)connectAllowed()
                else { connecting=false;message=app.klipino.ui.RecorderWords.meaning(context,situation());changed() }
            }
        }
        io.execute {
            try {
                val exits=context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null,0,16)
                // An update of the app ends it with a force stop of its own: that is not the user's stop.
                val updated=installTime()
                fun newStop(exit:ApplicationExitInfo,update:Long)=isNewUserStop(exit.timestamp,exit.reason==ApplicationExitInfo.REASON_USER_REQUESTED,
                    preferences.explicitStartTime,preferences.acknowledgedExit,exit.description,context.packageName,update)
                val stop=exits.firstOrNull { newStop(it,updated) }
                // Marked as seen, so that after a later update it is not read as the user's stop.
                val seen=maxOf(stop?.timestamp ?: 0,exits.filter { newStop(it,0) }.maxOfOrNull { it.timestamp } ?: 0)
                // Sui restarts Klipino to apply the user's answer while Connect is still
                // unfinished. That is not a stop: the Connect continues in this process.
                val continueConnect=stop!=null && isRestartDuringConnect(stop.timestamp,preferences.explicitStartTime,preferences.waitingForService)
                if(seen>0 && !(if(stop==null || continueConnect)preferences.acknowledgeExit(seen) else preferences.stop(seen)))
                    error("PREFERENCES_NOT_SAVED")
                val loaded=preferences.options();val marker=preferences.bootCount()
                historyBoot=marker?:-1
                val prepared=try { prepareStorage();true } catch (_:Exception) { false }
                main.post {
                    options=loaded;boot=marker;ready=true;storageReady=prepared
                    if(continueConnect)activatedThisSession=true
                    startRecoveryIfAllowed()
                    if(continueConnect)connectAllowed() else connect(false)
                    // Never stop silently, also when the service did not come back by itself (after the phone restarted, for example).
                    main.postDelayed({
                        if(!connected() && !connecting && !pendingStop && mayRecover(options,boot,activatedThisSession))RecorderAlerts.stillStopped(context,situation())
                    },START_ALERT_DELAY_MS)
                }
            } catch (_:Exception) {
                main.post { ready=true;untried=false;message="Cannot verify the previous stop, so the recorder waits for you to start it.";changed() }
            }
        }
    }
    private fun prepareStorage() {
        val material=PrivateHistory.prepare(context) { stopPreviousWriter() }
        encryptionSecurity=material.security
    }
    private fun installTime()=context.packageManager.getPackageInfo(context.packageName,0).lastUpdateTime
    private fun stopPreviousWriter(onlyIfOutdated:Boolean=false) {
        if(!PrivateHistory.hasHistory(context)) {
            val installed=context.packageManager.getPackageInfo(context.packageName,0)
            if(installed.firstInstallTime==installed.lastUpdateTime)return
        }
        // A missing provider Binder is not proof that an old recorder has stopped.
        if(!Shizuku.pingBinder()) {
            throw StoreException("START_SHIZUKU_TO_UPGRADE_HISTORY")
        }
        if(Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED)
            throw StoreException("ALLOW_SHIZUKU_TO_UPGRADE_HISTORY")
        val received=CountDownLatch(1)
        val old=AtomicReference<IBinder?>()
        val temporary=object:ServiceConnection {
            override fun onServiceConnected(name:ComponentName,binder:IBinder) { old.set(binder);received.countDown() }
            override fun onServiceDisconnected(name:ComponentName) { received.countDown() }
        }
        try {
            val version=Shizuku.peekUserService(args,temporary)
            // The recorder outlives the app: one attached before the app was last installed runs the replaced code, also under the same version.
            if(version<0 || (onlyIfOutdated && version==BuildConfig.VERSION_CODE && preferences.recorderInstall==installTime()))return
            if(!received.await(8,TimeUnit.SECONDS))throw StoreException("PREVIOUS_RECORDER_NOT_CONFIRMED")
            val binder=old.get() ?: throw StoreException("PREVIOUS_RECORDER_NOT_CONFIRMED")
            val dead=CountDownLatch(1)
            val death=IBinder.DeathRecipient { dead.countDown() }
            if(binder.isBinderAlive) {
                binder.linkToDeath(death,0)
                try {
                    Shizuku.unbindUserService(args,temporary,true)
                    if(!dead.await(8,TimeUnit.SECONDS) && binder.isBinderAlive)throw StoreException("PREVIOUS_RECORDER_NOT_STOPPED")
                } finally { try { binder.unlinkToDeath(death,0) } catch (_:Exception) {} }
            }
        } finally { try { Shizuku.unbindUserService(args,temporary,false) } catch (_:Exception) {} }
    }
    fun addListener(listener:()->Unit) { listeners.add(listener) }
    fun removeListener(listener:()->Unit) { listeners.remove(listener) }
    /** The state as it was last told to the surfaces that are not asked but told: the widget and an alert. */
    @Volatile var told:Situation?=null;private set
    private fun changed() {
        listeners.toList().forEach { it() }
        // The widget names a state that needs the person, so it is drawn again when that changes.
        val now=situation();if(now!=told) {
            told=now;app.klipino.ui.HistoryWidget.update(context)
            if(connected() && now.fault && !pendingStop)RecorderAlerts.stopped(context,now)
            else RecorderAlerts.follow(context,now)
        }
    }
    private fun disconnected(reason:String,issue:String="") {
        val wasConnected=remote!=null;untried=false
        connectionEpoch++;connecting=false;remote=null;attaching=null;message=reason;connectionIssue=issue;changed();scheduleRetry()
        // Never stop silently: if reconnecting does not succeed soon, say so.
        if(wasConnected)main.postDelayed({
            if(!connected() && !pendingStop && !options.explicitlyStopped)RecorderAlerts.stopped(context,situation())
        },ALERT_DELAY_MS)
    }
    /** Texts shared while offline: import them now, then forget them. */
    private fun flushInbox(service:IClipboardDaemon) {
        val waiting=try { LocalInbox.items(context) } catch (_:Exception) { emptyList() }
        if(waiting.isEmpty())return
        try {
            // In Binder-sized batches: several long texts together exceed one transaction. Like any
            // other new text these obey the history limit; only a restore may raise it.
            val result=importBatches(service,waiting.map { ImportItem(it.text,it.time,it.pinned,it.title,it.folder) },raiseLimit=false)
            if(result.getBoolean("ok"))LocalInbox.remove(context,waiting)
        } catch (_:Exception) { }
    }
    /** Saves shared text or a new note: through the recorder when connected, otherwise in the encrypted inbox. */
    fun saveShared(text:String,title:String?=null,folder:String?=null,pinned:Boolean=false,callback:(Boolean)->Unit) {
        val service=remote
        io.execute {
            fun later()=LocalInbox.add(context,text,pinned=pinned,title=title,folder=folder)
            val saved=try {
                if(service!=null && service.asBinder().isBinderAlive) service.addNote(text,title,folder,pinned).getBoolean("ok")
                else later()
            } catch (_:Exception) { later() }
            main.post { callback(saved);changed() }
        }
    }
    fun connected()=remote?.asBinder()?.isBinderAlive==true
    /** "Delete after" is kept with the history; saved images follow it. */
    private fun noteAge(page:Page) { if(page.status.containsKey("maxAgeDays"))ImageStore.maxAge(context,page.status.getInt("maxAgeDays")) }
    /** Tells the recorder whether copied images are kept, and lets its shell identity reach the image store. */
    private fun syncImages(service:IClipboardDaemon) {
        try {
            val enabled=ImageStore.limit(context)>0
            val write=android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            // With images off the recorder has no reason to keep its way in.
            if(enabled)context.grantUriPermission("com.android.shell",ImageProvider.inbox(context),write)
            else context.revokeUriPermission("com.android.shell",ImageProvider.inbox(context),write)
            service.setImages(enabled)
        } catch(_:Throwable) {}
    }
    fun imagesChanged() { val service=remote ?: return;io.execute { syncImages(service) } }
    /** Paste after picking: asks the recorder to paste into the app the picker is returning to. */
    fun paste() { val service=remote ?: return;io.execute { try { service.paste() } catch(_:Throwable) {} } }
    /** True when the service is Sui, which can give Klipino Shell access instead of root. */
    fun serviceIsSui():Boolean=try { rikka.sui.Sui.isSui() } catch (_:Throwable) { false }
    /** First setup and "no longer waiting on the service app" must both be saved. */
    private fun recordConnected():Boolean=(preferences.options().setupCompleted || preferences.completeSetup()) &&
        (!preferences.waitingForService || preferences.markConnected())
    /** The user's explicit Connect now waits for their answer in the service app (Sui restarts
     * Klipino to apply it). A failed write only means that restart counts as a stop. */
    private fun waitForService() { if(activatedThisSession)io.execute { preferences.markWaitingForService() } }
    val initialized get()=ready
    fun expired(expiry:Expiry?)=expiry?.expired(HistoryTime(historyBoot,SystemClock.elapsedRealtime()))==true
    fun expiryDelay(expiry:Expiry?)=expiry?.let { if(expired(it))0L else (it.elapsed-SystemClock.elapsedRealtime()).coerceAtLeast(0) }
    private fun rows(bundle:Bundle):List<Row> {
        val ids=bundle.getLongArray("ids")?:longArrayOf()
        val times=bundle.getLongArray("times")?:longArrayOf()
        val previews=bundle.getStringArray("previews")?:emptyArray()
        val marked=bundle.getBooleanArray("sensitive")
        val boots=bundle.getIntArray("expiryBoots")
        val deadlines=bundle.getLongArray("expiryTimes")
        val pinned=bundle.getBooleanArray("pinned");val complete=bundle.getBooleanArray("complete")
        val titles=bundle.getStringArray("titles");val folders=bundle.getStringArray("entryFolders")
        return ids.indices.map { i -> Row(ids[i],times[i],previews[i],marked?.getOrNull(i)?:false,
            deadlines?.getOrNull(i)?.takeIf { it>0 }?.let { Expiry(boots?.getOrNull(i)?:-1,it) },
            pinned?.getOrNull(i)?:false,titles?.getOrNull(i),folders?.getOrNull(i),complete?.getOrNull(i)?:false) }
    }
    private fun row(entry:Entry,query:String,shown:Boolean)=Row(entry.id,entry.timestamp,listPreview(entry.text,query,entry.sensitive,shown),entry.sensitive,entry.expiry,
        entry.pinned,entry.title,entry.folder,!entry.sensitive && entry.text.length<=180)
    private fun policy(bundle:Bundle,snapshot:Snapshot) {
        bundle.putBoolean("captureSensitive",snapshot.captureSensitive)
        bundle.putBoolean("autoDeleteSensitive",snapshot.autoDeleteSensitive)
        bundle.putInt("sensitiveMinutes",snapshot.sensitiveMinutes)
    }
    fun installedManagers()=MANAGERS.filter {
        context.packageManager.getLaunchIntentForPackage(it)!=null
    }
    companion object {
        const val ALERT_DELAY_MS=20_000L
        /** A service that starts by itself after a restart needs longer than a lost connection does. */
        const val START_ALERT_DELAY_MS=90_000L
        const val HELPER_START_TIMEOUT_MS=12_000L
        private const val RECOVERY_REQUEST_MS=10_000L
        /** Added to the 30 seconds a connection may take while the recorder is loading the history. */
        const val LARGE_HISTORY_EXTRA_MS=75_000L
        private const val IMPORT_BATCH_BYTES=256*1024
        private const val SHIZUKU_MANAGER="moe.shizuku.privileged.api"
        /** Must match the manifest's package queries. */
        val MANAGERS=listOf(SHIZUKU_MANAGER,"com.churan.shizako",
            "eu.darken.porter","com.hamondev.shevery","af.shizuku.plus.api")
    }
    /** A shortcut is safe only when the installed manager is unambiguous. */
    fun managerPackage():String?=installedManagers().singleOrNull()
    /** As the recorder last reported it. */
    @Volatile private var pausedNow=false
    private var activeNow=false
    private var recorderIssue=""
    /** Keep only the recorder's health for the notification, tile and widget. A refused command
     * can carry its own issue even while the recorder is healthy, so only use actual status here. */
    private fun rememberRecorderStatus(status:Bundle):Boolean {
        val paused=status.getBoolean("paused")
        val active=status.getBoolean("active",!paused)
        val issue=status.getString("issue").orEmpty()
        if(paused==pausedNow && active==activeNow && issue==recorderIssue)return false
        pausedNow=paused;activeNow=active;recorderIssue=issue
        return true
    }
    private var readingStatus=false
    private var statusAgain=false
    /** A failed save leaves the connection alive. The observer has no payload and no screen
     * may be open, so check status off the UI thread, in order with commands. One read at a
     * time, with a burst folded into a single follow-up for the latest connection. */
    private fun refreshRecorderStatus() {
        val service=remote ?: return
        if(pendingStop)return
        if(readingStatus) { statusAgain=true;return }
        val epoch=connectionEpoch
        readingStatus=true
        io.execute {
            val status=try { service.status() } catch (_:Exception) { null }
            main.post {
                readingStatus=false
                if(statusAgain) { statusAgain=false;refreshRecorderStatus() }
                else if(remote===service && epoch==connectionEpoch && !pendingStop && status!=null &&
                    status.getBoolean("ok") && rememberRecorderStatus(status))changed()
            }
        }
    }
    /** Connected but not saving: the ongoing notification says so. */
    fun paused()=connected() && pausedNow
    fun connectionStage():ConnectionStage = try {
        when {
            connected() -> ConnectionStage.CONNECTED
            connecting -> ConnectionStage.CONNECTING
            !Shizuku.pingBinder() -> if(installedManagers().isEmpty())
                ConnectionStage.MISSING else ConnectionStage.STOPPED
            Shizuku.getVersion()<MIN_SERVICE_API -> ConnectionStage.OUTDATED
            Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED ->
                if(manualApproval || Shizuku.shouldShowRequestPermissionRationale()) ConnectionStage.DENIED else ConnectionStage.PERMISSION
            else -> serviceStage(Shizuku.getVersion(),Shizuku.getUid()) ?: ConnectionStage.FAILED
        }
    } catch (_:Exception) { ConnectionStage.STOPPED }
    /** True until this session tries to connect or meets a problem. Main thread only. */
    private var untried=true
    /** Not connected and, by the owner's own settings, not reconnecting by itself. Nothing has gone wrong: it waits for a tap. */
    fun waitingForOwner():Boolean=ready && untried && remote==null && !connecting && connectionIssue.isEmpty() && !pendingStop &&
        !options.explicitlyStopped && !mayRecover(options,boot,activatedThisSession)
    /** The service app refuses to ask again, so only its own list of authorised apps can allow Klipino. */
    fun permissionBlocked():Boolean=try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED && Shizuku.shouldShowRequestPermissionRationale()
    } catch (_:Exception) { false }
    fun connect(askPermission:Boolean) {
        if(askPermission) {
            if(pendingStop)return
            io.execute {
                val wasStopped=preferences.options().explicitlyStopped
                val saved=preferences.activate(wasStopped);val loaded=preferences.options();val marker=preferences.bootCount()
                main.post {
                    untried=false
                    if(!saved){message="Could not save recording preferences. Try again.";changed();return@post}
                    options=loaded;boot=marker;ready=true;activatedThisSession=true
                    resumeOnConnect=resumeOnConnect || wasStopped;cancelRetries()
                    if(wasStopped) {
                        try { Shizuku.unbindUserService(args,connection,true) } catch (_:Exception) { }
                        remote=null;connecting=false;connectionEpoch++
                    }
                    startRecoveryIfAllowed()
                    connectAllowed(true)
                }
            }
            return
        }
        if(!ready || pendingStop || !mayConnect(options,boot,false,activatedThisSession)) {
            // Also met after the service app took access away (that looks like a stop of their own), so no button is named.
            if(options.explicitlyStopped && options.setupCompleted)message="Recorder stopped by you."
            changed();return
        }
        // Opening the app is the step a refused background start asks for, also while the recorder is still connected.
        startRecoveryIfAllowed()
        connectAllowed()
    }
    private fun connectAllowed(askPermission:Boolean=false) {
        untried=false
        if(connected()) {
            if(askPermission && !connecting) {
                connecting=true;connectionEpoch++
                connection.onServiceConnected(ComponentName(context,ClipboardUserService::class.java),remote!!.asBinder())
            } else changed()
            return
        }
        if(connecting)return
        try {
            if(!Shizuku.pingBinder()) { message="Start or restart your compatible service, then reconnect.";changed();return }
            if(Shizuku.getVersion()<MIN_SERVICE_API) { message=app.klipino.ui.RecorderWords.text(context,R.string.outdated_body);changed();return }
            if(Shizuku.checkSelfPermission()!=PackageManager.PERMISSION_GRANTED) {
                message=if(connectionStage()==ConnectionStage.DENIED)"Allow Klipino in your service app's authorised applications."
                    else "Tap ${button(Situation.ACCESS_NEEDED)}, then allow Klipino in your service app."
                if(askPermission) {
                    waitForService()
                    if(Shizuku.shouldShowRequestPermissionRationale()) message="Allow Klipino in your service app's authorised applications."
                    else Shizuku.requestPermission(71)
                }
                changed();return
            }
            when(serviceStage(Shizuku.getVersion(),Shizuku.getUid())) {
                ConnectionStage.ROOT_MODE -> { waitForService();message=app.klipino.ui.RecorderWords.text(context,if(serviceIsSui())R.string.sui_shell_body else R.string.root_mode_body);changed();return }
                null -> Unit
                else -> { message=app.klipino.ui.RecorderWords.text(context,R.string.unsupported_body);changed();return }
            }
            if(!storageReady) {
                connecting=true;message="Checking private history…";changed()
                io.execute {
                    val issue=try { prepareStorage();"" } catch(e:Exception) { readIssue(e) }
                    main.post {
                        connecting=false;storageReady=issue.isEmpty()
                        if(storageReady)connectAllowed(askPermission) else {message="History protection needs attention: $issue";changed()}
                    }
                }
                return
            }
            connecting=true
            if(askPermission || connectionIssue!="HELPER_START_TIMEOUT")connectionIssue=""
            message="Connecting recorder and checking private storage…";changed()
            val epoch=++connectionEpoch
            var bindRequested=false
            io.execute {
                // Also confirm replacement of an older encrypted recorder before
                // a new version attaches another writer to the same files.
                val issue=try { stopPreviousWriter(onlyIfOutdated=true);"" } catch(e:Exception) { readIssue(e) }
                main.post {
                    if(!connecting || epoch!=connectionEpoch)return@post
                    if(issue.isNotEmpty())disconnected("Cannot replace recorder: $issue")
                    else try { Shizuku.bindUserService(args,connection);bindRequested=true }
                    catch(t:Throwable) { disconnected("Cannot connect: ${t.javaClass.simpleName}") }
                }
            }
            // A started recorder attaches within a few seconds; one that never starts stays silent.
            main.postDelayed({ if(connecting && epoch==connectionEpoch && bindRequested && attaching==null)
                disconnected(context.getString(R.string.helper_start_failed_message),"HELPER_START_TIMEOUT") },HELPER_START_TIMEOUT_MS)
            val timedOut=Runnable { if(connecting && epoch==connectionEpoch) {
                if(bindRequested && attaching==null)disconnected(context.getString(R.string.helper_start_failed_message),"HELPER_START_TIMEOUT")
                else disconnected("Connection timed out. Check Shizuku.","CONNECTION_TIMEOUT")
            } }
            // A recorder that has started and is reading a large history is at work, not lost: it is given the time
            // a full history needs on a slow phone before the connection counts as timed out.
            main.postDelayed({ if(connecting && epoch==connectionEpoch && attaching!=null)main.postDelayed(timedOut,LARGE_HISTORY_EXTRA_MS) else timedOut.run() },30_000)
        } catch(t:Throwable) { disconnected("Cannot connect: ${t.javaClass.simpleName}") }
    }
    /**
     * What a page for the app's list, Quick copy or the picker asks for, from Privacy: whether a search leaves sensitive text out,
     * and whether sensitive text comes with its text. It never does while the phone is locked.
     */
    private fun flags(filter:Filter):Int {
        val settings=app.klipino.ui.AppSettings(context)
        val locked=context.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked!=false
        return (if(filter.pinnedOnly)VIEW_PINNED else 0) or (if(settings.excludeSensitiveSearch)VIEW_NO_SENSITIVE else 0) or
            (if(!settings.hideSensitive && !locked)VIEW_SENSITIVE_TEXT else 0)
    }
    /** One screen's page reads. A newer request or [cancel] from the same screen makes its older
     * reads stale; other screens are unaffected. Android stops a closing screen after the next
     * one has started, so an app-wide token would drop the new screen's first page. */
    class PageReads {
        internal val latest=AtomicLong(0)
        fun cancel() { latest.incrementAndGet() }
    }
    fun requestPage(pageReads:PageReads,query:String,offset:Int,filter:Filter=Filter(),count:Int=40,callback:(Page)->Unit) {
        val service=remote
        val token=pageReads.latest.incrementAndGet()
        reads.execute {
            if(token!=pageReads.latest.get())return@execute
            val result=try {
                if(service!=null && service.asBinder().isBinderAlive) {
                    // Status and rows arrive in one call.
                    val page=service.view(query.take(512),offset,count,flags(filter),filter.folder)
                    if(!page.getBoolean("ok")) Page(page,emptyList(),0,0,false,page.getString("issue")?:"READ_FAILED")
                    else Page(page,rows(page),page.getInt("total"),page.getLong("generation"),false)
                } else {
                    offlinePage(query,offset,filter,count)
                }
            } catch(t:Exception) {
                if(t is RemoteException) {
                    main.post { if(remote===service)disconnected("Recorder disconnected. Saved history is available offline.") }
                    try { offlinePage(query,offset,filter,count) } catch(failure:Exception){failedPage(failure,true)}
                } else failedPage(t,service==null)
            }
            noteAge(result)
            main.post { if(token==pageReads.latest.get()) {
                stamp(result.status)
                callback(result.copy(rows=result.rows.filterNot { expired(it.expiry) }))
            } }
        }
    }
    /** What only this side knows, added to every status that is handed out: with it any surface can name the recorder's state. Main thread only. */
    private fun stamp(status:Bundle)=status.apply {
        putString("encryptionSecurity",encryptionSecurity);putString("connectionMessage",message)
        putString("connectionIssue",connectionIssue);putBoolean("waitingForOwner",waitingForOwner())
        // Until the saved choices are read nothing can be said yet about a stop or a start.
        putString("connectionStage",(if(ready)connectionStage() else ConnectionStage.CONNECTING).name)
        putBoolean("serviceIsSui",serviceIsSui());putBoolean("explicitStop",options.explicitlyStopped)
        putBoolean("firstSetup",!options.setupCompleted)
    }
    /** The recorder's state as every surface names it. [status] is the last status the caller read, when it has one. Main thread only. */
    fun situation(status:Bundle?=null):Situation=
        app.klipino.ui.situationOf(stamp(if(status==null)Bundle().apply {
            if(connected()) { putBoolean("paused",pausedNow);putBoolean("active",activeNow);putString("issue",recorderIssue) }
        } else Bundle(status)),!connected())
    private fun cancelRetries() { main.removeCallbacks(retry);retries=0 }
    private fun scheduleRetry() {
        main.removeCallbacks(retry)
        if(!recoveryActive || pendingStop || !mayRecover(options,boot,activatedThisSession))return
        val delays=longArrayOf(1000,3000,10_000)
        if(retries>=delays.size || !Shizuku.pingBinder())return
        main.postDelayed(retry,delays[retries++])
    }
    /** Shows the recorder notification again, for example once notifications were allowed. */
    fun refreshRecoveryNotice() {
        if(recoveryActive)try { context.startService(Intent(context,RecordingRecoveryService::class.java).setAction(RecordingRecoveryService.REFRESH)) } catch (_:Exception) { }
    }
    fun setRecoveryActive(value:Boolean) {
        recoveryActive=value;recoveryRequestedAt=0
        if(value)recoveryMessage=""
        if(value){cancelRetries();connect(false)} else main.removeCallbacks(retry)
    }
    fun recoveryAllowed()=ready && !pendingStop && mayRecover(options,boot,activatedThisSession)
    fun shouldStopRecovery()=ready && !pendingStop && !recoveryAllowed()
    private fun startRecoveryIfAllowed() {
        // A request that never reported back, refused or not, does not hold off the next one for long.
        if(!recoveryAllowed() || recoveryActive || (recoveryRequestedAt>0 && SystemClock.elapsedRealtime()-recoveryRequestedAt<RECOVERY_REQUEST_MS))return
        try { context.startForegroundService(Intent(context,RecordingRecoveryService::class.java));recoveryRequestedAt=SystemClock.elapsedRealtime() }
        catch (_:Exception) { recoveryRefused() }
    }
    /** Android started the recovery service but did not let it run in the foreground. */
    fun recoveryRefused() { recoveryRequestedAt=0;recoveryMessage="Android limited background recovery. Open the app to enable it.";changed() }
    fun updateRecovery(automatic:Boolean?=null,afterBoot:Boolean?=null,callback:(Boolean)->Unit) {
        io.execute {
            val saved=(automatic?.let { preferences.setAutomatic(it) } ?: true) &&
                (afterBoot?.let { preferences.setAfterBoot(it) } ?: true)
            val loaded=preferences.options();val marker=preferences.bootCount()
            main.post {
                options=loaded;boot=marker
                if(!recoveryAllowed()) { main.removeCallbacks(retry);context.stopService(Intent(context,RecordingRecoveryService::class.java)) }
                else startRecoveryIfAllowed()
                callback(saved);changed()
            }
        }
    }
    fun stopRecording(callback:(Bundle)->Unit) {
        if(pendingStop)return
        pendingStop=true;connectionEpoch++;main.removeCallbacks(retry)
        val service=remote ?: attaching
        io.execute {
            val result=Bundle()
            if(!preferences.stop()) {
                result.putBoolean("ok",false);result.putString("issue","PREFERENCES_NOT_SAVED")
            } else {
                try {
                    try {
                        if(service?.asBinder()?.isBinderAlive==true) {
                            val paused=service.setPaused(true)
                            check(paused.getBoolean("ok")) { paused.getString("issue","PAUSE_NOT_SAVED").orEmpty() }
                        }
                    } finally {
                        // A failed pause write must not leave the independent helper capturing.
                        if(Shizuku.pingBinder())Shizuku.unbindUserService(args,connection,true)
                    }
                    result.putBoolean("ok",true)
                } catch (_:Exception) { result.putBoolean("ok",false);result.putString("issue","STOP_NOT_CONFIRMED_RETRY") }
            }
            val loaded=preferences.options()
            main.post {
                // The stop moved the epoch, so an in-flight connect can no longer finish
                // and its timeout no longer fires. Never leave the UI stuck on Connecting.
                options=loaded;pendingStop=false;connecting=false;attaching=null
                if(options.explicitlyStopped) {
                    activatedThisSession=false
                    remote=null;connecting=false;connectionIssue="";message="Recorder stopped by you. Tap ${button(Situation.STOPPED_BY_YOU)} to record again."
                    // The person stopped it and knows: no notification stays, neither the ongoing one nor an alert.
                    context.stopService(Intent(context,RecordingRecoveryService::class.java));RecorderAlerts.cancel(context)
                }
                callback(result);changed()
            }
        }
    }
    /** Independent bounded read: a tile or picker must not invalidate the Activity's pagination. */
    fun requestLatest(count:Int=3,query:String="",filter:Filter=Filter(),callback:(Page)->Unit) {
        require(count in 1..200)
        val service=remote
        reads.execute {
            val result=try {
                if(service!=null && service.asBinder().isBinderAlive) {
                    val page=service.view(query.take(512),0,count,flags(filter),filter.folder)
                    if(!page.getBoolean("ok")) Page(page,emptyList(),0,0,false,page.getString("issue")?:"READ_FAILED")
                    else Page(page,rows(page),page.getInt("total"),page.getLong("generation"),false)
                } else offlinePage(query,0,filter,count)
            } catch (_:Exception) { try { offlinePage(query,0,filter,count) } catch(e:Exception){failedPage(e,true)} }
            noteAge(result)
            main.post {
                stamp(result.status)
                callback(result.copy(rows=result.rows.filterNot { expired(it.expiry) }))
            }
        }
    }
    /**
     * For the home screen widget: a page, or one entry, straight from the recorder on the caller's thread, never from the
     * saved file. Null while it is not connected or when the read fails; a recorder that died on the way is noticed as on any read.
     */
    fun livePage(pinnedOnly:Boolean,offset:Int,count:Int):Page?=live { service ->
        // Never with VIEW_SENSITIVE_TEXT: the widget shows no sensitive text, whatever the app's own list shows.
        val page=service.view("",offset,count,if(pinnedOnly)VIEW_PINNED else 0,null)
        if(page.getBoolean("ok"))Page(page,rows(page),page.getInt("total"),page.getLong("generation"),false) else null
    }
    fun liveText(id:Long):TextResult?=live { service ->
        val entry=service.entry(id)
        if(entry.getBoolean("ok"))TextResult(entry.getString("text"),sensitive=entry.getBoolean("sensitive"),pinned=entry.getBoolean("pinned"),title=entry.getString("title")) else null
    }
    private fun <T> live(read:(IClipboardDaemon)->T?):T? {
        val service=remote ?: return null
        return try { if(service.asBinder().isBinderAlive)read(service) else null }
        catch(_:RemoteException) { main.post { if(remote===service)disconnected("Recorder disconnected. Saved history is available offline.") };null }
        catch(_:Exception) { null }
    }
    /**
     * The saved history as it is read without the recorder. Where nothing was ever saved (a new install, or the app's data
     * was cleared) there is no key yet and no file to read: that is an empty history, not one that cannot be read. A key
     * that is missing while history files exist still fails, and the person is told.
     */
    private fun savedHistory(aged:Boolean=true):Snapshot {
        val neverSaved=!HistoryKeys.exists(context) && context.noBackupFilesDir.listFiles { file -> file.name.startsWith("history-") && file.length()>0 }.isNullOrEmpty()
        return if(neverSaved)Snapshot() else PrivateHistory.readOffline(context,aged)
    }
    private fun offlinePage(query:String,offset:Int,filter:Filter=Filter(),count:Int=40):Page {
        val snapshot=savedHistory()
        historyBoot=AndroidHistoryClock(context).now().boot
        val flags=flags(filter);val noSensitive=flags and VIEW_NO_SENSITIVE!=0;val wanted=TextQuery(query)
        val matched=snapshot.entries.filter { entry ->
            (!filter.pinnedOnly || entry.pinned) && inFolder(entry,filter.folder) &&
                (query.isEmpty() || !(noSensitive && entry.sensitive) && (wanted.inside(entry.text) || entry.title?.let(wanted::inside)==true))
        }
        val status=Bundle().apply {
            putInt("count",snapshot.entries.size);putInt("limit",snapshot.limit);putBoolean("paused",snapshot.paused)
            putInt("pinnedCount",snapshot.entries.count { it.pinned })
            putInt("protectedCount",snapshot.entries.count { it.isProtected })
            putStringArray("folders",snapshot.entries.mapNotNullTo(java.util.TreeSet(String.CASE_INSENSITIVE_ORDER)) { it.folder }.toTypedArray())
            putInt("maxAgeDays",snapshot.maxAgeDays);putInt("storageMb",snapshot.storageMb);putInt("cleanFlags",snapshot.cleanFlags)
            putStringArray("excludedApps",snapshot.excludedApps.toTypedArray())
            putInt("duplicateMode",snapshot.duplicateMode.value);putBoolean("explicitStop",options.explicitlyStopped)
            policy(this,snapshot);putInt("encryptionVersion",1);putString("encryptionSecurity",encryptionSecurity)
            putBoolean("bootIdentityKnown",historyBoot>=0)
        }
        val shown=flags and VIEW_SENSITIVE_TEXT!=0
        return Page(status,matched.drop(offset).take(count).map { row(it,query,shown) },matched.size,snapshot.generation,true)
    }
    /** Every entry, offline, for export and timeline context. Works without the recorder. */
    fun readAll(callback:(Snapshot?,String)->Unit) {
        reads.execute {
            // While connected the recorder decides what is past "Delete after", so an export matches the list on screen.
            val live=connected()
            val result=try { savedHistory(aged=!live) to "" } catch(e:Exception) { null to readIssue(e) }
            // While connected the list comes from the recorder, so a copy kept for the next read would only take memory.
            if(live)PrivateHistory.release()
            main.post { callback(result.first,result.second) }
        }
    }
    /** Position of an entry in the full history, or -1. */
    fun locate(id:Long,callback:(Int)->Unit) {
        val service=remote
        reads.execute {
            val position=try {
                if(service!=null && service.asBinder().isBinderAlive) service.locate(id).getInt("position",-1)
                else savedHistory().entries.indexOfFirst { it.id==id }
            } catch (_:Exception) { -1 }
            main.post { callback(position) }
        }
    }
    /** How many entries these age and storage limits would delete now; null when the recorder cannot tell, as an older one cannot. */
    fun retentionDeletes(maxAgeDays:Int,storageMb:Int,callback:(Int?)->Unit) {
        val service=remote
        reads.execute {
            // An older recorder does not know the call and answers with nothing.
            val count=try { (service?.retentionPreview(maxAgeDays,storageMb) as Bundle?)?.takeIf { it.getBoolean("ok") }?.getInt("deletes",-1)?.takeIf { it>=0 } } catch (_:Exception) { null }
            main.post { callback(count) }
        }
    }
    /** How many entries unpinning [ids] ([unpin]) or taking them out of their folder ([unfile]) would delete now; null when the recorder cannot tell. */
    fun protectionDeletes(ids:LongArray,unpin:Boolean,unfile:Boolean,callback:(Int?)->Unit) {
        val service=remote
        reads.execute {
            // An older recorder does not know the call; it also deletes nothing when protection is taken away.
            val count=try { (service?.protectionPreview(ids,unpin,unfile) as Bundle?)?.takeIf { it.getBoolean("ok") }?.getInt("deletes",-1)?.takeIf { it>=0 } } catch (_:Exception) { null }
            main.post { callback(count) }
        }
    }
    private fun readIssue(t:Exception)=when(t) {
        is StoreException->t.reason
        is SecurityException->"HISTORY_ACCESS_DENIED"
        else->"HISTORY_READ_FAILED_${t.javaClass.simpleName}"
    }
    private fun failedPage(t:Exception,offline:Boolean):Page {
        val issue=readIssue(t)
        return Page(Bundle().apply { putString("issue",issue) },emptyList(),0,0,offline,issue)
    }
    fun getText(id:Long,callback:(TextResult)->Unit) {
        val service=remote
        reads.execute {
            historyBoot=AndroidHistoryClock(context).now().boot
            fun offlineText():TextResult {
                val entry=savedHistory().entries.firstOrNull { it.id==id }
                return TextResult(entry?.text,sensitive=entry?.sensitive?:false,expiry=entry?.expiry,pinned=entry?.pinned?:false,title=entry?.title,folder=entry?.folder)
            }
            val value=try {
                if(service!=null && service.asBinder().isBinderAlive) {
                    val entry=service.entry(id)
                    if(entry.getBoolean("ok"))TextResult(entry.getString("text"),sensitive=entry.getBoolean("sensitive"),
                        expiry=entry.getLong("expiryTime").takeIf { it>0 }?.let { Expiry(entry.getInt("expiryBoot",-1),it) },
                        pinned=entry.getBoolean("pinned"),title=entry.getString("title"),folder=entry.getString("folder"))
                    else TextResult(null,entry.getString("issue","HISTORY_READ_FAILED").orEmpty())
                }else offlineText()
            } catch(t:Exception) {
                if(t is RemoteException) {
                    main.post { if(remote===service)disconnected("Recorder disconnected. Saved history is available offline.") }
                    try { offlineText() } catch(failure:Exception){TextResult(null,readIssue(failure))}
                }else TextResult(null,readIssue(t))
            }
            main.post { callback(if(expired(value.expiry))value.copy(text=null) else value) }
        }
    }
    /** Full texts for several entries, in the given order; missing ones are left out. */
    fun getTexts(ids:List<Long>,callback:(List<Pair<Long,TextResult>>)->Unit) {
        val service=remote
        reads.execute {
            val result=try {
                if(service!=null && service.asBinder().isBinderAlive) ids.mapNotNull { id ->
                    val entry=service.entry(id)
                    if(!entry.getBoolean("ok"))null
                    else id to TextResult(entry.getString("text"),sensitive=entry.getBoolean("sensitive"),
                        expiry=entry.getLong("expiryTime").takeIf { it>0 }?.let { Expiry(entry.getInt("expiryBoot",-1),it) },
                        pinned=entry.getBoolean("pinned"),title=entry.getString("title"),folder=entry.getString("folder"))
                } else {
                    val byId=savedHistory().entries.associateBy { it.id }
                    ids.mapNotNull { id -> byId[id]?.let { id to TextResult(it.text,sensitive=it.sensitive,expiry=it.expiry,pinned=it.pinned,title=it.title,folder=it.folder) } }
                }
            } catch (_:Exception) { emptyList() }
            main.post { callback(result.filter { it.second.text!=null && !expired(it.second.expiry) }) }
        }
    }
    /** Restores entries through the recorder in Binder-sized batches, merged in one save at the end; [inOrder] keeps their order. */
    fun importEntries(items:List<ImportItem>,inOrder:Boolean,callback:(Bundle)->Unit) {
        command({ service -> importBatches(service,items,raiseLimit=true,inOrder=inOrder) },callback)
    }
    /** Restores a backup's recorder settings; the recorder keeps this phone's protections and every limit that would delete something. */
    fun restoreSettings(s:HistorySettings,callback:(Bundle)->Unit) {
        command({ it.restoreSettings(s.limit,s.duplicateMode,s.captureSensitive,s.autoDeleteSensitive,s.sensitiveMinutes,s.maxAgeDays,
            s.storageMb,s.cleanFlags,s.excludedApps.toTypedArray()) },callback)
    }
    private fun importBatches(service:IClipboardDaemon,items:List<ImportItem>,raiseLimit:Boolean,inOrder:Boolean=false):Bundle {
        var session=0L // The first batch opens a session; the rest continue it.
        var start=0
        var last=Bundle()
        do {
            var bytes=0;var end=start
            // Titles and folders travel in the same call, so they count toward its size as well.
            fun size(item:ImportItem)=(item.text.length+(item.title?.length?:0)+(item.folder?.length?:0))*2+96
            while(end<items.size && (end==start || bytes+size(items[end])<IMPORT_BATCH_BYTES)) { bytes+=size(items[end]);end++ }
            val batch=items.subList(start,end)
            last=service.importBatch(session,batch.map { it.text }.toTypedArray(),batch.map { it.timestamp }.toLongArray(),
                batch.map { it.pinned }.toBooleanArray(),batch.map { it.title }.toTypedArray(),batch.map { it.folder }.toTypedArray(),
                batch.map { it.sensitive }.toBooleanArray(),batch.map { it.deadline }.toLongArray(),end>=items.size,raiseLimit,inOrder)
            if(!last.getBoolean("ok"))break
            session=last.getLong("session",session);start=end
        } while(start<items.size)
        return last
    }
    fun command(action:(IClipboardDaemon)->Bundle,callback:(Bundle)->Unit) {
        val service=remote
        if(service==null) { callback(Bundle().apply { putBoolean("ok",false);putString("issue","Connect Shizuku before changing history.") });return }
        io.execute {
            val result=try { action(service) } catch(t:Throwable) { Bundle().apply { putBoolean("ok",false);putString("issue","COMMAND_FAILED_${t.javaClass.simpleName}") } }
            // The recorder's change notice refreshes screens; only a failure, or a pause it has not told the
            // notification about yet, needs one here.
            main.post {
                val flipped=remote===service && !pendingStop && result.getBoolean("ok") && result.containsKey("paused") &&
                    result.getBoolean("paused")!=pausedNow
                if(flipped)rememberRecorderStatus(result)
                callback(result);if(flipped || !result.getBoolean("ok"))changed()
            }
        }
    }
    fun openShizuku(packageName:String):Boolean {
        val launch=context.packageManager.getLaunchIntentForPackage(packageName) ?: return false
        return try { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));true }
        catch (_:ActivityNotFoundException) { false }
        catch (_:SecurityException) { false }
    }
}

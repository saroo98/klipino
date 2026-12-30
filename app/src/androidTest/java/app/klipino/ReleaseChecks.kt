package app.klipino

import android.app.*
import android.content.*
import android.content.pm.ActivityInfo
import android.graphics.*
import android.os.*
import android.view.*
import android.view.inputmethod.InputMethodManager
import android.widget.*
import app.klipino.client.*
import app.klipino.core.*
import app.klipino.daemon.FdAccess
import app.klipino.ipc.IClipboardDaemon
import app.klipino.ui.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/** Runs only in the separate test APK, on synthetic files in the target sandbox. */
class ReleaseChecks(private val test:Instrumentation) {
    private lateinit var activity:MainActivity
    private val context get()=test.targetContext
    private val log=StringBuilder()
    private var checks=0
    private fun main(action:()->Unit) {
        var failure:Throwable?=null
        test.runOnMainSync { try { action() } catch(t:Throwable) { failure=t } }
        failure?.let { throw it }
    }
    private fun field(name:String):Any?=MainActivity::class.java.getDeclaredField(name).apply { isAccessible=true }.get(activity)
    private fun call(name:String,vararg args:Any) {
        MainActivity::class.java.declaredMethods.single { it.name==name && it.parameterCount==args.size }.apply { isAccessible=true }.invoke(activity,*args)
    }
    private fun home()=field("home") as HistoryHome
    private fun checkThat(okay:Boolean,message:String) {
        check(okay){message};checks++;log.append("PASS $message\n")
        test.sendStatus(0,Bundle().apply { putString("stream","PASS $message\n") })
    }
    private fun until(message:String,condition:()->Boolean) {
        val end=SystemClock.uptimeMillis()+12000
        while(SystemClock.uptimeMillis()<end) {
            var okay=false;main { okay=condition() }
            if(okay){checkThat(true,message);return};SystemClock.sleep(40)
        };error(message)
    }
    private fun views(root:View):List<View> = listOf(root)+(if(root is ViewGroup)(0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList())
    private fun texts()=views(activity.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
    private fun seed(count:Int,length:Int=0) {
        stopRecorderForFixture(test)
        PrivateHistory.invalidate()
        val entries=(count.toLong() downTo 1L).map { Entry(it,System.currentTimeMillis()-it*60000,if(length==0)"Synthetic clip $it" else (if(it%2==0L)"A" else "B").repeat(length)) }
        val start=SystemClock.elapsedRealtime()
        val bytes=SnapshotCodec.encode(Snapshot(1,if(count>100)500 else 100,count+1L,false,entries,
            if(length>0)DuplicateMode.CONSECUTIVE_ONLY else DuplicateMode.UNIQUE_TEXT))
        log.append("Encode ${bytes.size} bytes: ${SystemClock.elapsedRealtime()-start} ms\n")
        writeFixturePayload(test,bytes)
        // The app tells Android its light or dark choice when it starts and when it leaves the screen, and Android then rebuilds
        // its page. A choice written here is told at once, as a fresh start does, so the page this check holds is not rebuilt later.
        AppSettings(context).apply { appearance="light";returnAfterCopy=false;welcome="never";backgroundSuggestion=false;allowScreenshots=false;tellNightMode() }
    }
    private fun startHistory() {
        // A permission prompt left by setup can otherwise resume instead of creating MainActivity.
        activity=test.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
    }
    private fun launch(expected:Int=40) {
        startHistory()
        until("Initial $expected entries loaded") { home().adapter.count==expected }
    }
    private fun capture(name:String) {
        test.waitForIdleSync();SystemClock.sleep(300)
        main {
            val view=activity.window.decorView
            val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(context.filesDir,"ui-evidence").apply { mkdirs() }.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            bitmap.recycle()
        }
    }
    private fun recreate(orientation:Int) {
        val monitor=test.addMonitor(MainActivity::class.java.name,null,false)
        main { activity.requestedOrientation=orientation }
        activity=test.waitForMonitorWithTimeout(monitor,10000) as? MainActivity ?: error("Orientation did not recreate Activity")
        test.removeMonitor(monitor)
    }
    private fun regression() {
        // Android reads \w, \d and \b differently from a desktop JVM, so the detector is checked on the device too.
        val kinds=TextParts.Kind.values().toSet()
        fun parts(text:String)=TextParts.find(text,kinds).map { it.value }
        checkThat(parts("\u9a8c\u8bc1\u7801482913\uff0c\u8bf7\u52ff\u6cc4\u9732")==listOf("482913") &&
            parts("\u8be6\u89c1https://example.com/a\u3002")==listOf("https://example.com/a") &&
            parts("Code 482913. Mail a@example.org or call +44 20 7946 0958, see www.example.com/x.")==listOf("482913","a@example.org","+44 20 7946 0958","www.example.com/x") &&
            parts("\u0664\u0668\u0662\u0669\u0661\u0663 and Total 1,234.50").isEmpty(),
            "Links, addresses, numbers and codes are found the same way on this Android version")
        seed(73);launch()
        main { home().more.performClick() };until("All 73 entries loaded") { home().adapter.count==73 }
        main { home().list.setSelectionFromTop(50,-9) };SystemClock.sleep(300)
        var anchor:HistoryHome.Anchor?=null;main { anchor=home().anchor() }
        recreate(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
        until("Rotation preserves loaded entries and entry anchor") { home().adapter.count==73 && home().anchor().id==anchor!!.id }
        capture("regression-landscape")
        recreate(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)
        until("Return rotation preserves loaded entries") { home().adapter.count==73 }
        val daemon=(activity.application as ClipApplication).daemon
        val executor=DaemonClient::class.java.getDeclaredField("io").apply { isAccessible=true }.get(daemon) as ExecutorService
        val waiting=CountDownLatch(1);val release=CountDownLatch(1)
        executor.execute { waiting.countDown();release.await(5,TimeUnit.SECONDS) }
        check(waiting.await(5,TimeUnit.SECONDS))
        main { call("preview",71L);call("help") };release.countDown();SystemClock.sleep(450)
        main { checkThat(field("pageKind")=="help","Delayed preview cannot replace Help");call("closePage") }
        main { call("copyEntry",71L) };until("Copy feedback appears") { texts().contains("Copied") }
        main { activity.moveTaskToBack(true) }
        until("History completes background transition") { field("visible")==false }
        main { activity.startActivity(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        until("History returns to foreground") { field("visible")==true }
        main { checkThat(!texts().contains("Copied"),"Backgrounding removes expired feedback") }
        val missing=CountDownLatch(1)
        daemon.getText(Long.MAX_VALUE) { checkThat(it.text==null && it.issue.isEmpty(),"Missing entry is distinct from read failure");missing.countDown() }
        check(missing.await(5,TimeUnit.SECONDS))
        File(context.noBackupFilesDir,"history-a.bin").writeBytes(byteArrayOf(0,0,0,8,1,2,3,4))
        File(context.noBackupFilesDir,"history-b.bin").writeBytes(byteArrayOf(0,0,0,8,5,6,7,8))
        try { PrivateHistory.readOffline(context);error("Corruption hidden by cache") }
        catch(e:StoreException) { checkThat(true,"File changes invalidate cached history (${e.reason})") }
        main { call("refresh",false,false);call("diagnostics") }
        until("Diagnostics reports current file corruption") { texts().any { it.contains("BOTH_SNAPSHOTS_UNREADABLE") } }
        capture("regression-read-error-diagnostics")
        main { call("closePage");activity.finish() };test.waitForIdleSync()
        seed(73)
    }
    private fun capacity() {
        seed(500,MAX_TEXT_BYTES)
        repeat(2) { i ->
            val start=SystemClock.elapsedRealtime();val snapshot=PrivateHistory.readOffline(context)
            checkThat(snapshot.entries.size==500,"Capacity snapshot ${i+1} readable")
            log.append("Offline read ${i+1}: ${SystemClock.elapsedRealtime()-start} ms\n")
        }
        var start=SystemClock.elapsedRealtime();launch();log.append("Launch to page: ${SystemClock.elapsedRealtime()-start} ms\n")
        start=SystemClock.elapsedRealtime();main { home().more.performClick() };until("Capacity second page loaded") { home().adapter.count==80 }
        log.append("Next page: ${SystemClock.elapsedRealtime()-start} ms\n")
        start=SystemClock.elapsedRealtime();main { call("preview",499L) };until("Full maximum length text opens") { field("pageKind")=="preview" }
        log.append("Full text: ${SystemClock.elapsedRealtime()-start} ms; heap limit ${Runtime.getRuntime().maxMemory()/1048576} MiB\n")
        main { activity.finish() };test.waitForIdleSync();seed(73)
    }
    private fun storageThreading() {
        requireDisposableEmulator(test)
        seed(73)
        val violations=java.util.concurrent.CopyOnWriteArrayList<String>()
        var original:StrictMode.ThreadPolicy?=null
        main {
            original=StrictMode.getThreadPolicy()
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder(original!!).detectDiskReads().detectDiskWrites()
                .penaltyListener(java.util.concurrent.Executor { it.run() }) { violation ->
                    val relevant=violation.stackTrace.any { frame ->
                        frame.className.startsWith("app.klipino.client.PrivateHistory") ||
                        frame.className.startsWith("app.klipino.client.HistoryKeys") ||
                        frame.className.startsWith("app.klipino.core.EncryptedSlot") ||
                        frame.className.startsWith("android.security.keystore")
                    }
                    if(relevant)violations.add(violation.javaClass.simpleName)
                }.build())
        }
        try {
            PrivateHistory.invalidate();HistoryKeys.invalidate()
            launch()
            main { home().search.setText("clip 71") }
            until("StrictMode search completes") { home().adapter.count==1 }
            main { call("preview",71L) }
            until("StrictMode full-text read completes") { field("pageKind")=="preview" }
            main { call("copyEntry",71L) }
            until("StrictMode copy completes") { texts().contains("Copied") }
            test.waitForIdleSync();SystemClock.sleep(300)
            checkThat(violations.isEmpty(),"StrictMode detects no main-thread history-file or Keystore disk work")
        } finally {
            main { StrictMode.setThreadPolicy(original!!);if(::activity.isInitialized)activity.finish() }
        }
    }
    private fun layout() {
        seed(73);launch()
        if(context.resources.configuration.orientation!=android.content.res.Configuration.ORIENTATION_LANDSCAPE) {
            recreate(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE)
            until("Landscape entries restored") { home().adapter.count==40 }
        }
        until("Landscape window has input focus") { activity.hasWindowFocus() }
        main { home().search.requestFocus();activity.getSystemService(InputMethodManager::class.java).showSoftInput(home().search,InputMethodManager.SHOW_IMPLICIT) }
        until("Keyboard visible") { activity.window.decorView.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        SystemClock.sleep(700);capture("regression-layout-ime")
        main { log.append("List ${home().list.height}px, window ${activity.window.decorView.height}px, IME ${activity.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.ime()).bottom}px\n") }
        val resultLocation=IntArray(2)
        main {
            checkThat(home().results.visibility==View.VISIBLE && home().results.isEnabled,"Keyboard dismissal action remains available at ${context.resources.configuration.fontScale} text scale")
            if(home().list.height>40)checkThat(true,"History remains visible alongside keyboard")
            else log.append("System keyboard occupies available landscape content; results action restores history.\n")
            home().results.getLocationOnScreen(resultLocation)
            resultLocation[0]+=home().results.width/2;resultLocation[1]+=home().results.height/2
            checkThat(resultLocation[1]<activity.windowManager.currentWindowMetrics.bounds.height()-activity.window.decorView.rootWindowInsets.getInsets(WindowInsets.Type.ime()).bottom,"Results control is above the system keyboard")
        }
        val down=SystemClock.uptimeMillis()
        for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
            val event=MotionEvent.obtain(down,SystemClock.uptimeMillis(),action,resultLocation[0].toFloat(),resultLocation[1].toFloat(),0)
            test.sendPointerSync(event);event.recycle()
        }
        until("Results action closes keyboard") { !activity.window.decorView.rootWindowInsets.isVisible(WindowInsets.Type.ime()) }
        main { checkThat(home().list.height>300 && home().adapter.count==40,"Large-text landscape results remain reachable") }
        capture("regression-layout-results")
        main { call("limitDialog") };SystemClock.sleep(400)
        main {
            // Offline, a limit change is refused in a plain dialog. The limit sheet itself needs the recorder and is checked in html-port-live.
            val dialog=(field("dialogs") as Set<*>).filterIsInstance<Dialog>().single { it.isShowing }
            val decor=dialog.window!!.decorView
            // The refusal is headed by the recorder's state under its one name.
            val state=app.klipino.ui.RecorderWords.name(context,app.klipino.ui.situationOf(field("latest") as Bundle,true))
            checkThat(views(decor).filterIsInstance<TextView>().any { it.text.toString()==state } &&
                decor.height in 1..activity.windowManager.currentWindowMetrics.bounds.height(),"Offline limit refusal fits current window")
            dialog.dismiss();call("appearance")
        }
        SystemClock.sleep(400)
        main {
            val dialog=(field("dialogs") as Set<*>).filterIsInstance<Dialog>().single { it.isShowing }
            val decor=dialog.window!!.decorView
            checkThat(decor.height in 1..activity.windowManager.currentWindowMetrics.bounds.height(),"Sheet fits current window")
            val handle=views(decor).first { it.contentDescription?.toString()?.startsWith("Close panel")==true }
            handle.performClick();checkThat(!dialog.isShowing,"Sheet handle dismisses panel")
        }
        main { activity.finish() }
    }
    private fun live() {
        requireDisposableEmulator(test)
        startHistory()
        val client=(activity.application as ClipApplication).daemon
        main { client.connect(true) }
        until("Actual Shizuku connection") { client.connected() }
        val service=DaemonClient::class.java.getDeclaredField("remote").apply { isAccessible=true }.get(client) as IClipboardDaemon
        fun status()=service.status()
        fun awaitCount(count:Int) {
            val end=SystemClock.elapsedRealtime()+10000
            while(SystemClock.elapsedRealtime()<end) { if(status().getInt("count")==count)return;SystemClock.sleep(80) }
            error("Synthetic capture count did not reach $count")
        }
        var producerStarted=false
        var produced=0
        // Unique per run: a producer left open by an earlier run remembers that run's tokens.
        val run=java.util.UUID.randomUUID().toString().take(8)
        fun produce(text:String,sensitive:Boolean=false,oversized:Boolean=false) {
            if(!producerStarted) {
                test.sendStatus(0,Bundle().apply { putString("stream","Producer package: ${test.context.packageName}, target: ${context.packageName}\n") })
                main { activity.startActivity(Intent().setClassName(test.context.packageName,SyntheticClipboardActivity::class.java.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)) }
                until("Synthetic producer is foreground") { field("visible")==false }
                SystemClock.sleep(350);producerStarted=true
            }
            // Wait until the producer confirms this write. The producer only writes while focused,
            // so on a slow emulator a write can land after the next step (for example after resume).
            // Resend until confirmed: on a slow cold start a broadcast sent before the producer
            // registers its receiver is lost. The producer never writes the same token twice.
            val token="$run#${++produced}"
            val request=Intent(SyntheticClipboardActivity.ACTION).setPackage(test.context.packageName)
                .putExtra("text",text).putExtra("sensitive",sensitive).putExtra("oversized",oversized).putExtra("token",token)
            val written="Synthetic text copied $token"
            val end=SystemClock.elapsedRealtime()+15000
            var resend=0L
            while(SystemClock.elapsedRealtime()<end) {
                if(SystemClock.elapsedRealtime()>=resend) { context.sendBroadcast(request);resend=SystemClock.elapsedRealtime()+1000 }
                val root=test.uiAutomation.rootInActiveWindow
                if(root?.findAccessibilityNodeInfosByText(written)?.any { it.text?.toString()==written }==true)return
                SystemClock.sleep(40)
            }
            error("Synthetic producer did not confirm write $token")
        }
        val initial=status()
        checkThat(initial.getInt("uid")==2000 && initial.getBoolean("listening") && initial.getBoolean("storageVerified"),"Shell listener and durable private storage, API ${Build.VERSION.SDK_INT}")
        // Keep the disposable emulator's opaque ClipData for fixture cleanup. Never print its contents.
        var original:ClipData?=null
        main { original=activity.getSystemService(ClipboardManager::class.java).primaryClip }
        var testImage:String?=null
        try {
            checkThat(service.setSensitivePolicy(false,true,5).getBoolean("ok"),"Set synthetic sensitive-filter policy")
            checkThat(service.setPaused(false).getBoolean("ok"),"Start synthetic recording")
            checkThat(service.setLimit(20).getBoolean("ok"),"Set validation history limit")
            checkThat(service.clearHistory().getBoolean("ok"),"Clear only synthetic validation history")
            checkThat(service.setDuplicateMode(DuplicateMode.UNIQUE_TEXT.value).getBoolean("ok"),"Select exact unique-text policy")
            val nonce="${app.klipino.core.ProbeTracker.NONCE_PREFIX}${java.util.UUID.randomUUID()}"
            checkThat(service.armTest(nonce).getBoolean("ok"),"Arm live callback test")
            main { activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Validation",nonce)) }
            val deadline=SystemClock.elapsedRealtime()+10000
            while(SystemClock.elapsedRealtime()<deadline && status().getString("selfTest")!="PASS")SystemClock.sleep(60)
            checkThat(status().getString("selfTest")=="PASS" && status().getInt("count")==0,"Real self-test passes without saving nonce")
            produce("Synthetic validation background clip");awaitCount(1)
            until("Another app captures while history is backgrounded") { field("visible")==false }
            produce("Synthetic validation background clip");SystemClock.sleep(500)
            checkThat(status().getInt("count")==1,"Consecutive duplicates skipped")
            service.setPaused(true);produce("Synthetic validation pause canary");SystemClock.sleep(600)
            checkThat(status().getBoolean("paused") && status().getInt("count")==1,"Pause prevents capture")
            until("A direct recorder pause reaches the widget and tile while history is backgrounded") {
                client.told==Situation.PAUSED && client.situation()==Situation.PAUSED
            }
            service.setPaused(false)
            until("The recorder observer sees recording resume without a screen refresh") { client.told==Situation.RECORDING }
            var before=status().getLong("sensitiveSkipped")
            produce("Synthetic validation sensitive canary",sensitive=true)
            val sensitiveDeadline=SystemClock.elapsedRealtime()+8000
            while(SystemClock.elapsedRealtime()<sensitiveDeadline && status().getLong("sensitiveSkipped")==before && status().getInt("count")==1)SystemClock.sleep(80)
            val sensitiveStatus=status()
            log.append("Sensitive counters: count=${sensitiveStatus.getInt("count")}, skippedBefore=$before, skipped=${sensitiveStatus.getLong("sensitiveSkipped")}, captureEnabled=${sensitiveStatus.getBoolean("captureSensitive")}\n")
            checkThat(sensitiveStatus.getInt("count")==1 && sensitiveStatus.getLong("sensitiveSkipped")>before,"Marked sensitive payload skipped")
            before=status().getLong("oversizedSkipped")
            produce("",oversized=true)
            val oversizeDeadline=SystemClock.elapsedRealtime()+8000
            while(SystemClock.elapsedRealtime()<oversizeDeadline && status().getLong("oversizedSkipped")==before)SystemClock.sleep(100)
            val oversizedStatus=status()
            log.append("Oversize counters: saved=${oversizedStatus.getLong("saved")}, count=${oversizedStatus.getInt("count")}, oversized=${oversizedStatus.getLong("oversizedSkipped")}, unsupported=${oversizedStatus.getLong("unsupportedSkipped")}\n")
            checkThat(oversizedStatus.getInt("count")==1 && oversizedStatus.getLong("oversizedSkipped")>before,"Oversized payload skipped")
            val unicode="Synthetic validation Unicode\nکوردی فارسی 中文 🙂\n  spaces  "
            produce(unicode);awaitCount(2)
            val id=service.page("validation Unicode",0,40).getLongArray("ids")!!.first()
            checkThat(service.entry(id).getString("text")==unicode,"Full Unicode and whitespace preserved")
            checkThat(service.entry(Long.MAX_VALUE).getBoolean("ok") && service.entry(Long.MAX_VALUE).getString("text")==null,"Live missing entry distinguished from error")
            service.clearHistory()
            fun captured(text:String) {
                val beforeSaved=status().getLong("saved")
                produce(text)
                fun acknowledged():Boolean {
                    if(status().getLong("saved")<=beforeSaved)return false
                    val id=service.page("",0,1).getLongArray("ids")?.firstOrNull() ?: return false
                    return service.entry(id).getString("text")==text
                }
                val end=SystemClock.elapsedRealtime()+8000
                while(SystemClock.elapsedRealtime()<end && !acknowledged())SystemClock.sleep(30)
                check(acknowledged()) { "Expected synthetic text was not durably captured" }
            }
            val a="Synthetic duplicate A";val b="Synthetic duplicate B"
            captured(a)
            val oldId=service.page("",0,3).getLongArray("ids")!!.first()
            captured(b);captured(a);captured(b)
            val unique=service.page("",0,3)
            log.append("Synthetic A/B/A/B observed count=${status().getInt("count")}, texts=${unique.getLongArray("ids")!!.map { service.entry(it).getString("text") }}\n")
            checkThat(status().getInt("count")==2 && unique.getLongArray("ids")!!.map { service.entry(it).getString("text") }==listOf(b,a),"Actual A/B/A/B produces exactly B,A")
            checkThat(service.entry(oldId).getString("text")==null,"Recopy invalidates the old ID without returning another text")
            val staleDelete=service.deleteEntry(oldId)
            checkThat(!staleDelete.getBoolean("ok") && staleDelete.getString("issue")=="ENTRY_MISSING","Stale deletion reports missing rather than success")
            checkThat(service.setDuplicateMode(DuplicateMode.CONSECUTIVE_ONLY.value).getBoolean("ok"),"Consecutive-only policy acknowledged")
            service.clearHistory();captured(a);captured(b);captured(a);captured(b)
            checkThat(status().getInt("count")==4,"Consecutive-only mode preserves four nonconsecutive copies")
            service.setDuplicateMode(DuplicateMode.UNIQUE_TEXT.value)
            PrivateHistory.invalidate()
            val offline=PrivateHistory.readOffline(context)
            checkThat(offline.entries.map { it.text }==listOf(b,a) && offline.duplicateMode==DuplicateMode.UNIQUE_TEXT,"Mirrored offline history agrees after policy cleanup")
            val dropped=status().getLong("queueDrops")
            val sessionStart=SystemClock.elapsedRealtime()
            repeat(50) { captured("Synthetic sustained copy $it") }
            checkThat(status().getInt("count")==20 && status().getLong("queueDrops")==dropped,"Sustained fifty-copy session retains limit without queue drops")
            log.append("Fifty-copy session: ${SystemClock.elapsedRealtime()-sessionStart} ms\n")
            // Images and paste go through Android's private shell APIs, which fail silently. Text capture passing proves neither.
            fun producer(action:String,extras:Intent.()->Unit={}) {
                main { activity.startActivity(Intent(action).setClassName(test.context.packageName,SyntheticClipboardActivity::class.java.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply(extras)) }
            }
            fun nodes(node:android.view.accessibility.AccessibilityNodeInfo?):List<android.view.accessibility.AccessibilityNodeInfo> =
                if(node==null) emptyList() else listOf(node)+(0 until node.childCount).flatMap { nodes(node.getChild(it)) }
            fun onScreen(pattern:Regex,seconds:Int=12):MatchResult {
                val end=SystemClock.elapsedRealtime()+seconds*1000L
                while(SystemClock.elapsedRealtime()<end) {
                    nodes(test.uiAutomation.rootInActiveWindow).firstNotNullOfOrNull { node -> node.text?.let { pattern.matchEntire(it) } }?.let { return it }
                    SystemClock.sleep(60)
                }
                error("The producer never showed $pattern")
            }
            checkThat(ImageStore.limit(context)>0,"Copied images are saved (the default)")
            val seed=(1000..999_999).random()
            producer(SyntheticClipboardActivity.WRITE_IMAGE) { putExtra("seed",seed) }
            val copiedHash=onScreen(Regex("Synthetic image copied $seed bytes=\\d+ sha=([0-9a-f]{16})")).groupValues[1]
            var saved:ImageStore.Image?=null
            val imageEnd=SystemClock.elapsedRealtime()+12000
            while(saved==null && SystemClock.elapsedRealtime()<imageEnd) {
                saved=ImageStore.list(context).firstOrNull { it.name.split('-',limit=3).getOrNull(1)==copiedHash };SystemClock.sleep(100)
            }
            val image=checkNotNull(saved) { "An image copied in another app was not saved" }
            testImage=image.name
            val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
            ImageStore.open(context,image.name)!!.use { BitmapFactory.decodeStream(it,null,bounds) }
            checkThat(image.mime=="image/png" && bounds.outWidth==640 && bounds.outHeight==480,"An image copied in another app is saved byte for byte, 640 x 480")
            main { activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ImageStrip.clip(context,image)) }
            producer(SyntheticClipboardActivity.READ_IMAGE)
            val read=onScreen(Regex("Clipboard image (\\d+)x(\\d+) (\\S+) from \\S+ bytes=\\d+ sha=([0-9a-f]{16})|Clipboard image (unreadable|failed.*)|Clipboard has no image"))
            checkThat(read.groupValues.drop(1).take(4)==listOf("640","480","image/png",copiedHash),"Another app opens the saved image Klipino copies back, unchanged")
            // Quick copy over another app's text field pastes the pick there, and only while Paste after picking is on.
            val settings=AppSettings(context);val pasteSetting=settings.pasteAfterPick
            // Saved first: the producer can only confirm a copy until the text field replaces its message.
            val pastes=listOf(false,true).associateWith { "Synthetic paste ${if(it)"on" else "off"} $run" }
            pastes.values.forEach { captured(it) }
            // The off case leaves the field empty. Replacing it can expose the previous field to accessibility.
            producer(SyntheticClipboardActivity.PASTE_TARGET)
            fun target()=nodes(test.uiAutomation.rootInActiveWindow).firstOrNull {
                it.packageName==test.context.packageName && it.className=="android.widget.EditText"
            }
            fun readyField()=target()?.takeIf { it.isFocused && it.isShowingHintText }
            fun pasted()=target()?.let { if(it.isShowingHintText) "" else it.text?.toString() }
            try {
                for((paste,text) in pastes) {
                    settings.pasteAfterPick=paste
                    val fieldEnd=SystemClock.elapsedRealtime()+8000
                    var field=readyField()
                    while(field==null && SystemClock.elapsedRealtime()<fieldEnd) { SystemClock.sleep(60);field=readyField() }
                    checkThat(field!=null,"Another app's empty text field has focus (pasteAfterPick=$paste)")
                    val picker=test.startActivitySync(Intent(context,PickerActivity::class.java).setAction(PickerActivity.ACTION_QUICK_COPY)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as PickerActivity
                    @Suppress("UNCHECKED_CAST") fun rows()=PickerActivity::class.java.getDeclaredField("shown").apply { isAccessible=true }.get(picker) as List<DaemonClient.Row>
                    var row:DaemonClient.Row?=null
                    until("Quick copy lists the synthetic entry") { row=rows().firstOrNull { it.preview==text };row!=null }
                    main { PickerActivity::class.java.getDeclaredMethod("pick",DaemonClient.Row::class.java).apply { isAccessible=true }.invoke(picker,row) }
                    val pasteEnd=SystemClock.elapsedRealtime()+if(paste)8000 else 2500
                    var actual=pasted()
                    while(actual.isNullOrEmpty() && SystemClock.elapsedRealtime()<pasteEnd) { SystemClock.sleep(60);actual=pasted() }
                    if(paste)checkThat(actual==text,"Paste after picking puts the exact pick into the other app's field")
                    else checkThat(actual=="","With Paste after picking off the other app's field stays empty")
                }
            } finally { settings.pasteAfterPick=pasteSetting }
            main { activity.startActivity(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            until("History returns after background capture") { field("visible")==true }
            capture("live-connected-api-${Build.VERSION.SDK_INT}")
        } catch(error:Throwable) {
            // Cleanup can also fail after focus/process loss. Keep the original
            // failure visible so a restoration error cannot hide its cause.
            log.append("Primary live failure: ${error.stackTraceToString()}\n")
            throw error
        } finally {
            // Also after a failed check, so no test image is left for later suites.
            testImage?.let { ImageStore.trash(context,listOf(it));ImageStore.emptyTrash(context) }
            service.setPaused(true)
            main { activity.startActivity(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            until("Foreground for clipboard restoration") { field("visible")==true }
            main {
                val clipboard=activity.getSystemService(ClipboardManager::class.java)
                original?.let { clipboard.setPrimaryClip(it) } ?: clipboard.clearPrimaryClip()
            }
            service.clearHistory();service.setLimit(DEFAULT_LIMIT);service.setPaused(false)
        }
        enableRecovery(client)
        connectionFailures(client,service)
    }
    private fun enableRecovery(client:DaemonClient) {
        // A test grant skips MainActivity's permission callback. Refresh a notice posted before the grant.
        if(Build.VERSION.SDK_INT>=33 && !context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) {
            test.uiAutomation.grantRuntimePermission(context.packageName,android.Manifest.permission.POST_NOTIFICATIONS)
            main { client.refreshRecoveryNotice() }
        }
        // This fixture checks the supervisor notification, so it must enable
        // the optional supervisor regardless of the previous test's settings.
        val recoveryEnabled=CountDownLatch(1)
        var recoverySaved=false
        main { client.updateRecovery(automatic=true) { recoverySaved=it;recoveryEnabled.countDown() } }
        check(recoveryEnabled.await(8,TimeUnit.SECONDS) && recoverySaved && client.recoveryAllowed()) {
            "Could not enable automatic recovery for notification fixture"
        }
    }
    private fun recoveryFailures() {
        requireDisposableEmulator(test)
        startHistory()
        val client=(activity.application as ClipApplication).daemon
        main { client.connect(true) }
        until("Actual Shizuku connection for recovery failures") { client.connected() }
        val service=DaemonClient::class.java.getDeclaredField("remote").apply { isAccessible=true }.get(client) as IClipboardDaemon
        enableRecovery(client)
        connectionFailures(client,service)
    }
    private fun recoveryPendingStop() {
        requireDisposableEmulator(test)
        startHistory()
        val client=(activity.application as ClipApplication).daemon
        main { client.connect(true) }
        until("Actual Shizuku connection for pending Stop") { client.connected() }
        enableRecovery(client)
        val active=DaemonClient::class.java.getDeclaredField("recoveryActive").apply { isAccessible=true }
        val pending=DaemonClient::class.java.getDeclaredField("pendingStop").apply { isAccessible=true }
        val worker=DaemonClient::class.java.getDeclaredField("io").apply { isAccessible=true }.get(client) as java.util.concurrent.ExecutorService
        val observer=DaemonClient::class.java.getDeclaredField("observer").apply { isAccessible=true }.get(client) as app.klipino.ipc.IHistoryObserver
        fun state(field:java.lang.reflect.Field):Boolean {
            if(Looper.myLooper()==Looper.getMainLooper())return field.getBoolean(client)
            var value=false;main { value=field.getBoolean(client) };return value
        }
        until("Recovery supervisor is running") { state(active) }
        val directory=File(context.applicationInfo.dataDir,"shared_prefs")
        val prefsFile=File(directory,"recorder_recovery.xml")
        val blocked=CountDownLatch(1);val release=CountDownLatch(1)
        try {
            check(directory.setWritable(false,false) && prefsFile.setWritable(false,false))
            worker.execute { blocked.countDown();release.await(30,TimeUnit.SECONDS) }
            check(blocked.await(8,TimeUnit.SECONDS))
            main { context.startService(Intent(context,RecordingRecoveryService::class.java).setAction(RecordingRecoveryService.STOP)) }
            until("Stop request is pending") { state(pending) }
            observer.onChanged() // A clipboard change can notify the supervisor while Stop is pending.
            SystemClock.sleep(500)
            checkThat(state(active),"Recovery supervisor remains active while Stop is pending")
            release.countDown()
            until("Failed Stop finishes") { !state(pending) }
            until("Failed Stop leaves its notification visible") {
                context.getSystemService(NotificationManager::class.java).activeNotifications.any {
                    it.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()==context.getString(R.string.recovery_stop_failed)
                }
            }
            checkThat(state(active) && client.connected() && !client.preferences.options().explicitlyStopped,
                "Failed Stop keeps the recorder and recovery supervisor active")
        } finally {
            release.countDown()
            val end=SystemClock.elapsedRealtime()+12_000
            while(state(pending) && SystemClock.elapsedRealtime()<end)SystemClock.sleep(50)
            check(directory.setWritable(true,false) && prefsFile.setWritable(true,false))
        }
    }
    /** Keep the real Binder and all data calls. Simulate only the failed status and the
     * unconfirmed pause, without filling the emulator or making its history unwritable. */
    private fun recorderFailures(client:DaemonClient,service:IClipboardDaemon) {
        val remote=DaemonClient::class.java.getDeclaredField("remote").apply { isAccessible=true }
        val observer=DaemonClient::class.java.getDeclaredField("observer").apply { isAccessible=true }.get(client) as app.klipino.ipc.IHistoryObserver
        val notifications=context.getSystemService(NotificationManager::class.java)
        fun notice(title:Int)=notifications.activeNotifications.firstOrNull {
            it.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()==context.getString(title)
        }?.notification
        val failed=object:IClipboardDaemon by service {
            override fun status():Bundle=service.status().apply {
                putBoolean("active",false);putString("issue","HISTORY_STORAGE_FULL")
            }
            override fun setPaused(paused:Boolean):Bundle=Bundle().apply { putBoolean("ok",false) }
        }
        try {
            main { remote.set(client,failed);observer.onChanged() }
            until("A connected recorder refusing copies reports full history on the notification, tile and widget") {
                client.connected() && client.told==Situation.HISTORY_FULL && client.situation()==Situation.HISTORY_FULL &&
                    notice(R.string.protect_full_state)!=null
            }
        } finally { main { remote.set(client,service);observer.onChanged() } }
        until("The next healthy status clears the full-history warning") {
            client.told==Situation.RECORDING && notice(R.string.recording)!=null
        }
        main {
            remote.set(client,failed)
            context.startService(Intent(context,RecordingRecoveryService::class.java).setAction(RecordingRecoveryService.STOP))
        }
        until("Unconfirmed Stop warns privately without offering to resume or enabling recovery") {
            val warning=notice(R.string.stop_unconfirmed)
            warning!=null && warning.visibility==Notification.VISIBILITY_SECRET && warning.actions.isNullOrEmpty() &&
                client.preferences.options().explicitlyStopped && !client.recoveryAllowed() && !client.connected()
        }
    }
    private fun connectionFailures(client:DaemonClient,service:IClipboardDaemon) {
        check(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk")) { "Persistence/permission failure fixtures require a disposable emulator" }
        val directory=File(context.applicationInfo.dataDir,"shared_prefs")
        val prefsFile=File(directory,"recorder_recovery.xml")
        val preferences=context.getSharedPreferences("recorder_recovery",Context.MODE_PRIVATE)
        fun writable(value:Boolean) {
            check(directory.setWritable(value,false) && prefsFile.setWritable(value,false)) { "Preference failure fixture unavailable" }
        }
        fun helperAbsent():Boolean=test.uiAutomation.executeShellCommand("ps -A -o NAME").use { fd ->
            ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { reader ->
                reader.lineSequence().none { it.trim()==context.packageName+":clipboard" }
            }
        }
        // Enabling recovery requests the service. Android may still be posting its first notification.
        val notifications=context.getSystemService(NotificationManager::class.java)
        var stop:PendingIntent?=null
        until("Recorder notification offers Stop") {
            stop=notifications.activeNotifications.firstOrNull {
                it.notification.channelId==RecordingRecoveryService.CHANNEL &&
                    it.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()==context.getString(R.string.recording)
            }?.notification?.actions?.firstOrNull { it.title.toString()==context.getString(R.string.notice_stop) }?.actionIntent
            stop!=null
        }
        // The notification Stop action must retain supervision and report a failed
        // durable write, even if Android cannot supply a boot identity.
        val bootField=DaemonClient::class.java.getDeclaredField("boot").apply { isAccessible=true }
        var previousBoot:Int?=null
        main {
            previousBoot=bootField.get(client) as? Int
            bootField.set(client,null)
            check(client.recoveryAllowed()) { "Unknown-boot fixture must begin with recovery enabled" }
        }
        try {
            writable(false)
            checkNotNull(stop).send()
            until("Notification reports failed durable Stop") {
                notifications.activeNotifications.any {
                    it.notification.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()==context.getString(R.string.recovery_stop_failed)
                }
            }
            checkThat(!client.preferences.options().explicitlyStopped && client.connected(),"Failed notification Stop retains recording state and supervision")
            checkThat(client.recoveryAllowed(),"Failed Stop retains recovery when boot identity is unavailable")
        } finally { writable(true);main { bootField.set(client,previousBoot) } }

        val connection=DaemonClient::class.java.getDeclaredField("connection").apply { isAccessible=true }.get(client) as ServiceConnection
        val remote=DaemonClient::class.java.getDeclaredField("remote").apply { isAccessible=true }
        val stopped=CountDownLatch(1)
        var stoppedOk=false
        main {
            remote.set(client,null)
            connection.onServiceConnected(ComponentName(context,app.klipino.daemon.ClipboardUserService::class.java),service.asBinder())
            client.stopRecording { stoppedOk=it.getBoolean("ok");stopped.countDown() }
        }
        check(stopped.await(12,TimeUnit.SECONDS))
        checkThat(stoppedOk,"Stop during attachment is acknowledged")
        until("Stop during attachment removes the independent helper") { helperAbsent() }
        checkThat(PrivateHistory.readOffline(context).paused,"Stop during attachment saves pause before shutdown")

        main { client.connect(true) }
        until("Explicit Start reconnects after attachment stop") { client.connected() }
        val running=remote.get(client) as IClipboardDaemon
        checkThat(!running.status().getBoolean("paused"),"Explicit Start resumes a deliberately stopped recorder")
        recorderFailures(client,running)
        until("Even an unconfirmed pause requests helper removal") { helperAbsent() }
        main { client.connect(true) }
        until("Explicit Start reconnects after unconfirmed Stop") { client.connected() }
        val restarted=remote.get(client) as IClipboardDaemon
        check(preferences.edit().putBoolean("setup_completed",false).commit())
        try {
            writable(false)
            main { connection.onServiceConnected(ComponentName(context,app.klipino.daemon.ClipboardUserService::class.java),restarted.asBinder()) }
            until("Failed first-setup persistence removes attached helper") { !client.connected() && helperAbsent() }
            checkThat(!client.preferences.options().setupCompleted && PrivateHistory.readOffline(context).paused,
                "Failed setup is not reported complete and saves pause before removing capture")
        } finally { writable(true) }
        check(preferences.edit().putBoolean("setup_completed",true).commit())
    }
    fun run(suite:String):String {
        try { when(suite) { "regression"->regression();"capacity"->capacity();"storage-threading"->storageThreading();"layout"->layout();"live"->live();"recovery-failures"->recoveryFailures();"recovery-pending"->recoveryPendingStop();else->error("Unknown suite") } }
        catch(t:Throwable) { throw IllegalStateException("After $checks release assertions: ${t.message ?: t.javaClass.simpleName}\n$log",t) }
        return log.append("PASS $checks release assertions ($suite). Synthetic data only.\n").toString()
    }
}

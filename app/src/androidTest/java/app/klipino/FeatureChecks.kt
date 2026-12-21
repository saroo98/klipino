package app.klipino

import android.app.*
import android.content.*
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.os.*
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import app.klipino.client.*
import app.klipino.core.*
import app.klipino.daemon.FdAccess
import app.klipino.ui.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Isolated test package only; no runtime debug entry point is shipped. */
class FeatureChecks(private val test:Instrumentation,private val arguments:Bundle=Bundle()) {
    private val context get()=test.targetContext
    private val client get()=(context.applicationContext as ClipApplication).daemon
    private lateinit var activity:MainActivity
    private val log=StringBuilder()
    private var count=0
    private fun main(block:()->Unit) { if(Looper.myLooper()==Looper.getMainLooper())block() else test.runOnMainSync { block() } }
    private fun checkThat(value:Boolean,message:String) {
        check(value){message};count++;log.append("PASS $message\n")
        test.sendStatus(0,Bundle().apply { putString("stream","PASS $message\n") })
    }
    private fun await(message:String,condition:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+15_000
        while(SystemClock.elapsedRealtime()<end) { if(condition()){checkThat(true,message);return};SystemClock.sleep(60) }
        error(message)
    }
    private fun call(name:String,vararg values:Any) {
        MainActivity::class.java.declaredMethods.single { it.name==name && it.parameterCount==values.size }
            .apply { isAccessible=true }.invoke(activity,*values)
    }
    private fun field(name:String)=MainActivity::class.java.getDeclaredField(name).apply { isAccessible=true }.get(activity)
    private fun views(view:View):List<View> = listOf(view)+(if(view is ViewGroup)(0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList())
    private fun capture(name:String,window:Window=activity.window) {
        main {
            val view=window.decorView
            val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            File(context.filesDir,"ui-evidence").apply { mkdirs() }.resolve("$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            bitmap.recycle()
        }
    }
    /** [screenshots] null leaves "allow_screenshots" unset, as on a fresh install, so the default applies. */
    private fun seed(paused:Boolean=false,theme:String="light",screenshots:Boolean?=false) {
        // These suites intentionally use offline data. Stop only the isolated validation helper.
        stopRecorderForFixture(test)
        checkThat(true,"Validation helper removed before seeding")
        val entries=listOf(Entry(3,3,"Synthetic newest text"),Entry(2,2,"Synthetic second\nwith exact whitespace  "),Entry(1,1,"Synthetic third text"))
        writeFixturePayload(test,SnapshotCodec.encode(Snapshot(1,100,4,paused,entries)))
        PrivateHistory.invalidate()
        // The app tells Android its light or dark choice when it starts and when it leaves the screen, and Android then rebuilds
        // its page. A choice written here is told at once, as a fresh start does, so the page this check holds is not rebuilt later.
        AppSettings(context).apply { welcome="never";backgroundSuggestion=false;hideRecents=true;appearance=theme;tileMode="quick";tileEnabled=true;motion=true;tellNightMode() }
        if(screenshots!=null)AppSettings(context).allowScreenshots=screenshots
        else context.getSharedPreferences("appearance",Context.MODE_PRIVATE).edit().remove("allow_screenshots").commit()
        activity=test.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        await("Synthetic offline history loaded") { var ready=false;main { ready=(field("home") as HistoryHome).adapter.count==3 };ready }
    }
    private fun settings() {
        seed(screenshots=null)
        main { call("showSettings") }
        test.waitForIdleSync();capture("settings-recording")
        fun toggle(label:String):Switch=views(activity.window.decorView).filterIsInstance<Switch>().single { it.text.toString()==label }
        main {
            val labels=views(activity.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
            // Each group of Settings is a heading. The recorder's group is named after the recorder, not its state "Recording", and
            // the row "Appearance" for light and dark stands in the group named Display.
            val headings=views(activity.window.decorView).filterIsInstance<TextView>().filter { it.isAccessibilityHeading }.map { it.text.toString() }
            listOf("Recorder","Quick access","Privacy","Display","About").forEach { checkThat(headings.contains(it),"Settings group: $it") }
            // Nothing saved yet: screenshots are allowed, and blocking them is the switch the user turns on.
            checkThat(AppSettings(context).allowScreenshots && !toggle("Block screenshots").isChecked,"Screenshots allowed by default")
            checkThat(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE==0,"Screenshots initially allowed")
            fun welcomeSecure():Boolean {
                call("showWelcome")
                val dialog=(field("dialogs") as Set<*>).filterIsInstance<Dialog>().single { it.isShowing }
                return (dialog.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0).also { dialog.dismiss() }
            }
            checkThat(!welcomeSecure(),"Welcome follows allowed screenshots")
            toggle("Block screenshots").performClick()
            checkThat(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0,"Screenshots blocked live")
            checkThat(welcomeSecure(),"Welcome follows blocked screenshots")
            toggle("Block screenshots").performClick()
            checkThat(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE==0,"Screenshots allowed again live")
            toggle("Block screenshots").performClick()
            checkThat(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0 && !AppSettings(context).allowScreenshots,"Screenshots blocked again live")
            if(Build.VERSION.SDK_INT>=33) {
                toggle("Hide history in Recents").performClick()
                checkThat(!AppSettings(context).hideRecents,"Recents privacy independently persisted")
            } else checkThat(labels.contains(context.getString(R.string.recents_legacy)),"Older Android explains linked Recents and screenshot privacy")
            views(field("page") as View).single { it.tag=="MOTION" }.performClick()
            val motionDialog=(field("dialogs") as Set<*>).filterIsInstance<Dialog>().single { it.isShowing }
            views(motionDialog.window!!.decorView).filterIsInstance<RadioButton>().single { it.text.toString()==context.getString(R.string.html_port_motion_reduced) }.performClick()
            views(motionDialog.window!!.decorView).filterIsInstance<Button>().single { it.text.toString()==context.getString(R.string.done) }.performClick()
            checkThat(!ScreenPrivacy.motionEnabled(AppSettings(context)),"Motion off overrides system motion")
            checkThat(!toggle("Pause recording").isEnabled,"Recorder mutation disabled offline")
        }
        if(Build.VERSION.SDK_INT>=31) {
            val monitor=test.addMonitor(IntentFilter(android.provider.Settings.ACTION_PRIVACY_SETTINGS),
                Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null),true)
            try {
                main {
                    views(field("page") as View).single { it.tag=="CLIPBOARD_ACCESS_NOTICES" }.performClick()
                    val dialog=(field("dialogs") as Set<*>).filterIsInstance<Dialog>().single { it.isShowing }
                    val labels=views(dialog.window!!.decorView).filterIsInstance<TextView>().map { it.text.toString() }
                    checkThat(labels.any { it.contains("all apps",ignoreCase=true) },"Clipboard notice explains the phone-wide privacy effect")
                    views(dialog.window!!.decorView).filterIsInstance<Button>().single { it.text.toString()=="Open Android privacy settings" }.performClick()
                }
                test.waitForIdleSync()
                checkThat(monitor.hits==1,"Clipboard notice opens Android privacy settings")
            } finally { test.removeMonitor(monitor) }
        } else main {
            checkThat(views(field("page") as View).none { it.tag=="CLIPBOARD_ACCESS_NOTICES" },"Clipboard notice control is absent before Android 12")
        }
        val page=field("page") as View
        main { views(page).filterIsInstance<ScrollView>().first().scrollTo(0,700) }
        val monitor=test.addMonitor(MainActivity::class.java.name,null,false)
        val orientation=if(activity.resources.configuration.orientation==android.content.res.Configuration.ORIENTATION_LANDSCAPE)
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        main { activity.requestedOrientation=orientation }
        activity=test.waitForMonitorWithTimeout(monitor,10_000) as? MainActivity ?: error("Settings rotation did not recreate")
        test.removeMonitor(monitor)
        main {
            checkThat(field("pageKind")=="settings","Settings page survives rotation")
            checkThat(!AppSettings(context).allowScreenshots && !AppSettings(context).motion,"Settings survive recreation")
        }
        if(orientation==ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE) {
            val portrait=test.addMonitor(MainActivity::class.java.name,null,false)
            main { activity.requestedOrientation=ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
            activity=test.waitForMonitorWithTimeout(portrait,10_000) as? MainActivity ?: error("Portrait rotation did not recreate")
            test.removeMonitor(portrait)
        }
        val backgroundStatus=BackgroundSettings(activity).status()
        checkThat(backgroundStatus.contains(context.getString(R.string.port_battery_on)) || backgroundStatus.contains(context.getString(R.string.port_battery_off)),"Battery optimization state is described")
        checkThat(backgroundStatus.contains(context.getString(R.string.port_background_allowed)) || backgroundStatus.contains(context.getString(R.string.port_background_restricted)),"App background permission is described separately")
        val completed=CountDownLatch(2)
        main {
            client.requestPage(DaemonClient.PageReads(),"",0) { checkThat(it.rows.size==3,"Activity page not cancelled by independent tile read");completed.countDown() }
            client.requestLatest { checkThat(it.rows.size==3 && it.offline,"Tile read uses valid offline snapshot");completed.countDown() }
        }
        check(completed.await(8,TimeUnit.SECONDS))
        // C12: Android stops a closing history screen after the next one has started, so the
        // closing screen's cancel must not drop the next screen's first page.
        val closing=DaemonClient.PageReads();val reopened=CountDownLatch(1)
        main { client.requestPage(DaemonClient.PageReads(),"",0) { reopened.countDown() };closing.cancel() }
        checkThat(reopened.await(8,TimeUnit.SECONDS),"A closing screen does not cancel the next screen's page")
        // A screen's own cancel (search typing, onStop) still drops its stale read. Reads run in
        // order on one worker, so a later read finishing proves the stale one was skipped.
        val own=DaemonClient.PageReads();var stale=false;val flushed=CountDownLatch(1)
        main { client.requestPage(own,"",0) { stale=true };own.cancel();client.requestPage(DaemonClient.PageReads(),"",0) { flushed.countDown() } }
        check(flushed.await(8,TimeUnit.SECONDS))
        main { checkThat(!stale,"A screen's own cancel still drops its stale page") }
        settingsSearch()
        screenshots()
    }
    /** The search at the top of Settings finds rows of Settings and of the pages it opens, opens the right page, and changes nothing. */
    private fun settingsSearch() {
        val preferences=context.getSharedPreferences("appearance",Context.MODE_PRIVATE)
        val before=preferences.all.toMap();val images=ImageStore.limit(context) to ImageStore.quality(context)
        main { call("showSettings") }
        test.waitForIdleSync()
        fun searchField()=views(field("page") as View).filterIsInstance<EditText>().single { it.hint?.toString()==context.getString(R.string.settings_search_hint) }
        fun results()=views(field("page") as View).filter { it.isShown && it.tag?.toString()?.startsWith("search:")==true }
            .map { row -> views(row).filterIsInstance<TextView>().let { it[0].text.toString() to it[1].text.toString() } }
        main {
            searchField().setText("backup")
            val found=results()
            checkThat(context.getString(R.string.backup_create) to context.getString(R.string.backup_export) in found &&
                context.getString(R.string.backup_export) to context.getString(R.string.settings_history_backup) in found,"Settings search finds a nested row and a Settings row, each with its section")
            searchField().setText("sensitive")
            checkThat(context.getString(R.string.backup_sensitive) to context.getString(R.string.backup_export) in results(),"Settings search finds Include sensitive text on Backup & export")
            checkThat(results().map { it.first }.containsAll(listOf(context.getString(R.string.hide_sensitive),context.getString(R.string.exclude_sensitive_search))),
                "Settings search finds Hide sensitive text and Exclude sensitive text from search")
            searchField().setText(context.getString(R.string.sensitive_preview_text))
            checkThat(results().isEmpty(),"The Privacy preview row is not a search result")
            searchField().setText("position")
            checkThat(results().firstOrNull()==context.getString(R.string.custom_position) to context.getString(R.string.quick_copy),"Settings search finds Quick copy's Position")
            views(field("page") as View).first { it.isShown && it.tag?.toString()?.startsWith("search:quick-options:")==true }.performClick()
        }
        await("A nested result opens its page") { var open=false;main { open=field("pageKind")=="quick-options" };open }
        main {
            checkThat(views(field("page") as View).any { it.tag=="QUICK_POSITION" && it.isShown },"The opened page shows the row that was found")
            call("backPage")
        }
        test.waitForIdleSync()
        main {
            checkThat(field("pageKind")=="settings" && searchField().text.toString()=="position" && results().isNotEmpty(),"Back from the page shows the results again")
            searchField().setText("")
            checkThat(results().isEmpty(),"Clearing the field brings the rows back")
        }
        checkThat(preferences.all.toMap()==before && (ImageStore.limit(context) to ImageStore.quality(context))==images,"Searching and opening a result change no setting")
    }
    private fun screenshots() {
        val directory=File(context.filesDir,"ui-evidence").apply { mkdirs() }
        main { AppSettings(context).allowScreenshots=false;ScreenPrivacy.apply(activity,AppSettings(context)) }
        // Activity recreation completes before SystemUI's rotation animation.
        // Wait for the stable surface rather than testing its redacted transition frame.
        test.waitForIdleSync();test.uiAutomation.waitForIdle(1000,5000)
        val secure=test.uiAutomation.takeScreenshot()
        main { AppSettings(context).allowScreenshots=true;ScreenPrivacy.apply(activity,AppSettings(context)) }
        SystemClock.sleep(300)
        val allowed=test.uiAutomation.takeScreenshot() ?: error("Allowed system screenshot unavailable")
        val x=allowed.width/2;val y=allowed.height/2
        // Save the observed frames even if the assertion fails, for diagnosis.
        if(secure!=null)File(directory,"os-screenshots-blocked.png").outputStream().use { secure.compress(Bitmap.CompressFormat.PNG,100,it) }
        else File(directory,"os-screenshots-blocked.txt").writeText("Android rejected the secure screenshot; the same screen was captured after enabling screenshots.\n")
        File(directory,"os-screenshots-allowed.png").outputStream().use { allowed.compress(Bitmap.CompressFormat.PNG,100,it) }
        var focused=false;main { focused=activity.hasWindowFocus() }
        test.sendStatus(0,Bundle().apply { putString("stream","OS privacy samples: secure=${secure?.getPixel(x,y)?.toUInt()?.toString(16)}, allowed=${allowed.getPixel(x,y).toUInt().toString(16)}, focused=$focused, size=${allowed.width}x${allowed.height}\n") })
        // Android 11 can reject capture. Android 17's protected rotation frame
        // was measured as RGB (1,1,1); sample the app interior, not SystemUI.
        val hidden=secure==null || (1..3).all { column -> (1..3).all { row ->
            val pixel=secure.getPixel(secure.width*column/4,secure.height*row/4)
            Color.red(pixel)<=1 && Color.green(pixel)<=1 && Color.blue(pixel)<=1
        } }
        checkThat(hidden && allowed.getPixel(x,y) and 0x00ffffff!=0,
            "Actual OS captures hide the app surface when screenshots are blocked")
        secure?.recycle();allowed.recycle()
        main { AppSettings(context).allowScreenshots=false;ScreenPrivacy.apply(activity,AppSettings(context)) }
    }
    private fun modalPrivacy() {
        seed()
        main { call("showSettings") }
        val screenshotControl=views(activity.window.decorView).filterIsInstance<Switch>().single { it.text.toString()=="Block screenshots" }
        for((name,open) in listOf<Pair<String,()->Unit>>(
            "sheet" to { call("showWelcome") },
            "confirmation" to { call("message",R.string.not_connected,R.string.connect_mutation) }
        )) {
            main { AppSettings(context).allowScreenshots=false;open() }
            test.waitForIdleSync()
            val dialog=(field("dialogs") as Set<*>).filterIsInstance<Dialog>().single { it.isShowing }
            val bounds=android.graphics.Rect()
            main {
                val decor=dialog.window!!.decorView;val location=IntArray(2);decor.getLocationOnScreen(location)
                bounds.set(location[0],location[1],location[0]+decor.width,location[1]+decor.height)
            }
            check(!bounds.isEmpty)
            val medians=ArrayList<Int>()
            for(allow in listOf(false,true,false)) {
                // Exercise the Settings callback that updates every tracked window,
                // rather than bypassing that controller with a raw preference write.
                main { if(screenshotControl.isChecked==allow)screenshotControl.performClick() }
                SystemClock.sleep(300)
                val image=test.uiAutomation.takeScreenshot()
                if(image==null) {
                    check(!allow){"Unprotected modal screenshot unavailable"};medians.add(0)
                } else {
                    val samples=(1..3).flatMap { x -> (1..3).map { y -> android.graphics.Color.red(image.getPixel(bounds.left+bounds.width()*x/4,bounds.top+bounds.height()*y/4)) } }
                    medians.add(samples.sorted()[4]);image.recycle()
                }
                checkThat((dialog.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE==0)==allow,"$name window follows live screenshot control")
            }
            checkThat(medians[0]<=16 && medians[1]>=100 && medians[2]<=16,"Actual OS capture protects, exposes and protects $name surface")
            main { dialog.dismiss() }
        }
        main { call("showSettings") }
        val accessible=views(activity.window.decorView).filterIsInstance<Switch>()
        checkThat(accessible.all { it.text.isNotBlank() && it.minimumHeight>=activity.resources.displayMetrics.density*48 } &&
            accessible.filter { it.isEnabled }.all { it.isFocusable },"Settings expose labelled switches with 48dp targets and enabled controls are focusable")
    }
    private fun shell(command:String):String=test.uiAutomation.executeShellCommand(command).use { fd ->
        ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { it.readText() }
    }
    /** [inPackage] limits the search to windows of that package, so another app's Quick Settings tile cannot answer for our own window. */
    private fun node(text:String,inPackage:String?=null):AccessibilityNodeInfo? {
        // Some Compose SystemUI providers do not implement find-by-text for descriptions.
        fun find(root:AccessibilityNodeInfo):AccessibilityNodeInfo? {
            if(root.isVisibleToUser && (root.text?.toString()==text || root.contentDescription?.toString()?.contains(text)==true))return root
            for(index in 0 until root.childCount)root.getChild(index)?.let { find(it)?.let { found -> return found } }
            return null
        }
        for(root in test.uiAutomation.windows.mapNotNull { it.root }+listOfNotNull(test.uiAutomation.rootInActiveWindow)) {
            if(inPackage!=null && root.packageName?.toString()!=inPackage)continue
            find(root)?.let { return it }
        }
        return null
    }
    private fun tile(performance:Boolean=false) {
        if(!performance)check(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk")) {
            "Clipboard-write tile checks require a disposable emulator"
        }
        seed()
        test.uiAutomation.serviceInfo=test.uiAutomation.serviceInfo.apply {
            flags=flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        }
        // This part runs through SystemUI's actual QS token, rather than a plain Dialog fixture.
        val component="${context.packageName}/app.klipino.ui.ClipboardTileService"
        // SystemUI names the tile in its short form where the class is inside the package, as in the debug build.
        val specs=ComponentName(context,ClipboardTileService::class.java).let { listOf(it.flattenToString(),it.flattenToShortString()) }.map { "spec=custom($it)" }
        fun tileSpec(line:String)=specs.any(line::contains)
        val tileTitle=context.packageManager.getServiceInfo(ComponentName(context,ClipboardTileService::class.java),0).loadLabel(context.packageManager).toString()
        // The tile is described "Clipboard, Quick copy, ...". Android's own clipboard overlay, shown after a copy, has a node described
        // just "Clipboard", the debug build's tile title, so the tile is looked for by its title and the comma after it.
        val tileLabel="$tileTitle,"
        // The floating panel's heading, looked for only in our own windows: a Clipboard tile in Quick Settings
        // (another Klipino build's, or ours while the shade collapses) is described "Clipboard, Quick copy, ...".
        fun panelHeading()=node("Quick copy",context.packageName)
        fun shadeCollapsed():Boolean {
            val dump=shell("dumpsys activity service com.android.systemui/.SystemUIService")
            return if(dump.contains("isShadeOrQsExpanded="))dump.contains("isShadeOrQsExpanded=false")
            else Regex("mPanelExpanded[:=]\\s*false").containsMatchIn(dump) && Regex("mQsExpanded[:=]\\s*false").containsMatchIn(dump)
        }
        // SystemUI says the shade is collapsed while its full-screen window still draws the last frames of the collapse, and
        // until Android hides that window it takes every touch. A tap meant for the panel waits until Android's input no
        // longer lists the shade's window as visible and touchable.
        fun shadeReleasedTouch()=shadeCollapsed() && shell("dumpsys input").lineSequence().none { line ->
            line.contains("NotificationShade") && (line.contains("inputConfig=") || line.contains("visible=")) &&
                listOf("NOT_VISIBLE","NOT_TOUCHABLE","visible=false").none { line.contains(it) }
        }
        fun observedBounds(label:String):android.graphics.Rect {
            val bounds=android.graphics.Rect()
            // Inspect our actual attached Views directly. API 37's accessibility
            // provider can briefly omit a dialog while its window remains drawn.
            main {
                android.view.inspector.WindowInspector.getGlobalWindowViews().flatMap(::views)
                    .firstOrNull { it.isShown && it.isAttachedToWindow && it.contentDescription?.toString()==label }
                    ?.let { view ->
                        val position=IntArray(2);view.getLocationOnScreen(position)
                        bounds.set(position[0],position[1],position[0]+view.width,position[1]+view.height)
                    }
            }
            if(bounds.isEmpty)node(label)?.getBoundsInScreen(bounds)
            return bounds
        }
        fun panelBounds():android.graphics.Rect {
            val bounds=android.graphics.Rect()
            main {
                android.view.inspector.WindowInspector.getGlobalWindowViews().singleOrNull { root ->
                    root.isAttachedToWindow && views(root).filterIsInstance<TextView>()
                        .any { it.text.toString()==context.getString(R.string.quick_copy) }
                }?.let { root ->
                    val position=IntArray(2);root.getLocationOnScreen(position)
                    bounds.set(position[0],position[1],position[0]+root.width,position[1]+root.height)
                }
            }
            return bounds
        }
        fun nativeEntryReady(text:String):Boolean {
            var ready=false
            main {
                ready=android.view.inspector.WindowInspector.getGlobalWindowViews().flatMap(::views)
                    .filterIsInstance<TextView>().any { it.isAttachedToWindow && it.isShown &&
                        it.width>0 && it.height>0 && it.text.toString()==text }
            }
            return ready
        }
        fun tap(label:String) {
            val bounds=observedBounds(label)
            check(!bounds.isEmpty){"Native control bounds unavailable"}
            val time=SystemClock.uptimeMillis()
            android.util.Log.d("KlipinoTileTrace","$time test tap $label")
            for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)) {
                val event=MotionEvent.obtain(time,SystemClock.uptimeMillis(),action,bounds.centerX().toFloat(),bounds.centerY().toFloat(),0)
                event.source=android.view.InputDevice.SOURCE_TOUCHSCREEN
                try { check(test.uiAutomation.injectInputEvent(event,true)){"Native touch rejected"} } finally { event.recycle() }
                if(action==MotionEvent.ACTION_DOWN)SystemClock.sleep(50)
            }
        }
        fun expand(expectedState:Int=1) {
            shell("cmd statusbar collapse")
            await("Previous SystemUI shade collapse complete") {
                shadeCollapsed()
            }
            if(Build.VERSION.SDK_INT>=37) {
                val bounds=activity.windowManager.maximumWindowMetrics.bounds
                // Exercise the actual shade gesture, including its touch lifecycle.
                repeat(2) { shell("input touchscreen swipe ${bounds.centerX()} 1 ${bounds.centerX()} ${(bounds.height()*.72).toInt()} 350") }
            } else shell("cmd statusbar expand-settings")
            await("System tile state ready for interaction") {
                val dump=shell("dumpsys activity service com.android.systemui/.SystemUIService")
                (dump.contains("mExpansionFraction=1.0") || dump.contains("mPanelExpansionFraction=1.0")) && dump.lineSequence()
                    .any { (tileSpec(it) ||
                        Build.VERSION.SDK_INT==30 && it.contains("label=$tileTitle,")) && it.contains("state=$expectedState,") }
            }
            test.uiAutomation.waitForIdle(200,5000)
            if(arguments.getString("tileCommand")=="true")return
            repeat((arguments.getString("tilePage")?.toIntOrNull()?:1)-1) {
                if(node(tileLabel)==null) {
                    fun pager(root:AccessibilityNodeInfo):AccessibilityNodeInfo? {
                        if(root.viewIdResourceName=="com.android.systemui:id/qs_pager")return root
                        for(index in 0 until root.childCount)root.getChild(index)?.let { pager(it)?.let { found -> return found } }
                        return null
                    }
                    val target=test.uiAutomation.windows.mapNotNull { it.root }.firstNotNullOfOrNull { pager(it) }
                    val bounds=android.graphics.Rect()
                    if(target!=null)target.getBoundsInScreen(bounds)
                    else {
                        val screen=activity.windowManager.maximumWindowMetrics.bounds
                        bounds.set((screen.width()*.04).toInt(),(screen.height()*.23).toInt(),(screen.width()*.96).toInt(),(screen.height()*.55).toInt())
                    }
                    // Swipe through the pager centre, not the first row's tile
                    // controls, which consume horizontal gestures on Pixel API 37.
                    shell("input touchscreen swipe ${bounds.right-80} ${bounds.centerY()} ${bounds.left+80} ${bounds.centerY()} 500")
                }
            }
            await("Correct quick-copy tile visible") { node(tileLabel)?.isVisibleToUser==true }
            // Visible nodes can arrive before the QS pager finishes moving them.
            var previous=android.graphics.Rect();var stable=0
            await("Quick-copy tile bounds settled") {
                val current=android.graphics.Rect()
                node(tileLabel)?.getBoundsInScreen(current)
                stable=if(!current.isEmpty && current==previous)stable+1 else 0
                previous=current;stable>=4
            }
        }
        fun clickTile() {
            android.util.Log.d("KlipinoTileTrace","${SystemClock.uptimeMillis()} test invoke tile")
            if(arguments.getString("tileCommand")=="true")shell("cmd statusbar click-tile $component")
            else tap(tileLabel)
        }
        fun closePanel() {
            // Presence of a node does not mean the collapsing shade has released
            // touch input. Verify the actual system transition before tapping Close.
            await("Shade collapsed before closing panel") {
                shadeReleasedTouch()
            }
            var previous=android.graphics.Rect();var stable=0
            await("Panel Close bounds settled") {
                val current=observedBounds(context.getString(R.string.quick_close))
                stable=if(!current.isEmpty && current==previous)stable+1 else 0
                previous=current;stable>=4
            }
            tap(context.getString(R.string.quick_close))
            await("Close removes actual dialog window") {
                observedBounds(context.getString(R.string.quick_close)).isEmpty && node(context.getString(R.string.quick_close))==null
            }
        }
        val existing=arguments.getString("tilePresent")=="true"
        try {
            shell("cmd statusbar collapse")
            // Native addition is exercised manually on the Pixel. Test setup on the
            // disposable emulator uses SystemUI's command, not an app debug hook.
            if(!existing)shell("cmd statusbar add-tile $component")
            test.uiAutomation.waitForIdle(200,5000)
            main { activity.startActivity(Intent().setClassName(test.context.packageName,SyntheticClipboardActivity::class.java.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            test.uiAutomation.waitForIdle(200,5000)
            expand()
            clickTile()
            await("System tile presents newest synthetic entry") { node("Synthetic newest text")!=null }
            checkThat(node("Synthetic third text")!=null,"Floating panel shows three entries")
            checkThat(panelHeading()!=null,"System dialog heading present")
            checkThat(shell("dumpsys activity activities").lineSequence().any {
                it.contains("ResumedActivity") && it.contains("SyntheticClipboardActivity")
            },"Quick tile keeps the underlying activity resumed; no task launch animation")
            // Exercise the exact cleanup callback that used to close the native
            // window. Real SystemUI unbinding is observed separately on the Pixel.
            main {
                val root=android.view.inspector.WindowInspector.getGlobalWindowViews().single { candidate ->
                    candidate.isAttachedToWindow && views(candidate).filterIsInstance<TextView>()
                        .any { it.text.toString()==context.getString(R.string.quick_copy) }
                }
                var owner=root.context
                while(owner is ContextWrapper && owner !is ClipboardTileService)owner=owner.baseContext
                check(owner is ClipboardTileService){"Native dialog's tile service owner unavailable"}
                owner.onDestroy()
            }
            SystemClock.sleep(200)
            checkThat(!panelBounds().isEmpty && node("Synthetic newest text")!=null,
                "Tile service cleanup leaves its independently attached dialog open")
            if(performance) {
                // No clipboard write on a personal phone: its production recorder may be active.
                val folder=File(context.filesDir,"ui-evidence").apply { mkdirs() }
                val bounds=panelBounds()
                check(!bounds.isEmpty){"Attached native dialog window unavailable"}
                shell("cmd statusbar collapse");test.uiAutomation.waitForIdle(300,5000)
                val blocked=test.uiAutomation.takeScreenshot()
                main { AppSettings(context).allowScreenshots=true };SystemClock.sleep(200)
                val allowed=test.uiAutomation.takeScreenshot() ?: error("Quick-copy allowed screenshot unavailable")
                // Store only the owned synthetic panel, never the underlying notification shade.
                for((name,bitmap) in listOf("quick-blocked.png" to blocked,"quick-allowed.png" to allowed)) {
                    if(bitmap==null)continue
                    val panel=Bitmap.createBitmap(bitmap,bounds.left,bounds.top,bounds.width(),bounds.height())
                    File(folder,name).outputStream().use { panel.compress(Bitmap.CompressFormat.PNG,100,it) };panel.recycle()
                }
                // A grid across the panel rather than its one middle pixel, which can land on a thumbnail or a letter.
                val points=(1..5).flatMap { column -> (1..5).map { row -> bounds.left+bounds.width()*column/6 to bounds.top+bounds.height()*row/6 } }
                fun light(bitmap:Bitmap,point:Pair<Int,Int>)=bitmap.getPixel(point.first,point.second).let { maxOf(android.graphics.Color.red(it),android.graphics.Color.green(it),android.graphics.Color.blue(it)) }
                // SystemUI's dim layer can make a protected surface dark grey rather than RGB zero.
                checkThat((blocked==null || points.all { light(blocked,it)<=16 }) &&
                    points.count { light(allowed,it)>=100 }>=20,"Actual OS capture follows quick-panel privacy")
                blocked?.recycle();allowed.recycle();main { AppSettings(context).allowScreenshots=false }
                // Re-tap while a panel is open: Android must collapse the reopened
                // shade and retain exactly one panel, rather than refreshing behind it.
                expand();clickTile()
                await("Repeated tile click collapses shade") {
                    shadeCollapsed()
                }
                checkThat(!panelBounds().isEmpty,"Re-tap keeps exactly one attached quick panel")
                closePanel()
                await("Initial performance panel dismissed") { node("Synthetic newest text")==null }
                val timings=ArrayList<Long>()
                var accessibilityTimeouts=0
                val loading=ArrayList<Double>();val results=org.json.JSONArray()
                val trials=arguments.getString("tileTrials")?.toIntOrNull()?.coerceIn(1,30)?:30
                repeat(trials) { index ->
                    expand()
                    val start=SystemClock.elapsedRealtime()
                    FrameEvidence.begin()
                    clickTile()
                    val deadline=start+2000
                    while(node("Synthetic newest text")==null && SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(10)
                    val accessibilityAvailable=node("Synthetic newest text")!=null
                    if(accessibilityAvailable)timings.add(SystemClock.elapsedRealtime()-start) else accessibilityTimeouts++
                    checkThat(nativeEntryReady("Synthetic newest text") && nativeEntryReady("Synthetic third text"),
                        "Newest entries are visibly attached in the native dialog")
                    val first=panelBounds()
                    SystemClock.sleep(120)
                    val settled=panelBounds()
                    checkThat(!first.isEmpty && first==settled,"Loaded native dialog bounds stay stable")
                    val evidence=FrameEvidence.snapshot()
                    val layouts=evidence.getJSONArray("layouts")
                    checkThat(layouts.length()>0 && (0 until layouts.length()).all {
                        layouts.getJSONObject(it).getInt("height")==layouts.getJSONObject(0).getInt("height") &&
                            layouts.getJSONObject(it).getInt("width")==layouts.getJSONObject(0).getInt("width")
                    },"Loading keeps the native dialog window size stable")
                    check(evidence.getDouble("loading_ms")>=0){"Actual loaded dialog pre-draw was not observed"}
                    loading.add(evidence.getDouble("loading_ms"))
                    evidence.put("trial",index+1)
                    evidence.put("accessibility_available_ms",if(accessibilityAvailable)timings.last() else org.json.JSONObject.NULL)
                    if(!accessibilityAvailable)evidence.put("accessibility_observation_timeout_ms",2000)
                    evidence.put("bounds",first.toShortString())
                    results.put(evidence)
                    File(folder,"tile-warm-frames.json").writeText(results.toString(2))
                    test.sendStatus(0,Bundle().apply { putString("stream","Trial ${index+1}: app loaded pre-draw=${loading.last()} ms; accessibility availability=${if(accessibilityAvailable)"${timings.last()} ms" else "not observed within 2000 ms"}\n") })
                    closePanel()
                    await("Performance panel dismissed ${index+1}") { node("Synthetic newest text")==null }
                }
                if(accessibilityTimeouts==0) {
                    val sorted=timings.sorted();val p95=sorted[(kotlin.math.ceil(sorted.size*.95).toInt()-1).coerceAtLeast(0)]
                    log.append("Actual SystemUI tile invocation (${if(arguments.getString("tileCommand")=="true")"statusbar command" else "native touch"}) to accessibility availability, $trials warm openings: p50=${sorted[(sorted.size-1)/2]} ms, p95=$p95 ms, max=${sorted.last()} ms\n")
                } else log.append("Accessibility availability observed in ${timings.size}/$trials openings; $accessibilityTimeouts timed out at 2000 ms. Whole-run accessibility percentiles unavailable.\n")
                test.sendStatus(0,Bundle().apply { putString("stream",log.lines().last { it.isNotBlank() }+"\n") })
                val loaded95=loading.sorted()[(kotlin.math.ceil(loading.size*.95).toInt()-1).coerceAtLeast(0)]
                test.sendStatus(0,Bundle().apply { putString("stream","Actual loaded dialog pre-draw p95=$loaded95 ms; accessibility timeouts=$accessibilityTimeouts/$trials\n") })
                checkThat(loaded95<=500,"Warm latest-three loaded pre-draw meets p95 <= 500 ms")
                return
            }
            val copiedText="Synthetic second\nwith exact whitespace  "
            node(copiedText)!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            await("Single tap dismisses quick copy") { panelHeading()==null }
            await("Underlying application remains foreground after copying") {
                shell("dumpsys activity activities").lineSequence().any { it.contains("ResumedActivity") && it.contains("SyntheticClipboardActivity") }
            }
            val hash=java.security.MessageDigest.getInstance("SHA-256").digest(copiedText.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            shell("am start -W -n ${test.context.packageName}/app.klipino.SyntheticClipboardActivity -a ${SyntheticClipboardActivity.READ_HASH}")
            await("Native quick copy preserves exact full text and whitespace") { node("Clipboard SHA-256: $hash")!=null }
            expand()
            clickTile()
            await("Tile can reopen one panel") { panelHeading()!=null }
            closePanel()
            await("Close dismisses floating panel") { panelHeading()==null }
            expand();clickTile()
            await("Panel reopens before outside dismissal") { node("Synthetic newest text")!=null }
            await("Shade collapsed before outside dismissal") { shadeReleasedTouch() }
            shell("input tap 4 ${(activity.windowManager.maximumWindowMetrics.bounds.height()*.9).toInt()}")
            await("Outside tap dismisses the native quick dialog") { node(context.getString(R.string.quick_close))==null }
            expand();clickTile()
            await("Panel reopens before system Back") { node("Synthetic newest text")!=null }
            await("Shade collapsed before system Back") { shadeCollapsed() }
            test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            await("System Back dismisses the native quick dialog") { node(context.getString(R.string.quick_close))==null }
            main { AppSettings(context).tileMode="history";call("showSettings") }
            context.startActivity(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            await("Settings remains open before full-history tile") { var ready=false;main { ready=field("pageKind")=="settings" };ready }
            expand()
            // Without the recorder the tile's small line names its state, and the tile still says what a tap does.
            var state:String?=null;main { state=client.situation().takeIf { it.needsPerson }?.let { app.klipino.ui.RecorderWords.name(context,it) } }
            await("Published tile reflects the new History mode") { node(context.getString(R.string.tile_subtitle))!=null }
            state?.let { name -> await("Published tile names the recorder's state") { node(tileLabel)?.contentDescription?.toString()?.contains(name)==true } }
            clickTile()
            await("Full-history tile returns existing Settings to History") {
                var ready=false;main { ready=field("pageKind")=="" && (field("home") as HistoryHome).root.visibility==View.VISIBLE };ready
            }
            checkThat(panelHeading()==null,"Full-history mode does not open a floating panel")
            main { AppSettings(context).tileMode="quick" }
            expand()
            await("Published tile reflects the restored Quick copy mode") { node(context.getString(R.string.quick_copy))!=null }
            clickTile()
            await("Changing back to Quick copy opens the floating panel") { node("Synthetic newest text")!=null && panelHeading()!=null }
            closePanel()
            // Hold the main thread so both presses wait in its queue and run back to back, before the first panel has drawn.
            expand()
            main { repeat(2) { shell("cmd statusbar click-tile $component") };SystemClock.sleep(600) }
            await("Double press opens quick copy") { node("Synthetic newest text")!=null }
            checkThat(!panelBounds().isEmpty,"Two presses before the first panel draws share exactly one panel")
            closePanel()
            val valid=SnapshotCodec.encode(PrivateHistory.readOffline(context))
            fun replace(payload:ByteArray) {
                writeFixturePayload(test,payload)
                PrivateHistory.invalidate()
            }
            try {
                replace(byteArrayOf(1,2,3))
                expand();clickTile()
                await("Actual QS dialog exposes storage-read recovery") { node(context.getString(R.string.quick_failed))!=null }
                await("Shade collapsed before native error recovery") { shadeCollapsed() }
                checkThat(node(context.getString(R.string.open_app))?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true,
                    "Native error Open app accepts activation")
                // Written in the short form for the debug package (app.klipino/.ui.MainActivity), as the tile's spec is.
                val history=ComponentName(context,MainActivity::class.java).let { listOf(it.flattenToString(),it.flattenToShortString()) }
                await("Native error Open app uses its valid QS token before dismissing") {
                    node(context.getString(R.string.quick_close))==null && shell("dumpsys activity activities").lineSequence()
                        .any { line -> line.contains("ResumedActivity") && history.any(line::contains) }
                }
            } finally { replace(valid) }
            main { AppSettings(context).tileEnabled=false }
            expand(0);tap(tileLabel);SystemClock.sleep(250)
            checkThat(node(context.getString(R.string.quick_close))==null,"Disabled native tile cannot open quick copy")
            main { AppSettings(context).tileEnabled=true }
            expand();clickTile()
            await("Re-enabled tile opens quick copy") { node("Synthetic newest text")!=null }
            closePanel()
        } finally {
            main { AppSettings(context).allowScreenshots=false };node(context.getString(R.string.quick_close))?.performAction(AccessibilityNodeInfo.ACTION_CLICK);shell("cmd statusbar collapse")
            if(!existing) {
                shell("cmd statusbar remove-tile $component")
                // The run ends by stopping this process. If SystemUI is then still bound to tell the service of the removal, Android 14 keeps
                // that binding for good and every later tile comes up without its token. Leave only once the tile is gone and unbound.
                val end=SystemClock.elapsedRealtime()+15_000
                fun settle(done:()->Boolean) { while(!done() && SystemClock.elapsedRealtime()<end)SystemClock.sleep(100) }
                settle { shell("dumpsys activity service com.android.systemui/.SystemUIService").lineSequence().none(::tileSpec) }
                settle { shell("dumpsys activity services $component").lineSequence().none { it.contains("ConnectionRecord") && !it.contains("DEAD") } }
            }
        }
    }
    /** Actual fork/official Shizuku attachment without writing the emulator clipboard. */
    private fun pausedConnection() {
        seed(paused=true)
        val prefs=client.preferences
        val configured=CountDownLatch(1)
        main { client.updateRecovery(automatic=false,afterBoot=false) { checkThat(it,"Paused validation recovery disabled");configured.countDown() } }
        check(configured.await(8,TimeUnit.SECONDS))
        check(prefs.activate() && prefs.completeSetup())
        try {
            main { client.connect(true) }
            test.sendStatus(0,Bundle().apply { putString("stream","Waiting for isolated validation Shizuku permission and paused attachment\n") })
            val deadline=SystemClock.elapsedRealtime()+60_000
            while(!client.connected() && SystemClock.elapsedRealtime()<deadline)SystemClock.sleep(80)
            checkThat(client.connected(),"Actual paused Shizuku attachment succeeds")
            val daemon=DaemonClient::class.java.getDeclaredField("remote").apply { isAccessible=true }.get(client) as app.klipino.ipc.IClipboardDaemon
            val state=daemon.status()
            checkThat(state.getInt("uid")==2000 && state.getBoolean("listening") && state.getBoolean("leaseAlive"),"Authorized shell listener and Shizuku lease are live")
            checkThat(state.getBoolean("paused") && !state.getBoolean("active") && state.getInt("count")==3,"Paused attachment retains only the synthetic fixture")
            checkThat(state.getBoolean("storageVerified") && state.getBoolean("ownerStopVerified") && state.getString("issue").isNullOrEmpty(),"Real private storage and owner-stop checks succeed")
            checkThat(state.getLong("saved")==0L && state.getLong("queueDrops")==0L,"No captures or queue drops during paused attachment")
        } finally {
            val stopped=CountDownLatch(1)
            main { client.stopRecording { stopped.countDown() } }
            check(stopped.await(10,TimeUnit.SECONDS))
            checkThat(prefs.options().explicitlyStopped,"Paused validation recorder stopped durably")
        }
    }
    private fun commandErrors() {
        check(context.packageName.endsWith(".validation") && (Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk"))) {
            "Rejected-command fixtures require an isolated disposable emulator"
        }
        val theme=arguments.getString("theme","light")!!
        check(theme in listOf("light","dark")) { "Error capture theme must be light or dark" }
        seed(paused=true,theme=theme)
        val preferences=client.preferences
        val configured=CountDownLatch(1)
        main { client.updateRecovery(automatic=false,afterBoot=false) { checkThat(it,"Command fixture recovery disabled");configured.countDown() } }
        check(configured.await(8,TimeUnit.SECONDS))
        check(preferences.activate() && preferences.completeSetup())
        try {
            main { client.connect(true) }
            await("Actual paused Shizuku connection for rejected commands") { client.connected() }
            val daemon=DaemonClient::class.java.getDeclaredField("remote").apply { isAccessible=true }.get(client) as app.klipino.ipc.IClipboardDaemon
            val before=daemon.status()
            checkThat(before.getInt("uid")==2000 && before.getBoolean("paused") && before.getBoolean("listening"),"Real shell recorder is connected and paused")
            PrivateHistory.invalidate()
            val saved=PrivateHistory.readOffline(context)
            fun failure():Dialog {
                var dialog:Dialog?=null
                main { dialog=(field("dialogs") as Set<*>).filterIsInstance<Dialog>().singleOrNull { it.isShowing } }
                return dialog?:error("Actual operation-failure sheet absent")
            }
            fun rejectedCommand() {
                val response=java.util.concurrent.atomic.AtomicReference<Bundle>()
                val received=CountDownLatch(1)
                // Main's connected guard and callback are real. Only the invalid
                // argument is one the fixed limit choices can never send.
                val action:(app.klipino.ipc.IClipboardDaemon)->Bundle={ service ->
                    service.setLimit(MIN_LIMIT-1).also { response.set(it);received.countDown() }
                }
                main { MainActivity::class.java.declaredMethods.single { it.name=="command" && it.parameterCount==2 }
                    .apply { isAccessible=true }.invoke(activity,action,null) }
                check(received.await(8,TimeUnit.SECONDS))
                checkThat(!response.get().getBoolean("ok") && response.get().getString("issue")=="INVALID_HISTORY_LIMIT","Real daemon rejects invalid capacity before writing history")
                await("Actual operation-failure sheet exposes both recovery controls") {
                    node(context.getString(R.string.view_diagnostics))!=null && node(context.getString(R.string.done))!=null
                }
                main { checkThat(failure().window!!.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0,"Operation-failure sheet retains screenshot protection") }
                val after=daemon.status()
                checkThat(after.getLong("generation")==before.getLong("generation") && after.getInt("count")==3 && after.getInt("limit")==before.getInt("limit"),"Rejected command leaves generation, count and capacity unchanged")
            }
            rejectedCommand();test.waitForIdleSync();capture("operation-failure-diagnostics",failure().window!!)
            checkThat(node(context.getString(R.string.view_diagnostics))?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true,"Actual operation-failure View diagnostics control accepts activation")
            await("Operation-failure Diagnostics opens its real page") { var ready=false;main { ready=field("pageKind")=="diagnostics" };ready }
            main { checkThat(field("operationIssue")=="INVALID_HISTORY_LIMIT","Diagnostics preserves the actual rejected-command issue") }
            capture("operation-failure-diagnostics-page")
            test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            await("System Back returns from operation Diagnostics") { var ready=false;main { ready=field("pageKind")=="" };ready }
            rejectedCommand();test.waitForIdleSync();capture("operation-failure-done",failure().window!!)
            val dialog=failure()
            checkThat(node(context.getString(R.string.done))?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true,"Actual operation-failure Done control accepts activation")
            await("Done dismisses the actual failure sheet and keeps Main visible") { var ready=false;main { ready=!dialog.isShowing && field("pageKind")=="" && activity.hasWindowFocus() };ready }
            PrivateHistory.invalidate()
            checkThat(PrivateHistory.readOffline(context)==saved,"Both rejected commands preserve the complete synthetic snapshot")
        } finally {
            val stopped=CountDownLatch(1)
            main { client.stopRecording { stopped.countDown() } }
            check(stopped.await(10,TimeUnit.SECONDS))
            checkThat(preferences.options().explicitlyStopped,"Command fixture recorder stopped durably")
            main { AppSettings(context).appearance="light" }
        }
    }
    private fun recovery() {
        seed()
        val preferences=RecorderPreferences(context)
        checkThat(preferences.options().explicitlyStopped,"Explicit stop persisted before helper shutdown")
        val done=CountDownLatch(1)
        main { client.updateRecovery(automatic=false,afterBoot=false) { checkThat(it,"Recovery controls saved durably");done.countDown() } }
        check(done.await(8,TimeUnit.SECONDS))
        checkThat(!preferences.options().automatic && !preferences.options().afterBoot,"Recovery and reboot controls persist independently")
        main { client.connect(false) }
        SystemClock.sleep(300)
        checkThat(!client.connected(),"Background connect cannot bypass explicit stop or recovery off")
        checkThat(!client.recoveryAllowed(),"No foreground recovery requested after explicit stop")
        checkThat(PrivateHistory.readOffline(context).entries.size==3,"Stop retains history for offline reading")
        val restored=CountDownLatch(1)
        main { client.updateRecovery(automatic=true,afterBoot=true) { restored.countDown() } }
        check(restored.await(8,TimeUnit.SECONDS))
        val directory=File(context.applicationInfo.dataDir,"shared_prefs")
        val file=File(directory,"recorder_recovery.xml")
        val previous=preferences.options()
        check(directory.setWritable(false,true) && file.setWritable(false,true))
        try {
            checkThat(!preferences.setAutomatic(false),"Failed durable preference write reports failure")
            checkThat(preferences.options()==previous,"Failed preference write restores in-memory recording options")
        } finally { directory.setWritable(true,true);file.setWritable(true,true) }
        checkThat(preferences.setAutomatic(previous.automatic),"Recording preferences remain writable after failure recovery")
    }
    private fun onboarding() {
        seed()
        val settings=AppSettings(context)
        fun launcher() {
            main { activity.finish() }
            activity=test.startActivitySync(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClass(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        }
        fun shown():List<Dialog> { var value=emptyList<Dialog>();main { value=(field("dialogs") as Set<*>).filterIsInstance<Dialog>().filter { it.isShowing } };return value }
        fun press(label:String) { main { views(shown().single().window!!.decorView).filterIsInstance<TextView>().single { it.text.toString()==label }.performClick() } }
        fun titled(id:Int)=shown().singleOrNull()?.let { d -> var found=false;main { found=views(d.window!!.decorView).filterIsInstance<TextView>().any { it.text.toString()==context.getString(id) } };found }==true
        // "First time only" is for someone who has not set up recording: they get the welcome, and no background guidance yet.
        settings.welcome="once";settings.welcomeSeen=false;settings.backgroundSuggestion=true;settings.backgroundSeen=false
        check(context.getSharedPreferences("recorder_recovery",Context.MODE_PRIVATE).edit().putBoolean("setup_completed",false).commit())
        launcher()
        await("First launcher opening presents welcome") { shown().size==1 }
        test.waitForIdleSync();capture("welcome",shown().single().window!!)
        main {
            val dialog=shown().single()
            checkThat(views(dialog.window!!.decorView).filterIsInstance<TextView>().any { it.text.toString()==context.getString(R.string.welcome_title) },"Welcome greets a user who has not set up recording")
            checkThat(dialog.window!!.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0,"Welcome respects screenshot protection")
        }
        press(context.getString(R.string.port_welcome_explore))
        await("Welcome closes when acknowledged") { shown().isEmpty() }
        test.uiAutomation.waitForIdle(200,5000)
        checkThat(settings.welcomeSeen,"Welcome acknowledgement persists")
        checkThat(shown().isEmpty() && !settings.backgroundSeen,"Background guidance waits until recording is set up")
        // A set-up user is not asked to set up again: the unseen welcome is skipped and background guidance comes first, on a
        // visit after saved copies were on screen. Before that it waits, so it never covers the first copy.
        settings.welcomeSeen=false;settings.backgroundDue=true;check(client.preferences.completeSetup());launcher()
        // Android may already report no battery limit on Klipino and its Shizuku app: then nothing is offered, and it counts as reviewed.
        val offered=!BackgroundSettings(activity).complete()
        if(offered) {
            await("Set-up user gets background guidance without a welcome") { titled(R.string.background_reliability) }
            press("Not now")
            await("Background guidance can be dismissed") { shown().isEmpty() }
        } else test.uiAutomation.waitForIdle(200,5000)
        checkThat(settings.welcomeSeen,"Once mode counts the skipped welcome as seen")
        checkThat(shown().isEmpty() && settings.backgroundSeen,"Optional background suggestion acknowledged")
        settings.backgroundSeen=false;main { settings.backgroundDue=false;call("maybeShowPrompts") }
        test.uiAutomation.waitForIdle(200,5000)
        checkThat(shown().isEmpty() && !settings.backgroundSeen,"Background guidance waits until saved copies have been on screen on an earlier visit")
        settings.backgroundSeen=true
        launcher();test.uiAutomation.waitForIdle(200,5000)
        checkThat(shown().isEmpty(),"Once mode does not repeat acknowledged welcome")
        settings.welcome="each";settings.backgroundSeen=false;settings.backgroundDue=true;launcher()
        await("Each-launch mode presents welcome") { shown().size==1 }
        checkThat(titled(R.string.welcome_title),"Welcome appears before background guidance")
        press(context.getString(R.string.port_welcome_explore))
        if(offered) {
            await("Background guidance follows deliberate welcome acknowledgement") { titled(R.string.background_reliability) }
            press("Not now")
        }
        await("Background guidance closes after the each-launch welcome") { shown().isEmpty() && settings.backgroundSeen }
        val monitor=test.addMonitor(MainActivity::class.java.name,null,false)
        main { activity.recreate() }
        activity=test.waitForMonitorWithTimeout(monitor,10_000) as? MainActivity ?: error("Onboarding recreation failed")
        test.removeMonitor(monitor);test.uiAutomation.waitForIdle(200,5000)
        checkThat(shown().isEmpty(),"Rotation/recreation does not count as another launcher opening")
        settings.welcome="never";settings.welcomeSeen=false;settings.backgroundSuggestion=false;launcher()
        test.uiAutomation.waitForIdle(200,5000)
        checkThat(shown().isEmpty(),"Off mode allows launching without optional prompts")
        main { call("support") }
        main {
            val labels=views(shown().single().window!!.decorView).filterIsInstance<TextView>().map { it.text.toString() }
            listOf("Leave feedback","Star on GitHub","Share app").forEach { checkThat(labels.contains(it),"Real optional support action: $it") }
            shown().single().dismiss();call("help")
            val labelsGuide=views(activity.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
            // Samsung and Xiaomi phones name the row to tap differently, and the guide follows the phone. Steps the phone confirms
            // keep only their headings; the restart step is never confirmed, so its directions always show.
            val unlock=when { BackgroundSettings.samsung->R.string.setup_debugging_samsung;BackgroundSettings.xiaomi->R.string.setup_debugging_xiaomi;else->R.string.setup_debugging }
            val facts=MainActivity::class.java.getDeclaredField("helpFacts").apply { isAccessible=true }.get(activity) as DetailPages.SetupFacts
            fun open(step:Int)=facts.step==null || step>=facts.step!!
            listOfNotNull(R.string.setup_install.takeIf { open(1) },unlock.takeIf { open(2) && !facts.developerOn },R.string.setup_pair.takeIf { open(2) },
                (if(facts.pairedBefore)R.string.guide_start_again else R.string.guide_pair).takeIf { open(3) },
                R.string.guide_pair_again.takeIf { open(3) && facts.pairedBefore },
                R.string.guide_access_why.takeIf { open(4) },R.string.setup_authorise.takeIf { open(4) },R.string.guide_test_before.takeIf { open(5) },
                R.string.setup_background.takeIf { open(6) },R.string.setup_reboot,R.string.guide_restart_start)
                .forEach { id ->
                    // The steps name the Shizuku app as this phone lists it.
                    val paragraph=context.getString(id,serviceAppName(context)).replaceFirst(Regex("^\\d+\\.\\s*"),"")
                    checkThat(labelsGuide.contains(paragraph),"Guide retains setup instructions: ${paragraph.substringBefore('.')}")
                }
            checkThat(labelsGuide.contains(context.getString(R.string.state_open_service,serviceAppName(context))) && (!open(4) || labelsGuide.contains(context.getString(R.string.state_allow))),"Offline guide exposes Shizuku and Allow access actions")
        }
    }
    private fun bootIdentityRecovery() {
        requireDisposableEmulator(test);seed()
        val args=rikka.shizuku.Shizuku.UserServiceArgs(ComponentName(context,app.klipino.daemon.ClipboardUserService::class.java))
            .daemon(true).processNameSuffix("boot_fixture").version(BuildConfig.VERSION_CODE).tag("klipino-boot-identity-fixture")
        val connected=CountDownLatch(1)
        var binder:IBinder?=null
        val connection=object:ServiceConnection {
            override fun onServiceConnected(name:ComponentName,value:IBinder) { binder=value;connected.countDown() }
            override fun onServiceDisconnected(name:ComponentName) { }
        }
        main { rikka.shizuku.Shizuku.bindUserService(args,connection) }
        try {
            checkThat(connected.await(15,TimeUnit.SECONDS),"Isolated boot-identity helper starts")
            val service=app.klipino.ipc.IClipboardDaemon.Stub.asInterface(binder!!)
            val material=HistoryKeys.load(context)
            fun attach(boot:Int):Bundle {
                val (a,b)=PrivateHistory.openForDaemon(context)
                val key=material.bytes.copyOf()
                return try { service.attachEncrypted(a,b,rikka.shizuku.Shizuku.getBinder()!!,key,material.storageId,boot) }
                finally { key.fill(0);a.close();b.close() }
            }
            val unknown=attach(-1)
            checkThat(unknown.getBoolean("ok") && !unknown.getBoolean("bootIdentityKnown"),"Unavailable boot identity permits ordinary recording without claiming a timed clock")
            val boot=AndroidHistoryClock(context).now().boot
            checkThat(boot>=0,"App supplies a verified boot identity")
            val recovered=attach(boot)
            checkThat(recovered.getBoolean("ok") && recovered.getBoolean("bootIdentityKnown"),"The same leased helper recovers when boot identity becomes available")
            val conflicting=attach(boot+1)
            checkThat(!conflicting.getBoolean("ok") && conflicting.getString("issue")=="ENCRYPTION_IDENTITY_CHANGED","A conflicting known boot identity remains rejected")
            val unknownAgain=attach(-1)
            checkThat(!unknownAgain.getBoolean("ok") && unknownAgain.getString("issue")=="ENCRYPTION_IDENTITY_CHANGED","A known clock cannot be downgraded to unknown")
            checkThat(attach(boot).getBoolean("ok"),"Rejected identity changes leave the correct attachment usable")
        } finally {
            val dead=CountDownLatch(1)
            binder?.linkToDeath({dead.countDown()},0)
            main { rikka.shizuku.Shizuku.unbindUserService(args,connection,true) }
            if(binder?.isBinderAlive==true)check(dead.await(12,TimeUnit.SECONDS)) { "Boot fixture helper did not stop" }
        }
    }
    private fun helperFailure() {
        requireDisposableEmulator(test)
        seed()
        val argsField=DaemonClient::class.java.getDeclaredField("args").apply { isAccessible=true }
        val retriesField=DaemonClient::class.java.getDeclaredField("retries").apply { isAccessible=true }
        val original=argsField.get(client)
        val invalid=rikka.shizuku.Shizuku.UserServiceArgs(ComponentName(context.packageName,"app.klipino.daemon.MissingFixtureService"))
            .daemon(true).processNameSuffix("failure_fixture").version(BuildConfig.VERSION_CODE).tag("klipino-startup-failure-fixture")
        try {
            val enabled=CountDownLatch(1)
            main { client.updateRecovery(automatic=true) { checkThat(it,"Automatic recovery is enabled for the retry fixture");enabled.countDown() } }
            check(enabled.await(8,TimeUnit.SECONDS))
            main { argsField.set(client,invalid);client.connect(true);client.setRecoveryActive(true) }
            val deadline=SystemClock.elapsedRealtime()+45_000
            while(SystemClock.elapsedRealtime()<deadline) {
                var failed=false
                main { failed=client.connectionStage()==ConnectionStage.FAILED && !client.message.startsWith("Recorder stopped by you") }
                if(failed)break
                SystemClock.sleep(100)
            }
            checkThat(!client.connected(),"A helper launch failure never claims a connection")
            main {
                call("diagnostics")
                val latest=field("latest") as Bundle
                val report=DetailPages(Ui(activity)).report(latest,true)
                checkThat(report.contains("HELPER_START_TIMEOUT"),"Actual failed helper startup reaches the copied diagnostic report")
                checkThat(views(activity.window.decorView).filterIsInstance<TextView>().any { it.text.toString()=="Recorder did not start" },"Actual startup failure shows specific recovery guidance")
                // Shizuku did not start the helper, so the action opens Shizuku. The launch is observed here, not carried out.
                var opened:String?=null
                val monitor=object:Instrumentation.ActivityMonitor() {
                    override fun onStartActivity(intent:Intent):Instrumentation.ActivityResult { opened=intent.component?.packageName;return Instrumentation.ActivityResult(Activity.RESULT_CANCELED,null) }
                }
                test.addMonitor(monitor)
                try { views(field("page") as View).filterIsInstance<Button>().single { it.text.toString()==app.klipino.ui.RecorderWords.text(context,R.string.state_open_service) }.performClick() }
                finally { test.removeMonitor(monitor) }
                val managers=client.installedManagers()
                if(managers.size==1)checkThat(opened==managers.single(),"Startup failure action opens the installed Shizuku app")
                else (field("dialogs") as Set<*>).filterIsInstance<Dialog>().single { it.isShowing }.let { chooser ->
                    checkThat(views(chooser.window!!.decorView).filterIsInstance<TextView>().any { it.text.toString()==context.getString(R.string.choose_service_app) },"Startup failure action offers the installed Shizuku apps")
                    chooser.dismiss()
                }
                checkThat(field("pageKind")=="diagnostics","Startup failure action keeps Diagnostics open")
            }
            await("Automatic recovery starts another connection attempt") {
                var retrying=false
                main { retrying=retriesField.getInt(client)>0 && client.connectionStage()==ConnectionStage.CONNECTING }
                retrying
            }
            val loaded=CountDownLatch(1)
            lateinit var page:DaemonClient.Page
            main { client.requestPage(DaemonClient.PageReads(),"",0) { page=it;loaded.countDown() } }
            check(loaded.await(8,TimeUnit.SECONDS))
            checkThat(page.status.getString("connectionIssue")=="HELPER_START_TIMEOUT","Retry keeps the previous helper startup failure in diagnostics")
            main {
                val diagnostic=DetailPages(Ui(activity)).diagnostics(page.status,true,{}, {},{})
                checkThat(views(diagnostic.view).filterIsInstance<TextView>().any { it.text.toString()=="Recorder did not start" },"Diagnostics explains the startup failure during an automatic retry")
            }
        } finally {
            main {
                client.setRecoveryActive(false)
                rikka.shizuku.Shizuku.unbindUserService(invalid,null,true)
                argsField.set(client,original)
            }
            stopRecorderForFixture(test)
        }
    }
    private fun customization() {
        seed();main { call("showSettings") }
        main {
            val controls=views(activity.window.decorView).filterIsInstance<Switch>()
            listOf(R.string.tile_enabled,R.string.return_after_copy).forEach { id ->
                controls.single { it.text.toString()==context.getString(id) }.apply { if(isChecked)performClick() }
            }
            views(field("page") as View).single { it.tag=="MOTION" }.performClick()
            val dialog=(field("dialogs") as Set<*>).filterIsInstance<Dialog>().single { it.isShowing }
            views(dialog.window!!.decorView).filterIsInstance<RadioButton>().single { it.text.toString()==context.getString(R.string.html_port_motion_reduced) }.performClick()
            views(dialog.window!!.decorView).filterIsInstance<Button>().single { it.text.toString()==context.getString(R.string.done) }.performClick()
        }
        val completed=CountDownLatch(1)
        main { client.updateRecovery(automatic=false,afterBoot=false) { checkThat(it,"All-off recovery choices saved");completed.countDown() } }
        check(completed.await(8,TimeUnit.SECONDS))
        val settings=AppSettings(context)
        settings.welcome="never";settings.backgroundSuggestion=false;settings.appearance="system"
        checkThat(!settings.tileEnabled && !settings.motion && !settings.returnAfterCopy,"Optional quick access and motion controls persist Off")
        checkThat(context.packageManager.getComponentEnabledSetting(ComponentName(context,ClipboardTileService::class.java))==android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,"Disabled tile is unavailable to SystemUI")
        checkThat(!client.recoveryAllowed(),"All-off preferences do not start recovery")
        val raw=context.getSharedPreferences("appearance",Context.MODE_PRIVATE)
        check(raw.edit().putInt("mode",7).putString("return_after_copy","invalid").commit())
        checkThat(settings.appearance=="system" && settings.returnAfterCopy,"Malformed legacy presentation values use compatible defaults")
        settings.returnAfterCopy=false;settings.appearance="system"
        val monitor=test.addMonitor(MainActivity::class.java.name,null,false)
        main { activity.recreate() }
        activity=test.waitForMonitorWithTimeout(monitor,10_000) as? MainActivity ?: error("All-off recreation failed")
        test.removeMonitor(monitor);test.waitForIdleSync()
        main { checkThat((field("dialogs") as Set<*>).isEmpty(),"All-off recreation shows no optional popup") }
        checkThat(!AppSettings(context).tileEnabled && !AppSettings(context).motion && AppSettings(context).welcome=="never","All-off settings survive recreation")
        // Restore the test component for subsequent suites, not the owner's phone tile.
        main { context.packageManager.setComponentEnabledSetting(ComponentName(context,ClipboardTileService::class.java),android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED,android.content.pm.PackageManager.DONT_KILL_APP);settings.tileEnabled=true }
    }
    /** The chips under the search field take the colour given to them by hold or by the screen reader, keep it, and go back to Default. */
    private fun chipColors() {
        stopRecorderForFixture(test)
        val entries=listOf(Entry(6,6,"Synthetic train",folder="Travel"),Entry(5,5,"Synthetic oats",folder="Shopping"),
            Entry(4,4,"Synthetic pinned address",pinned=true),Entry(3,3,"Synthetic plain"))
        writeFixturePayload(test,SnapshotCodec.encode(Snapshot(1,100,7,false,entries)))
        PrivateHistory.invalidate()
        check(context.getSharedPreferences("chip_colors",Context.MODE_PRIVATE).edit().clear().commit())
        fun start(theme:String) {
            AppSettings(context).apply { welcome="never";backgroundSuggestion=false;allowScreenshots=false;hideRecents=true;appearance=theme;motion=false;tellNightMode() }
            activity=test.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            await("Synthetic history with pins and folders loaded ($theme)") { var ready=false;main { ready=(field("home") as HistoryHome).adapter.count==4 };ready }
        }
        fun chip(label:String):TextView {
            var found:TextView?=null
            main {
                val home=field("home") as HistoryHome
                val strip=HistoryHome::class.java.getDeclaredField("chips").apply { isAccessible=true }.get(home) as LinearLayout
                found=(0 until strip.childCount).map { strip.getChildAt(it) }.filterIsInstance<TextView>().singleOrNull { it.text.toString()==label }
            }
            return found ?: error("No chip $label")
        }
        fun look(label:String):Pair<Int,Int> { val view=chip(label);var fill=0;var ink=0
            main { fill=((view.background as android.graphics.drawable.RippleDrawable).getDrawable(0) as android.graphics.drawable.GradientDrawable).color!!.defaultColor;ink=view.currentTextColor }
            return fill to ink }
        fun sheet():Dialog { var shown:Dialog?=null;main { shown=(field("dialogs") as Set<*>).filterIsInstance<Dialog>().singleOrNull { it.isShowing } };return shown ?: error("No sheet") }
        fun sheetText(text:String):Boolean { var found=false;main { found=views(sheet().window!!.decorView).filterIsInstance<TextView>().any { it.text.toString()==text } };return found }
        fun swatch(name:String) { main { views(sheet().window!!.decorView).single { it.contentDescription?.toString()==name && it !is TextView }.performClick() } }
        fun done() { main { views(sheet().window!!.decorView).filterIsInstance<Button>().single { it.text.toString()==context.getString(R.string.done) }.performClick() };test.waitForIdleSync() }
        val store=ChipColorStore(context)
        val all=context.getString(R.string.filter_all);val pinned=context.getString(R.string.filter_pinned)

        start("light")
        checkThat(look(all)==(context.getColor(R.color.accent) to context.getColor(R.color.on_accent)),"Chosen chip without a colour keeps the app's own look")
        checkThat(look("Travel")==(context.getColor(R.color.secondary_surface) to context.getColor(R.color.ink)),"Unchosen chip without a colour keeps the app's own look")
        var actions=emptyList<String>()
        main { val info=chip("Travel").createAccessibilityNodeInfo();actions=info.actionList.mapNotNull { it.label?.toString() };checkThat(info.actionList.none { it.id==AccessibilityNodeInfo.ACTION_LONG_CLICK },"The chip's hold is offered by name, not as a bare long press") }
        checkThat(context.getString(R.string.chip_color_action) in actions,"Screen readers offer Change colour on a folder chip")

        // A folder, through the screen reader's action.
        main { chip("Travel").performAccessibilityAction(R.id.chip_color_action,null) }
        test.waitForIdleSync()
        checkThat(sheetText(context.getString(R.string.chip_color_title,"Travel")),"Change colour opens the folder's colour sheet")
        capture("chip-colors-sheet")
        swatch(context.getString(R.string.color_teal));test.waitForIdleSync()
        val teal=ChipColor.tones("#2E9A93",false)
        checkThat(store.get(ChipColorStore.folder("travel"))=="#2E9A93","The folder's colour is kept by its name")
        await("The folder chip shows its colour behind the sheet") { look("Travel")==(teal.fill to teal.label) }
        done()

        // Pinned, through a hold.
        main { chip(pinned).performLongClick() };test.waitForIdleSync()
        checkThat(sheetText(context.getString(R.string.chip_color_title,pinned)),"Holding Pinned opens its colour sheet")
        swatch(context.getString(R.string.color_gold));done()
        checkThat(store.get(ChipColorStore.PINNED)=="#D6B23A","Pinned keeps its colour")

        // A folder chip among others is held without a move: no finger to follow, so its colour opens.
        main { chip("Shopping").performLongClick() };test.waitForIdleSync()
        checkThat(sheetText(context.getString(R.string.chip_color_title,"Shopping")),"Holding a folder chip that can be moved opens its colour sheet")
        main { sheet().dismiss() };test.waitForIdleSync()

        // All, with a custom colour; a slider moved with a key changes it and the label still reads.
        main { chip(all).performAccessibilityAction(R.id.chip_color_action,null) };test.waitForIdleSync()
        swatch(context.getString(R.string.color_custom));test.waitForIdleSync()
        checkThat(store.get(ChipColorStore.ALL)==ChipColor.custom(230.0,0.7),"Custom starts from a calm blue for a chip without a colour")
        main {
            val hue=views(sheet().window!!.decorView).filterIsInstance<SeekBar>().single { it.contentDescription==context.getString(R.string.color_hue) }
            hue.requestFocus();repeat(20) { hue.onKeyDown(KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent(KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_LEFT)) }
        }
        test.waitForIdleSync();capture("chip-colors-custom")
        val custom=store.get(ChipColorStore.ALL)
        checkThat(custom!=null && custom!=ChipColor.custom(230.0,0.7) && ChipColor.name(custom)==null,"Moving the hue makes another custom colour")
        val customTones=ChipColor.tones(custom!!,false)
        await("All shows the custom colour as the chosen chip") { look(all)==(customTones.chosenFill to customTones.chosenLabel) }
        checkThat(ChipColor.contrast(customTones.chosenFill,customTones.chosenLabel)>=4.5,"The custom chosen chip's label reads (AA)")
        done()

        // A coloured folder that is chosen is the strong chip of the row.
        main { chip("Travel").performClick() }
        await("The chosen coloured folder is drawn strong") { runCatching { look("Travel")==(teal.chosenFill to teal.chosenLabel) }.getOrDefault(false) }
        val allNow=ChipColor.tones(custom,false)
        await("All, no longer chosen, is drawn soft") { look(all)==(allNow.fill to allNow.label) }
        capture("chip-colors-light")

        // Colours survive the app being closed and opened again, here in the dark theme.
        main { activity.finish() };test.waitForIdleSync()
        start("dark")
        val darkTeal=ChipColor.tones("#2E9A93",true);val darkGold=ChipColor.tones("#D6B23A",true)
        checkThat(look("Travel")==(darkTeal.fill to darkTeal.label) && look(pinned)==(darkGold.fill to darkGold.label),"Colours survive a restart and follow the dark theme")
        checkThat(ChipColor.contrast(look("Travel").first,look("Travel").second)>=4.5,"A dark-theme coloured chip's label reads (AA)")
        capture("chip-colors-dark")

        // The colour and order files keep folders only by digest, never by name, and still find them again.
        fun plain(file:String)=context.getSharedPreferences(file,Context.MODE_PRIVATE).all.entries.joinToString("\n") { "${it.key}=${it.value}" }
        fun named(text:String)=listOf("chip_colors","folder_order").any { plain(it).contains(text,ignoreCase=true) }
        FolderOrder(context).save(listOf("Shopping","Travel"))
        checkThat(!named("travel") && !named("shopping"),"The colour and order files keep no folder name")
        checkThat(FolderOrder(context).arrange(listOf("Travel","Shopping"))==listOf("Shopping","Travel"),"The saved order is found again")

        // Default puts the app's own look back.
        main { chip("Travel").performAccessibilityAction(R.id.chip_color_action,null) };test.waitForIdleSync()
        swatch(context.getString(R.string.color_default));done()
        checkThat(store.get(ChipColorStore.folder("Travel"))==null,"Default forgets the folder's colour")
        await("Default restores today's look") { look("Travel")==(context.getColor(R.color.secondary_surface) to context.getColor(R.color.ink)) }
        // A colour and an order an earlier version saved under the names are kept, and the names leave the files.
        check(context.getSharedPreferences("chip_colors",Context.MODE_PRIVATE).edit().clear().putString("folder:old sample","#2E9A93").commit())
        check(context.getSharedPreferences("folder_order",Context.MODE_PRIVATE).edit().clear().putString("names","Old sample\nTravel").commit())
        checkThat(ChipColorStore(context).get(ChipColorStore.folder("Old sample"))=="#2E9A93","A colour saved under a folder's name by an earlier version is kept")
        checkThat(FolderOrder(context).arrange(listOf("Travel","Old sample"))==listOf("Old sample","Travel"),"An order saved under the names by an earlier version is kept")
        checkThat(!named("old sample") && !named("travel"),"The earlier names are gone from the files")
        check(context.getSharedPreferences("chip_colors",Context.MODE_PRIVATE).edit().clear().commit())
        check(context.getSharedPreferences("folder_order",Context.MODE_PRIVATE).edit().clear().commit())
        AppSettings(context).appearance="light"
    }
    private fun quickErrors() {
        check(Build.FINGERPRINT.contains("generic") || Build.MODEL.contains("sdk")) { "Storage error fixtures require a disposable emulator" }
        val theme=arguments.getString("theme","light")!!
        check(theme in listOf("light","dark")) { "Error capture theme must be light or dark" }
        seed(theme=theme)
        val valid=SnapshotCodec.encode(PrivateHistory.readOffline(context))
        fun replace(payload:ByteArray) {
            writeFixturePayload(test,payload)
            PrivateHistory.invalidate()
        }
        fun texts(quick:QuickCopyDialog):List<String> {
            var result=emptyList<String>()
            main { result=views(quick.window!!.decorView).filterIsInstance<TextView>().map { it.text.toString() } }
            return result
        }
        fun openError():QuickCopyDialog {
            replace(byteArrayOf(1,2,3))
            lateinit var quick:QuickCopyDialog
            main {
                quick=QuickCopyDialog(activity) {
                    context.startActivity(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
                }
                quick.show()
            }
            await("Real quick panel shows synthetic storage-read error") { texts(quick).contains(context.getString(R.string.quick_failed)) }
            main {
                val rows=QuickCopyDialog::class.java.getDeclaredField("rows").apply { isAccessible=true }.get(quick) as LinearLayout
                checkThat(rows.minimumHeight==0 && rows.childCount==2,"Error panel releases absent entries and exposes two recovery actions")
                checkThat((0 until rows.childCount).all { (rows.getChildAt(it).layoutParams as LinearLayout.LayoutParams).topMargin>=(activity.resources.displayMetrics.density*8).toInt() },"Quick error recovery actions retain their visible gaps")
            }
            await("Quick error exposes both accessible recovery actions") {
                node(context.getString(R.string.quick_retry))?.isEnabled==true && node(context.getString(R.string.open_app))?.isEnabled==true
            }
            return quick
        }
        var quick:QuickCopyDialog?=null
        try {
            main { AppSettings(context).allowScreenshots=true }
            quick=openError();capture("quick-error-recovery",quick.window!!)
            replace(valid)
            checkThat(node(context.getString(R.string.quick_retry))?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true,"Actual Try again accessibility control accepts activation")
            val recovered=quick
            await("Try again reloads all three exact valid entries") {
                val values=texts(recovered)
                listOf("Synthetic newest text","Synthetic second\nwith exact whitespace  ","Synthetic third text").all { values.contains(it) }
            }
            capture("quick-error-recovered",quick.window!!)
            main { recovered.dismiss() };test.waitForIdleSync()
            quick=openError()
            checkThat(node(context.getString(R.string.open_app))?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true,"Actual error Open app accessibility control accepts activation")
            val opened=quick
            await("Error Open app closes floating panel and restores Main focus") {
                var ready=false;main { ready=!opened.isShowing && activity.hasWindowFocus() && !activity.isFinishing };ready
            }
            // Direct file injection has no daemon event. A fresh launch reads this
            // separate Home error fixture through the normal startup path.
            activity=test.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            await("Main exposes failed-history Try again and Diagnostics controls") {
                node(context.getString(R.string.try_again))!=null && node(context.getString(R.string.diagnostics))!=null
            }
            capture("home-history-error")
            checkThat(node(context.getString(R.string.diagnostics))?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true,"Actual failed-history Diagnostics control accepts activation")
            await("Failed-history Diagnostics opens its real page") {
                var ready=false;main { ready=field("pageKind")=="diagnostics" };ready
            }
            await("Failed-history Diagnostics exposes Advanced details") { node(context.getString(R.string.advanced_details))?.isEnabled==true }
            checkThat(node(context.getString(R.string.advanced_details))?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true,"Failed-read Diagnostics Advanced details accepts activation")
            main {
                val policy=views(field("page") as View).filterIsInstance<LinearLayout>().single { row ->
                    row.childCount==2 && (row.getChildAt(0) as? TextView)?.text.toString()==context.getString(R.string.duplicate_handling)
                }
                checkThat(policy.isShown && (policy.getChildAt(1) as TextView).text.toString()==context.getString(R.string.not_confirmed),"Failed-read Diagnostics identifies the unavailable duplicate policy")
            }
            capture("home-history-error-diagnostics")
            test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
            await("Actual Back restores failed-history recovery controls") { node(context.getString(R.string.try_again))!=null }
            replace(valid)
            checkThat(node(context.getString(R.string.try_again))?.performAction(AccessibilityNodeInfo.ACTION_CLICK)==true,"Actual failed-history Try again control accepts activation")
            await("Failed-history Try again reloads the three saved entries") {
                var ready=false;main { ready=(field("home") as HistoryHome).adapter.count==3 };ready
            }
        } finally {
            replace(valid)
            main { quick?.dismiss();AppSettings(context).apply { allowScreenshots=false;appearance="light" };ScreenPrivacy.apply(activity,AppSettings(context)) }
        }
        checkThat(SnapshotCodec.encode(PrivateHistory.readOffline(context)).contentEquals(valid),"Valid synthetic history is restored after error controls")
    }
    /** Pick each size in Settings, then measure both Quick copy windows with the same history. */
    private fun quickSize() {
        stopRecorderForFixture(test)
        val n=arguments.getString("entries")?.toIntOrNull()?.coerceIn(1,40) ?: 3
        val entries=List(n) { Entry((n-it).toLong(),(n-it).toLong(),"Synthetic entry ${it+1}") }
        writeFixturePayload(test,SnapshotCodec.encode(Snapshot(1,100,n+1L,false,entries)))
        PrivateHistory.invalidate()
        val settings=AppSettings(context)
        val oldSize=settings.quickSize;val oldSearch=settings.quickSearch;val oldFilters=settings.quickFilters
        val oldWelcome=settings.welcome;val oldSuggestion=settings.backgroundSuggestion;val oldTile=settings.tileEnabled
        settings.apply { welcome="never";backgroundSuggestion=false;tileEnabled=true;quickSearch=true;quickFilters=true }
        activity=test.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        main { call("optionPage","quick-options") }
        val screen=context.resources.displayMetrics.heightPixels
        fun height(window:Window,route:String,size:String):Int {
            fun shows(label:String):Boolean {
                var found=false
                main { found=views(window.decorView).filterIsInstance<TextView>().any { it.isShown && it.text.toString()==label } }
                return found
            }
            fun measure():Int {
                var h=0
                test.waitForIdleSync()
                main { h=views(window.decorView).single { it.accessibilityPaneTitle==context.getString(R.string.quick_copy) }.height }
                return h
            }
            await("$route shows results with $n saved entries ($size)") { shows("Synthetic entry 1") }
            val h=measure()
            checkThat(h>0 && h<=screen,"$route $size panel $h px on $screen px")
            capture("quick-$route-$size-$n",window)
            if(size=="tall" && arguments.getString("keyboard")=="true") {
                val ime=WindowInsets.Type.ime()
                fun keyboardVisible():Boolean {
                    var visible=false
                    main { visible=window.decorView.rootWindowInsets.isVisible(ime) }
                    return visible
                }
                // A new window can lay out its list before it owns the keyboard.
                await("$route has window focus before opening the keyboard") {
                    var focused=false
                    main { focused=window.decorView.hasWindowFocus() }
                    focused
                }
                main {
                    views(window.decorView).filterIsInstance<EditText>().single().requestFocus()
                    window.insetsController?.show(ime)
                }
                await("$route Tall fits above the keyboard") {
                    keyboardVisible() && measure() in 1 until h
                }
                await("$route shows a whole result above the keyboard") {
                    var visible=false
                    main {
                        val row=views(window.decorView).filterIsInstance<TextView>().firstOrNull { it.text.toString()=="Synthetic entry 1" }
                        val bounds=android.graphics.Rect()
                        visible=row!=null && row.getLocalVisibleRect(bounds) && bounds.height()==row.height
                    }
                    visible
                }
                capture("quick-$route-ime-$n",window)
                main { window.insetsController?.hide(ime) }
                await("$route Tall returns to $h px after closing the keyboard") {
                    !keyboardVisible() && measure()==h
                }
            }
            main { views(window.decorView).filterIsInstance<EditText>().single().setText("absent") }
            await("$route shows the empty search state") { shows(context.getString(R.string.picker_no_matches)) }
            checkThat(measure()==h,"$route $size keeps its height when there are no matches")
            return h
        }
        val tile=mutableListOf<Int>();val shortcut=mutableListOf<Int>()
        try {
            for((index,size) in AppSettings.quickSizes.withIndex()) {
                main {
                    views(field("page") as View).single { it.tag=="QUICK_SIZE" }.performClick()
                    val dialog=(field("dialogs") as Set<*>).filterIsInstance<Dialog>().single { it.isShowing }
                    views(dialog.window!!.decorView).filterIsInstance<RadioButton>()[index].performClick()
                    if(dialog.isShowing)dialog.dismiss()
                }
                checkThat(AppSettings(context).quickSize==size,"Settings saves $size")
                test.waitForIdleSync()
                lateinit var panel:QuickCopyDialog
                main { panel=QuickCopyDialog(activity) {}.also { it.show() } }
                try { tile+=height(panel.window!!,"tile",size) } finally { main { panel.dismiss() } }
                val picker=test.startActivitySync(Intent(context,PickerActivity::class.java).setAction(PickerActivity.ACTION_QUICK_COPY)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as PickerActivity
                try { shortcut+=height(picker.window,"shortcut",size) } finally { main { picker.finish() } }
                test.waitForIdleSync()
            }
            for(heights in listOf(tile,shortcut))checkThat(heights.zipWithNext().all { (a,b) -> b>a },
                "Compact, Standard and Tall get progressively taller ($heights)")
            // At 500 dp high, Compact can have less room than the chips, status, hint and a large picture together.
            // Exercise the scroll itself. A row can exist in the adapter while its viewport is zero pixels high.
            val oldImages=settings.quickImages
            val before=ImageStore.list(context)
            val oldLimit=ImageStore.limit(context)
            var added=emptyList<String>()
            try {
                settings.quickSize="compact";settings.quickImages="large"
                if(before.isEmpty()) {
                    if(oldLimit==0)ImageStore.setLimit(context,10)
                    val png=java.io.ByteArrayOutputStream()
                    val bitmap=Bitmap.createBitmap(24,24,Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(Color.BLUE);bitmap.compress(Bitmap.CompressFormat.PNG,100,png);bitmap.recycle()
                    checkThat(ImageStore.add(context,png.toByteArray().inputStream()),"A picture is available in Compact")
                    added=ImageStore.list(context).map { it.name }
                }
                fun crowded(rows:Int) {
                    val items=List(rows) { Entry((rows-it).toLong(),(rows-it).toLong(),"Clip ${it+1}",folder="Travel") }
                    writeFixturePayload(test,SnapshotCodec.encode(Snapshot(1,100,rows+1L,true,items)))
                    val picker=test.startActivitySync(Intent(context,PickerActivity::class.java).setAction(PickerActivity.ACTION_QUICK_COPY)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as PickerActivity
                    try {
                        val root=picker.window.decorView
                        fun ready(message:String,condition:(ListView)->Boolean)=await(message) {
                            var ok=false
                            main { ok=views(root).filterIsInstance<ListView>().singleOrNull()?.let(condition)==true }
                            ok
                        }
                        fun picture()=views(root).filterIsInstance<ImageStrip>().any { !it.isEmpty && it.isShown && it.getLocalVisibleRect(android.graphics.Rect()) }
                        val picturesOnly=listOf(R.string.quick_only_images,R.string.quick_only_images_paste).map(context::getString)
                        ready("Compact shows the image with $rows texts") { list ->
                            list.count-list.headerViewsCount==rows && picture() && (rows>0 ||
                                views(list).filterIsInstance<TextView>().any { it.isShown && it.text.toString() in picturesOnly })
                        }
                        if(rows==0)return
                        ready("Compact scrolls to the entire last text") { list ->
                            val row=views(list).filterIsInstance<TextView>().firstOrNull { it.text.toString()=="Clip $rows" }
                            val bounds=android.graphics.Rect()
                            if(row!=null && row.getLocalVisibleRect(bounds) && bounds.height()==row.height)true
                            else { list.scrollListBy(maxOf(1,list.height/2));false }
                        }
                        ready("Scrolling back reaches the pictures") { list ->
                            if(!list.canScrollVertically(-1))picture() else { list.scrollListBy(-maxOf(1,list.height/2));false }
                        }
                        // A hardware keyboard puts ListView in selection mode. A non-selectable
                        // header still belongs above the first match when search is cleared.
                        if(arguments.getString("keyboard")=="true")test.sendKeyDownUpSync(KeyEvent.KEYCODE_TAB)
                        main { views(root).filterIsInstance<EditText>().single().setText("absent") }
                        ready("No matches leaves no selectable entries") { list ->
                            list.count==list.headerViewsCount && !picture() && views(root).filterIsInstance<TextView>().any {
                                it.isShown && it.text.toString()==context.getString(R.string.picker_no_matches)
                            }
                        }
                        main { views(root).filterIsInstance<EditText>().single().setText("") }
                        ready("Clearing search restores the picture and all results") { list ->
                            list.count-list.headerViewsCount==rows && picture()
                        }
                    } finally { main { picker.finish() };test.waitForIdleSync() }
                }
                if(!Ui.short(context))crowded(12)
                crowded(0)
            } finally {
                settings.quickImages=oldImages
                if(added.isNotEmpty()) { ImageStore.trash(context,added);ImageStore.emptyTrash(context) }
                if(oldLimit==0 && before.isEmpty())ImageStore.setLimit(context,oldLimit)
                writeFixturePayload(test,SnapshotCodec.encode(Snapshot(1,100,n+1L,false,entries)))
            }
        } finally {
            settings.apply { quickSize=oldSize;quickSearch=oldSearch;quickFilters=oldFilters
                welcome=oldWelcome;backgroundSuggestion=oldSuggestion;tileEnabled=oldTile }
        }
    }
    /** Both Quick copy windows list a pinned entry before newer ones under the same title; the text-selection list stays newest first, without images or that title. */
    private fun quickOrder() {
        stopRecorderForFixture(test)
        val entries=listOf(Entry(3,3,"Synthetic newer plain"),Entry(2,2,"Synthetic older pinned",pinned=true),Entry(1,1,"Synthetic oldest plain"))
        writeFixturePayload(test,SnapshotCodec.encode(Snapshot(1,100,4,false,entries)))
        PrivateHistory.invalidate()
        AppSettings(context).apply { welcome="never";backgroundSuggestion=false;allowScreenshots=false;hideRecents=true;appearance="light";tileMode="quick";tileEnabled=true;appLock=false;tellNightMode() }
        val settings=AppSettings(context)
        val kept=listOf(settings.quickImages,settings.quickSearch,settings.quickFilters)
        settings.quickImages="medium";settings.quickSearch=true;settings.quickFilters=true
        // One saved image, so that the window with images and the one without can be told apart.
        val before=ImageStore.list(context).map { it.name }.toSet()
        val png=java.io.ByteArrayOutputStream().also { out -> Bitmap.createBitmap(24,24,Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(46,154,147)) }.compress(Bitmap.CompressFormat.PNG,100,out) }.toByteArray()
        // A widget can ask another thread to read the store before the refresh call returns.
        val changed=CountDownLatch(1)
        var underLock=false
        val listener:()->Unit={ underLock=Thread.holdsLock(ImageStore);changed.countDown() }
        ImageStore.addListener(listener)
        try {
            checkThat(ImageStore.add(context,java.io.ByteArrayInputStream(png)),"A synthetic image is saved for the windows to show")
            checkThat(changed.await(3,TimeUnit.SECONDS),"Image listeners hear about the save")
        } finally { ImageStore.removeListener(listener) }
        val added=ImageStore.list(context).map { it.name }.filterNot { it in before }
        // The link another app gets for the image names neither when it was saved nor its digest, and opens exactly that image.
        val link=ImageStrip.clip(context,ImageStore.list(context).first { it.name in added }).getItemAt(0).uri
        val parts=added.single().split('-',limit=3)
        checkThat(link.lastPathSegment!!.matches(Regex("[0-9a-f]{32}")) && !link.toString().contains(parts[0]) && !link.toString().contains(parts[1]),"A copied image's link shows neither its saved time nor its digest")
        checkThat(context.contentResolver.openInputStream(link)?.use { it.readBytes() }?.contentEquals(png)==true,"The image's link opens that image")
        val quickTitle=context.getString(R.string.quick_copy)
        fun headed(window:Window):Boolean { var found=false;main { found=views(window.decorView).filterIsInstance<TextView>().any { it.text.toString()==quickTitle && it.isAccessibilityHeading } };return found }
        fun strips(window:Window):Int { var found=0;main { found=views(window.decorView).count { it is ImageStrip } };return found }
        @Suppress("UNCHECKED_CAST") fun pickerRows(picker:PickerActivity):List<Long> { var ids=emptyList<Long>()
            main { ids=(PickerActivity::class.java.getDeclaredField("shown").apply { isAccessible=true }.get(picker) as List<DaemonClient.Row>).map { it.id } };return ids }
        @Suppress("UNCHECKED_CAST") fun panelRows(panel:QuickCopyDialog):List<Long> { var ids=emptyList<Long>()
            main { ids=(QuickCopyDialog::class.java.getDeclaredField("shown").apply { isAccessible=true }.get(panel) as List<DaemonClient.Row>).map { it.id } };return ids }
        var picker:PickerActivity?=null;var panel:QuickCopyDialog?=null
        try {
            // The window the notification's Quick copy button and the app icon's menu open.
            picker=test.startActivitySync(Intent(context,PickerActivity::class.java).setAction(PickerActivity.ACTION_QUICK_COPY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as PickerActivity
            val quick=picker
            await("Quick copy from the notification lists the older pinned entry first") { pickerRows(quick)==listOf(2L,3L,1L) }
            checkThat(headed(quick.window),"Quick copy from the notification shows the Quick copy heading")
            var named=false;main { named=quick.title.toString()==quickTitle && views(quick.window.decorView).any { it.accessibilityPaneTitle==quickTitle } && views(quick.window.decorView).any { it.contentDescription==context.getString(R.string.quick_close) } }
            checkThat(named,"Its window is called Quick copy and has the close mark")
            var hinted=false;main { hinted=views(quick.window.decorView).filterIsInstance<TextView>().any { it.isShown && it.text.toString() in listOf(R.string.quick_hint_images,R.string.quick_hint_images_paste).map(context::getString) } }
            checkThat(hinted,"It says what a tap does, as the tile's panel does")
            checkThat(strips(quick.window)==1,"It shows the saved images")
            main { quick.finish() };test.waitForIdleSync();picker=null

            // The tile's own panel.
            activity=test.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            main { panel=QuickCopyDialog(activity) { }.also { it.show() } }
            val shown=panel!!
            await("The tile's panel lists the older pinned entry first") { panelRows(shown)==listOf(2L,3L,1L) }
            checkThat(headed(shown.window!!),"The tile's panel shows the same heading")
            main { shown.dismiss() };test.waitForIdleSync();panel=null
            main { activity.finish() };test.waitForIdleSync()

            // The list in the text selection menu.
            picker=test.startActivitySync(Intent(Intent.ACTION_PROCESS_TEXT).setClass(context,PickerActivity::class.java).setType("text/plain")
                .putExtra(Intent.EXTRA_PROCESS_TEXT,"Synthetic selection").putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY,true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as PickerActivity
            val selection=picker
            await("The text-selection list stays newest first") { pickerRows(selection)==listOf(3L,2L,1L) }
            checkThat(!headed(selection.window),"The text-selection list has no Quick copy heading")
            var plain=false;main { plain=selection.title.toString()==context.getString(R.string.app_name) }
            checkThat(plain,"The text-selection window keeps the app's name")
            checkThat(strips(selection.window)==0,"The text-selection list shows no images")
        } finally {
            main { picker?.finish();panel?.dismiss() };test.waitForIdleSync()
            if(added.isNotEmpty()) { ImageStore.trash(context,added);ImageStore.emptyTrash(context) }
            settings.quickImages=kept[0] as String;settings.quickSearch=kept[1] as Boolean;settings.quickFilters=kept[2] as Boolean
        }
        checkThat(ImageStore.list(context).none { it.name in added },"The synthetic image is removed again")
        checkThat(runCatching { context.contentResolver.openInputStream(link)?.close() }.exceptionOrNull() is java.io.FileNotFoundException,"A deleted image's link opens nothing")
        checkThat(!underLock,"A picture save notifies the widget outside the image store lock")
        pinnedOrderPages()
    }
    /** Order pinned items lists every pin: 199, 200 and 201 of them. The rows after the first 200 come as the list is scrolled to its end. */
    private fun pinnedOrderPages() {
        for(count in listOf(199,200,201)) {
            stopRecorderForFixture(test)
            val entries=listOf(Entry(1000,1000,"Synthetic plain"))+(count downTo 1).map { Entry(it.toLong(),it.toLong(),"Synthetic pin $it",pinned=true) }
            writeFixturePayload(test,SnapshotCodec.encode(Snapshot(1,1000,1001,false,entries)))
            PrivateHistory.invalidate()
            activity=test.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
            await("History with $count pins loaded") { var ready=false;main { ready=(field("home") as HistoryHome).adapter.count>0 };ready }
            main { call("orderPinned") }
            fun sheet()=(field("dialogs") as Set<*>).filterIsInstance<Dialog>().first { it.isShowing && views(it.window!!.decorView).any { view -> view.tag=="pinned-order" } }
            fun rows()=views(sheet().window!!.decorView).first { it.tag=="pinned-order" } as LinearLayout
            fun shown():Int { var n=0;main { n=runCatching { rows().childCount }.getOrDefault(0) };return n }
            await("The first rows of $count pins are listed") { shown()==minOf(count,200) }
            main { generateSequence(rows().parent) { it.parent }.filterIsInstance<ScrollView>().first().let { it.scrollTo(0,it.getChildAt(0).height) } }
            await("Every one of $count pins is listed") { shown()==count }
            main {
                fun arrows(index:Int)=(rows().getChildAt(index) as LinearLayout).let { it.getChildAt(1).isEnabled to it.getChildAt(2).isEnabled }
                checkThat(arrows(count-1)==(true to false) && arrows(count-2)==(true to true) && arrows(0)==(false to true),"With $count pins the last one moves up only and the one before it both ways")
                sheet().dismiss();activity.finish()
            }
            test.waitForIdleSync()
        }
    }
    private fun accessibility() {
        seed()
        val clipboard=context.getSystemService(ClipboardManager::class.java)
        val marker="Synthetic accessibility action clipboard sentinel"
        main { clipboard.setPrimaryClip(ClipData.newPlainText("Validation",marker)) }
        fun descendants(node:AccessibilityNodeInfo):List<AccessibilityNodeInfo> =
            listOf(node)+(0 until node.childCount).flatMap { index -> node.getChild(index)?.let { descendants(it) }?:emptyList() }
        var actionNode:AccessibilityNodeInfo?=null
        await("Actual history accessibility node exposes the full-text action") {
            actionNode=test.uiAutomation.rootInActiveWindow?.let { root -> descendants(root).firstOrNull { node ->
                node.actionList.any { it.id==R.id.action_view_text } &&
                    node.contentDescription?.toString()?.startsWith(context.getString(R.string.port_copy_entry,"Synthetic newest text",""))==true
            } }
            actionNode!=null
        }
        val node=checkNotNull(actionNode)
        checkThat(node.actionList.single { it.id==R.id.action_view_text }.label.toString()==context.getString(R.string.view_full),"History custom action has the exact visible full-text label")
        checkThat(node.performAction(R.id.action_view_text),"Actual accessibility node accepts the full-text action")
        await("History custom accessibility action opens the exact saved text") {
            var ready=false
            main { ready=field("pageKind")=="preview" && views(activity.window.decorView).filterIsInstance<TextView>().any { it.text.toString()=="Synthetic newest text" } }
            ready
        }
        main {
            checkThat(clipboard.primaryClip?.getItemAt(0)?.text?.toString()==marker,"Viewing through the accessibility action leaves clipboard unchanged")
            call("closePage")
        }
        // Rows already on screen when selecting starts are read by the screen reader as they are then, not as they were before.
        val home=field("home") as HistoryHome
        val copying=context.getString(R.string.port_copy_entry,"","").substringBefore(" · ")
        val names=listOf("Synthetic newest text","Synthetic second\nwith exact whitespace","Synthetic third text")
        // Class, checkable, checked, state and whether the row still offers its full-text action, for each row by its text.
        fun rowStates():Map<String,String> = test.uiAutomation.rootInActiveWindow?.let { root -> descendants(root) }.orEmpty()
            .filter { node -> node.contentDescription?.toString()?.substringBefore(" · ")?.removePrefix(copying)?.trim() in names }
            .associate { node -> node.contentDescription.toString().substringBefore(" · ").removePrefix(copying).trim() to
                "${node.className}|${node.isCheckable}|${node.isChecked}|${node.stateDescription}|${node.actionList.any { it.id==R.id.action_view_text }}" }
        fun expect(message:String,wanted:Map<String,String>) {
            var seen=emptyMap<String,String>()
            val end=SystemClock.elapsedRealtime()+5000
            while(SystemClock.elapsedRealtime()<end) { seen=rowStates();if(seen==wanted)break;SystemClock.sleep(100) }
            checkThat(seen==wanted,"$message (seen $seen)")
        }
        val plain="android.widget.Button|false|false|null|true"
        val checked="android.widget.CheckBox|true|true|${context.getString(R.string.selected)}|true"
        val unchecked="android.widget.CheckBox|true|false|${context.getString(R.string.not_selected)}|true"
        expect("Rows on screen read as plain items before selecting",names.associateWith { plain })
        main { call("startSelection",home.adapter.getItem(0)) }
        expect("Every row on screen reads as a check box with its state as soon as selecting starts",mapOf(names[0] to checked,names[1] to unchecked,names[2] to unchecked))
        main { home.adapter.toggle(2L) }
        expect("A row selected later reads as checked",mapOf(names[0] to checked,names[1] to checked,names[2] to unchecked))
        main { home.adapter.toggle(3L) }
        expect("A row unselected again reads as not checked",mapOf(names[0] to unchecked,names[1] to checked,names[2] to unchecked))
        main { home.adapter.clearSelection() }
        expect("Rows read as plain items again when selecting ends",names.associateWith { plain })
        main { call("appearance") }
        main {
            val dialog=(field("dialogs") as Set<*>).filterIsInstance<Dialog>().single { it.isShowing }
            val nodes=views(dialog.window!!.decorView)
            checkThat(nodes.any { it.accessibilityPaneTitle==context.getString(R.string.appearance) },"Appearance sheet exposes its pane title")
            checkThat(nodes.filterIsInstance<TextView>().any { it.text.toString()==context.getString(R.string.appearance) && it.isAccessibilityHeading },"Appearance title is an accessibility heading")
            dialog.dismiss();call("help")
            val headings=views(activity.window.decorView).filterIsInstance<TextView>().filter { it.isAccessibilityHeading }.map { it.text.toString() }
            listOf(R.string.help_setup,R.string.help_gboard,R.string.help_restart,R.string.help_local,R.string.help_sensitive,R.string.help_limits,R.string.help_screen)
                .forEach { checkThat(headings.contains(context.getString(it)),"Help heading: ${context.getString(it)}") }
            call("diagnostics")
            var control=views(activity.window.decorView).first { it.contentDescription==context.getString(R.string.advanced_details) }
            checkThat(control.stateDescription==context.getString(R.string.details_collapsed),"Advanced details exposes collapsed state")
            control.performClick()
            checkThat(control.stateDescription==context.getString(R.string.details_expanded),"Advanced details exposes expanded state after activation")
            control.performClick()
            checkThat(control.stateDescription==context.getString(R.string.details_collapsed),"Advanced details can collapse again")
            call("closePage")
            AppSettings(context).returnAfterCopy=false
            call("copyEntry",3L)
        }
        await("Copy feedback appears") { var found=false;main { found=views(activity.window.decorView).filterIsInstance<TextView>().any { it.text.toString()==context.getString(R.string.copied) } };found }
        val timeout=context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
            .getRecommendedTimeoutMillis(2200,android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT)
        if(timeout>=5000) {
            SystemClock.sleep(2700)
            main { checkThat(views(activity.window.decorView).filterIsInstance<TextView>().any { it.text.toString()==context.getString(R.string.copied) },"Feedback respects extended accessibility timeout") }
        }
        main { call("notifyUser",R.string.history_read_failed) }
        SystemClock.sleep(2700)
        main {
            val present=views(activity.window.decorView).filterIsInstance<TextView>().any { it.text.toString()==context.getString(R.string.history_read_failed) }
            if(timeout>=3500)checkThat(present,"Error feedback respects extended accessibility timeout")
            else if(timeout<=2200)checkThat(!present,"Default error feedback expires after its timeout")
            activity.finish()
        }
        await("Leaving the Activity removes transient feedback") { var removed=false;main { removed=field("snackbar")==null };removed }
    }
    /**
     * Row gestures that are still ending when the next touch comes: the touch acts on the row drawn under the finger, a
     * touch on a row being deleted is let go, and a carry that is taken away moves nothing.
     */
    private fun gestures() {
        stopRecorderForFixture(test)
        val texts=(1..6).map { "Synthetic gesture row $it" }
        writeFixturePayload(test,SnapshotCodec.encode(Snapshot(1,100,7,false,texts.mapIndexed { index,text -> Entry(6L-index,6L-index,text) })))
        PrivateHistory.invalidate()
        AppSettings(context).apply { welcome="never";backgroundSuggestion=false;allowScreenshots=false;hideRecents=true;appearance="light";motion=true;appLock=false;tellNightMode() }
        checkThat(android.animation.ValueAnimator.areAnimatorsEnabled(),"Animations are on, so gestures have an ending to cut short")
        activity=test.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        val home=field("home") as HistoryHome;val list=home.list;val adapter=home.adapter
        await("Six synthetic rows loaded") { var ready=false;main { ready=adapter.count==6 && list.childCount>=6 };ready }
        SystemClock.sleep(500)
        // The recorder is not running here: the gestures are allowed, and what they would send is noted instead.
        val copies=java.util.concurrent.CopyOnWriteArrayList<Long>();val moves=java.util.concurrent.CopyOnWriteArrayList<Long>();val deletes=java.util.concurrent.CopyOnWriteArrayList<Long>()
        var original=emptyList<DaemonClient.Row>()
        main {
            original=adapter.shown()
            adapter.canMove={ row -> adapter.selected.all { it==row.id } };adapter.canDelete={ !adapter.selecting };adapter.moved={ id,_ -> moves.add(id) }
            adapter.deleted={ row -> deletes.add(row.id);adapter.replace(adapter.shown().filterNot { it.id==row.id }) }
            HistoryAdapter::class.java.getDeclaredField("copy").apply { isAccessible=true }.set(adapter,{ id:Long -> copies.add(id);Unit })
        }
        val ending=GestureList::class.java.getDeclaredField("finishing").apply { isAccessible=true }
        fun finishing():Boolean { var value=false;main { value=ending.getBoolean(list) };return value }
        fun order():List<String> { var value=emptyList<String>();main { value=adapter.shown().map { "${it.id}:${it.preview}" } };return value }
        fun reset() {
            await("The last gesture has ended") { !finishing() }
            main { adapter.replace(original) };test.waitForIdleSync();SystemClock.sleep(300)
            copies.clear();moves.clear();deletes.clear()
        }
        fun rowView(slot:Int):View=list.getChildAt(slot+list.headerViewsCount-list.firstVisiblePosition)
        // Where slot [slot] is in the window, at [across] of its width.
        fun at(slot:Int,across:Float=.4f,down:Float=.5f):Pair<Float,Float> { var point=0f to 0f
            main { val view=rowView(slot);val place=IntArray(2);view.getLocationInWindow(place);point=(place[0]+view.width*across) to (place[1]+view.height*down) };return point }
        fun touch(time:Long,action:Int,x:Float,y:Float) {
            val event=MotionEvent.obtain(time,SystemClock.uptimeMillis(),action,x,y,0);event.source=InputDevice.SOURCE_TOUCHSCREEN
            activity.dispatchTouchEvent(event);event.recycle()
        }
        // Holds the first row and carries it over the next two; the last touch is left to [end].
        fun carry(end:(Long,Float,Float)->Unit) {
            val (x,from)=at(0);val to=at(2,down=.8f).second
            val time=SystemClock.uptimeMillis()
            main { touch(time,MotionEvent.ACTION_DOWN,x,from) }
            SystemClock.sleep(ViewConfiguration.getLongPressTimeout()+300L)
            main { touch(time,MotionEvent.ACTION_MOVE,x,from+ViewConfiguration.get(context).scaledTouchSlop*2f) }
            for(step in 1..10) { SystemClock.sleep(20);main { touch(time,MotionEvent.ACTION_MOVE,x,from+(to-from)*step/10) } }
            SystemClock.sleep(150)
            var carried="";main { carried=adapter.shown().take(3).joinToString("|") { it.preview } }
            checkThat(carried==listOf(texts[1],texts[2],texts[0]).joinToString("|"),"The held row is carried over the next two")
            end(time,x,to)
        }
        fun tap(x:Float,y:Float) { val time=SystemClock.uptimeMillis()
            main { touch(time,MotionEvent.ACTION_DOWN,x,y) };SystemClock.sleep(40);main { touch(time,MotionEvent.ACTION_UP,x,y) } }
        try {
            // Look while the finger is still down, including the state exposed to accessibility.
            run {
                val (x,y)=at(1);val time=SystemClock.uptimeMillis()
                main { touch(time,MotionEvent.ACTION_DOWN,x,y) }
                SystemClock.sleep(ViewConfiguration.getLongPressTimeout()+200L)
                var checked=false
                main {
                    checked=adapter.selected.toList()==listOf(original[1].id) && rowView(1).createAccessibilityNodeInfo().isChecked
                    touch(time,MotionEvent.ACTION_UP,x,y)
                }
                test.waitForIdleSync()
                checkThat(checked,"A stationary hold selects the row before the finger lifts")
                main {
                    checkThat(adapter.selected.toList()==listOf(original[1].id) && copies.isEmpty() && moves.isEmpty(),"Release keeps the selection without copying or moving")
                    adapter.clearSelection()
                }
                reset()
            }
            // The selection actions take room from the bottom of the list.
            run {
                val many=List(24) { original.first().copy(id=100L-it,sensitive=it==23) }
                main { adapter.replace(many);list.setSelection(many.lastIndex+list.headerViewsCount) }
                test.waitForIdleSync()
                val (x,y)=at(many.lastIndex);val time=SystemClock.uptimeMillis()
                main { touch(time,MotionEvent.ACTION_DOWN,x,y) }
                SystemClock.sleep(ViewConfiguration.getLongPressTimeout()+200L)
                main { touch(time,MotionEvent.ACTION_UP,x,y) }
                test.waitForIdleSync()
                main {
                    val last=list.getChildAt(many.lastIndex+list.headerViewsCount-list.firstVisiblePosition)
                    checkThat(adapter.selected.singleOrNull()==many.last().id && last!=null && last.bottom<=list.height,
                        "The selected last row stays above the actions (selected ${adapter.selected}, bottom ${last?.bottom}, height ${list.height}, last visible ${list.lastVisiblePosition})")
                    adapter.clearSelection();list.setSelection(many.lastIndex+list.headerViewsCount)
                }
                test.waitForIdleSync()
                val (left,from)=at(many.lastIndex);val to=at(many.lastIndex-3).second
                val start=SystemClock.uptimeMillis()
                main { touch(start,MotionEvent.ACTION_DOWN,left,from) }
                SystemClock.sleep(ViewConfiguration.getLongPressTimeout()+200L)
                for(step in 1..12) { main { touch(start,MotionEvent.ACTION_MOVE,left,from+(to-from)*step/12) };SystemClock.sleep(20) }
                main { touch(start,MotionEvent.ACTION_UP,left,to) }
                await("The last row can still be dragged up from under the actions") { moves.singleOrNull()==many.last().id }
                main { home.scrollTo() }
                reset()
            }
            // (a) A tap while the carried row settles: the row drawn under the finger opens. The rows get new ids then, so a touch
            // that followed an id would land on the next row.
            val (tapX,tapY)=at(0)
            carry { time,x,y ->
                var settling=false
                main { touch(time,MotionEvent.ACTION_UP,x,y);settling=ending.getBoolean(list);touch(SystemClock.uptimeMillis(),MotionEvent.ACTION_DOWN,tapX,tapY) }
                checkThat(settling,"The carried row is still settling when the tap comes")
                SystemClock.sleep(40);main { touch(SystemClock.uptimeMillis(),MotionEvent.ACTION_UP,tapX,tapY) }
            }
            await("The tap during the settling opens a row") { copies.isNotEmpty() }
            var first:DaemonClient.Row?=null;main { first=adapter.shown().first() }
            checkThat(first!!.preview==texts[1] && copies.toList()==listOf(first!!.id),"The tapped row is the one opened, not the next one (opened ${copies.toList()}, first row ${first!!.id})")
            checkThat(moves.size==1,"Letting go saves the move once")
            reset()

            // (b) A carry that Android takes away, and one whose list leaves the screen: nothing is moved.
            val before=order()
            carry { time,x,y -> main { touch(time,MotionEvent.ACTION_CANCEL,x,y) } }
            SystemClock.sleep(800);await("The cancelled carry has ended") { !finishing() }
            checkThat(moves.isEmpty() && order()==before,"A cancelled carry saves no move and puts every row back (now ${order()})")
            reset()
            var parent:ViewGroup?=null;var index=0;var params:ViewGroup.LayoutParams?=null
            carry { _,_,_ -> main { parent=list.parent as ViewGroup;index=parent!!.indexOfChild(list);params=list.layoutParams;parent!!.removeView(list) } }
            checkThat(moves.isEmpty() && order()==before,"A carry whose list leaves the screen saves no move and puts every row back (now ${order()})")
            main { parent!!.addView(list,index,params) };test.waitForIdleSync()
            reset()

            // (c) A tap on the row below a deleted row while it slides out and while the rows close up: that row opens.
            fun swipe(slot:Int) {
                val (left,y)=at(slot,across=.85f);val right=at(slot,across=.13f).first
                val time=SystemClock.uptimeMillis()
                main { touch(time,MotionEvent.ACTION_DOWN,left,y) }
                for(step in 1..8) { SystemClock.sleep(15);main { touch(time,MotionEvent.ACTION_MOVE,left+(right-left)*step/8,y) } }
                main { touch(time,MotionEvent.ACTION_UP,right,y) }
            }
            for(phase in listOf("slides out","closes up")) {
                val gone=original[1].id;val below=original[2].id
                var row:View?=null;var full=0
                main { row=rowView(1);full=row!!.height }
                swipe(1)
                if(phase=="closes up")await("The deleted row is closing up") { var h=0;main { h=row!!.layoutParams.height };h in 1 until (full*3/4) }
                var aimed=0f to 0f;var drawn:Long?=null;var settling=false
                main {
                    val place=IntArray(2);list.getLocationInWindow(place)
                    val target=(0 until list.childCount).map(list::getChildAt).first { adapter.rowOf(it)?.id==below }
                    val y=target.top+target.translationY+target.height/2f
                    drawn=(0 until list.childCount).map(list::getChildAt).firstOrNull { y>=it.top+it.translationY && y<it.bottom+it.translationY }?.let { adapter.rowOf(it)?.id }
                    aimed=(place[0]+target.width*.4f) to (place[1]+y)
                    settling=ending.getBoolean(list)
                    touch(SystemClock.uptimeMillis(),MotionEvent.ACTION_DOWN,aimed.first,aimed.second)
                }
                SystemClock.sleep(40);main { touch(SystemClock.uptimeMillis(),MotionEvent.ACTION_UP,aimed.first,aimed.second) }
                checkThat(settling && drawn==below,"The row below is under the finger while the deleted row $phase")
                await("The tap while the deleted row $phase opens a row") { copies.isNotEmpty() }
                checkThat(copies.toList()==listOf(below) && deletes.toList()==listOf(gone),"While the deleted row $phase, the tap opens the row below and the swiped row is still deleted (opened ${copies.toList()}, deleted ${deletes.toList()})")
                reset()
            }
            // A tap on the deleted row itself is let go.
            val gone=original[1].id
            val (x,y)=at(1)
            swipe(1)
            var settling=false;main { settling=ending.getBoolean(list) }
            tap(x,y)
            SystemClock.sleep(600);await("The swipe has ended") { !finishing() }
            checkThat(settling && copies.isEmpty() && deletes.toList()==listOf(gone),"A tap on the deleted row opens nothing and the row is deleted (opened ${copies.toList()}, deleted ${deletes.toList()})")
            reset()

            // (d) A drag to the right, the way that deletes nothing, is no tap either: it opens nothing.
            run {
                val (left,y)=at(0,across=.13f);val right=at(0,across=.85f).first
                val time=SystemClock.uptimeMillis()
                main { touch(time,MotionEvent.ACTION_DOWN,left,y) }
                for(step in 1..8) { SystemClock.sleep(15);main { touch(time,MotionEvent.ACTION_MOVE,left+(right-left)*step/8,y) } }
                main { touch(time,MotionEvent.ACTION_UP,right,y) }
                SystemClock.sleep(600)
                checkThat(copies.isEmpty() && deletes.isEmpty(),"A drag to the right opens nothing and deletes nothing (opened ${copies.toList()}, deleted ${deletes.toList()})")
                // A tap on the same row still opens it.
                tap(left,y)
                await("A tap after the drag opens the row") { copies.isNotEmpty() }
            }
        } finally { main { activity.finish() };test.waitForIdleSync() }
        pickerKeys()
    }
    /** The text-selection list by keyboard: the arrow keys move the list's selection and never stop on a row, and Enter copies once. */
    private fun pickerKeys() {
        val settings=AppSettings(context);val searched=settings.quickSearch
        settings.quickSearch=false
        val clipboard=context.getSystemService(ClipboardManager::class.java)
        // What each copy put on the clipboard, read as it comes, while this app still has the focus.
        val changes=java.util.concurrent.CopyOnWriteArrayList<Pair<Long,String>>()
        val heard=ClipboardManager.OnPrimaryClipChangedListener {
            clipboard.primaryClip?.let { clip -> changes.add(clip.description.timestamp to clip.getItemAt(0).text?.toString().orEmpty()) }
        }
        var picker:PickerActivity?=null
        try {
            main { clipboard.setPrimaryClip(ClipData.newPlainText("Validation","Synthetic keyboard sentinel"));clipboard.addPrimaryClipChangedListener(heard) }
            picker=test.startActivitySync(Intent(Intent.ACTION_PROCESS_TEXT).setClass(context,PickerActivity::class.java).setType("text/plain")
                .putExtra(Intent.EXTRA_PROCESS_TEXT,"Synthetic selection").putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY,true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as PickerActivity
            val shown=picker
            val list=PickerActivity::class.java.getDeclaredField("list").apply { isAccessible=true }.get(shown) as ListView
            await("The text-selection list shows the synthetic rows") { var ready=false;main { ready=list.childCount>=3 };ready }
            SystemClock.sleep(500);changes.clear()
            fun rowFocused():Boolean { var found=false;main { found=(0 until list.childCount).any { list.getChildAt(it).isFocused || list.getChildAt(it).isFocusable } };return found }
            // A key leaves touch mode; from then on the arrow keys never stop on a row.
            repeat(4) { test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);checkThat(!rowFocused(),"An arrow key does not put the focus on a row") }
            main { list.requestFocus() };test.waitForIdleSync()
            var focus:View?=null;var start=-1;var selected=-1
            main { start=list.selectedItemPosition }
            test.sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP)
            main { focus=shown.currentFocus;selected=list.selectedItemPosition }
            checkThat(focus===list && start>0 && selected==start-1 && !rowFocused(),"In the list the arrow keys move its selection (focus $focus, selected $start then $selected)")
            var wanted="";main { wanted=(list.getItemAtPosition(selected) as DaemonClient.Row).preview }
            val clicks=java.util.concurrent.atomic.AtomicInteger()
            main { val own=list.onItemClickListener;list.setOnItemClickListener { parent,view,position,id -> clicks.incrementAndGet();own?.onItemClick(parent,view,position,id) } }
            test.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
            await("Enter on the selected row copies it and closes the list") { shown.isFinishing || shown.isDestroyed }
            SystemClock.sleep(800)
            // Android can notify twice for one clip, for example after classification.
            // Only equal text with the same positive timestamp can describe the same copy.
            val seen=changes.toList()
            val oneCopy=seen.singleOrNull()?.second==wanted || (seen.size>1 && seen.first().first>0 &&
                seen.first().second==wanted && seen.all { it==seen.first() })
            checkThat(clicks.get()==1 && oneCopy,"Enter picks the selected row once and copies it (picks ${clicks.get()}, timestamps ${seen.map { it.first }})")
            picker=null
        } finally {
            main { clipboard.removePrimaryClipChangedListener(heard);picker?.finish() };test.waitForIdleSync()
            settings.quickSearch=searched
        }
    }
    fun run(suite:String):String {
        val automation=test.uiAutomation
        log.append("Accessibility flags before window retrieval: ${automation.serviceInfo.flags}\n")
        automation.serviceInfo=automation.serviceInfo.apply {
            flags=flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        try { when(suite){"boot-identity"->bootIdentityRecovery();"helper-failure"->helperFailure();"command-errors"->commandErrors();"quick-errors"->quickErrors();"quick-order"->quickOrder();"quick-size"->quickSize();"accessibility"->accessibility();"settings"->settings();"privacy"->modalPrivacy();"tile"->tile();"tile-performance"->tile(true);"paused-connection"->pausedConnection();"recovery"->recovery();"onboarding"->onboarding();"customization"->customization();"chip-colors"->chipColors();"gestures"->gestures();else->error("Unknown feature suite") } }
        finally { if(::activity.isInitialized)main { activity.finish() } }
        return log.append("PASS $count feature assertions ($suite), API ${Build.VERSION.SDK_INT}. Synthetic validation only.\n").toString()
    }
}

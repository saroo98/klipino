package app.klipino

import android.app.*
import android.content.*
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.*
import android.text.Spanned
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import app.klipino.client.*
import app.klipino.core.*
import app.klipino.daemon.FdAccess
import app.klipino.ipc.IClipboardDaemon
import app.klipino.ui.*
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.pow

/** Test APK only. Every history and clipboard fixture requires a disposable emulator. */
class HtmlPortChecks(private val test:Instrumentation,private val arguments:Bundle=Bundle()) {
    private val context get()=test.targetContext
    private val client get()=(context.applicationContext as ClipApplication).daemon
    private lateinit var activity:MainActivity
    private var assertions=0
    private val log=StringBuilder()
    private val lateText=(1..80).joinToString("\n") { line ->
        if(line==55)"lateNeedle · کوردی 中文 🙂 · LATENEEDLE\n  exact spaces  "
        else "Synthetic paragraph $line keeps its complete text and original spacing.  "
    }
    private fun main(action:()->Unit) {
        if(Looper.myLooper()==Looper.getMainLooper())action() else test.runOnMainSync { action() }
    }
    private fun checkThat(value:Boolean,message:String) {
        check(value){message};assertions++;log.append("PASS $message\n")
        test.sendStatus(0,Bundle().apply { putString("stream","PASS $message\n") })
    }
    private fun await(message:String,condition:()->Boolean) {
        val end=SystemClock.elapsedRealtime()+12_000
        while(SystemClock.elapsedRealtime()<end) {
            var ready=false;main { ready=condition() }
            if(ready){checkThat(true,message);return}
            SystemClock.sleep(60)
        }
        error(message)
    }
    private fun field(name:String)=MainActivity::class.java.getDeclaredField(name).apply { isAccessible=true }.get(activity)
    private fun call(name:String,vararg values:Any) {
        MainActivity::class.java.declaredMethods.single { it.name==name && it.parameterCount==values.size }
            .apply { isAccessible=true }.invoke(activity,*values)
    }
    private fun views(root:View):List<View> = listOf(root)+(if(root is ViewGroup)(0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList())
    private fun texts(root:View)=views(root).filterIsInstance<TextView>().map { it.text.toString() }
    private fun home()=field("home") as HistoryHome
    private fun page()=field("page") as View
    private fun scroll()=views(page()).filterIsInstance<ScrollView>().single()
    private fun dialog()=(field("dialogs") as Set<*>).filterIsInstance<Dialog>().single { it.isShowing }
    private fun control(root:View,id:Int):View {
        val label=context.getString(id)
        return views(root).firstOrNull { it.isClickable && (it.contentDescription?.toString()==label || it is TextView && it.text.toString()==label) }
            ?:error("Missing native control: $label")
    }
    private fun click(root:View,id:Int) {
        val target=control(root,id);checkThat(target.isEnabled,"Enabled control: ${context.getString(id)}");target.performClick()
    }
    private fun tagged(name:String)=views(page()).single { it.tag==name }
    private fun clickTagged(name:String) {
        val target=tagged(name);checkThat(target.isEnabled && target.isClickable,"Native Settings action $name is available");target.performClick()
    }
    private fun summary(name:String)=views(tagged(name)).filterIsInstance<TextView>().last().text.toString()
    private fun rotate() {
        val monitor=test.addMonitor(MainActivity::class.java.name,null,false)
        try {
            val next=if(activity.resources.configuration.orientation==Configuration.ORIENTATION_LANDSCAPE)
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            main { activity.requestedOrientation=next }
            activity=test.waitForMonitorWithTimeout(monitor,10_000) as? MainActivity?:error("HTML port rotation timed out")
        } finally { test.removeMonitor(monitor) }
        // Wait for the turned screen to be shown, not for the main thread to go idle: an Undo bar's ring is redrawn every
        // frame while its time runs, so idle would come only once that time, and with it the Undo, is over.
        val end=SystemClock.elapsedRealtime()+10_000
        while(true) {
            var shown=false;main { shown=activity.hasWindowFocus() && activity.window.decorView.isLaidOut }
            if(shown)break
            check(SystemClock.elapsedRealtime()<end) { "HTML port rotated screen was not shown" }
            SystemClock.sleep(30)
        }
    }
    private fun capture(name:String,window:Window=activity.window) {
        test.waitForIdleSync()
        main {
            val view=window.decorView
            val bitmap=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            val theme=if(view.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES)"dark" else "light"
            val fontScale=view.resources.configuration.fontScale
            File(context.filesDir,"ui-evidence").apply { mkdirs() }.resolve("html-port-$theme-font$fontScale-$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG,100,it) }
            bitmap.recycle()
        }
    }
    private fun seed(entries:List<Entry> = listOf(Entry(3,3,lateText),Entry(2,2,"Synthetic second\nExact whitespace  "),Entry(1,1,"Synthetic oldest text")),limit:Int=100,paused:Boolean=false,theme:String=arguments.getString("theme","light")!!) {
        check(theme in listOf("light","dark")) { "HTML port capture theme must be light or dark" }
        stopRecorderForFixture(test)
        if(::activity.isInitialized)main { activity.finish() }
        val snapshot=Snapshot(1,limit,(entries.maxOfOrNull { it.id }?:0)+1,paused,entries)
        writeFixturePayload(test,SnapshotCodec.encode(snapshot))
        PrivateHistory.invalidate()
        // The app tells Android its light or dark choice when it starts and when it leaves the screen, and Android then rebuilds
        // its page. A choice written here is told at once, as a fresh start does, so the page this check holds is not rebuilt later.
        AppSettings(context).apply {
            appearance=theme;welcome="never";backgroundSuggestion=false;allowScreenshots=false
            hideRecents=true;returnAfterCopy=false;tileEnabled=true;tileMode="quick";motion=true;tellNightMode()
        }
        activity=test.startActivitySync(Intent(context,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)) as MainActivity
        await("Owned synthetic history loads (${entries.size} entries)") { home().adapter.count==minOf(entries.size,40) && (field("latest") as Bundle).containsKey("limit") }
    }
    private fun settings() {
        seed();main { call("showSettings") }
        main {
            val switches=views(page()).filterIsInstance<Switch>()
            val expected=(listOf(R.string.pause_recording,R.string.clean_whitespace,R.string.clean_tracking,R.string.automatic_recovery,R.string.resume_after_boot,R.string.recorder_alerts,
                R.string.background_suggestion,R.string.tile_enabled,R.string.return_after_copy,R.string.qr_code,R.string.skip_sensitive,R.string.auto_delete_sensitive,R.string.hide_sensitive,R.string.exclude_sensitive_search,R.string.block_screenshots)+
                (if(android.os.Build.VERSION.SDK_INT>=33)listOf(R.string.hide_recents) else emptyList())+R.string.app_lock).map { context.getString(it) }
            checkThat(switches.map { it.text.toString() }==expected,"Settings exposes the native controls supported by this Android version")
            checkThat(views(page()).none { it is RadioButton },"Choice preferences are rows in Settings")
            checkThat(switches.take(3).none { it.isEnabled } && listOf("DUPLICATES","LIMIT","AGE","STORAGE","EXCLUDED").none { tagged(it).isEnabled },"Offline recorder mutations remain disabled")
            checkThat(tagged("START").visibility==View.VISIBLE && tagged("STOP").visibility==View.GONE,"Offline Settings shows only the Connect or Start recorder action")
            val summaries=mapOf("DUPLICATES" to R.string.duplicates_unique,"MOTION" to R.string.motion_system,
                "WELCOME_FREQUENCY" to R.string.welcome_off,"APPEARANCE" to if(AppSettings(context).appearance=="dark")R.string.dark else R.string.light)
            summaries.forEach { (name,id) ->
                checkThat(summary(name)==context.getString(id),"Settings $name displays its persisted summary")
                val node=tagged(name).createAccessibilityNodeInfo()
                checkThat(node.className==Button::class.java.name && node.contentDescription.toString().contains(summary(name)),"Settings $name exposes its summary and button role")
            }
            checkThat(summary("LIMIT")==context.getString(R.string.audit_limit_summary,100),"History limit summary uses the saved capacity")
            val content=scroll().getChildAt(0) as LinearLayout
            fun heading(id:Int)=(0 until content.childCount).single { index ->
                (content.getChildAt(index) as? TextView)?.let { it.isAccessibilityHeading && it.text.toString()==context.getString(id) }==true
            }
            // The rows stand in groups between the headings: what lies between two headings is read from all the views there.
            fun between(from:Int,to:Int)=(from+1 until to).flatMap { views(content.getChildAt(it)) }
            val automatic=heading(R.string.audit_recovery_heading);val optional=heading(R.string.settings_setup_battery);val quick=heading(R.string.quick_access)
            checkThat(between(automatic,optional).count { it is Switch }==3,"Automatic resumption contains three native controls")
            checkThat(between(optional,quick).count { it.isClickable }==4,"Optional setup contains its four separate actions")
            val welcome=heading(R.string.html_port_welcome_heading);val about=heading(R.string.about)
            // The light and dark row "Appearance" stands in the group named Display.
            checkThat(welcome>heading(R.string.settings_display) && about>welcome,"Welcome is a separate group before About")
            checkThat(texts(page()).contains(context.getString(R.string.version_license,BuildConfig.VERSION_NAME)),"About shows the actual build version")
            checkThat(tagged("UPDATES").isClickable,"About links to the latest release")
            checkThat(tagged("SOURCE").isClickable && tagged("LICENSES").isClickable,"About exposes source and license actions")
        }
        capture("settings")
        fun choose(name:String,labels:List<Int>,selected:Int,changed:()->Boolean) {
            main {
                clickTagged(name)
                val radios=views(dialog().window!!.decorView).filterIsInstance<RadioButton>()
                checkThat(radios.map { it.text.toString() }==labels.map { context.getString(it) },"$name opens the native radio choices")
                radios[selected].performClick();click(dialog().window!!.decorView,R.string.done)
            }
            await("$name selection and row summary persist") { changed() }
        }
        // What the tile opens and what Quick copy does after a pick live on the page of their own that Settings opens.
        main { clickTagged("QUICK_COPY") }
        await("Quick copy opens its own page of choices") { field("pageKind")=="quick-options" }
        main {
            checkThat(views(page()).filterIsInstance<Switch>().map { it.text.toString() }==listOf(R.string.paste_after_pick,R.string.custom_search,R.string.custom_filters).map { context.getString(it) },
                "The Quick copy page holds the switches that left the first page of Settings")
            checkThat(summary("TILE_MODE")==context.getString(R.string.quick_copy),"Settings TILE_MODE displays its persisted summary")
            val node=tagged("TILE_MODE").createAccessibilityNodeInfo()
            checkThat(node.className==Button::class.java.name && node.contentDescription.toString().contains(summary("TILE_MODE")),"Settings TILE_MODE exposes its summary and button role")
        }
        choose("TILE_MODE",listOf(R.string.quick_copy,R.string.open_full_history),1) { AppSettings(context).tileMode=="history" && summary("TILE_MODE")==context.getString(R.string.open_full_history) }
        main { click(page(),R.string.back) }
        await("Back from the Quick copy page returns to Settings") { field("pageKind")=="settings" }
        choose("MOTION",listOf(R.string.motion_system,R.string.html_port_motion_reduced),1) { !AppSettings(context).motion && summary("MOTION")==context.getString(R.string.html_port_motion_reduced) }
        choose("WELCOME_FREQUENCY",listOf(R.string.welcome_once,R.string.welcome_each,R.string.welcome_off),1) { AppSettings(context).welcome=="each" && summary("WELCOME_FREQUENCY")==context.getString(R.string.welcome_each) }
        main { clickTagged("APPEARANCE") }
        main {
            checkThat(views(dialog().window!!.decorView).filterIsInstance<RadioButton>().map { it.text.toString() }==listOf(R.string.system,R.string.light,R.string.dark).map { context.getString(it) },"Appearance opens three native radio choices")
            val handle=control(dialog().window!!.decorView,R.string.dismiss_panel) as ViewGroup
            val grip=handle.getChildAt(0).background as GradientDrawable
            checkThat(contrast(grip.color!!.defaultColor,activity.getColor(R.color.surface))>=3.0,"Selected-theme sheet grip remains distinct from its surface")
            click(dialog().window!!.decorView,R.string.done)
            clickTagged("LICENSES")
        }
        await("Licenses opens directly from About") { field("pageKind")=="licenses" }
        main { checkThat(texts(page()).any { it.contains("Permission is hereby granted") && it.contains("END OF TERMS AND CONDITIONS") },"About reaches complete runtime license notices");click(page(),R.string.back) }
        await("License Back returns to Settings") { field("pageKind")=="settings" }
        val configured=CountDownLatch(1)
        main { client.updateRecovery(automatic=false,afterBoot=true) { checkThat(it,"Recovery fixture preferences saved");configured.countDown() } }
        check(configured.await(8,TimeUnit.SECONDS))
        await("Reboot choice stays checked and disabled while recovery is off") {
            val boot=views(page()).filterIsInstance<Switch>().single { it.text.toString()==context.getString(R.string.resume_after_boot) }
            boot.isChecked && !boot.isEnabled && texts(page()).contains(context.getString(R.string.html_port_boot_disabled))
        }
        main { AppSettings(context).welcome="never";captureSettingsContrast();click(page(),R.string.back) }
    }
    private fun contrast(a:Int,b:Int):Double {
        fun luminance(color:Int):Double {
            fun channel(value:Int):Double { val v=value/255.0;return if(v<=.04045)v/12.92 else ((v+.055)/1.055).pow(2.4) }
            return .2126*channel(Color.red(color))+.7152*channel(Color.green(color))+.0722*channel(Color.blue(color))
        }
        val x=luminance(a);val y=luminance(b);return (maxOf(x,y)+.05)/(minOf(x,y)+.05)
    }
    private fun captureSettingsContrast() {
        val toggle=views(page()).filterIsInstance<Switch>().single { it.text.toString()==context.getString(R.string.block_screenshots) }
        // The switch draws its own track and thumb, so the colours are read from what they draw, not from a tint.
        fun drawn(drawable:android.graphics.drawable.Drawable,state:IntArray,x:(Int)->Int,y:(Int)->Int):Int {
            val w=maxOf(1,drawable.intrinsicWidth);val h=maxOf(1,drawable.intrinsicHeight)
            val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
            val kept=drawable.state;val bounds=android.graphics.Rect(drawable.bounds)
            drawable.state=state;drawable.setBounds(0,0,w,h);drawable.draw(android.graphics.Canvas(bitmap))
            drawable.state=kept;drawable.bounds=bounds
            return bitmap.getPixel(x(w),y(h))
        }
        for(checked in listOf(false,true)) {
            val state=if(checked)intArrayOf(android.R.attr.state_enabled,android.R.attr.state_checked) else intArrayOf(android.R.attr.state_enabled)
            val thumb=drawn(toggle.thumbDrawable,state,{ it/2 },{ it/2 });val track=drawn(toggle.trackDrawable,state,{ it/2 },{ it/2 })
            checkThat(Color.alpha(thumb)==255 && Color.alpha(track)==255 && contrast(thumb,track)>=3.0,"Native Switch thumb remains distinct in ${if(checked)"On" else "Off"} state")
            // Off, the track is filled like the fields of the page; its outline is what sets it apart from the page.
            if(!checked) {
                val outline=drawn(toggle.trackDrawable,state,{ it/2 },{ 0 })
                checkThat(Color.alpha(outline)>=250 && contrast(outline,activity.getColor(R.color.canvas))>=3.0,"Off Switch track remains distinct from its page")
            }
        }
    }
    private fun help() {
        main { call("showSettings") }
        test.waitForIdleSync()
        await("New Settings page is laid out before its scroll fixture") {
            field("pageKind")=="settings" && scroll().isLaidOut && scroll().height>0 && scroll().getChildAt(0).height>scroll().height
        }
        main { scroll().scrollTo(0,500) }
        await("Settings has a scroll position to return to") { scroll().scrollY>0 }
        var settingsY=0;var helpY=0
        main { settingsY=scroll().scrollY;clickTagged("GUIDE") }
        await("Guide opens from Settings") { field("pageKind")=="help" }
        test.waitForIdleSync()
        await("New Help page is laid out before its local jump") { scroll().isLaidOut && scroll().height>0 && scroll().getChildAt(0).height>scroll().height }
        capture("help-top")
        main {
            val content=scroll().getChildAt(0) as LinearLayout
            val children=(0 until content.childCount).map { content.getChildAt(it) }
            val headings=listOf(R.string.html_port_setup_install,R.string.html_port_setup_pair,R.string.html_port_setup_start,
                R.string.html_port_setup_connect,R.string.guide_step_verify,R.string.background_reliability,R.string.help_restart)
            // A step the phone confirms keeps only its heading; the others keep their actions, as this phone needs them.
            val facts=field("helpFacts") as DetailPages.SetupFacts
            val battery=BackgroundSettings(activity)
            val actions=listOf(listOf(R.string.download_shizuku),
                if(facts.developerOn)listOf(R.string.open_developer_options) else listOf(R.string.open_about_phone,R.string.open_developer_options),
                listOf(R.string.state_open_service),listOf(R.string.state_allow),listOf(R.string.run_connection_test),
                listOfNotNull(R.string.open_app_battery,R.string.open_shizuku_battery.takeIf { client.installedManagers().isNotEmpty() }),
                listOfNotNull(R.string.state_open_service,R.string.open_autostart.takeIf { battery.hasAutostart() }))
            val indices=headings.mapIndexed { index,id -> children.indexOfFirst { it is TextView && it.isAccessibilityHeading && it.text.toString()==context.getString(R.string.html_port_setup_step,index+1,context.getString(id)) } }
            checkThat(indices.all { it>=0 } && indices==indices.sorted(),"Help contains seven numbered native setup sections in order")
            indices.forEachIndexed { step,start ->
                val end=indices.getOrNull(step+1)?:children.indexOfFirst { it is TextView && it.text.toString()==context.getString(R.string.html_port_using_clipboard) }
                val labels=children.subList(start+1,end).flatMap(::views).filterIsInstance<Button>().map { it.text.toString() }
                val done=facts.step!=null && step+1<facts.step!!
                checkThat(labels==(if(done)emptyList() else actions[step].map { context.getString(it,serviceAppName(context)) }),"Help step ${step+1} keeps its actions beside its instructions")
            }
            checkThat(facts.step==null || facts.step!!<=RESTART_STEP,"After a restart is never marked done")
            click(page(),R.string.html_port_clipboard_questions)
        }
        await("Clipboard questions jumps within the native Help scroll") { scroll().scrollY>0 }
        fun faq(id:Int)=views(page()).single { it.isClickable && it.contentDescription?.toString()==context.getString(id) }
        // The arrow at the end of the row points down while folded and up while open, however the state came about.
        fun arrow(id:Int)=(faq(id) as ViewGroup).let { it.getChildAt(it.childCount-1).rotation }
        fun down()=if(page().layoutDirection==View.LAYOUT_DIRECTION_RTL)-90f else 90f
        main {
            for(id in listOf(R.string.help_gboard,R.string.help_restart,R.string.help_limits,R.string.help_local,R.string.help_sensitive,R.string.help_screen)) {
                val row=faq(id);val node=row.createAccessibilityNodeInfo()
                checkThat(row.isAccessibilityHeading && row.stateDescription==context.getString(R.string.details_collapsed) &&
                    node.className==Button::class.java.name && node.actionList.any { it.id==AccessibilityNodeInfo.ACTION_EXPAND } && arrow(id)==down(),"FAQ ${context.getString(id)} starts as a native accessible disclosure")
            }
            listOf(R.string.help_gboard,R.string.help_sensitive).forEach { id -> checkThat(faq(id).performAccessibilityAction(AccessibilityNodeInfo.ACTION_EXPAND,null),"FAQ ${context.getString(id)} accepts expansion") }
        }
        test.waitForIdleSync()
        await("Expanded Help layout settles before its scroll fixture") { !scroll().isLayoutRequested }
        capture("help-expanded")
        // Keep a scroll offset valid in both orientations, independently of FAQ expansion.
        main { scroll().scrollTo(0,600) }
        await("Expanded Help has a stable scroll position") { scroll().scrollY>0 && faq(R.string.help_gboard).stateDescription==context.getString(R.string.details_expanded) }
        main { helpY=scroll().scrollY;click(page(),R.string.licenses) }
        await("Licenses opens from the expanded Help") { field("pageKind")=="licenses" }
        main { click(page(),R.string.back) }
        await("Back preserves Help FAQ expansion and scroll") { field("pageKind")=="help" && scroll().scrollY==helpY && faq(R.string.help_gboard).stateDescription==context.getString(R.string.details_expanded) && faq(R.string.help_sensitive).stateDescription==context.getString(R.string.details_expanded) }
        test.sendKeyDownUpSync(KeyEvent.KEYCODE_BACK)
        await("System Back restores the originating Settings scroll") { field("pageKind")=="settings" && scroll().scrollY==settingsY }
        main { clickTagged("GUIDE") }
        await("Reopening Help preserves expansion and scroll") { field("pageKind")=="help" && scroll().scrollY==helpY && faq(R.string.help_sensitive).stateDescription==context.getString(R.string.details_expanded) }
        rotate()
        await("Rotation preserves Help disclosure state and scroll") { field("pageKind")=="help" && scroll().scrollY==helpY && faq(R.string.help_gboard).stateDescription==context.getString(R.string.details_expanded) && faq(R.string.help_sensitive).stateDescription==context.getString(R.string.details_expanded) }
        main { checkThat(arrow(R.string.help_gboard)==-down() && arrow(R.string.help_sensitive)==-down() && arrow(R.string.help_restart)==down(),"Restored FAQ arrows point up when open and down when folded") }
        rotate()
        main { call("closePage") }
    }
    private fun diagnostics() {
        // Without the recorder the rows only it can fill (its test, its storage check, its counts) are folded away instead of
        // reading "Not connected"; of the important rows only Issue then has a value.
        var connected=false;main { connected=client.connected() }
        val important=(if(connected)listOf(R.string.connection_test,R.string.storage_check,R.string.issue) else listOf(R.string.issue)).map { context.getString(it) }
        val recorderOnly=listOf(R.string.daemon_uid,R.string.listener,R.string.storage_check,R.string.connection_test,R.string.session_saved,R.string.sensitive_skipped,
            R.string.oversized_skipped,R.string.unsupported_skipped,R.string.queue_drops,R.string.recovered_snapshot,R.string.generation,R.string.api_signature,R.string.sensitive_saved).map { context.getString(it) }.toSet()
        main { call("diagnostics") }
        capture("diagnostics-essentials")
        main {
            fun rows()=views(page()).filterIsInstance<LinearLayout>().filter { it.childCount==2 && it.getChildAt(0) is TextView && it.getChildAt(1) is TextView }
            fun key(row:LinearLayout)=(row.getChildAt(0) as TextView).text.toString()
            val visible=rows().filter { it.isShown }.map(::key)
            checkThat(visible.size==important.size && visible.toSet()==important.toSet(),"Diagnostics initially shows only its ${important.size} important value rows")
            val advanced=control(page(),R.string.advanced_details)
            checkThat(advanced.stateDescription==context.getString(R.string.details_collapsed),"Diagnostic Advanced details begins collapsed")
            advanced.performClick()
            val folded=rows().filterNot { it.isShown }
            checkThat(folded.all { key(it) in recorderOnly && (it.getChildAt(1) as TextView).text.isEmpty() } && (connected || folded.isNotEmpty()) &&
                texts(page()).contains(context.getString(R.string.api_signature)),"Advanced details exposes the remaining diagnostic facts")
        }
        test.waitForIdleSync()
        main { scroll().scrollTo(0,control(page(),R.string.advanced_details).top) }
        capture("diagnostics-advanced")
        main {
            control(page(),R.string.advanced_details).performClick()
            val rows=views(page()).filterIsInstance<LinearLayout>().filter { it.childCount==2 && it.getChildAt(0) is TextView && it.getChildAt(1) is TextView }
            checkThat(rows.count { it.isShown }==important.size,"Advanced details collapses to the ${important.size} important rows")
            checkThat(texts(page()).none { it==lateText },"Diagnostics does not expose saved text")
            call("closePage")
        }
    }
    private fun fullText() {
        main { home().search.setText("lateNeedle") }
        await("History search finds text beyond its initial preview") { home().adapter.count==1 && home().adapter.getItem(0).preview.contains("lateNeedle",ignoreCase=true) }
        var anchor=HistoryHome.Anchor(-1,0,0)
        await("The matched History row exposes its visible native View action") {
            views(home().list).filterIsInstance<Button>().any { it.text.toString()==context.getString(R.string.port_view) && it.contentDescription?.toString()?.contains("lateNeedle",ignoreCase=true)==true && it.isLaidOut && it.width>0 && it.height>0 }
        }
        main {
            anchor=home().anchor()
            val view=views(home().list).filterIsInstance<Button>().single { it.text.toString()==context.getString(R.string.port_view) && it.contentDescription?.toString()?.contains("lateNeedle",ignoreCase=true)==true }
            checkThat(view.isFocusable && view.isEnabled,"The matched History View control is a focusable native action")
            val row=views(home().list).filterIsInstance<TextView>().single { (it.text as? Spanned)?.getSpans(0,it.text.length,SearchMark::class.java)?.isNotEmpty()==true }
            val marked=(row.text as Spanned).let { text -> text.getSpans(0,text.length,SearchMark::class.java).minOf { text.getSpanStart(it) } }
            checkThat(row.layout!=null && row.layout.getLineForOffset(marked)<row.maxLines,"The matched History row draws its late match, marked, within its visible lines")
            val minimum=Ui(activity).dp(48);val density=activity.resources.displayMetrics.density
            checkThat(view.width>=minimum && view.height>=minimum,"History View target measures ${view.width/density} by ${view.height/density} dp and meets 48dp in both dimensions")
            view.performClick()
        }
        await("Full text opens and scrolls to the late match") { field("pageKind")=="preview" && scroll().scrollY>0 }
        capture("full-text-late-match")
        var previewPosition=0
        main { previewPosition=scroll().scrollY }
        test.uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME").use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        await("Backgrounding clears retained preview text") { field("visible")==false && views(page()).filterIsInstance<TextView>().single { it.tag=="preview-text" }.text.isEmpty() }
        test.uiAutomation.executeShellCommand("am start -W -n ${context.packageName}/app.klipino.ui.MainActivity").use { android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes() }
        await("Resuming rechecks the preview and preserves its scroll") { field("visible")==true && field("pageKind")=="preview" && scroll().scrollY==previewPosition && views(page()).filterIsInstance<TextView>().any { it.tag=="preview-text" && it.text.toString()==lateText } }
        main {
            val full=views(page()).filterIsInstance<TextView>().single { it.tag=="preview-text" }
            val spanned=full.text as? Spanned?:error("Full text has no match spans")
            val spans=spanned.getSpans(0,spanned.length,app.klipino.ui.SearchMark::class.java)
            val first=lateText.indexOf("lateNeedle");val second=lateText.indexOf("LATENEEDLE")
            checkThat(first>180 && full.isTextSelectable && full.text.toString()==lateText,"Full text preserves exact complete selectable text")
            checkThat(spans.map { spanned.getSpanStart(it) }.sorted()==listOf(first,second) && spans.all { spanned.getSpanEnd(it)-spanned.getSpanStart(it)=="lateNeedle".length },"Full text highlights every case-insensitive late search match")
            val matchY=full.top+full.layout.getLineTop(full.layout.getLineForOffset(first))-scroll().scrollY
            checkThat(matchY in 0 until scroll().height,"The first late match is within the full-text viewport")
            scroll().scrollTo(0,0)
            checkThat(home().anchor()==anchor && home().search.text.toString()=="lateNeedle","Full-text scrolling stays local to its page")
            click(page(),R.string.back)
        }
        await("Full-text Back preserves the History search") { field("pageKind")=="" && home().adapter.count==1 && home().search.text.toString()=="lateNeedle" }
        main { home().search.setText("") }
        await("Clearing the late query returns complete history") { home().adapter.count==3 }
    }
    private fun copyRecovery() {
        val exact="Synthetic copy-recovery text\nکوردی 中文 🙂\n  exact spaces  "
        val clipboard=context.getSystemService(ClipboardManager::class.java)
        var completed=0
        val copied:()->Unit={ completed++ }
        main {
            clipboard.setPrimaryClip(ClipData.newPlainText("Validation","Synthetic copy-recovery sentinel"))
            // This presents the real recovery UI; it does not induce an Android copy denial.
            call("showCopyFailure","Validation",exact,copied)
            val decor=dialog().window!!.decorView
            checkThat(control(decor,R.string.port_retry).isEnabled && control(decor,R.string.view_full).isEnabled,"Synthetic copy-failure presentation provides Retry and complete text")
            checkThat(dialog().window!!.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE!=0,"Copy-recovery sheet protects its text")
        }
        capture("copy-recovery-presentation",dialog().window!!)
        main { click(dialog().window!!.decorView,R.string.view_full) }
        test.waitForIdleSync()
        capture("copy-recovery-full-text-presentation",dialog().window!!)
        main {
            val text=views(dialog().window!!.decorView).filterIsInstance<TextView>().single { it.text.toString()==exact }
            checkThat(text.isTextSelectable,"Copy recovery exposes exact selectable complete text")
            checkThat(clipboard.primaryClip?.getItemAt(0)?.text?.toString()=="Synthetic copy-recovery sentinel" && completed==0,"Viewing manual copy recovery leaves the synthetic clipboard unchanged")
            click(dialog().window!!.decorView,R.string.port_retry)
            checkThat(completed==1 && clipboard.primaryClip?.getItemAt(0)?.text?.toString()==exact,"Recovery Retry writes the complete text and completes its action")
        }
        await("Successful Retry dismisses recovery and keeps this action on screen") { (field("dialogs") as Set<*>).isEmpty() && !activity.isFinishing }
        checkThat(PrivateHistory.readOffline(context).entries.size==3,"Copy recovery leaves saved history unchanged")
    }
    private fun quickStates() {
        seed(entries=emptyList())
        lateinit var quick:QuickCopyDialog
        var opened=0
        main {
            quick=QuickCopyDialog(activity) {
                opened++
                context.startActivity(Intent(context,MainActivity::class.java).setAction(MainActivity.ACTION_OPEN_HISTORY)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP))
            }
            // Inspect creation before attachment starts its genuine asynchronous read.
            quick.create()
            val skeletons=views(quick.window!!.decorView).filter { it.tag=="quick-skeleton" }
            // A warm panel reserves the previous row count so its edges do not jump on load.
            val expected=ClipViews.lastRows(context).coerceIn(3,12)
            checkThat(skeletons.size==expected && skeletons.all { !it.isClickable && it.animation==null && it.importantForAccessibility==View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS },
                "Quick loading reserves $expected static non-interactive rows")
            checkThat(quick.window!!.attributes.windowAnimations==0,"Quick loading has no panel entrance animation")
            // Draw the created native loading decor before attachment starts its real read.
            val decor=quick.window!!.decorView
            decor.measure(View.MeasureSpec.makeMeasureSpec(quick.window!!.attributes.width,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(activity.windowManager.currentWindowMetrics.bounds.height(),View.MeasureSpec.AT_MOST))
            decor.layout(0,0,decor.measuredWidth,decor.measuredHeight)
        }
        capture("quick-loading-presentation",quick.window!!)
        main { quick.show() }
        try {
            // With no text but saved images the panel points at the images instead of calling itself empty.
            await("Empty Quick copy offers Open app") { (if(app.klipino.client.ImageStore.count>0)listOf(R.string.quick_only_images,R.string.quick_only_images_paste) else listOf(R.string.quick_empty)).any { texts(quick.window!!.decorView).contains(context.getString(it)) } && views(quick.window!!.decorView).filterIsInstance<Button>().any { it.text.toString()==context.getString(R.string.open_app) } }
            capture("quick-empty",quick.window!!)
            main {
                val rows=QuickCopyDialog::class.java.getDeclaredField("rows").apply { isAccessible=true }.get(quick) as LinearLayout
                checkThat(rows.minimumHeight==0 && rows.childCount==1,"Empty Quick copy releases absent-entry space")
                checkThat((rows.getChildAt(0).layoutParams as LinearLayout.LayoutParams).topMargin>0,"Quick empty action retains its measured gap")
                click(quick.window!!.decorView,R.string.open_app)
            }
            await("Empty Open app closes Quick copy and returns Main focus") { opened==1 && !quick.isShowing && activity.hasWindowFocus() && field("pageKind")=="" }
        } finally { main { quick.dismiss() } }
    }
    private fun darkContrast() {
        seed(theme="dark");main { call("showSettings");captureSettingsContrast();call("appearance") }
        main {
            val handle=control(dialog().window!!.decorView,R.string.dismiss_panel) as ViewGroup
            val grip=handle.getChildAt(0).background as GradientDrawable
            checkThat(contrast(grip.color!!.defaultColor,activity.getColor(R.color.surface))>=3.0,"Dark sheet grip remains distinct from its surface")
            checkThat(handle.minimumHeight>=Ui(activity).dp(48) && handle.isFocusable,"Native sheet grip retains its labelled 48dp target")
            click(dialog().window!!.decorView,R.string.done)
        }
        capture("settings-contrast")
        main { AppSettings(context).appearance="light" }
    }
    private fun liveUndo() {
        check(context.packageName.endsWith(".validation")) { "Live Undo fixtures require the isolated validation package on a disposable emulator" }
        val theme=arguments.getString("theme","light")!!
        check(theme in listOf("light","dark")) { "HTML port capture theme must be light or dark" }
        val entries=(21 downTo 1).map { id -> Entry(id.toLong(),id.toLong(),if(id==11)"Synthetic Undo exact text\nکوردی 中文 🙂\n  preserved spaces  " else "Synthetic Undo entry $id") }
        seed(entries,21,paused=true,theme=theme)
        val configured=CountDownLatch(1)
        main { client.updateRecovery(automatic=false,afterBoot=false) { checkThat(it,"Live Undo recovery fixture saved");configured.countDown() } }
        check(configured.await(8,TimeUnit.SECONDS))
        check(client.preferences.activate() && client.preferences.completeSetup())
        // An Undo bar keeps the time it has left when the screen turns. Two turns, a refused Undo and the real one take longer
        // than the 5 s a bar has by default, so the run asks for more time to act, as Android's accessibility setting does
        // for a person who needs it; the bar follows that setting.
        fun shell(command:String)=test.uiAutomation.executeShellCommand(command).use { String(android.os.ParcelFileDescriptor.AutoCloseInputStream(it).readBytes()).trim() }
        val accessibility=context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
        val controls=android.view.accessibility.AccessibilityManager.FLAG_CONTENT_TEXT or android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS
        val actTime=shell("settings get secure accessibility_interactive_ui_timeout_ms")
        shell("settings put secure accessibility_interactive_ui_timeout_ms 20000")
        try {
            await("Live Undo bars get at least 20 s to act") { accessibility.getRecommendedTimeoutMillis(5000,controls)>=20_000 }
            main { client.connect(true) }
            await("Live Undo attaches the actual Shizuku recorder") { client.connected() }
            val daemon=DaemonClient::class.java.getDeclaredField("remote").apply { isAccessible=true }.get(client) as IClipboardDaemon
            val initial=daemon.status()
            checkThat(initial.getBoolean("ok") && initial.getInt("uid")==2000 && initial.getBoolean("paused") && initial.getBoolean("listening"),"Live Undo uses a paused real shell listener")
            main {
                call("help")
                val labels=views(page()).filterIsInstance<Button>().map { it.text.toString() }
                checkThat(labels.count { it==context.getString(R.string.run_connection_test) }==1 && !labels.contains(context.getString(R.string.state_allow)),"Connected Help offers a connection test and avoids redundant Allow access actions")
                click(page(),R.string.run_connection_test)
            }
            // The test loses nothing, so it runs without a question: the Recorder sheet opens and says what was copied.
            await("Connected guide reaches the real connection test") {
                (field("dialogs") as Set<*>).filterIsInstance<Dialog>().any { it.isShowing && texts(it.window!!.decorView).contains(context.getString(R.string.test_body)) }
            }
            main { dialog().dismiss();call("closePage") }
            fun retained():List<Entry> {
                val result=daemon.page("",0,40);check(result.getBoolean("ok")) { "Live Undo history read failed" }
                val ids=result.getLongArray("ids")!!;val times=result.getLongArray("times")!!
                return ids.indices.map { index -> Entry(ids[index],times[index],daemon.entry(ids[index]).getString("text")?:error("Live Undo text missing")) }
            }
            fun notice():View?=activity.window.decorView.findViewById(R.id.delete_undo_notice)
            fun pending(id:Long):Long {
                val state=daemon.status()
                checkThat(state.getLong("undoToken")>0 && state.getLong("undoEntryId")==id,"Daemon status exposes the authoritative pending deletion $id")
                return state.getLong("undoToken")
            }
            main { call("showSettings") }
            await("Connected Settings exposes only Stop recorder") { tagged("START").visibility==View.GONE && tagged("STOP").visibility==View.VISIBLE && views(page()).filterIsInstance<Switch>().first().isEnabled }
            main {
                clickTagged("DUPLICATES")
                checkThat(views(dialog().window!!.decorView).filterIsInstance<RadioButton>().map { it.text.toString() }==listOf(R.string.duplicates_unique,R.string.duplicates_consecutive).map { context.getString(it) },"Connected duplicate preference opens two native radio choices")
                click(dialog().window!!.decorView,R.string.done);clickTagged("LIMIT")
                val limits=views(dialog().window!!.decorView).filterIsInstance<RadioButton>()
                checkThat(limits.map { it.text.toString() }==(LIMIT_CHOICES+21).sorted().map { limitLabel(activity,it) } && limits.single { it.isChecked }.text.toString()==limitLabel(activity,21),
                    "Connected capacity preference opens its fixed choices with the saved limit selected")
                checkThat(limits.last().text.toString()==limitLabel(activity,UNLIMITED),"Limit choices offer Unlimited")
                click(dialog().window!!.decorView,R.string.done);click(page(),R.string.back)
                call("delete",11L)
            }
            await("Actual native deletion exposes its Undo and Dismiss notice") { home().adapter.count==20 && notice()?.let { bar -> listOf(R.string.port_undo,R.string.port_dismiss_notice).all { id -> views(bar).any { it.isClickable && (it.contentDescription?.toString()==context.getString(id) || it is TextView && it.text.toString()==context.getString(id)) } } }==true }
            val token=pending(11)
            main {
                val shown=checkNotNull(notice())
                // Test this UI response shape directly; no daemon/RPC failure is fabricated.
                call("syncUndo",Bundle().apply { putString("issue","SYNTHETIC_STATUS_READ_FAILED") })
                checkThat(field("undoToken")==token && notice()===shown && shown.tag==token &&
                    control(shown,R.string.port_undo).isEnabled && control(shown,R.string.port_dismiss_notice).isEnabled,
                    "Synthetic issue-only status presentation preserves the existing Undo token and notice")
            }
            checkThat(daemon.status().getLong("undoToken")==token,"UI status-metadata-loss fixture leaves the actual daemon Undo token unchanged")
            SystemClock.sleep(2500)
            main { checkThat(notice()?.tag==token,"Undo notice persists beyond transient feedback");call("showSettings") }
            await("Navigation retains the daemon Undo token") { field("pageKind")=="settings" && notice()?.tag==token }
            var barEnds=0L
            main { click(page(),R.string.back);barEnds=field("undoBarEnds") as Long }
            rotate()
            await("Rotation restores Undo from daemon status") { notice()?.tag==token && home().adapter.count==20 }
            main { checkThat(field("undoBarEnds")==barEnds && barEnds>SystemClock.elapsedRealtime(),"The restored Undo bar goes on with the time it had left") }
            rotate()
            val afterDelete=retained()
            checkThat(afterDelete==entries.filterNot { it.id==11L },"Delete retains every other exact entry in order")
            checkThat(daemon.setLimit(20).getBoolean("ok"),"Undo full fixture reduces only unused capacity")
            val beforeFailure=daemon.status()
            main { call("refresh",false,false);click(checkNotNull(notice()),R.string.port_undo) }
            await("Full Undo opens the specific recovery explanation") { (field("dialogs") as Set<*>).filterIsInstance<Dialog>().singleOrNull { it.isShowing }?.let { texts(it.window!!.decorView).contains(context.getString(R.string.port_undo_full_title)) }==true }
            val refused=daemon.undoDelete(token)
            checkThat(!refused.getBoolean("ok") && refused.getString("issue")=="UNDO_HISTORY_FULL" && refused.getLong("undoToken")==token,"Full history rejects Undo and retains its authoritative token")
            checkThat(daemon.status().getLong("generation")==beforeFailure.getLong("generation") && retained()==afterDelete,"Rejected Undo preserves every retained entry and generation without eviction")
            checkThat(daemon.status().getBoolean("listening") && daemon.status().getString("issue").isNullOrEmpty(),"Expected Undo capacity refusal leaves the recorder healthy")
            checkThat(daemon.setLimit(21).getBoolean("ok"),"Increasing capacity permits an exact restore")
            main { click(dialog().window!!.decorView,R.string.done);call("refresh",false,false);click(checkNotNull(notice()),R.string.port_undo) }
            await("Native Undo restores the deleted entry and clears its notice") { home().adapter.count==21 && notice()==null }
            checkThat(retained()==entries && daemon.status().getLong("undoToken")==0L,"Undo restores original IDs, timestamps, full text and ordering")
            PrivateHistory.invalidate()
            checkThat(PrivateHistory.readOffline(context).entries==entries,"Exact Undo contents are durably available offline")
            main { call("delete",11L) }
            await("First replacement Undo notice appears") { home().adapter.count==20 && notice()!=null }
            val stale=pending(11)
            main { call("delete",8L) }
            await("New deletion replaces the single pending Undo") { home().adapter.count==19 && (field("latest") as Bundle).getLong("undoEntryId")==8L }
            val current=pending(8)
            val retainedBeforeStale=retained()
            val staleResult=daemon.undoDelete(stale)
            checkThat(current!=stale && !staleResult.getBoolean("ok") && staleResult.getString("issue")=="UNDO_NOT_AVAILABLE" && retained()==retainedBeforeStale,"A stale Undo token cannot restore or alter retained history")
            main { click(checkNotNull(notice()),R.string.port_undo) }
            await("Native one-level Undo restores only the most recent deletion") { home().adapter.count==20 && notice()==null }
            checkThat(retained()==entries.filterNot { it.id==11L },"One-level Undo does not resurrect the preceding deletion")
            main { call("delete",8L) }
            await("Dismiss fixture exposes its current Undo notice") { home().adapter.count==19 && notice()!=null }
            main { click(checkNotNull(notice()),R.string.port_dismiss_notice) }
            await("Dismiss notice clears daemon Undo without restoring deleted text") { notice()==null && home().adapter.count==19 && (field("latest") as Bundle).getLong("undoToken")==0L }
            checkThat(retained()==entries.filterNot { it.id==11L || it.id==8L },"Dismiss preserves exact retained history")
            // Left unanswered, the notice goes by itself and the recorder then forgets the deleted text for good.
            main { call("delete",5L) }
            await("Expiry fixture exposes its current Undo notice") { home().adapter.count==18 && notice()!=null }
            val expiring=pending(5)
            SystemClock.sleep(maxOf(0,accessibility.getRecommendedTimeoutMillis(5000,controls)-5000).toLong())
            await("Unanswered Undo notice leaves and the recorder forgets the deletion") { notice()==null && daemon.status().getLong("undoToken")==0L }
            checkThat(daemon.undoDelete(expiring).getString("issue")=="UNDO_NOT_AVAILABLE" && retained()==entries.filterNot { it.id==11L || it.id==8L || it.id==5L },"An expired Undo cannot bring the deleted text back")
            capture("undo-complete")
        } finally {
            shell(if(actTime=="null" || actTime.isEmpty())"settings delete secure accessibility_interactive_ui_timeout_ms" else "settings put secure accessibility_interactive_ui_timeout_ms $actTime")
            val stopped=CountDownLatch(1)
            main { client.stopRecording { stopped.countDown() } }
            check(stopped.await(12,TimeUnit.SECONDS)) { "Live Undo recorder stop timed out" }
            checkThat(client.preferences.options().explicitlyStopped,"Live Undo recorder stopped durably after fixtures")
            main { AppSettings(context).appearance="light" }
        }
    }
    fun run(suite:String):String {
        requireDisposableEmulator(test)
        try {
            when(suite) {
                "html-port"->{settings();help();diagnostics();fullText();copyRecovery();quickStates();darkContrast()}
                "html-port-live"->liveUndo()
                else->error("Unknown HTML port suite")
            }
            return log.append("PASS $assertions HTML port assertions ($suite), API ${Build.VERSION.SDK_INT}. Owned disposable emulator fixtures only.\n").toString()
        } finally { if(::activity.isInitialized)main { activity.finish() } }
    }
}

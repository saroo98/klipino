package app.klipino.ui

import android.os.Build
import android.os.Bundle
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import app.klipino.BuildConfig
import app.klipino.R
import app.klipino.client.DaemonClient
import app.klipino.core.ROOT_UID
import app.klipino.core.RESTART_STEP
import app.klipino.core.SHELL_UID
import app.klipino.core.WayOut
import app.klipino.core.foldedSetupSteps
import java.text.NumberFormat

class DetailPages(private val ui:Ui) {
    companion object {
        /** Downloads the newest Shizuku-Next APK; its releases keep this fixed file name. */
        /** Marks the heading of the step Setup help asks the user to do next. */
        const val NEXT_STEP_TAG="setup-next-step"
        /** The licence texts are broken at about 75 letters; a line at least this long was broken there, not ended. */
        private const val LICENSE_MARGIN=56
        const val SHIZUKU_NEXT_DOWNLOAD="https://github.com/rushiranpise/Shizuku-Next/releases/latest/download/shizuku-next.apk"
    }
    private fun s(id:Int)=ui.activity.getString(id)
    fun page(title:String,back:()->Unit,branded:Boolean=false,body:(LinearLayout,LinearLayout)->Unit):View {
        // Parts of the page reach into the side padding: the Back button, strips that scroll sideways, the press highlight of rows.
        val root=ui.column().apply { setBackgroundColor(ui.color(R.color.canvas));setPadding(ui.dp(20),0,ui.dp(20),ui.dp(8));clipToPadding=false;accessibilityPaneTitle=title }
        // On a short window the bar keeps only the room its 48 dp button needs.
        val bar=LinearLayout(ui.activity).apply { gravity=Gravity.CENTER_VERTICAL;minimumHeight=ui.dp(if(Ui.short(ui.activity))52 else 64) }
        bar.addView(ui.icon(R.drawable.ic_back,s(R.string.back),back))
        val heading=if(branded)ui.brandedTitle(title) else ui.title(title).apply { isAccessibilityHeading=true }
        bar.addView(heading,LinearLayout.LayoutParams(0,-2,1f))
        // The 48 dp button starts 12 dp outside the content edge, so the arrow itself stands on that edge.
        root.addView(bar,LinearLayout.LayoutParams(-1,-2).apply { marginStart=-ui.dp(12) })
        val content=ui.column().apply { setPadding(ui.dp(20),ui.dp(16),ui.dp(20),ui.dp(20));clipToPadding=false;clipChildren=false }
        val scroll=ScrollView(ui.activity).apply { isFillViewport=true;addView(content);isVerticalScrollBarEnabled=false }
        fun line()=View(ui.activity).apply { setBackgroundColor(ui.color(R.color.divider));visibility=View.INVISIBLE }
        val above=line();val below=line()
        fun bleed()=LinearLayout.LayoutParams(-1,ui.dp(1)).apply { marginStart=-ui.dp(20);marginEnd=-ui.dp(20) }
        root.addView(above,bleed());root.addView(scroll,LinearLayout.LayoutParams(-1,0,1f).apply { marginStart=-ui.dp(20);marginEnd=-ui.dp(20) });root.addView(below,bleed())
        body(content,root);root.setTag(R.id.notice_anchor,scroll)
        // A line marks the edge of a fixed part once content has scrolled under it: the header, and a pinned button if there is one.
        val pinned=root.indexOfChild(below)<root.childCount-1
        fun edges() {
            above.visibility=if(scroll.canScrollVertically(-1))View.VISIBLE else View.INVISIBLE
            below.visibility=if(pinned && scroll.canScrollVertically(1))View.VISIBLE else View.INVISIBLE
        }
        scroll.setOnScrollChangeListener { _,_,_,_,_ -> edges() }
        scroll.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> edges() }
        return root
    }
    private fun disclosure(parent:LinearLayout,value:String,body:View,initial:Boolean=false,heading:Boolean=false,changed:(Boolean)->Unit={}):View {
        body.visibility=if(initial)View.VISIBLE else View.GONE
        val row=disclosureRow(value,null,initial,heading) { open -> body.visibility=if(open)View.VISIBLE else View.GONE;changed(open) }
        parent.addView(row);parent.addView(body);parent.addView(ui.divider());return row
    }
    /** The row that opens and closes a part of the page: its name, a quieter line under it when there is a [summary], and an arrow. */
    private fun disclosureRow(value:String,summary:String?,initial:Boolean,heading:Boolean,show:(Boolean)->Unit):LinearLayout {
        var open=initial
        val row=LinearLayout(ui.activity).apply {
            gravity=Gravity.CENTER_VERTICAL;minimumHeight=ui.dp(56);setPadding(0,ui.dp(12),0,ui.dp(12))
            background=ui.ripple(android.graphics.Color.TRANSPARENT,12);isClickable=true;isFocusable=true
            contentDescription=if(summary==null)value else "$value. $summary";importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES;isAccessibilityHeading=heading
        }
        val name=ui.title(value,Ui.ITEM).apply { isAccessibilityHeading=heading;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        if(summary==null)row.addView(name,LinearLayout.LayoutParams(0,-2,1f))
        else row.addView(ui.column().apply {
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(name);addView(ui.space(2));addView(ui.text(summary,14f,true).apply { importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO })
        },LinearLayout.LayoutParams(0,-2,1f))
        val chevron=ImageView(ui.activity).apply {
            setImageResource(R.drawable.ic_chevron);imageTintList=ColorStateList.valueOf(ui.muted)
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        row.addView(chevron,LinearLayout.LayoutParams(ui.dp(20),ui.dp(20)).apply { marginStart=ui.dp(12) })
        // The arrow points down while the part is folded away and up while it shows, from the start as after a tap. It is
        // mirrored on right-to-left phones, so there it turns the other way.
        val down=if(ui.activity.resources.configuration.layoutDirection==View.LAYOUT_DIRECTION_RTL)-90f else 90f
        fun expand(value:Boolean) {
            open=value;chevron.rotation=if(value)-down else down
            row.stateDescription=s(if(value)R.string.details_expanded else R.string.details_collapsed);show(value)
        }
        chevron.rotation=if(initial)-down else down
        row.stateDescription=s(if(initial)R.string.details_expanded else R.string.details_collapsed)
        row.setOnClickListener { expand(!open) }
        row.accessibilityDelegate=object:View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host:View,info:AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host,info);info.className=Button::class.java.name
                info.addAction(if(open)AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE else AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND)
            }
            override fun performAccessibilityAction(host:View,action:Int,args:Bundle?):Boolean {
                when(action) {
                    AccessibilityNodeInfo.ACTION_EXPAND->{expand(true);return true}
                    AccessibilityNodeInfo.ACTION_COLLAPSE->{expand(false);return true}
                }
                return super.performAccessibilityAction(host,action,args)
            }
        }
        return row
    }
    /**
     * What Setup help can confirm on this phone now. Steps the phone confirms are shown as done without their directions;
     * the page is drawn again when any of this changes, as when the person comes back from the phone's settings.
     */
    data class SetupFacts(val step:Int?,val recording:Boolean,val developerOn:Boolean,val pairedBefore:Boolean,
        val testPassed:Boolean,val copySaved:Boolean,val battery:String)
    fun help(back:()->Unit,website:(String)->Unit,systemSettings:(String)->Unit,manager:()->Unit,connect:()->Unit,facts:SetupFacts,openTopics:MutableSet<Int>,
        focusTopic:Int?=null,licenses:()->Unit):View=page(s(R.string.help_privacy),back) { content,_ ->
        val nextStep=facts.step
        lateinit var questions:TextView
        /** Names the part of the page that the views added since [from] belong to, so a page drawn again can return to it. */
        fun place(key:String,from:Int) { for(i in from until content.childCount)content.getChildAt(i).setTag(R.id.help_place,key) }
        ui.actionRow(content,s(R.string.html_port_clipboard_questions)) {
            (content.parent as? ScrollView)?.scrollTo(0,questions.top);questions.requestFocus()
        }
        place("questions",0)
        // The three parts are headed as the sections of Settings are: the same size, weight and accent colour.
        content.addView(ui.space(8));content.addView(ui.title(s(R.string.help_setup),Ui.SECTION).apply { isAccessibilityHeading=true;setTextColor(ui.accent) })
        // "Recording now" is what the phone confirms; what happens after a restart it can't, and step 7 says so.
        if(facts.recording) { content.addView(ui.space(8));ui.paragraph(content,s(R.string.setup_all_done)) }
        // From Android 12 on the phone names "Shell" in a notice at every copy. Said here, before the steps, so the word is known when it appears.
        if(Build.VERSION.SDK_INT>=31) { if(!facts.recording)content.addView(ui.space(8));ui.paragraph(content,s(R.string.help_shell_notice)) }
        place("setup",1)
        // The steps name the Shizuku app as this phone lists it.
        val serviceApp=serviceAppName(ui.activity)
        var nextNow=false
        // After a passed test with no copy saved yet, step 5 keeps a line about trying a real copy.
        val testNote=if(facts.testPassed && !facts.copySaved)R.string.guide_test_passed else null
        // Someone who has set Klipino up before finds the steps the phone confirms folded into one row, so the step to do now
        // and step 7, which the phone can't confirm, lead the guide. Only the unbroken run from step 1 that has nothing left to
        // say is folded; a confirmed step with a line still to read, and an unknown progress, show as they always did.
        val folded=foldedSetupSteps(nextStep,facts.pairedBefore,testNote!=null)
        val foldAt=content.childCount
        val completed=ArrayList<View>()
        fun step(number:Int,heading:Int,paragraphs:List<Int>,fixedStatus:String?=null,note:String?=null,doneText:Int?=null,vertical:Boolean=false,
            actions:(LinearLayout)->Unit) {
            val from=content.childCount
            fun end() { place("step-$number",from);if(number<=folded)for(i in from until content.childCount)completed.add(content.getChildAt(i)) }
            content.addView(ui.space(24))
            val headingText=ui.activity.getString(R.string.html_port_setup_step,number,s(heading))
            // The next step is never past the restart step, so that one is never done.
            val done=nextStep!=null && number<nextStep
            val next=number==nextStep
            val status=fixedStatus ?: if(done)s(R.string.setup_status_done) else if(next)s(R.string.setup_status_next) else null
            content.addView(ui.title(headingText,Ui.ITEM).apply {
                isAccessibilityHeading=true
                if(status!=null)contentDescription="$headingText. $status"
                if(next)tag=NEXT_STEP_TAG
            })
            if(status!=null) {
                content.addView(ui.space(6))
                content.addView(ui.text(status,13f,!next).apply {
                    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    // Plain words in the strong text colour: a filled shape here would look like the step's button.
                    if(next)typeface=android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL)
                },LinearLayout.LayoutParams(-2,-2))
            }
            // A step the phone confirms keeps only its heading, and a line for what comes of it where there is one.
            if(done && number>folded) {
                if(doneText!=null) { content.addView(ui.space(12));ui.paragraph(content,ui.activity.getString(doneText,serviceApp)) }
                content.addView(ui.space(20));content.addView(ui.divider());end();return
            }
            content.addView(ui.space(12))
            paragraphs.forEach { ui.paragraph(content,ui.activity.getString(it,serviceApp).replaceFirst(Regex("^\\d+\\.\\s*"),"")) }
            // Under Completed steps a confirmed step can be read again, as how to pair once more after a reset. Its buttons stay
            // with the steps that are not done.
            if(done) { content.addView(ui.space(4));content.addView(ui.divider());end();return }
            // What the phone reports now stands apart on a surface of its own, as in the Background reliability sheet.
            if(note!=null) {
                content.addView(ui.text(note,14f,true).apply {
                    background=ui.shape(ui.color(R.color.secondary_surface),14);setPadding(ui.dp(16),ui.dp(12),ui.dp(16),ui.dp(12))
                },LinearLayout.LayoutParams(-1,-2));content.addView(ui.space(16))
            }
            val buttons=LinearLayout(ui.activity).apply {
                orientation=if(vertical || ui.activity.resources.configuration.fontScale>1.3f)LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            }
            nextNow=next;actions(buttons);nextNow=false
            // Two buttons of the step to do now stand side by side with a gap between their surfaces.
            if(next && buttons.childCount>1)for(i in 1 until buttons.childCount)(buttons.getChildAt(i).layoutParams as LinearLayout.LayoutParams).let {
                if(buttons.orientation==LinearLayout.VERTICAL)it.topMargin=ui.dp(8) else it.marginStart=ui.dp(8)
            }
            content.addView(buttons);content.addView(ui.space(20));content.addView(ui.divider());end()
        }
        fun action(parent:LinearLayout,label:Int,primary:Boolean=false,text:String=s(label),click:()->Unit) {
            val vertical=parent.orientation==LinearLayout.VERTICAL
            parent.addView(ui.button(text,primary=primary,tonal=nextNow && !primary,action=click),LinearLayout.LayoutParams(if(vertical)-1 else 0,-2,if(vertical)0f else 1f))
        }
        val activity=ui.activity as MainActivity
        // Found once Shizuku-Next or another Shizuku app is installed, so a phone that has one is not asked to install it.
        step(1,R.string.html_port_setup_install,listOf(R.string.setup_install)) {
            action(it,R.string.download_shizuku,nextStep==null || nextStep<=1){website(SHIZUKU_NEXT_DOWNLOAD)}
        }
        // The row to tap has another name on these phones. Once Developer options are on, only the way to them is left.
        val unlock=when {
            BackgroundSettings.samsung->R.string.setup_debugging_samsung
            BackgroundSettings.xiaomi->R.string.setup_debugging_xiaomi
            else->R.string.setup_debugging
        }
        step(2,R.string.html_port_setup_pair,listOfNotNull(unlock.takeIf { !facts.developerOn },R.string.setup_pair)) {
            if(!facts.developerOn)action(it,R.string.open_about_phone){systemSettings(android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS)}
            action(it,R.string.open_developer_options){systemSettings(android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)}
        }
        // Pairing is needed once: after Klipino has been connected, starting the app again is usually all that is left. A new
        // install of the app or revoked debugging authorisations ask to pair again, so the way to pair stays.
        step(3,R.string.html_port_setup_start,if(facts.pairedBefore)listOf(R.string.guide_start_again,R.string.guide_pair_again) else listOf(R.string.setup_start,R.string.guide_pair,R.string.guide_running)) {
            // Named as the phone lists the app, as the main page names the same way out.
            action(it,R.string.state_open_service,text=RecorderWords.text(ui.activity,R.string.state_open_service),click=manager)
        }
        // What the access is and how to take it back, before the button that asks for it. The button is named as the main page
        // names the same way out.
        step(4,R.string.html_port_setup_connect,listOfNotNull(R.string.guide_access_why,R.string.setup_authorise,
            R.string.guide_adb_xiaomi.takeIf { BackgroundSettings.xiaomi })) {
            action(it,RecorderWords.actionId(WayOut.ALLOW)!!,click=connect)
        }
        // What the test does to the clipboard is said before the tap. After a pass, a real copy is what is left to try.
        step(5,R.string.guide_step_verify,listOf(R.string.guide_test_before),doneText=testNote) {
            action(it,R.string.run_connection_test){ activity.runConnectionGuideTest() }
        }
        // The phone's own words for the battery choice, what it reports now, and a way to each app's page.
        val battery=BackgroundSettings(ui.activity)
        // Xiaomi's own page comes first; Android's, with Allow background usage on Android 14, only when that one can't open.
        val words=listOfNotNull(R.string.setup_background,R.string.guide_battery_xiaomi.takeIf { BackgroundSettings.xiaomi },
            R.string.guide_battery_unrestricted.takeIf { BackgroundSettings.allowBackgroundUsage })
        step(6,R.string.background_reliability,words,note=facts.battery,vertical=true) {
            action(it,R.string.open_app_battery){ activity.openBattery(false) }
            if(activity.hasHelperApp())action(it,R.string.open_shizuku_battery){ activity.openBattery(true) }
        }
        // The phone can't confirm what happens after a restart, so this step is never marked done.
        step(RESTART_STEP,R.string.help_restart,listOfNotNull(R.string.setup_reboot,if(battery.hasAutostart())R.string.setup_autostart else null,R.string.guide_restart_start),
            fixedStatus=s(R.string.guide_restart_status)) {
            action(it,R.string.state_open_service,text=RecorderWords.text(ui.activity,R.string.state_open_service),click=manager)
            // The step names Autostart, so the way to it stands beside it.
            if(battery.hasAutostart())action(it,R.string.open_autostart){ activity.openAutostart() }
        }
        if(folded>0) {
            // Opened, it shows each folded step with its "Done" and its directions, to read again. Whether it is open is kept
            // with the questions that are open, through a turn of the screen and a visit to another page.
            val shown=R.string.design_detail_completed_steps in openTopics
            completed.forEach { it.visibility=if(shown)View.VISIBLE else View.GONE }
            val row=disclosureRow(s(R.string.design_detail_completed_steps),ui.activity.resources.getQuantityString(R.plurals.design_detail_completed_count,folded,folded),shown,heading=true) { open ->
                completed.forEach { it.visibility=if(open)View.VISIBLE else View.GONE }
                if(open)openTopics.add(R.string.design_detail_completed_steps) else openTopics.remove(R.string.design_detail_completed_steps)
            }
            content.addView(ui.space(8),foldAt);content.addView(row,foldAt+1);content.addView(ui.divider(),foldAt+2)
            for(i in foldAt until foldAt+3)content.getChildAt(i).setTag(R.id.help_place,"completed")
        }
        val usingFrom=content.childCount
        content.addView(ui.space(24))
        questions=ui.title(s(R.string.html_port_using_clipboard),Ui.SECTION).apply { isAccessibilityHeading=true;setTextColor(ui.accent);isFocusable=true;isFocusableInTouchMode=true }
        content.addView(questions);content.addView(ui.space(8));place("using",usingFrom)
        fun topics(entries:List<Pair<Int,Int>>) {
            entries.forEach { (title,body) ->
                val from=content.childCount
                val text=ui.column();ui.paragraph(text,s(body))
                if(title==R.string.help_helper_start)ui.actionRow(text,s(R.string.shizuku_compatibility_reports)) {
                    website("https://github.com/RikkaApps/Shizuku/issues/1198")
                }
                if(title==R.string.help_rooted)ui.actionRow(text,s(R.string.help_rooted_link)) {
                    website("https://github.com/XiaoTong6666/Sui")
                }
                val row=disclosure(content,s(title),text,title in openTopics,heading=true) { expanded -> if(expanded)openTopics.add(title) else openTopics.remove(title) }
                place("topic-$title",from)
                if(title==focusTopic)row.post { (content.parent as? ScrollView)?.scrollTo(0,row.top);row.requestFocus() }
            }
        }
        topics(listOf(R.string.help_gboard to R.string.help_gboard_body,R.string.help_restart to R.string.help_restart_body,R.string.help_rooted to R.string.help_rooted_body,
            R.string.help_helper_start to R.string.help_helper_start_body,R.string.help_limits to R.string.help_limits_body))
        val privacyFrom=content.childCount
        content.addView(ui.space(24));content.addView(ui.title(s(R.string.html_port_privacy_saved_text),Ui.SECTION).apply { isAccessibilityHeading=true;setTextColor(ui.accent) });content.addView(ui.space(8))
        place("privacy",privacyFrom)
        topics(listOf(R.string.help_local to R.string.help_local_body,R.string.help_sensitive to R.string.help_sensitive_body,R.string.help_screen to R.string.help_screen_body))
        val creditsFrom=content.childCount
        content.addView(ui.space(24));content.addView(ui.text(ui.activity.getString(R.string.version_license,BuildConfig.VERSION_NAME),13f,true))
        ui.actionRow(content,s(R.string.source_code)){website("https://github.com/saroo98/klipino")}
        place("credits",creditsFrom)
        ui.actionRow(content,s(R.string.licenses),action=licenses)
        place("licenses",content.childCount-1)
    }
    /**
     * Where the person is on Setup help: the part that has accessibility focus, or else the part at the top of the view, and how
     * far below the top of the view that part starts. Parts are named as the page is built, so the same place can be found on
     * the page drawn again: after a turn of the screen, a visit to another page, or a change the phone reports.
     */
    data class HelpPlace(val key:String,val offset:Int,val focused:Boolean)
    fun helpPlace(page:View?):HelpPlace? {
        val scroll=page?.let(::scrollOf) ?: return null
        val content=scroll.getChildAt(0) as? ViewGroup ?: return null
        fun keyOf(view:View):String? { var v:View?=view;while(v!=null && v.parent!==content)v=v.parent as? View;return v?.getTag(R.id.help_place) as? String }
        // The focus a screen reader that explores by touch moves, as Settings search reads it. With only other services on,
        // password managers among them, the walk through every view is left out.
        if(ui.activity.getSystemService(android.view.accessibility.AccessibilityManager::class.java)?.isTouchExplorationEnabled==true) {
            fun focused(view:View):View? {
                if(view.createAccessibilityNodeInfo().isAccessibilityFocused)return view
                if(view is ViewGroup)for(i in 0 until view.childCount)focused(view.getChildAt(i))?.let { return it }
                return null
            }
            focused(content)?.let { view -> keyOf(view)?.let { key -> return HelpPlace(key,start(content,key)-scroll.scrollY,true) } }
        }
        for(i in 0 until content.childCount) {
            val child=content.getChildAt(i)
            if(child.visibility==View.VISIBLE && child.bottom>scroll.scrollY)(child.getTag(R.id.help_place) as? String)?.let { return HelpPlace(it,start(content,it)-scroll.scrollY,false) }
        }
        return null
    }
    /** The top of the first shown view of the part named [key], or -1 when none of it shows. */
    private fun start(content:ViewGroup,key:String):Int {
        for(i in 0 until content.childCount)content.getChildAt(i).let { if(it.visibility==View.VISIBLE && it.getTag(R.id.help_place)==key)return it.top }
        return -1
    }
    /**
     * Brings Setup help back to [place]: the same part at the same height, and accessibility focus on it when it had that. A part
     * that no longer shows, as a step folded away once the phone confirmed it, gives way to the step to do now. Without [scroll]
     * the page keeps the height it was given and only the focus moves.
     */
    fun restoreHelpPlace(page:View,place:HelpPlace,scroll:Boolean=true) {
        val view=scrollOf(page) ?: return
        val content=view.getChildAt(0) as? ViewGroup ?: return
        val top=start(content,place.key)
        val next=page.findViewWithTag<View>(NEXT_STEP_TAG)?.takeIf { top<0 }
        if(next!=null)view.scrollTo(0,maxOf(0,next.top-ui.dp(16))) else if(top>=0 && scroll)view.scrollTo(0,maxOf(0,top-place.offset))
        if(!place.focused)return
        // The view TalkBack lands on: a heading, a row that opens something, or the first text of the part.
        val target=next ?: (0 until content.childCount).map { content.getChildAt(it) }.firstOrNull {
            it.visibility==View.VISIBLE && it.getTag(R.id.help_place)==place.key && (it is TextView || it.isClickable)
        } ?: return
        target.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,null)
    }
    private fun scrollOf(page:View):ScrollView? {
        if(page is ScrollView)return page
        if(page is ViewGroup)for(i in 0 until page.childCount)scrollOf(page.getChildAt(i))?.let { return it }
        return null
    }
    /**
     * The notices file as one text that can be selected and copied whole: every licence under a heading of its own, and its
     * lines, which the file breaks for a wide screen, joined into paragraphs that wrap to this one. No word is left out.
     */
    fun licenses(back:()->Unit):View=page(s(R.string.licenses),back) { content,_ ->
        val lines=ui.activity.assets.open("licenses/NOTICES.txt").bufferedReader().use { it.readLines() }
        val notice=android.text.SpannableStringBuilder()
        val paragraph=StringBuilder()
        var wrapped=false
        fun end() { if(paragraph.isNotEmpty()) { notice.append(paragraph).append("\n\n");paragraph.setLength(0) };wrapped=false }
        for(line in lines) {
            val heading=Regex("^==== (.+) ====$").matchEntire(line)?.groupValues?.get(1)
            // A notice may be framed in rows of "=" for a screen with letters of one width; the frame is not part of its words.
            val words=line.trim().trim('=').trim()
            when {
                heading!=null->{
                    end();val start=notice.length;notice.append(heading)
                    notice.setSpan(android.text.style.TypefaceSpan("sans-serif-medium"),start,notice.length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    notice.setSpan(android.text.style.RelativeSizeSpan(Ui.SECTION/14f),start,notice.length,android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    notice.append("\n\n")
                }
                words.isEmpty()->end()
                else->{
                    // A line that ran to the file's margin goes on in the next one; a short line ends where its author ended it.
                    if(paragraph.isNotEmpty())paragraph.append(if(wrapped)' ' else '\n')
                    paragraph.append(words);wrapped=line.trimEnd().length>=LICENSE_MARGIN
                }
            }
        }
        end()
        content.addView(ui.text(notice.trimEnd(),14f).apply { setTextIsSelectable(true);isFallbackLineSpacing=false })
    }
    /** What the recorder alone can say is left out while it is not connected: a row is shown only when it has a value. */
    fun diagnosticRows(b:Bundle,offline:Boolean):List<Pair<String,String>> {
        fun yes(value:Boolean)=s(if(value)R.string.yes else R.string.no)
        fun number(key:String)=NumberFormat.getIntegerInstance().format(b.getLong(key))
        fun flag(key:String,on:Int,off:Int)=s(if(b.getBoolean(key))on else off)
        val state=situationOf(b,offline)
        val live=if(offline)emptyList() else listOf(
            s(R.string.daemon_uid) to b.getInt("uid").toString(),
            s(R.string.listener) to flag("listening",R.string.registered,R.string.not_registered),
            s(R.string.storage_check) to flag("storageVerified",R.string.passed,R.string.not_confirmed),
            s(R.string.connection_test) to b.getString("selfTest","NOT_RUN"),
            s(R.string.session_saved) to number("saved"),s(R.string.sensitive_skipped) to number("sensitiveSkipped"),
            s(R.string.oversized_skipped) to number("oversizedSkipped"),s(R.string.unsupported_skipped) to number("unsupportedSkipped"),
            s(R.string.queue_drops) to number("queueDrops"),
            s(R.string.recovered_snapshot) to yes(b.getBoolean("recovered")))
        return listOf(
            s(R.string.app_name) to BuildConfig.VERSION_NAME,
            s(R.string.device) to "${Build.MANUFACTURER} ${Build.MODEL}",
            s(R.string.android_version) to "${Build.VERSION.RELEASE} / API ${Build.VERSION.SDK_INT}",
            // The state under the same name as on every other page.
            s(R.string.recorder) to RecorderWords.name(ui.activity,state),
            s(R.string.duplicate_handling) to s(if(!b.containsKey("duplicateMode"))R.string.not_confirmed
                else if(b.getInt("duplicateMode")==1)R.string.duplicates_consecutive else R.string.duplicates_unique),
            s(R.string.automatic_recovery) to (b.getString("recoveryMessage").orEmpty().ifEmpty {
                val options=app.klipino.client.RecorderPreferences(ui.activity).options()
                s(if(options.automatic && !options.explicitlyStopped)R.string.enabled else R.string.disabled)
            }),
            s(R.string.last_checked) to b.getLong("checkedAt").takeIf { it>0 }?.let { java.text.DateFormat.getTimeInstance().format(java.util.Date(it)) }.orEmpty()
        )+live+listOf(
            // The codes when there are any. Without one, a fault the card above reports is named here too, so the two never disagree.
            s(R.string.issue) to listOf(b.getString("issue","").orEmpty(),b.getString("operationIssue","").orEmpty()).filter { it.isNotEmpty() }.distinct().joinToString("\n")
                .ifEmpty { if(state.fault)RecorderWords.name(ui.activity,state) else s(R.string.none) }
        )
    }
    fun advanced(b:Bundle,offline:Boolean)=listOfNotNull(
        s(R.string.recorder_connection) to b.getString("connectionMessage",s(R.string.not_confirmed)),
        s(R.string.connection_issue) to b.getString("connectionIssue").orEmpty().ifEmpty { s(R.string.none) },
        s(R.string.shizuku_version) to try { if(rikka.shizuku.Shizuku.pingBinder())rikka.shizuku.Shizuku.getVersion().toString() else s(R.string.not_confirmed) } catch (_:Exception) { s(R.string.not_confirmed) },
        s(R.string.service_mode) to serviceMode(),
        s(R.string.service_apps) to serviceApps(),
        s(R.string.security_patch) to Build.VERSION.SECURITY_PATCH,
        if(offline)null else s(R.string.generation) to b.getLong("generation").toString(),
        b.getString("signature")?.let { s(R.string.api_signature) to it },
        s(R.string.encryption_storage) to s(if(b.getInt("encryptionVersion")==1)R.string.encryption_enabled else R.string.not_confirmed),
        s(R.string.encryption_key_security) to b.getString("encryptionSecurity",s(R.string.not_confirmed)),
        if(offline)null else s(R.string.sensitive_saved) to b.getLong("sensitiveSaved").toString(),
        s(R.string.skip_sensitive) to if(b.containsKey("captureSensitive"))s(if(b.getBoolean("captureSensitive"))R.string.disabled else R.string.enabled) else s(R.string.not_confirmed),
        s(R.string.expiry_clock) to s(if(b.getBoolean("bootIdentityKnown"))R.string.passed else R.string.expiry_clock_unavailable)
    )
    private fun serviceMode():String=try {
        if(!rikka.shizuku.Shizuku.pingBinder())s(R.string.not_confirmed) else when(val uid=rikka.shizuku.Shizuku.getUid()) {
            SHELL_UID->s(R.string.service_mode_shell)
            ROOT_UID->s(R.string.service_mode_root)
            -1->s(R.string.not_confirmed)
            else->ui.activity.getString(R.string.service_mode_other,uid)
        }
    } catch (_:Exception) { s(R.string.not_confirmed) }
    /** Known service apps and their versions only; no other installed apps are listed. */
    private fun serviceApps():String=(DaemonClient.MANAGERS.mapNotNull { name ->
        try { "$name ${ui.activity.packageManager.getPackageInfo(name,0).versionName.orEmpty()}".trim() } catch (_:Exception) { null }
    } + listOfNotNull("Sui".takeIf { try { rikka.sui.Sui.isSui() } catch (_:Throwable) { false } }))
        .joinToString(", ").ifEmpty { s(R.string.none) }
    fun report(b:Bundle,offline:Boolean)=(diagnosticRows(b,offline)+advanced(b,offline)).joinToString("\n") { "${it.first}: ${it.second}" }+"\n\n"+s(R.string.report_privacy)+"\n"+s(R.string.test_boundary)
    private fun displayedValue(key:String,value:String):String {
        if(key!=s(R.string.connection_test))return value
        return when(value) {
            "PASS"->s(R.string.passed)
            "WAITING"->s(R.string.audit_test_waiting)
            "NOT_RUN"->s(R.string.audit_test_not_run)
            "STORAGE_FAILED"->s(R.string.audit_test_storage_failed)
            "NO_CALLBACK_RECEIVED"->s(R.string.audit_test_no_event)
            else->value
        }
    }
    fun keyValue(parent:LinearLayout,key:String,value:String):TextView {
        val block=ui.column().apply { setPadding(0,ui.dp(10),0,ui.dp(10)) }
        val text=ui.text(value,16f)
        block.addView(ui.text(key,13f,true));block.addView(text);parent.addView(block);parent.addView(ui.divider());return text
    }
    data class DiagnosticPage(val view:View,val update:(Bundle,Boolean)->Unit)
    /** What the button of the state card does: read the history again, run the connection test, or take the state's own way out. */
    enum class DiagnosticAction { RETRY, TEST, LEAVE }
    private data class Health(val title:String,val body:String,val action:DiagnosticAction?,val label:String?,val enabled:Boolean=true)
    private fun health(b:Bundle,offline:Boolean):Health {
        val issue=b.getString("issue").orEmpty()
        val readFailed=b.getBoolean("historyReadFailed") || issue=="BOTH_SNAPSHOTS_UNREADABLE" || issue=="JOURNAL_UNREADABLE" || issue.startsWith("HISTORY_READ_FAILED") || issue=="HISTORY_ACCESS_DENIED"
        if(readFailed)return Health(s(R.string.history_failed),s(R.string.html_port_read_retry_advice),DiagnosticAction.RETRY,s(R.string.try_again))
        // The same name, the same sentence and the same way out as on the main page and everywhere else.
        val state=situationOf(b,offline)
        val name=RecorderWords.name(ui.activity,state)
        if(!state.working)return Health(name,RecorderWords.meaning(ui.activity,state),if(state.way==WayOut.NONE)null else DiagnosticAction.LEAVE,RecorderWords.action(ui.activity,state))
        // While recording works the card offers the test that proves it, and says how the last one went.
        val test=b.getString("selfTest","NOT_RUN")
        return Health(name,when(test) {
            "PASS"->s(R.string.html_port_test_passed_body)
            "WAITING"->s(R.string.html_port_test_waiting_body)
            "NOT_RUN"->"${RecorderWords.meaning(ui.activity,state)} ${s(R.string.html_port_test_advice)}"
            "STORAGE_FAILED"->s(R.string.test_storage_failed)
            else->s(R.string.test_failed_body)
        },DiagnosticAction.TEST,s(R.string.run_connection_test),test!="WAITING")
    }
    fun diagnostics(b:Bundle,offline:Boolean,back:()->Unit,copy:()->Unit,healthAction:((DiagnosticAction)->Unit)?=null):DiagnosticPage {
        val values=LinkedHashMap<String,TextView>()
        val lines=HashMap<String,View>()
        val essential=setOf(s(R.string.connection_test),s(R.string.storage_check),s(R.string.issue))
        var currentHealth=health(b,offline)
        lateinit var healthTitle:TextView
        lateinit var healthBody:TextView
        var healthButton:Button?=null
        // Each note stands with the button it is about: what the test does and covers under the test, what the report holds under "Copy report".
        val testNote=ui.text("${s(R.string.test_body)} ${s(R.string.test_boundary)}",13f,true).apply { setPadding(0,ui.dp(8),0,0) }
        /** Rows the recorder alone can fill are folded away while it is not connected, with the line under them. */
        fun show(rows:List<Pair<String,String>>) {
            val now=rows.toMap()
            values.forEach { (key,text) ->
                val value=now[key];val shown=if(value==null)View.GONE else View.VISIBLE
                (text.parent as View).visibility=shown;lines[key]?.visibility=shown
                val displayed=if(value==null)"" else displayedValue(key,value)
                if(text.text.toString()!=displayed)text.text=displayed
            }
        }
        val view=page(s(R.string.diagnostics),back) { content,root ->
            val summary=ui.column().apply { background=ui.shape(ui.color(R.color.secondary_surface),16);setPadding(ui.dp(16),ui.dp(12),ui.dp(16),ui.dp(8)) }
            healthTitle=ui.title(currentHealth.title,Ui.ITEM).apply { isAccessibilityHeading=true;accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE }
            healthBody=ui.text(currentHealth.body,14f,true)
            summary.addView(healthTitle);summary.addView(ui.space(4));summary.addView(healthBody)
            if(healthAction!=null) {
                healthButton=ui.button(currentHealth.label.orEmpty(),primary=true) { currentHealth.action?.let(healthAction) }.apply {
                    isEnabled=currentHealth.enabled;visibility=if(currentHealth.action==null)View.GONE else View.VISIBLE
                }
                testNote.visibility=if(currentHealth.action==DiagnosticAction.TEST)View.VISIBLE else View.GONE
                summary.addView(ui.space(12));summary.addView(healthButton);summary.addView(testNote);summary.addView(ui.space(8))
            } else summary.addView(ui.space(8))
            content.addView(summary);content.addView(ui.space(12))
            // Every row is built once, also those that have no value now, so that it can appear when the recorder connects.
            fun add(parent:LinearLayout,key:String) { values[key]=keyValue(parent,key,"");lines[key]=parent.getChildAt(parent.childCount-1) }
            val all=(diagnosticRows(b,false)+advanced(Bundle(b).apply { if(!containsKey("signature"))putString("signature","") },false)).map { it.first }
            all.filter { it in essential }.forEach { add(content,it) }
            val extra=ui.column()
            all.filterNot { it in essential }.forEach { add(extra,it) }
            show(diagnosticRows(b,offline)+advanced(b,offline))
            disclosure(content,s(R.string.advanced_details),extra)
            if(healthAction==null) { content.addView(ui.space(24));ui.paragraph(content,s(R.string.test_boundary)) }
            // What fixes the state is the main button of this page; copying the report is the second one. On a short window or a
            // small phone it scrolls with the rows instead of standing under them: pinned, it and its note take a fifth of a
            // 640 dp screen and cut the rows off, while scrolling with them the whole page fits.
            val foot=if(Ui.small(ui.activity))content else root
            foot.addView(ui.space(8));foot.addView(ui.button(s(R.string.copy_report),primary=healthAction==null,tonal=healthAction!=null,action=copy))
            foot.addView(ui.text(s(R.string.copies_clipboard)+"\n"+s(R.string.report_privacy),13f,true).apply { gravity=Gravity.CENTER;setPadding(0,ui.dp(8),0,ui.dp(8)) })
        }
        return DiagnosticPage(view) { current,disconnected ->
            currentHealth=health(current,disconnected)
            if(healthTitle.text.toString()!=currentHealth.title)healthTitle.text=currentHealth.title
            if(healthBody.text.toString()!=currentHealth.body)healthBody.text=currentHealth.body
            healthButton?.let { control ->
                val label=currentHealth.label.orEmpty()
                if(control.text.toString()!=label)control.text=label
                control.isEnabled=currentHealth.enabled;control.visibility=if(currentHealth.action==null)View.GONE else View.VISIBLE
                testNote.visibility=if(currentHealth.action==DiagnosticAction.TEST)View.VISIBLE else View.GONE
            }
            show(diagnosticRows(current,disconnected)+advanced(current,disconnected))
        }
    }
}

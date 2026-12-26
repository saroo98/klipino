package app.klipino.ui

import android.app.*
import android.content.*
import android.content.ClipboardManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.*
import android.text.*
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.*
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.InputMethodManager
import android.widget.*
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import app.klipino.ClipApplication
import app.klipino.R
import app.klipino.client.DaemonClient
import app.klipino.client.ImageProvider
import app.klipino.client.ImageStore
import app.klipino.client.changeSensitivePolicy
import app.klipino.core.*
import app.klipino.ipc.IClipboardDaemon
import java.text.DateFormat
import java.util.Date
import java.util.UUID

/** One shared thread for clipboard writes, so recreated activities never start more. */
private val clipboardWriter=java.util.concurrent.Executors.newSingleThreadExecutor { java.lang.Thread(it,"clipboard-write").apply { isDaemon=true } }

class MainActivity:Activity() {
    companion object { const val ACTION_OPEN_HISTORY="app.klipino.OPEN_HISTORY";const val ACTION_NEW_NOTE="app.klipino.NEW_NOTE";const val ACTION_RECORDER_FIX="app.klipino.RECORDER_FIX";private const val UNDO_MS=5000;private const val UNDO_MANY_MS=8000;private const val TIME_TICK_MS=20_000L;private const val SEARCH_KEPT_MS=60_000L;private const val BACKGROUND_RETURN_MS=10*60_000L;private const val BATTERY_RECHECK_MS=3000L;private const val IMAGE_ROW=20 }
    private val client get()=(application as ClipApplication).daemon
    private val main=Handler(Looper.getMainLooper())
    private lateinit var ui:Ui
    private lateinit var home:HistoryHome
    private lateinit var pages:DetailPages
    private lateinit var settings:AppSettings
    private lateinit var hints:UsageHints
    private lateinit var root:Ui.PageFrame
    private var rows=emptyList<DaemonClient.Row>()
    private var latest=Bundle()
    private var offline=true
    private var visible=false
    private var request=0
    private val pageReads=DaemonClient.PageReads()
    private var generation=0L
    private var loadedQuery=""
    /** When the app went out of view, on the clock that counts since the phone started; 0 while it is in view or only being rebuilt. */
    private var leftAt=0L
    private var page:View?=null
    private var pageKind=""
    private var previewId=-1L
    private var previewScroll=-1
    private var navigation=0L
    private var restoredCount=40
    private var restoredAnchor:HistoryHome.Anchor?=null
    private var diagnosticPage:DetailPages.DiagnosticPage?=null
    private var settingsPage:SettingsPage.Page?=null
    /** The search at the top of Settings, and what is typed in it while Settings or a page it opened is shown. */
    private var settingsSearch:SettingsSearch?=null
    private var settingsState=SettingsSearch.State()
    private var pendingWelcome=false
    /** When a notification, the tile or the picker asked for the way out of the recorder's state; taken once the state is read. 0 when none is asked for. */
    private var leaveAsked=0L
    private var restoredSettingsScroll=0
    private var helpFromSettings=false
    private var helpSettingsScroll=0
    private var helpScroll=0
    private val helpTopics=mutableSetOf<Int>()
    /** The part of Setup help that had accessibility focus when the person left it, so it gets that focus back on return. */
    private var helpFocus:String?=null
    /** A Help page whose scroll and focus are not put back yet, and whether it was to open at the step to do next. */
    private var helpPending:View?=null
    private var helpPendingNext=false
    /** What the open Setup help page was drawn from; it is drawn again when the phone reports something else. */
    private var helpFacts:DetailPages.SetupFacts?=null
    private var licensesFromSettings=false
    private var settingsFocus=""
    private var reopenAppearance=false
    private var restoredLicenseScroll=0
    private var operationIssue=""
    private var snackbar:View?=null
    private var undoToken=0L
    /** An Undo whose notice already timed out; it is not shown again. */
    private var hiddenUndo=0L
    private var filter=DaemonClient.Filter()
    private lateinit var backups:Backups
    private var editor:EntryEditor?=null
    private var focusId=-1L
    private var focusCount=0
    /** Rows that match the list as shown, loaded or not. "Select all" loads the rest before it selects. */
    private var listTotal=0
    private var selectAllPending=false
    private val selectionBack=if(Build.VERSION.SDK_INT>=33)OnBackInvokedCallback { home.adapter.clearSelection() } else null
    private var selectionBackRegistered=false
    private val dialogs=mutableSetOf<Dialog>()
    private data class EntryView(val id:Long,val expiry:Expiry?)
    private val entryDialogs=mutableMapOf<Dialog,EntryView>()
    private var previewExpiry:Expiry?=null
    private val expiryCheck=Runnable { clearExpiredViews();if(visible)refresh() }
    private var menu:PopupWindow?=null
    private var recorderContent:LinearLayout?=null
    private var recorderDialog:Dialog?=null
    private lateinit var shell:FrameLayout
    private var lockCover:View?=null
    private val changed:()->Unit={ if(visible){refresh();main.post { maybeShowPrompts() }} }
    private val searchChanged=Runnable { if(visible)refresh(reset=true) }
    private val back=if(Build.VERSION.SDK_INT>=33)OnBackInvokedCallback { backPage() } else null
    private fun s(id:Int)=getString(id)

    override fun attachBaseContext(newBase:Context) { super.attachBaseContext(AppSettings.themedContext(newBase)) }
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        val openHistory=intent.action==ACTION_OPEN_HISTORY
        if(openHistory)intent.action=null
        settings=AppSettings(this)
        ScreenPrivacy.apply(this,settings)
        @Suppress("DEPRECATION")
        window.setDecorFitsSystemWindows(false)
        // The page colour runs under the system bar at the bottom: no band of another colour below the content.
        @Suppress("DEPRECATION")
        window.navigationBarColor=android.graphics.Color.TRANSPARENT
        // Before Android 15 the status bar is a grey band of its own unless the app says otherwise.
        @Suppress("DEPRECATION")
        window.statusBarColor=android.graphics.Color.TRANSPARENT
        window.isNavigationBarContrastEnforced=false
        val light=resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK!=Configuration.UI_MODE_NIGHT_YES
        ui=Ui(this);pages=DetailPages(ui)
        pendingWelcome=state?.getBoolean("pending_welcome") ?: isLauncherIntent(intent)
        restoredSettingsScroll=state?.getInt("settings_scroll",0)?:0
        helpFromSettings=state?.getBoolean("help_from_settings",false)?:false
        trashToken=state?.getLong("trash_token",0)?:0;trashGeneration=state?.getLong("trash_generation",0)?:0
        undoBarFor=state?.getLong("undo_bar_for",0)?:0;undoBarEnds=state?.getLong("undo_bar_ends",0)?:0
        helpSettingsScroll=state?.getInt("help_settings_scroll",0)?:0
        helpScroll=state?.getInt("help_scroll",0)?:0
        state?.getIntArray("help_topics")?.let { helpTopics.addAll(it.toList()) }
        helpFocus=state?.getString("help_focus")
        licensesFromSettings=state?.getBoolean("licenses_from_settings",false)?:false
        settingsFocus=state?.getString("settings_focus").orEmpty()
        settingsState=SettingsSearch.State(state?.getString("settings_query").orEmpty(),state?.getInt("settings_rows_scroll",0)?:0,state?.getString("settings_return"))
        reopenAppearance=state?.getBoolean("reopen_appearance",false)?:false
        restoredLicenseScroll=state?.getInt("licenses_scroll",0)?:0
        previewScroll=state?.getInt("preview_scroll",-1)?:-1
        // On a tablet or a wide window every page stands in the middle at a width that reads well.
        root=Ui.PageFrame(this).apply { setBackgroundColor(ui.color(R.color.canvas)) }
        root.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> placeNotice() }
        home=HistoryHome(ui,::showMenu,{ client.connect(true) },::openManager,::help,::recorder,
            { command({it.setPaused(false)}) },::retryRead,{ refresh(append=true) },::diagnostics,::hideKeyboard,::preview,::rowClick,::startSelection,::showSettings)
        root.addView(home.root,FrameLayout.LayoutParams(-1,-1))
        // Everything that shows saved text lives in root; the app lock hides root as a whole.
        shell=FrameLayout(this).apply { addView(root,FrameLayout.LayoutParams(-1,-1)) };setContentView(shell)
        home.newNote={ openEditor(EntryEditor.Draft(null,"",null,filter.folder,true)) }
        // A folder named like All or Pinned is called "Folder All" in its colour sheet's title too, as a screen reader calls its chip.
        home.chooseColor={ key,label -> colorSheet.open(label,ChipColorStore(this).get(key),
            if(key==ChipColorStore.ALL || key==ChipColorStore.PINNED)null else folderSpoken(this,label)?.let { getString(R.string.chip_color_title,it) }) { ChipColorStore(this).set(key,it);home.recolor() } }
        hints=UsageHints(this);home.hintRetired=hints.learned;home.heldOnce=hints.heldOnce
        // A rotated screen stays on the Pinned or folder view it was showing.
        filter=DaemonClient.Filter(state?.getBoolean("filter_pinned",false)?:false,state?.getString("filter_folder"));home.filter=filter
        home.filterChanged={ next -> filter=next;request++;pageReads.cancel();refresh(reset=true) }
        home.selectionAction=::selectionAction
        home.adapter.selectionChanged=::selectionChanged
        // A swipe deletes where Delete works; a row is carried only in a list that shows the order as it is saved.
        home.adapter.canDelete={ client.connected() && !home.adapter.selecting }
        home.adapter.canMove={ row -> client.connected() && loadedQuery.isEmpty() && home.search.text.isEmpty() && home.adapter.selected.all { it==row.id } }
        home.adapter.deleted=::rowSwiped;home.adapter.moved=::rowMoved
        backups=Backups(this,ui,client,{ title,body -> sheet(title,body) },::notifyText) { notConnected() }
        backups.colorsChanged={ home.recolor() }
        backups.settingsChanged={ recreate() }
        backups.maxAgeDays={ latest.getInt("maxAgeDays") }
        backups.working={ text -> if(text!=null)notifyText(text,true) else if(snackbar!=null && snackbar===workingNotice)removeNotice() }
        window.insetsController?.setSystemBarsAppearance(if(light)WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
        root.setOnApplyWindowInsetsListener { _,insets ->
            val bars=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val ime=insets.getInsets(WindowInsets.Type.ime())
            root.inset(bars.left,bars.top,bars.right,maxOf(bars.bottom,ime.bottom))
            home.keyboard(ime.bottom>bars.bottom)
            insets
        }
        root.requestApplyInsets()
        home.search.setText(state?.getString("query").orEmpty());leftAt=state?.getLong("left_at",0)?:0
        loadedQuery=home.search.text.toString()
        restoredCount=state?.getInt("loaded_count",40)?.coerceIn(40,MAX_LIMIT)?:40
        if(state?.containsKey("anchor_position")==true)restoredAnchor=HistoryHome.Anchor(state.getLong("anchor_id",-1),state.getInt("anchor_position"),state.getInt("anchor_top"))
        home.clear.visibility=if(home.search.text.isEmpty())View.GONE else View.VISIBLE
        home.search.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int){}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {
                home.clear.visibility=if(s.isNullOrEmpty())View.GONE else View.VISIBLE
                // A short pause gathers a burst of typing into one read; an emptied field shows the whole list at once.
                request++;pageReads.cancel();main.removeCallbacks(searchChanged);main.postDelayed(searchChanged,if(s.isNullOrEmpty())0L else 40L)
            }
            override fun afterTextChanged(s:Editable?){}
        })
        home.search.setOnEditorActionListener { _,_,_ -> hideKeyboard();true }
        home.list.setOnItemClickListener { _,_,position,_ ->
            val index=position-home.list.headerViewsCount
            if(index in 0 until home.adapter.count)rowClick(home.adapter.getItem(index).id)
        }
        home.list.setOnItemLongClickListener { _,_,position,_ ->
            val index=position-home.list.headerViewsCount
            if(index in 0 until home.adapter.count)startSelection(home.adapter.getItem(index));true
        }
        updateCopyHint()
        when(if(openHistory)null else state?.getString("page")) {
            "help"->showHelp()
            "licenses"->showLicenses()
            "preview"->{previewId=state?.getLong("preview",-1)?:-1;pageKind="restore-preview"}
            "diagnostics"->pageKind="restore-diagnostics"
            "settings"->showSettings()
            "quick-options","widget-options"->optionPage(state?.getString("page").orEmpty())
            "backup"-> { showPage("backup",backups.page(pages,::backPage));backups.shown() }
            "editor"->state?.let { saved -> main.post { openEditor(EntryEditor.Draft(saved.getLong("editor_id",-1).takeIf { it>=0 },
                saved.getString("editor_text").orEmpty(),saved.getString("editor_title"),saved.getString("editor_folder"),saved.getBoolean("editor_pinned")),
                saved.getBoolean("editor_changed"),saved.getIntArray("editor_at")) } }
        }
        if(intent.action==ACTION_NEW_NOTE) { intent.action=null;main.post { home.newNote() } }
        if(intent.action==ACTION_RECORDER_FIX) { if(app.klipino.client.RecorderAlerts.fixAsked(this,intent))leaveAsked=android.os.SystemClock.elapsedRealtime();intent.action=null }
    }
    private val timeTick=object:Runnable { override fun run() {
        home.refreshTimes()
        // Listing drops images past "Delete after" and tells this screen if any went.
        ImageStore.io.execute { try { ImageStore.list(applicationContext) } catch(_:Exception) { } }
        main.postDelayed(this,TIME_TICK_MS)
    } }
    override fun onStart() {
        super.onStart();visible=true;applyPrivacy();checkLock();AppLock.shown();HistoryWidget.syncLock(this)
        // A search word belongs to one visit. Opened again later, the app shows the whole list and not what was looked for last
        // time. A short step out (sharing, the phone's unlock, a glance at another app) keeps the word.
        if(leftAt>0 && SystemClock.elapsedRealtime()-leftAt !in 0 until SEARCH_KEPT_MS && home.search.text.isNotEmpty())home.search.setText("")
        leftAt=0
        client.addListener(changed);client.connect(false);refresh()
        main.postDelayed(timeTick,TIME_TICK_MS)
        ImageStore.addListener(imagesChanged);loadImages()
        if(pageKind=="preview") { page?.visibility=View.INVISIBLE;preview(previewId) }
        clearExpiredViews()
    }
    override fun onPostResume() {
        super.onPostResume();main.post {
            if(reopenAppearance && pageKind=="settings") { reopenAppearance=false;appearance() }
            else if(backgroundReturn>0 && SystemClock.elapsedRealtime()-backgroundReturn<BACKGROUND_RETURN_MS) {
                backgroundReturn=0;val sheet=backgroundHelp();val shown=BackgroundSettings(this).status()
                recheckBattery { if(sheet.isShowing && BackgroundSettings(this).status()!=shown) { sheet.dismiss();backgroundHelp() } }
            }
            else { backgroundReturn=0;maybeShowPrompts() }
            if(helpBatteryVisit>0 && SystemClock.elapsedRealtime()-helpBatteryVisit<BACKGROUND_RETURN_MS && pageKind=="help")
                recheckBattery { if(pageKind=="help")setupFacts().let { if(it!=helpFacts)showHelp(facts=it) } }
            helpBatteryVisit=0
        }
    }
    override fun onNewIntent(intent:Intent) {
        super.onNewIntent(intent);setIntent(intent)
        // Typed text is never thrown away without the question Back asks: the tile and the launcher shortcut
        // leave a half-written note open instead of closing or replacing it.
        fun editing()=pageKind=="editor" && editor?.changed()==true
        // What was asked for comes first: the battery sheet doesn't open again over it.
        if(intent.action==ACTION_OPEN_HISTORY || intent.action==ACTION_NEW_NOTE || isLauncherIntent(intent))backgroundReturn=0
        if(intent.action==ACTION_OPEN_HISTORY) {
            intent.action=null
            if(!editing()) {
                dialogs.toList().forEach { it.dismiss() };menu?.dismiss()
                closePage();hideKeyboard()
            }
        }
        if(isLauncherIntent(intent)){pendingWelcome=true;main.post { maybeShowPrompts() }}
        if(intent.action==ACTION_RECORDER_FIX) {
            if(app.klipino.client.RecorderAlerts.fixAsked(this,intent)) { leaveAsked=android.os.SystemClock.elapsedRealtime();if(visible)refresh() }
            intent.action=null
        }
        if(intent.action==ACTION_NEW_NOTE) {
            intent.action=null
            main.post { if(!editing()) { dialogs.toList().forEach { it.dismiss() };home.newNote() } }
        }
    }
    /** With the app lock on, nothing of the history is on screen until the phone's own unlock succeeds. */
    private fun checkLock() {
        if(!AppLock.locked(this,settings)) { unlockScreen();return }
        if(lockCover==null) {
            hideKeyboard();menu?.dismiss();dialogs.forEach { it.hide() }
            root.visibility=View.INVISIBLE
            lockCover=ui.column().apply {
                tag="app-lock";gravity=Gravity.CENTER_HORIZONTAL;setBackgroundColor(ui.color(R.color.canvas))
                setPadding(ui.dp(32),ui.dp(32),ui.dp(32),ui.dp(32));accessibilityPaneTitle=s(R.string.locked_title)
                // The button stands in the upper part of the screen, clear of the phone's own unlock sheet, which comes up from the bottom.
                addView(View(this@MainActivity),LinearLayout.LayoutParams(0,0,1f))
                addView(ImageView(this@MainActivity).apply {
                    setImageResource(R.drawable.ic_lock);imageTintList=android.content.res.ColorStateList.valueOf(ui.muted)
                    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },LinearLayout.LayoutParams(ui.dp(40),ui.dp(40)))
                addView(ui.space(16));addView(ui.title(s(R.string.locked_title)).apply { gravity=Gravity.CENTER;isAccessibilityHeading=true })
                addView(ui.space(24));addView(ui.button(s(R.string.unlock),primary=true) { askUnlock() }.apply { minWidth=ui.dp(160) },LinearLayout.LayoutParams(-2,-2))
                addView(View(this@MainActivity),LinearLayout.LayoutParams(0,0,3f))
            }.also { shell.addView(it,FrameLayout.LayoutParams(-1,-1)) }
        }
        // Not again straight after the owner closed the sheet: the Unlock button is there for that.
        if(!AppLock.justDeclined())askUnlock()
    }
    private fun askUnlock()=AppLock.ask(this) { ok -> if(ok && !isDestroyed)unlockScreen() }
    private fun unlockScreen() {
        val cover=lockCover ?: return
        shell.removeView(cover);lockCover=null;root.visibility=View.VISIBLE
        dialogs.forEach { it.show() }
        main.post { maybeShowPrompts() }
    }
    private fun isLauncherIntent(intent:Intent?)=intent?.action==Intent.ACTION_MAIN && intent.hasCategory(Intent.CATEGORY_LAUNCHER)
    private fun applyPrivacy() {
        ScreenPrivacy.apply(this,settings);dialogs.forEach { ScreenPrivacy.apply(it.window,settings) }
    }
    override fun onStop() {
        visible=false;request++;navigation++;pageReads.cancel();client.removeListener(changed);main.removeCallbacksAndMessages(null)
        AppLock.left(isChangingConfigurations);if(!isChangingConfigurations)leftAt=SystemClock.elapsedRealtime()
        // Saved copies were on screen: the background suggestion may come on a later visit.
        if(!isChangingConfigurations && rows.isNotEmpty() && page==null && lockCover==null && !settings.backgroundDue)settings.backgroundDue=true
        // A new choice of light or dark reaches the phone once the page is off the screen, not while it is being rebuilt for that choice.
        if(!isChangingConfigurations)settings.tellNightMode()
        loadingApps=false // its queued result was just dropped with the rest
        ImageStore.removeListener(imagesChanged)
        removeNotice()
        if(pageKind=="preview") { previewScroll=findScroll(page)?.scrollY?:previewScroll;eraseEntryText(page) }
        dialogs.toList().forEach { it.dismiss() };menu?.dismiss();super.onStop()
    }
    override fun onSaveInstanceState(out:Bundle) {
        out.putString("query",home.search.text.toString());out.putString("page",pageKind);out.putLong("preview",previewId);out.putLong("left_at",leftAt)
        out.putBoolean("filter_pinned",filter.pinnedOnly);out.putString("filter_folder",filter.folder)
        if(pageKind=="preview")out.putInt("preview_scroll",if(visible)findScroll(page)?.scrollY?:previewScroll else previewScroll)
        out.putInt("loaded_count",maxOf(rows.size,restoredCount))
        out.putBoolean("pending_welcome",pendingWelcome)
        if(pageKind=="settings")out.putInt("settings_scroll",findScroll(page)?.scrollY?:0)
        out.putBoolean("help_from_settings",helpFromSettings);out.putLong("trash_token",trashToken);out.putLong("trash_generation",trashGeneration)
        out.putLong("undo_bar_for",undoBarFor);out.putLong("undo_bar_ends",undoBarEnds)
        out.putInt("help_settings_scroll",helpSettingsScroll)
        out.putInt("help_scroll",if(pageKind=="help" && page!==helpPending)findScroll(page)?.scrollY?:0 else helpScroll)
        out.putIntArray("help_topics",helpTopics.toIntArray())
        out.putString("help_focus",if(pageKind=="help" && page!==helpPending)pages.helpPlace(page)?.takeIf { it.focused }?.key else helpFocus)
        out.putBoolean("licenses_from_settings",licensesFromSettings)
        out.putString("settings_focus",settingsFocus)
        if(pageKind in setOf("settings","backup","quick-options","widget-options")) {
            out.putString("settings_query",settingsState.query);out.putInt("settings_rows_scroll",settingsState.rowsScroll);out.putString("settings_return",settingsState.returnTo)
        }
        out.putBoolean("reopen_appearance",reopenAppearance)
        if(pageKind=="licenses")out.putInt("licenses_scroll",findScroll(page)?.scrollY?:0)
        editor?.takeIf { pageKind=="editor" }?.current()?.let { draft ->
            out.putLong("editor_id",draft.id?:-1);out.putString("editor_text",draft.text);out.putString("editor_title",draft.title)
            out.putString("editor_folder",draft.folder);out.putBoolean("editor_pinned",draft.pinned)
            out.putBoolean("editor_changed",editor?.changed()==true);out.putIntArray("editor_at",editor?.cursor())
        }
        val anchor=restoredAnchor?:home.anchor()
        out.putLong("anchor_id",anchor.id);out.putInt("anchor_position",anchor.position);out.putInt("anchor_top",anchor.top)
        super.onSaveInstanceState(out)
    }
    private fun hideKeyboard() { getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(home.search.windowToken,0);home.search.clearFocus() }
    /** A large font leaves no room for the whole line: it says only how to select, the part that cannot be found by trying. */
    private fun updateCopyHint() { home.hint.text=s(if(UsageHints.shortLine(this))R.string.hold_hint else if(settings.returnAfterCopy)R.string.copy_hint else R.string.stay_hint) }
    /** "Try again" under a history that could not be read. The tap is answered either way: by the list, or by a line that says it failed again. */
    private var retrying=false
    private fun retryRead() { retrying=true;home.loading();refresh() }
    private fun refresh(append:Boolean=false,reset:Boolean=false) {
        if(rowSaves.get()>0)return
        val token=++request;val query=home.search.text.toString();val offset=if(append)rows.size else 0
        if(append && query!=loadedQuery) { refresh(reset=true);return }
        val wanted=if(focusCount>0)focusCount else if(reset || query!=loadedQuery)40 else maxOf(restoredCount,40,rows.size)
        home.more.isEnabled=false
        fun receive(result:DaemonClient.Page) {
            if(!visible || token!=request)return
            if(append && result.generation!=generation) { refresh();return }
            rows=if(append)(rows+result.rows).distinctBy { it.id } else result.rows
            loadedQuery=query
            if(retrying) { retrying=false;if(result.issue.isNotEmpty())notifyUser(R.string.retry_read_failed) }
            latest=Bundle(result.status).apply {
                if(result.issue.isNotEmpty())putString("issue",result.issue)
                putBoolean("historyReadFailed",result.issue.isNotEmpty())
                putString("operationIssue",operationIssue);putString("recoveryMessage",client.recoveryMessage);putLong("checkedAt",System.currentTimeMillis())
            }
            offline=result.offline;generation=result.generation
            syncUndo(latest)
            home.show(result,rows,recorderStateOf(latest,offline),query)
            listTotal=result.total
            if(selectAllPending) { selectAllPending=false;focusCount=0;home.adapter.selectAll() }
            if(reset){restoredAnchor=null;restoredCount=40;home.scrollTo()}
            else restoredAnchor?.let { anchor -> home.list.post { home.restore(anchor) };restoredAnchor=null }
            if(focusId>=0) {
                // "Show in timeline": the entry among the texts copied around it.
                val target=focusId;val index=rows.indexOfFirst { it.id==target };focusId=-1;focusCount=0
                if(index>=0)home.list.post { home.scrollTo(index+home.list.headerViewsCount,ui.dp(120));home.list.post { flash(target) } }
            }
            restoredCount=maxOf(40,rows.size)
            recorderContent?.let { fillRecorder(it,recorderDialog!!) }
            // Not behind the app lock, and not long after it was asked for.
            if(leaveAsked>0 && lockCover==null) {
                val asked=leaveAsked;leaveAsked=0
                if(android.os.SystemClock.elapsedRealtime()-asked<30_000)main.post { leave(situationOf(latest,offline)) }
            }
            if(pageKind=="diagnostics")diagnosticPage?.update?.invoke(latest,offline)
            if(pageKind=="settings")settingsPage?.update?.invoke(latest)
            if(pageKind=="help")setupFacts().let { if(it!=helpFacts)showHelp(facts=it) }
            when(pageKind) {
                "restore-preview"->{pageKind="";preview(previewId)}
                "restore-diagnostics"->{pageKind="";diagnostics()}
            }
            recheckEntryViews();scheduleVisibleExpiry()
            main.post { maybeShowPrompts() }
        }
        // Binder pages remain bounded to 40 items. Refresh all previously loaded pages
        // before replacing the list so observer updates do not discard the scroll anchor.
        fun read(offsetToRead:Int,accumulated:List<DaemonClient.Row>,expected:Long?) {
            client.requestPage(pageReads,query,offsetToRead,filter,if(wanted-accumulated.size>80)200 else 40) { result ->
                if(!visible || token!=request)return@requestPage
                if(expected!=null && expected!=result.generation) { refresh(reset=true);return@requestPage }
                val combined=accumulated+result.rows
                if(!append && result.issue.isEmpty() && result.rows.isNotEmpty() && combined.size<minOf(wanted,result.total))
                    read(combined.size,combined,result.generation)
                else receive(result.copy(rows=combined))
            }
        }
        read(offset,emptyList(),null)
    }
    private fun track(dialog:Dialog,dismissed:()->Unit={}):Dialog {
        val origin=currentFocus
        if(lockCover!=null)dialog.hide() // shown once the app is unlocked
        dialogs.add(dialog);dialog.setOnDismissListener {
            dialogs.remove(dialog);dismissed()
            entryDialogs.remove(dialog);scheduleVisibleExpiry()
            if(recorderDialog===dialog){recorderDialog=null;recorderContent=null}
            if(visible) {
                if(origin?.isAttachedToWindow==true && origin.isShown)origin.requestFocus()
                else if(pageKind=="settings")page?.findViewWithTag<View>(settingsFocus)?.requestFocus()
            }
        };return dialog
    }
    private fun eraseEntryText(view:View?) {
        if(view is TextView && view.tag in setOf("entry-text","preview-text")) { view.setTextIsSelectable(false);view.text="" }
        if(view is ViewGroup)(0 until view.childCount).forEach { eraseEntryText(view.getChildAt(it)) }
    }
    private fun guardEntry(dialog:Dialog,id:Long,expiry:Expiry?) {
        entryDialogs[dialog]=EntryView(id,expiry);scheduleVisibleExpiry()
    }
    private fun scheduleVisibleExpiry() {
        main.removeCallbacks(expiryCheck)
        if(!visible)return
        val expiries=rows.mapNotNull { it.expiry }+entryDialogs.values.mapNotNull { it.expiry }+
            listOfNotNull(previewExpiry.takeIf { pageKind=="preview" })
        expiries.mapNotNull { client.expiryDelay(it) }.minOrNull()?.let { main.postDelayed(expiryCheck,it) }
    }
    private fun clearExpiredViews() {
        val kept=rows.filterNot { client.expired(it.expiry) }
        if(kept.size!=rows.size) { rows=kept;home.adapter.replace(rows,loadedQuery) }
        entryDialogs.toMap().filterValues { client.expired(it.expiry) }.keys.forEach { dialog ->
            eraseEntryText(dialog.window?.decorView);dialog.dismiss()
        }
        if(pageKind=="preview" && client.expired(previewExpiry)) {
            // A sheet over the page, such as its QR code, still shows the text that just expired.
            dialogs.toList().forEach { it.dismiss() }
            eraseEntryText(page);closePage();notifyUser(R.string.entry_gone)
        }
        scheduleVisibleExpiry()
    }
    private fun recheckEntryViews() {
        if(pageKind=="preview") {
            val id=previewId
            client.getText(id) { result ->
                if(!visible || pageKind!="preview" || previewId!=id)return@getText
                if(result.text==null) {
                    fun gone() { eraseEntryText(page);closePage();notifyUser(if(result.issue.isEmpty())R.string.entry_gone else R.string.history_read_failed) }
                    // Copying a text again stores it as a new entry in place of this one: follow it instead of calling it gone.
                    val shown=if(result.issue.isEmpty())page?.findViewWithTag<TextView>("preview-text")?.text?.toString() else null
                    val newer=rows.filter { it.id>id && !it.sensitive }.sortedByDescending { it.id }.take(5).map { it.id }
                    if(shown==null || newer.isEmpty())gone() else client.getTexts(newer) { found ->
                        if(!visible || pageKind!="preview" || previewId!=id)return@getTexts
                        val next=found.firstOrNull { !it.second.sensitive && it.second.text==shown }?.first
                        if(next==null)gone() else { previewScroll=findScroll(page)?.scrollY?:-1;previewId=next;preview(next) }
                    }
                }
                else { previewExpiry=result.expiry;scheduleVisibleExpiry() }
            }
        }
        entryDialogs.toMap().forEach { (dialog,entry) -> client.getText(entry.id) { result ->
            if(!visible || !dialog.isShowing || entryDialogs[dialog]?.id!=entry.id)return@getText
            if(result.text==null) { eraseEntryText(dialog.window?.decorView);dialog.dismiss() }
            else { entryDialogs[dialog]=EntryView(entry.id,result.expiry);scheduleVisibleExpiry() }
        } }
    }
    private fun sheet(title:Int,body:(LinearLayout,Dialog)->Unit)=track(ui.sheet(s(title),body))
    private val colorSheet by lazy { ChipColorSheet(ui) { title,body -> track(ui.sheet(title,body)) } }
    private fun message(title:Int,body:Int) { confirm(title,body,R.string.ok,false,showCancel=false) {} }
    /** A change needs the recorder. Name the state it is in and offer that state's way out instead of a dead end. */
    private fun notConnected() {
        val state=situationOf(latest,offline);val way=RecorderWords.action(this,state)
        track(ui.sheet(RecorderWords.name(this,state)) { box,dialog ->
            ui.paragraph(box,s(R.string.connect_mutation))
            if(way!=null)box.addView(ui.button(way,primary=true) { dialog.dismiss();leave(state) })
            box.addView(ui.foot(ui.button(s(if(way==null)R.string.ok else R.string.cancel)) { dialog.dismiss() }))
        })
    }
    /** Takes the way out of a recorder state. It does the same wherever it is offered: on the main page, in Settings, in the Recorder sheet, in Diagnostics and from a notification. */
    private fun leave(state:Situation) {
        when(state.way) {
            WayOut.NONE->Unit
            WayOut.RESUME->command({it.setPaused(false)})
            WayOut.START,WayOut.ALLOW,WayOut.TRY_AGAIN->client.connect(true)
            WayOut.OPEN_SERVICE_APP->openManager()
            WayOut.SETUP_GUIDE->help()
            WayOut.DIAGNOSTICS->diagnostics()
        }
    }
    /**
     * Set by a sheet just before it closes to ask a question: how that sheet is opened again. The question takes it, and
     * Cancel, Back or a tap beside the question then leads back to the sheet instead of out of it.
     */
    private var cancelTo:(()->Unit)?=null
    private fun confirm(title:Int,body:Int,positive:Int,danger:Boolean=false,showCancel:Boolean=true,action:()->Unit)=confirm(title,s(body),positive,danger,showCancel,action)
    private fun confirm(title:Int,body:String,positive:Int,danger:Boolean=false,showCancel:Boolean=true,action:()->Unit)=confirm(s(title),body,positive,danger,showCancel,action)
    private fun confirm(title:String,body:String,positive:Int,danger:Boolean=false,showCancel:Boolean=true,action:()->Unit) {
        val back=cancelTo;cancelTo=null
        val box=ui.column().apply {
            setPadding(ui.dp(24),ui.dp(24),ui.dp(24),ui.dp(16));background=ui.shape(ui.color(R.color.surface),24)
            accessibilityPaneTitle=title
        }
        val dialog=Dialog(this)
        box.addView(ui.title(title).apply { isAccessibilityHeading=true });box.addView(ui.space(16));ui.paragraph(box,body)
        val actions=LinearLayout(this).apply { gravity=Gravity.END }
        if(resources.configuration.fontScale>1.3f)actions.orientation=LinearLayout.VERTICAL
        if(showCancel)actions.addView(ui.button(s(R.string.cancel)) { dialog.cancel() })
        if(back!=null)dialog.setOnCancelListener { if(visible)back() }
        actions.addView(ui.button(s(positive),danger=danger) { dialog.dismiss();action() });box.addView(ui.gaps(actions))
        val scroll=ScrollView(this).apply { addView(box) };dialog.setContentView(scroll)
        ScreenPrivacy.apply(dialog.window,settings)
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        track(dialog).show();dialog.window?.setLayout(minOf(ui.dp(400),windowManager.currentWindowMetrics.bounds.width()-ui.dp(40)),-2)
    }
    /** The recorder Undo that images cleared with the history belong to; 0 when none wait for one. */
    private var trashToken=0L
    /** The history's revision right after that clear. A status older than it knows nothing of the Undo yet. */
    private var trashGeneration=0L
    /** Moves images to the trash. An earlier image Undo ends here, and must not erase what this one holds. */
    private fun trashImages(names:List<String>?=null) { imageNotice=null;trashToken=0;ImageStore.trash(this,names) }
    private var imageNotice:View?=null
    private var workingNotice:View?=null
    private fun removeNotice() {
        // An image Undo that leaves the screen can no longer be used, so what it held is erased now.
        if(snackbar!=null && snackbar===imageNotice) { imageNotice=null;ImageStore.emptyTrash(this) }
        snackbar?.let { root.removeView(it) };snackbar=null
    }
    /** A notice floats over the part of the page that scrolls, above whatever is fixed at the bottom (a button, the action row,
     * the hint), and moves nothing. A short message is as wide as its words and sits at the end side, clear of Android's own
     * copy confirmation at the start side; a notice with actions ([wide]) spans the page. */
    private fun addNotice(notice:View,wide:Boolean=true) {
        // The width is kept under its own key: the plain tag of an Undo bar is its Undo token.
        removeNotice();snackbar=notice;notice.setTag(R.id.notice_anchor,wide)
        root.addView(notice,FrameLayout.LayoutParams(if(wide)-1 else -2,-2,Gravity.BOTTOM or Gravity.END).apply { setMargins(ui.dp(20),0,ui.dp(20),noticeLift(wide)) })
    }
    private fun noticeLift(wide:Boolean):Int {
        val host=page ?: home.root
        val anchor=host.getTag(R.id.notice_anchor) as? View
        val fixed=if(anchor!=null && anchor.isLaidOut)host.height-anchor.bottom else 0
        val lift=(if(fixed>ui.dp(12))fixed else 0)+ui.dp(8)
        // A short message also stays above the place where Android shows its own copy confirmation and clipboard notices.
        return if(wide)lift else maxOf(lift,minOf(ui.dp(132),root.height/4))
    }
    /** Called after every layout pass: the page, the selection bar or the keyboard may have changed what is fixed at the bottom. */
    private fun placeNotice() {
        val notice=snackbar ?: return
        val lift=noticeLift(notice.getTag(R.id.notice_anchor)!=false)
        if((notice.layoutParams as? FrameLayout.LayoutParams)?.bottomMargin!=lift)notice.post {
            if(snackbar===notice)(notice.layoutParams as FrameLayout.LayoutParams).let { it.bottomMargin=noticeLift(notice.getTag(R.id.notice_anchor)!=false);notice.layoutParams=it }
        }
    }
    private fun syncUndo(status:Bundle) {
        // A failed status read is not evidence that the daemon consumed Undo.
        if(client.connected() && !status.containsKey("undoToken"))return
        val next=if(client.connected())status.getLong("undoToken",0) else 0
        if(next!=undoToken) { removeNotice();undoToken=next }
        // The recorder says how long its Undo can still be used. One started by an older version does not: then only the notice's own time counts.
        undoEnds=if(next!=0L && status.containsKey("undoLeftMs"))SystemClock.elapsedRealtime()+status.getLong("undoLeftMs") else Long.MAX_VALUE
        // Images cleared with the history wait for that Undo only. Once it is gone they are erased.
        if(trashToken!=0L && client.connected() && next!=trashToken && status.getLong("generation",0)>=trashGeneration) { trashToken=0;ImageStore.emptyTrash(this) }
        if(undoToken!=0L && undoToken!=hiddenUndo && snackbar==null)showUndoNotice()
    }
    /** When the recorder's Undo ends, on the clock that counts since the phone started; unknown is "never". */
    private var undoEnds=Long.MAX_VALUE
    /**
     * One bar for every Undo: the message on the left, "Undo" and a close mark on the right, in one line.
     * A ring beside "Undo" empties as the time for it runs out: [left] milliseconds remain of [span].
     */
    private fun undoBar(message:CharSequence,detail:CharSequence?,span:Long,left:Long,undo:()->Unit,dismiss:()->Unit):LinearLayout {
        val stacked=resources.configuration.fontScale>1.3f
        val light=ui.color(R.color.canvas)
        val bar=LinearLayout(this).apply {
            orientation=if(stacked)LinearLayout.VERTICAL else LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL
            setPadding(ui.dp(16),ui.dp(4),ui.dp(4),ui.dp(4));background=ui.shape(ui.ink,14)
            accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val words=ui.column().apply {
            setPadding(0,ui.dp(10),0,ui.dp(10));addView(ui.text(message,14f).apply { setTextColor(light) })
            detail?.let { addView(ui.text(it,13f).apply { setTextColor(light);alpha=.8f }) }
        }
        bar.addView(words,if(stacked)LinearLayout.LayoutParams(-1,-2) else LinearLayout.LayoutParams(0,-2,1f))
        val actions=LinearLayout(this).apply { gravity=Gravity.CENTER_VERTICAL or Gravity.END }
        actions.addView(ui.button(s(R.string.port_undo),action=undo).apply {
            setTextColor(ui.color(R.color.inverse_accent));compoundDrawablePadding=ui.dp(8)
            setCompoundDrawablesRelative(UndoRing(light,ui.dp(20),ui.dp(2).toFloat(),span,SystemClock.elapsedRealtime()+left,ScreenPrivacy.motionEnabled(settings)),null,null,null)
        })
        actions.addView(ui.icon(R.drawable.ic_close,s(R.string.port_dismiss_notice),dismiss).apply { imageTintList=android.content.res.ColorStateList.valueOf(light) })
        bar.addView(actions,LinearLayout.LayoutParams(if(stacked)-1 else -2,-2))
        return bar
    }
    /** The deletion whose Undo bar was last put up, and when that bar's time ends (on the clock that counts since the phone started). */
    private var undoBarFor=0L
    private var undoBarEnds=0L
    private fun showUndoNotice(message:Int=R.string.deleted) {
        if(undoToken==0L)return
        val expected=undoToken
        val count=latest.getLong("undoCount",1).toInt()
        val deleted=if(count>1)resources.getQuantityString(R.plurals.deleted_count,count,count) else s(R.string.deleted)
        // The bar stays for its own time, or for what the recorder still gives the Undo if that is less (a bar shown again late).
        // A bar put up again for the same deletion (the screen turned, or the app came back) goes on with the time it had,
        // so the ring shows what is really left; a new message in the bar gets its own time to be read.
        val span=timeout(if(count>1)UNDO_MANY_MS else UNDO_MS)
        val now=SystemClock.elapsedRealtime()
        val ends=if(message==R.string.deleted && undoBarFor==expected && undoBarEnds>0)undoBarEnds else now+span
        val left=minOf(span,ends-now,undoEnds-now).coerceAtLeast(0)
        undoBarFor=expected;undoBarEnds=now+left
        val expire={ hiddenUndo=expected;trashToken=0;ImageStore.emptyTrash(this);if(client.connected())client.command({it.dismissUndo(expected)}) { } }
        // Its time ran out while the page was away: the Undo ends now, as it would have on screen.
        if(left==0L) { if(snackbar?.tag==expected)removeNotice();expire();return }
        val notice=undoBar(if(message==R.string.deleted)deleted else s(message),if(message!=R.string.deleted)deleted else null,span,left,{
            if(trashToken==expected) { trashToken=0;ImageStore.restoreTrash(this) }
            command({it.undoDelete(expected)}) { response ->
                notifyUser(if(response.getBoolean("undoAlreadyPresent"))R.string.port_already_saved else R.string.port_restored)
            }
        }) { trashToken=0;ImageStore.emptyTrash(this);command({it.dismissUndo(expected)}) }
        notice.id=R.id.delete_undo_notice;notice.tag=expected
        addNotice(notice)
        // Undo stays briefly, then the deleted text is erased for good.
        main.postDelayed({ if(snackbar===notice) { removeNotice();expire() } },left)
    }
    private val imagesChanged:()->Unit={ main.post { if(visible)loadImages() } }
    private fun loadImages() {
        ImageStrip.load(this,main,IMAGE_ROW) { items -> if(visible)home.images(items,::copyImage,::imageSheet) }
    }
    private fun copyImage(image:ImageStore.Image) {
        // Deleted or past "Delete after" since the row was drawn: say so instead of copying a link to nothing.
        if(ImageStore.find(this,image.name)==null) { notifyUser(R.string.image_gone);loadImages();return }
        try { getSystemService(ClipboardManager::class.java).setPrimaryClip(ImageStrip.clip(this,image)) }
        catch(_:Exception) { notifyUser(R.string.image_copy_failed);return }
        if(settings.returnAfterCopy)finish() else notifyText(s(R.string.image_copied))
    }
    private fun shareImage(image:ImageStore.Image) {
        // The link is made with the history key; without it the image could not be read either.
        val uri=try { ImageProvider.uri(this,image.name) } catch(_:Exception) { notifyUser(R.string.share_unavailable);return }
        val send=Intent(Intent.ACTION_SEND).setType(image.mime).putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData=ClipData.newRawUri(null,uri)
        try { startActivity(Intent.createChooser(send,null)) } catch (_:ActivityNotFoundException) { notifyUser(R.string.share_unavailable) }
    }
    private fun imageSheet(image:ImageStore.Image) {
        sheet(R.string.image) { box,dialog ->
            val picture=ImageView(this).apply {
                adjustViewBounds=true;maxHeight=ui.dp(300);scaleType=ImageView.ScaleType.FIT_CENTER
                setImageBitmap(ImageStore.thumbnail(this@MainActivity,image));contentDescription=s(R.string.image)
                background=ui.shape(ui.color(R.color.secondary_surface),12);clipToOutline=true
            }
            box.addView(picture,LinearLayout.LayoutParams(-1,-2));box.addView(ui.space(12))
            ImageStore.io.execute {
                val large=ImageStore.preview(this,image,1280)
                main.post { if(dialog.isShowing && large!=null)picture.setImageBitmap(large) }
            }
            ui.paragraph(box,relativeTime(this,image.time)+" · "+android.text.format.Formatter.formatShortFileSize(this,image.size))
            val actions=LinearLayout(this).apply { gravity=Gravity.END }
            actions.addView(ui.button(s(R.string.delete),danger=true) { dialog.dismiss();trashImages(listOf(image.name));imageUndo() })
            actions.addView(ui.button(s(R.string.share)) { dialog.dismiss();shareImage(image) })
            actions.addView(ui.button(s(R.string.copy),primary=true) { dialog.dismiss();copyImage(image) })
            box.addView(ui.gaps(actions))
        }
    }
    /** Deleted images wait until this notice goes, so a slip can be undone. */
    private fun imageUndo(message:Int=R.string.image_deleted) {
        lateinit var notice:LinearLayout
        val span=timeout(UNDO_MS)
        notice=undoBar(s(message),null,span,span,{ if(snackbar===notice) { imageNotice=null;removeNotice();ImageStore.restoreTrash(this) } }) { if(snackbar===notice)removeNotice() }
        addNotice(notice);imageNotice=notice
        main.postDelayed({ if(snackbar===notice)removeNotice() },span)
    }
    private fun imagesDialog() {
        val values=ImageStore.LIMITS;val current=ImageStore.limit(this)
        radioSheet(R.string.save_images,s(R.string.save_images_body),values.map { if(it==0)s(R.string.images_off) else getString(R.string.images_last,it) },values.indexOf(current)) { index ->
            val apply={ ImageStore.setLimit(this,values[index]);client.imagesChanged();settingsPage?.update?.invoke(latest);Unit }
            val extra=ImageStore.list(this).size-values[index]
            if(extra>0)confirm(R.string.images_trim_title,resources.getQuantityString(R.plurals.images_trim_body,extra,extra),R.string.delete,true,action=apply) else apply()
        }
    }
    private fun timeout(base:Int)=getSystemService(AccessibilityManager::class.java)
        ?.getRecommendedTimeoutMillis(base,AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS)
        ?.coerceAtLeast(base)?.toLong()?:base.toLong()
    /** A [lasting] notice says that work is under way: it stays until the result replaces it, or two minutes at most. */
    private fun notifyText(text:CharSequence,lasting:Boolean=false) {
        val notice=ui.text(text,14f).apply {
            // Dark on a light page and light on a dark one. The filled green belongs to buttons.
            setTextColor(ui.color(R.color.canvas));background=ui.shape(ui.ink,14);setPadding(ui.dp(16),ui.dp(12),ui.dp(16),ui.dp(12))
            accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        addNotice(notice,false);main.postDelayed({if(snackbar===notice)removeNotice()},if(lasting)120_000L else timeout(2200))
        workingNotice=if(lasting)notice else null
    }
    private fun notifyUser(id:Int) {
        if(undoToken!=0L && undoToken!=hiddenUndo && snackbar?.id==R.id.delete_undo_notice) { showUndoNotice(id);return }
        notifyText(s(id))
    }
    private fun putClipboard(label:String,text:String,sensitive:Boolean=false):Boolean=try {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipboardPayload.text(label,text,sensitive));true
    } catch (_:Exception) {false}
    private fun copyText(label:String,text:String,onCopied:()->Unit) {
        if(putClipboard(label,text))onCopied() else showCopyFailure(label,text,onCopied)
    }
    private fun showCopyFailure(label:String,text:String,onCopied:()->Unit) {
        sheet(R.string.copy_failed_title) { box,dialog ->
            ui.paragraph(box,s(R.string.port_copy_retry_body))
            box.addView(ui.button(s(R.string.port_retry),primary=true) {
                if(putClipboard(label,text)){dialog.dismiss();onCopied()}
            })
            box.addView(ui.button(s(R.string.view_full)) {
                dialog.dismiss()
                sheet(R.string.port_full_text) { full,d ->
                    full.addView(ui.text(text,17f).apply { setTextIsSelectable(true);isSaveEnabled=false })
                    full.addView(ui.space(16))
                    full.addView(ui.button(s(R.string.port_retry),primary=true) {
                        if(putClipboard(label,text)){d.dismiss();onCopied()}
                    })
                    full.addView(ui.button(s(R.string.cancel)){d.dismiss()})
                }
            })
            box.addView(ui.button(s(R.string.cancel)){dialog.dismiss()})
        }
    }
    private fun rowClick(id:Long) { if(home.adapter.selecting)home.adapter.toggle(id) else { hints.tapped();home.hintRetired=hints.learned;copyEntry(id) } }
    private fun copyEntry(id:Long) {
        val token=++navigation
        // Short texts arrive whole with the list: copy at once, without asking the recorder again.
        rows.firstOrNull { it.id==id && it.complete && !it.sensitive && !client.expired(it.expiry) }?.let { row ->
            // The system clipboard call can take ~20 ms; keep it off the main thread so the tap answers at once.
            val label=s(R.string.app_name)
            clipboardWriter.execute {
                val ok=putClipboard(label,row.preview)
                main.post { if(!isDestroyed) { if(ok)copied(id) else historyCopyFailure(id,row.expiry) } }
            }
            return
        }
        client.getText(id) { result ->
            if(!visible || isFinishing || isDestroyed || token!=navigation)return@getText
            if(result.issue.isNotEmpty()){operationIssue=result.issue;notifyUser(R.string.history_read_failed);refresh();return@getText}
            operationIssue=""
            val text=result.text
            if(text==null || client.expired(result.expiry)){notifyUser(R.string.entry_gone);closePage();refresh();return@getText}
            val label=s(R.string.app_name)
            clipboardWriter.execute {
                val ok=putClipboard(label,text,result.sensitive)
                main.post { if(!isDestroyed) { if(ok)copied(id) else historyCopyFailure(id,result.expiry) } }
            }
        }
    }
    private fun copyPart(value:String) {
        if(!putClipboard(s(R.string.app_name),value))notifyUser(R.string.copy_failed_title)
        else if(settings.returnAfterCopy)finish() else notifyUser(R.string.copied)
    }
    private fun copied(id:Long) {
        if(settings.returnAfterCopy)finish() else { notifyUser(R.string.copied);flash(id) }
    }
    private fun flash(id:Long) {
        val index=rows.indexOfFirst { it.id==id }+home.list.headerViewsCount-home.list.firstVisiblePosition
        val row=home.list.getChildAt(index) ?: return
        home.adapter.flash(row)
    }
    private fun historyCopyFailure(id:Long,expiry:Expiry?) {
        val failed=sheet(R.string.copy_failed_title) { box,dialog ->
            ui.paragraph(box,s(R.string.port_copy_retry_body))
            box.addView(ui.button(s(R.string.port_retry),primary=true){dialog.dismiss();copyEntry(id)})
            box.addView(ui.button(s(R.string.view_full)) {
                dialog.dismiss()
                client.getText(id) { result ->
                    if(!visible)return@getText
                    val text=result.text
                    if(text==null || client.expired(result.expiry)) { notifyUser(R.string.entry_gone);refresh();return@getText }
                    val full=sheet(R.string.port_full_text) { content,d ->
                        content.addView(ui.text(text,17f).apply {
                            tag="entry-text";setTextIsSelectable(true);isSaveEnabled=false
                            ClipboardPayload.protectSelection(this,client,id){notifyUser(R.string.entry_gone);refresh()}
                        })
                        content.addView(ui.space(16))
                        content.addView(ui.button(s(R.string.port_retry),primary=true){d.dismiss();copyEntry(id)})
                        content.addView(ui.button(s(R.string.cancel)){d.dismiss()})
                    }
                    guardEntry(full,id,result.expiry)
                }
            })
            box.addView(ui.button(s(R.string.cancel)){dialog.dismiss()})
        }
        guardEntry(failed,id,expiry)
    }
    private fun command(action:(IClipboardDaemon)->Bundle,after:((Bundle)->Unit)?=null) {
        commandFor(R.string.operation_failed,R.string.operation_body,action,after)
    }
    private fun commandFor(failureTitle:Int,failureBody:Int,action:(IClipboardDaemon)->Bundle,after:((Bundle)->Unit)?=null) {
        if(!client.connected()){notConnected();return}
        val token=navigation
        client.command(action) { response ->
            if(!visible || isFinishing || isDestroyed)return@command
            if(!response.getBoolean("ok")) {
                operationIssue=response.getString("issue","OPERATION_FAILED")
                if(operationIssue=="ENTRY_MISSING") { if(token==navigation)notifyUser(R.string.entry_gone) }
                else if(operationIssue=="UNDO_NOT_AVAILABLE") { if(token==navigation)notifyUser(R.string.port_undo_unavailable) }
                else if(operationIssue=="UNDO_HISTORY_FULL" && token==navigation)sheet(R.string.port_undo_full_title) { box,dialog ->
                    ui.paragraph(box,s(R.string.port_undo_full_body))
                    box.addView(ui.button(s(R.string.history_limit),primary=true){dialog.dismiss();showSettings();limitDialog()})
                    box.addView(ui.foot(ui.button(s(R.string.done)){dialog.dismiss()}))
                }
                // Nothing pinned is ever removed to make room, so past the ceiling the recorder refuses and says why.
                else if(operationIssue=="HISTORY_STORAGE_FULL") { if(token==navigation)sheet(R.string.pinned_full_title) { box,dialog ->
                    ui.paragraph(box,getString(R.string.pinned_full_body,PINNED_BYTES_CEILING shr 20))
                    box.addView(ui.foot(ui.button(s(R.string.done)){dialog.dismiss()}))
                } }
                // An edit, copy or merge that would cost an item being kept, or a copy that can't be an item of its own, saved nothing.
                else if(operationIssue=="EDIT_NO_ROOM" || operationIssue=="NOTE_NO_ROOM") { if(token==navigation)sheet(R.string.port_undo_full_title) { box,dialog ->
                    ui.paragraph(box,s(R.string.no_room_kept))
                    box.addView(ui.foot(ui.button(s(R.string.done)){dialog.dismiss()}))
                } }
                else if(operationIssue=="NOTE_TEXT_SAVED") { if(token==navigation)notifyUser(R.string.text_already_saved) }
                else if(token==navigation)sheet(failureTitle) { box,dialog ->
                ui.paragraph(box,s(failureBody))
                box.addView(ui.button(s(R.string.view_diagnostics)){dialog.dismiss();diagnostics()})
                box.addView(ui.foot(ui.button(s(R.string.done)){dialog.dismiss()}))
                }
            }
            else {operationIssue="";latest=response;syncUndo(response);if(token==navigation)after?.invoke(response)}
            refresh()
        }
    }
    private fun delete(id:Long) { commandFor(R.string.port_delete_failed,R.string.port_delete_failed_body,{it.deleteEntry(id)}) { closePage();notifyUser(R.string.deleted) } }
    /**
     * Row gestures the recorder has not answered yet. The list already shows their result, so until the answer is in
     * it is not read again: a page from before the change would put the row back for a moment. The answer is followed by a read.
     */
    private val rowSaves=java.util.concurrent.atomic.AtomicInteger()
    /** Counts one more gesture as unanswered until what this returns is called; calling it again changes nothing. */
    private fun rowSave():()->Unit { val open=java.util.concurrent.atomic.AtomicBoolean(true);rowSaves.incrementAndGet();return { if(open.getAndSet(false))rowSaves.decrementAndGet() } }
    /** A row was swiped away: it leaves the list at once, then the usual delete runs, with its Undo. */
    private fun rowSwiped(row:DaemonClient.Row) {
        if(!client.connected()) { notConnected();return }
        rows=rows.filterNot { it.id==row.id };home.adapter.replace(rows,loadedQuery)
        request++;pageReads.cancel()
        val answered=rowSave()
        commandFor(R.string.port_delete_failed,R.string.port_delete_failed_body,{ try { it.deleteEntry(row.id) } finally { answered() } }) { notifyUser(R.string.deleted) }
        // The recorder went away at this very moment and nothing was sent: the list shows what is saved again.
        if(!client.connected()) { answered();refresh() }
    }
    /** A row was carried to the place of another. The list already shows the new order; the recorder saves it and the next read confirms it. */
    private fun rowMoved(id:Long,target:Long) {
        rows=home.adapter.shown();request++;pageReads.cancel()
        if(!client.connected()) { refresh();notConnected();return }
        val flags=if(filter.pinnedOnly)1 else 0;val folder=filter.folder
        val answered=rowSave()
        // A recorder that was started by an older version does not know this command and answers nothing.
        client.command({ it.moveEntry(id,target,flags,folder) ?: Bundle() }) { result ->
            answered()
            if(!visible)return@command
            if(!result.getBoolean("ok")) { operationIssue=result.getString("issue","OPERATION_FAILED");notifyUser(R.string.operation_failed) } else operationIssue=""
            refresh()
        }
    }
    private fun startSelection(row:DaemonClient.Row) { hideKeyboard();hints.held();home.hintRetired=hints.learned;home.heldOnce=true;home.adapter.toggle(row.id) }
    private fun selectionChanged() {
        val chosen=home.adapter.selectedRows()
        val pinnable=chosen.filterNot { it.sensitive }
        home.selection(chosen.size,pinnable.isNotEmpty() && pinnable.all { it.pinned },chosen.isEmpty() || pinnable.isNotEmpty(),chosen.none { it.sensitive })
        if(Build.VERSION.SDK_INT>=33 && home.adapter.selecting!=selectionBackRegistered) {
            if(home.adapter.selecting)onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT,selectionBack!!)
            else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(selectionBack!!)
            selectionBackRegistered=home.adapter.selecting
        }
    }
    /** Full texts of the chosen entries, in the order they were chosen, joined by the chosen separator. */
    private fun joined(rows:List<DaemonClient.Row>,done:(String,Boolean)->Unit) {
        client.getTexts(rows.map { it.id }) { texts ->
            if(!visible)return@getTexts
            if(texts.isEmpty()) { notifyUser(R.string.entry_gone);refresh();return@getTexts }
            done(joinItems(texts.map { it.second.text!! },JoinStyle.of(settings.separator)),texts.any { it.second.sensitive })
        }
    }
    /** Shows [text] as a QR code for another device to scan. */
    private fun qrCode(text:String) {
        val code=if(text.length>QrView.MAX_BYTES || text.toByteArray().size>QrView.MAX_BYTES)null else QrCode.encode(text)
        if(code==null) { notifyUser(R.string.qr_too_long);return }
        sheet(R.string.qr_code) { box,dialog ->
            // The code shows the text: it closes with the page when the entry is deleted or runs out.
            guardEntry(dialog,previewId,previewExpiry)
            box.addView(QrView(this,code).apply { tag="qr-code";contentDescription=s(R.string.qr_description) },
                LinearLayout.LayoutParams(-2,-2).apply { gravity=Gravity.CENTER_HORIZONTAL })
            box.addView(ui.space(16))
            box.addView(ui.text(s(R.string.qr_hint),14f,true).apply { gravity=Gravity.CENTER },LinearLayout.LayoutParams(-1,-2))
        }
    }
    private fun share(text:String) {
        // Sharing back into Klipino would only save a duplicate.
        try { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,text),null)
            .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,arrayOf(ComponentName(this,ShareActivity::class.java)))) }
        catch (_:ActivityNotFoundException) { notifyUser(R.string.share_unavailable) }
    }
    private fun selectionAction(action:HistoryHome.Action,anchor:View) {
        val chosen=home.adapter.selectedRows()
        val ids=chosen.map { it.id }
        when(action) {
            HistoryHome.Action.CLOSE->home.adapter.clearSelection()
            HistoryHome.Action.ALL->if(rows.size<listTotal) { selectAllPending=true;focusCount=listTotal;refresh() } else home.adapter.selectAll()
            HistoryHome.Action.COPY->joined(chosen) { text,sensitive ->
                if(putClipboard(s(R.string.app_name),text,sensitive)) { home.adapter.clearSelection();notifyText(resources.getQuantityString(R.plurals.copied_count,ids.size,ids.size)) }
                else notifyUser(R.string.copy_failed_title)
            }
            HistoryHome.Action.PIN->{
                val pinnable=chosen.filterNot { it.sensitive }
                if(pinnable.isEmpty()) { notifyUser(R.string.sensitive_not_pinnable);return }
                val pin=!pinnable.all { it.pinned };val pinIds=pinnable.map { row -> row.id }.toLongArray()
                val apply={ command({it.setPinned(pinIds,pin)}) { home.adapter.clearSelection();notifyUser(if(pin)R.string.pinned_done else R.string.unpinned_done) } }
                if(pin)apply() else confirmUnprotect(pinIds,true,false,R.string.protect_unpin_title,R.string.unpin,apply)
            }
            HistoryHome.Action.SHARE->if(chosen.any { it.sensitive })notifyUser(R.string.sensitive_not_shareable) else joined(chosen) { text,sensitive ->
                if(sensitive)notifyUser(R.string.sensitive_not_shareable) else share(text)
            }
            HistoryHome.Action.DELETE->commandFor(R.string.port_delete_failed,R.string.port_delete_failed_body,{it.deleteEntries(ids.toLongArray())}) {
                home.adapter.clearSelection()
            }
            HistoryHome.Action.MORE->selectionMore(chosen)
        }
    }
    private fun selectionMore(chosen:List<DaemonClient.Row>) {
        val ids=chosen.map { it.id }
        sheet(R.string.selection_more_title) { box,dialog ->
            val single=chosen.singleOrNull();val sensitive=chosen.any { it.sensitive }
            if(single!=null && !single.sensitive)ui.actionRow(box,s(R.string.edit),R.drawable.ic_edit,client.connected()) { dialog.dismiss();edit(single.id) }
            ui.actionRow(box,s(R.string.move_to_folder),R.drawable.ic_folder,client.connected()) { dialog.dismiss();folderSheet(ids) }
            if(ids.size>1)ui.actionRow(box,s(R.string.merge),R.drawable.ic_merge,client.connected() && !sensitive) { dialog.dismiss();mergeSheet(chosen) }
            if(single!=null)ui.actionRow(box,s(R.string.move_to_top),R.drawable.ic_top,client.connected()) {
                dialog.dismiss();command({it.bumpEntry(single.id)}) { home.adapter.clearSelection();home.scrollTo() }
            }
            if(single!=null && single.pinned && latest.getInt("pinnedCount")>1)ui.actionRow(box,s(R.string.order_pinned),R.drawable.ic_reorder,client.connected()) {
                dialog.dismiss();home.adapter.clearSelection();orderPinned()
            }
            ui.actionRow(box,s(R.string.export_selected),R.drawable.ic_export) { dialog.dismiss();exportSheet(ids) }
            // A row that is off gets its reason, as in the list's own menu.
            if(!client.connected())ui.paragraph(box,s(R.string.connect_mutation))
            else if(ids.size>1 && sensitive)ui.paragraph(box,s(R.string.sensitive_not_mergeable))
        }
    }
    /** Every pinned item with an up and a down button. In a folder view only that folder's pinned items are listed and moved. */
    private fun orderPinned() {
        val folder=filter.folder
        sheet(R.string.order_pinned) { box,dialog ->
            val list=ui.column().apply { tag="pinned-order" };box.addView(list)
            // One move or read at a time: until the list is read again, the rows still show the places as they were.
            var busy=false
            val reads=DaemonClient.PageReads()
            val shown=ArrayList<DaemonClient.Row>();var total=0;var generation=0L
            lateinit var read:(Int,List<DaemonClient.Row>,Long?)->Unit
            fun line()=LinearLayout(this).apply {
                gravity=Gravity.CENTER_VERTICAL;minimumHeight=ui.dp(52)
                addView(ui.text("").apply { maxLines=1;ellipsize=TextUtils.TruncateAt.END },LinearLayout.LayoutParams(0,-2,1f))
                val line=this
                for(up in listOf(true,false))addView(ui.icon(if(up)R.drawable.ic_up else R.drawable.ic_down,"") {
                    val id=line.tag as? Long
                    if(busy || id==null)return@icon
                    busy=true
                    client.command({it.movePinned(id,up,folder)}) { result ->
                        if(!result.getBoolean("ok")) { operationIssue=result.getString("issue","OPERATION_FAILED");notifyUser(R.string.operation_failed) }
                        else { operationIssue="";latest=result }
                        read(shown.size,emptyList(),null)
                    }
                })
                // 8 dp between the two arrows, so a thumb does not press both.
                ui.gaps(this)
            }
            // Rows are kept and only those that changed are relabelled, so a screen reader keeps its place.
            fun show(rows:List<DaemonClient.Row>,count:Int,seen:Long) {
                busy=false;generation=seen
                val resized=count!=total;total=count
                while(list.childCount>rows.size)list.removeViewAt(list.childCount-1)
                while(list.childCount<rows.size)list.addView(line())
                rows.forEachIndexed { index,row ->
                    if(!resized && index<shown.size && shown[index]==row)return@forEachIndexed
                    val line=list.getChildAt(index) as LinearLayout
                    val name=(row.title?.takeIf { it.isNotBlank() } ?: row.preview).replace('\n',' ').trim()
                    line.tag=row.id;(line.getChildAt(0) as TextView).text=name
                    fun arrow(at:Int,label:Int,enabled:Boolean)=(line.getChildAt(at) as ImageButton).apply {
                        contentDescription=getString(label,name);isEnabled=enabled;imageAlpha=if(enabled)255 else 60
                    }
                    arrow(1,R.string.move_up_item,index>0);arrow(2,R.string.move_down_item,index<count-1)
                }
                shown.clear();shown.addAll(rows)
            }
            // Reads the first [count] pinned items in pages of 200, going on from [found]; a change between two pages starts the
            // reading over. A page that cannot be read ends it with what is there.
            read={ count,found,seen ->
                busy=true
                client.requestPage(reads,"",found.size,DaemonClient.Filter(pinnedOnly=true,folder=folder),200) { page ->
                    if(!dialog.isShowing)return@requestPage
                    if(page.issue.isNotEmpty()) { if(found.size>shown.size)show(found,total,generation) else busy=false;return@requestPage }
                    if(seen!=null && page.generation!=seen) { read(count,emptyList(),null);return@requestPage }
                    val rows=found+page.rows
                    if(page.rows.isNotEmpty() && rows.size<minOf(count,page.total))read(count,rows,page.generation)
                    else show(rows,page.total,page.generation)
                }
            }
            // A long list is drawn 200 rows at a time: the next ones are read as the end of what is drawn comes near.
            // Added beside the sheet's own scroll listener, which draws its edge lines, and taken away with the sheet.
            list.post {
                val scroll=generateSequence(list.parent) { it.parent }.filterIsInstance<ScrollView>().firstOrNull() ?: return@post
                val near=ViewTreeObserver.OnScrollChangedListener {
                    val end=scroll.getChildAt(0).height-scroll.scrollY-scroll.height
                    if(!busy && shown.size<total && end<scroll.height)read(shown.size+200,shown.toList(),generation)
                }
                val observer=scroll.viewTreeObserver;observer.addOnScrollChangedListener(near)
                scroll.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(view:View) {}
                    override fun onViewDetachedFromWindow(view:View) { if(observer.isAlive)observer.removeOnScrollChangedListener(near) }
                })
            }
            read(200,emptyList(),null)
            box.addView(ui.space(12));box.addView(ui.foot(ui.button(s(R.string.done)){dialog.dismiss()}))
        }
    }
    private fun exportSheet(ids:Collection<Long>?) {
        sheet(R.string.export_heading) { box,dialog ->
            ui.actionRow(box,s(R.string.export_text)) { dialog.dismiss();backups.export(HistoryExport.Format.TEXT,ids) }
            ui.actionRow(box,s(R.string.export_csv)) { dialog.dismiss();backups.export(HistoryExport.Format.CSV,ids) }
            ui.actionRow(box,s(R.string.export_json)) { dialog.dismiss();backups.export(HistoryExport.Format.JSON,ids) }
            // A backup is not a fourth file format: it is the one file that can be restored, so it stands apart with its own line.
            box.addView(ui.space(8));box.addView(ui.divider());box.addView(ui.space(8))
            ui.actionRow(box,s(R.string.backup_create)) { dialog.dismiss();backups.backup(ids) }
            // The line belongs to the row above it: it sits close under the row's words, not under the row's 52 dp of touch height.
            box.addView(ui.text(s(R.string.backup_create_summary),13f,true),LinearLayout.LayoutParams(-1,-2).apply { topMargin=-ui.dp(10) })
        }
    }
    private fun mergeSheet(chosen:List<DaemonClient.Row>) {
        sheet(R.string.merge) { box,dialog ->
            ui.paragraph(box,s(R.string.merge_body))
            box.addView(ui.text(s(R.string.separate_with),13f,true))
            val radios=RadioGroup(this)
            SettingsPage.joinLabels.forEach { (key,label) -> radios.addView(RadioButton(this).apply {
                id=View.generateViewId();tag=key;text=s(label);textSize=16f;setTextColor(ui.ink);minimumHeight=ui.dp(52);isChecked=settings.separator==key
            }) }
            // The choice becomes the separator for later copies and shares only when Merge is pressed; Cancel leaves it as it was.
            var separator=settings.separator
            radios.setOnCheckedChangeListener { group,id -> separator=group.findViewById<RadioButton>(id).tag as String }
            box.addView(radios)
            val actions=LinearLayout(this).apply { gravity=Gravity.END }
            actions.addView(ui.button(s(R.string.cancel)) { dialog.dismiss() })
            actions.addView(ui.button(s(R.string.merge_action),primary=true) {
                settings.separator=separator;dialog.dismiss()
                joined(chosen) { text,sensitive ->
                    // The merged item is an ordinary one: it never expires and is included in exports.
                    if(sensitive) { notifyUser(R.string.sensitive_not_mergeable);return@joined }
                    if(utf8Length(text)>MAX_TEXT_BYTES) { notifyUser(R.string.note_too_long);return@joined }
                    // The originals stay, as the sheet says: the recorder saves nothing if the merged item would push one out.
                    val originals=chosen.map { it.id }.toLongArray()
                    command({it.addCopy(text,"",filter.folder,false,originals)}) { home.adapter.clearSelection();home.scrollTo();notifyUser(R.string.merged) }
                }
            })
            box.addView(ui.gaps(actions))
        }
    }
    private fun folderSheet(ids:List<Long>) {
        val folders=FolderOrder(this).arrange(latest.getStringArray("folders")?.toList().orEmpty())
        sheet(R.string.move_to_folder) { box,dialog ->
            fun move(folder:String?) {
                dialog.dismiss()
                val apply={ command({it.moveToFolder(ids.toLongArray(),folder)}) {
                    home.adapter.clearSelection()
                    notifyUser(R.string.moved)
                } }
                // Into another folder an item stays protected; out of every folder it may be past the limits.
                if(folder!=null)apply() else confirmUnprotect(ids.toLongArray(),false,true,R.string.protect_unfile_title,R.string.protect_unfile_action,apply)
            }
            folders.forEach { folder -> ChipColorStore.markRow(ui.actionRow(box,folder,R.drawable.ic_folder) { move(folder) }.apply { folderSpoken(context,folder)?.let { contentDescription=it } },folder) }
            if(folders.isNotEmpty())ui.actionRow(box,s(R.string.no_folder),R.drawable.ic_close) { move(null) }
            box.addView(ui.space(8));box.addView(ui.text(s(R.string.protect_folder_note),13f,true));box.addView(ui.space(16))
            val name=EditText(this).apply {
                hint=s(R.string.new_folder);isSingleLine=true;textSize=17f;setTextColor(ui.ink);setHintTextColor(ui.muted)
                filters=arrayOf(InputFilter.LengthFilter(MAX_FOLDER_LENGTH));inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                background=ui.field();setPadding(ui.dp(16),ui.dp(14),ui.dp(16),ui.dp(14))
            }
            box.addView(name,LinearLayout.LayoutParams(-1,-2))
            val nameNote=ui.fieldNote(name);box.addView(nameNote)
            val color=colorSheet.row(box) { cleanLabel(name.text.toString(),MAX_FOLDER_LENGTH) }
            val create:()->Unit={
                val folder=cleanLabel(name.text.toString(),MAX_FOLDER_LENGTH)
                if(folder==null) { ui.fault(nameNote,name,s(R.string.note_folder_name_missing));name.requestFocus() }
                // As in the editor, a name that differs only in capitals means the folder that is there.
                else { ChipColorStore.named(this,folder,folders,color());home.recolor();move(folders.firstOrNull { it.equals(folder,ignoreCase=true) } ?: folder) }
            }
            // The keyboard's Done key does what the button does.
            name.imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            name.setOnEditorActionListener { _,action,_ -> if(action==android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { create();true } else false }
            // The button is the main action only once there is a name to create.
            val make=ui.button(s(R.string.create_folder),tonal=true) { create() }
            name.addTextChangedListener(object:TextWatcher {
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {}
                override fun afterTextChanged(s:Editable?) { s.isNullOrBlank().let { empty -> ui.level(make,primary=!empty,tonal=empty) } }
            })
            box.addView(ui.space(4));box.addView(make)
        }
    }
    private fun edit(id:Long) {
        val token=++navigation
        client.getText(id) { result ->
            if(!visible || token!=navigation)return@getText
            val text=result.text
            if(text==null || client.expired(result.expiry)) { notifyUser(R.string.entry_gone);refresh();return@getText }
            openEditor(EntryEditor.Draft(id,text,result.title,result.folder,result.pinned))
        }
    }
    /** [changed] carries unsaved typing across a rebuilt screen, so Back still asks before discarding it. */
    private fun openEditor(draft:EntryEditor.Draft,changed:Boolean=false,at:IntArray?=null) {
        if(draft.id!=null && !client.connected()) { notConnected();return }
        val created=EntryEditor(ui,pages,draft,::backPage,changed,{ FolderOrder(this).arrange(latest.getStringArray("folders")?.toList().orEmpty()) },
            { title,body -> sheet(title,body) },colorSheet,at) { result,asCopy -> saveDraft(result,asCopy) }
        showPage("editor",created.view);editor=created
    }
    private fun saveDraft(draft:EntryEditor.Draft,asCopy:Boolean) {
        val id=draft.id
        if(id==null && !client.connected()) {
            // Without the recorder a new text waits in the encrypted inbox and is saved on reconnect.
            client.saveShared(draft.text,draft.title,draft.folder,draft.pinned) { ok -> if(visible) { if(ok) { closePage();notifyUser(R.string.saved_offline) } else notifyUser(R.string.preference_failed) } }
            return
        }
        // A copy leaves the original as it is: the recorder saves nothing if the copy would replace or push out the original.
        if(id==null || asCopy) commandFor(R.string.operation_failed,R.string.operation_body,{
            if(id==null)it.addNote(draft.text,draft.title?:"",draft.folder,draft.pinned) else it.addCopy(draft.text,draft.title?:"",draft.folder,draft.pinned,longArrayOf(id))
        }) { closePage();home.scrollTo();notifyUser(R.string.saved) }
        else {
            val opened=editor;val move=opened?.folderChanged()==true;val repin=opened?.pinChanged()==true
            // Saved with neither a pin nor a folder, the entry follows the limits again, and it or an older one may go: asked first.
            val bare=!draft.pinned && draft.folder==null
            confirmUnprotect(longArrayOf(id),bare && repin,bare && move,R.string.protect_save_title,R.string.save) { commandFor(R.string.operation_failed,R.string.operation_body,{
                // A new folder and a pin first, so the text is saved into the entry as the user organised it: only a plain entry
                // takes the protection of a sensitive copy of the same text. Unpinning and leaving the folder come last: without
                // both, the limits may delete the entry at once, as the person was told.
                val pinFirst=repin && draft.pinned;val fileFirst=move && draft.folder!=null
                val stored=if(fileFirst || pinFirst) it.entry(id) else null
                if(stored?.getBoolean("ok")==false)return@commandFor stored
                var result=if(fileFirst) it.moveToFolder(longArrayOf(id),draft.folder) else null
                if(pinFirst && result?.getBoolean("ok")!=false) result=it.setPinned(longArrayOf(id),true)
                if(result?.getBoolean("ok")!=false) result=it.editEntry(id,draft.text,draft.title)
                if(!result!!.getBoolean("ok")) {
                    // Nothing was saved, so the folder and pin go back to what they were.
                    if(pinFirst && stored?.getBoolean("pinned")==false) it.setPinned(longArrayOf(id),false)
                    if(fileFirst && stored?.getString("text")!=null) it.moveToFolder(longArrayOf(id),stored.getString("folder"))
                } else {
                    if(repin && !draft.pinned) result=it.setPinned(longArrayOf(id),false)
                    if(move && draft.folder==null && result.getBoolean("ok")) result=it.moveToFolder(longArrayOf(id),null)
                }
                result
            }) { closePage();notifyUser(R.string.saved) } }
        }
    }
    private fun showInTimeline(id:Long) {
        client.locate(id) { position ->
            if(!visible)return@locate
            if(position<0) { notifyUser(R.string.entry_gone);return@locate }
            closePage();filter=DaemonClient.Filter();home.filter=filter
            focusId=id;focusCount=maxOf(40,position+20)
            if(home.search.text.isNotEmpty())home.search.setText("") else refresh(reset=true)
        }
    }
    private fun showPage(kind:String,view:View) {
        navigation++
        if(pageKind=="help" && page!==helpPending) { helpScroll=findScroll(page)?.scrollY?:helpScroll;helpFocus=pages.helpPlace(page)?.takeIf { it.focused }?.key }
        if(kind!="diagnostics")diagnosticPage=null
        hideKeyboard();home.adapter.clearSelection();page?.let { root.removeView(it) }
        if(page==null && Build.VERSION.SDK_INT>=33)onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT,back!!)
        pageKind=kind;page=view;home.root.visibility=View.GONE;root.addView(view,FrameLayout.LayoutParams(-1,-1))
        scheduleVisibleExpiry()
        // A notice that is showing stays in front of the new page.
        snackbar?.bringToFront()
    }
    private fun closePage() {
        navigation++
        if(pageKind=="help" && page!==helpPending) { helpScroll=findScroll(page)?.scrollY?:helpScroll;helpFocus=pages.helpPlace(page)?.takeIf { it.focused }?.key }
        if(page==null){pageKind="";previewId=-1;previewScroll=-1;previewExpiry=null;return}
        page?.let { root.removeView(it) };page=null;pageKind="";previewId=-1;diagnosticPage=null;editor=null;settingsState=SettingsSearch.State()
        previewExpiry=null;previewScroll=-1;scheduleVisibleExpiry()
        helpFromSettings=false;helpSettingsScroll=0
        if(Build.VERSION.SDK_INT>=33)onBackInvokedDispatcher.unregisterOnBackInvokedCallback(back!!)
        home.root.visibility=View.VISIBLE
    }
    // API 30–32 use this fallback; API 33+ register the native predictive-back callback above.
    @android.annotation.SuppressLint("GestureBackNavigation")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        if(lockCover!=null)moveTaskToBack(true)
        else if(Build.VERSION.SDK_INT<33 && page!=null)backPage()
        else if(Build.VERSION.SDK_INT<33 && home.adapter.selecting)home.adapter.clearSelection()
        else super.onBackPressed()
    }
    private fun backPage() {
        if(lockCover!=null) { moveTaskToBack(true);return }
        when(pageKind) {
            "licenses"->if(licensesFromSettings) { licensesFromSettings=false;restoredSettingsScroll=helpSettingsScroll;showSettings() } else showHelp()
            "help"->if(helpFromSettings) {
                restoredSettingsScroll=helpSettingsScroll;helpFromSettings=false;showSettings()
            } else closePage()
            "editor"->if(editor?.changed()==true)confirm(R.string.discard_title,R.string.discard_body,R.string.discard,true) { closePage() } else closePage()
            "backup"->if(helpFromSettings) { restoredSettingsScroll=helpSettingsScroll;helpFromSettings=false;showSettings() } else closePage()
            "quick-options","widget-options"->{ restoredSettingsScroll=helpSettingsScroll;showSettings() }
            "settings"->if(settingsSearch?.back()!=true)closePage()
            else->closePage()
        }
    }
    private fun preview(id:Long) {
        val token=++navigation
        client.getText(id) { result ->
            if(!visible || isFinishing || isDestroyed || token!=navigation)return@getText
            if(result.issue.isNotEmpty()){operationIssue=result.issue;notifyUser(R.string.history_read_failed);refresh();return@getText}
            operationIssue=""
            val text=result.text
            if(text==null || client.expired(result.expiry)){if(pageKind=="preview")closePage();notifyUser(R.string.entry_gone);return@getText}
            val restoreScroll=if(previewId==id)previewScroll else -1
            previewId=id;previewScroll=-1
            previewExpiry=result.expiry
            showPage("preview",pages.page(result.title?:s(R.string.saved_text),::closePage) { content,footer ->
                val query=home.search.text.toString();val short=Ui.short(this)
                // A sensitive text says so on its page, with the time it has left. The line counts down while the page is open.
                val left=if(!result.sensitive)null else ui.text(sensitiveLeft(result.expiry),13f,true).apply {
                    tag="sensitive-left";setCompoundDrawablesRelative(getDrawable(R.drawable.ic_lock)?.mutate()?.apply { setBounds(0,0,ui.dp(14),ui.dp(14));setTint(ui.muted) },null,null,null)
                    compoundDrawablePadding=ui.dp(4);setPadding(0,ui.dp(4),0,0)
                    post(object:Runnable { override fun run() { setText(sensitiveLeft(result.expiry));if(isAttachedToWindow)postDelayed(this,10_000) } })
                }
                rows.firstOrNull { it.id==id }?.let { row ->
                    val meta=listOfNotNull(DateFormat.getDateTimeInstance(DateFormat.MEDIUM,DateFormat.SHORT).format(Date(row.time)),
                        s(R.string.pinned).takeIf { result.pinned },result.folder).joinToString(" · ")
                    content.addView(ui.text(meta,13f,true));left?.let { content.addView(it) }
                    if(query.isNotEmpty() || filter!=DaemonClient.Filter())content.addView(ui.button(s(R.string.show_in_timeline)) { showInTimeline(id) }.apply {
                        gravity=Gravity.START or Gravity.CENTER_VERTICAL;setPadding(0,ui.dp(8),ui.dp(16),ui.dp(8))
                    },LinearLayout.LayoutParams(-2,-2))
                    content.addView(ui.space(20))
                }
                if(left!=null && left.parent==null) { content.addView(left);content.addView(ui.space(20)) }
                val firstMatch=if(query.isEmpty())-1 else text.indexOf(query,ignoreCase=true)
                val full=ui.text(SearchMark.of(ui,text,query),17f).apply {
                    tag="preview-text";setTextIsSelectable(true);isSaveEnabled=false
                    ClipboardPayload.protectSelection(this,client,id){notifyUser(R.string.entry_gone);refresh()}
                }
                content.addView(full)
                full.post {
                    val scroll=findScroll(page)
                    scroll?.tag="preview-scroll"
                    if(restoreScroll>=0)scroll?.scrollTo(0,restoreScroll)
                    else if(firstMatch>=0)full.layout?.let { layout ->
                        scroll?.scrollTo(0,(full.top+layout.getLineTop(layout.getLineForOffset(firstMatch))-ui.dp(20)).coerceAtLeast(0))
                    }
                }
                // A link, address, number or code in the text can be copied on its own. Private text is not searched.
                val parts=TextParts.shortcuts(text,settings.copyParts,result.sensitive)
                if(parts.isNotEmpty()) {
                    // A quiet line over the chips says what they are for: each copies only its part, Copy copies the whole text.
                    val partsLabel=ui.text(s(R.string.copy_parts),13f,true).apply { tag="preview-parts-label" }
                    val strip=LinearLayout(this)
                    parts.forEach { part ->
                        val (icon,label)=when(part.kind) {
                            TextParts.Kind.LINK->R.drawable.ic_link to R.string.copy_part_link
                            TextParts.Kind.EMAIL->R.drawable.ic_email to R.string.copy_part_email
                            TextParts.Kind.PHONE->R.drawable.ic_phone to R.string.copy_part_phone
                            TextParts.Kind.CODE->R.drawable.ic_code to R.string.copy_part_code
                        }
                        strip.addView(ui.chip(icon,part.value,getString(label,part.value)) { copyPart(part.value) },
                            LinearLayout.LayoutParams(-2,-2).apply { marginEnd=ui.dp(8) })
                    }
                    // The strip scrolls to the edge of the screen; at rest its first chip stands on the content edge.
                    strip.setPadding(ui.dp(20),0,ui.dp(12),0)
                    val partsView=HorizontalScrollView(this).apply { tag="preview-parts";isHorizontalScrollBarEnabled=false;addView(strip) }
                    val place=LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=ui.dp(6);marginStart=-ui.dp(20);marginEnd=-ui.dp(20) }
                    // On a short window the strip stands over the text and scrolls with it, so the text keeps the height.
                    if(short) {
                        val at=content.indexOfChild(full)
                        content.addView(partsLabel,at);content.addView(partsView,at+1,place.apply { bottomMargin=ui.dp(12) })
                    } else { footer.addView(partsLabel,LinearLayout.LayoutParams(-2,-2).apply { topMargin=ui.dp(10) });footer.addView(partsView,place) }
                }
                val copyButton=ui.button(s(if(settings.returnAfterCopy)R.string.copy_return else R.string.copy),primary=true){copyEntry(id)}
                val tools=LinearLayout(this).apply { setPadding(0,ui.dp(8),0,0);gravity=Gravity.CENTER_VERTICAL }
                // On a short window Copy and the tools share one row, where it leaves each tool the 56 dp it has in a full row on a
                // narrow phone. In a window that is also narrow, as in split screen, Copy keeps its own row.
                val toolCount=(if(result.sensitive)0 else 2)+(if(settings.qrCode)1 else 0)+2
                copyButton.measure(0,0)
                // The room is the window less the system bars beside it (the page stands inside them) and the page's side margins.
                val metrics=windowManager.currentWindowMetrics
                val bars=metrics.windowInsets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val oneRow=short && copyButton.measuredWidth+ui.dp(8+56*toolCount)<=metrics.bounds.width()-bars.left-bars.right-ui.dp(40)
                if(oneRow)tools.addView(copyButton,LinearLayout.LayoutParams(-2,-2).apply { marginEnd=ui.dp(8) }) else footer.addView(copyButton)
                fun tool(icon:Int,label:Int,enabled:Boolean,danger:Boolean=false,action:()->Unit)=tools.addView(ui.tool(icon,s(label),enabled,danger,action),LinearLayout.LayoutParams(0,-2,1f))
                val connected=client.connected()
                if(!result.sensitive) {
                    tool(R.drawable.ic_edit,R.string.edit,connected) {
                        openEditor(EntryEditor.Draft(id,text,result.title,result.folder,result.pinned),at=editStart(full,findScroll(page),firstMatch,query.length))
                    }
                    tool(R.drawable.ic_pin,if(result.pinned)R.string.unpin else R.string.pin,connected) {
                        val apply={ command({it.setPinned(longArrayOf(id),!result.pinned)}) { notifyUser(if(result.pinned)R.string.unpinned_done else R.string.pinned_done);preview(id) } }
                        if(result.pinned)confirmUnprotect(longArrayOf(id),true,false,R.string.protect_unpin_title,R.string.unpin,apply) else apply()
                    }
                }
                tool(R.drawable.ic_share,R.string.share,true) { share(text) }
                if(settings.qrCode)tool(R.drawable.ic_qr,R.string.qr_code,true) { qrCode(text) }
                tool(R.drawable.ic_delete,R.string.delete,connected,true) { delete(id) }
                footer.addView(tools,LinearLayout.LayoutParams(-1,-2))
                if(!connected)footer.addView(ui.text(s(R.string.connect_mutation),13f,true))
            })
        }
    }
    /**
     * Where Edit puts the cursor, as a start and an end, coming from the page of a text: the passage the person selected
     * there; else right after the first match of the search while that is still in view; else, once they scrolled, the start
     * of the first whole line in view. Null when there is nothing to carry: the editor then opens as it always did.
     */
    private fun editStart(full:TextView,scroll:ScrollView?,match:Int,length:Int):IntArray? {
        val start=full.selectionStart;val end=full.selectionEnd
        if(start in 0 until end)return intArrayOf(start,end)
        val layout=full.layout ?: return null
        val after=intArrayOf(match+length,match+length).takeIf { match>=0 }
        if(scroll==null)return after
        // The part of the text in view, in the text's own coordinates.
        val top=scroll.scrollY-full.top-full.totalPaddingTop;val bottom=top+scroll.height
        if(after!=null) { val line=layout.getLineForOffset(match);if(layout.getLineTop(line)>=top && layout.getLineBottom(line)<=bottom)return after }
        else if(scroll.scrollY==0)return null
        val first=layout.getLineForVertical(maxOf(0,top))
        val line=if(layout.getLineTop(first)<top && first<layout.lineCount-1)first+1 else first
        return layout.getLineStart(line).let { intArrayOf(it,it) }
    }
    /** What the page of a sensitive text says about it: the time until it is deleted, where it has one. */
    private fun sensitiveLeft(expiry:Expiry?):String {
        val left=client.expiryDelay(expiry) ?: return s(if(settings.hideSensitive)R.string.sensitive_page_kept else R.string.sensitive_page)
        val minutes=((left+59_999)/60_000).toInt()
        return if(left<60_000)s(R.string.sensitive_page_soon) else resources.getQuantityString(R.plurals.sensitive_page_left,minutes,minutes)
    }
    private fun help() {
        helpFromSettings=false;helpSettingsScroll=0
        // Root and Sui setup problems open Setup help at its "Rooted phone" answer.
        val rooted=rootedHelpApplies(recorderState(client.connectionStage()),client.serviceIsSui())
        if(rooted)helpTopics.add(R.string.help_rooted)
        showHelp(if(rooted)R.string.help_rooted else null,toNextStep=!rooted)
    }
    /**
     * What Setup help can confirm now. Android 17 can hide that wireless debugging is on. Recording is confirmed by a passed
     * connection test or a copy saved since the recorder started, and the battery step by what Android reports for both apps.
     */
    private fun setupFacts():DetailPages.SetupFacts {
        val battery=BackgroundSettings(this);val helpers=battery.helpers()
        val passed=!offline && latest.getString("selfTest")=="PASS";val saved=!offline && latest.getLong("lastSaved")>0
        return DetailPages.SetupFacts(nextSetupStep(client.connectionStage(),
            android.provider.Settings.Global.getInt(contentResolver,"adb_wifi_enabled",0)==1,!offline && recordingConfirmed(latest),battery.complete(helpers)),
            situationOf(latest,offline).working,
            android.provider.Settings.Global.getInt(contentResolver,android.provider.Settings.Global.DEVELOPMENT_SETTINGS_ENABLED,0)==1,
            client.preferences.options().setupCompleted,passed,saved,battery.status(helpers))
    }
    private fun settingsHelp() {
        helpFromSettings=true;helpSettingsScroll=findScroll(page)?.scrollY?:0;showHelp()
    }
    /** Connect cannot work before Shizuku runs or while it refuses to ask: say what to do instead of doing nothing. */
    private fun connectFromHelp() {
        val stage=client.connectionStage();val blocked=client.permissionBlocked()
        client.connect(true)
        when {
            stage==ConnectionStage.MISSING->notifyUser(R.string.missing_body)
            stage==ConnectionStage.STOPPED->notifyUser(R.string.start_shizuku_first)
            blocked->notifyText(RecorderWords.text(this,R.string.denied_body))
        }
    }
    private fun showHelp(focusTopic:Int?=null,toNextStep:Boolean=false,facts:DetailPages.SetupFacts=setupFacts()) {
        // Drawn again over itself, as when the phone reports a step done: the person stays at the same part of the page, which
        // a step that folds away above it would otherwise move. A page drawn again before its place was even put back (the
        // recorder answers right after a turn of the screen) hands that place on unchanged.
        val settled=pageKind=="help" && page!==helpPending
        val redrawn=if(settled)pages.helpPlace(page) else null
        if(settled)helpScroll=findScroll(page)?.scrollY?:helpScroll
        val toNext=toNextStep || (pageKind=="help" && !settled && helpPendingNext)
        helpFacts=facts
        val view=pages.help(::backPage,::openWebsite,::openSystemSettings,::openManager,::connectFromHelp,facts,helpTopics,focusTopic) {
            helpScroll=findScroll(page)?.scrollY?:0;showLicenses()
        }
        val scroll=helpScroll
        showPage("help",view)
        if(focusTopic!=null) { helpPending=null;helpFocus=null;return }
        helpPending=view;helpPendingNext=toNext
        view.post {
            if(helpPending!==view)return@post
            helpPending=null
            val back=helpFocus;helpFocus=null
            // Opened from the welcome or home screen: start at the step to do next.
            val next=if(toNext)view.findViewWithTag<View>(DetailPages.NEXT_STEP_TAG) else null
            if(next==null && redrawn!=null)pages.restoreHelpPlace(view,redrawn)
            else {
                findScroll(view)?.scrollTo(0,if(next!=null)maxOf(0,next.top-ui.dp(16)) else scroll)
                next?.let { it.isFocusable=true;it.requestFocus() }
                // Back from another page or after a turn of the screen, accessibility focus returns to where it was.
                if(next==null && back!=null)pages.restoreHelpPlace(view,DetailPages.HelpPlace(back,0,true),scroll=false)
            }
        }
    }
    private fun showLicenses() {
        if(pageKind=="help")licensesFromSettings=false
        if(pageKind=="settings") { licensesFromSettings=true;helpSettingsScroll=findScroll(page)?.scrollY?:0 }
        val view=pages.licenses(::backPage)
        val scroll=restoredLicenseScroll;restoredLicenseScroll=0
        showPage("licenses",view);view.post { findScroll(view)?.scrollTo(0,scroll) }
    }
    private fun openWebsite(url:String) {
        try { startActivity(Intent(Intent.ACTION_VIEW,android.net.Uri.parse(url))) }
        catch (_:ActivityNotFoundException){notifyUser(R.string.browser_missing)}
    }
    private fun openSystemSettings(action:String) {
        val intent=Intent(action)
        // Developer options: scroll to and highlight Wireless debugging where Settings supports it.
        if(action==android.provider.Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)intent.putExtra(":settings:fragment_args_key","toggle_adb_wireless")
        try { startActivity(intent) }
        catch (_:ActivityNotFoundException) { try { startActivity(Intent(android.provider.Settings.ACTION_SETTINGS)) } catch (_:ActivityNotFoundException) {} }
    }
    private fun openManager() {
        chooseManager(R.string.open_manager_manually) { client.openShizuku(it) }
    }
    private fun chooseManager(failure:Int,open:(String)->Boolean) {
        val packages=client.installedManagers()
        fun launch(packageName:String) { if(!open(packageName))notifyUser(failure) }
        when(packages.size) {
            0->notifyUser(failure)
            1->launch(packages.single())
            else->sheet(R.string.choose_service_app) { box,dialog ->
                ui.paragraph(box,s(R.string.choose_service_app_body))
                packages.forEach { packageName ->
                    val label=try { packageManager.getApplicationInfo(packageName,0).loadLabel(packageManager).toString() }
                        catch (_:android.content.pm.PackageManager.NameNotFoundException) { packageName }
                    ui.preferenceRow(box,label,packageName) { dialog.dismiss();launch(packageName) }
                }
                box.addView(ui.button(s(R.string.cancel)){dialog.dismiss()})
            }
        }
    }
    private fun diagnostics() {
        val details=pages.diagnostics(latest,offline,::closePage,copy={
            copyText(s(R.string.diagnostics),pages.report(latest,offline)){notifyUser(R.string.copied)}
        },healthAction={ action ->
            when(action) {
                DetailPages.DiagnosticAction.RETRY->refresh()
                DetailPages.DiagnosticAction.TEST->connectionTest()
                DetailPages.DiagnosticAction.LEAVE->leave(situationOf(latest,offline))
            }
        })
        diagnosticPage=details;showPage("diagnostics",details.view)
    }
    private fun showMenu(anchor:View) {
        hideKeyboard()
        val box=ui.column().apply {
            setPadding(ui.dp(20),ui.dp(8),ui.dp(20),ui.dp(8));clipToPadding=false;clipChildren=false
            background=ui.shape(ui.color(R.color.surface),16,ui.color(R.color.divider))
        }
        val popup=PopupWindow(this).apply { isFocusable=true;isOutsideTouchable=true;setBackgroundDrawable(ui.shape(ui.color(R.color.surface),16));elevation=ui.dp(6).toFloat();width=ui.dp(280) }
        fun option(id:Int,enabled:Boolean=true,danger:Boolean=false,action:()->Unit) {
            ui.actionRow(box,s(id),enabled=enabled,danger=danger){popup.dismiss();action()}
        }
        option(if(latest.getBoolean("paused"))R.string.resume_recording else R.string.pause_recording,client.connected()){command({it.setPaused(!latest.getBoolean("paused"))})}
        option(R.string.settings,action=::showSettings)
        option(R.string.backup_export,action=::showBackups)
        option(R.string.diagnostics,action=::diagnostics)
        option(R.string.help_privacy,action=::help)
        box.addView(ui.divider())
        option(R.string.clear_history,client.connected(),true){confirm(R.string.clear_title,if(ImageStore.list(this).isEmpty())R.string.clear_body else R.string.clear_body_images,R.string.clear_history,true){commandFor(R.string.port_clear_failed,R.string.port_clear_failed_body,{it.clearHistory()}){ response ->
            // Images go with the history. If no text was cleared there is no recorder Undo to ride on, so they get their own.
            val images=ImageStore.list(this).isNotEmpty();trashImages()
            ImageStore.io.execute { app.klipino.client.PrivateHistory.deleteSetAside(applicationContext) }
            trashToken=if(images)response.getLong("undoToken",0) else 0;trashGeneration=response.getLong("generation",0)
            if(images && trashToken==0L)imageUndo(R.string.images_deleted) else notifyUser(R.string.cleared)
        }}}
        if(!client.connected())box.addView(ui.text(s(R.string.connect_mutation),13f,true).apply { setPadding(0,ui.dp(8),0,ui.dp(8)) })
        popup.contentView=ScrollView(this).apply { addView(box);isVerticalScrollBarEnabled=false }
        fun fit(room:Int):Int {
            popup.contentView.measure(View.MeasureSpec.makeMeasureSpec(popup.width,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(minOf(ui.dp(580),room),View.MeasureSpec.AT_MOST))
            return popup.contentView.measuredHeight
        }
        val wanted=fit(ui.dp(580))
        // On a short window the menu opens over its button to gain that room, and shows that it scrolls if it still does not fit.
        val over=if(wanted>popup.getMaxAvailableHeight(anchor))-anchor.height else 0
        popup.height=fit(popup.getMaxAvailableHeight(anchor,over))
        if(popup.height<wanted)(popup.contentView as ScrollView).apply { isVerticalScrollBarEnabled=true;isScrollbarFadingEnabled=false }
        menu=popup
        popup.showAsDropDown(anchor,0,over,Gravity.END)
    }
    private fun radioSheet(title:Int,body:String?,labels:List<String>,selected:Int,pick:(Int)->Unit) {
        sheet(title) { box,dialog ->
            body?.let { ui.paragraph(box,it) }
            val radios=RadioGroup(this)
            labels.forEachIndexed { index,label -> radios.addView(RadioButton(this).apply {
                id=View.generateViewId();tag=index;text=label;textSize=16f;setTextColor(ui.ink);minimumHeight=ui.dp(52);isChecked=index==selected
            }) }
            radios.setOnCheckedChangeListener { group,id ->
                dialog.dismiss()
                // A question the choice leads to comes back to these choices when it is cancelled.
                cancelTo={ radioSheet(title,body,labels,selected,pick) };pick(group.findViewById<RadioButton>(id).tag as Int);cancelTo=null
            }
            box.addView(radios);box.addView(ui.foot(ui.button(s(R.string.done)){dialog.dismiss()}))
        }
    }
    /**
     * Without a pin or a folder an entry follows the limits again, at once. When taking them away from [ids] would delete
     * entries now, the person is asked first and told how many. When the recorder can't count, it is asked without a number.
     */
    private fun confirmUnprotect(ids:LongArray,unpin:Boolean,unfile:Boolean,title:Int,positive:Int,action:()->Unit) {
        if((!unpin && !unfile) || !client.connected()) { action();return }
        client.protectionDeletes(ids,unpin,unfile) { count ->
            if(!visible)return@protectionDeletes
            when(count) {
                0->action()
                null->confirm(title,s(R.string.trim_body),positive,true,action=action)
                else->confirm(title,resources.getQuantityString(R.plurals.protect_delete_body,count,count),positive,true,action=action)
            }
        }
    }
    /**
     * A stricter limit deletes at once and cannot be undone, so one tap in a list must not be enough. The question says how
     * many texts ([items]) and images ([images]) go, where that is known; its [title] names the limit when that is clearer.
     */
    private fun confirmTrim(deletes:Boolean,items:Int=0,images:Int=0,title:String=s(R.string.trim_title),action:()->Unit) {
        if(!deletes) { action();return }
        val parts=listOfNotNull(if(items>0)resources.getQuantityString(R.plurals.trim_items,items,items) else null,
            if(images>0)resources.getQuantityString(R.plurals.trim_images,images,images) else null)
        val body=when(parts.size) { 2->getString(R.string.trim_body_two,parts[0],parts[1]);1->getString(R.string.trim_body_count,parts[0]);else->s(R.string.trim_body) }
        confirm(title,body,R.string.delete,true,action=action)
    }
    private fun limitDialog() {
        if(!client.connected()){notConnected();return}
        val current=latest.getInt("limit",DEFAULT_LIMIT)
        val values=(LIMIT_CHOICES+current).distinct().sorted()
        radioSheet(R.string.history_limit,s(R.string.limit_choice_body),values.map { limitLabel(this,it) },values.indexOf(current)) { index ->
            // Pinned and filed items do not count towards the limit: what goes is every other item past it.
            val over=latest.getInt("count")-latest.getInt("protectedCount",latest.getInt("pinnedCount"))-values[index]
            confirmTrim(over>0,over) {
                commandFor(R.string.port_limit_failed,R.string.port_limit_failed_body,{it.setLimit(values[index])})
            }
        }
    }
    private fun ageDialog() {
        if(!client.connected()){notConnected();return}
        val current=latest.getInt("maxAgeDays")
        val values=(AGE_CHOICES+current).distinct().sorted()
        radioSheet(R.string.delete_after,s(R.string.age_body),values.map { ageLabel(this,it) },values.indexOf(current)) { index ->
            // Asked only when a text or an image is old enough to go. A recorder that does not report its oldest entry is always asked about.
            val oldest=if(latest.containsKey("oldestUnpinned"))latest.getLong("oldestUnpinned") else 0
            val cutoff=System.currentTimeMillis()-values[index]*86_400_000L+60_000
            val images=ImageStore.list(this).count { it.time<cutoff }
            val deletes=(oldest>=0 && oldest<cutoff) || images>0
            val apply={ commandFor(R.string.port_limit_failed,R.string.port_limit_failed_body,{it.setRetention(values[index],latest.getInt("storageMb"))}) }
            if(values[index]==0 || (current!=0 && values[index]>=current) || !deletes) { apply();return@radioSheet }
            // The texts that are old enough to go are counted in the saved history before the question is asked.
            val back=cancelTo
            client.readAll { snapshot,_ ->
                if(visible) { cancelTo=back;confirmTrim(true,snapshot?.entries?.count { !it.isProtected && it.timestamp<cutoff }?:0,images,getString(R.string.age_trim_title,ageLabel(this,values[index])),apply) }
            }
        }
    }
    private fun storageDialog() {
        if(!client.connected()){notConnected();return}
        val current=latest.getInt("storageMb")
        val values=(STORAGE_CHOICES.filter { it>0 }+listOf(current).filter { it>0 }).distinct().sorted()+0
        radioSheet(R.string.storage_limit,s(R.string.retention_body),values.map { storageLabel(this,it) },values.indexOf(current)) { index ->
            val deletes=!latest.containsKey("historyBytes") || latest.getLong("historyBytes")>budgetBytes(values[index])
            val apply={ commandFor(R.string.port_limit_failed,R.string.port_limit_failed_body,{it.setRetention(latest.getInt("maxAgeDays"),values[index])}) }
            if(values[index]==0 || (current!=0 && values[index]>=current) || !deletes) { apply();return@radioSheet }
            // The recorder counts what the smaller limit takes, by the same rule it then applies. One that cannot tell is asked about without a number.
            val back=cancelTo
            client.retentionDeletes(latest.getInt("maxAgeDays"),values[index]) { count ->
                if(visible) { cancelTo=back;confirmTrim(count!=0,count?:0,action=apply) }
            }
        }
    }
    /** One list at a time: a second one, opened by a double tap, would save over the first with what it knew at the start. */
    private var loadingApps=false
    private fun excludedApps() {
        if(!client.connected()){notConnected();return}
        if(loadingApps)return
        loadingApps=true
        val current=latest.getStringArray("excludedApps")?.toSet().orEmpty()
        Thread {
            val apps=try {
                packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
                    .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
                    .filter { it.first!=packageName }.distinctBy { it.first }
                    .sortedWith(compareBy({ it.first !in current },{ it.second.lowercase() }))
            } catch (_:Exception) { emptyList() }
            // A restore can bring apps that aren't on this phone: they are listed by package name, so they can be unticked.
            val missing=(current-apps.map { it.first }.toSet()).sorted()
            main.post { loadingApps=false;if(visible)showExcluded(apps+missing.map { it to it },current,missing.toSet()) }
        }.start()
    }
    private fun showExcluded(apps:List<Pair<String,String>>,current:Set<String>,missing:Set<String>) {
        val chosen=current.toMutableSet()
        // Each tick is saved at once, so there is no Save button at the end of a long list.
        sheet(R.string.skip_apps) { box,_ ->
            ui.paragraph(box,s(R.string.skip_apps_body))
            if(latest.getString("sourceDetection")=="unavailable")ui.paragraph(box,s(R.string.skip_apps_unavailable))
            // What was skipped because no app could be named: how many, never what; only while an app is ticked, as in Settings.
            val unknownLine=ArrayList<View>()
            latest.getLong("unknownSourceSkipped").coerceIn(0,Int.MAX_VALUE.toLong()).toInt().takeIf { it>0 }?.let {
                val from=box.childCount
                ui.paragraph(box,resources.getQuantityString(R.plurals.skip_apps_unknown_skipped,it,it))
                for(i in from until box.childCount)unknownLine.add(box.getChildAt(i).apply { if(chosen.isEmpty())visibility=View.GONE })
            }
            val boxes=ArrayList<CheckBox>()
            // Ticks set here, and not by a tap, are not saved again.
            var syncing=false
            var writes=0
            // At the limit a short line under the app that was tapped says why it stays unticked.
            val limitLine=ui.text(resources.getQuantityString(R.plurals.skip_apps_limit,MAX_EXCLUDED_APPS,MAX_EXCLUDED_APPS),13f,true).apply {
                visibility=View.GONE;setPadding(ui.dp(4),0,ui.dp(4),ui.dp(8))
            }
            var limitRow:View?=null
            fun show(saved:Set<String>) {
                chosen.clear();chosen.addAll(saved);syncing=true;boxes.forEach { it.isChecked=(it.tag as String) in chosen };syncing=false
                if(chosen.size<MAX_EXCLUDED_APPS)limitLine.visibility=View.GONE
                unknownLine.forEach { it.visibility=if(chosen.isEmpty())View.GONE else View.VISIBLE }
            }
            // A phone can hold hundreds of apps: a field to find one, only when the list is long.
            if(apps.size>12)box.addView(ClipViews.search(this,main) { query ->
                // The sheet keeps its height while the list is filtered, so the field stays where it is.
                if(box.minimumHeight==0)box.minimumHeight=(box.parent as? View)?.height?:0
                val wanted=query.trim()
                boxes.forEach { it.visibility=if(wanted.isEmpty() || it.text.contains(wanted,ignoreCase=true))View.VISIBLE else View.GONE }
                // The line goes with its row.
                if(limitRow?.visibility!=View.VISIBLE)limitLine.visibility=View.GONE
            }.first)
            // Two apps can carry one name (a work copy, a second build): those rows also show what tells them apart.
            val twice=apps.groupingBy { it.second }.eachCount().filterValues { it>1 }.keys
            fun twoLines(first:String,second:String)=SpannableString("$first\n$second").apply {
                setSpan(RelativeSizeSpan(0.8f),first.length,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(ui.muted),first.length,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            apps.sortedBy { (pkg,_) -> pkg !in current }.forEach { (pkg,label) -> box.addView(CheckBox(this).apply {
                text=if(pkg in missing)twoLines(pkg,s(R.string.skip_apps_not_installed)) else if(label !in twice)label else twoLines(label,pkg)
                textSize=16f;setTextColor(ui.ink);minimumHeight=ui.dp(52);isChecked=pkg in chosen;tag=pkg
                setOnCheckedChangeListener { view,value ->
                    if(syncing)return@setOnCheckedChangeListener
                    // The recorder keeps up to its limit: one more is not ticked, so no app looks skipped that is not.
                    if(value && chosen.size>=MAX_EXCLUDED_APPS) {
                        syncing=true;view.isChecked=false;syncing=false
                        (limitLine.parent as? ViewGroup)?.removeView(limitLine);box.addView(limitLine,box.indexOfChild(view)+1);limitRow=view
                        limitLine.visibility=View.VISIBLE;limitLine.announceForAccessibility(limitLine.text);return@setOnCheckedChangeListener
                    }
                    if(value)chosen.add(pkg) else chosen.remove(pkg)
                    if(chosen.size<MAX_EXCLUDED_APPS)limitLine.visibility=View.GONE
                    val apps=chosen.toTypedArray();val sent=++writes
                    client.command({it.setExcludedApps(apps)}) { response ->
                        if(!visible)return@command
                        if(response.getBoolean("ok")) { latest=response;operationIssue="" }
                        else { operationIssue=response.getString("issue","OPERATION_FAILED");notifyUser(R.string.preference_failed) }
                        // After the last change the ticks show what the recorder has saved, also when a change failed.
                        if(sent==writes)response.getStringArray("excludedApps")?.let { show(it.toSet()) }
                        refresh()
                    }
                }
            }.also(boxes::add)) }
        }
    }
    private fun showBackups() {
        if(pageKind=="settings") { helpFromSettings=true;helpSettingsScroll=findScroll(page)?.scrollY?:0 } else helpFromSettings=false
        showPage("backup",backups.page(pages,::backPage));backups.shown()
    }
    @Deprecated("Deprecated in Java")
    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode:Int,resultCode:Int,data:Intent?) {
        if(!backups.onResult(requestCode,resultCode,data))super.onActivityResult(requestCode,resultCode,data)
    }
    override fun onRequestPermissionsResult(requestCode:Int,permissions:Array<out String>,results:IntArray) {
        super.onRequestPermissionsResult(requestCode,permissions,results)
        val granted=results.firstOrNull()==android.content.pm.PackageManager.PERMISSION_GRANTED
        if(requestCode==73)askingNotifications=false
        if((requestCode==72 || requestCode==73) && granted)client.refreshRecoveryNotice()
        if(requestCode!=72)return
        if(results.firstOrNull()==android.content.pm.PackageManager.PERMISSION_GRANTED)notifyUser(R.string.notifications_on)
        else {
            val intent=Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,packageName)
            try { startActivity(intent) } catch (_:Exception) { notifyUser(R.string.notifications_off) }
        }
    }
    private fun appearance() {
        sheet(R.string.appearance) { box,dialog ->
            ui.paragraph(box,s(R.string.appearance_body))
            val radios=RadioGroup(this)
            listOf(R.string.system,R.string.light,R.string.dark).forEachIndexed { index,label ->
                radios.addView(RadioButton(this).apply { id=View.generateViewId();text=s(label);textSize=16f;setTextColor(ui.ink);minimumHeight=ui.dp(52);tag=AppSettings.modes[index];isChecked=settings.appearance==tag })
            }
            radios.setOnCheckedChangeListener { group,id ->
                val mode=group.findViewById<RadioButton>(id).tag as String
                if(mode!=settings.appearance){settings.appearance=mode;reopenAppearance=true;dialog.dismiss();recreate()}
            }
            box.addView(radios);box.addView(ui.space(12));ui.paragraph(box,s(R.string.system_hint))
            box.addView(ui.foot(ui.button(s(R.string.done)){dialog.dismiss()}))
        }
    }
    private fun addTile() {
        if(Build.VERSION.SDK_INT<33){message(R.string.add_tile_menu,R.string.tile_manual_legacy);return}
        sheet(R.string.open_faster) { box,dialog ->
            ui.paragraph(box,s(R.string.tile_body))
            box.addView(ui.button(s(R.string.add_tile),primary=true) { dialog.dismiss();requestTile() })
            box.addView(ui.button(s(R.string.not_now)){dialog.dismiss()});ui.paragraph(box,s(R.string.tile_manual))
        }
    }
    private fun requestTile() {
        if(!settings.tileEnabled){notifyUser(R.string.tile_disabled_notice);return}
        if(Build.VERSION.SDK_INT<33){message(R.string.add_tile_menu,R.string.tile_manual_legacy);return}
        try {
            getSystemService(StatusBarManager::class.java).requestAddTileService(ComponentName(this,ClipboardTileService::class.java),s(R.string.tile_name),Icon.createWithResource(this,R.drawable.ic_klipino_system),mainExecutor) { result ->
                if(visible)notifyUser(if(result==StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED || result==StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED)R.string.tile_available else R.string.tile_manual)
            }
        } catch (_:Exception){message(R.string.add_tile_menu,R.string.tile_manual)}
    }
    /** Copies a short text and watches for it. Nothing is lost by it, so it runs at once; the sheet says what was copied. */
    private fun connectionTest() {
        if(!client.connected()){notConnected();return}
        val nonce="${app.klipino.core.ProbeTracker.NONCE_PREFIX}${UUID.randomUUID()}"
        command({it.armTest(nonce)}) {
            copyText(s(R.string.connection_test),nonce) {
                // Started from the sheet itself it stays open and shows the test waiting, then its result.
                if(recorderDialog?.isShowing==true)refresh() else recorder()
                main.postDelayed({if(visible)refresh()},10_500)
            }
        }
    }
    private fun recorder() {
        recorderDialog?.dismiss()
        val dialog=sheet(R.string.recorder) { box,d ->
            val body=ui.column();box.addView(body);recorderContent=body;fillRecorder(body,d)
        }
        recorderDialog=dialog
    }
    private fun findScroll(view:View?):ScrollView? {
        if(view is ScrollView)return view
        if(view is ViewGroup)for(index in 0 until view.childCount)findScroll(view.getChildAt(index))?.let { return it }
        return null
    }
    private fun showSettings() {
        val created=SettingsPage(ui,pages,settings,client).create(latest,::closePage,{ action ->
            settingsFocus=action.name
            when(action) {
                SettingsPage.Action.LIMIT->limitDialog()
                SettingsPage.Action.AGE->ageDialog()
                SettingsPage.Action.STORAGE->storageDialog()
                SettingsPage.Action.EXCLUDED->excludedApps()
                SettingsPage.Action.IMAGES->imagesDialog()
                SettingsPage.Action.BACKUP->showBackups()
                SettingsPage.Action.DUPLICATES->duplicateDialog()
                SettingsPage.Action.SENSITIVE_DURATION->sensitiveDuration()
                SettingsPage.Action.SENSITIVE_SKIP->confirm(R.string.design_skip_title,R.string.design_skip_body,R.string.design_skip_confirm,danger=true) {
                    command({it.changeSensitivePolicy(capture=false)})
                }
                SettingsPage.Action.SENSITIVE_INDEFINITE->confirm(R.string.sensitive_indefinite_title,R.string.sensitive_indefinite_body,R.string.sensitive_indefinite_confirm) {
                    command({it.changeSensitivePolicy(autoDelete=false)})
                }
                SettingsPage.Action.START->leave(client.situation(latest))
                SettingsPage.Action.STOP->confirm(R.string.stop_recording_question,R.string.stop_recorder_body,R.string.stop_recorder) {
                    client.stopRecording { result ->
                        if(!result.getBoolean("ok")) {
                            operationIssue=result.getString("issue","")
                            val unconfirmed=operationIssue=="STOP_NOT_CONFIRMED_RETRY"
                            if(visible)notifyUser(if(unconfirmed)R.string.stop_unconfirmed else R.string.preference_failed)
                            else if(unconfirmed)app.klipino.client.RecorderAlerts.stopUnconfirmed(applicationContext)
                        }
                        if(visible)refresh()
                    }
                }
                SettingsPage.Action.TILE_ADD->addTile()
                SettingsPage.Action.TILE_MODE->tileMode()
                SettingsPage.Action.COPY_PARTS->copyParts()
                SettingsPage.Action.APP_LOCK->toggleAppLock()
                SettingsPage.Action.LOCK_AFTER->choiceSheet(R.string.lock_after,listOf(R.string.lock_now,R.string.lock_1,R.string.lock_5),
                    AppSettings.lockDelays.indexOf(settings.lockAfter)) { settings.lockAfter=AppSettings.lockDelays[it] }
                SettingsPage.Action.WIDGET->optionPage("widget-options")
                SettingsPage.Action.QUICK_COPY->optionPage("quick-options")
                SettingsPage.Action.NOTIFICATION_ACTIONS->notificationActions()
                SettingsPage.Action.IMAGE_SIZE->radioSheet(R.string.custom_image_size,s(R.string.custom_image_size_body),OptionPages.sizeLabels.map(::s),AppSettings.sizes.indexOf(settings.homeImages)) {
                    settings.homeImages=AppSettings.sizes[it];settingsPage?.update?.invoke(latest);loadImages()
                }
                SettingsPage.Action.JOIN->radioSheet(R.string.join_items,s(R.string.join_items_body),SettingsPage.joinLabels.values.map(::s),SettingsPage.joinLabels.keys.indexOf(settings.separator)) {
                    settings.separator=SettingsPage.joinLabels.keys.elementAt(it);settingsPage?.update?.invoke(latest)
                }
                SettingsPage.Action.IMAGE_QUALITY->sheet(R.string.custom_image_quality) { box,dialog -> OptionPages.quality(ui,box,dialog) { settingsPage?.update?.invoke(latest) } }
                SettingsPage.Action.APPEARANCE->appearance()
                SettingsPage.Action.MOTION->motionChoice()
                SettingsPage.Action.WELCOME_FREQUENCY->welcomeFrequency()
                SettingsPage.Action.BATTERY->backgroundHelp()
                SettingsPage.Action.WELCOME->showWelcome()
                SettingsPage.Action.SUPPORT->support()
                SettingsPage.Action.GUIDE->settingsHelp()
                SettingsPage.Action.NOTIFICATIONS->requestRecoveryNotifications()
                SettingsPage.Action.CLIPBOARD_ACCESS_NOTICES->clipboardAccessNotices()
                SettingsPage.Action.UPDATES->openWebsite("https://github.com/saroo98/klipino/releases/latest")
                SettingsPage.Action.SOURCE->openWebsite("https://github.com/saroo98/klipino")
                SettingsPage.Action.LICENSES->showLicenses()
            }
        },{ issue ->
            if(issue.isNotEmpty()){operationIssue=issue;notifyUser(R.string.preference_failed)}
            applyPrivacy();updateCopyHint();refresh()
        })
        settingsPage=created;showPage("settings",created.view)
        // Each page Settings opens is built off screen for the search, the way it is built when it is opened.
        settingsSearch=SettingsSearch(ui,created.view,settingsState,listOf(
            "backup" to { backups.page(pages,::backPage) },
            "quick-options" to { OptionPages(ui,pages,settings,::radioSheet).quickCopy(::backPage,::tileMode).view },
            "widget-options" to { OptionPages(ui,pages,settings,::radioSheet).widget(::backPage) {}.view }),{ settingsState=it }) { entry ->
            settingsFocus=SettingsSearch.tag(entry.page,entry.ordinal)
            if(entry.page=="backup")showBackups() else optionPage(entry.page)
            page?.let { SettingsSearch.reveal(ui,it,entry) }
        }
        val scroll=restoredSettingsScroll;restoredSettingsScroll=0
        created.view.post {
            created.view.findViewWithTag<View>(settingsFocus)?.requestFocus()
            findScroll(created.view)?.scrollTo(0,scroll)
        }
    }
    /** The widget's and Quick copy's own pages of choices: opened from Settings, and Back leads to where Settings was left. */
    private fun optionPage(kind:String) {
        if(pageKind=="settings")helpSettingsScroll=findScroll(page)?.scrollY?:0
        val options=OptionPages(ui,pages,settings,::radioSheet)
        val created=if(kind=="widget-options")options.widget(::backPage) { HistoryWidget.update(this) } else options.quickCopy(::backPage,::tileMode)
        settingsPage=created;showPage(kind,created.view)
    }
    private fun sensitiveDuration() {
        if(!client.connected()){notConnected();return}
        val choices=listOf(1,5,15,30,60)
        sheet(R.string.sensitive_delete_after) { box,dialog ->
            ui.paragraph(box,s(R.string.sensitive_duration_body))
            val radios=RadioGroup(this)
            choices.forEach { minutes -> radios.addView(RadioButton(this).apply {
                id=View.generateViewId();tag=minutes;text=resources.getQuantityString(R.plurals.sensitive_minutes,minutes,minutes)
                textSize=16f;setTextColor(ui.ink);minimumHeight=ui.dp(52);isChecked=latest.getInt("sensitiveMinutes",5)==minutes
            }) }
            radios.setOnCheckedChangeListener { group,id ->
                val minutes=group.findViewById<RadioButton>(id).tag as Int
                dialog.dismiss();saveSensitiveDuration(minutes)
            }
            box.addView(radios)
            ui.actionRow(box,s(R.string.sensitive_custom)){dialog.dismiss();customSensitiveDuration()}
            box.addView(ui.foot(ui.button(s(R.string.done)){dialog.dismiss()}))
        }
    }
    private fun notificationActions() {
        sheet(R.string.notification_actions) { box,dialog ->
            ui.paragraph(box,s(R.string.notification_actions_body))
            val controls=linkedMapOf<NoticeButton,Switch>()
            var updating=false
            lateinit var dateFormat:Ui.PreferenceRow
            fun refresh() {
                val selected=settings.notificationActions
                updating=true
                controls.forEach { (button,control) ->
                    control.isChecked=button in selected
                    control.isEnabled=button in selected || selected.size<MAX_NOTICE_ACTIONS
                    control.isFocusable=control.isEnabled
                }
                dateFormat.summary.text=settings.notificationDatePattern
                dateFormat.view.visibility=if(NoticeButton.COPY_DATE in selected)View.VISIBLE else View.GONE
                updating=false
            }
            listOf(
                NoticeButton.PAUSE to R.string.notice_pause,
                NoticeButton.QUICK_COPY to R.string.shortcut_quick_copy,
                NoticeButton.STOP to R.string.stop_recorder,
                NoticeButton.COPY_DATE to R.string.copy_date
            ).forEach { (button,label) ->
                val control=Switch(this).apply {
                    text=s(label);textSize=16f;ui.switchRoom(this,false)
                    isChecked=button in settings.notificationActions
                    setOnCheckedChangeListener { _,value ->
                        if(updating)return@setOnCheckedChangeListener
                        val selected=updateNoticeActions(settings.notificationActions,button,value)
                        if(selected==null) { refresh();return@setOnCheckedChangeListener }
                        settings.notificationActions=selected
                        client.refreshRecoveryNotice()
                        refresh()
                    }
                }
                ui.styleSwitch(control)
                box.addView(control,LinearLayout.LayoutParams(-1,-2))
                controls[button]=control
            }
            dateFormat=ui.preferenceRow(box,s(R.string.notification_date_format),settings.notificationDatePattern) {
                notificationDateFormat { dateFormat.summary.text=settings.notificationDatePattern }
            }
            refresh()
            box.addView(ui.foot(ui.button(s(R.string.done)){dialog.dismiss()}))
        }
    }
    private fun notificationDateFormat(onSaved:()->Unit) {
        sheet(R.string.notification_date_format) { box,dialog ->
            val field=EditText(this).apply {
                isSingleLine=true;textSize=17f;setTextColor(ui.ink);setHintTextColor(ui.muted)
                setText(settings.notificationDatePattern);selectAll()
                inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                filters=arrayOf(InputFilter.LengthFilter(NotificationDateFormat.MAX_PATTERN_LENGTH))
                background=ui.field();setPadding(ui.dp(16),ui.dp(12),ui.dp(16),ui.dp(12))
            }
            box.addView(field,LinearLayout.LayoutParams(-1,-2))
            val note=ui.fieldNote(field,s(R.string.notification_date_format_body));box.addView(note);box.addView(ui.space(12))
            val actions=LinearLayout(this).apply { gravity=Gravity.END }
            actions.addView(ui.button(s(R.string.cancel)){dialog.dismiss()})
            actions.addView(ui.button(s(R.string.save),primary=true) {
                val pattern=field.text.toString()
                if(!NotificationDateFormat.isValid(pattern)) {
                    ui.fault(note,field,s(R.string.notification_date_format_invalid))
                    return@button
                }
                settings.notificationDatePattern=pattern
                settingsPage?.update?.invoke(latest)
                onSaved()
                dialog.dismiss()
            })
            box.addView(ui.gaps(actions))
        }
    }
    private fun saveSensitiveDuration(minutes:Int) {
        command({it.changeSensitivePolicy(minutes=minutes)})
    }
    private fun customSensitiveDuration() {
        sheet(R.string.sensitive_custom) { box,dialog ->
            val field=EditText(this).apply {
                inputType=InputType.TYPE_CLASS_NUMBER;textSize=18f;setTextColor(ui.ink)
                setText(java.text.NumberFormat.getIntegerInstance().apply { isGroupingUsed=false }.format(latest.getInt("sensitiveMinutes",5)));selectAll()
                contentDescription=s(R.string.sensitive_minutes_label);filters=arrayOf(InputFilter.LengthFilter(4))
                background=ui.field();setPadding(ui.dp(16),ui.dp(12),ui.dp(16),ui.dp(12))
            }
            box.addView(field,LinearLayout.LayoutParams(-1,-2))
            val note=ui.fieldNote(field,s(R.string.sensitive_custom_body));box.addView(note);box.addView(ui.space(12))
            val actions=LinearLayout(this).apply { gravity=Gravity.END }
            // Cancel leads back to the choices this page was opened from.
            actions.addView(ui.button(s(R.string.cancel)){dialog.dismiss();sensitiveDuration()})
            actions.addView(ui.button(s(R.string.save),primary=true) {
                val minutes=field.text.toString().toIntOrNull()
                if(minutes==null || minutes !in 1..1440) { ui.fault(note,field,s(R.string.sensitive_duration_invalid));return@button }
                dialog.dismiss();saveSensitiveDuration(minutes)
            });box.addView(ui.gaps(actions))
        }
    }
    private fun duplicateDialog() {
        if(!client.connected()){notConnected();return}
        sheet(R.string.duplicate_handling) { box,dialog ->
            ui.paragraph(box,s(R.string.duplicates_body))
            val radios=RadioGroup(this)
            listOf(DuplicateMode.UNIQUE_TEXT to R.string.duplicates_unique,DuplicateMode.CONSECUTIVE_ONLY to R.string.duplicates_consecutive).forEach { (mode,label) ->
                radios.addView(RadioButton(this).apply {
                    id=View.generateViewId();text=s(label);textSize=16f;setTextColor(ui.ink);minimumHeight=ui.dp(52)
                    tag=mode.value;isChecked=latest.getInt("duplicateMode")==mode.value
                })
            }
            var saving=false
            radios.setOnCheckedChangeListener { group,id ->
                if(saving)return@setOnCheckedChangeListener
                val selected=group.findViewById<RadioButton>(id).tag as Int
                saving=true
                (0 until radios.childCount).forEach { radios.getChildAt(it).isEnabled=false }
                client.command({it.setDuplicateMode(selected)}) { response ->
                    if(!visible || !dialog.isShowing)return@command
                    if(response.containsKey("duplicateMode"))latest=response
                    if(!response.getBoolean("ok")) {
                        operationIssue=response.getString("issue","OPERATION_FAILED")
                        (0 until radios.childCount).map { radios.getChildAt(it) as RadioButton }.forEach { it.isChecked=it.tag==latest.getInt("duplicateMode") }
                        notifyUser(R.string.preference_failed)
                    } else { latest=response;operationIssue="" }
                    (0 until radios.childCount).forEach { radios.getChildAt(it).isEnabled=true }
                    saving=false;refresh()
                }
            }
            box.addView(radios);box.addView(ui.foot(ui.button(s(R.string.done)){dialog.dismiss()}))
        }
    }
    private fun choiceSheet(title:Int,labels:List<Int>,selected:Int,changed:(Int)->Unit) {
        sheet(title) { box,dialog ->
            val radios=RadioGroup(this)
            labels.forEachIndexed { index,label ->
                radios.addView(RadioButton(this).apply {
                    id=View.generateViewId();tag=index;text=s(label);textSize=16f;setTextColor(ui.ink);minimumHeight=ui.dp(52);isChecked=index==selected
                })
            }
            radios.setOnCheckedChangeListener { group,id ->
                changed(group.findViewById<RadioButton>(id).tag as Int)
                dialog.window?.setWindowAnimations(if(ScreenPrivacy.motionEnabled(settings))R.style.SheetMotion else 0)
                settingsPage?.update?.invoke(latest)
            }
            box.addView(radios);box.addView(ui.foot(ui.button(s(R.string.done)){dialog.dismiss()}))
        }
    }
    /** Turning the lock on or off takes the phone's unlock, so only the owner can change it. */
    private fun toggleAppLock() {
        if(!AppLock.available(this)) {
            // No screen lock (any more): there is nothing to ask for, so the lock cannot be on.
            settings.appLock=false;settingsPage?.update?.invoke(latest);HistoryWidget.update(this)
            sheet(R.string.app_lock_setup_title) { box,dialog ->
                ui.paragraph(box,s(R.string.app_lock_setup_body))
                box.addView(ui.button(s(R.string.open_security_settings),primary=true) {
                    dialog.dismiss()
                    try { startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)) } catch (_:Exception) { notifyUser(R.string.operation_failed) }
                })
                box.addView(ui.button(s(R.string.cancel)){dialog.dismiss()})
            }
            return
        }
        AppLock.ask(this) { ok ->
            if(!ok || isDestroyed)return@ask
            settings.appLock=!settings.appLock;AppLock.unlocked()
            applyPrivacy();settingsPage?.update?.invoke(latest);HistoryWidget.update(this)
        }
    }
    private fun copyParts() {
        sheet(R.string.copy_parts) { box,dialog ->
            ui.paragraph(box,s(R.string.copy_parts_body))
            SettingsPage.partLabels.forEach { (kind,label) -> box.addView(CheckBox(this).apply {
                text=s(label);textSize=16f;setTextColor(ui.ink);minimumHeight=ui.dp(52);isChecked=kind in settings.copyParts
                setOnCheckedChangeListener { _,value ->
                    settings.copyParts=if(value)settings.copyParts+kind else settings.copyParts-kind
                    settingsPage?.update?.invoke(latest)
                }
            }) }
            box.addView(ui.foot(ui.button(s(R.string.done)){dialog.dismiss()}))
        }
    }
    private fun tileMode()=choiceSheet(R.string.html_port_tile_opens,listOf(R.string.quick_copy,R.string.open_full_history),if(settings.tileMode=="quick")0 else 1) { settings.tileMode=if(it==0)"quick" else "history" }
    private fun motionChoice()=choiceSheet(R.string.html_port_motion_preference,listOf(R.string.motion_system,R.string.html_port_motion_reduced),if(settings.motion)0 else 1) { settings.motion=it==0 }
    private fun welcomeFrequency()=choiceSheet(R.string.html_port_welcome_frequency,listOf(R.string.welcome_once,R.string.welcome_each,R.string.welcome_off),listOf("once","each","never").indexOf(settings.welcome)) { settings.welcome=listOf("once","each","never")[it] }
    private fun clipboardAccessNotices() {
        sheet(R.string.clipboard_access_notices) { box,dialog ->
            ui.paragraph(box,s(R.string.clipboard_access_notices_body))
            box.addView(ui.button(s(R.string.open_android_privacy),primary=true) {
                try { startActivity(Intent(android.provider.Settings.ACTION_PRIVACY_SETTINGS));dialog.dismiss() }
                catch (_:Exception) { dialog.dismiss();notifyUser(R.string.clipboard_access_open_failed) }
            })
            box.addView(ui.button(s(R.string.cancel)){dialog.dismiss()})
        }
    }
    private fun requestRecoveryNotifications() {
        if(Build.VERSION.SDK_INT>=33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),72)
        else {
            val intent=Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,packageName)
            try { startActivity(intent) } catch (_:Exception) { BackgroundSettings(this).open(packageName) }
        }
    }
    private fun backgroundHelp(suggestion:Boolean=false):Dialog {
        // Read once, it is not offered again by itself, however it was opened or closed. Settings keeps it.
        return track(ui.sheet(s(R.string.background_reliability)) { box,d ->
            val battery=BackgroundSettings(this)
            // What to do is in the main text colour; what the phone reports now stands apart on a surface of its own.
            ui.paragraph(box,s(R.string.background_optional),true)
            // The phone's own words for the choice: a switch that looks done while the app is still optimized, or Xiaomi's page.
            // Xiaomi's page comes first, and Android's, with its switch on Android 14, only when that one can't open.
            if(BackgroundSettings.xiaomi)ui.paragraph(box,getString(R.string.guide_battery_xiaomi,serviceAppName(this)),true)
            if(BackgroundSettings.allowBackgroundUsage)ui.paragraph(box,s(R.string.guide_battery_unrestricted),true)
            box.addView(ui.text(battery.status(),14f,true).apply {
                background=ui.shape(ui.color(R.color.secondary_surface),14);setPadding(ui.dp(16),ui.dp(12),ui.dp(16),ui.dp(12))
            },LinearLayout.LayoutParams(-1,-2));box.addView(ui.space(16))
            val autostart=battery.hasAutostart()
            if(autostart)ui.paragraph(box,s(R.string.background_autostart),true)
            if(client.recoveryMessage.isNotEmpty())ui.paragraph(box,client.recoveryMessage)
            // One filled button for the step this phone still needs, a tonal one for the other, then the rest as rows. Every phone
            // has the battery step. A phone with an Autostart list that already lets the app run in the background needs Autostart.
            val first=autostart && battery.unrestricted()
            fun batteryStep(main:Boolean)=box.addView(ui.button(s(R.string.open_app_battery),primary=main,tonal=!main) { d.dismiss();backgroundVisit(battery.open(packageName),R.string.battery_manual) })
            fun autostartStep(main:Boolean)=box.addView(ui.button(s(R.string.open_autostart),primary=main,tonal=!main) { d.dismiss();backgroundVisit(battery.openAutostart(),0) })
            if(first) { autostartStep(true);box.addView(ui.space(8));batteryStep(false) }
            else { batteryStep(true);if(autostart) { box.addView(ui.space(8));autostartStep(false) } }
            box.addView(ui.space(8))
            val other=ui.column().apply { visibility=View.GONE;clipChildren=false }
            lateinit var more:View
            fun arrow()=(more as ViewGroup).let { it.getChildAt(it.childCount-1) }
            // The arrow points down while the rows are folded away and up while they show; a screen reader says which.
            // It is mirrored on right-to-left phones, so there it turns the other way.
            val down=if(resources.configuration.layoutDirection==View.LAYOUT_DIRECTION_RTL)-90f else 90f
            more=ui.actionRow(box,s(R.string.port_battery_options),opens=true) {
                val open=other.visibility==View.GONE
                other.visibility=if(open)View.VISIBLE else View.GONE;arrow().rotation=if(open)-down else down
            }
            arrow().rotation=down
            more.accessibilityDelegate=object:View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host:View,info:android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host,info);info.className="android.widget.Button"
                    info.addAction(if(other.visibility==View.GONE)android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND
                        else android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE)
                }
                override fun performAccessibilityAction(host:View,action:Int,args:Bundle?)=
                    if(action==android.view.accessibility.AccessibilityNodeInfo.ACTION_EXPAND || action==android.view.accessibility.AccessibilityNodeInfo.ACTION_COLLAPSE) { host.performClick();true }
                    else super.performAccessibilityAction(host,action,args)
            }
            ui.actionRow(other,s(R.string.open_shizuku_battery)) { d.dismiss();chooseManager(R.string.battery_manual) { battery.open(it).also { opened -> if(opened)backgroundVisit(true,0) } } }
            ui.actionRow(other,s(R.string.battery_optimization_list)) { d.dismiss();backgroundVisit(battery.openOptimizationList(),R.string.battery_manual) }
            ui.actionRow(other,s(R.string.recovery_notification)) { d.dismiss();requestRecoveryNotifications() }
            box.addView(other)
            // Opened by the person it is closed with Done; offered by the app, with Not now.
            box.addView(ui.foot(ui.button(s(if(suggestion)R.string.not_now else R.string.done)){d.dismiss()}))
        },{ if(visible)settings.backgroundSeen=true })
    }
    /** When the sheet sent the person to a settings page, it opens again on their return, with what the phone reports then. */
    private var backgroundReturn=0L
    private fun backgroundVisit(opened:Boolean,failure:Int) {
        if(opened)backgroundReturn=SystemClock.elapsedRealtime()
        else notifyText(if(failure!=0)s(failure) else getString(R.string.guide_autostart_manual,serviceAppName(this)))
    }
    /**
     * HyperOS saves a battery choice about two seconds after the person comes back from its page, so the page that opened it
     * looks once more a little later. Nothing runs while the app is away: leaving it clears what is waiting.
     */
    private fun recheckBattery(check:()->Unit) { main.postDelayed({ if(visible)check() },BATTERY_RECHECK_MS) }
    /** When Setup help sent the person to a battery or Autostart page. */
    private var helpBatteryVisit=0L
    /** From Setup help: a battery page. The page is drawn again on return with what the phone reports then. */
    fun openBattery(helper:Boolean) {
        settings.backgroundSeen=true;helpBatteryVisit=SystemClock.elapsedRealtime()
        if(helper)chooseManager(R.string.battery_manual) { BackgroundSettings(this).open(it) }
        else if(!BackgroundSettings(this).open(packageName))notifyUser(R.string.battery_manual)
    }
    fun hasHelperApp()=client.installedManagers().isNotEmpty()
    fun showBackgroundGuide() { backgroundHelp() }
    fun openAutostart() { helpBatteryVisit=SystemClock.elapsedRealtime();if(!BackgroundSettings(this).openAutostart())notifyText(getString(R.string.guide_autostart_manual,serviceAppName(this))) }
    fun runConnectionGuideTest() { connectionTest() }
    /** Android's notification question is on its way or on screen: nothing else opens under it. */
    private var askingNotifications=false
    private fun maybeShowPrompts() {
        if(askingNotifications)return
        if(!visible || isFinishing || isDestroyed || dialogs.isNotEmpty() || menu?.isShowing==true || lockCover!=null)return
        if(pendingWelcome && page==null) {
            pendingWelcome=false
            // "First time only" is for someone who has not set up recording; an existing user is not asked to.
            if(settings.welcome=="once" && !settings.welcomeSeen && client.preferences.options().setupCompleted)settings.welcomeSeen=true
            if(settings.welcome=="each" || (settings.welcome=="once" && !settings.welcomeSeen)) { showWelcome();return }
        }
        // Alerts, the recorder notification and its Quick copy action need this on Android 13+. Asked once, as soon as
        // recording first works, also on Setup help, where the person has just allowed access: then the reason is clear,
        // and nothing is left to cover the first copy when they come back to see it.
        if(Build.VERSION.SDK_INT>=33 && client.connected() && !settings.notificationsAsked && (page==null || pageKind=="help") &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)!=android.content.pm.PackageManager.PERMISSION_GRANTED) {
            settings.notificationsAsked=true;askingNotifications=true
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),73);return
        }
        if(page!=null)return
        // Offered once, on a later visit than the one where saved copies were first on screen, so it never covers the first copy;
        // and not at all while Android already reports no battery limit on Klipino and its Shizuku app.
        if(settings.backgroundSuggestion && !settings.backgroundSeen && settings.backgroundDue && client.preferences.options().setupCompleted) {
            if(BackgroundSettings(this).complete())settings.backgroundSeen=true else backgroundHelp(true)
        }
    }
    private fun showWelcome() {
        val dialog=sheet(R.string.welcome_title) { box,d ->
            box.addView(ui.brandIdentity());box.addView(ui.space(16))
            ui.paragraph(box,s(R.string.welcome_body))
            box.addView(ui.button(s(R.string.port_welcome_setup),primary=true){settings.welcomeSeen=true;d.dismiss();help()})
            box.addView(ui.button(s(R.string.port_welcome_explore)){settings.welcomeSeen=true;d.dismiss();main.post { maybeShowPrompts() }})
        }
        dialog.setOnDismissListener {
            dialogs.remove(dialog)
            if(visible)settings.welcomeSeen=true else pendingWelcome=true
        }
    }
    private fun support() {
        sheet(R.string.support_project) { box,dialog ->
            ui.paragraph(box,s(R.string.support_optional))
            ui.actionRow(box,s(R.string.leave_feedback)) { dialog.dismiss();openWebsite("https://github.com/saroo98/klipino/issues/new") }
            ui.actionRow(box,s(R.string.star_github)) { dialog.dismiss();openWebsite("https://github.com/saroo98/klipino") }
            ui.actionRow(box,s(R.string.share_app)) {
                dialog.dismiss()
                // As with a saved text: sharing into Klipino itself is not offered.
                try { startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT,"https://github.com/saroo98/klipino"),s(R.string.share_app))
                    .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS,arrayOf(ComponentName(this,ShareActivity::class.java)))) }
                catch (_:ActivityNotFoundException) { notifyUser(R.string.share_unavailable) }
            }
        }
    }
    /** Leads with the state under its one name, what it means and its way out. What the recorder reports about itself comes after. */
    private fun fillRecorder(box:LinearLayout,dialog:Dialog) {
        box.removeAllViews()
        val state=situationOf(latest,offline)
        box.addView(ui.title(RecorderWords.name(this,state),Ui.SECTION));box.addView(ui.space(6))
        ui.paragraph(box,RecorderWords.meaning(this,state))
        RecorderWords.action(this,state)?.let { label -> box.addView(ui.button(label,primary=true){dialog.dismiss();leave(state)});box.addView(ui.space(12)) }
        if(!offline) {
            val test=latest.getString("selfTest","NOT_RUN")
            // This recorder session's last save, or the newest saved item after a restart.
            val last=latest.getLong("lastSaved").takeIf { it>0 } ?: latest.getLong("newestTime")
            pages.keyValue(box,s(R.string.last_saved),if(last<=0)s(R.string.not_yet) else relativeTime(this,last))
            pages.keyValue(box,s(R.string.connection_test),s(when(test){"PASS"->R.string.passed;"WAITING"->R.string.audit_test_waiting;"NOT_RUN"->R.string.audit_test_not_run
                "STORAGE_FAILED"->R.string.audit_test_storage_failed;else->R.string.audit_test_no_event}))
            if(latest.getLong("queueDrops")>0) {
                pages.keyValue(box,s(R.string.missed_copies),latest.getLong("queueDrops").toString())
                box.addView(ui.space(12));ui.paragraph(box,s(R.string.missed_body))
            }
            box.addView(ui.space(12))
            // A pass before this recorder session saved a copy: what is left is a real copy, as Setup help says.
            if(test=="PASS" && latest.getLong("lastSaved")<=0)ui.paragraph(box,s(R.string.guide_test_passed))
            if(test=="STORAGE_FAILED")ui.paragraph(box,s(R.string.test_storage_failed))
            if(test=="NO_CALLBACK_RECEIVED")ui.paragraph(box,s(R.string.test_failed_body))
            box.addView(ui.button(s(R.string.run_connection_test),tonal=true){connectionTest()}.apply { isEnabled=test!="WAITING" })
            box.addView(ui.text(s(R.string.test_body),13f,true).apply { setPadding(ui.dp(4),ui.dp(6),ui.dp(4),ui.dp(8)) })
        }
        box.addView(ui.button(s(R.string.view_diagnostics)){dialog.dismiss();diagnostics()})
        box.addView(ui.button(s(R.string.done)){dialog.dismiss()})
    }
}

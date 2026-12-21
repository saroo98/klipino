package app.klipino.ui

import android.app.Dialog
import android.app.KeyguardManager
import android.content.*
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.os.Bundle
import android.os.Build
import android.text.TextUtils
import android.view.*
import android.widget.*
import app.klipino.R
import app.klipino.client.DaemonClient
import app.klipino.client.ImageStore
import app.klipino.core.Expiry
import app.klipino.core.Situation
import app.klipino.core.WayOut

/** A native QS dialog: no activity/task launch or overlay permission. [openHistory] opens the app; with true the app then takes the way out of the recorder's state. */
class QuickCopyDialog(base:Context,private val openHistory:(fix:Boolean)->Unit):Dialog(
    ContextThemeWrapper(base,R.style.QuickCopyTheme).apply {
        val appearance=AppSettings(base).appearance
        if(appearance!="system")applyOverrideConfiguration(Configuration().apply {
            uiMode=if(appearance=="dark")Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        })
    }
) {
    private val client get()=(context.applicationContext as app.klipino.ClipApplication).daemon
    private lateinit var settings:AppSettings
    private val main=Handler(Looper.getMainLooper())
    private lateinit var rows:LinearLayout
    /** The pinned shortcuts over the newest texts in the plain list. Held in [rows], so whatever clears the rows clears them too. */
    private lateinit var pins:QuickPins
    private lateinit var notice:TextView
    private lateinit var search:EditText
    private lateinit var searchBox:View
    private lateinit var images:ImageStrip
    private lateinit var chips:FrameLayout
    private lateinit var stateLine:LinearLayout
    private lateinit var box:LinearLayout
    private lateinit var heading:LinearLayout
    private lateinit var close:View
    /** The chips and the recorder's line, which give way together while the keyboard is up on a short window. */
    private lateinit var extras:LinearLayout
    /** The height the hint line keeps on a tall window, so the rows do not move when its words change. */
    private var noticeHeight=0
    /** The keyboard is up and the window is short: the search field and its matches get all the room. */
    private var tight=false
    /** The keyboard is up, on any window. */
    private var keyboard=false
    private var chipKey:Any?=null
    private var filter=DaemonClient.Filter()
    private var imagesWanted=true
    /** Off in Settings: the strip never shows and the hints do not speak of images. */
    private var imagesOn=true
    private var lines=2
    private var entryHeight=0
    private var token=0L
    private var closed=false
    /** Shown, or about to be: a window Android has not attached yet counts, one it has removed does not. */
    val open get()=isShowing && !closed
    private var loading=false
    private var dirty=false
    private var copying=false
    private var copyFailure=false
    private var populatedHeight=0
    private var nextNotice:Int?=null
    private var shown=emptyList<DaemonClient.Row>()
    private var failureId=-1L
    private var failureExpiry:Expiry?=null
    private val expire=Runnable {
        rows.removeAllViews();shown=emptyList();copyFailure=false;failureId=-1;failureExpiry=null
        nextNotice=R.string.quick_missing;refresh()
    }
    private val reload=Runnable { refresh() }
    private val changed:()->Unit={
        if(copyFailure)recheckFailure()
        else if(loading)dirty=true else { main.removeCallbacks(reload);main.postDelayed(reload,120) }
    }
    private val preferences=SharedPreferences.OnSharedPreferenceChangeListener { _,_ ->
        if(closed)return@OnSharedPreferenceChangeListener
        if(!settings.tileEnabled)dismiss() else ScreenPrivacy.apply(window,settings)
    }
    /** The reasons Android gives when the user goes Home or opens Recents. */
    private val LEAVING=setOf("homekey","recentapps")
    /** The screen going off, Home and Recents all close this panel: a tile dialog otherwise stays over the launcher. */
    private val locked=object:BroadcastReceiver() { override fun onReceive(context:Context,intent:Intent) {
        if(intent.action==Intent.ACTION_SCREEN_OFF || intent.getStringExtra("reason") in LEAVING)dismiss()
    } }
    private var observing=false
    private fun trace(event:String) { if(app.klipino.BuildConfig.DEBUG)android.util.Log.d("KlipinoTileTrace","${android.os.SystemClock.uptimeMillis()} dialog $event") }
    private fun unlocked()=!context.getSystemService(KeyguardManager::class.java).isKeyguardLocked
    private fun openApp() {
        // Launch while SystemUI's dialog token is still granted.
        openHistory(false);dismiss()
    }
    /** Takes the way out of a recorder state. What needs the app's own pages is handed to it. */
    private fun leave(state:Situation) {
        when(state.way) {
            WayOut.RESUME->client.command({ it.setPaused(false) }) { }
            WayOut.START,WayOut.TRY_AGAIN->client.connect(true)
            else->{ openHistory(true);dismiss() }
        }
    }
    override fun onCreate(state:Bundle?) {
        super.onCreate(state);settings=AppSettings(context)
        lines=settings.quickLines;imagesOn=settings.quickImages!="off";imagesWanted=imagesOn
        ScreenPrivacy.apply(window,settings)
        // The shortcuts held in the rows reach the edges of the panel, as the images do.
        rows=LinearLayout(context).apply { orientation=LinearLayout.VERTICAL;clipChildren=false }
        pins=QuickPins(context,dp(20)) { copy(it) }
        // Two text lines can be slightly taller than 64dp even at the default
        // font scale. Reserve measured row space before the asynchronous read.
        val sample=entryButton("\n".repeat(lines-1),lines)
        sample.measure(View.MeasureSpec.makeMeasureSpec(dp(320),View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
        entryHeight=sample.measuredHeight
        populatedHeight=3*(sample.measuredHeight+dp(8));rows.minimumHeight=populatedHeight
        notice=label(context.getString(R.string.quick_loading),14f,true)
        val panelWidth=minOf(dp(360),context.resources.displayMetrics.widthPixels-dp(32))-dp(40)
        noticeHeight=listOf(R.string.quick_loading,R.string.quick_hint,R.string.quick_hint_images,R.string.quick_only_images,
            R.string.quick_hint_paste,R.string.quick_hint_images_paste,R.string.quick_only_images_paste).maxOf { id ->
            label(context.getString(id),14f,true).apply {
                measure(View.MeasureSpec.makeMeasureSpec(panelWidth,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED))
            }.measuredHeight
        };notice.minimumHeight=noticeHeight
        showSkeleton(sample.measuredHeight)
        window?.setBackgroundDrawableResource(android.R.color.transparent)
        // The search field uses the keyboard, but only after it is tapped. QS dialog windows are focusable.
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        window?.clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
        ClipViews.search(context,main) { refresh() }.let { (box,field) -> searchBox=box;search=field }
        if(!settings.quickSearch)searchBox.visibility=View.GONE
        val size=settings.quickSize
        lateinit var list:ScrollView
        // On small screens leave room for two saved texts below the shortcuts when possible.
        box=ClipViews.panel(context,size) {
            (list.parent as View).measuredHeight-list.measuredHeight+notice.measuredHeight+
                (if(images.visibility!=View.GONE)images.measuredHeight else 0)+(if(pins.parent!=null)pins.measuredHeight+dp(4) else 0)+2*(entryHeight+dp(8))
        }.apply {
            setPadding(dp(20),dp(16),dp(20),dp(20));clipToPadding=false;accessibilityPaneTitle=context.getString(R.string.quick_copy)
        }
        ClipViews.heading(context) { dismiss() }.let { (row,mark) -> heading=row;close=mark }
        box.addView(heading);box.addView(searchBox,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(4);bottomMargin=dp(4) })
        // An empty hint line takes no room on a short window; a message (a failure, nothing saved, no match) shows as before.
        notice.addTextChangedListener(object:android.text.TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {}
            override fun afterTextChanged(s:android.text.Editable?) { arrange() }
        })
        // The strip reaches the edges of the panel; the recorder's line under it keeps to the content edge.
        extras=LinearLayout(context).apply { orientation=LinearLayout.VERTICAL }
        box.addView(extras,LinearLayout.LayoutParams(-1,-2).apply { marginStart=-dp(20);marginEnd=-dp(20) })
        // Room is kept when the chips were there last time, so the entries do not jump when they arrive.
        chips=FrameLayout(context).apply { minimumHeight=dp(48);visibility=if(ClipViews.filtersShown && settings.quickFilters)View.INVISIBLE else View.GONE }
        // A chip is drawn 36 dp high inside a 48 dp touch area; the strip scrolls to the edges of the panel.
        extras.addView(chips,LinearLayout.LayoutParams(-1,-2))
        // A recorder that is paused, stopped or not running is named here with its way out; nothing is shown while it records.
        // The state, or the room its line took last time while the recorder is still being reached, is shown from the first frame, so the panel does not grow when the text arrives.
        stateLine=ClipViews.stateLine(context);extras.addView(stateLine,LinearLayout.LayoutParams(-1,-2).apply { marginStart=dp(20);marginEnd=dp(20) })
        ClipViews.showSituation(stateLine,client.situation(),::leave)
        // Only the entries scroll; the heading and search field stay visible.
        images=ImageStrip(context,::copyImage).apply {
            // Room is kept from the start when there are images, so the entries do not jump when they appear.
            tile=ImageStrip.side(settings.quickImages)
            setPadding(dp(20),dp(4),dp(20),dp(4));clipToPadding=false;minimumHeight=dp(tile+8)
            visibility=if(imagesOn && ImageStore.count>0 && !ClipViews.short(context))View.INVISIBLE else View.GONE
        }
        val entries=LinearLayout(context).apply {
            orientation=LinearLayout.VERTICAL;setPadding(dp(20),0,dp(20),0);clipToPadding=false
            clipChildren=false
            addView(notice);addView(images,LinearLayout.LayoutParams(-1,-2).apply { marginStart=-dp(20);marginEnd=-dp(20) });addView(rows)
        }
        list=ScrollView(context).apply { addView(entries);isVerticalScrollBarEnabled=false }
        box.addView(list,LinearLayout.LayoutParams(-1,0,1f).apply { marginStart=-dp(20);marginEnd=-dp(20) })
        setContentView(box);setCanceledOnTouchOutside(true)
        // While a search is typed on a short window, the matches are what the keyboard must not hide.
        ClipViews.onKeyboard(window!!,box) { open,now ->
            keyboard=open
            if(now!=tight) { tight=now;arrange();refresh() } else pins.compact=ClipViews.short(context) || keyboard
        }
        arrange();place()
    }
    /**
     * Folds the panel to the window. On a short window it has no title row and no hint line: the close mark ends the search
     * field and the room goes to saved texts. While the keyboard is up there too, the chips and the recorder's line give way
     * as well and each row shows one line, so at least one match stays in view under the field; all of it returns when the
     * keyboard closes. Run again when the window turns, because a panel opened just after a turn can be built before the app hears of it.
     */
    private fun arrange() {
        val short=ClipViews.short(context) && settings.quickSearch
        if(short!=(close.parent===searchBox)) { (close.parent as ViewGroup).removeView(close);(if(short)searchBox as LinearLayout else heading).addView(close,LinearLayout.LayoutParams(dp(48),dp(48))) }
        heading.visibility=if(short)View.GONE else View.VISIBLE
        notice.minimumHeight=if(short)0 else noticeHeight
        notice.visibility=if(short && notice.text.isEmpty())View.GONE else View.VISIBLE
        extras.visibility=if(tight)View.GONE else View.VISIBLE
        pins.compact=ClipViews.short(context) || keyboard
        // The keyboard is right under the panel then: the rows may run to its edge, and the field keeps only a sliver above it,
        // so a whole match fits under the field in about 100 dp, the room a landscape phone leaves above its keyboard.
        box.setPadding(dp(20),dp(if(tight)2 else 16),dp(20),if(tight)0 else dp(20))
        (searchBox.layoutParams as? LinearLayout.LayoutParams)?.let { it.topMargin=dp(if(tight)0 else 4);it.bottomMargin=dp(if(tight)0 else 4);searchBox.layoutParams=it }
    }
    private fun place() {
        window!!.apply {
            setLayout(minOf(dp(360),context.resources.displayMetrics.widthPixels-dp(32)),-2)
            ClipViews.position(this,settings.quickPosition,settings.quickSize=="tall")
            // The panel stands in the room above the keyboard: from Android 15 a window is no longer made smaller for it by
            // itself, and the field or the lowest results would be under the keys.
            attributes=attributes.apply { fitInsetsTypes=WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime() }
            // Decor installation can restore the theme's animation; override it afterward.
            setWindowAnimations(0)
        }
    }
    /** A panel built before the app heard that the window turned folds and places itself again once it hears. */
    private val turned=object:ComponentCallbacks {
        override fun onConfigurationChanged(config:Configuration) { main.post { if(!closed) { arrange();place() } } }
        @Deprecated("Deprecated in Java") override fun onLowMemory() {}
    }
    private fun dp(value:Int)=(value*context.resources.displayMetrics.density).toInt()
    private fun shape(color:Int,radius:Int)=GradientDrawable().apply { setColor(color);cornerRadius=dp(radius).toFloat() }
    private fun label(text:String,size:Float,secondary:Boolean=false,announce:Boolean=true)=ClipViews.label(context,text,size,secondary,announce)
    /** Rows show one line each and are no taller than a touch needs while the keyboard leaves little room. */
    private fun entryButton(preview:String,lines:Int=if(tight)1 else this.lines)=Button(context).apply {
        text=preview;isAllCaps=false;textSize=16f;gravity=Gravity.START or Gravity.CENTER_VERTICAL
        maxLines=lines;ellipsize=TextUtils.TruncateAt.END;minimumHeight=dp(if(tight)48 else if(lines==1)52 else 64);stateListAnimator=null
        setTextColor(context.getColor(R.color.ink));setPadding(dp(14),dp(12),dp(14),dp(12))
        background=RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.selected)),shape(context.getColor(R.color.secondary_surface),14),null)
    }
    private fun showSkeleton(rowHeight:Int=populatedHeight/3-dp(8)) {
        rows.removeAllViews();rows.minimumHeight=populatedHeight
        // The room the shortcuts took last time, so the rows do not move down when they arrive.
        if(QuickPins.room>0)rows.addView(View(context).apply { importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO },LinearLayout.LayoutParams(-1,QuickPins.room))
        // As many as the last panel listed, at least three: a panel that hangs in the middle or at the bottom then does not move when they arrive.
        repeat(ClipViews.lastRows(context).coerceIn(3,12)) {
            rows.addView(FrameLayout(context).apply {
                tag="quick-skeleton"
                background=shape(context.getColor(R.color.secondary_surface),14)
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                addView(View(context).apply { background=shape(context.getColor(R.color.divider),3) },
                    FrameLayout.LayoutParams(dp(180),dp(10),Gravity.CENTER_VERTICAL).apply { marginStart=dp(16) })
            },LinearLayout.LayoutParams(-1,rowHeight).apply { topMargin=dp(8) })
        }
    }
    /** No text is listed: a short window, which keeps its room for texts, then shows the images too. */
    private var noTexts=false
    /** Images show with the plain list only: not while searching, and not beside an error. */
    private fun showImages(wanted:Boolean=imagesWanted) {
        imagesWanted=wanted && imagesOn && (noTexts || (!tight && !ClipViews.short(context)))
        images.visibility=if(imagesWanted && !images.isEmpty)View.VISIBLE else if(imagesWanted && ImageStore.count>0)View.INVISIBLE else View.GONE
    }
    private fun copyImage(image:ImageStore.Image) {
        if(copying || closed || !unlocked())return
        if(ImageStore.find(context,image.name)==null) { notice.text=context.getString(R.string.image_gone);loadImages();return }
        try {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ImageStrip.clip(context,image))
            pasteOnClose=settings.pasteAfterPick;dismiss()
        } catch (_:Exception) { notice.text=context.getString(R.string.image_copy_failed) }
    }
    private fun retryRead() {
        copyFailure=false;failureId=-1;failureExpiry=null;notice.text=context.getString(R.string.quick_loading);showSkeleton();refresh()
    }
    private fun scheduleExpiry() {
        main.removeCallbacks(expire)
        (shown.mapNotNull { it.expiry }+listOfNotNull(failureExpiry)).mapNotNull { client.expiryDelay(it) }
            .minOrNull()?.let { main.postDelayed(expire,it) }
    }
    private fun recheckFailure() {
        val id=failureId
        client.getText(id) { result ->
            if(closed || !copyFailure || failureId!=id)return@getText
            if(result.text==null) { copyFailure=false;failureId=-1;failureExpiry=null;rows.removeAllViews();refresh() }
            else { failureExpiry=result.expiry;scheduleExpiry() }
        }
    }
    // The flag lint asks for does not exist before Android 13; the sender permission below does its job there.
    @android.annotation.SuppressLint("UnspecifiedRegisterReceiverFlag")
    override fun onAttachedToWindow() {
        trace("start")
        super.onAttachedToWindow();closed=false
        ScreenPrivacy.apply(window,settings)
        client.addListener(changed);settings.register(preferences);context.applicationContext.registerComponentCallbacks(turned)
        val leaving=IntentFilter(Intent.ACTION_SCREEN_OFF)
        @Suppress("DEPRECATION") leaving.addAction(Intent.ACTION_CLOSE_SYSTEM_DIALOGS)
        if(Build.VERSION.SDK_INT>=33)context.applicationContext.registerReceiver(locked,leaving,Context.RECEIVER_NOT_EXPORTED)
        // Before Android 13 there is no "not exported" flag, and before Android 12 any app may send the second
        // action: a sender permission that only the system holds keeps other apps from closing this panel.
        else context.applicationContext.registerReceiver(locked,leaving,"android.permission.STATUS_BAR_SERVICE",null)
        observing=true;AppLock.shown();main.post(reload)
        loadImages()
    }
    private fun loadImages() { if(imagesOn)ImageStrip.load(context,main,12) { items -> if(!closed) { images.show(items);showImages() } } }
    private fun stopObserving() {
        closed=true;token++;main.removeCallbacksAndMessages(null)
        if(observing) {
            client.removeListener(changed);settings.unregister(preferences);context.applicationContext.unregisterComponentCallbacks(turned)
            try { context.applicationContext.unregisterReceiver(locked) } catch (_:Exception) { }
            observing=false;AppLock.left()
        }
    }
    private var pasteOnClose=false
    /** Paste after picking: once this window is gone the key reaches the app underneath. */
    override fun onDetachedFromWindow() {
        stopObserving();super.onDetachedFromWindow()
        if(pasteOnClose) { pasteOnClose=false;client.paste() }
    }
    override fun onStop() { stopObserving();super.onStop() }
    override fun dismiss() {
        try { super.dismiss() } catch(error:IllegalArgumentException) {
            // SystemUI may have removed its QS token/window before the service
            // cleanup. Dialog still completes onStop in its dismissal finally.
            if(window?.decorView?.isAttachedToWindow==true)throw error
        }
    }
    /** All, Pinned and the folders: shown once something is pinned or filed, unless switched off in Settings. True if the list must be read again. */
    private fun showFilters(status:Bundle):Boolean {
        val pinned=status.getInt("pinnedCount")>0;val folders=FolderOrder(context).arrange(status.getStringArray("folders")?.toList().orEmpty())
        val wanted=settings.quickFilters && (pinned || folders.isNotEmpty())
        // The last pin or the chosen folder is gone: back to the full list.
        if(!wanted && filter!=DaemonClient.Filter() || filter.pinnedOnly && !pinned || filter.folder!=null && folders.none { it.equals(filter.folder,ignoreCase=true) }) {
            filter=DaemonClient.Filter();return true
        }
        val key=listOf(wanted,pinned,folders,filter,ChipColorStore(context).signature(folders))
        if(key==chipKey)return false
        val scrolled=ClipViews.chipsScrolled(chips)
        chipKey=key;chips.removeAllViews();ClipViews.filtersShown=wanted
        chips.visibility=if(wanted)View.VISIBLE else View.GONE
        if(wanted)chips.addView(ClipViews.filters(context,context.getString(R.string.filter_all),pinned,folders,filter,scrolled,dp(20)) { next ->
            filter=next;nextNotice=null;refresh()
        })
        return false
    }
    fun refresh() {
        if(closed || !isShowing || copying || copyFailure)return
        if(!settings.tileEnabled || !unlocked()){dismiss();return}
        if(loading){dirty=true;return}
        val request=++token;loading=true;dirty=false
        val query=search.text.toString().trim();val chosen=filter
        trace("read requested")
        read(query,chosen) { page ->
            trace("read returned rows=${page.rows.size} error=${page.issue.isNotEmpty()}")
            if(closed || request!=token || !isShowing)return@read
            loading=false
            if(!unlocked()){dismiss();return@read}
            if(query!=search.text.toString().trim() || chosen!=filter || page.issue.isEmpty() && showFilters(page.status)){dirty=false;main.post(reload);return@read}
            rows.removeAllViews();searchBox.visibility=if(settings.quickSearch)View.VISIBLE else View.GONE;chips.visibility=if(chips.childCount>0)View.VISIBLE else View.GONE
            shown=page.rows.filterNot { client.expired(it.expiry) };scheduleExpiry();noTexts=shown.isEmpty()
            val plain=query.isEmpty() && chosen==DaemonClient.Filter() && page.issue.isEmpty()
            // One result: the pinned entries that lead the plain list become shortcuts, the rest stay rows. While the keyboard
            // leaves a short window little room the shortcuts give way, as the chips do, and the pinned stay the first rows.
            val (top,recent)=QuickList.split(shown,plain && !tight)
            showImages(plain)
            // The next panel's first frame keeps the shortcuts' room and this many rows under it.
            if(plain)ClipViews.keepRows(context,QuickList.split(shown,true).second.size)
            rows.minimumHeight=if(page.issue.isEmpty() && page.rows.isNotEmpty())populatedHeight else 0
            val situation=situationOf(page.status,page.offline).takeIf { page.issue.isEmpty() }
            val state=situation?.takeIf { it.needsPerson }
            ClipViews.showSituation(stateLine,situation,::leave)
            if(page.issue.isNotEmpty()) {
                notice.text=context.getString(R.string.quick_failed)
                action(R.string.quick_retry){retryRead()};action(R.string.open_app){openApp()}
            } else {
                val said=nextNotice?.let { context.getString(it) }
                // A pick also pastes when Paste after picking is on and the recorder, which pastes, is there.
                val paste=settings.pasteAfterPick && !page.offline;images.pastes=paste
                notice.text=said ?: if(page.rows.isNotEmpty())(if(ClipViews.short(context)) "" else context.getString(QuickList.hint(true,ImageStore.count>0 && imagesWanted,paste)))
                    // With saved images on show, "Nothing saved yet" would not be true.
                    else if(query.isNotEmpty())context.getString(R.string.picker_no_matches) else if(chosen.pinnedOnly)context.getString(R.string.picker_no_pinned)
                    else if(ImageStore.count>0 && imagesWanted)context.getString(QuickList.hint(false,true,paste)) else ClipViews.nothingSaved(context,state)
                nextNotice=null
                if(page.rows.isEmpty() && query.isEmpty() && chosen==DaemonClient.Filter())action(R.string.open_app){openApp()}
                if(top.isNotEmpty()) {
                    pins.show(top,recent.isNotEmpty())
                    rows.addView(pins,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(4) })
                }
                if(plain && !tight)rows.post { QuickPins.room=if(pins.parent===rows)pins.height+dp(4) else 0 }
                recent.forEach { row ->
                    val button=entryButton("").apply { ClipViews.bind(this,row,showPin=!chosen.pinnedOnly,lines=if(tight)1 else lines,query=query,single=tight);setOnClickListener { copy(row) };ClipViews.tapOnly(this) }
                    rows.addView(button,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(if(!tight)8 else if(rows.childCount==0)2 else 4) })
                }
            }
            if(dirty){dirty=false;main.post(reload)}
        }
    }
    /** Up to 12 entries: pinned first, then recent ([QuickList]). A search is one combined list; Pinned or a folder shows up to 30 of its own. */
    private fun read(query:String,chosen:DaemonClient.Filter,done:(DaemonClient.Page)->Unit) {
        if(chosen!=DaemonClient.Filter())return client.requestLatest(30,query,chosen,done)
        if(query.isNotEmpty())return client.requestLatest(12,query,DaemonClient.Filter(),done)
        QuickList.read(client,12,done)
    }
    private fun action(id:Int,click:()->Unit) { rows.addView(entryButton(context.getString(id)).apply {
        maxLines=3;minimumHeight=dp(48);setOnClickListener { click() }
    },LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(8) }) }
    /** A complete preview is the whole text, so it is copied without another read.
     * Sensitive entries are never complete. */
    private fun copy(row:DaemonClient.Row) {
        if(!row.complete || row.sensitive)return copy(row.id)
        if(copying || closed || !unlocked())return
        loading=false;token++
        writeCopy(row.id,DaemonClient.TextResult(row.preview,expiry=row.expiry,pinned=row.pinned,title=row.title,folder=row.folder))
    }
    private fun copy(id:Long) {
        if(copying || closed || !unlocked())return
        copying=true;loading=false;val request=++token
        client.getText(id) { result ->
            if(closed || request!=token || !isShowing)return@getText
            copying=false
            if(!unlocked()){dismiss();return@getText}
            if(result.issue.isNotEmpty()) {
                copyFailure=false;failureId=-1;failureExpiry=null
                notice.text=context.getString(R.string.quick_failed);rows.removeAllViews();showImages(false)
                rows.minimumHeight=0
                action(R.string.quick_retry){retryRead()};action(R.string.open_app){openApp()};return@getText
            }
            val text=result.text
            if(text==null || client.expired(result.expiry)) {
                copyFailure=false;failureId=-1;failureExpiry=null;nextNotice=R.string.quick_missing;refresh();return@getText
            }
            writeCopy(id,result)
        }
    }
    private fun writeCopy(id:Long,result:DaemonClient.TextResult) {
        if(closed || !isShowing || !unlocked())return
        val text=result.text
        if(text==null || client.expired(result.expiry)){copyFailure=false;nextNotice=R.string.quick_missing;refresh();return}
        try {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipboardPayload.text(context.getString(R.string.app_name),text,result.sensitive))
            pasteOnClose=settings.pasteAfterPick;dismiss()
        } catch (_:Exception) { showCopyFailure(id,result.expiry) }
    }
    private fun showCopyFailure(id:Long,expiry:Expiry?) {
        copyFailure=true;failureId=id;failureExpiry=expiry;main.removeCallbacks(reload);shown=emptyList();scheduleExpiry()
        searchBox.visibility=View.GONE;chips.visibility=View.GONE;ClipViews.showState(stateLine,null,{ },kept=false);showImages(false) // Searching is paused until the failure is resolved.
        notice.text=context.getString(R.string.copy_failed_title)
        rows.removeAllViews();rows.minimumHeight=0
        action(R.string.port_retry){copy(id)}
        action(R.string.view_full) {
            client.getText(id) { result ->
                if(closed || !copyFailure || failureId!=id)return@getText
                val text=result.text
                if(text==null || client.expired(result.expiry)) { copyFailure=false;rows.removeAllViews();refresh();return@getText }
                failureExpiry=result.expiry;scheduleExpiry();rows.removeAllViews()
                rows.addView(label(text,16f,announce=false).apply {
                    setTextIsSelectable(true);isSaveEnabled=false
                    ClipboardPayload.protectSelection(this,client,id){copyFailure=false;rows.removeAllViews();refresh()}
                })
                action(R.string.port_retry){copy(id)}
                action(R.string.back){showCopyFailure(id,result.expiry)}
            }
        }
        action(R.string.cancel){copyFailure=false;failureId=-1;failureExpiry=null;refresh()}
    }
}

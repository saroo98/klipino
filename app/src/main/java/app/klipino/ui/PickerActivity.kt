package app.klipino.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.*
import android.text.style.RelativeSizeSpan
import android.text.style.TypefaceSpan
import android.view.*
import android.view.inputmethod.EditorInfo
import android.widget.*
import app.klipino.R
import app.klipino.client.DaemonClient
import app.klipino.client.ImageStore
import app.klipino.core.Expiry
import app.klipino.core.SearchPreview
import app.klipino.core.Situation
import app.klipino.core.WayOut

/** Floating clip list. From the text-selection toolbar a tapped clip replaces the selection and is copied too, for the apps
 * that drop the selection; from a read-only selection it is only copied. From the Quick copy button in the notification and
 * on the app icon, and from the tile while the app lock is on, it is Quick copy: the title, the order (pinned first), the hint
 * and the position of the tile's panel, with images, and the pick is pasted when Paste after picking is on. */
class PickerActivity:Activity() {
    companion object { const val ACTION_QUICK_COPY="app.klipino.QUICK_COPY" }
    private val quick get()=intent.action==ACTION_QUICK_COPY
    private val client get()=(applicationContext as app.klipino.ClipApplication).daemon
    private val main=Handler(Looper.getMainLooper())
    /** Every entry on show: the pinned shortcuts, if any, then the rows of the list. */
    private var shown=emptyList<DaemonClient.Row>()
    /** The rows of the list: [shown] without the pinned shortcuts over them. */
    private var listed=emptyList<DaemonClient.Row>()
    /** Quick copy only: the pinned shortcuts, which head the list in its plain view so they scroll away with it. */
    private var pins:QuickPins?=null
    /** Whether [shown] is Quick copy's plain list, whose leading pinned entries become the shortcuts. */
    private var plainShown=false
    /**
     * Splits [shown] into the shortcuts and the rows, and the shortcuts head the list while there are any. While the keyboard
     * leaves a short window little room they give way, as the chips do, and the pinned stay the first rows.
     */
    private fun splitShown() {
        val (lead,rest)=QuickList.split(shown,plainShown && !tight);listed=rest
        pins?.let {
            it.visibility=if(lead.isEmpty())View.GONE else View.VISIBLE
            if(lead.isNotEmpty())it.show(lead,rest.isNotEmpty())
        }
    }
    /** What the rows on show were searched for: its matches are marked in them. */
    private var shownQuery=""
    private var query=""
    private var filter=DaemonClient.Filter()
    private lateinit var chips:FrameLayout
    private var chipKey:Any?=null
    private var token=0
    /** The picker's own reads: a newer one, or closing, drops the older ones before they reach the recorder. */
    private val pageReads=DaemonClient.PageReads()
    private var picking=false
    private var pasteOnLeave=false
    private lateinit var list:ListView
    private lateinit var empty:TextView
    private lateinit var stateLine:LinearLayout
    private var images:ImageStrip?=null
    /** Quick copy only: what a tap does, over the list, as in the tile's panel. */
    private var hint:TextView?=null
    private val adapter=object:BaseAdapter() {
        override fun getCount()=listed.size
        override fun getItem(position:Int)=listed[position]
        override fun getItemId(position:Int)=listed[position].id
        override fun hasStableIds()=true
        // Shortcuts with no rows under them are not an empty list.
        override fun isEmpty()=shown.isEmpty()
        override fun getView(position:Int,old:View?,parent:ViewGroup):View=
            ((old as? TextView) ?: rowView()).also {
                // One line each, no taller than a touch needs, while the keyboard leaves little room.
                it.minHeight=rowHeight();it.tag=listed[position]
                ClipViews.bind(it,listed[position],showPin=!filter.pinnedOnly,lines=if(tight)1 else lines,query=shownQuery,single=tight)
            }
    }
    /** The keyboard is up and the window is short: the search field and its matches get all the room. */
    private var tight=false
    private val reload=Runnable { load(false) }
    private val expire=Runnable { load(false) }
    private val changed:()->Unit={ main.removeCallbacks(reload);main.postDelayed(reload,120) }

    override fun attachBaseContext(base:Context) { super.attachBaseContext(AppSettings.themedContext(base)) }
    private fun locked()=getSystemService(KeyguardManager::class.java).isKeyguardLocked
    private fun rowHeight()=dp(if(tight)48 else if(lines==1)52 else 64)
    private fun dp(value:Int)=ClipViews.dp(this,value)

    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        if(locked()){finish();return}
        // The name a screen reader gives the window; the text-selection list keeps the app's name.
        if(quick)setTitle(R.string.quick_copy)
        ScreenPrivacy.apply(this,AppSettings(this))
        // With the app lock on, nothing is read or shown before the phone's own unlock succeeds.
        if(AppLock.locked(this))AppLock.ask(this) { ok -> if(!isDestroyed) { if(ok)build() else finish() } }
        else build()
    }
    private var built=false
    private var panel:View?=null
    /** Lines of text per item, as chosen for Quick copy. */
    private var lines=2
    private fun build() {
        built=true
        val settings=AppSettings(this);lines=settings.quickLines
        load(false) // Start reading before the views are built.
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        setFinishOnTouchOutside(true)
        val size=if(quick)settings.quickSize else null
        // Keep the pictures and shortcuts reachable even if they fill the entire Compact viewport.
        val header=if(quick)LinearLayout(this).apply { orientation=LinearLayout.VERTICAL;clipChildren=false } else null
        val box=ClipViews.panel(this,size) {
            // Compact can grow to show the pictures and two rows, but the list can always scroll past them.
            val pictures=images?.takeIf { it.visibility!=View.GONE }?.let { dp(it.tile+4) } ?: 0
            val help=hint?.takeIf { it.visibility==View.VISIBLE }?.lineHeight ?: 0
            (list.parent as View).measuredHeight-list.measuredHeight+pictures+help+2*rowHeight()+list.dividerHeight
        }.apply {
            setPadding(dp(20),dp(16),dp(20),dp(20));clipToPadding=false;accessibilityPaneTitle=getString(if(quick)R.string.quick_copy else R.string.app_name)
        }
        val search=if(settings.quickSearch)ClipViews.search(this,main) { query=it;load(true) }.first as LinearLayout else null
        if(quick) {
            // The title and close mark of the tile's panel. On a short window the mark ends the search field instead, as there.
            val (heading,close)=ClipViews.heading(this) { finish() }
            if(search!=null && ClipViews.short(this)) { heading.removeView(close);search.addView(close,LinearLayout.LayoutParams(dp(48),dp(48))) }
            else box.addView(heading)
            search?.let { box.addView(it,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(4);bottomMargin=dp(4) }) }
        } else search?.let { box.addView(it) }
        // The chips and the recorder's line give way together while a search is typed on a short window. The strip reaches the
        // edges of the panel; the recorder's line under it keeps to the content edge.
        val extras=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL }
        box.addView(extras,LinearLayout.LayoutParams(-1,-2).apply { marginStart=-dp(20);marginEnd=-dp(20) })
        // Room is kept when the chips were there last time, so the list does not jump when they arrive.
        chips=FrameLayout(this).apply { minimumHeight=dp(48);visibility=if(ClipViews.filtersShown && AppSettings(this@PickerActivity).quickFilters)View.INVISIBLE else View.GONE }
        // A chip is drawn 36 dp high inside a 48 dp touch area; the strip scrolls to the edges of the panel.
        extras.addView(chips,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(4);bottomMargin=-dp(6) })
        // A recorder that is paused, stopped or not running is named here with its way out; nothing is shown while it records.
        stateLine=ClipViews.stateLine(this);extras.addView(stateLine,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(6);marginStart=dp(20);marginEnd=dp(20) })
        // The state, or the room its line took last time while the recorder is still being reached, is shown from the first frame, so the list does not move down when the text arrives.
        ClipViews.showSituation(stateLine,client.situation(),::leave)
        // As in the tile's panel: that it reads, then what a tap does. A short window gives this line's room to the list.
        if(header!=null)hint=ClipViews.label(this,getString(R.string.quick_loading),14f,true).also {
            header.addView(it,LinearLayout.LayoutParams(-1,-2))
        }
        // Images can be copied and pasted, but they cannot replace selected text. A short window shows them only when no text is listed.
        if(header!=null && settings.quickImages!="off") {
            val strip=ImageStrip(this,::pickImage).apply { tile=ImageStrip.side(settings.quickImages);minimumHeight=dp(tile);setPadding(dp(20),0,dp(20),0);clipToPadding=false;guardTouches() }.also { images=it }
            header.addView(strip,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(4);marginStart=-dp(20);marginEnd=-dp(20) })
            showImages()
        }
        placeHint()
        empty=TextView(this).apply {
            textSize=15f;setTextColor(getColor(R.color.muted));gravity=Gravity.CENTER_HORIZONTAL;setPadding(dp(16),dp(24),dp(16),dp(24))
        }
        list=ListView(this).apply {
            divider=ColorDrawable(Color.TRANSPARENT);dividerHeight=dp(8)
            selector=ColorDrawable(Color.TRANSPARENT);filterTouchesWhenObscured=true
            setOnItemClickListener { _,_,position,_ -> (getItemAtPosition(position) as? DaemonClient.Row)?.let(::pick) }
        }
        // Quick copy: the list reaches the edges of the card and keeps its rows on the content edge, so the shortcuts heading it
        // can reach the edges too, as the chips and the images do.
        if(header!=null) {
            pins=QuickPins(this,dp(20),::pick).also {
                it.visibility=View.GONE;header.addView(it,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(4) })
            }
            // One non-selectable header for every result, including pictures without any text.
            // A separate empty view would hide those pictures when the last text expires.
            empty.visibility=View.GONE
            header.addView(empty,LinearLayout.LayoutParams(-1,-2))
            list.addHeaderView(header,null,false)
            list.setPadding(dp(20),0,dp(20),0);list.clipToPadding=false;list.clipChildren=false;list.itemsCanFocus=true
            // No scrollbar, as in the tile's panel: the shortcuts reach the card's edge, and it flashed over them at each opening.
            list.isVerticalScrollBarEnabled=false
        }
        list.adapter=adapter
        box.addView(list,LinearLayout.LayoutParams(-1,0,1f).apply { topMargin=if(quick)0 else dp(10);if(quick) { marginStart=-dp(20);marginEnd=-dp(20) } })
        if(!quick) {
            box.addView(empty,LinearLayout.LayoutParams(-1,0,1f).apply { topMargin=dp(10) })
            list.emptyView=empty
        }
        // While a search is typed on a short window the matches are what the keyboard must not hide: at least one row stays in
        // view under the field, and everything returns when the keyboard closes.
        ClipViews.onKeyboard(window,box) { keyboard,now ->
            pins?.compact=ClipViews.short(this) || keyboard
            if(now!=tight) {
                tight=now;extras.visibility=if(now)View.GONE else View.VISIBLE
                // The keyboard is right under the card then: the rows may run to its edge, and the field keeps only a sliver above
                // it, so a whole match fits under the field in about 100 dp, the room a landscape phone leaves above its keyboard.
                box.setPadding(dp(20),dp(if(now)2 else 16),dp(20),if(now)0 else dp(20))
                if(!quick)listOf(list,empty).forEach { (it.layoutParams as LinearLayout.LayoutParams).topMargin=dp(if(now)2 else 10) }
                (box.layoutParams as? ViewGroup.MarginLayoutParams)?.let { it.topMargin=if(now)0 else dp(12);it.bottomMargin=if(now)0 else dp(12);box.layoutParams=it }
                list.dividerHeight=dp(if(now)4 else 8);splitShown();showImages();placeHint();adapter.notifyDataSetChanged()
            }
        }
        // A margin above and below: the card never touches the status bar or the keyboard.
        setContentView(box,ViewGroup.MarginLayoutParams(-1,-2).apply { topMargin=dp(12);bottomMargin=dp(12) });panel=box
        window.setLayout(minOf(dp(400),resources.displayMetrics.widthPixels-dp(32)),ViewGroup.LayoutParams.WRAP_CONTENT)
        // The card stands in the room between the status bar and the keyboard; without the keyboard among these Android lets it run under it.
        window.attributes=window.attributes.apply { fitInsetsTypes=WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime() }
        // Quick copy stands where Settings puts it, as the tile's panel does: from the notification, the app icon, and the tile
        // while the app lock is on, after the unlock too. The list of the text selection menu stays in the middle.
        if(quick)ClipViews.position(window,settings.quickPosition,size=="tall")
    }
    override fun onStart() {
        super.onStart()
        // A picker that was left open comes back locked like every other screen that shows saved text.
        if(built && AppLock.locked(this)) {
            // The content is hidden, not the window: Android makes a window visible again by itself when its screen comes forward.
            panel?.visibility=View.INVISIBLE
            AppLock.ask(this) { ok -> if(!isDestroyed) { if(ok) { panel?.visibility=View.VISIBLE;load(false) } else finish() } }
        }
        AppLock.shown();client.addListener(changed)
    }
    override fun onResume() { super.onResume();if(locked())finish() }
    override fun onStop() { client.removeListener(changed);AppLock.left(isChangingConfigurations);super.onStop() }
    override fun onDestroy() { token++;pageReads.cancel();main.removeCallbacksAndMessages(null);pasteNow();super.onDestroy() }
    /** Pasting waits until this window has given focus back, so the key reaches the app underneath. */
    override fun onWindowFocusChanged(hasFocus:Boolean) { super.onWindowFocusChanged(hasFocus);if(!hasFocus)pasteNow() }
    private fun pasteNow() { if(pasteOnLeave) { pasteOnLeave=false;client.paste() } }
    /** The last read listed no text: a short window then has room for the images too. */
    private var noTexts=false
    /** With the recent list only; room is kept while they load so the list does not jump. */
    private fun showImages() {
        val strip=images ?: return
        val wanted=query.isEmpty() && filter==DaemonClient.Filter() && (noTexts || (!tight && !ClipViews.short(this)))
        strip.visibility=if(wanted && !strip.isEmpty)View.VISIBLE else if(wanted && ImageStore.count>0)View.INVISIBLE else View.GONE
        if(wanted && !imagesRead)loadImages()
    }
    /** The hint and the images under it keep the gaps of the tile's panel. The chips reach 6 dp into the room under them, which the hint gives back. */
    private fun placeHint() {
        val line=hint ?: return
        line.visibility=if(line.text.isEmpty() || tight || ClipViews.short(this))View.GONE else View.VISIBLE
        (line.layoutParams as LinearLayout.LayoutParams).topMargin=if(chips.visibility!=View.GONE && stateLine.visibility==View.GONE)dp(6) else 0
        images?.let { strip -> (strip.layoutParams as LinearLayout.LayoutParams).topMargin=dp(if(line.visibility==View.VISIBLE)4 else 10) }
        line.requestLayout()
    }
    /** The thumbnails are read once the strip is to show: a short window that lists texts never reads them. */
    private var imagesRead=false
    private fun loadImages() { imagesRead=true;ImageStrip.load(this,main,12) { items -> if(!isDestroyed) { images?.show(items);showImages() } } }
    private fun pickImage(image:ImageStore.Image) {
        if(picking || isFinishing)return
        if(locked()){finish();return}
        if(ImageStore.find(this,image.name)==null) { Toast.makeText(this,R.string.image_gone,Toast.LENGTH_SHORT).show();loadImages();return }
        try {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ImageStrip.clip(this,image))
            if(Build.VERSION.SDK_INT<33)Toast.makeText(this,R.string.image_copied,Toast.LENGTH_SHORT).show()
            pasteOnLeave=AppSettings(this).pasteAfterPick
        } catch(_:Exception) { Toast.makeText(this,R.string.image_copy_failed,Toast.LENGTH_SHORT).show();return }
        finish()
    }

    /** Takes the way out of a recorder state. What needs the app's own pages is handed to it. */
    private fun leave(state:Situation) {
        when(state.way) {
            WayOut.RESUME->client.command({ it.setPaused(false) }) { }
            WayOut.START,WayOut.TRY_AGAIN->client.connect(true)
            else->{ startActivity(app.klipino.client.RecorderAlerts.fixIntent(this));finish() }
        }
    }
    /** Recent, Pinned and the folders: shown once something is pinned or filed, unless switched off in Settings. */
    private fun showFilters(status:Bundle) {
        val pinned=status.getInt("pinnedCount")>0;val folders=FolderOrder(this).arrange(status.getStringArray("folders")?.toList().orEmpty())
        val wanted=AppSettings(this).quickFilters && (pinned || folders.isNotEmpty())
        // The last pin or the chosen folder is gone: back to the recent list.
        if(!wanted && filter!=DaemonClient.Filter() || filter.pinnedOnly && !pinned || filter.folder!=null && folders.none { it.equals(filter.folder,ignoreCase=true) }) {
            filter=DaemonClient.Filter();load(true);return
        }
        val key=listOf(wanted,pinned,folders,filter,ChipColorStore(this).signature(folders))
        if(key==chipKey)return
        val scrolled=ClipViews.chipsScrolled(chips)
        chipKey=key;chips.removeAllViews();ClipViews.filtersShown=wanted
        chips.visibility=if(wanted)View.VISIBLE else View.GONE
        if(wanted)chips.addView(ClipViews.filters(this,getString(R.string.filter_all),pinned,folders,filter,scrolled,dp(20)) { next -> filter=next;load(true) })
    }
    private fun rowView()=TextView(this).apply {
        textSize=16f;setTextColor(getColor(R.color.ink));ellipsize=TextUtils.TruncateAt.END
        gravity=Gravity.CENTER_VERTICAL;minHeight=dp(if(lines==1)52 else 64);setPadding(dp(14),dp(12),dp(14),dp(12))
        background=RippleDrawable(ColorStateList.valueOf(getColor(R.color.selected)),ClipViews.shape(getColor(R.color.secondary_surface),dp(14).toFloat()),null)
        // The row takes its own tap: after a quick tap a list waits a moment to show the row pressed before it acts. The
        // list's item click stays for a keyboard, and the rows take no focus, so a keyboard moves the list's selection as before.
        setOnClickListener { (tag as? DaemonClient.Row)?.let(::pick) };isFocusable=false;ClipViews.tapOnly(this)
    }
    private fun load(top:Boolean) {
        if(!built)return
        main.removeCallbacks(reload);showImages()
        val request=++token;val text=query;val chosen=filter;val pinned=chosen.pinnedOnly
        val plain=text.isEmpty() && chosen==DaemonClient.Filter()
        // Quick copy lists pinned entries first, as the tile's panel does; a search, a chip and the text-selection list show the newest first.
        val read:((DaemonClient.Page)->Unit)->Unit=if(quick && plain) { done -> pageReads.cancel();QuickList.read(client,40,done) } else { done -> client.requestPage(pageReads,text,0,chosen,40,done) }
        read { page ->
            if(request!=token || isDestroyed)return@read
            if(page.issue.isEmpty()) { showFilters(page.status);if(request!=token)return@read }
            shown=if(page.issue.isEmpty())page.rows else emptyList();shownQuery=text
            // One result: in Quick copy's plain list the pinned entries that lead it become shortcuts over the rows.
            plainShown=quick && plain;splitShown()
            noTexts=page.issue.isEmpty() && shown.isEmpty();showImages()
            // A pick also pastes when Paste after picking is on and the recorder, which pastes, is there.
            val paste=AppSettings(this).pasteAfterPick && !page.offline;images?.pastes=paste
            hint?.text=if(shown.isEmpty())"" else getString(QuickList.hint(true,plain && images!=null && ImageStore.count>0,paste))
            val situation=situationOf(page.status,page.offline).takeIf { page.issue.isEmpty() }
            val state=situation?.takeIf { it.needsPerson }
            ClipViews.showSituation(stateLine,situation,::leave);placeHint()
            empty.text=when {
                page.issue.isNotEmpty()->getString(R.string.quick_failed)
                text.isNotEmpty()->getString(R.string.picker_no_matches)
                pinned->getString(R.string.picker_no_pinned)
                ImageStore.count>0 && images!=null->getString(QuickList.hint(false,true,paste))
                else->ClipViews.nothingSaved(this,state)
            }
            if(quick)empty.visibility=if(shown.isEmpty())View.VISIBLE else View.GONE
            // Outside touch mode, setSelection(0) skips the non-selectable header and scrolls
            // pictures and pins out of sight. Reset the viewport without selecting a text row.
            if(top && quick && !list.isInTouchMode)list.adapter=adapter
            else {
                adapter.notifyDataSetChanged()
                if(top)list.setSelection(0)
            }
            main.removeCallbacks(expire)
            shown.mapNotNull { client.expiryDelay(it.expiry) }.minOrNull()?.let { main.postDelayed(expire,it) }
        }
    }
    private fun pick(row:DaemonClient.Row) {
        // Also once a pick is on its way out: a second tap in the same moment must not copy another row.
        if(picking || isFinishing)return
        // A complete preview is the whole text: no second read. Sensitive rows are never complete.
        if(row.complete && !row.sensitive)return deliver(row.preview,false,row.expiry)
        picking=true
        client.getText(row.id) { result ->
            picking=false
            if(!isDestroyed && !isFinishing)deliver(result.text,result.sensitive,result.expiry,result.issue)
        }
    }
    private fun deliver(text:String?,sensitive:Boolean,expiry:Expiry?,issue:String="") {
        if(locked()){finish();return}
        if(text==null || client.expired(expiry)) {
            Toast.makeText(this,if(issue.isEmpty())R.string.quick_missing else R.string.quick_failed,Toast.LENGTH_SHORT).show()
            load(false);return
        }
        // An editable selection gets the text back to replace it, and the text is copied as well: some apps let go of the
        // selection while the list is open and never take the text back, and it can still be pasted there.
        val replace=intent.action==Intent.ACTION_PROCESS_TEXT && !intent.getBooleanExtra(Intent.EXTRA_PROCESS_TEXT_READONLY,false)
        if(replace)setResult(RESULT_OK,Intent().putExtra(Intent.EXTRA_PROCESS_TEXT,text))
        try {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipboardPayload.text(getString(R.string.app_name),text,sensitive))
            // "Copied" is true whether or not the selection was replaced; from Android 13 the system says it itself.
            if(Build.VERSION.SDK_INT<33)Toast.makeText(this,R.string.copied,Toast.LENGTH_SHORT).show()
            pasteOnLeave=quick && AppSettings(this).pasteAfterPick
        } catch(_:Exception) {
            // A failed copy does not stop the replace, and is not named then: the pick may well have worked.
            if(!replace) { Toast.makeText(this,R.string.copy_failed_title,Toast.LENGTH_SHORT).show();return }
        }
        finish()
    }
}

/** Views shared by the picker and the quick copy dialog. */
internal object ClipViews {
    fun dp(context:Context,value:Int)=(value*context.resources.displayMetrics.density).toInt()
    /** A short window (the app's one rule, [Ui.short]): the panel may use nearly the whole height, and the image strip gives its room to the text. */
    fun short(context:Context)=Ui.short(context)
    /**
     * How far [row] is scrolled from its start, for [x] its scroll position, and back again: the same number left to right,
     * mirrored right to left, where a scroll position counts from the end. Read with the row's last layout.
     */
    fun fromStart(row:HorizontalScrollView,x:Int):Int {
        val content=row.getChildAt(0) ?: return x
        return if(row.layoutDirection==View.LAYOUT_DIRECTION_RTL)maxOf(0,content.width-(row.width-row.paddingLeft-row.paddingRight))-x else x
    }
    /**
     * A touch on the row [view] that moves past the touch slop, in any direction, is not a tap: its press is let go, so lifting
     * the finger picks nothing. A list takes a scroll, a swipe or a carried row before the row sees that move, as before.
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility") // A tap still reaches the row's click listener, and with it accessibility.
    fun tapOnly(view:View) {
        val slop=ViewConfiguration.get(view.context).scaledTouchSlop
        var x=0f;var y=0f;var moved=false
        view.setOnTouchListener { row,event ->
            when(event.actionMasked) {
                MotionEvent.ACTION_DOWN->{ x=event.x;y=event.y;moved=false }
                MotionEvent.ACTION_MOVE->if(!moved && (kotlin.math.abs(event.x-x)>slop || kotlin.math.abs(event.y-y)>slop)) {
                    moved=true
                    MotionEvent.obtain(event).also { it.action=MotionEvent.ACTION_CANCEL;row.onTouchEvent(it);it.recycle() }
                }
            }
            moved
        }
    }
    /** How far the filter chips in [holder] were scrolled from their start, so a new row of them stands there too. */
    fun chipsScrolled(holder:ViewGroup)=(holder.getChildAt(0) as? HorizontalScrollView)?.let { fromStart(it,it.scrollX) } ?: 0
    fun shape(color:Int,radius:Float)=GradientDrawable().apply { setColor(color);cornerRadius=radius }
    /** A line of panel text, muted when [secondary]; a screen reader says it again when it changes, unless [announce] is false. */
    fun label(context:Context,text:String,size:Float,secondary:Boolean=false,announce:Boolean=true)=ClipboardPayload.CopyText(context).apply {
        this.text=text;textSize=size;setTextColor(context.getColor(if(secondary)R.color.muted else R.color.ink))
        setPadding(0,dp(context,6),0,dp(context,6));if(announce)accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    /** The "Quick copy" title and its close mark, as both Quick copy windows show them. Gives back the row and the mark, which a short window puts at the end of the search field instead. */
    fun heading(context:Context,close:()->Unit):Pair<LinearLayout,View> {
        val row=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL }
        row.addView(label(context,context.getString(R.string.quick_copy),20f).apply {
            typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL);isAccessibilityHeading=true
        },LinearLayout.LayoutParams(0,-2,1f))
        val mark=ImageButton(context).apply {
            setImageResource(R.drawable.ic_close);imageTintList=ColorStateList.valueOf(context.getColor(R.color.ink))
            contentDescription=context.getString(R.string.quick_close);setPadding(dp(context,12),dp(context,12),dp(context,12),dp(context,12))
            background=RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.selected)),shape(Color.TRANSPARENT,dp(context,24).toFloat()),null)
            setOnClickListener { close() }
        }
        row.addView(mark,LinearLayout.LayoutParams(dp(context,48),dp(context,48)))
        return row to mark
    }
    /**
     * Places a Quick copy window as Settings says: held by its top edge, so the heading, the search field and the chips stay
     * where they are when the number of results changes; in the middle; or at the bottom. A [tall] panel, and any panel on a
     * short screen, keeps only a little room from the top. The keyboard pushes the window up rather than covering it.
     */
    fun position(window:Window,position:String,tall:Boolean) {
        val context=window.context;val height=context.resources.displayMetrics.heightPixels
        when(position) {
            "middle"->window.setGravity(Gravity.CENTER)
            "bottom"->{ window.setGravity(Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL);window.attributes=window.attributes.apply { y=(height*.03f).toInt() } }
            else->{ window.setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL);window.attributes=window.attributes.apply { y=(height*(if(short(context) || tall).03f else .1f)).toInt() } }
        }
    }
    /** Before Android 15 the window can consume the keyboard insets before they reach the panel. */
    fun onKeyboard(window:Window,panel:View,update:(open:Boolean,tight:Boolean)->Unit) {
        val frame=android.graphics.Rect()
        var wasOpen=false
        window.decorView.setOnApplyWindowInsetsListener { view,insets ->
            val open=insets.isVisible(WindowInsets.Type.ime())
            // Even in portrait the keyboard can leave too little room for the controls and a complete result.
            if(open)view.getWindowVisibleDisplayFrame(frame)
            update(open,open && (short(view.context) || frame.height() < dp(view.context,320)))
            // A floating window can keep the smaller frame after the keyboard closes. Measure again once it clears.
            if(wasOpen && !open)panel.post { panel.requestLayout() }
            wasOpen=open
            view.onApplyWindowInsets(insets)
        }
    }
    /** Quick copy keeps the chosen height even with few matches. The text selection menu
     * (no size) fits its content and keeps its search field still as results change. */
    fun panel(context:Context,size:String?,floor:()->Int)=object:LinearLayout(context) {
        private var kept=0
        private val visible=android.graphics.Rect()
        override fun onMeasure(w:Int,h:Int) {
            val screen=resources.displayMetrics.heightPixels
            val short=short(context)
            val share=when(size) {
                "compact"->if(short).64f else .5f
                "tall"->.9f
                null->if(short).9f else .7f
                else->if(short).86f else .75f
            }
            var room=(screen*.9f).toInt()
            if(MeasureSpec.getMode(h)!=MeasureSpec.UNSPECIFIED)room=minOf(room,MeasureSpec.getSize(h))
            // While the keyboard is up the card fits in the part of the window it leaves, so the lowest results can still be scrolled to.
            // Only then: once the keyboard has gone that part can still be the card's own smaller window, and the card would keep it.
            if(rootWindowInsets?.isVisible(WindowInsets.Type.ime())!=false) {
                getWindowVisibleDisplayFrame(visible)
                val shown=visible.height()-((layoutParams as? MarginLayoutParams)?.let { it.topMargin+it.bottomMargin } ?: 0)
                if(shown>0)room=minOf(room,shown)
            }
            val cap=minOf((screen*share).toInt(),room)
            if(size!=null) {
                super.onMeasure(w,MeasureSpec.makeMeasureSpec(cap,MeasureSpec.EXACTLY))
                // Leave room for results on small screens without making Compact as tall as Standard.
                if(size=="compact" && cap<room) {
                    // Filtering can hide images and pinned shortcuts. Keep the search field in place.
                    kept=minOf(maxOf(kept,floor()),(screen*(if(short).8f else .7f)).toInt())
                    if(kept>cap)super.onMeasure(w,MeasureSpec.makeMeasureSpec(minOf(kept,room),MeasureSpec.EXACTLY))
                }
                return
            }
            super.onMeasure(w,MeasureSpec.makeMeasureSpec(cap,MeasureSpec.AT_MOST))
            if(measuredHeight<minOf(kept,cap))super.onMeasure(w,MeasureSpec.makeMeasureSpec(minOf(kept,cap),MeasureSpec.EXACTLY))
            kept=maxOf(kept,measuredHeight)
        }
    }.apply { orientation=LinearLayout.VERTICAL;background=shape(context.getColor(R.color.surface),dp(context,24).toFloat()) }
    /** Rounded search box. [onQuery] runs 40 ms after typing stops, and at once when the field is emptied; the keyboard opens only on tap. */
    fun search(context:Context,handler:Handler,onQuery:(String)->Unit):Pair<View,EditText> {
        val field=EditText(context).apply {
            hint=context.getString(R.string.picker_search);isSingleLine=true;textSize=16f;isSaveEnabled=false
            setTextColor(context.getColor(R.color.ink));setHintTextColor(context.getColor(R.color.muted))
            background=null;setPaddingRelative(0,0,dp(context,12),0)
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions=EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            filters=arrayOf(InputFilter.LengthFilter(512))
            setOnEditorActionListener { view,_,_ -> view.windowInsetsController?.hide(WindowInsets.Type.ime());true }
        }
        val fire=Runnable { onQuery(field.text.toString().trim()) }
        field.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {}
            override fun afterTextChanged(s:Editable?) { handler.removeCallbacks(fire);handler.postDelayed(fire,if(s.isNullOrEmpty())0L else 40L) }
        })
        val box=LinearLayout(context).apply {
            gravity=Gravity.CENTER_VERTICAL
            background=shape(context.getColor(R.color.secondary_surface),dp(context,16).toFloat()).apply { setStroke(dp(context,1),context.getColor(R.color.outline)) }
        }
        box.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_search);imageTintList=ColorStateList.valueOf(context.getColor(R.color.muted))
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(dp(context,20),dp(context,20)).apply { marginStart=dp(context,14);marginEnd=dp(context,10) })
        box.addView(field,LinearLayout.LayoutParams(0,dp(context,48),1f))
        return box to field
    }
    /** Whether the chips were shown the last time, so their room can be kept before the next read returns. */
    var filtersShown=false
    /** One chip per list a clip can be picked from: [first] for the plain list, Pinned, then each folder, in the colours the person gave them. Scrolls sideways. */
    fun filters(context:Context,first:String,pinned:Boolean,folders:List<String>,current:DaemonClient.Filter,scrolled:Int,bleed:Int,pick:(DaemonClient.Filter)->Unit):View {
        // The strip reaches [bleed] past the content on both sides; at rest its first chip stands on the content edge.
        val strip=LinearLayout(context).apply { setPaddingRelative(bleed,0,maxOf(0,bleed-dp(context,8)),0) }
        val colors=ChipColorStore(context)
        fun add(label:String,filter:DaemonClient.Filter,colorKey:String,spoken:String?=null) {
            // Capitals don’t tell folders apart, as in the list itself.
            val chosen=filter.pinnedOnly==current.pinnedOnly && filter.folder.equals(current.folder,ignoreCase=true)
            val (fill,ink)=ChipColorStore.look(context,colors.get(colorKey),chosen)
            strip.addView(TextView(context).apply {
                text=label;textSize=14f;maxLines=1;ellipsize=TextUtils.TruncateAt.END;maxWidth=dp(context,200);gravity=Gravity.CENTER;contentDescription=spoken
                minHeight=dp(context,48);minWidth=dp(context,48);setPadding(dp(context,16),0,dp(context,16),0)
                setTextColor(ink)
                // Drawn 36 dp high inside a 48 dp touch area.
                background=RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.selected)),shape(fill,dp(context,18).toFloat()),null)
                    .apply { setLayerInset(0,0,dp(context,6),0,dp(context,6)) }
                isClickable=true;isFocusable=true;isSelected=chosen;filterTouchesWhenObscured=true
                accessibilityDelegate=object:View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host:View,info:android.view.accessibility.AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host,info);info.className=RadioButton::class.java.name;info.isCheckable=true;info.isChecked=chosen
                    }
                }
                setOnClickListener { if(!chosen)pick(filter) }
            },LinearLayout.LayoutParams(-2,-2).apply { marginEnd=dp(context,8) })
        }
        add(first,DaemonClient.Filter(),ChipColorStore.ALL)
        if(pinned)add(context.getString(R.string.picker_pinned),DaemonClient.Filter(pinnedOnly=true),ChipColorStore.PINNED)
        folders.forEach { add(it,DaemonClient.Filter(folder=it),ChipColorStore.folder(it),folderSpoken(context,it)) }
        // Rebuilt after every pick: stay as far from the start as the row was scrolled ([scrolled]), in either direction of text.
        return HorizontalScrollView(context).apply { tag="quick-filters";isHorizontalScrollBarEnabled=false;addView(strip);post { scrollTo(fromStart(this,scrolled),0) } }
    }
    /** A row as the main list draws it: the title, when there is one, in its own weight one step smaller over [lines] lines of the text; what [query] found
     * is marked in the text. A small pin at the end of the row marks a pinned clip, so the text keeps all of its lines, and a lock a sensitive one.
     * Sensitive text that Privacy hides comes without its text and stays hidden.
     * A [single] row is one line in all, while the keyboard leaves little room: the title, or the text when there is none. */
    fun bind(view:TextView,row:DaemonClient.Row,showPin:Boolean,lines:Int=2,query:String="",single:Boolean=false) {
        val context=view.context
        val hidden=row.sensitive && row.preview.isEmpty()
        val preview=if(hidden)context.getString(R.string.sensitive_hidden) else row.preview
        val title=row.title?.takeIf { it.isNotBlank() }?.replace('\n',' ')
        val pin=showPin && row.pinned
        val mark=if(pin || row.sensitive)context.getDrawable(if(row.sensitive)R.drawable.ic_lock else R.drawable.ic_pin)?.mutate()?.apply {
            setTint(context.getColor(if(row.sensitive)R.color.muted else R.color.accent));setBounds(0,0,dp(context,16),dp(context,16))
        } else null
        view.setCompoundDrawablesRelative(null,null,mark,null);view.compoundDrawablePadding=dp(context,12)
        // A screen reader says "Pinned" or "Sensitive" with the row.
        view.stateDescription=if(row.sensitive)context.getString(R.string.sensitive_label) else if(pin)context.getString(R.string.picker_pinned) else null
        view.maxLines=if(single)1 else if(title!=null)lines+1 else lines
        val found=query.isNotEmpty() && !hidden && preview.contains(query,ignoreCase=true)
        if(title==null && !found){view.text=preview;return}
        view.text=SpannableStringBuilder().apply {
            if(title!=null) {
                append(title,TypefaceSpan("sans-serif-medium"),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(RelativeSizeSpan(15f/16f),0,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);if(single)return@apply;append("\n")
            }
            // The same line under each match as in the main list: it shows on the tinted rows here too.
            append(if(found)SearchMark.of(context,SearchPreview.shown(preview,query),query) else preview)
        }
    }
    /** One line for a recorder state that needs the person: its name, and its way out as a button. Gone while recording works. */
    fun stateLine(context:Context)=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(context,48);visibility=View.GONE }
    /** Fills [line] with the name and the way out of [state], both from [RecorderWords]; null hides it. A line hidden for a moment ([kept] false) is not remembered for the next panel. */
    fun showState(line:LinearLayout,state:Situation?,run:(Situation)->Unit,kept:Boolean=true) {
        val context=line.context
        val key=state?.let { listOf<Any>(it,RecorderWords.name(context,it)) }
        if(line.tag==key && (state==null)==(line.visibility==View.GONE))return
        line.tag=key;line.removeAllViews();line.visibility=if(state==null)View.GONE else View.VISIBLE
        if(kept)remember(context,state!=null)
        if(state==null)return
        val name=TextView(context).apply {
            text=RecorderWords.name(context,state);textSize=14f;setTextColor(context.getColor(R.color.ink))
            typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL);accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val label=RecorderWords.action(context,state)
        // A text button as on the app's own pages.
        val button=label?.let { Button(context).apply {
            text=it;isAllCaps=false;textSize=14f;minHeight=dp(context,48);minimumHeight=dp(context,48);minWidth=0;minimumWidth=0
            setPadding(dp(context,16),dp(context,8),dp(context,16),dp(context,8));stateListAnimator=null;filterTouchesWhenObscured=true
            typeface=Typeface.create("sans-serif",Typeface.BOLD);setTextColor(context.getColor(R.color.accent))
            background=RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.selected)),shape(Color.TRANSPARENT,dp(context,14).toFloat()),null)
            setOnClickListener { run(state) }
        } }
        // A long name and a long label do not fit side by side in a narrow panel or at a large font size: the button then stands under the name.
        val room=line.width.takeIf { it>0 } ?: (minOf(dp(context,360),context.resources.displayMetrics.widthPixels-dp(context,32))-dp(context,40))
        val beside=button==null || name.paint.measureText(name.text.toString())+button.paint.measureText(label)+dp(context,40)<=room
        line.orientation=if(beside)LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        line.gravity=if(beside)Gravity.CENTER_VERTICAL else Gravity.START
        if(!beside)name.setPadding(0,dp(context,10),0,0)
        line.addView(name,if(beside)LinearLayout.LayoutParams(0,-2,1f) else LinearLayout.LayoutParams(-1,-2))
        // Under the name the label lines up with it: the button's own padding is taken back.
        if(button!=null)line.addView(button,LinearLayout.LayoutParams(-2,-2).apply { marginStart=if(beside)dp(context,8) else -dp(context,16) })
    }
    /**
     * The state line of a panel. While the app is still reaching the recorder it cannot tell a paused one from a recording
     * one, so the line's room is kept if the last panel showed one, and a line already shown stays. The list then stays where
     * it is when the recorder answers, unless the state changed since.
     */
    fun showSituation(line:LinearLayout,state:Situation?,run:(Situation)->Unit) {
        if(state==Situation.CONNECTING) { if(line.visibility!=View.VISIBLE)line.visibility=if(line.context.getSharedPreferences(PANEL,Context.MODE_PRIVATE).getBoolean(LINE_SHOWN,false))View.INVISIBLE else View.GONE }
        else showState(line,state?.takeIf { it.needsPerson },run)
    }
    private const val PANEL="quick_panel";private const val LINE_SHOWN="state_line_shown";private const val ROWS="rows_shown"
    /** How many saved texts the last Quick copy listed, so that the next one opens at that height while it reads. */
    fun lastRows(context:Context)=context.getSharedPreferences(PANEL,Context.MODE_PRIVATE).getInt(ROWS,3)
    fun keepRows(context:Context,count:Int) {
        val prefs=context.getSharedPreferences(PANEL,Context.MODE_PRIVATE)
        if(prefs.getInt(ROWS,3)!=count)prefs.edit().putInt(ROWS,count).apply()
    }
    private fun remember(context:Context,shown:Boolean) {
        val prefs=context.getSharedPreferences(PANEL,Context.MODE_PRIVATE)
        if(prefs.getBoolean(LINE_SHOWN,false)!=shown)prefs.edit().putBoolean(LINE_SHOWN,shown).apply()
    }
    /** An empty list says what fills it; while a state line above asks for something first, that line has the word. */
    fun nothingSaved(context:Context,state:Situation?):String=
        if(state==null)"${context.getString(R.string.quick_empty)}\n${context.getString(R.string.empty_body)}" else context.getString(R.string.quick_empty)
}

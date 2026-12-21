package app.klipino.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.text.InputFilter
import android.text.InputType
import android.view.*
import android.widget.*
import app.klipino.R
import app.klipino.client.DaemonClient
import app.klipino.core.*

class HistoryHome(
    private val ui:Ui,
    menu:(View)->Unit,
    private val connect:()->Unit,
    private val openShizuku:()->Unit,
    private val help:()->Unit,
    private val recorder:()->Unit,
    private val resume:()->Unit,
    retry:()->Unit,
    load:()->Unit,
    private val diagnostics:()->Unit,
    dismissKeyboard:()->Unit,
    preview:(Long)->Unit,
    copy:(Long)->Unit,
    options:(DaemonClient.Row)->Unit,
    private val privacySettings:()->Unit={}
) {
    val root=ui.column()
    val search=EditText(ui.activity)
    val list=GestureList(ui)
    val adapter=HistoryAdapter(ui,{preview(it.id)},copy,options)
    val clear=ui.icon(R.drawable.ic_close,s(R.string.clear_search)) { search.setText("") }
    val results=ui.icon(R.drawable.ic_keyboard_down,s(R.string.show_results),dismissKeyboard)
    val more=ui.button(s(R.string.load_more),action=load)
    val hint=ui.text(s(R.string.copy_hint),13f,true)
    private val status=ui.column()
    /** A state that needs the person stays in view here, above the list; in the list's header it would scroll away with the rows. */
    private val pinned=ui.column()
    private val count=ui.text("",13f,true)
    /** On a short window the count stands at the end of the recorder's line while that is a plain line; this is that line. */
    private var countRow:View?=null
    private var countName=""
    /** On a roomier screen, the recorder's line while it records, and its name: the count joins that line only when both fit. */
    private var shareRow:LinearLayout?=null
    private var shareName:TextView?=null
    private val empty=ui.column()
    private val emptyIcon=ImageView(ui.activity)
    private val emptyTitle=ui.title(s(R.string.empty_title),Ui.SECTION)
    private val emptyBody=ui.text(s(R.string.empty_body),15f,true)
    private val progress=ProgressBar(ui.activity)
    private val retryButton=ui.button(s(R.string.try_again),action=retry)
    private val diagnosticsButton=ui.button(s(R.string.diagnostics),action=diagnostics)
    /** Under "No matching text": takes the search word away and leaves the chosen view as it is. */
    private val clearButton=ui.button(s(R.string.clear_search)) { search.setText("") }
    private val bar=LinearLayout(ui.activity)
    private val header=ui.column()
    /** A line under the fixed top part, shown once rows have scrolled under it. */
    private val edge=View(ui.activity)
    private val searchBox=LinearLayout(ui.activity)
    /** A phone on its side or a small phone: the search box takes the title row and the chips scroll with the list, so the first saved texts are in view. */
    private val compact=Ui.small(ui.activity)
    private var chipsWanted=false
    private var imageTap:(app.klipino.client.ImageStore.Image)->Unit={}
    private var imageHold:(app.klipino.client.ImageStore.Image)->Unit={}
    private val imageScroll=ImageStrip(ui.activity,{ imageTap(it) },{ imageHold(it) })
    private var searching=false
    private var renderedStatus:List<Any>?=null
    private var rerenderStatus:(()->Unit)?=null
    private var keyboardShowing=false
    private var copyableRows=false
    /** Set by the Activity. */
    var newNote:()->Unit={}
    var filterChanged:(DaemonClient.Filter)->Unit={}
    /** Opens the colour of a chip: its key in [ChipColorStore] and its name. */
    var chooseColor:(String,String)->Unit={ _,_ -> }
    var selectionAction:(Action,View)->Unit={ _,_ -> }
    enum class Action { CLOSE, ALL, COPY, PIN, SHARE, DELETE, MORE }
    var filter=DaemonClient.Filter()
    private val chips=LinearLayout(ui.activity)
    private val chipScroll=HorizontalScrollView(ui.activity)
    private var chipKey:List<Any>?=null
    private val folderOrder=FolderOrder(ui.activity)
    private val chipColors=ChipColorStore(ui.activity)
    /** Draws the chips again with what they were last given, for a colour that changed. */
    private var redraw:()->Unit={}
    private val chipReorder=ChipReorder(ui,chipScroll)
    private val selectionBar=LinearLayout(ui.activity)
    private val selectionCount=ui.title("")
    private val actions=LinearLayout(ui.activity)
    private lateinit var pinAction:Button
    private lateinit var shareAction:Button
    /** Over the selection's actions: why one of them is off. */
    private val selectionNote=ui.text("",13f,true)
    private var selecting=false
    /** The line under the list that teaches tap and hold is not shown any more once the person has used both. */
    var hintRetired=false;set(value) { field=value;updateHint() }
    /** A row was held once. At a large font size only "Hold to select" is shown, until then. */
    var heldOnce=false;set(value) { field=value;updateHint() }
    data class Anchor(val id:Long,val position:Int,val top:Int)
    fun anchor():Anchor {
        val position=list.firstVisiblePosition
        val index=position-list.headerViewsCount
        return Anchor(if(index in 0 until adapter.count)adapter.getItemId(index) else -1L,position,list.getChildAt(0)?.top?:0)
    }
    fun restore(anchor:Anchor) {
        val index=(0 until adapter.count).firstOrNull { adapter.getItemId(it)==anchor.id }
        scrollTo(if(index!=null)index+list.headerViewsCount else anchor.position.coerceIn(0,adapter.count),anchor.top)
    }
    /** Whether the list is meant to show its top. Scrolling changes that; a list that is only laid out again keeps it. */
    private var atTop=true
    /**
     * Puts the item at [position] of the list [top] pixels under the list's upper edge; 0 is what stands above the rows
     * (the recorder's state, the count, the images). After typing on a keyboard Android moves a list to a row only, and
     * would put the first row where that part should be, with the part out of view. The first row is then asked for
     * further down than that part is high: the list closes the gap above it, and the part stands at the top.
     */
    fun scrollTo(position:Int=0,top:Int=0) {
        atTop=position==0
        if(position==0 && !list.isInTouchMode && adapter.count>0)list.setSelectionFromTop(list.headerViewsCount,ui.activity.resources.displayMetrics.heightPixels)
        else list.setSelectionFromTop(position,top)
    }
    fun keyboard(showing:Boolean) {
        val closing=keyboardShowing && !showing
        if(closing)search.clearFocus()
        keyboardShowing=showing
        bar.visibility=if((showing && !compact) || selecting)View.GONE else View.VISIBLE
        selectionBar.visibility=if(selecting && !showing)View.VISIBLE else View.GONE
        header.visibility=if(showing)View.GONE else View.VISIBLE;pinned.visibility=header.visibility
        results.visibility=if(showing)View.VISIBLE else View.GONE
        // With the title row hidden the search box would touch the status bar.
        (searchBox.layoutParams as? LinearLayout.LayoutParams)?.let { it.topMargin=if(showing && !compact)ui.dp(8) else 0;searchBox.layoutParams=it }
        showChips()
        updateHint()
        // The part above the rows was folded away while the keyboard was up. After typing on a keyboard the list holds its
        // first row in place, and the part would come back above the screen: the count, the answer to the search, out of view.
        if(closing && atTop)scrollTo()
    }
    /** Copied images sit in a row above the list: tap copies one, hold opens it. */
    fun images(items:List<Pair<app.klipino.client.ImageStore.Image,android.graphics.Bitmap?>>,
        tap:(app.klipino.client.ImageStore.Image)->Unit,hold:(app.klipino.client.ImageStore.Image)->Unit) {
        // On a short window the thumbnails are at most the small size, so a saved text more fits under them.
        imageTap=tap;imageHold=hold;imageScroll.tile=ImageStrip.side(AppSettings(ui.activity).homeImages).let { if(Ui.short(ui.activity))minOf(it,ImageStrip.side("small")) else it }
        imageScroll.show(items);showImages()
    }
    private fun showImages() {
        // Also on short screens: the row scrolls away with the list, and there is no other way to reach the images there.
        imageScroll.visibility=if(!imageScroll.isEmpty && !searching && filter==DaemonClient.Filter())View.VISIBLE else View.GONE
    }
    private fun showChips() {
        chipScroll.visibility=if(chipsWanted && !(compact && keyboardShowing))View.VISIBLE else View.GONE
        // A chip is drawn 36 dp high inside a 48 dp touch area, so 6 dp of the gap under the chips is already theirs.
        // Without chips the same gap stays between the search field and the line that rows scroll under.
        val shown=chipScroll.visibility==View.VISIBLE && chipScroll.parent!==header
        header.setPadding(0,ui.dp(2),0,0)
        (edge.layoutParams as? LinearLayout.LayoutParams)?.let { it.topMargin=if(shown)0 else ui.dp(6);edge.layoutParams=it }
    }
    /** ListView gives a hidden header or footer its full height, so each sits in a host that collapses with it. */
    private fun host(view:View,inset:Int=20)=FrameLayout(ui.activity).apply { setPadding(ui.dp(inset),0,ui.dp(inset),0);addView(view,FrameLayout.LayoutParams(-1,-2)) }
    /** Relative times ("Just now") drift while the screen stays open. */
    fun refreshTimes() { adapter.refreshTimes(list);imageScroll.refreshTimes() }
    private fun updateHint() {
        val learned=if(UsageHints.shortLine(ui.activity))heldOnce else hintRetired
        hint.visibility=if(learned || selecting || !copyableRows || keyboardShowing || compact)View.GONE else View.VISIBLE
    }
    private fun s(id:Int)=ui.activity.getString(id)

    init {
        // The list, the chips and the lines at scroll edges reach into the side padding.
        root.setPadding(ui.dp(20),0,ui.dp(20),ui.dp(8));root.clipToPadding=false;root.setTag(R.id.notice_anchor,list)
        root.setBackgroundColor(ui.color(R.color.canvas));root.isFocusableInTouchMode=true
        // The root only holds focus so the search box doesn't; with a physical keyboard its highlight would tint the whole screen.
        root.defaultFocusHighlightEnabled=false
        bar.apply { gravity=Gravity.CENTER_VERTICAL;minimumHeight=ui.dp(if(compact)56 else 64) }
        if(compact)bar.addView(searchBox,LinearLayout.LayoutParams(0,-2,1f).apply { marginEnd=ui.dp(4) })
        // The name is not content: past a large font it stops growing, so it is never split across two lines.
        else bar.addView(ui.brandedTitle(s(R.string.app_name),ui.activity.resources.configuration.fontScale.let { if(it>1.3f)28f*1.3f/it else 28f }).apply {
            maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
        },LinearLayout.LayoutParams(0,-2,1f))
        bar.addView(ui.icon(R.drawable.ic_add,s(R.string.new_note)) { newNote() })
        val overflow=ui.icon(R.drawable.ic_more,s(R.string.more_options)) {}
        overflow.setOnClickListener { menu(overflow) };bar.addView(overflow);root.addView(bar)
        selectionBar.apply { gravity=Gravity.CENTER_VERTICAL;minimumHeight=ui.dp(64);visibility=View.GONE }
        selectionBar.addView(ui.icon(R.drawable.ic_close,s(R.string.cancel_selection)) { selectionAction(Action.CLOSE,selectionBar) })
        selectionCount.accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
        selectionBar.addView(selectionCount,LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=ui.dp(2) })
        selectionBar.addView(ui.button(s(R.string.select_all)) { selectionAction(Action.ALL,selectionBar) })
        // The 48 dp button starts 12 dp outside the content edge: its mark stands over the check circles of the rows.
        root.addView(selectionBar,LinearLayout.LayoutParams(-1,-2).apply { marginStart=-ui.dp(12) })
        searchBox.apply { gravity=Gravity.CENTER_VERTICAL;background=ui.field(16) }
        searchBox.addView(ImageView(ui.activity).apply {
            setImageResource(R.drawable.ic_search);imageTintList=ColorStateList.valueOf(ui.muted)
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(ui.dp(22),ui.dp(22)).apply { marginStart=ui.dp(16);marginEnd=ui.dp(10) })
        search.apply {
            hint=s(R.string.search_hint);isSingleLine=true;textSize=16f
            isSaveEnabled=false;setTextColor(ui.ink);setHintTextColor(ui.muted);background=null
            setPaddingRelative(0,ui.dp(8),ui.dp(12),ui.dp(8));inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH or android.view.inputmethod.EditorInfo.IME_FLAG_NO_FULLSCREEN or android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            filters=arrayOf(InputFilter.LengthFilter(512));minimumHeight=ui.dp(52)
        }
        searchBox.minimumHeight=ui.dp(52)
        searchBox.addView(search,LinearLayout.LayoutParams(0,-2,1f));searchBox.addView(clear)
        // 8 dp between the two buttons when both show.
        searchBox.addView(results,LinearLayout.LayoutParams(ui.dp(48),ui.dp(48)).apply { marginStart=ui.dp(8) })
        clear.visibility=View.GONE;if(!compact)root.addView(searchBox,LinearLayout.LayoutParams(-1,-2))
        // The strip scrolls to the edge of the screen; at rest its first chip stands on the content edge.
        chips.setPadding(ui.dp(20),ui.dp(4),ui.dp(12),0)
        // Chips that go on past an edge fade out there, which shows that there are more.
        chipScroll.apply { isHorizontalScrollBarEnabled=false;visibility=View.GONE;addView(chips);isHorizontalFadingEdgeEnabled=true;setFadingEdgeLength(ui.dp(24)) }
        if(!compact)root.addView(chipScroll,LinearLayout.LayoutParams(-1,-2).apply { marginStart=-ui.dp(20);marginEnd=-ui.dp(20) })
        count.setPadding(0,ui.dp(8),0,ui.dp(8))
        empty.apply {
            gravity=Gravity.CENTER;setPadding(ui.dp(16),ui.dp(16),ui.dp(16),ui.dp(36))
            addView(progress,LinearLayout.LayoutParams(ui.dp(28),ui.dp(28)))
            emptyIcon.setImageResource(R.drawable.ic_clipboard);emptyIcon.imageTintList=ColorStateList.valueOf(ui.muted)
            addView(emptyIcon,LinearLayout.LayoutParams(ui.dp(40),ui.dp(40)))
            addView(ui.space(20));emptyTitle.gravity=Gravity.CENTER;addView(emptyTitle)
            addView(ui.space(8));emptyBody.gravity=Gravity.CENTER;addView(emptyBody)
            addView(ui.space(12));addView(retryButton);addView(diagnosticsButton);addView(clearButton)
        }
        imageScroll.apply { visibility=View.GONE;setPadding(ui.dp(20),ui.dp(4),ui.dp(20),ui.dp(12));clipToPadding=false }
        fun inset()=LinearLayout.LayoutParams(-1,-2).apply { marginStart=ui.dp(20);marginEnd=ui.dp(20) }
        header.apply { setPadding(0,ui.dp(8),0,0);if(compact)addView(chipScroll);addView(status,inset());addView(count,inset());addView(imageScroll) }
        header.addOnLayoutChangeListener { _,left,_,right,_,oldLeft,_,oldRight,_ -> if(right-left!=oldRight-oldLeft)header.post { fitCount() } }
        // The list is as wide as the screen, so the thumbnails scroll to its edge. Rows, lines and the press highlight keep the page margin.
        list.apply {
            // The gap between rows stays; the list draws the line in it only between two plain rows (see GestureList.line), so no
            // line runs past or through a highlighted row. Lines are only ever drawn between rows, never by a header or a footer.
            isSaveEnabled=false;divider=ColorDrawable(Color.TRANSPARENT);dividerHeight=ui.dp(1)
            line=InsetDrawable(ColorDrawable(ui.color(R.color.divider)),ui.dp(20),0,ui.dp(20),0)
            setHeaderDividersEnabled(false);setFooterDividersEnabled(false)
            // Each row draws its own highlight, for touch, pointer and keyboard alike: the list draws none of its own over or under it.
            // Rows take keyboard focus themselves, so "View" can be reached on its own too.
            selector=ColorDrawable(Color.TRANSPARENT);itemsCanFocus=true;isVerticalScrollBarEnabled=false
            addHeaderView(host(header,0),null,false);addFooterView(host(empty),null,false);addFooterView(host(more),null,false)
            adapter=this@HistoryHome.adapter
        }
        more.visibility=View.GONE
        // Load the next page before the end is reached; the button remains for accessibility.
        list.setOnScrollListener(object:AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view:AbsListView,state:Int) {}
            override fun onScroll(view:AbsListView,first:Int,visible:Int,total:Int) {
                if(visible>0 && first+visible>=total-4 && more.visibility==View.VISIBLE && more.isEnabled)load()
                edge.visibility=if(view.canScrollVertically(-1))View.VISIBLE else View.INVISIBLE
                // Told from a list that Android only laid out again, which must not count as having been scrolled.
                if(!view.isInLayout)atTop=!view.canScrollVertically(-1)
            }
        })
        root.addView(pinned,LinearLayout.LayoutParams(-1,-2))
        edge.setBackgroundColor(ui.color(R.color.divider));edge.visibility=View.INVISIBLE
        root.addView(edge,LinearLayout.LayoutParams(-1,ui.dp(1)).apply { marginStart=-ui.dp(20);marginEnd=-ui.dp(20) })
        root.addView(list,LinearLayout.LayoutParams(-1,0,1f).apply { marginStart=-ui.dp(20);marginEnd=-ui.dp(20) })
        hint.gravity=Gravity.CENTER;hint.setPadding(0,ui.dp(12),0,ui.dp(8));root.addView(hint)
        actions.apply { visibility=View.GONE;setPadding(0,ui.dp(4),0,0) }
        // The same buttons as under a full text: one line each at every font size, grey when off, Delete in the danger colour.
        fun action(icon:Int,label:Int,which:Action,danger:Boolean=false):Button {
            lateinit var made:Button
            made=ui.tool(icon,s(label),danger=danger) { selectionAction(which,made) }
            actions.addView(made,LinearLayout.LayoutParams(0,-2,1f));return made
        }
        action(R.drawable.ic_copy,R.string.copy,Action.COPY)
        pinAction=action(R.drawable.ic_pin,R.string.pin,Action.PIN)
        shareAction=action(R.drawable.ic_share,R.string.share,Action.SHARE)
        action(R.drawable.ic_delete,R.string.delete,Action.DELETE,true)
        action(R.drawable.ic_more,R.string.more,Action.MORE)
        selectionNote.apply { visibility=View.GONE;gravity=Gravity.CENTER;setPadding(0,ui.dp(8),0,0) }
        root.addView(selectionNote);root.addView(actions,LinearLayout.LayoutParams(-1,-2))
        keyboard(false);loading()
    }
    fun loading() {
        renderedStatus=null
        shareRow=null;status.removeAllViews();pinned.removeAllViews();pinned.setPadding(0,0,0,0)
        status.addView(ui.text(s(R.string.checking),14f,true).apply { minimumHeight=ui.dp(48);gravity=Gravity.CENTER_VERTICAL })
        count.text="";empty.visibility=View.VISIBLE
        progress.visibility=View.VISIBLE;emptyIcon.visibility=View.GONE;retryButton.visibility=View.GONE;diagnosticsButton.visibility=View.GONE;clearButton.visibility=View.GONE
        emptyTitle.text=s(R.string.loading);emptyBody.text=""
    }
    /**
     * Switches between the normal top bar and the selection bars. A sensitive text cannot be pinned, and is shared only from
     * its own page: with [pinnable] or [shareable] false that action is shown off and a line above says why.
     */
    fun selection(count:Int,allPinned:Boolean,pinnable:Boolean=true,shareable:Boolean=true) {
        selecting=count>0
        pinAction.isEnabled=pinnable;shareAction.isEnabled=shareable
        selectionNote.text=listOfNotNull(if(pinnable)null else s(R.string.sensitive_not_pinnable),if(shareable)null else s(R.string.sensitive_not_shareable)).joinToString(" ")
        selectionNote.visibility=if(selecting && selectionNote.text.isNotEmpty())View.VISIBLE else View.GONE
        // Images are not part of a selection; tapping one now would copy it and leave the screen.
        imageScroll.active=!selecting
        selectionCount.text=ui.activity.resources.getQuantityString(R.plurals.selected_count,count,count)
        pinAction.text=s(if(allPinned)R.string.unpin else R.string.pin)
        actions.visibility=if(selecting)View.VISIBLE else View.GONE
        keyboard(keyboardShowing)
    }
    /** A chip in the colour the person gave it under [colorKey]. Holding it, or the screen reader's "Change colour", opens that colour. */
    private fun chip(label:String,chosen:Boolean,colorKey:String,choose:()->Unit)=ui.text(label,14f).apply {
        gravity=Gravity.CENTER;minHeight=ui.dp(48);minWidth=ui.dp(48);setPadding(ui.dp(16),0,ui.dp(16),0);maxLines=1
        val (fill,ink)=ChipColorStore.look(ui.activity,chipColors.get(colorKey),chosen)
        setTextColor(ink)
        // Drawn 36 dp high inside a 48 dp touch area.
        background=ui.ripple(fill,18).apply { setLayerInset(0,0,ui.dp(6),0,ui.dp(6)) }
        isClickable=true;isFocusable=true;isSelected=chosen
        accessibilityDelegate=object:View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host:View,info:android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host,info);info.className=RadioButton::class.java.name;info.isCheckable=true;info.isChecked=chosen
                // The hold opens the colour, which this names.
                info.removeAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK);info.isLongClickable=false
                info.addAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(R.id.chip_color_action,s(R.string.chip_color_action)))
            }
            override fun performAccessibilityAction(host:View,action:Int,args:android.os.Bundle?):Boolean {
                if(action!=R.id.chip_color_action)return super.performAccessibilityAction(host,action,args)
                chooseColor(colorKey,label);return true
            }
        }
        setOnClickListener { choose() }
        setOnLongClickListener { chooseColor(colorKey,label);true }
    }
    /** The chips are drawn again, for a colour that was changed. */
    fun recolor() { chipKey=null;redraw() }
    /** Filter chips appear only once something is pinned or filed. */
    private fun filters(pinned:Int,folders:List<String>) {
        // The chosen folder stays on show while it is empty; written another way, it is the same folder.
        val shownFolders=folderOrder.arrange(folders+listOfNotNull(filter.folder?.takeIf { chosen -> folders.none { it.equals(chosen,ignoreCase=true) } }))
        redraw={ filters(pinned,folders) }
        val key=listOf(pinned>0 || filter.pinnedOnly,shownFolders,filter,chipColors.signature(shownFolders))
        if(key==chipKey)return
        chipKey=key;chips.removeAllViews()
        chipsWanted=pinned>0 || filter.pinnedOnly || shownFolders.isNotEmpty();showChips()
        if(!chipsWanted)return
        fun add(view:View) { chips.addView(view,LinearLayout.LayoutParams(-2,-2).apply { marginEnd=ui.dp(8) }) }
        fun pick(next:DaemonClient.Filter) { if(next!=filter) { filter=next;chipKey=null;filters(pinned,folders);filterChanged(next) } }
        // The chosen chip is in view as a whole, with the page margin beside it: also after a folder was added, renamed or moved.
        chipScroll.post {
            val chosen=(0 until chips.childCount).map { chips.getChildAt(it) }.firstOrNull { it.isSelected }?:return@post
            val margin=ui.dp(20);val at=chipScroll.scrollX
            val to=if(chosen.left-margin<at)chosen.left-margin else if(chosen.right+margin>at+chipScroll.width)chosen.right+margin-chipScroll.width else at
            if(to!=at)chipScroll.scrollTo(to,0)
        }
        add(chip(s(R.string.filter_all),!filter.pinnedOnly && filter.folder==null,ChipColorStore.ALL) { pick(DaemonClient.Filter()) })
        if(pinned>0 || filter.pinnedOnly)add(chip(s(R.string.filter_pinned),filter.pinnedOnly,ChipColorStore.PINNED) { pick(DaemonClient.Filter(pinnedOnly=true)) })
        val folderChips=shownFolders.map { folder -> chip(folder,filter.folder.equals(folder,ignoreCase=true),ChipColorStore.folder(folder)) { pick(DaemonClient.Filter(folder=folder)) }
            .apply { folderSpoken(context,folder)?.let { contentDescription=it } }.also { add(it) } }
        // A folder chip that is held can be moved to another place among the folders. That order is kept on the phone.
        // Held and let go without a move, it opens its colour, as the other chips do.
        chipReorder.attach(folderChips,shownFolders,{ folder -> chooseColor(ChipColorStore.folder(folder),folder) }) { order -> folderOrder.save(order);chipKey=null;filters(pinned,folders) }
    }
    fun show(page:DaemonClient.Page,rows:List<DaemonClient.Row>,state:RecorderState,query:String) {
        val anchor=anchor()
        // A list that shows its top keeps showing it. Left to Android, a list used with a keyboard holds its first row in
        // place and lets what stands above the rows slide out of view. A list that stands further down, or a row chosen with a
        // keyboard further down, keeps its place.
        val top=atTop && anchor.position<=list.headerViewsCount && (list.isInTouchMode || list.selectedItemPosition<=list.headerViewsCount)
        adapter.shownFolder=filter.folder;adapter.replace(rows,query)
        searching=query.isNotEmpty();showImages()
        if(top)scrollTo() else if(anchor.position>0)restore(anchor)
        val total=page.status.getInt("count");val limit=page.status.getInt("limit",DEFAULT_LIMIT)
        val pinned=page.status.getInt("pinnedCount")
        filters(pinned,page.status.getStringArray("folders")?.toList().orEmpty())
        val res=ui.activity.resources
        val word=if(query.length>24)query.take(24)+"…" else query;val place=filter.folder?:s(R.string.filter_pinned)
        // Pinned and filed items don't count towards the limit; filed ones that aren't pinned are counted on their own.
        val filed=(page.status.getInt("protectedCount",pinned)-pinned).coerceAtLeast(0)
        val saved=if(limit>=UNLIMITED)res.getQuantityString(R.plurals.count_saved,total,total)
            else res.getQuantityString(R.plurals.saved_count,total-pinned-filed,total-pinned-filed,limit)
        val withPins=listOfNotNull(saved,if(pinned>0)res.getQuantityString(R.plurals.pinned_count,pinned,pinned) else null,
            if(filed>0 && limit<UNLIMITED)res.getQuantityString(R.plurals.protect_in_folders,filed,filed) else null).joinToString(" · ")
        // Filtered views show only what is in view; the full totals belong to the unfiltered list.
        val counts=when {
            query.isEmpty() && filter==DaemonClient.Filter()->withPins
            query.isEmpty() && filter.pinnedOnly->res.getQuantityString(R.plurals.pinned_count,page.total,page.total)
            query.isEmpty() && filter.folder!=null->res.getQuantityString(R.plurals.in_folder,page.total,page.total,filter.folder)
            // A search word stays on until it is cleared, so the count says what the list is narrowed to.
            filter==DaemonClient.Filter()->res.getQuantityString(R.plurals.matches_for,page.total,page.total,word)
            else->res.getQuantityString(R.plurals.matches_for_in,page.total,page.total,word,place)
        }
        count.text=if(page.issue.isNotEmpty())"" else counts
        // "0 matches" over "No matching text" says the same thing twice.
        count.visibility=if(rows.isEmpty() && query.isNotEmpty())View.GONE else View.VISIBLE;describeCount()
        more.visibility=if(rows.size<page.total)View.VISIBLE else View.GONE;more.isEnabled=true
        empty.visibility=if(rows.isEmpty())View.VISIBLE else View.GONE;progress.visibility=View.GONE;emptyIcon.visibility=View.VISIBLE
        val failed=page.issue.isNotEmpty()
        copyableRows=rows.isNotEmpty() && !failed;updateHint()
        val filtered=filter!=DaemonClient.Filter()
        emptyTitle.text=s(if(failed)R.string.history_failed else if(query.isNotEmpty())R.string.no_matches
            else if(filter.pinnedOnly)R.string.empty_pinned else if(filtered)R.string.empty_folder else R.string.empty_title)
        emptyBody.text=if(!failed && query.isNotEmpty())(if(filtered)ui.activity.getString(R.string.no_match_in,word,place) else ui.activity.getString(R.string.no_match_all,word)) else s(when {
            failed->R.string.files_preserved
            filter.pinnedOnly->R.string.empty_pinned_body
            filtered->R.string.empty_folder_body
            state==RecorderState.PAUSED->R.string.port_empty_paused
            page.offline->R.string.port_empty_offline
            state in listOf(RecorderState.RECORDING,RecorderState.LISTENING)->R.string.empty_body
            else->R.string.port_empty_setup
        })
        emptyIcon.setImageResource(if(failed)R.drawable.ic_warning else if(query.isNotEmpty())R.drawable.ic_search else R.drawable.ic_clipboard)
        retryButton.visibility=if(failed)View.VISIBLE else View.GONE
        diagnosticsButton.visibility=if(failed)View.VISIBLE else View.GONE
        clearButton.visibility=if(!failed && query.isNotEmpty())View.VISIBLE else View.GONE
        val skipped=if(page.offline || page.status.getBoolean("captureSensitive") || AppSettings(ui.activity).sensitiveHintHidden)0
            else page.status.getLong("sensitiveSkipped").coerceIn(0,Int.MAX_VALUE.toLong()).toInt()
        val now=situationOf(page.status,state)
        rerenderStatus={ renderedStatus=null;status(now,total>0,0) }
        status(now,total>0,skipped)
        fitCount()
    }
    /** The one tap that gets recording going again (its label and what it does), when there is one. */
    var recorderFix:Pair<String,()->Unit>?=null;private set
    /** What the way out of a state does on this page. */
    private fun way(state:Situation):(()->Unit)?=when(state.way) {
        WayOut.NONE->null
        WayOut.RESUME->resume
        WayOut.START,WayOut.ALLOW,WayOut.TRY_AGAIN->connect
        WayOut.OPEN_SERVICE_APP->openShizuku
        WayOut.SETUP_GUIDE->help
        WayOut.DIAGNOSTICS->diagnostics
    }
    /**
     * The state under its one name with its one way out, both from [RecorderWords]. Tapping it opens the Recorder sheet in every state.
     * While recording works it is a quiet line that scrolls with the list. A state that needs the person stays above the list;
     * with nothing saved yet there is room for a card that also says what the state means.
     */
    private fun status(state:Situation,hasHistory:Boolean,skipped:Int=0) {
        val name=RecorderWords.name(ui.activity,state);val label=RecorderWords.action(ui.activity,state);val fix=way(state)
        val key=listOf<Any>(state,hasHistory,skipped,name,label.orEmpty())
        if(renderedStatus==key)return
        renderedStatus=key;recorderFix=if(label!=null && fix!=null)label to fix else null
        status.removeAllViews();pinned.removeAllViews();status.setPadding(0,0,0,0);pinned.setPadding(0,0,0,0)
        if(count.parent!==header) { (count.parent as? ViewGroup)?.removeView(count);count.gravity=Gravity.START;header.addView(count,header.indexOfChild(status)+1,LinearLayout.LayoutParams(-1,-2).apply { marginStart=ui.dp(20);marginEnd=ui.dp(20) }) }
        countRow=null;countName=name;shareRow=null;shareName=null
        if(!hasHistory && !state.working && state!=Situation.PAUSED) {
            val box=ui.column().apply { background=ui.ripple(ui.color(R.color.secondary_surface),16);setPadding(ui.dp(16),ui.dp(12),ui.dp(16),ui.dp(8)) }
            box.addView(ui.title(name,Ui.ITEM));box.addView(ui.space(4));box.addView(ui.text(RecorderWords.meaning(ui.activity,state),14f,true))
            // As tall as a button also while only the spinner is in it: the card keeps its height from "stopped" to "connecting".
            val actions=LinearLayout(ui.activity).apply {
                orientation=if(ui.activity.resources.configuration.fontScale>1.3f)LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                gravity=Gravity.CENTER_VERTICAL;minimumHeight=ui.dp(48)
            }
            if(state==Situation.CONNECTING)actions.addView(ProgressBar(ui.activity).apply { isIndeterminate=true },LinearLayout.LayoutParams(ui.dp(24),ui.dp(36)))
            // One main action. Only a failure, whose cause the app cannot name, also leads to the page that can.
            recorderFix?.let { (text,run) -> actions.addView(ui.button(text,primary=true,action=run)) }
            if(state==Situation.FAILED)actions.addView(ui.button(s(R.string.diagnostics),action=diagnostics))
            if(actions.childCount>0) { box.addView(ui.space(8));box.addView(ui.gaps(actions)) }
            box.setOnClickListener { recorder() };box.isFocusable=true;box.contentDescription="$name. ${s(R.string.recorder)}"
            status.setPadding(0,0,0,ui.dp(12));status.addView(box);return
        }
        val row=LinearLayout(ui.activity).apply { gravity=Gravity.CENTER_VERTICAL;minimumHeight=ui.dp(48) }
        // Green while it works, a pause sign while paused, red for a fault, an empty ring for a stop or a step the person chose.
        if(state==Situation.PAUSED)row.addView(ImageView(ui.activity).apply {
            setImageResource(R.drawable.ic_pause);imageTintList=ColorStateList.valueOf(ui.ink)
        },LinearLayout.LayoutParams(ui.dp(18),ui.dp(18)).apply { marginEnd=ui.dp(10) })
        else row.addView(View(ui.activity).apply {
            background=if(state.working)ui.shape(ui.accent,4) else if(state.fault)ui.shape(ui.color(R.color.danger),4) else ui.shape(Color.TRANSPARENT,4,ui.muted)
        },LinearLayout.LayoutParams(ui.dp(7),ui.dp(7)).apply { marginEnd=ui.dp(10) })
        val text=ui.text(name,14f)
        row.addView(text,LinearLayout.LayoutParams(0,-2,1f))
        row.setOnClickListener { recorder() };row.isFocusable=true;row.contentDescription="$name. ${s(R.string.recorder)}"
        val button=recorderFix?.let { (text,run) -> ui.button(text,action=run) }
        if(!state.needsPerson) {
            row.background=ui.ripple(Color.TRANSPARENT);status.addView(row)
            // On a short window or a small phone the count shares this line, so a saved text more is in view. The name keeps
            // its words whole and the count wraps under itself if it has to.
            if(compact) {
                header.removeView(count);count.gravity=Gravity.END;text.layoutParams=LinearLayout.LayoutParams(-2,-2)
                row.addView(count,LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=ui.dp(12) });countRow=row;describeCount()
            } else if(state.working) { shareRow=row;shareName=text;fitCount() }
            sensitiveHint(skipped);return
        }
        // Nothing is saved in this state: the line gets a surface of its own so it is not taken for "Recording".
        text.typeface=android.graphics.Typeface.create("sans-serif-medium",android.graphics.Typeface.NORMAL)
        val holder=ui.column().apply { background=ui.ripple(ui.color(R.color.secondary_surface),14);setPadding(ui.dp(14),0,ui.dp(2),0) }
        holder.setOnClickListener { recorder() };holder.addView(row)
        if(button!=null) {
            // A long name and a long label do not fit side by side on a narrow screen or at a large font size: the button then stands under the name.
            val room=ui.activity.resources.displayMetrics.widthPixels-ui.dp(40+16+28)
            if(text.paint.measureText(name)+button.paint.measureText(button.text.toString())+ui.dp(32)<=room)row.addView(button)
            else { row.minimumHeight=0;row.setPadding(0,ui.dp(14),0,0);holder.addView(button,LinearLayout.LayoutParams(-2,-2).apply { marginStart=ui.dp(2) }) }
        }
        val place=if(hasHistory)pinned else status
        place.setPadding(0,ui.dp(6),0,ui.dp(8));place.addView(holder)
        if(state==Situation.PAUSED)sensitiveHint(skipped)
    }
    /**
     * While recording works, the count stands at the end of the recorder's line when both fit there whole, with room to spare,
     * at their real text, number format and font size; otherwise it keeps its own line under it. Checked again whenever the
     * count changes and when the screen's width does.
     */
    private fun fitCount() {
        val row=shareRow ?: return;val name=shareName ?: return
        val room=(if(header.width>0)header.width else ui.dp(minOf(ui.activity.resources.configuration.screenWidthDp,Ui.MAX_WIDTH)))-ui.dp(40)
        val words=count.text.toString()
        // The dot and its gap, the name, the gap before the count, and 16 dp to spare.
        val fits=count.visibility==View.VISIBLE && words.isNotEmpty() &&
            ui.dp(7+10)+name.paint.measureText(name.text.toString())+ui.dp(12+16)+count.paint.measureText(words)<=room
        if(fits==(count.parent===row)) { describeCount();return }
        (count.parent as? ViewGroup)?.removeView(count)
        if(fits) {
            name.layoutParams=LinearLayout.LayoutParams(-2,-2);count.gravity=Gravity.END
            row.addView(count,LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=ui.dp(12) });countRow=row
        } else {
            name.layoutParams=LinearLayout.LayoutParams(0,-2,1f);count.gravity=Gravity.START
            header.addView(count,header.indexOfChild(status)+1,LinearLayout.LayoutParams(-1,-2).apply { marginStart=ui.dp(20);marginEnd=ui.dp(20) })
            countRow=null;row.contentDescription="$countName. ${s(R.string.recorder)}"
        }
        describeCount()
    }
    /** A line that holds the count says it too, after the recorder's state. */
    private fun describeCount() {
        countRow?.contentDescription=listOf(countName,s(R.string.recorder),count.text.toString().takeIf { count.visibility==View.VISIBLE }.orEmpty()).filter { it.isNotEmpty() }.joinToString(". ")
    }
    /** Explains skipped private copies (for example private browsing) instead of failing silently. */
    private fun sensitiveHint(skipped:Int) {
        if(skipped<=0)return
        val box=ui.column().apply { background=ui.shape(ui.color(R.color.secondary_surface),16);setPadding(ui.dp(16),ui.dp(12),ui.dp(16),ui.dp(4)) }
        box.addView(ui.text(ui.activity.resources.getQuantityString(R.plurals.sensitive_skipped_hint,skipped,skipped),14f,true))
        val actions=LinearLayout(ui.activity).apply {
            orientation=if(ui.activity.resources.configuration.fontScale>1.3f)LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
        }
        actions.addView(ui.button(s(R.string.sensitive_hint_settings),action=privacySettings))
        actions.addView(ui.button(s(R.string.sensitive_hint_hide)) { AppSettings(ui.activity).sensitiveHintHidden=true;rerenderStatus?.invoke() })
        box.addView(ui.gaps(actions));status.setPadding(0,status.paddingTop,0,ui.dp(8));status.addView(box)
    }
}

package app.klipino.ui

import android.content.res.ColorStateList
import android.graphics.Color
import android.text.Spanned
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import app.klipino.client.DaemonClient
import app.klipino.R
import app.klipino.core.SearchPreview
import app.klipino.core.inChosenOrder

class HistoryAdapter(private val ui:Ui,private val preview:(DaemonClient.Row)->Unit,private val copy:(Long)->Unit,private val options:(DaemonClient.Row)->Unit):BaseAdapter() {
    private val context get()=ui.activity
    private var rows:List<DaemonClient.Row> = emptyList()
    private var query=""
    /** Selected entry ids, in the order they were picked. */
    val selected=LinkedHashSet<Long>()
    val selecting get()=selected.isNotEmpty()
    var selectionChanged:()->Unit={}
    /** Whether a row may be deleted with a swipe, and whether it may be carried to another place. Set by the screen that owns the list. */
    var canDelete:(DaemonClient.Row)->Boolean={ false }
    var canMove:(DaemonClient.Row)->Boolean={ false }
    /** A row was swiped away. */
    var deleted:(DaemonClient.Row)->Unit={}
    /** A row was put down in the place of another: the id it had, and the id of its new place. */
    var moved:(Long,Long)->Unit={ _,_ -> }
    private var waiting:Pair<List<DaemonClient.Row>,String>?=null
    /** While a row is swiped or carried, new rows wait: binding them to the views under the finger would break the gesture. */
    var busy=false
        set(value) { field=value;if(!value)waiting?.let { waiting=null;replace(it.first,it.second) } }
    /** The row that is being carried, or -1. Its own view is hidden; the list shows a picture of it under the finger. */
    var carried=-1L;private set
    private var before:List<DaemonClient.Row>?=null
    fun rowOf(view:View)=(view.tag as? Holder)?.row
    fun indexOf(id:Long)=rows.indexOfFirst { it.id==id }
    fun shown()=rows
    fun pickUp(id:Long) { before=rows;carried=id;busy=true }
    /** Moves the row at [from] to [to]; the rows between close up behind it. */
    fun shift(from:Int,to:Int) { rows=rows.toMutableList().apply { add(to,removeAt(from)) };notifyDataSetChanged() }
    /** A carry that was taken away: every row goes back to the place it had when the carry began. */
    fun unshift() { before?.let { rows=it;notifyDataSetChanged() } }
    /**
     * Ends a carry. The recorder stores a move by leaving every id in its place and moving the contents, so the same is
     * done here: the list then already shows the rows the next read returns, and nothing jumps when that read arrives.
     */
    fun putDown() {
        val old=before ?: return
        val id=carried;val to=indexOf(id);val from=old.indexOfFirst { it.id==id }
        before=null;carried=-1
        val changed=from>=0 && to>=0 && from!=to && old.size==rows.size
        if(changed) { waiting=null;rows=rows.mapIndexed { index,row -> if(row.id==old[index].id)row else row.copy(id=old[index].id) } }
        notifyDataSetChanged();busy=false
        // A carry never leaves selection mode on, also when it began on the one selected row.
        clearSelection()
        if(changed)moved(id,old[to].id)
    }
    /** One place up or down without a gesture, for the accessibility actions of a row. */
    private fun step(row:DaemonClient.Row,by:Int):Boolean {
        val at=indexOf(row.id)
        if(busy || !canMove(row) || at<0 || at+by !in rows.indices)return false
        pickUp(row.id);shift(at,at+by);putDown();return true
    }
    fun replace(value:List<DaemonClient.Row>,search:String="") {
        if(busy) { waiting=value to search;return }
        rows=value;query=search
        val before=selected.size
        if(selected.isNotEmpty())selected.retainAll(value.mapTo(HashSet()) { it.id })
        notifyDataSetChanged()
        if(selected.size!=before)selectionChanged()
    }
    /** Chosen again after it was let go, a row goes to the end of the order. */
    fun toggle(id:Long) { if(!selected.remove(id))selected.add(id);notifyDataSetChanged();selectionChanged() }
    /** The rows not chosen yet follow the chosen ones, oldest first. */
    fun selectAll() { rows.sortedBy { it.time }.forEach { selected.add(it.id) };notifyDataSetChanged();selectionChanged() }
    fun clearSelection() { if(selected.isEmpty())return;selected.clear();notifyDataSetChanged();selectionChanged() }
    /** The chosen rows in the order they were chosen. */
    fun selectedRows()=inChosenOrder(rows,selected) { it.id }
    private val times=HashMap<Long,String>()
    private var timesAt=0L
    /** Relative times, cached for a few seconds by age in minutes (formatting is the costliest part of a row). */
    private fun timeLabel(time:Long):String {
        val now=System.currentTimeMillis()
        if(now-timesAt !in 0 until 10_000L){times.clear();timesAt=now}
        return times.getOrPut(Math.floorDiv(timesAt-time,DateUtils.MINUTE_IN_MILLIS)) { relativeTime(context,time,timesAt) }
    }
    /** The folder whose items are on show: its name is on the chosen chip, so rows do not repeat it. */
    var shownFolder:String?=null
    private fun meta(row:DaemonClient.Row,time:String):String {
        // Sensitive text that is shown says so in front of its time; hidden, its line says it already.
        val shown=if(row.sensitive && !hidden(row))context.getString(R.string.sensitive_tag,time) else time
        return if(row.folder==null || row.folder.equals(shownFolder,ignoreCase=true))shown else "$shown · ${row.folder}"
    }
    /** Updates the times of the rows on screen in place, without rebinding the list. */
    fun refreshTimes(parent:ViewGroup) {
        for(index in 0 until parent.childCount) {
            val holder=parent.getChildAt(index).tag as? Holder ?: continue
            val row=holder.row ?: continue
            val time=timeLabel(row.time)
            if(holder.meta.text.toString()!=meta(row,time))bind(holder,row,time)
        }
    }
    /** The entry that is briefly highlighted, or null. Kept by id, so a row that is meanwhile bound to another entry is not lit. */
    private var flashed:Long?=null
    private val holders=ArrayList<Holder>()
    private val unflash=Runnable { flashed=null;holders.forEach(::paint) }
    /** Briefly highlights one row (after copying, or "Show in timeline") without rebinding the list. */
    fun flash(view:View) {
        val holder=view.tag as? Holder ?: return
        flashed=holder.row?.id ?: return;holders.forEach(::paint)
        view.removeCallbacks(unflash);view.postDelayed(unflash,400)
    }
    /** Whether the row that [view] shows has its highlight on: held, pointed at, focused, chosen or flashing. The lines beside it step aside then. */
    fun lit(view:View):Boolean { val holder=view.tag as? Holder ?: return false;return holder.lit || view.isPressed || view.isHovered || view.isFocused }
    /** Fills the row's shape while its entry is chosen or flashing. Only the fill changes; the shape and its bounds stay. */
    private fun paint(holder:Holder) {
        val id=holder.row?.id;val lit=id!=null && (id in selected || id==flashed)
        if(lit==holder.lit)return
        holder.lit=lit;holder.fill.setColor(if(lit)context.getColor(R.color.selected) else Color.TRANSPARENT)
        (holder.root.parent as? View)?.invalidate()
    }
    override fun getCount()=rows.size
    override fun getItem(position:Int)=rows[position]
    override fun getItemId(position:Int)=rows[position].id
    override fun hasStableIds()=true
    private fun dp(value:Int)=(context.resources.displayMetrics.density*value).toInt()

    private inner class Holder {
        var row:DaemonClient.Row?=null
        var shown:CharSequence?=null
        var titled:CharSequence?=null
        var marked=0
        /** What the check circle currently shows; null until first shown. */
        var checked:Boolean?=null
        /** Whether [fill] has the colour of a chosen or flashing entry. */
        var lit=false
        val ring by lazy { ui.shape(Color.TRANSPARENT,12,ui.muted) }
        val filled by lazy { ui.shape(ui.accent,12) }
        val fill=android.graphics.drawable.GradientDrawable().apply { cornerRadius=dp(12).toFloat();setColor(Color.TRANSPARENT) }
        /**
         * The row's one highlight. Pointing, pressing, keyboard focus, being chosen and the brief flash all use this shape: a
         * rounded surface 12 dp from the screen's edges, 8 dp past the text, and 2 dp inside the row at the top and bottom, so
         * chosen neighbours stay two shapes with the page between them. Pressing a chosen row deepens it in the accent colour.
         */
        fun face():android.graphics.drawable.Drawable {
            val ink=ColorStateList(arrayOf(intArrayOf(android.R.attr.state_activated),intArrayOf()),intArrayOf((ui.accent and 0xFFFFFF) or (0x24 shl 24),context.getColor(R.color.selected)))
            val ripple=android.graphics.drawable.RippleDrawable(ink,android.graphics.drawable.LayerDrawable(arrayOf(fill,edge(12))),round(Color.WHITE,12))
            return android.graphics.drawable.LayerDrawable(arrayOf(ripple)).apply { setLayerInset(0,dp(12),dp(2),dp(12),dp(2)) }
        }
        fun round(color:Int,radius:Int,stroke:Int=0)=android.graphics.drawable.GradientDrawable().apply { cornerRadius=dp(radius).toFloat();setColor(color);if(stroke>0)setStroke(stroke,ui.accent) }
        /** A keyboard puts a clear edge on what it is on; a finger or a pointer never does. */
        fun edge(radius:Int)=android.graphics.drawable.StateListDrawable().apply { addState(intArrayOf(android.R.attr.state_focused),round(Color.TRANSPARENT,radius,dp(2))) }
        val root=object:LinearLayout(context) {
            // The lines between rows are drawn by the list, which hides the ones beside a highlighted row.
            override fun drawableStateChanged() { super.drawableStateChanged();(parent as? View)?.invalidate() }
            // A mouse pointer over the row lights the row as a whole, also over "View", which then shows that it is the one pointed
            // at. Other hover events, such as a screen reader's exploration by touch, still reach "View" itself.
            private fun pointer(event:MotionEvent)=isClickable && event.isFromSource(InputDevice.SOURCE_MOUSE)
            override fun onInterceptHoverEvent(event:MotionEvent)=pointer(event)
            override fun onHoverEvent(event:MotionEvent):Boolean {
                val handled=super.onHoverEvent(event)
                if(!pointer(event))return handled
                val inside=event.actionMasked!=MotionEvent.ACTION_HOVER_EXIT && event.x>=0 && event.y>=0 && event.x<width && event.y<height
                if(isHovered!=inside)isHovered=inside
                val over=inside && view.visibility==View.VISIBLE && event.x>=view.left && event.x<view.right && event.y>=view.top && event.y<view.bottom
                if(view.isHovered!=over)view.isHovered=over
                return handled
            }
        }
        val check=ImageView(context)
        val title=ui.title("",Ui.ITEM).apply { maxLines=1;ellipsize=TextUtils.TruncateAt.END }
        val text=ui.text("",16f).apply { ellipsize=TextUtils.TruncateAt.END }
        val pin=ImageView(context)
        val meta=ui.text("",13f,true).apply { maxLines=1;ellipsize=TextUtils.TruncateAt.END }
        val view=ui.button(context.getString(R.string.port_view)) {}
        init {
            root.apply { orientation=LinearLayout.HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;setPadding(dp(20),dp(14),dp(20),dp(14)) }
            check.setPadding(dp(3),dp(3),dp(3),dp(3))
            root.addView(check,LinearLayout.LayoutParams(dp(24),dp(24)).apply { marginEnd=dp(14) })
            val body=ui.column().apply {
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                addView(title);addView(text)
                val line=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL;setPadding(0,dp(6),0,0) }
                line.addView(pin,LinearLayout.LayoutParams(dp(14),dp(14)).apply { marginEnd=dp(4) })
                line.addView(meta,LinearLayout.LayoutParams(0,-2,1f));addView(line)
            }
            root.addView(body,LinearLayout.LayoutParams(0,-2,1f))
            view.apply {
                setCompoundDrawablesRelativeWithIntrinsicBounds(0,R.drawable.ic_eye,0,0)
                // Quiet at rest; in the accent colour while pointed at, focused or pressed.
                val emphasis=ColorStateList(arrayOf(intArrayOf(android.R.attr.state_hovered),intArrayOf(android.R.attr.state_focused),intArrayOf(android.R.attr.state_pressed),intArrayOf()),intArrayOf(ui.accent,ui.accent,ui.accent,ui.muted))
                compoundDrawableTintList=emphasis
                setTextColor(emphasis);textSize=12f;setPadding(dp(8),dp(4),dp(8),dp(4));isFocusable=true
                // Its own edge under a keyboard, inside the row's shape, so the row and "View" are told apart.
                background=android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.selected)),edge(14),round(Color.WHITE,14))
                minWidth=dp(48);minimumWidth=dp(48)
                // Past font size 1.3 the label would take the width the saved text needs: the eye alone stands for it, centred
                // in its 48 dp, and the button keeps its spoken name.
                if(context.resources.configuration.fontScale>1.3f) {
                    text="";setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_eye,0,0,0);compoundDrawablePadding=0;setPadding(dp(12),dp(12),dp(12),dp(12))
                }
            }
            root.addView(view,LinearLayout.LayoutParams(-2,-2))
            // "View" is taken out while selecting and its room goes to the text. A row of one line is as high as that button, with or without it.
            view.measure(0,0);root.minimumHeight=view.measuredHeight+dp(28)
            root.tag=this
            root.isFocusable=true;root.background=face()
            holders.add(this)
            check.imageTintList=ColorStateList.valueOf(context.getColor(R.color.on_accent))
            // Listeners and the accessibility delegate are made once and read the bound row.
            root.setOnClickListener { row?.let { copy(it.id) } }
            // A sideways drag is no tap: the list leaves it alone, so the row lets it go itself.
            ClipViews.tapOnly(root)
            // Select on the platform long press. For touch, the list can also track a subsequent drag.
            root.setOnLongClickListener { row?.let { held -> (root.parent as? GestureList)?.hold(root);options(held) };true }
            view.setOnClickListener { row?.let(preview) }
            // A keyboard reaches "View" from its row with the arrow that points at it, and goes back with the other arrow.
            fun towards()=if(root.layoutDirection==View.LAYOUT_DIRECTION_RTL)KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT
            root.setOnKeyListener { _,code,event -> event.action==KeyEvent.ACTION_DOWN && code==towards() && view.visibility==View.VISIBLE && view.requestFocus() }
            view.setOnKeyListener { _,code,event -> event.action==KeyEvent.ACTION_DOWN && code==(if(towards()==KeyEvent.KEYCODE_DPAD_RIGHT)KeyEvent.KEYCODE_DPAD_LEFT else KeyEvent.KEYCODE_DPAD_RIGHT) && root.requestFocus() }
            root.accessibilityDelegate=object:View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host:View,info:AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host,info)
                    info.className=if(selecting)CheckBox::class.java.name else Button::class.java.name
                    if(selecting) { info.isCheckable=true;info.isChecked=row?.id in selected }
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.action_view_text,context.getString(R.string.view_full)))
                    info.addAction(AccessibilityNodeInfo.AccessibilityAction(AccessibilityNodeInfo.ACTION_LONG_CLICK,context.getString(R.string.select)))
                    // What the swipe and the carry do, for someone who does not use gestures.
                    val shown=row ?: return
                    if(canDelete(shown))info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.action_delete_entry,context.getString(R.string.delete)))
                    if(!busy && canMove(shown)) {
                        val at=indexOf(shown.id)
                        if(at>0)info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.action_move_entry_up,context.getString(R.string.move_up)))
                        if(at in 0 until rows.lastIndex)info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.action_move_entry_down,context.getString(R.string.move_down)))
                    }
                }
                override fun performAccessibilityAction(host:View,action:Int,args:android.os.Bundle?):Boolean {
                    if(action==R.id.action_view_text){row?.let(preview);return true}
                    if(action==R.id.action_delete_entry) { row?.takeIf { !busy && canDelete(it) }?.let(deleted);return true }
                    if(action==R.id.action_move_entry_up || action==R.id.action_move_entry_down) {
                        if(row?.let { step(it,if(action==R.id.action_move_entry_up)-1 else 1) }==true)host.announceForAccessibility(context.getString(R.string.moved))
                        return true
                    }
                    return super.performAccessibilityAction(host,action,args)
                }
            }
        }
        /** The row's own delegate. The list takes it away from a row it puts aside, as on every rebuild, selecting on or off
         * included, and gives the row its plain one: a screen reader then hears an unchecked item without the row's actions. */
        val spoken=root.accessibilityDelegate
    }

    override fun getView(position:Int,convertView:View?,parent:ViewGroup):View {
        val holder=(convertView?.tag as? Holder)?:Holder()
        val row=getItem(position)
        // Hidden sensitive text is never shown or spoken in the list; View opens it on request.
        val hidden=hidden(row)
        val label=label(row)
        // Plain strings keep TextView on its fast static layout; marks only while searching.
        val shown:CharSequence=if(hidden)label else SearchMark.of(ui,SearchPreview.shown(label,query),query)
        val recycled=holder.row?.id!=row.id
        holder.row=row
        if(holder.root.accessibilityDelegate!==holder.spoken)holder.root.accessibilityDelegate=holder.spoken
        val alpha=if(row.id==carried)0f else 1f
        if(holder.root.alpha!=alpha)holder.root.alpha=alpha
        holder.title.visibility=if(row.title==null)View.GONE else View.VISIBLE
        // A match in the title is marked like one in the text.
        val titled=row.title?.let { SearchMark.of(ui,it,query) }
        if(titled!=null && (titled!=holder.titled || titled is Spanned)) { holder.title.text=titled;holder.titled=titled }
        if(shown!=holder.shown || shown is Spanned){holder.text.text=shown;holder.shown=shown}
        // A sensitive text has a lock in front of its time. The line that stands for a hidden one is not what was copied: it is drawn in the quieter colour.
        val mark=if(hidden)3 else if(row.sensitive)2 else if(row.pinned)1 else 0
        if(mark!=holder.marked) {
            holder.marked=mark;holder.text.setTextColor(if(hidden)ui.muted else ui.ink)
            if(mark!=0) { holder.pin.setImageResource(if(row.sensitive)R.drawable.ic_lock else R.drawable.ic_pin);holder.pin.imageTintList=ColorStateList.valueOf(if(row.sensitive)ui.muted else ui.accent) }
        }
        val lines=if(row.title==null)3 else 2
        if(holder.text.maxLines!=lines)holder.text.maxLines=lines
        holder.pin.visibility=if(mark!=0)View.VISIBLE else View.GONE
        val chosen=row.id in selected
        holder.check.visibility=if(selecting)View.VISIBLE else View.GONE
        // While selecting the text takes the room of "View", which cannot be used then.
        holder.view.visibility=if(selecting)View.GONE else View.VISIBLE
        if(selecting && holder.checked!=chosen) {
            holder.check.background=if(chosen)holder.filled else holder.ring
            if(chosen)holder.check.setImageResource(R.drawable.ic_check) else holder.check.setImageDrawable(null)
            holder.checked=chosen
        }
        // Activated tints the press of a chosen row; the fill shows the choice. A recycled row lets go of a pointer it no longer has.
        if(holder.root.isActivated!=chosen)holder.root.isActivated=chosen
        if(recycled) { holder.root.isHovered=false;holder.view.isHovered=false }
        paint(holder)
        bind(holder,row,timeLabel(row.time))
        holder.root.stateDescription=if(selecting)context.getString(if(chosen)R.string.selected else R.string.not_selected) else null
        return holder.root
    }
    /** A sensitive text comes without its text when Privacy hides it, and its row then says so instead. */
    private fun hidden(row:DaemonClient.Row)=row.sensitive && row.preview.isEmpty()
    private fun label(row:DaemonClient.Row)=if(hidden(row))context.getString(R.string.sensitive_hidden) else row.preview
    /** The time line and the spoken labels that include it. */
    private fun bind(holder:Holder,row:DaemonClient.Row,time:String) {
        val `when`=meta(row,time)
        if(holder.meta.text.toString()!=`when`)holder.meta.text=`when`
        val label=label(row)
        val what=if(row.title==null && !row.pinned)label else listOfNotNull(row.title,label,context.getString(R.string.pinned).takeIf { row.pinned }).joinToString(". ")
        holder.view.contentDescription=context.getString(R.string.port_view_entry,label,time)
        holder.root.contentDescription=if(selecting)"$what · ${`when`}" else context.getString(R.string.port_copy_entry,what,`when`)
    }
}

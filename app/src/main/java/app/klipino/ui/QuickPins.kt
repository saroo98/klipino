package app.klipino.ui

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import app.klipino.R
import app.klipino.client.DaemonClient
import kotlin.math.abs

/**
 * Quick copy's pinned shortcuts, in both Quick copy windows: the pinned entries that lead the plain list ([QuickList.split]) on
 * one row that scrolls sideways, then a "Recent" heading over the newest texts. Each is a one-line label with a pin, drawn
 * [DRAWN] dp high inside a 48 dp touch area with soft corners, so it does not look like the round filter chips. A tap hands the
 * entry to [pick], exactly as a tap on its row would: the whole text is read by its id and copied, never the label.
 * The row reaches [bleed] past the content edge on both sides, as the chips and the images do; whoever holds it lets it draw there.
 */
@SuppressLint("ViewConstructor") // Built in code only; no layout inflates it.
internal class QuickPins(context:Context,private val bleed:Int,private val pick:(DaemonClient.Row)->Unit):LinearLayout(context) {
    private val strip=object:LinearLayout(context) {
        private val slop=ViewConfiguration.get(context).scaledTouchSlop
        private var downX=0f;private var downY=0f
        // Only a tap picks. A drag that the row or the list does not take as a scroll (when there is not enough to scroll)
        // is taken here, so the shortcut under it is let go without a pick, as when a scroll takes it.
        override fun onInterceptTouchEvent(event:MotionEvent):Boolean {
            if(event.actionMasked==MotionEvent.ACTION_DOWN) { downX=event.x;downY=event.y }
            return event.actionMasked==MotionEvent.ACTION_MOVE && (abs(event.x-downX)>slop || abs(event.y-downY)>slop)
        }
    }.apply { setPaddingRelative(bleed,0,maxOf(0,bleed-dp(8)),0) }
    private val scroller=HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled=false;addView(strip) }
    private val heading=ClipViews.label(context,context.getString(R.string.quick_recent),14f,secondary=true,announce=false).apply {
        isAccessibilityHeading=true;setPadding(0,dp(10),0,0)
    }
    private var recent=false
    private var shown=false
    /** A short window or an open keyboard: the heading gives its room to the texts. */
    var compact=false
        set(value) { field=value;place() }
    init {
        orientation=VERTICAL;tag="quick-pins";clipChildren=false
        addView(scroller,LayoutParams(-1,-2).apply { marginStart=-bleed;marginEnd=-bleed })
        addView(heading,LayoutParams(-1,-2))
    }
    private fun dp(value:Int)=ClipViews.dp(context,value)
    private fun place() { heading.visibility=if(recent && !compact)VISIBLE else GONE }
    /** Shows [pins], the leading part of one result; [recent] is whether texts follow them, which the heading then names. */
    fun show(pins:List<DaemonClient.Row>,recent:Boolean) {
        this.recent=recent;place()
        // Rebuilt with each result: stay as far from the row's start as it was scrolled, in either direction of text. The
        // sizes are still the last layout's, also while the row is out of the window. The first row starts at its start by itself.
        val again=shown;val scrolled=ClipViews.fromStart(scroller,scroller.scrollX);shown=true
        strip.removeAllViews()
        // Wide enough for most labels, and narrow enough that the next one shows at the edge.
        val widest=minOf(dp(200),((context.resources.displayMetrics.widthPixels-dp(32))*.6f).toInt())
        pins.forEach { row -> strip.addView(shortcut(row,widest),LayoutParams(-2,-2).apply { marginEnd=dp(8) }) }
        if(again)scroller.post { scroller.scrollTo(ClipViews.fromStart(scroller,scrolled),0) }
    }
    private fun shortcut(row:DaemonClient.Row,widest:Int)=Button(context).apply {
        text=QuickList.label(row,context.getString(R.string.sensitive_hidden));isAllCaps=false;textSize=14f
        isSingleLine=true;ellipsize=TextUtils.TruncateAt.END;maxWidth=widest;gravity=Gravity.CENTER_VERTICAL or Gravity.START
        minWidth=dp(48);minimumWidth=dp(48);minHeight=dp(48);minimumHeight=dp(48);stateListAnimator=null
        setPadding(dp(12),0,dp(14),0);setTextColor(context.getColor(R.color.ink))
        // The pin says what it is without colour; a lock follows a sensitive one, as on its row.
        fun mark(id:Int,tint:Int)=context.getDrawable(id)?.mutate()?.apply { setTint(context.getColor(tint));setBounds(0,0,dp(16),dp(16)) }
        setCompoundDrawablesRelative(mark(R.drawable.ic_pin,R.color.accent),null,if(row.sensitive)mark(R.drawable.ic_lock,R.color.muted) else null,null)
        compoundDrawablePadding=dp(8)
        val inset=(dp(48)-dp(DRAWN))/2
        background=RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.selected)),
            ClipViews.shape(context.getColor(R.color.secondary_surface),dp(12).toFloat()),null).apply { setLayerInset(0,0,inset,0,inset) }
        // A screen reader says "Pinned", and "Sensitive" for a sensitive one, with the label.
        stateDescription=listOfNotNull(context.getString(R.string.picker_pinned),context.getString(R.string.sensitive_label).takeIf { row.sensitive }).joinToString(", ")
        filterTouchesWhenObscured=true;setOnClickListener { pick(row) }
    }
    companion object {
        /** The height a shortcut is drawn, inside its 48 dp touch area. */
        const val DRAWN=38
        /** The room the shortcuts took in the last Quick copy, so the next one keeps it while it reads (in memory only). */
        var room=0
    }
}

package app.klipino.ui

import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.AnimationUtils
import android.widget.HorizontalScrollView
import app.klipino.R

/**
 * Puts the folder chips of a strip in another order: hold a chip, then move it sideways. The other chips make room
 * and the strip scrolls by itself near its ends. A hold without a move opens the chip's colour, as on every chip.
 * "Move left" and "Move right" do the same without the gesture, for a screen reader or a switch.
 */
class ChipReorder(private val ui:Ui,private val scroll:HorizontalScrollView) {
    /** [row] is the chips from left to right, [from] the place the held one came from, [to] the place it would be dropped at. */
    private class Drag(val view:View,val row:List<View>,val names:List<String>,val from:Int,val startX:Float,val startScroll:Int,val done:(List<String>)->Unit,val hold:(String)->Unit) {
        var to=from;var moved=false
        /** Where each chip is sliding to, so that only the chips whose place changes are moved again. */
        val shifts=FloatArray(row.size)
        /** When the strip last scrolled by itself, and the part of a pixel it still owes. */
        var scrolledAt=0L;var owed=0f
    }
    private var drag:Drag?=null
    /** The chip a finger is on. A long press that comes from a keyboard or a screen reader has no finger to follow. */
    private var touched:View?=null
    private var fingerX=0f
    /** The dropped chip is still gliding to its place. */
    private var settling=false
    /** The folder a screen reader just moved: its new chip gets the reader's focus back. */
    private var moved:String?=null
    private val slop=ViewConfiguration.get(ui.activity).scaledTouchSlop
    private fun motion()=ScreenPrivacy.motionEnabled(AppSettings(ui.activity))
    private fun room(view:View)=(view.layoutParams as ViewGroup.MarginLayoutParams).let { view.width+it.marginStart+it.marginEnd }
    private fun middle(view:View)=view.left+view.width/2f

    // The touch listener only follows a held chip; a tap stays the chip's own click. The reader's focus is put back on
    // the chip it moved, because the chips are built anew after a move and it would be left on nothing.
    /**
     * [chips] are the folder chips, already in the strip, in the order of [names]. [changed] gets the names in their new order.
     * [held] gets the folder of a chip that was held and let go without a move, or held with a key.
     */
    @android.annotation.SuppressLint("ClickableViewAccessibility","AccessibilityFocus")
    fun attach(chips:List<View>,names:List<String>,held:(String)->Unit,changed:(List<String>)->Unit) {
        val focus=moved;moved=null
        if(chips.size<2 || chips.size!=names.size)return
        // On a right-to-left phone the first folder is the rightmost chip.
        val rtl=scroll.layoutDirection==View.LAYOUT_DIRECTION_RTL
        val row=if(rtl)chips.reversed() else chips;val rowNames=if(rtl)names.reversed() else names
        val done:(List<String>)->Unit={ changed(if(rtl)it.reversed() else it) }
        row.forEachIndexed { index,chip ->
            chip.setOnTouchListener { view,event -> touch(view,event) }
            chip.setOnLongClickListener { view -> lift(view,row,rowNames,done,held) }
            val inner=chip.accessibilityDelegate
            chip.accessibilityDelegate=object:View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host:View,info:AccessibilityNodeInfo) {
                    if(inner!=null)inner.onInitializeAccessibilityNodeInfo(host,info) else super.onInitializeAccessibilityNodeInfo(host,info)
                    // The hold starts a move or opens the colour: both are offered by name, "Move left", "Move right" and "Change colour".
                    info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK);info.isLongClickable=false
                    if(index>0)info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.folder_move_left_action,ui.activity.getString(R.string.folder_move_left)))
                    if(index<row.size-1)info.addAction(AccessibilityNodeInfo.AccessibilityAction(R.id.folder_move_right_action,ui.activity.getString(R.string.folder_move_right)))
                }
                override fun performAccessibilityAction(host:View,action:Int,args:Bundle?):Boolean {
                    val to=when(action) {
                        R.id.folder_move_left_action->index-1
                        R.id.folder_move_right_action->index+1
                        else->return if(inner!=null)inner.performAccessibilityAction(host,action,args) else super.performAccessibilityAction(host,action,args)
                    }
                    if(to !in row.indices || drag!=null || settling)return false
                    moved=rowNames[index];done(FolderOrder.moved(rowNames,rowNames[index],to))
                    return true
                }
            }
            if(rowNames[index]==focus)chip.post {
                chip.requestRectangleOnScreen(android.graphics.Rect(0,0,chip.width,chip.height))
                chip.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,null)
                chip.announceForAccessibility(ui.activity.getString(R.string.folder_moved_place,focus,names.indexOf(focus)+1,names.size))
            }
        }
    }
    private fun touch(view:View,event:MotionEvent):Boolean {
        fingerX=event.rawX
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN->touched=view
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->if(touched===view)touched=null
        }
        val held=drag?.takeIf { it.view===view } ?: return false
        when(event.actionMasked) {
            MotionEvent.ACTION_MOVE->{ if(kotlin.math.abs(fingerX-held.startX)>slop)held.moved=true;place() }
            MotionEvent.ACTION_UP->drop(true)
            MotionEvent.ACTION_CANCEL->drop(false)
        }
        return true
    }
    private fun lift(view:View,row:List<View>,names:List<String>,done:(List<String>)->Unit,held:(String)->Unit):Boolean {
        if(drag!=null || settling)return true
        // A long press from a key has no finger to follow: it opens the colour straight away.
        if(touched!==view) { held(names[row.indexOf(view)]);return true }
        drag=Drag(view,row,names,row.indexOf(view),fingerX,scroll.scrollX,done,held)
        // From here on a sideways move belongs to the chip, not to the strip.
        view.parent?.requestDisallowInterceptTouchEvent(true);view.isPressed=false
        drag?.scrolledAt=AnimationUtils.currentAnimationTimeMillis()
        raise(view,true);scroll.postOnAnimation(edgeScroll)
        return true
    }
    /** A shadow hardly shows on a dark page, so the held chip also gets an edge that sets it off from the chips it passes over. */
    private fun edge(view:View,shown:Boolean) {
        ((view.background as? RippleDrawable)?.getDrawable(0) as? GradientDrawable)?.setStroke(if(shown)ui.dp(1) else 0,ui.color(R.color.outline))
    }
    /** A held chip stands a little above the strip: low enough that its shadow stays inside the strip, which would cut it off. */
    private fun raise(view:View,up:Boolean) {
        val scale=if(up)1.08f else 1f;val height=if(up)ui.dp(2).toFloat() else 0f
        edge(view,up)
        if(motion())view.animate().scaleX(scale).scaleY(scale).translationZ(height).setDuration(120).start()
        else { view.scaleX=scale;view.scaleY=scale;view.translationZ=height }
    }
    private fun slide(view:View,x:Float) {
        if(motion())view.animate().translationX(x).setDuration(150).start() else { view.animate().cancel();view.translationX=x }
    }
    /** Keeps the held chip under the finger, between the first and the last folder, and has its neighbours make room. */
    private fun place() {
        val held=drag ?: return
        val x=(fingerX-held.startX+scroll.scrollX-held.startScroll).coerceIn((held.row.first().left-held.view.left).toFloat(),(held.row.last().right-held.view.right).toFloat())
        held.view.translationX=x
        val left=held.view.left+x;val right=left+held.view.width
        // A neighbour gives way once the held chip covers its middle.
        var to=held.from
        while(to+1<held.row.size && right>middle(held.row[to+1]))to++
        if(to==held.from)while(to>0 && left<middle(held.row[to-1]))to--
        if(to==held.to)return
        held.to=to
        val room=room(held.view).toFloat()
        held.row.forEachIndexed { index,chip ->
            val shift=if(index in held.from+1..to)-room else if(index in to until held.from)room else 0f
            if(index!=held.from && shift!=held.shifts[index]) { held.shifts[index]=shift;slide(chip,shift) }
        }
    }
    /**
     * Near either end of the strip it scrolls on, faster the nearer the finger is to the end. Not before the finger has moved.
     * The speed is per second, as it was at 60 frames a second, so a phone that draws more or fewer frames scrolls as far.
     */
    private val edgeScroll=object:Runnable { override fun run() {
        val held=drag ?: return
        val now=AnimationUtils.currentAnimationTimeMillis();val passed=(now-held.scrolledAt).coerceIn(0L,50L);held.scrolledAt=now
        val at=IntArray(2);scroll.getLocationOnScreen(at)
        val x=fingerX-at[0];val edge=ui.dp(56).toFloat();val fastest=ui.dp(12)
        val perFrame=if(!held.moved)0f else if(x<edge)-(((edge-x)/edge).coerceAtMost(1f)*fastest+1)
            else if(x>scroll.width-edge)((x-scroll.width+edge)/edge).coerceAtMost(1f)*fastest+1 else 0f
        if(perFrame==0f || !scroll.canScrollHorizontally(if(perFrame<0)-1 else 1))held.owed=0f
        else {
            held.owed+=perFrame*60*passed/1000f
            val step=held.owed.toInt();held.owed-=step
            if(step!=0) { scroll.scrollBy(step,0);place() }
        }
        scroll.postOnAnimation(this)
    } }
    /** [released] is false when the gesture was taken away: everything goes back to where it was. */
    private fun drop(released:Boolean) {
        val held=drag ?: return
        drag=null;scroll.removeCallbacks(edgeScroll)
        val to=if(released)held.to else held.from
        // Where the chip stands once the others have closed up.
        val rest=(if(to>held.from)(held.from+1..to).sumOf { room(held.row[it]) } else -(to until held.from).sumOf { room(held.row[it]) }).toFloat()
        val finish={
            settling=false
            held.row.forEach { it.animate().cancel();it.translationX=0f }
            held.view.scaleX=1f;held.view.scaleY=1f;held.view.translationZ=0f;edge(held.view,false)
            if(to!=held.from)held.done(FolderOrder.moved(held.names,held.names[held.from],to))
        }
        if(to==held.from) {
            held.row.forEach { if(it!==held.view)slide(it,0f) }
            slide(held.view,0f);raise(held.view,false)
            // Held and let go without a move: the chip's colour opens.
            if(released && !held.moved)held.hold(held.names[held.from])
        } else if(motion()) {
            // The new order is taken over when the glide is over, whether or not the animation got to run.
            settling=true;scroll.postDelayed(finish,150)
            held.view.animate().translationX(rest).scaleX(1f).scaleY(1f).translationZ(0f).setDuration(150).start()
        } else finish()
    }
}

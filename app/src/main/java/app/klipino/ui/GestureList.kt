package app.klipino.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.AnimationUtils
import android.view.animation.DecelerateInterpolator
import android.widget.HeaderViewListAdapter
import android.widget.ImageView
import android.widget.ListView
import app.klipino.R
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The history list with its two row gestures. A row swiped left past half its width is deleted. A row that is held
 * is selected at the long press and can then be carried up or down to a new place.
 * Scrolling and taps stay the plain list's. What a gesture may do, and what happens after it, is the adapter's.
 */
@SuppressLint("ViewConstructor") // Built in code only; no layout inflates it.
class GestureList(private val ui:Ui):ListView(ui.activity) {
    private companion object { const val LIFT=0;const val OVER=1;const val UNDER=2 }
    private val slop=ViewConfiguration.get(context).scaledTouchSlop
    private val rows get()=((adapter as? HeaderViewListAdapter)?.wrappedAdapter ?: adapter) as? HistoryAdapter
    private val motion get()=ScreenPrivacy.motionEnabled(AppSettings(context))
    private var pointer=-1
    private var downX=0f;private var downY=0f;private var lastX=0f;private var lastY=0f
    /** The row the finger went down on, until it lifts. */
    private var touched:View?=null
    /** The finger has left the touch slop. From then on it scrolls the list or swipes the row; it never changes over. */
    private var decided=false
    /** Selection can rebind the views under a finger. Only carry the row that was actually held. */
    private var held:Long?=null
    private var holdX=0f;private var holdY=0f
    private var swiped:View?=null
    private var swipeFrom=0f
    /** The swiped row is at least half way out: letting go deletes it. */
    private var past=false
    /** How much of the strip behind a swiped row is left to see; it fades as the gap closes. */
    private var strength=1f
    /** The picture of the carried row that follows the finger, and where on it the finger is. */
    private var card:ImageView?=null
    private var grip=0f
    private var scrolledAt=0L
    /** An ending animation runs; a new touch ends it at once. */
    private var finishing=false
    private var ignoring=false
    /** How far the rows moved when a new touch ended the last gesture early; the touch's events are moved as far. */
    private var shifted=0f
    private var running:ValueAnimator?=null
    private val strip=Paint(Paint.ANTI_ALIAS_FLAG)
    private val word=Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize=TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,14f,resources.displayMetrics)
        typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL);textAlign=Paint.Align.RIGHT
    }
    private val bin=context.getDrawable(R.drawable.ic_delete)?.mutate()

    private fun rowAt(x:Float,y:Float):View? {
        for(index in 0 until childCount) {
            val child=getChildAt(index)
            if(y>=child.top && y<child.bottom && x>=child.left && x<child.right)return child.takeIf { rows?.rowOf(it)!=null }
        }
        return null
    }
    /** The view that shows the row at [index] of the history, if it is on screen. */
    private fun rowView(index:Int):View? {
        if(index<0 || index>=(rows?.count?:0))return null
        return getChildAt(index+headerViewsCount-firstVisiblePosition)
    }
    // The action bar can cover the row just selected. Keep its bottom in view even if
    // the new, shorter layout recycles the whole row. Leave off-screen selections alone.
    override fun onLayout(changed:Boolean,left:Int,top:Int,right:Int,bottom:Int) {
        val list=rows
        val index=if(changed && list!=null && list.selecting && !list.busy)list.indexOf(list.selected.last()) else -1
        val oldBottom=rowView(index)?.bottom
        super.onLayout(changed,left,top,right,bottom)
        if(oldBottom!=null) {
            val row=rowView(index)
            val overlap=(row?.bottom ?: oldBottom)-height
            if(overlap>0)scrollListBy(minOf(overlap,row?.top ?: overlap).coerceAtLeast(0))
        }
    }
    /** One light tick: a row is picked up ([LIFT]), or a swipe passes half way out ([OVER]) or back ([UNDER]). Newer phones have a tick of their own for each. */
    private fun tick(moment:Int) {
        performHapticFeedback(if(Build.VERSION.SDK_INT<34)HapticFeedbackConstants.CLOCK_TICK else when(moment) {
            LIFT->HapticFeedbackConstants.DRAG_START
            OVER->HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
            else->HapticFeedbackConstants.GESTURE_THRESHOLD_DEACTIVATE
        })
    }
    /** Runs [frame] from 0 to 1 over [millis] and then [done]. With motion off only [done] runs. */
    private fun play(millis:Long,frame:(Float)->Unit,done:()->Unit) {
        if(!motion || millis<=0) { done();return }
        running=ValueAnimator.ofFloat(0f,1f).apply {
            duration=millis;interpolator=DecelerateInterpolator()
            addUpdateListener { frame(it.animatedValue as Float) }
            addListener(object:AnimatorListenerAdapter() { override fun onAnimationEnd(animation:Animator) { if(running===animation)running=null;done() } })
            start()
        }
    }

    override fun dispatchTouchEvent(event:MotionEvent):Boolean {
        if(event.actionMasked==MotionEvent.ACTION_DOWN) {
            ignoring=false;shifted=0f
            // A new touch does not wait for the last gesture's ending: that ends at once. The rows below a deleted row
            // then close up, so the touch is moved with the row the finger is on; a touch on the deleted row is let go.
            // A carry that ends moves no row on screen but gives rows new ids, so there the touch stays where it is.
            // Either way the list is laid out before the touch arrives: a row laid out again under a finger lets that touch go.
            if(finishing && swiped==null) { while(running!=null)running?.end();layoutChildren() }
            else if(finishing) {
                val under=(0 until childCount).map(::getChildAt).firstOrNull { event.y>=it.top && event.y<it.bottom+dividerHeight }
                val id=under?.let { rows?.rowOf(it)?.id };val top=under?.top?:0
                while(running!=null)running?.end()
                layoutChildren()
                val now=under?.let { (0 until childCount).map(::getChildAt).firstOrNull { child -> if(id!=null)rows?.rowOf(child)?.id==id else child===under } }
                if(under!=null && now==null)ignoring=true else if(now!=null)shifted=(now.top-top).toFloat()
            }
        }
        if(ignoring)return true
        if(shifted==0f)return super.dispatchTouchEvent(event)
        event.offsetLocation(0f,shifted)
        try { return super.dispatchTouchEvent(event) } finally { event.offsetLocation(0f,-shifted) }
    }
    override fun onInterceptTouchEvent(event:MotionEvent):Boolean {
        when(event.actionMasked) {
            MotionEvent.ACTION_DOWN->{
                pointer=event.getPointerId(0);downX=event.x;downY=event.y;lastX=downX;lastY=downY
                decided=false;held=null;touched=rowAt(downX,downY)
            }
            MotionEvent.ACTION_MOVE->{
                val index=event.findPointerIndex(pointer);val row=touched
                if(index>=0 && row!=null) {
                    lastX=event.getX(index);lastY=event.getY(index)
                    val id=held
                    if(id!=null) {
                        if(hypot(lastX-holdX,lastY-holdY)<=slop)return false
                        held=null;decided=true
                        if(lift(id))return true
                    } else if(!decided && (abs(lastX-downX)>slop || abs(lastY-downY)>slop)) {
                        decided=true
                        // Only a clearly sideways move to the left is a swipe. Everything else is left to the list.
                        if(downX-lastX>abs(lastY-downY)*2 && swipe(row))return true
                    }
                }
            }
            MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->{ held=null;touched=null }
        }
        return super.onInterceptTouchEvent(event)
    }
    /** Remember a possible drag before the row selects itself and the list is laid out again. */
    fun hold(view:View) {
        val list=rows ?: return;val row=list.rowOf(view) ?: return
        if(touched!==view || swiped!=null || card!=null || finishing || list.busy || !list.canMove(row))return
        held=row.id;holdX=lastX;holdY=lastY
    }
    @SuppressLint("ClickableViewAccessibility") // Taps stay with the rows; each gesture has an accessibility action on its row.
    override fun onTouchEvent(event:MotionEvent):Boolean {
        val row=swiped
        if(row==null && card==null)return super.onTouchEvent(event)
        val index=event.findPointerIndex(pointer);val action=event.actionMasked
        val over=action==MotionEvent.ACTION_UP || action==MotionEvent.ACTION_CANCEL || index<0 ||
            (action==MotionEvent.ACTION_POINTER_UP && event.actionIndex==index)
        if(!over) {
            if(row!=null)swipeTo(row,event.getX(index)) else { lastY=event.getY(index);carry() }
            return true
        }
        if(row!=null) { if(past && action!=MotionEvent.ACTION_CANCEL)leave(row) else settle(row) } else drop(action!=MotionEvent.ACTION_CANCEL)
        // The list itself only saw this touch begin; it is told that it is over.
        ignoring=true;touched=null
        MotionEvent.obtain(event).let { end -> end.action=MotionEvent.ACTION_CANCEL;super.onTouchEvent(end);end.recycle() }
        return true
    }

    private fun swipe(view:View):Boolean {
        val list=rows ?: return false;val row=list.rowOf(view) ?: return false
        if(list.busy || !list.canDelete(row))return false
        swiped=view;swipeFrom=lastX;past=false;list.busy=true
        parent?.requestDisallowInterceptTouchEvent(true)
        return true
    }
    private fun swipeTo(view:View,x:Float) {
        view.translationX=(x-swipeFrom).coerceIn(-view.width.toFloat(),0f)
        val half=-view.translationX>=view.width/2f
        if(half!=past) {
            past=half
            tick(if(half)OVER else UNDER)
        }
        invalidate()
    }
    /** Let go before half way: the row goes back. */
    private fun settle(view:View) {
        val from=view.translationX
        finishing=true
        play(150,{ view.translationX=from*(1f-it);invalidate() }) {
            view.translationX=0f;swiped=null;finishing=false;rows?.busy=false;invalidate()
        }
    }
    /** Let go past half way: the row slides out, the rows below close the gap, and then it is deleted. */
    private fun leave(view:View) {
        val list=rows;val row=list?.rowOf(view)
        val from=view.translationX;val height=view.height;val params=view.layoutParams;val wrap=params.height
        finishing=true
        play(150,{ view.translationX=from-(view.width+from)*it;invalidate() }) {
            play(150,{ strength=1f-it;params.height=(height*(1f-it)).toInt().coerceAtLeast(1);view.layoutParams=params }) {
                params.height=wrap;view.layoutParams=params;view.translationX=0f
                swiped=null;strength=1f;finishing=false;list?.busy=false
                if(row!=null)list?.deleted?.invoke(row)
                invalidate()
            }
        }
    }
    /**
     * The line between two rows, drawn here in the list's divider gap in place of the list's own divider. It is left out
     * beside a row whose highlight is on, as soon as that starts, and comes back once both rows next to it are plain again.
     */
    var line:Drawable?=null
    override fun dispatchDraw(canvas:Canvas) {
        swiped?.let { row -> if(row.parent===this && row.translationX<0f)drawStrip(canvas,row) }
        val list=rows;val line=line
        if(list!=null && line!=null && dividerHeight>0) for(index in 0 until childCount-1) {
            val upper=getChildAt(index);val lower=getChildAt(index+1)
            if(list.rowOf(upper)==null || list.rowOf(lower)==null || list.lit(upper) || list.lit(lower))continue
            line.setBounds(0,upper.bottom,width,upper.bottom+dividerHeight);line.draw(canvas)
        }
        super.dispatchDraw(canvas)
    }
    /**
     * What shows where the swiped row was: the part of the row's own place that the row has left, from its moving edge to
     * where its content ends at rest (inside the row's side padding, where the lines between rows end), with the bin and
     * "Delete" at its right end. It meets the row at every distance and never reaches past the other rows.
     */
    private fun drawStrip(canvas:Canvas,row:View) {
        val top=row.top.toFloat();val bottom=row.bottom.toFloat()
        val end=(row.right-row.paddingRight).toFloat();val start=maxOf((row.left+row.paddingLeft).toFloat(),end+row.translationX)
        val danger=ui.color(R.color.danger)
        fun faded(color:Int)=(color and 0xFFFFFF) or (((color ushr 24)*strength).toInt() shl 24)
        canvas.save();canvas.clipRect(start,top,end,bottom)
        // Pale while letting go would put the row back, full strength once letting go deletes it.
        strip.color=faded(if(past)danger else (danger and 0xFFFFFF) or (0x30 shl 24))
        canvas.drawRect(start,top,end,bottom,strip)
        val ink=faded(if(past)ui.color(R.color.on_accent) else danger)
        val size=ui.dp(22);val right=end.toInt()-ui.dp(12);val middle=(row.top+row.bottom)/2
        bin?.apply { setTint(ink);setBounds(right-size,middle-size/2,right,middle+size/2);draw(canvas) }
        word.color=ink
        canvas.drawText(context.getString(R.string.delete),(right-size-ui.dp(8)).toFloat(),middle-(word.ascent()+word.descent())/2,word)
        canvas.restore()
    }

    /** The held row leaves its place: a picture of it on a raised card follows the finger, its own view is hidden. */
    private fun lift(id:Long):Boolean {
        val list=rows ?: return false
        val index=list.indexOf(id)
        if(index<0 || list.busy || !list.canMove(list.getItem(index)))return false
        // Carry the ordinary row. Waiting until drop to close the selection bars would move the next tap.
        if(list.selecting) { list.clearSelection();layoutChildren() }
        val view=rowView(index) ?: return false
        if(list.rowOf(view)?.id!=id || view.width<=0 || view.height<=0)return false
        view.isPressed=false;view.jumpDrawablesToCurrentState()
        val picture=Bitmap.createBitmap(view.width,view.height,Bitmap.Config.ARGB_8888)
        view.draw(Canvas(picture))
        // The card starts as the page's own colour, where it cannot be told from the row, and its face comes in over that.
        val face=ui.shape(ui.color(R.color.surface),12,ui.color(R.color.divider))
        val back=LayerDrawable(arrayOf(ui.shape(ui.color(R.color.canvas),12),face)).apply { for(layer in 0..1)setLayerInset(layer,ui.dp(8),0,ui.dp(8),0) }
        val made=ImageView(context).apply {
            setImageBitmap(picture);background=back
            measure(MeasureSpec.makeMeasureSpec(view.width,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(view.height,MeasureSpec.EXACTLY))
            layout(view.left,0,view.right,view.height);translationY=view.top.toFloat()
        }
        overlay.add(made);card=made;grip=lastY-view.top
        list.pickUp(id);view.alpha=0f
        parent?.requestDisallowInterceptTouchEvent(true)
        tick(LIFT)
        // The card comes up from the page, so nothing jumps as the carry begins.
        val height=ui.dp(6).toFloat()
        face.alpha=0
        play(120,{ made.elevation=height*it;face.alpha=(255*it).toInt() }) { made.elevation=height;face.alpha=255 }
        scrolledAt=AnimationUtils.currentAnimationTimeMillis();postOnAnimation(edgeScroll)
        return true
    }
    /** The card follows the finger, kept between the first and the last row. */
    private fun carry() {
        val made=card ?: return;val list=rows ?: return
        var top=0f;var bottom=height.toFloat()
        rowView(0)?.let { top=maxOf(top,it.top.toFloat()) }
        rowView(list.count-1)?.let { bottom=minOf(bottom,it.bottom.toFloat()) }
        made.translationY=(lastY-grip).coerceIn(top,maxOf(top,bottom-made.height))
        trade()
    }
    /**
     * The carried row takes the place of a neighbour once it covers more than half of it, and the neighbour slides
     * into the gap. A little more than half, so that a finger resting on the border does not send them back and forth.
     */
    private fun trade() {
        val made=card ?: return;val list=rows ?: return
        val at=list.indexOf(list.carried)
        if(at<0)return
        val top=made.translationY;val bottom=top+made.height
        // A long step can pass more than one row: all of them are passed at once, with one layout. A row further on does
        // not move when the carried row trades places with the ones before it, so where it is drawn now is where it is tested.
        var to=at
        while(rowView(to+1)?.let { bottom>it.top+it.height*.6f }==true)to++
        if(to==at)while(rowView(to-1)?.let { top<it.bottom-it.height*.6f }==true)to--
        if(to==at)return
        // Where every row is drawn now, so that each can slide from there to its new place.
        val drawn=HashMap<Long,Float>()
        for(index in 0 until childCount)getChildAt(index).let { child -> list.rowOf(child)?.let { drawn[it.id]=child.top+child.translationY } }
        list.shift(at,to);layoutChildren()
        for(index in 0 until childCount) {
            val child=getChildAt(index);val id=list.rowOf(child)?.id ?: continue
            val from=drawn[id] ?: continue
            if(id==list.carried || from==child.top.toFloat())continue
            child.animate().cancel();child.translationY=from-child.top
            if(motion)child.animate().translationY(0f).setDuration(150).start() else child.translationY=0f
        }
    }
    /** While the finger is near the top or the bottom edge the list scrolls under the card, faster the nearer it is. */
    private val edgeScroll=object:Runnable { override fun run() {
        if(card==null)return
        val now=AnimationUtils.currentAnimationTimeMillis();val passed=(now-scrolledAt).coerceIn(0L,50L);scrolledAt=now
        val zone=ui.dp(72).toFloat()
        val depth=when {
            lastY>height-zone && canScrollVertically(1)->((lastY-(height-zone))/zone).coerceAtMost(1f)
            lastY<zone && canScrollVertically(-1)->-((zone-lastY)/zone).coerceAtMost(1f)
            else->0f
        }
        val by=(depth*ui.dp(900)*passed/1000f).toInt()
        if(by!=0) { scrollListBy(by);carry() }
        postOnAnimation(this)
    } }
    /**
     * The finger lifts: the card settles into the gap and the row is back in the list, in its new place. A carry that
     * was taken away ([released] false) puts every row back where it was, and nothing is moved.
     */
    private fun drop(released:Boolean) {
        removeCallbacks(edgeScroll)
        val made=card ?: return;val list=rows
        // A carry that ends while the card is still coming up: that finishes first.
        running?.end()
        if(released)carry() else { list?.unshift();layoutChildren() }
        val home=list?.let { rowView(it.indexOf(it.carried)) }
        val from=made.translationY;val height=made.elevation;val face=(made.background as LayerDrawable).getDrawable(1)
        finishing=true
        // Without a place on screen to settle into there is nothing to show.
        play(if(home==null)0 else 150,{ made.translationY=from+((home?.top?.toFloat()?:from)-from)*it;made.elevation=height*(1f-it);face.alpha=(255*(1f-it)).toInt() }) {
            overlay.remove(made);card=null;finishing=false
            home?.alpha=1f
            list?.putDown()
        }
    }
    override fun onDetachedFromWindow() {
        held=null;touched=null
        // A gesture that is still ending ends now, so nothing is left half done.
        removeCallbacks(edgeScroll)
        while(running!=null)running?.end()
        swiped?.let { it.translationX=0f;swiped=null;rows?.busy=false }
        if(card!=null)drop(false)
        while(running!=null)running?.end()
        super.onDetachedFromWindow()
    }
}

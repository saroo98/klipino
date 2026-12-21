package app.klipino.ui

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.os.SystemClock

/**
 * The ring beside "Undo": full when a whole [span] is left, empty at [ends], when the Undo goes. It shows time, so it
 * also runs with motion off, then in steps of a second. It is only drawn: a screen reader hears nothing as it changes.
 */
internal class UndoRing(color:Int,private val size:Int,stroke:Float,private val span:Long,private val ends:Long,private val smooth:Boolean):Drawable() {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { style=Paint.Style.STROKE;strokeWidth=stroke;strokeCap=Paint.Cap.ROUND;this.color=color }
    private val box=RectF()
    private val step=Runnable { invalidateSelf() }
    private var opacity=255
    init { setBounds(0,0,size,size) }
    override fun draw(canvas:Canvas) {
        val left=(ends-SystemClock.elapsedRealtime()).coerceIn(0L,span)
        // In steps the ring shows the seconds that are left, counted up to a whole one.
        val shown=if(smooth)left else minOf(span,(left+999)/1000*1000)
        val inset=paint.strokeWidth/2
        box.set(bounds.left+inset,bounds.top+inset,bounds.right-inset,bounds.bottom-inset)
        // A faint full circle shows what has gone; the part that is left runs back to the top.
        paint.alpha=opacity/4;canvas.drawOval(box,paint)
        paint.alpha=opacity
        val sweep=if(span<=0L)0f else 360f*shown/span
        if(sweep>0f)canvas.drawArc(box,270f-sweep,sweep,false,paint)
        if(left>0L) { if(smooth)invalidateSelf() else scheduleSelf(step,SystemClock.uptimeMillis()+(left-1)%1000+1) }
    }
    override fun getIntrinsicWidth()=size
    override fun getIntrinsicHeight()=size
    override fun setAlpha(alpha:Int) { opacity=alpha;invalidateSelf() }
    override fun setColorFilter(filter:ColorFilter?) { paint.colorFilter=filter }
    @Deprecated("Deprecated in Java") override fun getOpacity()=PixelFormat.TRANSLUCENT
}

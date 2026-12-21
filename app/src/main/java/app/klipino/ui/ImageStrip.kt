package app.klipino.ui

import android.content.ClipData
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import app.klipino.R
import app.klipino.client.ImageProvider
import app.klipino.client.ImageStore

/** Saved images in a row, newest first: a tap picks one, a hold (where offered) opens it. */
@android.annotation.SuppressLint("ViewConstructor") // Built in code only; no layout inflates it.
internal class ImageStrip(context:Context,private val pick:(ImageStore.Image)->Unit,
    private val hold:((ImageStore.Image)->Unit)?=null):HorizontalScrollView(context) {
    private val row=LinearLayout(context)
    private var names:List<String>?=null
    private var shown:List<ImageStore.Image> = emptyList()
    /** While false the images are dimmed and do nothing. */
    var active=true
        set(value) {
            field=value;alpha=if(value)1f else 0.4f
            importantForAccessibility=if(value)android.view.View.IMPORTANT_FOR_ACCESSIBILITY_AUTO else android.view.View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
    val isEmpty get()=row.childCount==0
    /** For a screen any app can open: images ignore taps while another app's window covers them. */
    private var guarded=false
    fun guardTouches() { guarded=true }
    /** The side of each image in dp ([side] of a choice in Settings). Images already on show take the new size at once. */
    var tile=side("medium")
        set(value) {
            if(field==value)return
            field=value;val px=ClipViews.dp(context,value)
            for(index in 0 until row.childCount)row.getChildAt(index).let { it.layoutParams=it.layoutParams.apply { width=px;height=px } }
        }
    init { isHorizontalScrollBarEnabled=false;addView(row) }

    /** A pick also pastes (Quick copy with Paste after picking on): the images say so, as the hint above them does. */
    var pastes=false
        set(value) { if(field!=value) { field=value;refreshTimes() } }
    /** Its place in the row, the newest first, tells apart two images saved in the same minute. */
    private fun describe(index:Int,image:ImageStore.Image)=context.getString(if(hold!=null)R.string.image_row else if(pastes)R.string.image_pick_paste else R.string.image_pick,
        index+1,relativeTime(context,image.time))
    /** What a screen reader says of each image ("Just now") drifts while the same images stay on show. */
    fun refreshTimes() { shown.forEachIndexed { index,image -> row.getChildAt(index)?.contentDescription=describe(index,image) } }

    fun show(items:List<Pair<ImageStore.Image,Bitmap?>>) {
        val next=items.map { it.first.name }
        if(next==names) { refreshTimes();return }
        names=next;shown=items.map { it.first };row.removeAllViews();scrollTo(0,0)
        val px=ClipViews.dp(context,tile);val radius=ClipViews.dp(context,12).toFloat()
        items.forEachIndexed { index,(image,thumbnail) -> row.addView(ImageView(context).apply {
            setImageBitmap(thumbnail);scaleType=ImageView.ScaleType.CENTER_CROP
            background=ClipViews.shape(context.getColor(R.color.secondary_surface),radius);clipToOutline=true
            foreground=RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.selected)),null,ClipViews.shape(Color.WHITE,radius))
            contentDescription=describe(index,image)
            isFocusable=true;filterTouchesWhenObscured=guarded;setOnClickListener { if(active)pick(image) }
            if(hold!=null)setOnLongClickListener { if(active)hold(image);true }
        },LinearLayout.LayoutParams(px,px).apply { marginEnd=ClipViews.dp(context,8) }) }
    }

    companion object {
        /** Small, medium or large images in dp; every size stays a full touch target. */
        fun side(choice:String)=when(choice) { "small"->56;"large"->96;else->72 }
        /** Reads the newest [count] images off the main thread and hands them over on it. */
        fun load(context:Context,handler:Handler,count:Int,done:(List<Pair<ImageStore.Image,Bitmap?>>)->Unit) {
            val app=context.applicationContext
            ImageStore.io.execute {
                val items=try { ImageStore.list(app).take(count).map { it to ImageStore.thumbnail(app,it) } } catch(_:Exception) { emptyList() }
                handler.post { done(items) }
            }
        }
        /** What goes on the clipboard for a saved image: its location, which Android lets the pasting app read. */
        fun clip(context:Context,image:ImageStore.Image):ClipData=
            ClipData.newUri(context.contentResolver,context.getString(R.string.image),ImageProvider.uri(context,image.name))
    }
}

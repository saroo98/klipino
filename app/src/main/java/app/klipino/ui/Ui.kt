package app.klipino.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.StateListDrawable
import android.graphics.drawable.RippleDrawable
import android.view.*
import android.widget.*
import app.klipino.R

private const val SHEET_FOOT="sheet-foot"
/**
 * The thumb of a switch: a square of [size] with softly rounded corners, like the app's icon, centred in a box of [box],
 * with no padding of its own.
 */
private class Dot(private val box:Int,private val size:Int,fill:Int):Drawable() {
    private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=fill }
    override fun draw(canvas:Canvas) {
        val half=size/2f;val x=bounds.exactCenterX();val y=bounds.exactCenterY()
        canvas.drawRoundRect(x-half,y-half,x+half,y+half,size*.31f,size*.31f,paint)
    }
    override fun getIntrinsicWidth()=box
    override fun getIntrinsicHeight()=box
    override fun setAlpha(alpha:Int) { paint.alpha=alpha }
    override fun setColorFilter(filter:ColorFilter?) { paint.colorFilter=filter }
    @Deprecated("Deprecated in Java") override fun getOpacity()=PixelFormat.TRANSLUCENT
}
/** A heading and a short state on one line, the state at the end; the state moves under the heading when both do not fit. */
private class Beside(context:Context):LinearLayout(context) {
    private val gap=(12*resources.displayMetrics.density).toInt();private val under=(2*resources.displayMetrics.density).toInt()
    init { gravity=Gravity.CENTER_VERTICAL }
    override fun onMeasure(w:Int,h:Int) {
        val loose=MeasureSpec.makeMeasureSpec(0,MeasureSpec.UNSPECIFIED)
        val need=(0 until childCount).map(::getChildAt).filter { it.visibility!=View.GONE }.sumOf { it.measure(loose,loose);it.measuredWidth }+gap
        val fits=MeasureSpec.getMode(w)==MeasureSpec.UNSPECIFIED || need<=MeasureSpec.getSize(w)-paddingLeft-paddingRight
        orientation=if(fits)HORIZONTAL else VERTICAL
        if(childCount==2) {
            (getChildAt(0).layoutParams as LayoutParams).apply { width=if(fits)0 else -1;weight=if(fits)1f else 0f }
            (getChildAt(1).layoutParams as LayoutParams).apply { marginStart=if(fits)gap else 0;topMargin=if(fits)0 else under }
        }
        super.onMeasure(w,h)
    }
}
private class SheetHandle(context:Context):FrameLayout(context) {
    override fun performClick():Boolean { super.performClick();return true }
}

/** Small native View vocabulary shared by history, sheets and detail pages. */
class Ui(val activity: Activity) {
    companion object {
        /** The three heading levels: a page, sheet or dialog; a section of a page; one item of a section. Each is a clear step from the next, and body text is never larger than the smallest. */
        const val PAGE=22f;const val SECTION=18f;const val ITEM=16f
        /** A [Group]: its corners, the room between its edge and the words in it, and how far it reaches into a page's side padding. */
        const val GROUP_CORNER=16;const val GROUP_INSET=16;const val GROUP_OUTSET=4
        /** The widest a page, a list or a sheet gets. On a tablet or a wide window lines stay short enough to read and controls stay near their labels. */
        const val MAX_WIDTH=640
        /**
         * A short window: a phone on its side, or a window split to under 480 dp high. Pages fold their fixed bars there so that
         * the content they are for keeps most of the height. The one rule for this in the whole app.
         */
        fun short(context:Context)=context.resources.configuration.screenHeightDp<480
        /** A small phone held upright (360 x 640 dp and the like), or a short window: the main page gives its title row to the search field. */
        fun small(context:Context)=context.resources.configuration.screenHeightDp<700
    }
    /**
     * Holds the pages of the app. In a window wider than [MAX_WIDTH] a page stands in the middle at that width and the page
     * colour fills the sides. [inset] takes the room the system bars and the keyboard need; the sides are added to it.
     */
    class PageFrame(context:Context):FrameLayout(context) {
        private val bars=android.graphics.Rect()
        fun inset(left:Int,top:Int,right:Int,bottom:Int) { bars.set(left,top,right,bottom);requestLayout() }
        override fun onMeasure(w:Int,h:Int) {
            val side=maxOf(0,(MeasureSpec.getSize(w)-bars.left-bars.right-(MAX_WIDTH*resources.displayMetrics.density).toInt())/2)
            if(paddingLeft!=bars.left+side || paddingTop!=bars.top || paddingRight!=bars.right+side || paddingBottom!=bars.bottom)
                setPadding(bars.left+side,bars.top,bars.right+side,bars.bottom)
            super.onMeasure(w,h)
        }
    }
    /**
     * One surface for several related settings, set off from the page by its colour. Each setting keeps its own control: the
     * surface itself takes no touch, no focus and is no stop for a screen reader. Its rows' press highlight reaches its edges
     * and is cut at its rounded corners, whichever rows are shown. A thin line stands between two settings that are shown,
     * never between a setting and its explanation ([attach]), and gives way while either of them is pressed, focused or marked.
     */
    class Group(context:Context):LinearLayout(context) {
        private val attached=HashSet<View>()
        private val density=resources.displayMetrics.density
        private fun dp(value:Int)=(value*density).toInt()
        private val line=Paint().apply { color=context.getColor(R.color.divider) }
        private val shade=Paint().apply { color=context.getColor(R.color.selected) }
        private val press=Paint().apply { color=context.getColor(R.color.selected) }
        private var marked:View?=null
        init {
            orientation=VERTICAL;clipToOutline=true
            background=GradientDrawable().apply { setColor(context.getColor(R.color.surface));cornerRadius=dp(GROUP_CORNER).toFloat() }
            setPadding(dp(GROUP_INSET),0,dp(GROUP_INSET),0);clipToPadding=false;setWillNotDraw(false)
            isClickable=false;isFocusable=false;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        /** [view], already added, belongs to the setting above it: its explanation, a warning or a sample. */
        fun attach(view:View) { attached+=view;invalidate() }
        /** Makes [row], already added, as wide as the surface with its content where the rest stands, and gives it the
         * press highlight: across the whole width, cut by the surface's corners. A drawable cannot reach past its own
         * view, so the row itself has to reach the edges. */
        fun row(row:View) {
            row.setPaddingRelative(row.paddingStart+dp(GROUP_INSET),row.paddingTop,row.paddingEnd+dp(GROUP_INSET),row.paddingBottom)
            (row.layoutParams as MarginLayoutParams).apply { marginStart=-dp(GROUP_INSET);marginEnd=-dp(GROUP_INSET) }
            // A switch would narrow its own highlight to a round halo at the thumb. Its row is highlighted here instead ([onDraw]),
            // across the surface and over its description, as a preference row and its summary are.
            if(row is Switch)row.defaultFocusHighlightEnabled=false
            row.background=if(row is Switch)null else RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.selected)),null,ColorDrawable(android.graphics.Color.WHITE))
        }
        /** Marks [view]'s setting with the press colour at [alpha] (0 to 255) behind its own highlight; null takes the mark away. */
        fun mark(view:View?,alpha:Int) { marked=view;shade.alpha=alpha;invalidate() }
        fun marks(view:View)=marked===view
        private fun active(view:View)=view.isPressed || view.isFocused || view.isHovered || view===marked
        override fun childDrawableStateChanged(child:View) { super.childDrawableStateChanged(child);invalidate() }
        override fun onDraw(canvas:Canvas) {
            super.onDraw(canvas)
            val shown=(0 until childCount).map(::getChildAt).filter { it.visibility!=View.GONE }
            // A setting and what is attached under it.
            fun span(first:View,paint:Paint) {
                var last=first
                for(next in shown.drop(shown.indexOf(first)+1)) { if(next in attached)last=next else break }
                canvas.drawRect(0f,first.top.toFloat(),width.toFloat(),last.bottom.toFloat(),paint)
            }
            marked?.takeIf { it.visibility==View.VISIBLE && it in shown }?.let { span(it,shade) }
            shown.filter { it is Switch && (it.isPressed || it.isFocused || it.isHovered) }.forEach { span(it,press) }
            var before:View?=null;var beforeActive=false
            for(child in shown) {
                if(child in attached) { beforeActive=beforeActive || active(child);continue }
                if(before!=null && !beforeActive && !active(child))
                    canvas.drawRect(paddingLeft.toFloat(),child.top.toFloat(),(width-paddingRight).toFloat(),(child.top+dp(1)).toFloat(),line)
                before=child;beforeActive=active(child)
            }
        }
    }
    /** A new [Group] at the end of [parent], reaching [GROUP_OUTSET] into the page's side padding. */
    fun group(parent:LinearLayout)=Group(activity).also {
        parent.addView(it,LinearLayout.LayoutParams(-1,-2).apply { marginStart=-dp(GROUP_OUTSET);marginEnd=-dp(GROUP_OUTSET) })
    }
    /** Where the words in a [Group] start, from the page's content edge: headings and notes outside a group line up with them. */
    private val aligned get()=dp(GROUP_INSET-GROUP_OUTSET)
    /**
     * The heading of a section of a page, in the accent colour, with more room above it than below. [beside] is a short state
     * that stands on the heading's line when both fit, else under it.
     */
    fun sectionHeading(parent:LinearLayout,value:String,beside:View?=null):TextView {
        parent.addView(space(if(parent.childCount==0)4 else 24))
        val heading=title(value,SECTION).apply { isAccessibilityHeading=true;setTextColor(accent) }
        // Beside a state the heading stands at the line's start in either direction of text, so the two never meet in the middle.
        val line=if(beside==null)heading else Beside(activity).apply { heading.textAlignment=View.TEXT_ALIGNMENT_VIEW_START;addView(heading);addView(beside) }
        parent.addView(line,LinearLayout.LayoutParams(-1,-2).apply { marginStart=aligned;marginEnd=aligned })
        parent.addView(space(8))
        return heading
    }
    /** A smaller heading inside a section, over a group of its own. */
    fun subheading(parent:LinearLayout,value:String) {
        parent.addView(space(16))
        parent.addView(title(value,15f).apply { isAccessibilityHeading=true },LinearLayout.LayoutParams(-1,-2).apply { marginStart=aligned;marginEnd=aligned })
        parent.addView(space(8))
    }
    /** A quiet line under a group, about the whole section, on the same edge as the words in the group. */
    fun note(parent:LinearLayout,value:CharSequence)=text(value,14f,true).apply {
        setPadding(0,dp(8),0,0)
        parent.addView(this,LinearLayout.LayoutParams(-1,-2).apply { marginStart=aligned;marginEnd=aligned })
    }
    fun dp(v:Int)=(v*activity.resources.displayMetrics.density).toInt()
    fun color(id:Int)=activity.getColor(id)
    val ink get()=color(R.color.ink)
    val muted get()=color(R.color.muted)
    val accent get()=color(R.color.accent)
    fun shape(fill:Int,radius:Int=0,stroke:Int?=null)=GradientDrawable().apply {
        setColor(fill);cornerRadius=dp(radius).toFloat()
        stroke?.let { setStroke(dp(1),it) }
    }
    /** Every text field: a filled box with an edge that can be told from the page and from a sheet in both themes. */
    fun field(radius:Int=14)=shape(color(R.color.secondary_surface),radius,color(R.color.outline))
    /**
     * The line under a field: a hint while all is well ([rest], may be empty), what is wrong once it is not.
     * Android's own error popup lies over the buttons under the field.
     */
    fun fieldNote(field:EditText,rest:String=""):TextView {
        val line=text(rest,13f,true).apply { tag=rest;visibility=if(rest.isEmpty())View.GONE else View.VISIBLE;setPadding(dp(4),dp(6),dp(4),0) }
        field.addTextChangedListener(object:android.text.TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {}
            override fun afterTextChanged(s:android.text.Editable?) { if(line.isActivated)fault(line,field,null) }
        })
        return line
    }
    /** Marks [field] as wrong and says why in its [line]; null puts both back. */
    fun fault(line:TextView,field:EditText,message:String?) {
        line.isActivated=message!=null
        line.text=message ?: line.tag as? String ?: "";line.setTextColor(if(message==null)muted else color(R.color.danger))
        line.visibility=if(line.text.isEmpty())View.GONE else View.VISIBLE
        (field.background as? GradientDrawable)?.setStroke(dp(1),color(if(message==null)R.color.outline else R.color.danger))
        if(message!=null) { field.requestFocus();line.announceForAccessibility(message) }
    }
    /** A see-through [fill] gets a mask of its own shape: masked by a clear surface, the press, focus and hover highlight would not show. */
    fun ripple(fill:Int,radius:Int=14)=RippleDrawable(ColorStateList.valueOf(color(R.color.selected)),shape(fill,radius),
        if(android.graphics.Color.alpha(fill)==0)shape(android.graphics.Color.WHITE,radius) else null)
    fun column()=LinearLayout(activity).apply { orientation=LinearLayout.VERTICAL }
    fun text(value:CharSequence,size:Float=16f,secondary:Boolean=false)=ClipboardPayload.CopyText(activity).apply {
        text=value;textSize=size;setTextColor(if(secondary)muted else ink)
        setLineSpacing(dp(3).toFloat(),1f)
    }
    fun title(value:CharSequence,size:Float=PAGE)=text(value,size).apply { typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL) }
    /** A decorative mark inside the heading, with no extra focus stop or action. */
    fun brandedTitle(value:String,size:Float=PAGE)=title(value,size).apply {
        val side=dp(32)
        val mark=activity.getDrawable(R.mipmap.ic_launcher)?.apply { setBounds(0,0,side,side) }
        setCompoundDrawablesRelative(mark,null,null,null)
        compoundDrawablePadding=dp(8)
        isAccessibilityHeading=true
    }
    fun brandIdentity()=LinearLayout(activity).apply {
        gravity=Gravity.CENTER_VERTICAL
        addView(ImageView(activity).apply {
            setImageResource(R.mipmap.ic_launcher)
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(dp(48),dp(48)).apply { marginEnd=dp(12) })
        addView(title(activity.getString(R.string.app_name),SECTION),LinearLayout.LayoutParams(0,-2,1f))
    }
    /** Three levels: filled (the one main action), tonal (a second step that still matters), text (everything else). */
    fun button(value:String,primary:Boolean=false,danger:Boolean=false,tonal:Boolean=false,action:()->Unit)=Button(activity).apply {
        text=value;isAllCaps=false;textSize=14f;minHeight=dp(48);minimumHeight=dp(48);minWidth=0;minimumWidth=0
        setPadding(dp(16),dp(8),dp(16),dp(8));stateListAnimator=null
        level(this,primary,danger,tonal)
        setOnClickListener { action() }
    }
    /** Gives [button] the look of its level. A button that waits for a field to be filled is tonal until then and filled after. */
    fun level(button:Button,primary:Boolean=false,danger:Boolean=false,tonal:Boolean=false) {
        val off=intArrayOf(-android.R.attr.state_enabled)
        // A text button has no surface to mark it as an action, and in the dark theme its colour is close to the grey of
        // supporting text. Its weight sets it apart from the captions around it.
        button.typeface=if(primary || tonal)Typeface.create("sans-serif-medium",Typeface.NORMAL) else Typeface.create("sans-serif",Typeface.BOLD)
        val foreground=if(primary)color(R.color.on_accent) else if(danger)color(R.color.danger) else if(tonal)ink else accent
        button.setTextColor(ColorStateList(arrayOf(off,intArrayOf()),intArrayOf(muted,foreground)))
        // A filled button that cannot be pressed loses its fill, so its grey label stays readable.
        val fill=if(primary)ColorStateList(arrayOf(off,intArrayOf()),intArrayOf(color(R.color.secondary_surface),if(danger)color(R.color.danger) else accent))
            else ColorStateList.valueOf(if(tonal)color(R.color.secondary_surface) else android.graphics.Color.TRANSPARENT)
        // Pressed, a filled button takes a veil of its label's colour, so the label stays readable; the others take the usual highlight.
        val press=if(primary)(color(R.color.on_accent) and 0xFFFFFF) or (0x33 shl 24) else color(R.color.selected)
        button.background=RippleDrawable(ColorStateList.valueOf(press),GradientDrawable().apply { color=fill;cornerRadius=dp(14).toFloat() },null)
    }
    fun icon(drawable:Int,label:String,action:()->Unit)=ImageButton(activity).apply {
        setImageResource(drawable);imageTintList=ColorStateList.valueOf(ink);contentDescription=label
        background=ripple(android.graphics.Color.TRANSPARENT,24);setPadding(dp(12),dp(12),dp(12),dp(12))
        layoutParams=LinearLayout.LayoutParams(dp(48),dp(48));setOnClickListener { action() }
    }
    /** A compact icon-over-label button for action bars. */
    fun tool(icon:Int,label:String,enabled:Boolean=true,danger:Boolean=false,action:()->Unit)=Button(activity).apply {
        text=label;isAllCaps=false;textSize=12f;stateListAnimator=null;minWidth=0;minimumWidth=0;isEnabled=enabled
        // A label that does not fit ("QR code" at a large font size) gets smaller instead of breaking into two lines. Android's
        // own shrinking goes by the height alone and drops the second word, so the size comes from the width the button got.
        maxLines=1
        addOnLayoutChangeListener { _,left,_,right,_,_,_,_,_ ->
            val full=android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,12f,resources.displayMetrics)
            val room=right-left-paddingLeft-paddingRight
            val wide=android.text.TextPaint(paint).apply { textSize=full }.measureText(text.toString())
            val fit=if(room<=0 || wide<=room)full else maxOf(full*7/12,full*room/wide*0.98f)
            if(kotlin.math.abs(fit-textSize)>0.5f)post { setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX,fit) }
        }
        // Switched off, it is grey like every other control that is off.
        val tint=ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf()),intArrayOf(muted,if(danger)color(R.color.danger) else ink))
        setCompoundDrawablesRelativeWithIntrinsicBounds(0,icon,0,0);compoundDrawablePadding=dp(4)
        compoundDrawableTintList=tint;setTextColor(tint)
        setPadding(dp(4),dp(8),dp(4),dp(8));background=ripple(android.graphics.Color.TRANSPARENT,12)
        setOnClickListener { action() }
    }
    /** A one-line chip with a small icon in front: one part of a text that can be copied on its own. */
    fun chip(icon:Int,value:String,description:String,action:()->Unit)=text(value,14f).apply {
        maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.MIDDLE;maxWidth=dp(240);gravity=Gravity.CENTER_VERTICAL;minHeight=dp(48)
        // Drawn 40 dp high inside a 48 dp touch area.
        setPadding(dp(12),0,dp(14),0);setLineSpacing(0f,1f);background=ripple(color(R.color.secondary_surface),20).apply { setLayerInset(0,0,dp(4),0,dp(4)) }
        setCompoundDrawablesRelative(activity.getDrawable(icon)?.mutate()?.apply { setBounds(0,0,dp(18),dp(18));setTint(muted) },null,null,null)
        compoundDrawablePadding=dp(8);contentDescription=description;isClickable=true;isFocusable=true
        accessibilityDelegate=object:View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host:View,info:android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host,info);info.className="android.widget.Button"
            }
        }
        setOnClickListener { action() }
    }
    fun divider()=View(activity).apply { setBackgroundColor(color(R.color.divider));layoutParams=LinearLayout.LayoutParams(-1,dp(1)) }
    fun space(height:Int)=View(activity).apply { layoutParams=LinearLayout.LayoutParams(1,dp(height)) }
    /** [strong] is for what the reader is asked to do; explanations and facts stay in the quieter colour. */
    fun paragraph(parent:LinearLayout,value:CharSequence,strong:Boolean=false) {
        // An arrow in a sentence ("Settings → Privacy") comes from another font; it must not make its line taller than the others.
        parent.addView(text(value,15f,!strong).apply { isFallbackLineSpacing=false });parent.addView(space(16))
    }
    /** The press highlight of a row reaches 12 dp past its text on both sides, so the text itself stands on the content edge
     * with headings, notes and buttons. Pages and sheets leave that room and do not clip it. */
    fun rowRipple()=LayerDrawable(arrayOf(ripple(android.graphics.Color.TRANSPARENT,12))).apply { setLayerInset(0,-dp(12),0,-dp(12),0) }
    fun actionRow(parent:LinearLayout,value:String,icon:Int?=null,enabled:Boolean=true,danger:Boolean=false,opens:Boolean=false,action:()->Unit):View {
        val surface=parent as? Group
        val row=LinearLayout(activity).apply {
            gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(52);setPadding(0,dp(4),0,dp(4))
            background=rowRipple();isEnabled=enabled
            isFocusable=enabled;isClickable=enabled;contentDescription=value
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityDelegate=object:View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host:View,info:android.view.accessibility.AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host,info);info.className="android.widget.Button"
                }
            }
            setOnClickListener { if(isEnabled)action() }
        }
        icon?.let { res -> row.addView(ImageView(activity).apply {
            setImageResource(res);imageTintList=ColorStateList.valueOf(if(!enabled)muted else if(danger)color(R.color.danger) else ink)
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(dp(22),dp(22)).apply { marginEnd=dp(16) }) }
        row.addView(text(value).apply {
            setTextColor(if(!enabled)muted else if(danger)color(R.color.danger) else ink)
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(0,-2,1f))
        // The same arrow as on settings rows: this row leads to another page or sheet.
        if(opens)row.addView(ImageView(activity).apply {
            setImageResource(R.drawable.ic_chevron);imageTintList=ColorStateList.valueOf(if(enabled)muted else color(R.color.divider))
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(dp(22),dp(22)).apply { marginStart=dp(12) })
        parent.addView(row);surface?.row(row)
        return row
    }
    data class PreferenceRow(val view:View,val summary:TextView)
    fun preferenceRow(parent:LinearLayout,value:String,summary:String,enabled:Boolean=true,action:()->Unit):PreferenceRow {
        val detail=text(summary,14f,true)
        val surface=parent as? Group
        val row=object:LinearLayout(activity) {
            override fun setEnabled(enabled:Boolean) {
                super.setEnabled(enabled)
                fun update(view:View) {
                    view.isEnabled=enabled
                    if(view is ViewGroup)for(i in 0 until view.childCount)update(view.getChildAt(i))
                }
                for(i in 0 until childCount)update(getChildAt(i))
            }
        }.apply {
            gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(76);setPadding(0,dp(12),0,dp(12))
            background=rowRipple()
            isClickable=true;isFocusable=enabled
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES
            setOnClickListener { if(isEnabled)action() }
        }
        val body=column().apply {
            addView(text(value).apply {
                setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf()),intArrayOf(muted,ink)))
            })
            addView(space(4));addView(detail)
        }
        row.addView(body,LinearLayout.LayoutParams(0,-2,1f))
        // One look for a row that cannot be used now, the same as a switch that cannot: its words stay readable in the
        // grey of supporting text, and the mark that invites a tap (the arrow here, the track there) goes pale.
        row.addView(ImageView(activity).apply {
            setImageResource(R.drawable.ic_chevron)
            imageTintList=ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled),intArrayOf()),intArrayOf(color(R.color.divider),muted))
        },LinearLayout.LayoutParams(dp(22),dp(22)).apply { marginStart=dp(12) })
        fun hideChildren(view:View) {
            view.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            if(view is ViewGroup)for(i in 0 until view.childCount)hideChildren(view.getChildAt(i))
        }
        for(i in 0 until row.childCount)hideChildren(row.getChildAt(i))
        row.contentDescription="$value. $summary"
        row.accessibilityDelegate=object:View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host:View,info:android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host,info);info.className="android.widget.Button"
                info.contentDescription="$value. ${detail.text}"
            }
        }
        row.isEnabled=enabled;parent.addView(row);surface?.row(row)
        return PreferenceRow(row,detail)
    }
    /** Off: a light outlined track with a small grey thumb. On: a filled track with a large thumb. The state never rests on thumb position alone. */
    fun styleSwitch(control:Switch) {
        val off=intArrayOf(-android.R.attr.state_enabled);val on=intArrayOf(android.R.attr.state_checked)
        // 52 x 32 dp. The thumb travels in a 20 dp box 6 dp inside the track: a 16 dp square rests 8 dp from the left end,
        // a 24 dp square 4 dp from the right end, the same distance as above and below it. The track's corners follow the thumb's.
        fun track(fill:Int,stroke:Int?)=shape(fill,12,stroke).apply { setSize(dp(52),dp(32));setPadding(dp(6),0,dp(6),0) }
        fun thumb(fill:Int,size:Int)=Dot(dp(20),dp(size),fill)
        control.trackTintList=null;control.thumbTintList=null;control.splitTrack=false;control.switchMinWidth=dp(52)
        // The label keeps 16 dp from the track on either side of it, also when it runs the full width or the row is mirrored.
        control.switchPadding=dp(16)
        control.trackDrawable=StateListDrawable().apply {
            addState(off+on,track(color(R.color.divider),null));addState(off,track(color(R.color.secondary_surface),color(R.color.divider)))
            addState(on,track(accent,null));addState(intArrayOf(),track(color(R.color.secondary_surface),muted))
        }
        control.thumbDrawable=StateListDrawable().apply {
            addState(off+on,thumb(color(R.color.surface),24));addState(off,thumb(color(R.color.divider),16))
            addState(on,thumb(color(R.color.on_accent),24));addState(intArrayOf(),thumb(muted,16))
        }
        control.setTextColor(ColorStateList(arrayOf(off,intArrayOf()),intArrayOf(muted,ink)))
    }
    /**
     * The room of a switch row in a group, for a label of one line or more. Alone, the label keeps 10 dp above and below it.
     * Over a description ([described], placed by [switchNote]) it sits low, close to the description.
     */
    fun switchRoom(control:Switch,described:Boolean) {
        control.minimumHeight=dp(if(described)48 else 52)
        control.setPadding(0,dp(if(described)12 else 10),0,dp(if(described)2 else 10))
    }
    /**
     * Puts [note], the description added under the switch row [control], 4 dp under the label, as a preference row's summary
     * stands under its title: over the lower part of the track while the label has one line, lower once it wraps. Asked
     * again with each layout, because the label wraps with the width and the font size.
     */
    fun switchNote(control:Switch,note:View) {
        control.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ ->
            val label=control.layout ?: return@addOnLayoutChangeListener
            val gap=control.totalPaddingTop+label.height+dp(4)-control.height
            val params=note.layoutParams as ViewGroup.MarginLayoutParams
            if(params.topMargin!=gap) { params.topMargin=gap;note.layoutParams=params }
        }
    }
    /** Buttons that stand side by side, or one over the other, keep 8 dp between their surfaces. */
    fun gaps(row:LinearLayout)=row.apply {
        for(i in 1 until childCount)(getChildAt(i).layoutParams as LinearLayout.LayoutParams).let { if(orientation==LinearLayout.VERTICAL)it.topMargin=dp(8) else it.marginStart=dp(8) }
    }
    /** Marks the closing button of a sheet: it stays in view at the bottom while the rest scrolls. */
    fun foot(view:View)=view.apply { tag=SHEET_FOOT }
    fun sheet(title:String,content:(LinearLayout,Dialog)->Unit):Dialog {
        val dialog=Dialog(activity)
        ScreenPrivacy.apply(dialog.window,AppSettings(activity))
        dialog.window?.setBackgroundDrawableResource(android.R.color.transparent)
        val box=column().apply { setPadding(dp(20),dp(12),dp(20),dp(20));clipToPadding=false;clipChildren=false }
        val handle=SheetHandle(activity).apply { minimumHeight=dp(48);contentDescription=activity.getString(R.string.dismiss_panel);isClickable=true;isFocusable=true }
        handle.addView(View(activity).apply { background=shape(muted,2) },FrameLayout.LayoutParams(dp(32),dp(4),Gravity.CENTER))
        handle.setOnClickListener { dialog.dismiss() }
        // The handle and the title stay put; only what is under them scrolls.
        val head=column().apply { setPadding(dp(20),dp(12),dp(20),dp(8)) }
        head.addView(handle,LinearLayout.LayoutParams(-1,dp(48)))
        head.addView(title(title).apply { isAccessibilityHeading=true });content(box,dialog)
        // A choice reacts across the whole row, not only on its circle and label.
        // Android draws the circle or box of a choice 6 dp inside its view: moved out, it stands on the content edge with the text above it.
        fun outdent(view:View) { (view.layoutParams as? ViewGroup.MarginLayoutParams)?.let { it.marginStart=-dp(6);view.layoutParams=it } }
        fun widen(view:View) {
            if(view is RadioGroup) { outdent(view);for(i in 0 until view.childCount)view.getChildAt(i).let { it.layoutParams=it.layoutParams.apply { width=-1 } } }
            else if(view is CheckBox)outdent(view)
            else if(view is ViewGroup)for(i in 0 until view.childCount)widen(view.getChildAt(i))
        }
        widen(box)
        val foot=column().apply { setPadding(dp(20),dp(4),dp(20),dp(12)) }
        while(box.childCount>0 && box.getChildAt(box.childCount-1).tag==SHEET_FOOT) {
            val last=box.getChildAt(box.childCount-1);box.removeView(last);foot.addView(last,0)
        }
        if(foot.childCount>0)box.setPadding(dp(20),dp(12),dp(20),dp(8))
        // With the keyboard open, a field keeps in view what follows it (the button that uses it) as far as the room allows.
        // Android on its own scrolls only until the field itself shows, which leaves that button under the keyboard.
        val scroll=object:ScrollView(activity) {
            override fun computeScrollDeltaToGetChildRectOnScreen(rect:android.graphics.Rect):Int {
                val field=findFocus() as? EditText
                if(field!=null && childCount>0 && rootWindowInsets?.isVisible(WindowInsets.Type.ime())==true) {
                    val place=android.graphics.Rect();field.getDrawingRect(place);offsetDescendantRectToMyCoords(field,place)
                    // The field first: below it, as much of the rest as fits under it.
                    val top=minOf(rect.top,place.top)
                    if(rect.bottom-top<=height)rect.set(rect.left,top,rect.right,maxOf(rect.bottom,minOf(getChildAt(0).height,top+height)))
                }
                return super.computeScrollDeltaToGetChildRectOnScreen(rect)
            }
        }.apply { isFillViewport=false;addView(box);isVerticalScrollBarEnabled=false }
        val corner=dp(24).toFloat()
        // A sheet follows the finger down from anywhere on it, unless what is under the finger can still scroll up.
        val slop=android.view.ViewConfiguration.get(activity).scaledTouchSlop
        fun scrollsUp(view:View,x:Int,y:Int):Boolean {
            if(view.visibility!=View.VISIBLE)return false
            val at=IntArray(2);view.getLocationOnScreen(at)
            if(x<at[0] || x>=at[0]+view.width || y<at[1] || y>=at[1]+view.height)return false
            if(view.canScrollVertically(-1))return true
            return view is ViewGroup && (0 until view.childCount).any { scrollsUp(view.getChildAt(it),x,y) }
        }
        val panel=object:LinearLayout(activity) {
            private var startX=0f;private var startY=0f;private var pulling=false;private var dim=0f
            private fun pull(event:MotionEvent):Boolean {
                val decor=dialog.window?.decorView ?: return false
                when(event.actionMasked) {
                    MotionEvent.ACTION_DOWN->{ decor.animate().cancel();startX=event.rawX;startY=event.rawY;pulling=false;dim=dialog.window?.attributes?.dimAmount?:0f }
                    MotionEvent.ACTION_MOVE->{
                        val down=event.rawY-startY
                        if(!pulling && down>slop && down>kotlin.math.abs(event.rawX-startX) && !scrollsUp(this,startX.toInt(),startY.toInt())) { pulling=true;startY=event.rawY }
                        if(pulling) {
                            val moved=(event.rawY-startY).coerceAtLeast(0f)
                            decor.translationY=moved
                            // The page behind comes back as the sheet leaves.
                            dialog.window?.setDimAmount(dim*(1f-(moved/height.coerceAtLeast(1)).coerceIn(0f,1f)))
                        }
                    }
                    MotionEvent.ACTION_UP,MotionEvent.ACTION_CANCEL->if(pulling) {
                        pulling=false
                        if(event.actionMasked==MotionEvent.ACTION_UP && event.rawY-startY>minOf(dp(96),height/4))dialog.dismiss()
                        else {
                            dialog.window?.setDimAmount(dim)
                            if(ScreenPrivacy.motionEnabled(AppSettings(activity)))decor.animate().translationY(0f).setDuration(120).start() else decor.translationY=0f
                        }
                        return true
                    }
                }
                return pulling
            }
            override fun onInterceptTouchEvent(event:MotionEvent)=pull(event)
            // The handle keeps its own tap for closing; this only follows a pull.
            @android.annotation.SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(event:MotionEvent):Boolean { pull(event);return true }
            override fun onMeasure(w:Int,h:Int) {
                // At most 82% of the screen, and never under the status bar when the keyboard takes its share.
                val full=activity.windowManager.currentWindowMetrics.bounds.height()
                val limit=minOf((full*.82).toInt()+paddingBottom,full-dp(40))
                val available=if(MeasureSpec.getMode(h)==MeasureSpec.UNSPECIFIED)limit else minOf(limit,MeasureSpec.getSize(h))
                super.onMeasure(w,MeasureSpec.makeMeasureSpec(available,MeasureSpec.AT_MOST))
            }
        }.apply {
            orientation=LinearLayout.VERTICAL;accessibilityPaneTitle=title
            background=GradientDrawable().apply { setColor(color(R.color.surface));cornerRadii=floatArrayOf(corner,corner,corner,corner,0f,0f,0f,0f) }
            addView(head);addView(scroll,LinearLayout.LayoutParams(-1,0,1f));if(foot.childCount>0)addView(foot)
        }
        // A line marks the title and the closing button once content has scrolled under them.
        fun line()=View(activity).apply { setBackgroundColor(color(R.color.divider));visibility=View.INVISIBLE }
        val above=line();val below=line()
        panel.addView(above,1,LinearLayout.LayoutParams(-1,dp(1)))
        if(foot.childCount>0)panel.addView(below,3,LinearLayout.LayoutParams(-1,dp(1)))
        fun edges() {
            above.visibility=if(scroll.canScrollVertically(-1))View.VISIBLE else View.INVISIBLE
            below.visibility=if(scroll.canScrollVertically(1))View.VISIBLE else View.INVISIBLE
        }
        scroll.setOnScrollChangeListener { _,_,_,_,_ -> edges() }
        scroll.addOnLayoutChangeListener { _,_,_,_,_,_,_,_,_ -> edges() }
        // The sheet reaches the bottom edge of the screen and keeps its content clear of the system bar and the keyboard itself.
        panel.setOnApplyWindowInsetsListener { view,insets ->
            val bars=insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val bottom=maxOf(bars.bottom,insets.getInsets(WindowInsets.Type.ime()).bottom)
            view.setPadding(0,0,0,bottom)
            // On a short window with the keyboard open the handle gives its room to the content.
            handle.visibility=if(activity.windowManager.currentWindowMetrics.bounds.height()-bottom<dp(360))View.GONE else View.VISIBLE
            insets
        }
        // The keyboard can report its height in two steps while it slides in, and a sheet that grows at the second step is then
        // laid out taller than its window, which Android does not resize until the next layout: its bottom stays under the keyboard.
        panel.setWindowInsetsAnimationCallback(object:WindowInsetsAnimation.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
            override fun onProgress(insets:WindowInsets,running:MutableList<WindowInsetsAnimation>)=insets
            override fun onEnd(animation:WindowInsetsAnimation) { if(animation.typeMask and WindowInsets.Type.ime()!=0)panel.requestLayout() }
        })
        dialog.setContentView(panel)
        val light=activity.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK!=android.content.res.Configuration.UI_MODE_NIGHT_YES
        dialog.window?.apply {
            setGravity(Gravity.BOTTOM);setLayout(-1,-2)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            // Without this flag Android keeps the system bars out of a dialog by itself and reports no insets to it.
            addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN)
            setDecorFitsSystemWindows(false);attributes=attributes.apply { fitInsetsTypes=0 }
            @Suppress("DEPRECATION")
            navigationBarColor=android.graphics.Color.TRANSPARENT
            isNavigationBarContrastEnforced=false
            insetsController?.setSystemBarsAppearance(if(light)WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0,WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
            setWindowAnimations(if(ScreenPrivacy.motionEnabled(AppSettings(activity)))R.style.SheetMotion else 0)
        }
        // As wide as a phone held upright. Wider than 600 dp it stands free, and beside a camera cutout Android places it in the
        // room that is left: there it keeps 16 dp from both sides of that room instead of touching its far edge.
        val window=activity.windowManager.currentWindowMetrics
        val cutout=window.windowInsets.getInsets(WindowInsets.Type.displayCutout())
        val room=window.bounds.width()-cutout.left-cutout.right
        dialog.show();dialog.window?.setLayout(if(room>dp(600))minOf(dp(600),room-dp(32)) else room,-2)
        return dialog
    }
}

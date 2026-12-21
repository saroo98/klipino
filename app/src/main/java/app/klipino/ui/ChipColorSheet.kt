package app.klipino.ui

import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.SweepGradient
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.SeekBar
import android.widget.TextView
import app.klipino.R
import app.klipino.core.ChipColor

/**
 * Chooses the colour of one chip: Default (the app's own look), nine colours, or one the person makes with a hue and an
 * intensity. A choice shows at once, on the chip behind the sheet as well, and stays when the sheet is closed in any way.
 * [show] opens a sheet with a title; the screen keeps track of it, so it hides with the others behind the app lock.
 */
class ChipColorSheet(private val ui:Ui,private val show:(String,(LinearLayout,Dialog)->Unit)->Dialog) {
    private fun s(id:Int)=ui.activity.getString(id)

    /** A round swatch, 36 dp inside its 48 dp touch area, with a ring and a check mark while it is the chosen one. */
    private class Swatch(context:Context,private val ui:Ui):View(context) {
        var fill=0;var hues:IntArray?=null;var inner:Int?=null;var check=0
        var chosen=false;set(value) { field=value;invalidate() }
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
        private val mark=context.getDrawable(R.drawable.ic_check)?.mutate()
        private var gradient:SweepGradient?=null
        override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int) { gradient=hues?.let { SweepGradient(w/2f,h/2f,it,null) } }
        override fun onDraw(canvas:Canvas) {
            val x=width/2f;val y=height/2f;val radius=ui.dp(18).toFloat()
            paint.style=Paint.Style.FILL
            val sweep=hues
            if(sweep!=null) {
                paint.shader=gradient;canvas.drawCircle(x,y,radius,paint);paint.shader=null
                inner?.let { paint.color=it;canvas.drawCircle(x,y,radius-ui.dp(5),paint) }
            } else { paint.color=fill;canvas.drawCircle(x,y,radius,paint) }
            if(!chosen)return
            paint.style=Paint.Style.STROKE;paint.strokeWidth=ui.dp(2).toFloat();paint.color=ui.ink
            canvas.drawCircle(x,y,radius+ui.dp(4),paint)
            if(sweep==null || inner!=null) mark?.apply {
                val half=ui.dp(10);setBounds((x-half).toInt(),(y-half).toInt(),(x+half).toInt(),(y+half).toInt());setTint(check);draw(canvas)
            }
        }
    }

    /**
     * A row that names the colour a new folder gets, and opens this sheet: one row more where a folder is named. [name] is
     * what the folder is called so far. Returns what was chosen; null is Default.
     */
    fun row(parent:LinearLayout,name:()->String?):()->String? {
        var picked:String?=null
        // As high as the editor's Folder row and in the same type: the name on one side, what is chosen on the other.
        val row=LinearLayout(ui.activity).apply {
            gravity=Gravity.CENTER_VERTICAL;minimumHeight=ui.dp(52);setPadding(0,ui.dp(8),0,ui.dp(8));background=ui.rowRipple()
            isClickable=true;isFocusable=true
            accessibilityDelegate=object:View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host:View,info:AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host,info);info.className="android.widget.Button"
                }
            }
        }
        row.addView(ui.text(s(R.string.folder_color)).apply { importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO })
        val value=ui.text("",16f,true).apply { gravity=Gravity.END;maxLines=1;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        row.addView(value,LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=ui.dp(16) })
        val dot=View(ui.activity).apply { importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO }
        row.addView(dot,LinearLayout.LayoutParams(ui.dp(16),ui.dp(16)).apply { marginStart=ui.dp(10) })
        row.addView(android.widget.ImageView(ui.activity).apply {
            setImageResource(R.drawable.ic_chevron);imageTintList=ColorStateList.valueOf(ui.muted);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(ui.dp(22),ui.dp(22)).apply { marginStart=ui.dp(8) })
        fun shown() {
            value.text=ChipColorStore.label(ui.activity,picked)
            dot.background=GradientDrawable().apply { shape=GradientDrawable.OVAL;setColor(ChipColorStore.mark(ui.activity,picked) ?: ui.accent) }
            row.contentDescription="${s(R.string.folder_color)}. ${value.text}"
        }
        row.setOnClickListener {
            val folder=name()?.takeIf { it.isNotBlank() }
            open(folder ?: s(R.string.note_folder),picked,if(folder==null)s(R.string.folder_color) else null) { picked=it;shown() }
        }
        shown();parent.addView(row,LinearLayout.LayoutParams(-1,-2))
        return { picked }
    }

    /**
     * [label] is the chip's name, in the title and on the preview of a custom colour; [title] replaces the title.
     * [changed] gets every choice at once; null is Default.
     */
    fun open(label:String,current:String?,title:String?=null,changed:(String?)->Unit):Dialog=show(title ?: ui.activity.getString(R.string.chip_color_title,label)) { box,dialog ->
        val activity=ui.activity
        val dark=ChipColorStore.dark(activity)
        var chosen=ChipColor.valid(current)
        var custom=ChipColor.valid(current)?.takeIf { ChipColor.name(it)==null }
        val cells=ArrayList<Pair<Swatch,()->Boolean>>()
        val caption=ui.text("",14f,true).apply { gravity=Gravity.CENTER;setPadding(0,ui.dp(4),0,0) }
        val panel=ui.column()
        lateinit var showCustom:()->Unit
        fun refresh() {
            cells.forEach { (swatch,isChosen) -> swatch.chosen=isChosen() }
            caption.text=ChipColorStore.label(activity,chosen)
        }
        fun choose(seed:String?) { chosen=seed;refresh();changed(seed) }
        fun swatch(name:String,isChosen:()->Boolean,pick:()->Unit)=Swatch(activity,ui).apply {
            contentDescription=name;isClickable=true;isFocusable=true
            background=RippleDrawable(ColorStateList.valueOf(ui.color(R.color.selected)),null,GradientDrawable().apply { shape=GradientDrawable.OVAL;setColor(-1) })
            accessibilityDelegate=object:View.AccessibilityDelegate() {
                override fun onInitializeAccessibilityNodeInfo(host:View,info:AccessibilityNodeInfo) {
                    super.onInitializeAccessibilityNodeInfo(host,info);info.className=RadioButton::class.java.name;info.isCheckable=true;info.isChecked=isChosen()
                }
            }
            setOnClickListener { pick() }
            cells+=this to isChosen
        }
        val all=ArrayList<Swatch>()
        all+=swatch(s(R.string.color_default),{ chosen==null }) { choose(null);panel.visibility=View.GONE }.apply {
            fill=ui.accent;check=ui.color(R.color.on_accent)
        }
        ChipColor.PALETTE.forEach { (_,seed) ->
            val tones=ChipColor.tones(seed,dark)
            all+=swatch(ChipColorStore.label(activity,seed),{ chosen==seed }) { choose(seed);panel.visibility=View.GONE }.apply { fill=tones.chosenFill;check=tones.chosenLabel }
        }
        val customSwatch=swatch(s(R.string.color_custom),{ chosen!=null && chosen==custom }) { showCustom() }.apply {
            hues=IntArray(13) { ChipColor.tones(ChipColor.custom(it*30.0,0.8),dark).chosenFill }
        }
        all+=customSwatch
        // Rows of equal length: 6 and 5 on a phone held upright, 4, 4 and 3 on a narrow one.
        val window=activity.windowManager.currentWindowMetrics.bounds.width()
        val room=(if(window>ui.dp(600))minOf(ui.dp(600),window-ui.dp(32)) else window)-ui.dp(40)
        val rows=(all.size+(room/ui.dp(52)).coerceAtLeast(4)-1)/(room/ui.dp(52)).coerceAtLeast(4)
        val columns=(all.size+rows-1)/rows
        all.chunked(columns).forEach { line ->
            val row=LinearLayout(activity).apply { gravity=Gravity.CENTER_VERTICAL }
            line.forEach { row.addView(it,LinearLayout.LayoutParams(0,ui.dp(52),1f)) }
            repeat(columns-line.size) { row.addView(View(activity),LinearLayout.LayoutParams(0,ui.dp(52),1f)) }
            box.addView(row,LinearLayout.LayoutParams(-1,-2))
        }
        box.addView(caption,LinearLayout.LayoutParams(-1,-2))

        // The custom colour: how its chip looks unchosen and chosen, over a hue and an intensity slider.
        fun previewChip()=TextView(activity).apply {
            text=label;textSize=14f;maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;maxWidth=ui.dp(150);gravity=Gravity.CENTER
            minHeight=ui.dp(36);setPadding(ui.dp(16),0,ui.dp(16),0);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val plain=previewChip();val strong=previewChip()
        val previews=LinearLayout(activity).apply { gravity=Gravity.CENTER;setPadding(0,ui.dp(12),0,ui.dp(4)) }
        previews.addView(plain);previews.addView(strong,LinearLayout.LayoutParams(-2,-2).apply { marginStart=ui.dp(8) })
        panel.addView(previews,LinearLayout.LayoutParams(-1,-2))
        // One track per slider whose colours change: a new drawable would be laid out over the whole 48 dp height.
        fun slider(name:Int,max:Int):SeekBar {
            panel.addView(ui.text(s(name),14f,true).apply { setPadding(0,ui.dp(12),0,0);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO })
            return SeekBar(activity).apply {
                this.max=max;contentDescription=s(name);splitTrack=false;minimumHeight=ui.dp(48)
                minHeight=ui.dp(12);maxHeight=ui.dp(12);setPadding(ui.dp(12),0,ui.dp(12),0)
                progressDrawable=GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,intArrayOf(0,0)).apply { cornerRadius=ui.dp(6).toFloat() }
                thumb=GradientDrawable().apply { shape=GradientDrawable.OVAL;setColor(ui.color(R.color.surface));setStroke(ui.dp(2),ui.ink);setSize(ui.dp(24),ui.dp(24)) }
                thumbOffset=ui.dp(12)
            }.also { panel.addView(it,LinearLayout.LayoutParams(-1,ui.dp(48)).apply { marginStart=-ui.dp(12);marginEnd=-ui.dp(12) }) }
        }
        val hue=slider(R.string.color_hue,359);val intensity=slider(R.string.color_intensity,100)
        fun paint() {
            val seed=custom ?: return
            val tones=ChipColor.tones(seed,dark)
            plain.background=ui.shape(tones.fill,18);plain.setTextColor(tones.label)
            strong.background=ui.shape(tones.chosenFill,18);strong.setTextColor(tones.chosenLabel)
            customSwatch.inner=tones.chosenFill;customSwatch.check=tones.chosenLabel;customSwatch.invalidate()
            val h=hue.progress.toDouble();val c=intensity.progress/100.0
            (hue.progressDrawable as GradientDrawable).colors=IntArray(13) { ChipColor.tones(ChipColor.custom(it*30.0,c),dark).chosenFill }
            (intensity.progressDrawable as GradientDrawable).colors=intArrayOf(ChipColor.tones(ChipColor.custom(h,0.0),dark).chosenFill,ChipColor.tones(ChipColor.custom(h,1.0),dark).chosenFill)
            intensity.stateDescription="${intensity.progress}%"
        }
        val follow=object:SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar:SeekBar,progress:Int,fromUser:Boolean) {
                if(!fromUser)return
                custom=ChipColor.custom(hue.progress.toDouble(),intensity.progress/100.0);paint();choose(custom)
            }
            override fun onStartTrackingTouch(bar:SeekBar) {}
            override fun onStopTrackingTouch(bar:SeekBar) {}
        }
        showCustom={
            if(custom==null) {
                // Starts from the hue of the colour the chip has, or a calm blue.
                val (h,_)=chosen?.let { ChipColor.hueAndIntensity(it) } ?: (230.0 to 0.0)
                custom=ChipColor.custom(h,0.7)
            }
            val (h,c)=ChipColor.hueAndIntensity(custom!!)
            hue.progress=h.toInt().coerceIn(0,359);intensity.progress=(c*100).toInt().coerceIn(0,100)
            panel.visibility=View.VISIBLE;paint();choose(custom)
        }
        hue.setOnSeekBarChangeListener(follow);intensity.setOnSeekBarChangeListener(follow)
        panel.visibility=View.GONE
        box.addView(panel,LinearLayout.LayoutParams(-1,-2))
        if(chosen!=null && chosen==custom) {
            val (h,c)=ChipColor.hueAndIntensity(custom!!)
            hue.progress=h.toInt().coerceIn(0,359);intensity.progress=(c*100).toInt().coerceIn(0,100)
            panel.visibility=View.VISIBLE;paint()
        }
        refresh()
        box.addView(ui.space(8))
        box.addView(ui.foot(ui.button(s(R.string.done)) { dialog.dismiss() }))
    }
}

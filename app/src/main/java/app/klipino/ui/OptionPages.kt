package app.klipino.ui

import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.View
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.Switch
import app.klipino.R
import app.klipino.client.ImageStore

/**
 * The pages Settings opens for the home screen widget and for Quick copy. Each choice is a row as in
 * Settings itself; [choose] opens a sheet of choices (title, explanation, labels, the chosen one) and reports the pick.
 */
class OptionPages(private val ui:Ui,private val pages:DetailPages,private val settings:AppSettings,
    private val choose:(Int,String?,List<String>,Int,(Int)->Unit)->Unit) {
    companion object {
        val sizeLabels=listOf(R.string.custom_small,R.string.custom_medium,R.string.custom_large)
        val imageLabels=listOf(R.string.setting_off)+sizeLabels
        val backgroundLabels=listOf(R.string.custom_solid,R.string.custom_soft,R.string.custom_clear)
        val quickSizeLabels=listOf(R.string.custom_compact,R.string.custom_standard,R.string.custom_tall)
        val positionLabels=listOf(R.string.custom_top,R.string.custom_middle,R.string.custom_bottom)
        /** Each way to keep a copied image: its name and the line that says what it does. */
        val qualityLabels=linkedMapOf(ImageStore.Quality.ORIGINAL to (R.string.custom_quality_original to R.string.custom_quality_original_body),
            ImageStore.Quality.HIGH to (R.string.custom_quality_high to R.string.custom_quality_high_body),
            ImageStore.Quality.SMALLER to (R.string.custom_quality_smaller to R.string.custom_quality_smaller_body))
        /** Fills the "Image quality" sheet: every choice with its explanation under its name. */
        fun quality(ui:Ui,box:LinearLayout,dialog:Dialog,changed:()->Unit) {
            val context=ui.activity
            ui.paragraph(box,context.getString(R.string.custom_image_quality_body))
            val radios=RadioGroup(context)
            qualityLabels.forEach { (quality,labels) -> radios.addView(RadioButton(context).apply {
                id=View.generateViewId();tag=quality;textSize=16f;setTextColor(ui.ink);minimumHeight=ui.dp(52)
                setPadding(paddingLeft,ui.dp(8),paddingRight,ui.dp(8));setLineSpacing(ui.dp(2).toFloat(),1f)
                text=SpannableStringBuilder(context.getString(labels.first)).append("\n").apply {
                    val start=length;append(context.getString(labels.second))
                    setSpan(RelativeSizeSpan(.875f),start,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    setSpan(ForegroundColorSpan(ui.muted),start,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                isChecked=ImageStore.quality(context)==quality
            }) }
            radios.setOnCheckedChangeListener { group,id ->
                dialog.dismiss();ImageStore.setQuality(context,group.findViewById<RadioButton>(id).tag as ImageStore.Quality);changed()
            }
            box.addView(radios);box.addView(ui.space(8));box.addView(ui.text(context.getString(R.string.custom_quality_note),14f,true))
            box.addView(ui.foot(ui.button(context.getString(R.string.done)){dialog.dismiss()}))
        }
    }
    private fun s(id:Int)=ui.activity.getString(id)
    private fun lineLabels()=AppSettings.lineChoices.map { ui.activity.resources.getQuantityString(R.plurals.custom_lines_count,it,it) }

    /**
     * The rows of one page, in sections: a heading over one surface each. [refresh] writes every current choice under its
     * title again; [changed] runs after each change.
     */
    private inner class Rows(private val content:LinearLayout,private val changed:()->Unit) {
        private val summaries=ArrayList<()->Unit>()
        private lateinit var box:Ui.Group
        fun refresh() { summaries.forEach { it() } }
        fun section(title:Int) { ui.sectionHeading(content,s(title));box=ui.group(content) }
        fun row(tag:String,title:Int,summary:()->String,open:()->Unit) {
            val row=ui.preferenceRow(box,s(title),summary(),action=open)
            row.view.tag=tag;summaries+={ row.summary.text=summary() }
        }
        /** A row that shows one of [labels] and opens the sheet to pick another. */
        fun choice(tag:String,title:Int,labels:List<String>,current:()->Int,body:Int?=null,set:(Int)->Unit)=
            row(tag,title,{ labels[current()] }) { choose(title,body?.let(::s),labels,current()) { set(it);refresh();changed() } }
        fun toggle(title:Int,body:Int?,checked:Boolean,set:(Boolean)->Unit) {
            val control=Switch(ui.activity).apply {
                text=s(title);textSize=16f;ui.switchRoom(this,body!=null);isChecked=checked
                setOnCheckedChangeListener { _,value -> set(value);changed() }
            }
            ui.styleSwitch(control);box.addView(control,LinearLayout.LayoutParams(-1,-2));box.row(control)
            if(body!=null) {
                val text=ui.text(s(body),14f,true).apply { setPadding(0,0,0,ui.dp(12));contentDescription=null }
                box.addView(text,LinearLayout.LayoutParams(-1,-2));ui.switchNote(control,text);box.attach(text)
                control.contentDescription="${s(title)}. ${s(body)}"
            }
        }
    }

    /** What the widget lists and how it looks, under a small made-up widget that follows each choice. [changed] redraws the widgets on the home screen. */
    fun widget(back:()->Unit,changed:()->Unit):SettingsPage.Page {
        lateinit var rows:Rows
        lateinit var example:WidgetExample
        val view=pages.page(s(R.string.widget_shows),back) { content,_ ->
            example=WidgetExample(ui,settings,content)
            rows=Rows(content) { example.update();changed() }
            rows.section(R.string.widget_options_content)
            rows.choice("WIDGET_SHOWS",R.string.custom_shows,SettingsPage.widgetLabels.map(::s),{ AppSettings.widgetChoices.indexOf(settings.widgetShows) }) { settings.widgetShows=AppSettings.widgetChoices[it] }
            rows.choice("WIDGET_IMAGES",R.string.custom_images,imageLabels.map(::s),{ AppSettings.imageChoices.indexOf(settings.widgetImages) }) { settings.widgetImages=AppSettings.imageChoices[it] }
            rows.section(R.string.appearance)
            rows.choice("WIDGET_TEXT",R.string.custom_text_size,sizeLabels.map(::s),{ AppSettings.sizes.indexOf(settings.widgetText) }) { settings.widgetText=AppSettings.sizes[it] }
            rows.choice("WIDGET_LINES",R.string.custom_lines,lineLabels(),{ AppSettings.lineChoices.indexOf(settings.widgetLines) },R.string.custom_widget_lines_body) { settings.widgetLines=AppSettings.lineChoices[it] }
            rows.choice("WIDGET_BACKGROUND",R.string.custom_background,backgroundLabels.map(::s),{ AppSettings.backgrounds.indexOf(settings.widgetBackground) },R.string.custom_background_body) { settings.widgetBackground=AppSettings.backgrounds[it] }
        }
        return SettingsPage.Page(view) { rows.refresh();example.update() }
    }

    /** How the Quick copy panel looks and behaves; the panel reads these each time it opens. [tileMode] opens the choice of what the tile opens. */
    fun quickCopy(back:()->Unit,tileMode:()->Unit):SettingsPage.Page {
        lateinit var rows:Rows
        val view=pages.page(s(R.string.quick_copy),back) { content,_ ->
            rows=Rows(content) {}
            rows.section(R.string.quick_options_behaviour)
            rows.row(SettingsPage.Action.TILE_MODE.name,R.string.html_port_tile_opens,{ s(if(settings.tileMode=="history")R.string.open_full_history else R.string.quick_copy) },tileMode)
            rows.toggle(R.string.paste_after_pick,R.string.paste_after_pick_body,settings.pasteAfterPick) { settings.pasteAfterPick=it }
            rows.section(R.string.quick_options_layout)
            rows.choice("QUICK_SIZE",R.string.custom_size,quickSizeLabels.map(::s),{ AppSettings.quickSizes.indexOf(settings.quickSize) },R.string.custom_size_body) { settings.quickSize=AppSettings.quickSizes[it] }
            rows.choice("QUICK_POSITION",R.string.custom_position,positionLabels.map(::s),{ AppSettings.quickPositions.indexOf(settings.quickPosition) }) { settings.quickPosition=AppSettings.quickPositions[it] }
            rows.choice("QUICK_IMAGES",R.string.custom_images,imageLabels.map(::s),{ AppSettings.imageChoices.indexOf(settings.quickImages) }) { settings.quickImages=AppSettings.imageChoices[it] }
            rows.choice("QUICK_LINES",R.string.custom_lines,lineLabels(),{ AppSettings.lineChoices.indexOf(settings.quickLines) }) { settings.quickLines=AppSettings.lineChoices[it] }
            rows.section(R.string.quick_options_search)
            rows.toggle(R.string.custom_search,null,settings.quickSearch) { settings.quickSearch=it }
            rows.toggle(R.string.custom_filters,R.string.quick_filters_body,settings.quickFilters) { settings.quickFilters=it }
            ui.note(content,s(R.string.custom_picker_note))
        }
        return SettingsPage.Page(view) { rows.refresh() }
    }
}

/**
 * A small widget with made-up text, drawn by the rules the home screen widget follows ([HistoryWidget]): what it shows and
 * in which order, its pictures, text size, lines per item and background, over a neutral backdrop in place of a wallpaper.
 * It reads nothing of the history, the wallpaper or the phone, does nothing when touched and is silent to a screen reader:
 * the rows under it say each choice. Settings search passes over it, as it holds no setting.
 */
private class WidgetExample(private val ui:Ui,private val settings:AppSettings,parent:LinearLayout) {
    private val context=ui.activity
    private val widget=LinearLayout(context).apply { orientation=LinearLayout.VERTICAL;setPadding(0,ui.dp(4),0,ui.dp(8)) }
    private val chevron=ImageView(context).apply { setImageResource(R.drawable.ic_chevron) }
    private val pictures=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL;setPaddingRelative(ui.dp(12),ui.dp(6),ui.dp(4),ui.dp(6)) }
    private val list=LinearLayout(context).apply { orientation=LinearLayout.VERTICAL }
    /** A text pinned with a title, and a newer one that is not: enough for every order the widget can show. */
    private class Item(val title:Int?,val text:Int,val pinned:Boolean)
    private val pinned=Item(R.string.widget_example_pinned_title,R.string.widget_example_pinned_text,true)
    private val recent=Item(null,R.string.widget_example_recent,false)

    init {
        val example=ui.column().apply {
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS;isClickable=false;isFocusable=false
            descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        example.addView(ui.text(context.getString(R.string.widget_example),14f,true),LinearLayout.LayoutParams(-1,-2).apply {
            marginStart=ui.dp(Ui.GROUP_INSET-Ui.GROUP_OUTSET);bottomMargin=ui.dp(8)
        })
        val backdrop=FrameLayout(context).apply {
            background=Backdrop(ui.color(R.color.outline),ui.color(R.color.muted),ui.dp(10),ui.dp(Ui.GROUP_CORNER).toFloat())
            setPadding(ui.dp(16),ui.dp(16),ui.dp(16),ui.dp(16))
        }
        val head=LinearLayout(context).apply { gravity=Gravity.CENTER_VERTICAL;minimumHeight=ui.dp(48);setPaddingRelative(ui.dp(16),0,ui.dp(12),0) }
        head.addView(android.widget.TextView(context).apply {
            text=context.getString(R.string.widget_name);textSize=16f;setTypeface(typeface,Typeface.BOLD);setTextColor(ui.ink);maxLines=1
        },LinearLayout.LayoutParams(0,-2,1f))
        head.addView(chevron,LinearLayout.LayoutParams(ui.dp(24),ui.dp(24)))
        widget.addView(head);widget.addView(pictures);widget.addView(list)
        backdrop.addView(widget,FrameLayout.LayoutParams(-1,-2))
        example.addView(backdrop,LinearLayout.LayoutParams(-1,-2).apply { marginStart=-ui.dp(Ui.GROUP_OUTSET);marginEnd=-ui.dp(Ui.GROUP_OUTSET) })
        parent.addView(ui.space(4));parent.addView(example)
        update()
    }

    fun update() {
        val shows=settings.widgetShows;val behind=settings.widgetBackground
        val clear=behind=="clear"
        // The widget's surface: solid, or letting 15% or 30% of what is behind it show through.
        widget.background=ui.shape(ui.color(R.color.surface),24).apply { alpha=when(behind) { "soft"->217;"clear"->179;else->255 } }
        // Over the wallpaper the quieter grey of the marks is drawn in the text colour.
        val mark=if(clear)ui.ink else ui.muted
        chevron.imageTintList=ColorStateList.valueOf(mark)
        // Images cannot be pinned, so a widget of pinned texts has none. Three large ones fit the narrowest widget, four of the others.
        val choice=settings.widgetImages
        // With the app lock on, the widget shows no saved text and no pictures, only the line that it is locked.
        val locked=AppLock.enabled(context,settings)
        pictures.removeAllViews()
        pictures.visibility=if(locked || choice=="off" || shows=="pinned")View.GONE else View.VISIBLE
        val side=when(choice) { "small"->36;"large"->64;else->48 };val edge=maxOf(4,(48-side+1)/2)
        val tones=listOf(R.color.accent to R.color.selected,R.color.outline to R.color.secondary_surface,R.color.muted to R.color.divider,R.color.selected to R.color.accent)
        tones.take(if(choice=="large")3 else 4).forEachIndexed { index,(from,to) ->
            pictures.addView(View(context).apply {
                background=GradientDrawable(if(index%2==0)GradientDrawable.Orientation.TL_BR else GradientDrawable.Orientation.BOTTOM_TOP,
                    intArrayOf(ui.color(from),ui.color(to))).apply { cornerRadius=ui.dp(side)/5f }
            },LinearLayout.LayoutParams(ui.dp(side),ui.dp(side)).apply { setMargins(ui.dp(edge),ui.dp(edge),ui.dp(edge),ui.dp(edge)) })
        }
        // Pinned texts first, then the rest; or only one of the two. "Recent" keeps the history's order, the newer text first.
        val items=when(shows) { "pinned"->listOf(pinned);"recent"->listOf(recent,pinned);else->listOf(pinned,recent) }
        val size=when(settings.widgetText) { "small"->12f;"large"->16f;else->14f }
        list.removeAllViews()
        if(locked) {
            // As the widget's empty line: the quieter grey on the solid surface, the text colour once the wallpaper shows through.
            list.addView(android.widget.TextView(context).apply {
                text=context.getString(R.string.widget_locked);textSize=14f;gravity=Gravity.CENTER;setPadding(ui.dp(12),ui.dp(12),ui.dp(12),ui.dp(12))
                setTextColor(if(behind=="solid")ui.muted else ui.ink);minimumHeight=ui.dp(113)
            },LinearLayout.LayoutParams(-1,-2))
            return
        }
        items.forEachIndexed { index,item ->
            if(index>0)list.addView(View(context).apply { setBackgroundColor(ui.color(R.color.divider)) },LinearLayout.LayoutParams(-1,ui.dp(1)))
            list.addView(row(item,size,settings.widgetLines,mark))
        }
    }

    /** One row as widget_row lays it out: a title takes the first line of an item; with one line per item it stands alone. */
    private fun row(item:Item,size:Float,lines:Int,mark:Int)=LinearLayout(context).apply {
        gravity=Gravity.CENTER_VERTICAL;minimumHeight=ui.dp(56);setPaddingRelative(ui.dp(16),ui.dp(12),ui.dp(12),ui.dp(12))
        val words=ui.column()
        val left=if(item.title!=null)lines-1 else lines
        item.title?.let { words.addView(android.widget.TextView(context).apply {
            text=context.getString(it);textSize=size;setTypeface(typeface,Typeface.BOLD);setTextColor(ui.ink);maxLines=1;ellipsize=TextUtils.TruncateAt.END
        }) }
        if(left>0)words.addView(android.widget.TextView(context).apply {
            text=context.getString(item.text);textSize=size;setTextColor(ui.ink);maxLines=left;ellipsize=TextUtils.TruncateAt.END
        })
        addView(words,LinearLayout.LayoutParams(0,-2,1f))
        if(item.pinned)addView(ImageView(context).apply { setImageResource(R.drawable.ic_widget_pin);imageTintList=ColorStateList.valueOf(mark) },
            LinearLayout.LayoutParams(ui.dp(16),ui.dp(16)).apply { marginStart=ui.dp(8) })
    }

    /** Broad diagonal stripes in two quiet tones of the palette: enough pattern behind the widget to see how much shows through. */
    private class Backdrop(private val base:Int,stripe:Int,private val width:Int,private val corner:Float):Drawable() {
        // Half strength, so the stripes stay quiet in both themes.
        private val paint=Paint(Paint.ANTI_ALIAS_FLAG).apply { color=stripe;alpha=115;strokeWidth=width.toFloat() }
        private val clip=Path()
        override fun onBoundsChange(bounds:Rect) { clip.reset();clip.addRoundRect(RectF(bounds),corner,corner,Path.Direction.CW) }
        override fun draw(canvas:Canvas) {
            canvas.save();canvas.clipPath(clip);canvas.drawColor(base)
            val b=bounds;var x=b.left-b.height().toFloat()
            while(x<b.right) { canvas.drawLine(x,b.bottom.toFloat(),x+b.height(),b.top.toFloat(),paint);x+=width*3 }
            canvas.restore()
        }
        override fun setAlpha(alpha:Int) { paint.alpha=alpha*115/255 }
        override fun setColorFilter(filter:ColorFilter?) { paint.colorFilter=filter }
        @Deprecated("Deprecated in Java") override fun getOpacity()=PixelFormat.TRANSLUCENT
    }
}

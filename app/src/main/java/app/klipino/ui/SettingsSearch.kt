package app.klipino.ui

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.LayerDrawable
import android.os.Build
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import app.klipino.R
import app.klipino.core.SettingsEntry
import app.klipino.core.SettingsMatch
import java.util.Locale

/**
 * The search field at the top of Settings. What it finds is read from the rows the pages draw: Settings itself, and the
 * pages it opens, which are built off screen when the first letter is typed. A setting added to any of them is found
 * without more work. Results replace the rows while something is typed; an empty field brings the rows back.
 * Nothing is changed from the results, and nothing typed is kept beyond the field and the page's own saved state.
 *
 * [nested]: the pages Settings opens, by the name [open] knows them by. [open] shows the page of a result found on one of
 * them, then [reveal] its row. [state] is what Settings was left with: the query, where its rows were scrolled while the
 * results stood in their place, and the query Back returns to. [changed] keeps it for when Settings is drawn again.
 */
class SettingsSearch(private val ui:Ui,private val root:View,state:State,private val nested:List<Pair<String,()->View>>,
    private val changed:(State)->Unit,private val open:(SettingsEntry)->Unit) {
    data class State(val query:String="",val rowsScroll:Int=0,val returnTo:String?=null)
    companion object {
        const val PAGE="settings"
        /** The tag of the result that leads to [page]'s row [ordinal], so focus can come back to it. */
        fun tag(page:String,ordinal:Int)="search:$page:$ordinal"

        /** The rows of a page in the order they stand, with the section each stands in. Rows that are not shown now are left out. */
        private fun rows(ui:Ui,pageRoot:View,page:String,maker:String,
            content:ViewGroup?=(pageRoot.getTag(R.id.notice_anchor) as? ScrollView)?.getChildAt(0) as? ViewGroup):List<Pair<SettingsEntry,View>> {
            if(content==null)return emptyList()
            // The pages Settings opens are named after one thing: that name is the section of all their rows.
            var category=if(page==PAGE)ui.activity.getString(R.string.settings) else pageRoot.accessibilityPaneTitle?.toString().orEmpty()
            val section=TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,Ui.SECTION-1,ui.activity.resources.displayMetrics)
            val found=ArrayList<Pair<SettingsEntry,View>>()
            fun add(title:String,description:String,view:View) {
                if(title.isBlank())return
                val key=title.lowercase(Locale.ROOT).trim()
                val words=listOfNotNull(SettingsMatch.keywords[key],maker.takeIf { key in SettingsMatch.makerSettings }).joinToString(" ")
                found+=SettingsEntry(title,category,page,found.size,description,words) to view
            }
            fun texts(view:View,into:MutableList<String>) {
                if(view.visibility==View.GONE)return
                if(view is TextView)view.text?.toString()?.takeIf { it.isNotBlank() }?.let(into::add)
                if(view is ViewGroup)for(i in 0 until view.childCount)texts(view.getChildAt(i),into)
            }
            fun visit(group:ViewGroup) {
                for(i in 0 until group.childCount) {
                    val child=group.getChildAt(i)
                    if(child.visibility==View.GONE)continue
                    when {
                        // A switch: its name, and the line under it that its description repeats.
                        child is CompoundButton->{
                            val title=child.text?.toString().orEmpty()
                            add(title,child.contentDescription?.toString().orEmpty().removePrefix(title).removePrefix(". "),child)
                        }
                        // The headings of Settings' sections; the smaller ones inside a section are not sections.
                        child is TextView->if(page==PAGE && child.isAccessibilityHeading && child.textSize>=section)category=child.text.toString()
                        // A row that opens something: its name, then what stands under it. Rows say what they are to screen readers.
                        child is ViewGroup && child.isClickable && child.contentDescription!=null->{
                            val words=ArrayList<String>();texts(child,words)
                            if(words.isNotEmpty())add(words.first(),words.drop(1).joinToString(" "),child)
                        }
                        child is ViewGroup->visit(child)
                    }
                }
            }
            visit(content)
            return found
        }

        /** Brings the row of [entry] on a page that was just shown into view and marks it for a moment. */
        fun reveal(ui:Ui,pageRoot:View,entry:SettingsEntry) {
            afterLayout(pageRoot) { find(ui,pageRoot,entry)?.let { bringIntoView(ui,pageRoot,it) } }
        }
        /** The row at the entry's place; if the page changed since it was read, the first row of that name. */
        private fun find(ui:Ui,pageRoot:View,entry:SettingsEntry):View? {
            val rows=rows(ui,pageRoot,entry.page,"")
            return (rows.getOrNull(entry.ordinal)?.takeIf { it.first.title==entry.title } ?: rows.firstOrNull { it.first.title==entry.title })?.second
        }
        private fun afterLayout(view:View,action:()->Unit) {
            view.viewTreeObserver.addOnPreDrawListener(object:ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw():Boolean { view.viewTreeObserver.removeOnPreDrawListener(this);action();return true }
            })
        }
        // Accessibility focus moves only for a screen reader that explores by touch, after the person picked this row, as ChipReorder does.
        @android.annotation.SuppressLint("AccessibilityFocus")
        private fun bringIntoView(ui:Ui,pageRoot:View,row:View) {
            val scroll=pageRoot.getTag(R.id.notice_anchor) as? ScrollView ?: return
            var top=0;var view:View=row
            while(view.parent!==scroll) { top+=view.top;view=view.parent as? View ?: return }
            // A third of the way down, so the section above it is in view as well.
            val target=(top-scroll.height/3).coerceAtLeast(0)
            val motion=ScreenPrivacy.motionEnabled(AppSettings(ui.activity))
            if(motion)scroll.smoothScrollTo(0,target) else scroll.scrollTo(0,target)
            mark(ui,row,motion)
            // A keyboard lands on the row as well, and a screen reader that explores by touch moves to it.
            row.requestFocus()
            if(ui.activity.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled==true)
                row.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS,null)
        }
        /**
         * The row's own press colour behind it for a moment, then gone. In a group the group draws it, under the row's own press
         * highlight and inside its corners; a row elsewhere gets it as its background, reaching 12 dp past its words as its
         * press highlight does.
         */
        private fun mark(ui:Ui,row:View,motion:Boolean) {
            val group=row.parent as? Ui.Group
            if(group!=null) {
                group.mark(row,255)
                if(!motion) { row.postDelayed({ if(group.marks(row))group.mark(null,0) },1600);return }
                ValueAnimator.ofInt(255,0).apply {
                    startDelay=1000;duration=600
                    addUpdateListener { if(group.marks(row))group.mark(if(it.animatedFraction>=1f)null else row,it.animatedValue as Int) }
                }.start()
                return
            }
            val before=row.background
            val padding=intArrayOf(row.paddingLeft,row.paddingTop,row.paddingRight,row.paddingBottom)
            fun set(drawable:Drawable?) { row.background=drawable;row.setPadding(padding[0],padding[1],padding[2],padding[3]) }
            val shade=LayerDrawable(arrayOf(ui.shape(ui.color(R.color.selected),12))).apply { setLayerInset(0,-ui.dp(12),0,-ui.dp(12),0) }
            set(shade)
            if(!motion) { row.postDelayed({ if(row.background===shade)set(before) },1600);return }
            ValueAnimator.ofInt(255,0).apply {
                startDelay=1000;duration=600
                addUpdateListener { shade.alpha=it.animatedValue as Int;if(it.animatedFraction>=1f && row.background===shade)set(before) }
            }.start()
        }
    }

    private val scroll=root.getTag(R.id.notice_anchor) as ScrollView
    private val content=scroll.getChildAt(0) as ViewGroup
    private val results=ui.column().apply { setPadding(ui.dp(20),ui.dp(8),ui.dp(20),ui.dp(20));clipToPadding=false;clipChildren=false }
    /** One line, always the first in the results, so a screen reader hears it once rather than at every letter. */
    private val none=ui.text(ui.activity.getString(R.string.settings_search_none),15f,true).apply {
        setPadding(0,ui.dp(12),0,0);accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE;visibility=View.GONE
        results.addView(this)
    }
    /** The results on one surface, as the rows they stand for. */
    private val found=ui.group(results).apply { visibility=View.GONE }
    private val field=EditText(ui.activity)
    private val clear=ui.icon(R.drawable.ic_close,ui.activity.getString(R.string.clear_search)) { field.setText("");field.requestFocus() }
    private var entries:List<SettingsEntry>?=null
    private var nestedEntries:List<SettingsEntry>?=null
    private var contentScroll=state.rowsScroll
    /** What was typed before a row of Settings itself was opened from the results: Back shows them again. */
    private var returnTo=state.returnTo
    /** While Settings is drawn again: the rows' place is the one it was left with, not where this new page stands. */
    private var restoring=true
    private val maker=SettingsMatch.makerWords(Build.MANUFACTURER.orEmpty(),Build.BRAND.orEmpty())

    init {
        // The look of the search field on the main page.
        val box=LinearLayout(ui.activity).apply { gravity=Gravity.CENTER_VERTICAL;background=ui.field(16);minimumHeight=ui.dp(52) }
        box.addView(ImageView(ui.activity).apply {
            setImageResource(R.drawable.ic_search);imageTintList=ColorStateList.valueOf(ui.muted)
            importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        },LinearLayout.LayoutParams(ui.dp(22),ui.dp(22)).apply { marginStart=ui.dp(16);marginEnd=ui.dp(10) })
        field.apply {
            hint=ui.activity.getString(R.string.settings_search_hint);isSingleLine=true;textSize=16f
            isSaveEnabled=false;setTextColor(ui.ink);setHintTextColor(ui.muted);background=null
            setPaddingRelative(0,ui.dp(8),ui.dp(12),ui.dp(8));inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions=EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            filters=arrayOf(InputFilter.LengthFilter(100));minimumHeight=ui.dp(52)
            setOnEditorActionListener { _,action,_ -> if(action==EditorInfo.IME_ACTION_SEARCH) { hideKeyboard();true } else false }
        }
        box.addView(field,LinearLayout.LayoutParams(0,-2,1f));box.addView(clear);clear.visibility=View.GONE
        // Under the page's title, above the line that rows scroll under.
        // Its edges line up with the groups of settings under it.
        (root as ViewGroup).addView(box,1,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=ui.dp(4);marginStart=-ui.dp(Ui.GROUP_OUTSET);marginEnd=-ui.dp(Ui.GROUP_OUTSET) })
        // As on the main page, the page holds focus when the field lets go of it, so the field does not take it back.
        root.isFocusableInTouchMode=true;root.defaultFocusHighlightEnabled=false
        field.setText(state.query)
        show(state.query);restoring=false
        field.addTextChangedListener(object:TextWatcher {
            override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
            override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {}
            override fun afterTextChanged(s:Editable?) { returnTo=null;show(s?.toString().orEmpty()) }
        })
    }

    /** Back on Settings after a row was opened from the results: the results come back. False when there is nothing to go back to. */
    fun back():Boolean {
        val query=returnTo ?: return false
        field.setText(query);field.setSelection(field.length());return true
    }

    private fun hideKeyboard() {
        ui.activity.getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(field.windowToken,0);field.clearFocus()
    }

    private fun report() = changed(State(field.text.toString(),contentScroll,returnTo))

    private fun show(query:String) {
        clear.visibility=if(query.isEmpty())View.GONE else View.VISIBLE
        val searching=scroll.getChildAt(0)===results
        if(query.isBlank()) {
            if(searching) { scroll.removeAllViews();scroll.addView(content);entries=null;afterLayout(scroll) { scroll.scrollTo(0,contentScroll) } }
            report();return
        }
        if(!searching) { if(!restoring)contentScroll=scroll.scrollY;scroll.removeAllViews();scroll.addView(results);scroll.scrollTo(0,0) }
        found.removeAllViews()
        val matches=SettingsMatch.find(index(),query)
        none.visibility=if(matches.isEmpty())View.VISIBLE else View.GONE;found.visibility=if(matches.isEmpty())View.GONE else View.VISIBLE
        matches.forEach { entry -> ui.preferenceRow(found,entry.title,entry.category) { pick(entry) }.view.tag=tag(entry.page,entry.ordinal) }
        report()
    }

    /** Read once a search starts: Settings' rows as they stand now, and the rows of the pages it opens, built off screen once. */
    private fun index():List<SettingsEntry> {
        entries?.let { return it }
        // The rows of Settings are read where they stand while the results take their place.
        val main=rows(ui,root,PAGE,maker,content).map { it.first }
        val others=nestedEntries ?: nested.flatMap { (name,build) -> rows(ui,build(),name,maker).map { it.first } }.also { nestedEntries=it }
        return (main+others).also { entries=it }
    }

    private fun pick(entry:SettingsEntry) {
        hideKeyboard()
        if(entry.page!=PAGE) { open(entry);return }
        // A row of Settings itself: the rows come back with it in view, and Back returns to the results.
        val query=field.text.toString()
        field.setText("");returnTo=query;report()
        find(ui,root,entry)?.let { row -> afterLayout(scroll) { bringIntoView(ui,root,row) } }
    }
}

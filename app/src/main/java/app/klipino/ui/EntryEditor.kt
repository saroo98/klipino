package app.klipino.ui

import android.app.Dialog
import android.content.res.ColorStateList
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.*
import app.klipino.R
import app.klipino.core.MAX_FOLDER_LENGTH
import app.klipino.core.MAX_TEXT_BYTES
import app.klipino.core.MAX_TITLE_LENGTH
import app.klipino.core.cleanLabel
import app.klipino.core.utf8Length

/**
 * Edits a saved text, or writes a new one. Saving a copy keeps the original untouched.
 * [folders] are the folders there are, in the person's order, and [sheet] shows a sheet: with both the text can be given a folder.
 * [at] is where the cursor goes, as a start and an end: where the person was on the page of the text. Without it a new
 * text opens with the keyboard and a saved one opens as it is.
 */
class EntryEditor(private val ui:Ui,pages:DetailPages,private val original:Draft,back:()->Unit,private val alreadyChanged:Boolean=false,
    private val folders:()->List<String> ={ emptyList() },private val sheet:((Int,(LinearLayout,Dialog)->Unit)->Unit)?=null,
    private val colors:ChipColorSheet?=null,at:IntArray?=null,save:(Draft,Boolean)->Unit) {
    /** [id] is null for a new entry. */
    data class Draft(val id:Long?,val text:String,val title:String?,val folder:String?,val pinned:Boolean)
    private fun s(id:Int)=ui.activity.getString(id)
    private lateinit var title:EditText
    private lateinit var body:EditText
    private var pin:Switch?=null
    private var folder=original.folder
    private var folderRow:View?=null
    private var folderName:TextView?=null
    val view:View=pages.page(s(if(original.id==null)R.string.new_note else R.string.edit),back) { content,footer ->
        // A phone on its side: under the keyboard there is no room for a row of buttons, so Save sits in the title bar.
        val config=ui.activity.resources.configuration
        val compact=Ui.short(ui.activity)
        // Sideways the keyboard leaves about 100 dp under the status bar. There the title field takes the place of the page
        // name in the bar, and the bar and the fields lose their spare height: title, text and Save are in view together.
        val inBar=compact && config.screenWidthDp>=480
        val bar=footer.getChildAt(0) as LinearLayout
        fun field(hint:Int)=EditText(ui.activity).apply {
            this.hint=s(hint);setTextColor(ui.ink);setHintTextColor(ui.muted);textSize=17f;isSaveEnabled=false
            background=ui.field();(if(inBar)8 else 14).let { setPadding(ui.dp(16),ui.dp(it),ui.dp(16),ui.dp(it)) }
            // The keyboard's own full-screen typing page would show saved text in a window that screenshots are not kept out of.
            imeOptions=EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING or EditorInfo.IME_FLAG_NO_FULLSCREEN
        }
        title=field(R.string.title_optional).apply {
            isSingleLine=true;filters=arrayOf(InputFilter.LengthFilter(MAX_TITLE_LENGTH));setText(original.title.orEmpty())
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        if(inBar) {
            bar.minimumHeight=ui.dp(48);bar.getChildAt(1).visibility=View.GONE
            bar.addView(title,LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=ui.dp(4);marginEnd=ui.dp(4) })
            content.setPadding(content.paddingLeft,ui.dp(4),content.paddingRight,content.paddingBottom)
        } else { content.addView(title,LinearLayout.LayoutParams(-1,-2));content.addView(ui.space(12)) }
        body=field(R.string.note_hint).apply {
            inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            gravity=Gravity.TOP or Gravity.START;minLines=if(inBar)2 else if(compact)3 else 6;setText(original.text)
        }
        // The text field takes the room that is left, on a new note as on an edit.
        content.addView(body,LinearLayout.LayoutParams(-1,0,1f))
        // On the first resize ScrollView tries to reveal the whole previously tall, focused field.
        // Keep the title above the empty first line when both fit. Later scrolling belongs to the user.
        if(!inBar && original.id==null && original.text.isEmpty() && at==null) {
            val scroll=content.parent as ScrollView
            scroll.setOnApplyWindowInsetsListener { _,insets ->
                if(insets.isVisible(WindowInsets.Type.ime())) {
                    scroll.setOnApplyWindowInsetsListener(null)
                    val smooth=scroll.isSmoothScrollingEnabled
                    scroll.isSmoothScrollingEnabled=false
                    scroll.post {
                        scroll.isSmoothScrollingEnabled=smooth
                        if(body.isFocused && body.length()==0 && body.top+body.paddingTop+body.lineHeight<=scroll.height)scroll.scrollTo(0,0)
                    }
                }
                insets
            }
        }
        val bodyNote=ui.fieldNote(body);content.addView(bodyNote)
        if(sheet!=null || original.id==null)content.addView(ui.space(8))
        if(sheet!=null) {
            // As high as "Keep pinned" and in the same type: its name on one side, what is chosen on the other.
            val row=LinearLayout(ui.activity).apply {
                gravity=Gravity.CENTER_VERTICAL;minimumHeight=ui.dp(52);setPadding(0,ui.dp(8),0,ui.dp(8));background=ui.rowRipple()
                isClickable=true;isFocusable=true
                accessibilityDelegate=object:View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host:View,info:android.view.accessibility.AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host,info);info.className="android.widget.Button"
                    }
                }
                setOnClickListener { chooseFolder() }
            }
            row.addView(ui.text(s(R.string.note_folder)).apply { importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO })
            // A long folder name is cut at its end; "Folder" always stays whole.
            folderName=ui.text("",16f,true).apply {
                maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;gravity=Gravity.END;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }.also { row.addView(it,LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=ui.dp(16) }) }
            row.addView(ImageView(ui.activity).apply {
                setImageResource(R.drawable.ic_chevron);imageTintList=ColorStateList.valueOf(ui.muted)
                importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },LinearLayout.LayoutParams(ui.dp(22),ui.dp(22)).apply { marginStart=ui.dp(8) })
            content.addView(row,LinearLayout.LayoutParams(-1,-2));folderRow=row;showFolder()
            // Folder and "Keep pinned" are both about where the text is kept: one line between them makes them one group.
            content.addView(ui.divider())
        }
        // A new text and a saved one are asked the same things: title, text, folder, and whether it stays pinned.
        pin=Switch(ui.activity).apply {
            text=s(R.string.keep_pinned);textSize=16f;minimumHeight=ui.dp(52);isChecked=original.pinned
            setPadding(0,ui.dp(8),0,ui.dp(8))
        }.also { ui.styleSwitch(it);content.addView(it,LinearLayout.LayoutParams(-1,-2)) }
        fun submit(copy:Boolean) {
            val text=body.text.toString()
            if(text.isBlank()) { ui.fault(bodyNote,body,s(R.string.note_empty));return }
            if(utf8Length(text)>MAX_TEXT_BYTES) { ui.fault(bodyNote,body,s(R.string.note_too_long));return }
            save(current(),copy)
        }
        val copy=if(original.id!=null)ui.button(s(R.string.save_copy),tonal=!compact) { submit(true) } else null
        val save=ui.button(s(R.string.save),primary=true) { submit(false) }
        if(compact) { copy?.let { bar.addView(it) };bar.addView(save,LinearLayout.LayoutParams(-2,-2).apply { marginStart=ui.dp(4) }) }
        else {
            // With the 8 dp under every page the buttons stand 20 dp from the bottom edge, as far as from the sides.
            val actions=LinearLayout(ui.activity).apply { gravity=Gravity.CENTER_VERTICAL;setPadding(0,ui.dp(8),0,ui.dp(12)) }
            copy?.let { actions.addView(it,LinearLayout.LayoutParams(-2,-2).apply { marginEnd=ui.dp(8) }) }
            actions.addView(save,LinearLayout.LayoutParams(0,-2,1f))
            footer.addView(actions,LinearLayout.LayoutParams(-1,-2))
        }
        (at ?: intArrayOf(0,0).takeIf { original.text.isEmpty() })?.let { (start,end) -> body.post {
            val length=body.length()
            body.requestFocus();body.setSelection(start.coerceIn(0,length),end.coerceIn(0,length))
            ui.activity.getSystemService(android.view.inputmethod.InputMethodManager::class.java)?.showSoftInput(body,0)
        } }
    }
    private fun showFolder() {
        val name=folder ?: s(R.string.no_folder)
        folderName?.text=name;folderRow?.contentDescription="${s(R.string.note_folder)}. $name"
    }
    /** The folders there are, "No folder", and a field to name a new one. A new folder comes to be when the text is saved in it. */
    private fun chooseFolder() {
        val show=sheet ?: return
        // A folder that was named here a moment ago is offered like the others.
        val known=(folders()+listOfNotNull(folder)).distinct()
        show(R.string.note_folder) { box,dialog ->
            fun choose(name:String?) { folder=name;showFolder();dialog.dismiss() }
            // The folder the text is in carries a check mark.
            fun row(label:String,icon:Int,name:String?) {
                val row=ui.actionRow(box,label,icon) { choose(name) } as LinearLayout
                if(name!=null)folderSpoken(ui.activity,name)?.let { row.contentDescription=it }
                // A folder's icon has the folder's colour.
                if(name!=null)ChipColorStore.markRow(row,name)
                if(name!=folder)return
                row.isSelected=true
                row.addView(ImageView(ui.activity).apply {
                    setImageResource(R.drawable.ic_check);imageTintList=ColorStateList.valueOf(ui.accent)
                    importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },LinearLayout.LayoutParams(ui.dp(22),ui.dp(22)).apply { marginStart=ui.dp(12) })
            }
            known.forEach { row(it,R.drawable.ic_folder,it) }
            if(known.isNotEmpty())row(s(R.string.no_folder),R.drawable.ic_close,null)
            box.addView(ui.space(16))
            val name=EditText(ui.activity).apply {
                hint=s(R.string.new_folder);isSingleLine=true;textSize=17f;setTextColor(ui.ink);setHintTextColor(ui.muted)
                filters=arrayOf(InputFilter.LengthFilter(MAX_FOLDER_LENGTH));inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
                background=ui.field();setPadding(ui.dp(16),ui.dp(14),ui.dp(16),ui.dp(14))
            }
            box.addView(name,LinearLayout.LayoutParams(-1,-2))
            val nameNote=ui.fieldNote(name);box.addView(nameNote)
            val color=colors?.row(box) { cleanLabel(name.text.toString(),MAX_FOLDER_LENGTH) }
            val create:()->Unit={
                val typed=cleanLabel(name.text.toString(),MAX_FOLDER_LENGTH)
                if(typed==null)ui.fault(nameNote,name,s(R.string.note_folder_name_missing))
                // The list of folders does not tell capitals apart, so a name that differs only in them means the folder that is there.
                else { if(color!=null)ChipColorStore.named(ui.activity,typed,known,color());choose(known.firstOrNull { it.equals(typed,ignoreCase=true) } ?: typed) }
            }
            // The keyboard's Done key does what the button does.
            name.imeOptions=EditorInfo.IME_ACTION_DONE
            name.setOnEditorActionListener { _,action,_ -> if(action==EditorInfo.IME_ACTION_DONE) { create();true } else false }
            // The button is the main one only once there is a name to use.
            val use=ui.button(s(R.string.note_folder_use),tonal=true) { create() }
            name.addTextChangedListener(object:android.text.TextWatcher {
                override fun beforeTextChanged(s:CharSequence?,start:Int,count:Int,after:Int) {}
                override fun onTextChanged(s:CharSequence?,start:Int,before:Int,count:Int) {}
                override fun afterTextChanged(s:android.text.Editable?) { s.isNullOrBlank().let { empty -> ui.level(use,primary=!empty,tonal=empty) } }
            })
            box.addView(ui.space(if(color!=null)4 else 12));box.addView(use)
        }
    }
    /** The entry as the editor holds it now, ready to save. */
    fun current()=original.copy(text=body.text.toString(),title=title.text.toString().trim().ifEmpty { null },folder=folder,pinned=pin?.isChecked?:original.pinned)
    /** Where the cursor is in the text, while the person is typing there, so a turned screen puts it back. */
    fun cursor()=if(body.hasFocus())intArrayOf(body.selectionStart,body.selectionEnd) else null
    fun changed()=alreadyChanged || current().let { it.text!=original.text || it.title!=original.title || it.folder!=original.folder || it.pinned!=original.pinned }
    /** After the screen was rebuilt the folder the entry is stored in is no longer known here, so a changed draft counts as moved. */
    fun folderChanged()=alreadyChanged || folder!=original.folder
    /** The same for the pin. */
    fun pinChanged()=alreadyChanged || current().pinned!=original.pinned
}

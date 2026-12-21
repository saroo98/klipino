package app.klipino.ui

import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.UpdateAppearance
import app.klipino.R

/**
 * How a match of the search word is shown inside a text: a line under it. A text selection is a filled block, and so is
 * a chosen row, so a match can be told from both and still shows on them.
 */
class SearchMark(private val color:Int,private val thickness:Float):CharacterStyle(),UpdateAppearance {
    override fun updateDrawState(paint:TextPaint) { paint.underlineColor=color;paint.underlineThickness=thickness }
    companion object {
        /** [text] with every place where [query] stands in it marked. Without a match it is returned as it is, a plain string. */
        fun of(ui:Ui,text:String,query:String)=of(ui.activity,text,query)
        /** The same for a place that has no [Ui], such as Quick copy and the picker, so the app has one mark everywhere. */
        fun of(context:Context,text:String,query:String):CharSequence {
            var at=if(query.isEmpty())-1 else text.indexOf(query,ignoreCase=true)
            if(at<0)return text
            val marked=SpannableString(text);val color=context.getColor(R.color.search_mark);val thickness=(2*context.resources.displayMetrics.density).toInt().toFloat()
            while(at>=0) {
                marked.setSpan(SearchMark(color,thickness),at,at+query.length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                at=text.indexOf(query,at+query.length,ignoreCase=true)
            }
            return marked
        }
    }
}

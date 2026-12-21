package app.klipino.core

/** Bounded IPC snippet centred on a match, without cutting a UTF-16 pair. */
object SearchPreview {
    fun snippet(text:String,query:String,maxLength:Int=180):String {
        require(maxLength>=8)
        if(text.length<=maxLength)return text
        val match=if(query.isEmpty())0 else text.indexOf(query,ignoreCase=true).coerceAtLeast(0)
        var start=(match-(maxLength-4-minOf(query.length,maxLength-4))/2).coerceAtLeast(0)
        if(start>0 && text[start].isLowSurrogate())start--
        val prefix=if(start>0)"… " else ""
        var end=minOf(text.length,start+maxLength-prefix.length-2)
        if(end>start && text[end-1].isHighSurrogate())end--
        return prefix+text.substring(start,end)+if(end<text.length)" …" else ""
    }
    /**
     * The part of a list [preview] to draw while searching for [query]. A row shows only its first two or three lines, so a first
     * match further down, after line breaks or far into a long line, would be cut off unmarked. The drawn part then starts on the
     * match's own line, at most a few words before it, after "… ". Only what is drawn changes: the preview itself, which a short
     * text is copied from, stays whole.
     */
    fun shown(preview:String,query:String):String {
        val match=if(query.isEmpty())-1 else preview.indexOf(query,ignoreCase=true)
        if(match<=0)return preview
        val line=preview.lastIndexOf('\n',match-1)+1
        // About how many rows come before the match on a narrow phone; within the first two it is drawn already.
        var rows=(match-line)/ROW;var from=0
        while(from<line) { val end=preview.indexOf('\n',from);rows+=maxOf(1,(end-from+ROW-1)/ROW);from=end+1 }
        if(rows<=1)return preview
        var start=maxOf(line,match-LEAD)
        if(start>line && !preview[start-1].isWhitespace()) {
            val gap=(start until match).firstOrNull { preview[it].isWhitespace() }
            if(gap!=null)start=gap+1 else if(preview[start].isLowSurrogate())start--
        }
        return "… "+preview.substring(start)
    }
    /** Characters in one row of a list entry on a narrow phone, and how many of them may stand before a match. */
    private const val ROW=28
    private const val LEAD=20
}

/** View flags of a page read ([app.klipino.ipc.IClipboardDaemon.view]). Only entries that are pinned. */
const val VIEW_PINNED = 1
/** A search that is not empty leaves sensitive entries out. */
const val VIEW_NO_SENSITIVE = 2
/** Sensitive entries travel with their text, for a list that shows it. Without this flag they come as an empty preview. */
const val VIEW_SENSITIVE_TEXT = 4
const val VIEW_FLAGS = VIEW_PINNED or VIEW_NO_SENSITIVE or VIEW_SENSITIVE_TEXT

/** A sensitive entry travels as an empty list preview unless the list shows sensitive text ([shown]); the UI then shows a fixed label. */
fun listPreview(text: String, query: String, sensitive: Boolean, shown: Boolean = false): String =
    if (sensitive && !shown) "" else SearchPreview.snippet(text, query)

/**
 * Finds text in long histories the way contains(ignoreCase = true) does, several times faster. A match can only
 * start at a character that equals the query's first one when case is ignored. There are a few such characters,
 * and looking for one of them is quick; the full comparison then runs only where one was found.
 */
class TextQuery(private val query: String) {
    private val starts: CharArray = if (query.isEmpty()) CharArray(0) else starts(query[0])
    /** A number typed without its spaces, such as a phone or parcel number: 7 to 15 digits and nothing else. */
    private val number = query.length in 7..15 && query.all { it in '0'..'9' }
    fun inside(text: String): Boolean {
        val last = text.length - query.length
        if (query.isEmpty()) return true
        for (start in starts) {
            var at = text.indexOf(start)
            while (at in 0..last) {
                if (text.regionMatches(at, query, 0, query.length, ignoreCase = true)) return true
                at = text.indexOf(start, at + 1)
            }
        }
        return number && spacedNumber(text)
    }
    /** The digits of [query] in [text] with spaces between some of them, on one line: "79460958" finds "7946 0958". */
    private fun spacedNumber(text: String): Boolean {
        var at = text.indexOf(query[0])
        while (at >= 0) {
            var i = at + 1; var j = 1
            while (j < query.length && i < text.length) {
                val c = text[i]
                if (c == query[j]) j++ else if (!isSpace(c)) break
                i++
            }
            if (j == query.length) return true
            at = text.indexOf(query[0], at + 1)
        }
        return false
    }
    private companion object {
        /** A space within a line: the plain one and the no-break ones numbers are often written with. */
        fun isSpace(c: Char) = c == ' ' || c == '\u00A0' || c == '\u202F' || c == '\u2007'
        private val known = java.util.concurrent.ConcurrentHashMap<Char, CharArray>()
        /** Every character the platform's own comparison takes for [first]; asked once for each first character. */
        fun starts(first: Char): CharArray = known.getOrPut(first) {
            val one = first.toString(); val found = StringBuilder()
            for (code in 0..0xFFFF) if (code.toChar().toString().regionMatches(0, one, 0, 1, ignoreCase = true)) found.append(code.toChar())
            found.toString().toCharArray()
        }
    }
}

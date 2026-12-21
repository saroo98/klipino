package app.klipino.ui

import app.klipino.R
import app.klipino.client.DaemonClient

/** The plain Quick copy list, the same in the tile's panel and in the window the notification and the app icon open: pinned entries first, in the order they were put in, then the newest. */
internal object QuickList {
    /** How many pinned entries lead the list; the rest are under the Pinned chip. */
    const val PINNED=6
    /** Up to [PINNED] of [pinned], then the entries of [recent] that are not pinned, [cap] in all. */
    fun merge(pinned:List<DaemonClient.Row>,recent:List<DaemonClient.Row>,cap:Int):List<DaemonClient.Row> {
        val top=pinned.take(PINNED);val ids=top.mapTo(HashSet()) { it.id }
        return (top+recent.filter { !it.pinned && it.id !in ids }).take(cap)
    }
    /**
     * Reads the pinned and the newest entries and hands back one page of at most [cap] rows, on the main thread. Pinned entries
     * may stand anywhere among the newest, all of them at the top too: when they leave the list short while there are more
     * entries, the newest are read once more, [rows] deep, so the ones that are not pinned still fill it.
     */
    fun read(client:DaemonClient,cap:Int,done:(DaemonClient.Page)->Unit) {
        var pinned:DaemonClient.Page?=null;var recent:DaemonClient.Page?=null
        fun both() {
            val top=pinned ?: return;val rest=recent ?: return
            val merged=merge(top.rows,rest.rows,cap)
            if(merged.size<cap && rest.total>rest.rows.size && top.issue.isEmpty() && rest.issue.isEmpty())
                client.requestLatest(rows(cap,top.total)) { more -> done(more.copy(rows=merge(top.rows,more.rows,cap))) }
            else done(rest.copy(rows=merged,issue=top.issue.ifEmpty { rest.issue }))
        }
        client.requestLatest(PINNED,"",DaemonClient.Filter(pinnedOnly=true)) { pinned=it;both() }
        client.requestLatest(cap) { recent=it;both() }
    }
    /**
     * The two parts of one result for Quick copy's plain list ([plain]: All chosen, nothing searched): the pinned entries that
     * lead it, shown as shortcuts, and the rest. Any other list (a search, Pinned, a folder) stays one list, pinned rows and all.
     */
    fun split(rows:List<DaemonClient.Row>,plain:Boolean):Pair<List<DaemonClient.Row>,List<DaemonClient.Row>> {
        if(!plain)return emptyList<DaemonClient.Row>() to rows
        val pins=rows.takeWhile { it.pinned };return pins to rows.drop(pins.size)
    }
    /**
     * What a pinned shortcut says, on one line: its title, else the first line of its preview that has text in it. Sensitive
     * text that Privacy hides comes without a preview and says [hidden], as its row would. Only ever shown, never copied.
     */
    fun label(row:DaemonClient.Row,hidden:String):String {
        row.title?.takeIf { it.isNotBlank() }?.let { return it.replace('\n',' ').trim() }
        if(row.sensitive && row.preview.isEmpty())return hidden
        return row.preview.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: row.preview
    }
    /**
     * The line that says what a tap does, for a list with [texts] and/or [images]. With Paste after picking on and the recorder
     * there to paste ([paste]), it says that a tap pastes too.
     */
    fun hint(texts:Boolean,images:Boolean,paste:Boolean)=when {
        !texts->if(paste)R.string.quick_only_images_paste else R.string.quick_only_images
        images->if(paste)R.string.quick_hint_images_paste else R.string.quick_hint_images
        else->if(paste)R.string.quick_hint_paste else R.string.quick_hint
    }
    /** How many of the newest to read for [cap] rows when [pinned] entries are pinned: as many more as there are pinned ones, within one page. */
    fun rows(cap:Int,pinned:Int)=minOf(200,cap+pinned.coerceAtLeast(0))
}

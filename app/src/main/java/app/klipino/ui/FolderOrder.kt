package app.klipino.ui

import android.content.Context
import app.klipino.client.HistoryKeys
import app.klipino.core.foldCase
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The order the person gave the folders by moving their chips. It belongs to this phone and is not part of the
 * history, so it has a small file of its own. Every place that lists folders asks here. The file names no folder:
 * it keeps each one by its [digest], which only the history key can make.
 */
class FolderOrder(private val context:Context) {
    private val prefs=context.getSharedPreferences("folder_order",Context.MODE_PRIVATE)
    private fun read(key:String)=try { prefs.getString(key,null) } catch(_:ClassCastException) { null }
    /** A digest is a single line, so a line break can stand between two. */
    private fun lines(value:String?)=value?.split('\n')?.filter { it.isNotEmpty() }.orEmpty()
    /** The saved order, as digests. An order an earlier version saved under the names themselves becomes digests here, once. */
    private val saved:List<String> get() { read(OLD_KEY)?.let { save(lines(it)) };return lines(read(KEY)) }
    /** [folders] as the app lists them, put in the person's order; as given while the history key cannot be read. As in [arrange] below, capitals don't tell folders apart. */
    fun arrange(folders:List<String>):List<String> {
        val byDigest=HashMap<String,String>()
        folders.forEach { byDigest.putIfAbsent(digest(context,it) ?: return folders,it) }
        return (saved.mapNotNull { byDigest[it] }+folders).distinct()
    }
    /** [folders] in the person's order, by name, for a backup; nothing when they never moved a folder. */
    fun forBackup(folders:List<String>)=if(read(KEY)==null && read(OLD_KEY)==null)emptyList() else arrange(folders)
    /** A restored order is taken over only where none was chosen on this phone, as chip colours are. */
    fun restore(order:List<String>) { if(order.isNotEmpty() && read(KEY)==null && read(OLD_KEY)==null)save(order) }
    /** Remembers [folders] as the order from now on. A name that is not among them is forgotten. */
    fun save(folders:List<String>) {
        val digests=folders.map { digest(context,it) ?: return }
        prefs.edit().putString(KEY,digests.joinToString("\n")).remove(OLD_KEY).apply()
    }

    companion object {
        private const val KEY="order"
        /** Where earlier versions kept the order, under the folders' names. */
        private const val OLD_KEY="names"
        private const val LABEL="Klipino folder names"
        /** The history key, once read: it never changes while the app is installed, so it is read once, not on every digest. */
        private var secret:ByteArray?=null
        private val cache=HashMap<String,String>()
        /**
         * What this phone's small settings files keep [name] under in place of the name: a digest with a key of its own, derived from
         * the history key [secret]. It is the same however the name is capitalised, folded as the list of folders compares names.
         */
        fun digest(secret:ByteArray,name:String):String {
            fun mac(key:ByteArray,data:ByteArray)=Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(key,"HmacSHA256"));doFinal(data) }
            return mac(mac(secret,LABEL.toByteArray()),foldCase(name).toByteArray()).copyOf(16).joinToString("") { "%02x".format(it) }
        }
        /** [name]'s digest with this phone's history key; null while there is no history key or it cannot be read. */
        @Synchronized fun digest(context:Context,name:String):String? {
            val key=secret ?: try { HistoryKeys.load(context).bytes.copyOf().also { secret=it } } catch(_:Exception) { return null }
            return cache.getOrPut(name) { digest(key,name) }
        }
        /**
         * Folders named in [saved] come first, in that order; the others follow as given. Saved names that no longer exist are left out.
         * Capitals don't tell folders apart, so a saved name finds its folder however it is written now.
         */
        fun arrange(saved:List<String>,folders:List<String>):List<String> {
            val known=java.util.TreeMap<String,String>(String.CASE_INSENSITIVE_ORDER).apply { folders.forEach { putIfAbsent(it,it) } }
            return (saved.mapNotNull { known[it] }+folders).distinct()
        }
        /** [order] with [name] taken out and put back at [index]. */
        fun moved(order:List<String>,name:String,index:Int):List<String> {
            if(name !in order)return order
            val rest=order.filter { it!=name }
            return rest.toMutableList().apply { add(index.coerceIn(0,rest.size),name) }
        }
    }
}

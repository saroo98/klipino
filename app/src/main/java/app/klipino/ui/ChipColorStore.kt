package app.klipino.ui

import android.content.Context
import android.content.res.Configuration
import app.klipino.R
import app.klipino.core.ChipColor
import app.klipino.core.ChipColorSet

/**
 * The colour the person gave each chip under the search field. Like the order of the folders it belongs to this phone and has
 * a small file of its own, and it goes into encrypted backups. All and Pinned have keys of their own; a folder is kept by its
 * name without regard to capitals, as the list of folders does not tell them apart. No colour means the chip's default look.
 * The file names no folder: a folder's colour is filed under the [FolderOrder.digest] of its key, never under the name.
 */
class ChipColorStore(private val context:Context) {
    private val prefs=context.getSharedPreferences("chip_colors",Context.MODE_PRIVATE)
    init { digestNamed() }
    /** Where the colour of [key] is filed; null for a folder while the history key cannot be read. */
    private fun slot(key:String):String?=if(!key.startsWith(FOLDER))key else FolderOrder.digest(context,key)?.let { "folder#$it" }
    private fun read(slot:String)=ChipColor.valid(try { prefs.getString(slot,null) } catch(_:ClassCastException) { null })
    fun get(key:String):String?=slot(key)?.let(::read)
    /** Gives the chip of [key] the colour [seed]; null puts its default look back. */
    fun set(key:String,seed:String?) {
        val slot=slot(key) ?: return
        val value=ChipColor.valid(seed)
        prefs.edit().apply { if(value==null)remove(slot) else putString(slot,value) }.apply()
    }
    /** Colours an earlier version filed under the folders' names move to their digests, once. */
    private fun digestNamed() {
        val named=prefs.all.keys.filter { it.startsWith(FOLDER) }
        if(named.isEmpty())return
        val edit=prefs.edit()
        named.forEach { key ->
            val slot=slot(key) ?: return
            if(read(slot)==null)read(key)?.let { edit.putString(slot,it) }
            edit.remove(key)
        }
        edit.apply()
    }
    /** What the chips of All, Pinned and [folders] look like now: when this changes, the strip is drawn again. */
    fun signature(folders:List<String>)=listOf(get(ALL),get(PINNED))+folders.map { get(folder(it)) }
    /** The colours a backup of entries in [folders] carries: those of All, Pinned and of these folders. */
    fun forBackup(folders:Collection<String>)=ChipColorSet.of(::get,folders)
    /** Takes over the colours of a restored backup where a chip has none here ([ChipColorSet.restoreInto]). */
    fun restore(colors:ChipColorSet) { prefs.edit().apply { colors.restoreInto(::get).forEach { (key,value) -> slot(key)?.let { putString(it,value) } } }.apply() }

    companion object {
        private val FOLDER=ChipColorSet.folderKey("")
        const val ALL=ChipColorSet.ALL
        const val PINNED=ChipColorSet.PINNED
        fun folder(name:String)=ChipColorSet.folderKey(name)
        fun dark(context:Context)=context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES
        /** Fill and label of a chip in [seed], or in the app's own colours when it has none. [chosen] is the chip of the list on show. */
        fun look(context:Context,seed:String?,chosen:Boolean):Pair<Int,Int> {
            val valid=ChipColor.valid(seed)
            if(valid==null)return if(chosen)context.getColor(R.color.accent) to context.getColor(R.color.on_accent)
                else context.getColor(R.color.secondary_surface) to context.getColor(R.color.ink)
            val tones=ChipColor.tones(valid,dark(context))
            return if(chosen)tones.chosenFill to tones.chosenLabel else tones.fill to tones.label
        }
        /** The strong colour of [seed], for a small mark such as a folder's icon; null without a colour. 3:1 or more on a sheet. */
        fun mark(context:Context,seed:String?):Int?=ChipColor.valid(seed)?.let { ChipColor.tones(it,dark(context)).chosenFill }
        /** Gives the folder icon at the start of a sheet's [row] the colour of [folder], if it has one. */
        fun markRow(row:android.view.View,folder:String) {
            val icon=(row as? android.view.ViewGroup)?.getChildAt(0) as? android.widget.ImageView ?: return
            mark(row.context,ChipColorStore(row.context).get(folder(folder)))?.let { icon.imageTintList=android.content.res.ColorStateList.valueOf(it) }
        }
        /**
         * Keeps the colour chosen while naming [typed] as a new folder. A folder of that name may have gone with its last entry
         * and left its colour behind: a new folder starts from what was chosen, Default included. Typed as the name of a folder
         * that is there, only a colour that was really chosen changes it.
         */
        fun named(context:Context,typed:String,known:List<String>,picked:String?) {
            val existing=known.firstOrNull { it.equals(typed,ignoreCase=true) }
            if(existing==null || picked!=null)ChipColorStore(context).set(folder(existing ?: typed),picked)
        }
        /** The name of [seed] as a person reads it: Default, a palette name, or Custom. */
        fun label(context:Context,seed:String?):String {
            val valid=ChipColor.valid(seed) ?: return context.getString(R.string.color_default)
            return when(ChipColor.name(valid)) {
                "red"->context.getString(R.string.color_red)
                "orange"->context.getString(R.string.color_orange)
                "gold"->context.getString(R.string.color_gold)
                "green"->context.getString(R.string.color_green)
                "teal"->context.getString(R.string.color_teal)
                "blue"->context.getString(R.string.color_blue)
                "purple"->context.getString(R.string.color_purple)
                "pink"->context.getString(R.string.color_pink)
                "grey"->context.getString(R.string.color_grey)
                else->context.getString(R.string.color_custom)
            }
        }
    }
}

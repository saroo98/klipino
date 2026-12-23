package app.klipino.core

import java.util.Locale

/**
 * One row of Settings as search sees it: its name, the section or page it stands in, and the words that also find it
 * (its description, its current value and the alternative words of the keyword map). [page] and [ordinal] say where the
 * row is: the page's name ("settings" for Settings itself) and its place among that page's rows.
 */
class SettingsEntry(val title:String,val category:String,val page:String,val ordinal:Int,description:String="",keywords:String="") {
    internal val titleText=title.lowercase(Locale.ROOT).trim()
    internal val titleWords=SettingsMatch.words(title)
    internal val otherWords=SettingsMatch.words("$description $keywords")
    internal val categoryWords=SettingsMatch.words(category)
}

/** Finds settings by the words typed: offline, nothing remembered, case ignored. */
object SettingsMatch {
    private val split=Regex("[^\\p{L}\\p{N}]+")
    fun words(text:String):List<String> = text.lowercase(Locale.ROOT).split(split).filter { it.isNotEmpty() }

    /**
     * Other words people use for a setting, by the setting's name as Settings shows it (case ignored). A name that is not
     * on any page finds nothing, so a planned setting can be listed before it exists.
     */
    val keywords:Map<String,String> = mapOf(
        "skip passwords and other sensitive text" to "private secret",
        "auto-delete sensitive text" to "password automatic deletion expire timer",
        "delete sensitive text after" to "password automatic deletion timer minutes",
        "hide sensitive text" to "password conceal private",
        "exclude sensitive text from search" to "password private",
        "include sensitive text" to "backup password",
        "delete after" to "automatic deletion age old cleanup",
        "history limit" to "entries maximum count cleanup",
        "storage limit" to "space size megabytes cleanup",
        "save images" to "image limit pictures photos screenshots",
        "image quality" to "pictures photos compression",
        "image size" to "pictures photos thumbnails",
        "duplicate handling" to "duplicates repeated copies",
        "don’t record from" to "exclude apps ignore",
        "remove link tracking" to "url links utm clean parameters",
        "tidy spaces" to "whitespace clean trim",
        "backup & export" to "restore import",
        "create backup" to "encrypted password",
        "back up automatically" to "backup automatic folder",
        "include images" to "backup pictures",
        "restore or import" to "backup load",
        "text file (.txt)" to "export plain",
        "spreadsheet (.csv)" to "export excel",
        "data file (.json)" to "export",
        "automatic recovery" to "restart reboot recorder resume",
        "resume after reboot" to "restart boot start on boot recovery",
        "alert if recording stops" to "notification warning stopped",
        "background reliability" to "battery optimisation optimization unrestricted power saving background usage",
        "suggest background setup once" to "battery",
        "recovery notification" to "notifications permission",
        "setup guide" to "help shizuku wireless debugging pairing restart",
        "app lock" to "fingerprint biometric unlock secure",
        "lock again" to "lock after timeout",
        "block screenshots" to "lock screen capture privacy",
        "hide history in recents" to "recent apps overview privacy",
        "appearance" to "theme dark light night mode colour color",
        "motion" to "animation reduce",
        "klipino tile in quick settings" to "clipboard shade",
        "add the klipino tile" to "clipboard",
        "position" to "top middle bottom",
        "search field" to "search find",
        "quick copy" to "picker panel paste",
        "between several items" to "separator join merge combine",
        "copy a part" to "links emails phone numbers codes",
        "qr code" to "share scan",
        "pause recording" to "stop resume",
        "stop recorder" to "turn off quit",
        "open-source licenses" to "license licence legal",
        "support the project" to "donate feedback star share",
    )

    /** The settings that lead to the phone maker's own guidance: battery, Autostart and the setup steps. */
    val makerSettings=setOf("background reliability","setup guide")

    /**
     * The phone maker's names, for [makerSettings], only on a phone of that maker: the guidance for it exists only there.
     * Empty on other phones.
     */
    fun makerWords(manufacturer:String,brand:String):String {
        val names=setOf(manufacturer.lowercase(Locale.ROOT),brand.lowercase(Locale.ROOT))
        return when {
            names.any { it in setOf("xiaomi","redmi","poco") }->"xiaomi redmi poco miui hyperos autostart"
            "samsung" in names->"samsung galaxy"
            else->""
        }
    }

    /**
     * The rows every typed word finds, as the start of a word in the row. Rows whose name starts with the query come first,
     * then rows whose name holds every word, then rows found by their other words, then rows found by their section; in
     * page order within each.
     */
    fun find(entries:List<SettingsEntry>,query:String):List<SettingsEntry> {
        val typed=words(query)
        if(typed.isEmpty())return emptyList()
        val whole=query.lowercase(Locale.ROOT).trim()
        // "passwords" also finds "password": an s at the end of a longer word is let go.
        fun found(token:String,list:List<String>)=list.any { it.startsWith(token) } ||
            (token.length>3 && token.endsWith('s') && list.any { it.startsWith(token.dropLast(1)) })
        fun all(vararg lists:List<String>)=typed.all { token -> lists.any { found(token,it) } }
        return entries.mapNotNull { entry ->
            val rank=when {
                entry.titleText.startsWith(whole)->0
                all(entry.titleWords)->1
                all(entry.titleWords,entry.otherWords)->2
                all(entry.titleWords,entry.otherWords,entry.categoryWords)->3
                else->return@mapNotNull null
            }
            rank to entry
        }.sortedBy { it.first }.map { it.second }
    }
}

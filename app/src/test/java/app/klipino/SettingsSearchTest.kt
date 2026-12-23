package app.klipino

import app.klipino.core.SettingsEntry
import app.klipino.core.SettingsMatch
import java.io.File
import org.junit.Assert.*
import org.junit.Test

/**
 * The search at the top of Settings. The app reads the rows from the pages as they are drawn; this test lays out the same
 * rows by their string names, so the example searches of the specification are checked against the real English names.
 */
class SettingsSearchTest {
    private val strings:Map<String,String> by lazy {
        val pattern=Regex("<string name=\"(\\w+)\"[^>]*>(.*?)</string>",RegexOption.DOT_MATCHES_ALL)
        File("src/main/res/values").listFiles { file -> file.extension=="xml" }!!.flatMap { file ->
            pattern.findAll(file.readText()).map { it.groupValues[1] to it.groupValues[2].replace("\\'","'").replace("&amp;","&") }
        }.toMap()
    }
    private fun s(name:String)=strings[name] ?: error("No string $name")

    /**
     * Settings and its pages: (page, section, row names). The app reads only the rows that are shown: "Lock again" stands
     * on the page only while App lock is on ([appLock]).
     */
    private fun rows(maker:String="",appLock:Boolean=false):List<SettingsEntry> {
        val layout=listOf(
            Triple("settings","recorder",listOf("pause_recording","stop_recorder")),
            Triple("settings","settings_history_backup",listOf("duplicate_handling","history_limit","delete_after","storage_limit","backup_export")),
            Triple("settings","custom_images",listOf("save_images","custom_image_quality")),
            Triple("settings","clean_heading",listOf("clean_whitespace","clean_tracking")),
            Triple("settings","audit_recovery_heading",listOf("automatic_recovery","resume_after_boot","recorder_alerts","background_reliability","recovery_notification","background_suggestion","always_on_guide")),
            Triple("settings","quick_access",listOf("tile_enabled","add_tile_menu","quick_copy","widget_shows")),
            Triple("settings","settings_copying_viewing",listOf("return_after_copy","join_items","copy_parts","qr_code")),
            Triple("settings","privacy",listOf("clipboard_access_notices","skip_apps","skip_sensitive","auto_delete_sensitive","sensitive_delete_after","hide_sensitive","exclude_sensitive_search","block_screenshots","hide_recents","app_lock")+listOfNotNull("lock_after".takeIf { appLock })),
            Triple("settings","settings_display",listOf("appearance","html_port_motion_preference","custom_image_size","html_port_welcome_frequency","show_welcome")),
            Triple("settings","about",listOf("source_code","licenses","support_project")),
            Triple("backup","backup_export",listOf("backup_create","restore","backup_images","backup_sensitive","auto_backup","export_text","export_csv","export_json")),
            Triple("widget-options","widget_shows",listOf("custom_shows","custom_images","custom_text_size","custom_lines","custom_background")),
            Triple("quick-options","quick_copy",listOf("html_port_tile_opens","paste_after_pick","custom_size","custom_position","custom_images","custom_lines","custom_search","custom_filters")))
        val counts=HashMap<String,Int>()
        fun entry(page:String,title:String,category:String):SettingsEntry {
            val key=title.lowercase()
            val words=listOfNotNull(SettingsMatch.keywords[key],maker.takeIf { key in SettingsMatch.makerSettings }).joinToString(" ")
            return SettingsEntry(title,category,page,counts.merge(page,1,Int::plus)!!-1,keywords=words)
        }
        val all=layout.flatMap { (page,section,names) -> names.map { entry(page,s(it),s(section)) } }
        return all
    }
    private fun titles(query:String,entries:List<SettingsEntry> =rows())=SettingsMatch.find(entries,query).map { it.title }

    @Test fun everyKeywordNameIsASetting() {
        val known=strings.values.map { it.lowercase() }.toSet()
        SettingsMatch.keywords.keys.forEach { assertTrue("No setting is named \"$it\"",it in known) }
        SettingsMatch.makerSettings.forEach { assertTrue("No setting is named \"$it\"",it in known) }
    }
    @Test fun caseIsIgnoredAndAnEmptyQueryFindsNothing() {
        assertEquals(titles("password"),titles("PassWord"))
        assertTrue(titles("").isEmpty());assertTrue(titles("  ").isEmpty());assertTrue(titles("-").isEmpty())
        assertTrue(titles("qwertyuiop").isEmpty())
    }
    @Test fun aNameThatStartsWithTheQueryComesFirst() {
        assertEquals(s("restore"),titles("restore").first())
        assertEquals(s("duplicate_handling"),titles("dup").single())
        assertEquals(s("history_limit"),titles("history l").first())
    }
    @Test fun everyTypedWordMustBeFound() {
        assertEquals(listOf(s("storage_limit")),titles("limit storage"))
        assertEquals(s("auto_delete_sensitive"),titles("auto-delete").first())
        assertTrue(titles("storage qwerty").isEmpty())
    }
    @Test fun theExampleSearchesFindTheirSettings() {
        fun has(query:String,vararg names:String) {
            val found=titles(query)
            names.forEach { assertTrue("\"$query\" does not find \"$it\": $found",it in found) }
        }
        has("Password",s("skip_sensitive"),s("hide_sensitive"),s("auto_delete_sensitive"))
        has("Sensitive",s("skip_sensitive"),s("auto_delete_sensitive"),s("sensitive_delete_after"),s("hide_sensitive"),s("exclude_sensitive_search"),s("backup_sensitive"))
        has("Delete",s("auto_delete_sensitive"),s("delete_after"),s("sensitive_delete_after"))
        has("Battery",s("background_reliability"))
        has("Restart",s("resume_after_boot"),s("automatic_recovery"),s("always_on_guide"))
        has("Colour",s("appearance"));has("Color",s("appearance"));has("Theme",s("appearance"))
        has("Lock",s("app_lock"),s("block_screenshots"))
        assertFalse("A hidden row is not found",s("lock_after") in titles("Lock"))
        assertTrue(s("lock_after") in titles("Lock",rows(appLock=true)))
        has("Backup",s("backup_export"),s("backup_create"),s("auto_backup"),s("backup_images"),s("backup_sensitive"))
        has("Restore",s("restore"))
        has("Export",s("export_text"),s("export_csv"),s("export_json"))
        has("Widget",s("custom_text_size"),s("custom_background"),s("custom_shows"))
        has("Klipino tile",s("tile_enabled"),s("add_tile_menu"))
        has("Clipboard tile",s("tile_enabled"),s("add_tile_menu"))
        has("Search",s("custom_search"),s("exclude_sensitive_search"))
        has("Limit",s("history_limit"),s("storage_limit"),s("save_images"))
        has("Duplicate",s("duplicate_handling"))
        has("Link",s("clean_tracking"))
        has("Bottom",s("custom_position"))
        has("Image",s("save_images"),s("custom_image_quality"),s("backup_images"),s("custom_image_size"))
        has("txt",s("export_text"))
    }
    @Test fun aMakersNameFindsItsGuidanceOnlyOnThatMakersPhones() {
        assertTrue(titles("Xiaomi").isEmpty());assertTrue(titles("Samsung").isEmpty())
        val xiaomi=rows(SettingsMatch.makerWords("Xiaomi","Redmi"))
        assertEquals(listOf(s("background_reliability"),s("always_on_guide")),titles("Xiaomi",xiaomi))
        assertEquals(titles("Xiaomi",xiaomi),titles("autostart",xiaomi))
        assertTrue(titles("Samsung",xiaomi).isEmpty())
        val samsung=rows(SettingsMatch.makerWords("samsung","samsung"))
        assertEquals(listOf(s("background_reliability"),s("always_on_guide")),titles("Samsung",samsung))
        assertTrue(titles("Xiaomi",samsung).isEmpty())
        assertEquals("",SettingsMatch.makerWords("Google","google"))
    }
    @Test fun rowsOfTheSameNameAreToldApartByTheirPage() {
        val images=SettingsMatch.find(rows(),"images").filter { it.title==s("custom_images") }
        assertEquals(setOf("widget-options","quick-options"),images.map { it.page }.toSet())
    }
    /** Measures the work search adds: building the entries of every page and answering a query as each letter is typed. */
    @Test fun buildingTheIndexAndSearchingAreQuick() {
        val base=rows()
        // Three times today's rows, for the settings still to come.
        val many=(0 until 3).flatMap { round -> base.map { SettingsEntry(it.title,it.category,it.page,it.ordinal+round*100,"A line that explains what the setting does.",SettingsMatch.keywords[it.title.lowercase()].orEmpty()) } }
        repeat(20) { many.map { SettingsEntry(it.title,it.category,it.page,it.ordinal,"A line that explains what the setting does.") };SettingsMatch.find(many,"sensitive") }
        val runs=50
        var start=System.nanoTime()
        repeat(runs) { many.map { SettingsEntry(it.title,it.category,it.page,it.ordinal,"A line that explains what the setting does.",SettingsMatch.keywords[it.title.lowercase()].orEmpty()) } }
        val build=(System.nanoTime()-start)/runs/1000
        val typed=listOf("p","pa","pas","pass","passw","passwo","passwor","password")
        start=System.nanoTime()
        repeat(runs) { typed.forEach { SettingsMatch.find(many,it) } }
        val query=(System.nanoTime()-start)/runs/typed.size/1000
        println("Settings search: ${many.size} rows, index built in $build µs, one query in $query µs (JVM, mean of $runs runs)")
        assertTrue("Building took $build µs",build<20_000)
        assertTrue("A query took $query µs",query<5_000)
    }
}

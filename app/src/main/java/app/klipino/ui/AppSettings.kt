package app.klipino.ui

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import app.klipino.core.CONFIGURABLE_NOTICE_ACTIONS
import app.klipino.core.DEFAULT_NOTICE_ACTIONS
import app.klipino.core.MAX_NOTICE_ACTIONS
import app.klipino.core.NoticeButton
import app.klipino.core.NotificationDateFormat
import app.klipino.core.TextParts

class AppSettings(private val context: Context) {
    private val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
    var appearance: String
        get() = choice("mode", "system", modes)
        set(value) { require(value in modes); prefs.edit().putString("mode", value).apply() }
    /**
     * From Android 12 the phone is told which of light and dark the app wants. Android draws the window that shows while the app
     * starts before any of the app's own code runs; without this it would be light for a moment on a light phone when the app is set to dark.
     * Told only when the choice changed, and only while no page is on screen (when the app starts or leaves the screen): Android rebuilds
     * a page for it, and the page has just been rebuilt once for the new choice. Below Android 12 the pages alone carry the choice, as before.
     */
    fun tellNightMode() {
        if (android.os.Build.VERSION.SDK_INT < 31) return
        val mode = appearance
        if (prefs.getString("mode_told", "system") == mode) return
        try {
            context.getSystemService(android.app.UiModeManager::class.java).setApplicationNightMode(when (mode) {
                "dark" -> android.app.UiModeManager.MODE_NIGHT_YES; "light" -> android.app.UiModeManager.MODE_NIGHT_NO
                // Follows the phone again.
                else -> android.app.UiModeManager.MODE_NIGHT_AUTO
            })
            prefs.edit().putString("mode_told", mode).apply()
        } catch (_: Exception) { }
    }
    var returnAfterCopy: Boolean
        get() = flag("return_after_copy", true)
        set(value) { prefs.edit().putBoolean("return_after_copy", value).apply() }
    /** Quick copy pastes the picked text into the field the user was typing in. */
    var pasteAfterPick: Boolean
        get() = flag("paste_after_pick", true)
        set(value) { put("paste_after_pick", value) }
    /** Full backups, manual and automatic, take the saved images along. */
    var backupImages: Boolean
        get() = flag("backup_images", true)
        set(value) { put("backup_images", value) }
    /**
     * Encrypted backups, manual and automatic, take sensitive text along. On for a new install. An install that already made
     * automatic backups before this switch keeps leaving sensitive text out until the person chooses ([backupSensitiveChosen]).
     */
    var backupSensitive: Boolean
        get() = if (prefs.contains("backup_sensitive")) flag("backup_sensitive", true) else !AutoBackup.enabled(context)
        set(value) { put("backup_sensitive", value) }
    val backupSensitiveChosen get() = prefs.contains("backup_sensitive")
    /** Shown in Settings as "Block screenshots", the other way round. A value the user saved before keeps its meaning. */
    var allowScreenshots: Boolean
        get() = flag("allow_screenshots", true)
        set(value) { put("allow_screenshots", value) }
    var hideRecents: Boolean
        get() = flag("hide_recents", true)
        set(value) { put("hide_recents", value) }
    var tileEnabled: Boolean
        get() = flag("tile_enabled", true)
        set(value) { put("tile_enabled", value) }
    var tileMode: String
        get() = choice("tile_mode", "quick", listOf("quick", "history"))
        set(value) {
            require(value in listOf("quick", "history"));prefs.edit().putString("tile_mode", value).apply()
        }
    var motion: Boolean
        get() = flag("motion", true)
        set(value) { put("motion", value) }
    var welcome: String
        get() = choice("welcome", "once", listOf("once", "each", "never"))
        set(value) { require(value in listOf("once", "each", "never"));prefs.edit().putString("welcome", value).apply() }
    var welcomeSeen: Boolean
        get() = flag("welcome_seen", false)
        set(value) { put("welcome_seen", value) }
    var backgroundSuggestion: Boolean
        get() = flag("background_suggestion", true)
        set(value) { put("background_suggestion", value) }
    var backgroundSeen: Boolean
        get() = flag("background_seen", false)
        set(value) { put("background_seen", value) }
    /** Saved copies have been on screen on an earlier visit, so the one-time background suggestion can't cover the first copy. */
    var backgroundDue: Boolean
        get() = flag("background_hint_due", false)
        set(value) { put("background_hint_due", value) }
    var notificationsAsked: Boolean
        get() = flag("notifications_asked", false)
        set(value) { put("notifications_asked", value) }
    /** The ongoing recorder notification shows no more than three of these actions. */
    var notificationActions:Set<NoticeButton>
        get()=try {
            val saved=prefs.getString("notification_actions",null)
            if(saved==null)DEFAULT_NOTICE_ACTIONS else {
                val names=saved.split('|').toSet()
                val selected=CONFIGURABLE_NOTICE_ACTIONS.filter { it.name in names }.toSet()
                if(selected.size<=MAX_NOTICE_ACTIONS)selected else DEFAULT_NOTICE_ACTIONS
            }
        } catch (_:ClassCastException) { DEFAULT_NOTICE_ACTIONS }
        set(value) {
            require(value.size<=MAX_NOTICE_ACTIONS && value.all { it in CONFIGURABLE_NOTICE_ACTIONS })
            prefs.edit().putString("notification_actions",CONFIGURABLE_NOTICE_ACTIONS.filter { it in value }.joinToString("|") { it.name }).apply()
        }
    var notificationDatePattern:String
        get()=try {
            prefs.getString("notification_date_pattern",NotificationDateFormat.DEFAULT_PATTERN)
                ?.takeIf(NotificationDateFormat::isValid) ?: NotificationDateFormat.DEFAULT_PATTERN
        } catch (_:ClassCastException) { NotificationDateFormat.DEFAULT_PATTERN }
        set(value) {
            require(NotificationDateFormat.isValid(value))
            prefs.edit().putString("notification_date_pattern",value).apply()
        }
    /** History and Quick copy show "Sensitive text hidden" in place of sensitive text; View still shows it. Off for a new install, see [settleHideSensitive]. */
    var hideSensitive: Boolean
        get() = flag("hide_sensitive", false)
        set(value) { put("hide_sensitive", value) }
    /** A search leaves sensitive text out; the history itself still lists it. */
    var excludeSensitiveSearch: Boolean
        get() = flag("exclude_sensitive_search", false)
        set(value) { put("exclude_sensitive_search", value) }
    /**
     * Before Hide sensitive text was a choice, the app always hid sensitive text. Run once as the app starts: an install that
     * already holds anything ([savedBefore]) keeps it hidden after the update, a new one starts with it shown.
     */
    fun settleHideSensitive(savedBefore: () -> Boolean) {
        if (!prefs.contains("hide_sensitive")) prefs.edit().putBoolean("hide_sensitive", savedBefore()).apply()
    }
    var sensitiveHintHidden: Boolean
        get() = flag("sensitive_hint_hidden", false)
        set(value) { put("sensitive_hint_hidden", value) }
    /** How several items are joined when copied or merged together. */
    var separator: String
        // Saved under a name of its own since the default became an empty line: a choice kept from before that is not carried over.
        get() = choice("join_style", "blank", app.klipino.core.JoinStyle.keys)
        set(value) { require(value in app.klipino.core.JoinStyle.keys); prefs.edit().putString("join_style", value).apply() }
    /** The kinds of part (link, email address, phone number, code) the full-text page offers to copy on their own. */
    var copyParts: Set<TextParts.Kind>
        get() = TextParts.Kind.values().filterTo(LinkedHashSet()) { flag("part_" + it.name.lowercase(), true) }
        set(value) { prefs.edit().apply { TextParts.Kind.values().forEach { putBoolean("part_" + it.name.lowercase(), it in value) } }.apply() }
    /** Quick copy offers Pinned and the folders beside the recent list. */
    var quickFilters: Boolean
        get() = flag("quick_filters", true)
        set(value) { put("quick_filters", value) }
    /** The full-text page offers the text as a QR code. */
    var qrCode: Boolean
        get() = flag("qr_code", true)
        set(value) { put("qr_code", value) }
    /** Saved text is shown only after the phone's own unlock (fingerprint, PIN, pattern or password). */
    /** What the home screen widget lists: "all" (pinned, then recent), "pinned" or "recent". */
    var widgetShows: String
        get() = choice("widget_shows", "all", widgetChoices)
        set(value) { require(value in widgetChoices); prefs.edit().putString("widget_shows", value).apply() }
    var appLock: Boolean
        get() = flag("app_lock", false)
        set(value) { put("app_lock", value) }
    /** Minutes away from the app before it locks again; 0 locks as soon as it is left. */
    var lockAfter: Int
        get() = choice("lock_after", "0", lockDelays.map(Int::toString)).toInt()
        set(value) { require(value in lockDelays); prefs.edit().putString("lock_after", value.toString()).apply() }
    /** How large saved images are drawn on the main page: one of [sizes]. */
    var homeImages: String
        get() = choice("home_images", "medium", sizes)
        set(value) { require(value in sizes); prefs.edit().putString("home_images", value).apply() }
    /** The home screen widget's own look. Its images can also be "off". */
    var widgetImages: String
        get() = choice("widget_images", "medium", imageChoices)
        set(value) { require(value in imageChoices); prefs.edit().putString("widget_images", value).apply() }
    var widgetText: String
        get() = choice("widget_text", "medium", sizes)
        set(value) { require(value in sizes); prefs.edit().putString("widget_text", value).apply() }
    /** Lines of each item in the widget; a title takes the first of them. */
    var widgetLines: Int
        get() = choice("widget_lines", "2", lineChoices.map(Int::toString)).toInt()
        set(value) { require(value in lineChoices); prefs.edit().putString("widget_lines", value.toString()).apply() }
    /** How much of the wallpaper shows through the widget: one of [backgrounds]. */
    var widgetBackground: String
        get() = choice("widget_background", "solid", backgrounds)
        set(value) { require(value in backgrounds); prefs.edit().putString("widget_background", value).apply() }
    /** How tall the Quick copy panel is and where on the screen it opens. */
    var quickSize: String
        get() = choice("quick_size", "standard", quickSizes)
        set(value) { require(value in quickSizes); prefs.edit().putString("quick_size", value).apply() }
    var quickPosition: String
        get() = choice("quick_position", "top", quickPositions)
        set(value) { require(value in quickPositions); prefs.edit().putString("quick_position", value).apply() }
    /** Quick copy and the floating picker share the next three. */
    var quickImages: String
        get() = choice("quick_images", "medium", imageChoices)
        set(value) { require(value in imageChoices); prefs.edit().putString("quick_images", value).apply() }
    /** Lines of saved text in each item; a title stands above them. */
    var quickLines: Int
        get() = choice("quick_lines", "2", lineChoices.map(Int::toString)).toInt()
        set(value) { require(value in lineChoices); prefs.edit().putString("quick_lines", value.toString()).apply() }
    var quickSearch: Boolean
        get() = flag("quick_search", true)
        set(value) { put("quick_search", value) }
    /** The saved preferences a backup takes along: every one but those that belong to this phone ([app.klipino.core.BackupSettings.transferable]). */
    fun forBackup(): Map<String, Any> = prefs.all.entries.mapNotNull { (key, value) ->
        if (value != null && value !is Set<*> && app.klipino.core.BackupSettings.transferable(key)) key to value else null }.toMap()
    /** The saved value of [key] as it is stored, or null when it was never saved. */
    fun saved(key: String): Any? = prefs.all[key]
    /** Saves restored preferences as they are; each getter still checks its value and falls back to the default. */
    fun restore(values: Map<String, Any>) {
        prefs.edit().apply { values.forEach { (key, value) -> when (value) {
            is Boolean -> putBoolean(key, value); is String -> putString(key, value); is Int -> putInt(key, value)
            is Long -> putLong(key, value); is Float -> putFloat(key, value)
        } } }.apply()
    }
    fun register(listener:SharedPreferences.OnSharedPreferenceChangeListener) { prefs.registerOnSharedPreferenceChangeListener(listener) }
    fun unregister(listener:SharedPreferences.OnSharedPreferenceChangeListener) { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    private fun flag(key:String,default:Boolean)=try { prefs.getBoolean(key,default) } catch (_:ClassCastException) { default }
    private fun choice(key:String,default:String,values:List<String>)=try { prefs.getString(key,default)?.takeIf { it in values }?:default } catch (_:ClassCastException) { default }
    private fun put(key:String,value:Boolean) { prefs.edit().putBoolean(key,value).apply() }

    companion object {
        val modes = listOf("system", "light", "dark")
        val lockDelays = listOf(0, 1, 5)
        val widgetChoices = listOf("all", "pinned", "recent")
        val sizes = listOf("small", "medium", "large")
        val imageChoices = listOf("off") + sizes
        val lineChoices = listOf(1, 2, 3)
        val backgrounds = listOf("solid", "soft", "clear")
        val quickSizes = listOf("compact", "standard", "tall")
        val quickPositions = listOf("top", "middle", "bottom")
        /** Whether the app has saved anything: a settings file of its own, or history. */
        fun savedBefore(settingsFiles: Array<String>?, history: Boolean) = history || settingsFiles?.any { it.endsWith(".xml") } == true
        fun themedContext(base: Context): Context {
            val mode = AppSettings(base).appearance
            if (mode == "system") return base
            val config = Configuration(base.resources.configuration)
            config.uiMode = (config.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (mode == "dark") Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            return base.createConfigurationContext(config)
        }
    }
}

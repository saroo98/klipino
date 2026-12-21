package app.klipino.core

/** The recorder's own settings, as a backup carries them. */
data class HistorySettings(
    val limit: Int = DEFAULT_LIMIT, val duplicateMode: Int = DuplicateMode.UNIQUE_TEXT.value,
    val captureSensitive: Boolean = DEFAULT_CAPTURE_SENSITIVE, val autoDeleteSensitive: Boolean = Snapshot().autoDeleteSensitive,
    val sensitiveMinutes: Int = Snapshot().sensitiveMinutes, val maxAgeDays: Int = 0, val storageMb: Int = 0,
    val cleanFlags: Int = 0, val excludedApps: List<String> = emptyList()
) {
    /**
     * These settings restored over [here], the ones on this phone. Every protection that is on here stays on: Skip sensitive text,
     * Auto-delete sensitive text with the shorter timer, and every app skipped here, besides the ones the backup skips.
     * The rest comes from the backup; the recorder still keeps a limit that would delete something ([HistoryRepository.restoreSettings]).
     * Also returns the protections that stayed on although the backup has them off or weaker, by [KEPT_SKIP] and [KEPT_AUTO_DELETE].
     */
    fun restoredOver(here: HistorySettings): Pair<HistorySettings, List<String>> {
        val kept = ArrayList<String>()
        if (!here.captureSensitive && captureSensitive) kept += KEPT_SKIP
        val auto = here.autoDeleteSensitive || autoDeleteSensitive
        val minutes = when {
            here.autoDeleteSensitive && autoDeleteSensitive -> minOf(here.sensitiveMinutes, sensitiveMinutes)
            here.autoDeleteSensitive -> here.sensitiveMinutes
            else -> sensitiveMinutes
        }
        if (here.autoDeleteSensitive && (!autoDeleteSensitive || sensitiveMinutes > here.sensitiveMinutes)) kept += KEPT_AUTO_DELETE
        // This phone's own list first, so a union past the recorder's limit never drops an app skipped here.
        val apps = (here.excludedApps + excludedApps).distinct().take(MAX_EXCLUDED_APPS)
        return copy(captureSensitive = here.captureSensitive && captureSensitive, autoDeleteSensitive = auto,
            sensitiveMinutes = minutes, excludedApps = apps) to kept
    }

    companion object {
        const val KEPT_SKIP = "skip_sensitive"
        const val KEPT_AUTO_DELETE = "auto_delete_sensitive"
        const val KEPT_DUPLICATES = "duplicate_mode"
        fun of(s: Snapshot) = HistorySettings(s.limit, s.duplicateMode.value, s.captureSensitive, s.autoDeleteSensitive,
            s.sensitiveMinutes, s.maxAgeDays, s.storageMb, s.cleanFlags, s.excludedApps)
    }
}

/**
 * The settings an encrypted backup carries next to the history, so a new phone feels like the old one.
 *
 * [app] holds the app's own preferences by key, exported as a whole so a preference added later travels without more code.
 * Left out are the ones that belong to this phone ([transferable]): setup, hint and "seen" marks, and anything tied to a
 * permission, Shizuku or the battery. The automatic backup folder and its password are never in here; [autoBackup] only says
 * the backup was made with automatic backups on, so a restore can ask for a folder again.
 */
data class BackupSettings(
    val history: HistorySettings? = null,
    /** Boolean, String, Int, Long or Float values. */
    val app: Map<String, Any> = emptyMap(),
    val imageLimit: Int? = null, val imageQuality: String? = null,
    val recorderAlerts: Boolean? = null,
    /** The folders in the order the person gave them, by name. */
    val folderOrder: List<String> = emptyList(),
    val autoBackup: Boolean = false
) {
    /** The result of [mergeApp]: what to write, the protections that stayed on, and whether App lock waits for a screen lock. */
    class AppMerge(val write: Map<String, Any>, val kept: List<String>, val lockNeedsScreenLock: Boolean)

    companion object {
        /** Keys of preferences that belong to the phone they were set on. */
        private val DEVICE_KEYS = setOf("tile_enabled", "background_suggestion")
        /** Words of a key, between underscores, that mark it as this phone's. */
        private val DEVICE_WORDS = setOf("seen", "told", "asked", "shown", "hint", "hints", "setup", "onboard", "onboarding", "battery",
            "shizuku", "permission", "permissions", "autostart")
        fun transferable(key: String) = key !in DEVICE_KEYS && key.split('_').none { it in DEVICE_WORDS }

        /** App preferences that protect what is on this phone, with the value that means on. A restore never turns one off. */
        val PROTECTIONS = linkedMapOf("app_lock" to true, "allow_screenshots" to false, "hide_recents" to true,
            "hide_sensitive" to true, "exclude_sensitive_search" to true, "backup_sensitive" to false)

        /**
         * The app preferences of a backup ([incoming]) restored over this phone's, read with [here] as they are in force now
         * (a preference not saved yet reads as its default). Protections that are on here stay on, and so does a shorter
         * "Lock again" while App lock is on (in [AppMerge.kept] as "lock_after"). App lock from the backup is not turned on without a [screenLock]: it needs one first.
         * A value equal to this phone's is not written: a preference never saved here stays unsaved, so a choice not made yet
         * (such as Include sensitive text, whose one-time notice waits for it) is still not made.
         */
        fun mergeApp(here: (String) -> Any?, incoming: Map<String, Any>, screenLock: Boolean): AppMerge {
            val write = LinkedHashMap<String, Any>()
            val kept = ArrayList<String>()
            var waits = false
            for ((key, value) in incoming) {
                if (!transferable(key)) continue
                val on = PROTECTIONS[key]
                when {
                    here(key) == value -> Unit
                    on != null && here(key) == on && value != on -> kept += key
                    key == "app_lock" && value == true && !screenLock -> waits = true
                    key == "lock_after" && here("app_lock") == true &&
                        ((value as? String)?.toIntOrNull() ?: Int.MAX_VALUE) > ((here(key) as? String)?.toIntOrNull() ?: 0) -> kept += key
                    else -> write[key] = value
                }
            }
            return AppMerge(write, kept, waits)
        }

        /** Reads a backup's "settings". Anything malformed is left out, and it never fails the file. */
        fun parse(value: Any?): BackupSettings? {
            val map = value as? Map<*, *> ?: return null
            fun Map<*, *>.int(key: String): Int? = (this[key] as? Double)?.takeIf { it % 1.0 == 0.0 && it >= Int.MIN_VALUE && it <= Int.MAX_VALUE }?.toInt()
            fun Map<*, *>.bool(key: String) = this[key] as? Boolean
            val history = (map["history"] as? Map<*, *>)?.let { h ->
                val base = HistorySettings()
                HistorySettings(h.int("limit")?.takeIf(::validLimit) ?: return@let null,
                    h.int("duplicate_mode")?.takeIf { mode -> DuplicateMode.entries.any { it.value == mode } } ?: base.duplicateMode,
                    h.bool("capture_sensitive") ?: base.captureSensitive, h.bool("auto_delete_sensitive") ?: base.autoDeleteSensitive,
                    h.int("sensitive_minutes")?.takeIf { it in 1..1440 } ?: base.sensitiveMinutes,
                    h.int("max_age_days")?.takeIf { it in 0..3650 } ?: base.maxAgeDays,
                    h.int("storage_mb")?.takeIf(::validStorage) ?: base.storageMb,
                    h.int("clean_flags")?.takeIf { it in 0..3 } ?: base.cleanFlags,
                    (h["excluded_apps"] as? List<*>).orEmpty().filterIsInstance<String>()
                        .filter { it.isNotBlank() && utf8Length(it) <= 255 }.distinct().take(MAX_EXCLUDED_APPS))
            }
            val app = LinkedHashMap<String, Any>()
            (map["app"] as? Map<*, *>)?.let { typed ->
                fun each(kind: String, take: (Any?) -> Any?) = (typed[kind] as? Map<*, *>)?.forEach { (key, raw) ->
                    if (key is String && key.length <= 100 && transferable(key) && app.size < MAX_APP_KEYS) take(raw)?.let { app[key] = it }
                }
                each("booleans") { it as? Boolean }
                each("strings") { (it as? String)?.takeIf { s -> s.length <= 1_000 } }
                each("ints") { raw -> (raw as? Double)?.takeIf { it % 1.0 == 0.0 && it >= Int.MIN_VALUE && it <= Int.MAX_VALUE }?.toInt() }
                each("longs") { raw -> (raw as? Double)?.takeIf { it % 1.0 == 0.0 && it >= Long.MIN_VALUE && it <= Long.MAX_VALUE }?.toLong() }
                each("floats") { raw -> (raw as? Double)?.takeIf { it.isFinite() }?.toFloat() }
            }
            val images = map["images"] as? Map<*, *>
            val order = (map["folder_order"] as? List<*>).orEmpty().filterIsInstance<String>()
                .mapNotNull { cleanLabel(it, MAX_FOLDER_LENGTH) }.distinctBy(::foldCase).take(MAX_FOLDERS)
            return BackupSettings(history, app, images?.int("limit"), images?.get("quality") as? String,
                map.bool("recorder_alerts"), order, map.bool("auto_backup") == true)
        }

        private const val MAX_APP_KEYS = 500
        private const val MAX_FOLDERS = 10_000
    }

    /** Writes these settings as one JSON value, keys in a fixed order, so the same settings always give the same bytes. */
    internal fun writeJson(w: java.io.Writer, string: (String) -> Unit) {
        w.write("{")
        var first = true
        fun key(name: String) { if (!first) w.write(","); first = false; string(name); w.write(":") }
        history?.let { h ->
            key("history")
            w.write("{\"limit\":${h.limit},\"duplicate_mode\":${h.duplicateMode},\"capture_sensitive\":${h.captureSensitive}," +
                "\"auto_delete_sensitive\":${h.autoDeleteSensitive},\"sensitive_minutes\":${h.sensitiveMinutes},\"max_age_days\":${h.maxAgeDays}," +
                "\"storage_mb\":${h.storageMb},\"clean_flags\":${h.cleanFlags},\"excluded_apps\":[")
            h.excludedApps.forEachIndexed { i, app -> if (i > 0) w.write(","); string(app) }
            w.write("]}")
        }
        key("app"); w.write("{")
        val kinds = listOf("booleans" to Boolean::class, "strings" to String::class, "ints" to Int::class, "longs" to Long::class, "floats" to Float::class)
        kinds.forEachIndexed { k, (kind, type) ->
            if (k > 0) w.write(",")
            string(kind); w.write(":{")
            app.filter { type.isInstance(it.value) && (it.value as? Float)?.isFinite() != false }.toSortedMap().entries.forEachIndexed { i, (name, value) ->
                if (i > 0) w.write(","); string(name); w.write(":")
                if (value is String) string(value) else w.write(value.toString())
            }
            w.write("}")
        }
        w.write("}")
        if (imageLimit != null || imageQuality != null) {
            key("images"); w.write("{")
            imageLimit?.let { w.write("\"limit\":$it") }
            imageQuality?.let { if (imageLimit != null) w.write(","); w.write("\"quality\":"); string(it) }
            w.write("}")
        }
        recorderAlerts?.let { key("recorder_alerts"); w.write(it.toString()) }
        if (folderOrder.isNotEmpty()) { key("folder_order"); w.write("["); folderOrder.forEachIndexed { i, name -> if (i > 0) w.write(","); string(name) }; w.write("]") }
        key("auto_backup"); w.write(autoBackup.toString())
        w.write("}")
    }
}

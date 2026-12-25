package app.klipino.ui

import android.content.ComponentName
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import app.klipino.BuildConfig
import app.klipino.R
import app.klipino.client.DaemonClient
import app.klipino.client.RecorderAlerts
import app.klipino.client.changeSensitivePolicy
import app.klipino.core.*

class SettingsPage(private val ui:Ui,private val pages:DetailPages,private val settings:AppSettings,private val client:DaemonClient) {
    enum class Action { LIMIT, DUPLICATES, START, STOP, TILE_ADD, APPEARANCE, BATTERY, WELCOME, SUPPORT, GUIDE, NOTIFICATIONS, NOTIFICATION_DATE_FORMAT, TILE_MODE, MOTION, WELCOME_FREQUENCY, UPDATES, SOURCE, LICENSES, SENSITIVE_INDEFINITE, SENSITIVE_DURATION, CLIPBOARD_ACCESS_NOTICES, AGE, STORAGE, EXCLUDED, BACKUP, IMAGES, COPY_PARTS, APP_LOCK, LOCK_AFTER, WIDGET, QUICK_COPY, IMAGE_SIZE, IMAGE_QUALITY, JOIN, SENSITIVE_SKIP }
    companion object {
        val widgetLabels=listOf(R.string.widget_all,R.string.widget_pinned_only,R.string.widget_recent_only)
        /** What can stand between several items that are copied, shared or merged together, in the order it is offered. */
        val joinLabels=linkedMapOf("blank" to R.string.separator_blank,"newline" to R.string.separator_newline,"bullet" to R.string.separator_bullet,
            "dash" to R.string.separator_dash,"number" to R.string.separator_number,"comma" to R.string.separator_comma,"space" to R.string.separator_space)
        val partLabels=linkedMapOf(TextParts.Kind.LINK to R.string.part_links,TextParts.Kind.EMAIL to R.string.part_emails,
            TextParts.Kind.PHONE to R.string.part_phones,TextParts.Kind.CODE to R.string.part_codes)
    }
    data class Page(val view:View,val update:(Bundle)->Unit)
    private fun s(id:Int)=ui.activity.getString(id)
    fun create(status:Bundle,back:()->Unit,action:(Action)->Unit,localChanged:(String)->Unit):Page {
        var latest=status
        var updating=false
        var pauseSaving=false
        var recoverySaving=false
        var sensitiveSaving=false
        lateinit var sensitiveSkip:Switch
        lateinit var sensitiveAuto:Switch
        lateinit var sensitiveDuration:Ui.PreferenceRow
        lateinit var notificationDateFormat:Ui.PreferenceRow
        lateinit var sensitivePreview:FrameLayout
        lateinit var paused:Switch
        lateinit var automatic:Switch
        lateinit var afterBoot:Switch
        lateinit var bootBody:TextView
        lateinit var duplicate:Ui.PreferenceRow
        lateinit var limit:Ui.PreferenceRow
        lateinit var age:Ui.PreferenceRow
        lateinit var storage:Ui.PreferenceRow
        lateinit var excluded:Ui.PreferenceRow
        lateinit var images:Ui.PreferenceRow
        lateinit var tidy:Switch
        lateinit var tracking:Switch
        var cleanSaving=false
        lateinit var appearance:Ui.PreferenceRow
        lateinit var motion:Ui.PreferenceRow
        lateinit var welcome:Ui.PreferenceRow
        lateinit var tileAdd:Ui.PreferenceRow
        lateinit var quickCopy:Ui.PreferenceRow
        lateinit var imageQuality:Ui.PreferenceRow
        lateinit var imageSize:Ui.PreferenceRow
        lateinit var copyParts:Ui.PreferenceRow
        lateinit var join:Ui.PreferenceRow
        lateinit var appLock:Switch
        lateinit var lockAfter:Ui.PreferenceRow
        lateinit var widget:Ui.PreferenceRow
        lateinit var offlineNotice:TextView
        lateinit var recorderLabel:TextView
        lateinit var recorderNote:TextView
        lateinit var recorderDot:View
        lateinit var start:Button
        lateinit var stop:View

        fun enabled(view:View,value:Boolean) { view.isEnabled=value;view.isFocusable=value }
        val notificationActionSwitches=linkedMapOf<NoticeButton,Switch>()
        fun notificationActionState() {
            val selected=settings.notificationActions
            updating=true
            notificationActionSwitches.forEach { (button,control) -> control.isChecked=button in selected }
            updating=false
            notificationActionSwitches.forEach { (button,control) -> enabled(control,button in selected || selected.size<MAX_NOTICE_ACTIONS) }
            notificationDateFormat.summary.text=settings.notificationDatePattern
            enabled(notificationDateFormat.view,NoticeButton.COPY_DATE in selected)
        }
        fun sensitiveState() {
            val known=latest.containsKey("captureSensitive")
            val capture=latest.getBoolean("captureSensitive",DEFAULT_CAPTURE_SENSITIVE)
            val auto=latest.getBoolean("autoDeleteSensitive",DEFAULT_AUTO_DELETE_SENSITIVE)
            // The switch is the opt-in: on means the recorder skips text that apps mark as sensitive.
            updating=true;sensitiveSkip.isChecked=!capture;sensitiveAuto.isChecked=auto;updating=false
            val editable=client.connected() && known && !sensitiveSaving
            enabled(sensitiveSkip,editable);enabled(sensitiveAuto,editable && capture)
            enabled(sensitiveDuration.view,editable && capture && auto)
            // How long is asked only once there is a timer; while the recorder's choice is not known the row stays, saying so.
            sensitiveDuration.view.visibility=if(auto || !known)View.VISIBLE else View.GONE
            // Before the first connection the recorder's own starting value is what will apply.
            val minutes=if(known)latest.getInt("sensitiveMinutes",5) else if(app.klipino.client.PrivateHistory.hasHistory(ui.activity))null else Snapshot().sensitiveMinutes
            sensitiveDuration.summary.text=if(minutes!=null)ui.activity.resources.getQuantityString(R.plurals.sensitive_minutes,minutes,minutes) else s(R.string.not_confirmed)
        }
        fun saveSensitive(capture:Boolean?=null,auto:Boolean?=null) {
            sensitiveSaving=true;sensitiveState()
            client.command({ it.changeSensitivePolicy(capture=capture,autoDelete=auto) }) { result ->
                if(result.containsKey("captureSensitive"))latest=result
                sensitiveSaving=false;sensitiveState()
                localChanged(if(result.getBoolean("ok"))"" else result.getString("issue","PREFERENCES_NOT_SAVED").orEmpty())
            }
        }
        /** A row of the history as it looks now, drawn by the list's own adapter with made-up text: it follows the theme and text size. */
        val previewList=HistoryAdapter(ui,{},{},{})
        fun previewState() {
            val hidden=settings.hideSensitive;val now=System.currentTimeMillis();val time=now-3*60_000
            // Not -1, which the adapter takes for "nothing carried" and would draw as the row being carried, unseen.
            previewList.replace(listOf(DaemonClient.Row(Long.MIN_VALUE,time,if(hidden)"" else s(R.string.sensitive_preview_text),sensitive=true)))
            val row=previewList.getView(0,sensitivePreview.getChildAt(0),sensitivePreview)
            if(row.parent==null)sensitivePreview.addView(row)
            // Only a picture of a row: nothing in it is tapped, also after the adapter binds it again, and it is read out as one line.
            // With no click action it is not a setting either, so Settings search does not list it.
            row.importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            fun still(view:View) { view.isClickable=false;view.isLongClickable=false;view.isFocusable=false;(view as? ViewGroup)?.let { group -> for(i in 0 until group.childCount)still(group.getChildAt(i)) } }
            still(row)
            val ago=relativeTime(ui.activity,time,now)
            sensitivePreview.contentDescription=s(R.string.sensitive_preview)+": "+
                (if(hidden)"${s(R.string.sensitive_hidden)} · $ago" else "${s(R.string.sensitive_preview_text)} · "+ui.activity.getString(R.string.sensitive_tag,ago))
        }
        fun cleanState() {
            val flags=latest.getInt("cleanFlags")
            updating=true;tidy.isChecked=flags and TextCleanup.TIDY_WHITESPACE!=0;tracking.isChecked=flags and TextCleanup.STRIP_TRACKING!=0;updating=false
            val editable=client.connected() && latest.containsKey("cleanFlags") && !cleanSaving
            enabled(tidy,editable);enabled(tracking,editable)
        }
        fun saveClean() {
            val flags=(if(tidy.isChecked)TextCleanup.TIDY_WHITESPACE else 0) or (if(tracking.isChecked)TextCleanup.STRIP_TRACKING else 0)
            cleanSaving=true;cleanState()
            client.command({it.setCleanup(flags)}) { result ->
                if(result.getBoolean("ok"))latest=result
                cleanSaving=false;cleanState()
                localChanged(if(result.getBoolean("ok"))"" else result.getString("issue","PREFERENCES_NOT_SAVED").orEmpty())
            }
        }
        fun recoveryState() {
            val options=client.preferences.options()
            updating=true;automatic.isChecked=options.automatic;afterBoot.isChecked=options.afterBoot;updating=false
            enabled(automatic,!recoverySaving);enabled(afterBoot,options.automatic && !recoverySaving)
            bootBody.text=s(if(options.automatic)R.string.resume_after_boot_body else R.string.html_port_boot_disabled)
            afterBoot.contentDescription="${s(R.string.resume_after_boot)}. ${bootBody.text}"
        }
        val view=pages.page(s(R.string.settings),back,branded=true) { content,_ ->
            // Each section: a heading over one surface, or a few under smaller headings, of the settings it names.
            lateinit var box:Ui.Group
            fun section(id:Int,beside:View?=null) { ui.sectionHeading(content,s(id),beside) }
            fun subheading(id:Int) = ui.subheading(content,s(id))
            fun surface() { box=ui.group(content) }
            /** What is said under a setting, or under a group of them, inside the surface: it belongs to what stands above it. */
            fun explain(value:String)=ui.text(value,14f,true).apply { setPadding(0,0,0,ui.dp(12));box.addView(this);box.attach(this) }
            fun toggle(id:Int,checked:Boolean,body:Int?=null,change:(Switch,Boolean)->Unit):Pair<Switch,TextView?> {
                val control=Switch(ui.activity).apply {
                    text=s(id);textSize=16f;ui.switchRoom(this,body!=null);isChecked=checked
                    setOnCheckedChangeListener { _,value -> if(!updating)change(this,value) }
                }
                ui.styleSwitch(control);box.addView(control,LinearLayout.LayoutParams(-1,-2));box.row(control)
                val summary=body?.let { ui.text(s(it),14f,true).apply {
                    setPadding(0,0,0,ui.dp(12));contentDescription=null
                } }
                summary?.let { box.addView(it,LinearLayout.LayoutParams(-1,-2));ui.switchNote(control,it);box.attach(it);control.contentDescription="${s(id)}. ${it.text}" }
                return control to summary
            }
            fun preference(id:Int,which:Action,summary:String="",available:Boolean=true)=
                ui.preferenceRow(box,s(id),summary,available){action(which)}.apply { view.tag=which.name }
            fun row(id:Int,which:Action)=ui.actionRow(box,s(id),opens=true){action(which)}.apply { tag=which.name }

            // The section is named after the recorder, so its heading does not repeat the state "Recording" in the line under it.
            // The state stands beside the heading, centred on its line, or under it when both do not fit.
            val recorder=LinearLayout(ui.activity).apply { gravity=Gravity.CENTER_VERTICAL }
            recorderDot=View(ui.activity)
            recorder.addView(recorderDot,LinearLayout.LayoutParams(ui.dp(7),ui.dp(7)).apply { marginEnd=ui.dp(8) })
            recorderLabel=ui.text("",14f,true);recorder.addView(recorderLabel)
            section(R.string.recorder,recorder)
            // What the state means, and its one way out directly under the sentence that asks for it.
            recorderNote=ui.note(content,"").apply { setPadding(0,0,0,ui.dp(12)) }
            start=ui.button("",primary=true){action(Action.START)}.apply { tag=Action.START.name }
            content.addView(start,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=ui.dp(8);marginStart=-ui.dp(Ui.GROUP_OUTSET);marginEnd=-ui.dp(Ui.GROUP_OUTSET) })
            offlineNotice=ui.note(content,s(R.string.audit_offline_controls)).apply { setPadding(0,0,0,ui.dp(12)) }
            // Pause and Stop side by side: the two ways to make the recorder stop saving.
            surface()
            paused=toggle(R.string.pause_recording,latest.getBoolean("paused"),R.string.html_port_pause_body) { control,value ->
                pauseSaving=true;enabled(control,false)
                client.command({it.setPaused(value)}) { result ->
                    if(result.getBoolean("ok"))latest=result
                    updating=true;control.isChecked=latest.getBoolean("paused");updating=false
                    pauseSaving=false;enabled(control,client.connected())
                    localChanged(if(result.getBoolean("ok"))"" else result.getString("issue","PREFERENCES_NOT_SAVED").orEmpty())
                }
            }.first
            stop=ui.actionRow(box,s(R.string.stop_recorder)){action(Action.STOP)}.apply { tag=Action.STOP.name }

            section(R.string.settings_history_backup);surface()
            duplicate=preference(R.string.duplicate_handling,Action.DUPLICATES,available=client.connected())
            limit=preference(R.string.history_limit,Action.LIMIT,available=client.connected())
            age=preference(R.string.delete_after,Action.AGE,available=client.connected())
            storage=preference(R.string.storage_limit,Action.STORAGE,available=client.connected())
            explain(s(R.string.pinned_always_kept))
            preference(R.string.backup_export,Action.BACKUP,s(R.string.backup_export_summary))

            section(R.string.custom_images);surface()
            images=preference(R.string.save_images,Action.IMAGES)
            imageQuality=preference(R.string.custom_image_quality,Action.IMAGE_QUALITY)

            section(R.string.clean_heading);surface()
            tidy=toggle(R.string.clean_whitespace,false,R.string.clean_whitespace_body) { _,_ -> saveClean() }.first
            tracking=toggle(R.string.clean_tracking,false,R.string.clean_tracking_body) { _,_ -> saveClean() }.first

            section(R.string.audit_recovery_heading);surface()
            val options=client.preferences.options()
            automatic=toggle(R.string.automatic_recovery,options.automatic,R.string.automatic_recovery_body) { _,value ->
                recoverySaving=true;enabled(automatic,false);enabled(afterBoot,false)
                client.updateRecovery(automatic=value) { saved ->
                    recoverySaving=false;recoveryState();localChanged(if(saved)"" else "PREFERENCES_NOT_SAVED")
                }
            }.first
            val boot=toggle(R.string.resume_after_boot,options.afterBoot,R.string.resume_after_boot_body) { _,value ->
                recoverySaving=true;enabled(automatic,false);enabled(afterBoot,false)
                client.updateRecovery(afterBoot=value) { saved ->
                    recoverySaving=false;recoveryState();localChanged(if(saved)"" else "PREFERENCES_NOT_SAVED")
                }
            }
            afterBoot=boot.first;bootBody=boot.second!!
            toggle(R.string.recorder_alerts,RecorderAlerts.enabled(ui.activity),R.string.recorder_alerts_body) { _,value ->
                RecorderAlerts.setEnabled(ui.activity,value);localChanged("")
            }
            subheading(R.string.notification_actions);surface()
            explain(s(R.string.notification_actions_body))
            listOf(
                NoticeButton.PAUSE to R.string.notice_pause,
                NoticeButton.QUICK_COPY to R.string.shortcut_quick_copy,
                NoticeButton.STOP to R.string.stop_recorder,
                NoticeButton.COPY_DATE to R.string.copy_date
            ).forEach { (button,label) ->
                toggle(label,button in settings.notificationActions) { control,value ->
                    val selected=updateNoticeActions(settings.notificationActions,button,value)
                    if(selected==null) {
                        notificationActionState()
                        return@toggle
                    }
                    settings.notificationActions=selected
                    notificationActionState()
                    client.refreshRecoveryNotice()
                    localChanged("")
                }.first.also { notificationActionSwitches[button]=it }
            }
            notificationDateFormat=preference(R.string.notification_date_format,Action.NOTIFICATION_DATE_FORMAT,settings.notificationDatePattern)
            notificationActionState()
            subheading(R.string.settings_setup_battery);surface()
            preference(R.string.background_reliability,Action.BATTERY,s(R.string.html_port_battery_summary))
            preference(R.string.recovery_notification,Action.NOTIFICATIONS,s(R.string.html_port_notification_summary))
            toggle(R.string.background_suggestion,settings.backgroundSuggestion,R.string.html_port_suggestion_body) { _,value -> settings.backgroundSuggestion=value;localChanged("") }
            row(R.string.always_on_guide,Action.GUIDE)

            section(R.string.quick_access);surface()
            toggle(R.string.tile_enabled,settings.tileEnabled) { control,value ->
                try {
                    ui.activity.packageManager.setComponentEnabledSetting(ComponentName(ui.activity,ClipboardTileService::class.java),
                        if(value)PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                        PackageManager.DONT_KILL_APP)
                    settings.tileEnabled=value
                    enabled(tileAdd.view,value);tileAdd.summary.text=s(if(value)R.string.html_port_tile_add_summary else R.string.html_port_tile_disabled_summary)
                    localChanged("")
                } catch (_:Exception) {
                    updating=true;control.isChecked=settings.tileEnabled;updating=false;localChanged("TILE_CHANGE_FAILED")
                }
            }
            tileAdd=preference(R.string.add_tile_menu,Action.TILE_ADD,available=settings.tileEnabled)
            // Each opens its own page of choices; what the tile opens and what Quick copy does after a pick are on the first.
            quickCopy=preference(R.string.quick_copy,Action.QUICK_COPY)
            widget=preference(R.string.widget_shows,Action.WIDGET)

            // What happens when a text is copied from the app, and how a saved text is shown.
            section(R.string.settings_copying_viewing);surface()
            toggle(R.string.return_after_copy,settings.returnAfterCopy,R.string.return_body) { _,value -> settings.returnAfterCopy=value;localChanged("") }
            join=preference(R.string.join_items,Action.JOIN)
            copyParts=preference(R.string.copy_parts,Action.COPY_PARTS)
            toggle(R.string.qr_code,settings.qrCode,R.string.qr_code_body) { _,value -> settings.qrCode=value;localChanged("") }

            section(R.string.privacy);surface()
            if(Build.VERSION.SDK_INT>=31)preference(R.string.clipboard_access_notices,Action.CLIPBOARD_ACCESS_NOTICES,s(R.string.clipboard_access_notices_summary))
            excluded=preference(R.string.skip_apps,Action.EXCLUDED,available=client.connected())
            subheading(R.string.settings_sensitive_text);surface()
            sensitiveSkip=toggle(R.string.skip_sensitive,!latest.getBoolean("captureSensitive",DEFAULT_CAPTURE_SENSITIVE),R.string.skip_sensitive_body) { _,value ->
                // Turning skipping on deletes the sensitive text already saved, pinned and filed items too: that is asked first.
                if(value) { sensitiveState();action(Action.SENSITIVE_SKIP) } else saveSensitive(capture=true)
            }.first
            sensitiveAuto=toggle(R.string.auto_delete_sensitive,latest.getBoolean("autoDeleteSensitive",DEFAULT_AUTO_DELETE_SENSITIVE),R.string.auto_delete_sensitive_body) { _,value ->
                if(value)saveSensitive(auto=true)
                else { sensitiveState();action(Action.SENSITIVE_INDEFINITE) }
            }.first
            sensitiveDuration=preference(R.string.sensitive_delete_after,Action.SENSITIVE_DURATION)
            toggle(R.string.hide_sensitive,settings.hideSensitive,R.string.hide_sensitive_body) { _,value -> settings.hideSensitive=value;previewState();localChanged("") }
            sensitivePreview=FrameLayout(ui.activity).apply {
                background=ui.shape(ui.color(R.color.secondary_surface),14);importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES
                descendantFocusability=ViewGroup.FOCUS_BLOCK_DESCENDANTS;isClickable=false;isLongClickable=false
            }
            box.addView(sensitivePreview,LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=ui.dp(16) });box.attach(sensitivePreview)
            previewState()
            toggle(R.string.exclude_sensitive_search,settings.excludeSensitiveSearch,R.string.exclude_sensitive_search_body) { _,value -> settings.excludeSensitiveSearch=value;localChanged("") }
            subheading(R.string.settings_screen_access);surface()
            toggle(R.string.block_screenshots,!settings.allowScreenshots,R.string.block_screenshots_body) { _,value -> settings.allowScreenshots=!value;localChanged("") }
            if(Build.VERSION.SDK_INT>=33)toggle(R.string.hide_recents,settings.hideRecents,R.string.html_port_recents_body) { _,value -> settings.hideRecents=value;localChanged("") }
            else explain(s(R.string.recents_legacy))
            // The switch shows what is in force; the change itself happens only after the phone's unlock.
            appLock=toggle(R.string.app_lock,AppLock.enabled(ui.activity,settings),R.string.app_lock_body) { control,_ ->
                updating=true;control.isChecked=AppLock.enabled(ui.activity,settings);updating=false;action(Action.APP_LOCK)
            }.first.apply { tag=Action.APP_LOCK.name }
            lockAfter=preference(R.string.lock_after,Action.LOCK_AFTER)
            ui.note(content,s(R.string.privacy_mandatory))

            // "Appearance" is the row for light and dark; the section it stands in has a name of its own.
            section(R.string.settings_display);surface()
            appearance=preference(R.string.appearance,Action.APPEARANCE)
            motion=preference(R.string.html_port_motion_preference,Action.MOTION)
            imageSize=preference(R.string.custom_image_size,Action.IMAGE_SIZE)
            subheading(R.string.html_port_welcome_heading);surface()
            welcome=preference(R.string.html_port_welcome_frequency,Action.WELCOME_FREQUENCY)
            row(R.string.show_welcome,Action.WELCOME)

            section(R.string.about);surface()
            box.addView(ui.brandIdentity().apply { setPadding(0,ui.dp(12),0,ui.dp(4)) })
            explain(ui.activity.getString(R.string.version_license,BuildConfig.VERSION_NAME)).setPadding(0,ui.dp(4),0,ui.dp(12))
            row(R.string.github_updates,Action.UPDATES)
            row(R.string.source_code,Action.SOURCE);row(R.string.licenses,Action.LICENSES);row(R.string.support_project,Action.SUPPORT)
        }
        val update:(Bundle)->Unit={ new ->
            latest=new
            sensitiveState()
            val connected=client.connected()
            val state=client.situation(new)
            // Green while it works, red for a fault, an empty ring for a stop or a step the owner chose.
            recorderLabel.text=RecorderWords.name(ui.activity,state);recorderLabel.setTextColor(if(state.working)ui.muted else ui.ink)
            recorderDot.background=if(state.working)ui.shape(ui.accent,4) else if(state.fault)ui.shape(ui.color(R.color.danger),4) else ui.shape(android.graphics.Color.TRANSPARENT,4,ui.muted)
            recorderNote.text=RecorderWords.meaning(ui.activity,state);recorderNote.visibility=if(state.working)View.GONE else View.VISIBLE
            // Without the recorder nothing is paused or running: the switch shows off, not a leftover "on".
            updating=true;paused.isChecked=connected && new.getBoolean("paused");updating=false
            enabled(paused,connected && !pauseSaving);enabled(duplicate.view,connected);enabled(limit.view,connected)
            enabled(age.view,connected);enabled(storage.view,connected);enabled(excluded.view,connected)
            offlineNotice.visibility=if(connected)View.GONE else View.VISIBLE
            // While paused the switch right below is the way to resume: a button beside it would be the same control twice.
            val way=if(state==app.klipino.core.Situation.PAUSED)null else RecorderWords.action(ui.activity,state)
            start.visibility=if(way==null)View.GONE else View.VISIBLE;stop.visibility=if(connected)View.VISIBLE else View.GONE
            start.text=way.orEmpty()
            // Before the first connection nothing is saved yet, and the recorder will start with these values: they are known, so they are shown.
            val first=if(app.klipino.client.PrivateHistory.hasHistory(ui.activity))null else Snapshot()
            val mode=if(new.containsKey("duplicateMode"))new.getInt("duplicateMode") else first?.duplicateMode?.value
            duplicate.summary.text=s(if(mode==null)R.string.not_confirmed
                else if(mode==DuplicateMode.CONSECUTIVE_ONLY.value)R.string.duplicates_consecutive else R.string.duplicates_unique)
            val most=if(new.containsKey("limit"))new.getInt("limit") else first?.limit
            limit.summary.text=if(most==null)s(R.string.not_confirmed)
                else if(most>=UNLIMITED)s(R.string.limit_unlimited) else ui.activity.getString(R.string.audit_limit_summary,most)
            age.summary.text=(if(new.containsKey("maxAgeDays"))new.getInt("maxAgeDays") else first?.maxAgeDays)?.let { ageLabel(ui.activity,it) } ?: s(R.string.not_confirmed)
            storage.summary.text=(if(new.containsKey("storageMb"))new.getInt("storageMb") else first?.storageMb)?.let { mb ->
                // Pinned and filed items are kept past the limit; when they alone take more, the limit says so.
                storageLabel(ui.activity,mb)+if(new.getLong("protectedBytes")>budgetBytes(mb))"\n"+s(R.string.protect_storage_over) else ""
            } ?: s(R.string.not_confirmed)
            val skipped=new.getStringArray("excludedApps")?.size ?: first?.excludedApps?.size
            // Copies skipped because the phone did not say which app made them: how many, never what.
            val unknown=new.getLong("unknownSourceSkipped").coerceIn(0,Int.MAX_VALUE.toLong()).toInt()
            excluded.summary.text=if(skipped==null)s(R.string.not_confirmed) else if(skipped==0)s(R.string.skip_apps_none)
                else ui.activity.resources.getQuantityString(R.plurals.apps_count,skipped,skipped)+
                    (if(unknown>0)" · "+ui.activity.resources.getQuantityString(R.plurals.skip_apps_unknown_count,unknown,unknown) else "")
            cleanState()
            images.summary.text=app.klipino.client.ImageStore.limit(ui.activity).let { if(it==0)s(R.string.images_off) else ui.activity.getString(R.string.images_last,it) }
            appearance.summary.text=s(when(settings.appearance) { "light"->R.string.light;"dark"->R.string.dark;else->R.string.system })
            motion.summary.text=s(if(settings.motion)R.string.motion_system else R.string.html_port_motion_reduced)
            welcome.summary.text=s(when(settings.welcome) { "each"->R.string.welcome_each;"never"->R.string.welcome_off;else->R.string.welcome_once })
            imageQuality.summary.text=s(OptionPages.qualityLabels.getValue(app.klipino.client.ImageStore.quality(ui.activity)).first)
            imageSize.summary.text=s(OptionPages.sizeLabels[AppSettings.sizes.indexOf(settings.homeImages)])
            quickCopy.summary.text=ui.activity.getString(R.string.custom_pair,s(OptionPages.quickSizeLabels[AppSettings.quickSizes.indexOf(settings.quickSize)]),
                s(OptionPages.positionLabels[AppSettings.quickPositions.indexOf(settings.quickPosition)]).replaceFirstChar { it.lowercase() })
            val locking=AppLock.enabled(ui.activity,settings)
            updating=true;appLock.isChecked=locking;updating=false
            lockAfter.view.visibility=if(locking)View.VISIBLE else View.GONE
            lockAfter.summary.text=s(when(settings.lockAfter) { 1->R.string.lock_1;5->R.string.lock_5;else->R.string.lock_now })
            widget.summary.text=s(widgetLabels[AppSettings.widgetChoices.indexOf(settings.widgetShows)])
            join.summary.text=s(joinLabels.getValue(settings.separator))
            copyParts.summary.text=settings.copyParts.let { chosen ->
                if(chosen.isEmpty())s(R.string.setting_off) else if(chosen.size==partLabels.size)s(R.string.copy_parts_all)
                else partLabels.filterKeys { it in chosen }.values.map { s(it) }
                    .mapIndexed { index,label -> if(index==0)label else label.replaceFirstChar { it.lowercase() } }.joinToString(", ")
            }
            enabled(tileAdd.view,settings.tileEnabled);tileAdd.summary.text=s(if(settings.tileEnabled)R.string.html_port_tile_add_summary else R.string.html_port_tile_disabled_summary)
            notificationActionState()
            recoveryState()
        }
        update(status)
        return Page(view,update)
    }
}

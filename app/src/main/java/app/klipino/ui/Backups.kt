package app.klipino.ui

import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.text.InputType
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.*
import app.klipino.R
import app.klipino.client.DaemonClient
import app.klipino.client.ImageStore
import app.klipino.core.*
import java.io.OutputStream

/** What a restore's preview says of a backup's [incoming] images when [limit] images are kept and [saved] are here already. */
internal enum class ImagesNote { OFF, ALL, NEWEST, NEWEST_WITH_SAVED }
internal fun imagesNote(incoming:Int,saved:Int,limit:Int)=when {
    limit==0->ImagesNote.OFF
    limit<incoming->ImagesNote.NEWEST
    // The limit counts the images already saved too: restored ones beyond it push out the oldest, theirs or the backup's.
    limit<incoming+saved->ImagesNote.NEWEST_WITH_SAVED
    else->ImagesNote.ALL
}
/** By content, from the images saved [before] and [after] a restore: how many are new, and how many saved before the limits took away. */
internal fun imagesChanged(before:Set<String>,after:Set<String>)=(after-before).size to (before-after).size

/** What the picker says of a chosen file, shown before its password is asked: its name, its time ([time], 0 if unknown) and size (-1 if unknown). */
internal class ChosenFile(val name:String?,val time:Long,val size:Long)

/**
 * Export, encrypted backup and restore. Exports read the local encrypted history, so they work
 * without the recorder; restoring writes history and needs it. Sensitive entries go into encrypted backups while
 * Include sensitive text is on, and into an export only when the person turns that on for the one export.
 */
class Backups(
    private val activity:Activity,
    private val ui:Ui,
    private val client:DaemonClient,
    private val sheet:(Int,(LinearLayout,Dialog)->Unit)->Dialog,
    private val notify:(CharSequence)->Unit,
    private val needsRecorder:()->Unit,
) {
    companion object { const val EXPORT=81;const val RESTORE=82;const val AUTO_FOLDER=83 }
    private val main=Handler(Looper.getMainLooper())
    /** Writes the chosen file and returns how many entries and images went into it. */
    private var pendingWrite:((OutputStream)->Pair<Int,Int>)?=null
    /**
     * What a picked file holds. A backup with images stays open until they are restored or the preview is closed.
     * [inOrder]: the entries are a backup's, listed as the history stood. [colors] and [settings]: what a backup carries besides.
     */
    private class Loaded(val entries:List<ExportEntry>,val backup:BackupCodec.Opened?=null,private val source:java.io.Closeable?=null,val inOrder:Boolean=backup!=null,
                         val colors:ChipColorSet=backup?.colors ?: ChipColorSet(),val settings:BackupSettings?=backup?.settings,val exportedAt:Long=backup?.exportedAt ?: 0) {
        val images get()=backup?.imageCount ?: 0
        fun close() { try { source?.close() } catch (_:Exception) { } }
    }
    private var pendingEncrypts=false
    private var pendingFailure:(()->Unit)?=null
    private var autoChanged:()->Unit={}
    /** Told when a restore brought chip colours, so the chips are drawn again. */
    var colorsChanged:()->Unit={}
    /** Told when the report of a restore that changed the app's preferences is closed, so the screen is drawn with them. */
    var settingsChanged:()->Unit={}
    private val clock=app.klipino.client.AndroidHistoryClock(activity.applicationContext)
    // Held here: preferences keep listeners only weakly. Updates the summary when a backup finishes.
    private val autoWatch=android.content.SharedPreferences.OnSharedPreferenceChangeListener { _,key -> if(key=="last" || key=="ok" || key=="missing")autoChanged() }
    private fun s(id:Int)=activity.getString(id)
    private fun background(work:()->Unit) { Thread(work,"Klipino-backup").start() }

    private fun history(callback:(Snapshot)->Unit) {
        client.readAll { snapshot,_ -> if(snapshot==null)notify(s(R.string.history_read_failed)) else callback(snapshot) }
    }
    /** [entries] as a file holds them, sensitive deadlines in wall time. */
    private fun exported(entries:List<Entry>):List<ExportEntry> {
        val now=clock.now();val wall=System.currentTimeMillis()
        return entries.map { HistoryExport.exported(it,now,wall) }
    }
    private fun create(name:String,mime:String) {
        try {
            activity.startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType(mime).putExtra(Intent.EXTRA_TITLE,name),EXPORT)
        } catch (_:ActivityNotFoundException) { pendingFailure?.invoke();pendingWrite=null;notify(s(R.string.files_app_missing)) }
    }
    /**
     * An ordinary export of [only], or of everything. Sensitive text stays out unless it is turned on in a sheet that asks every
     * time, starting off; with no sensitive entry in scope there is nothing to ask.
     */
    fun export(format:HistoryExport.Format,only:Collection<Long>?=null) = history { snapshot ->
        val scope=HistoryExport.inScope(snapshot.entries,only,sensitive=true)
        val sensitive=scope.count { it.sensitive }
        if(scope.isEmpty()) { notify(s(R.string.export_nothing));return@history }
        fun go(include:Boolean) {
            val list=exported(if(include)scope else scope.filterNot { it.sensitive })
            val now=System.currentTimeMillis()
            pendingFailure=null;pendingEncrypts=false
            pendingWrite={ out -> HistoryExport.write(format,list,out,now);list.size to 0 }
            create(HistoryExport.fileName(format,now),format.mime)
        }
        if(sensitive==0)go(false) else confirmExport(format,scope.size-sensitive,sensitive,::go)
    }
    /** The counts of an export and the one-time switch for sensitive text. Nothing of the sensitive text itself is shown. */
    private fun confirmExport(format:HistoryExport.Format,ordinary:Int,sensitive:Int,go:(Boolean)->Unit) {
        val title=when(format) { HistoryExport.Format.TEXT->R.string.export_title_text;HistoryExport.Format.CSV->R.string.export_title_csv;HistoryExport.Format.JSON->R.string.export_title_json }
        sheet(title) { box,dialog ->
            val resources=activity.resources
            val count=ui.text("",15f);box.addView(count);box.addView(ui.space(4))
            val left=ui.text("",15f,true);box.addView(left);box.addView(ui.space(8))
            val include=Switch(activity).apply { text=s(R.string.backup_sensitive);textSize=16f;minimumHeight=ui.dp(52);isChecked=false }
            ui.styleSwitch(include);box.addView(include,LinearLayout.LayoutParams(-1,-2))
            val warning=ui.text("",14f,true).apply { setPadding(0,0,0,ui.dp(12)) };box.addView(warning)
            val actions=LinearLayout(activity).apply { gravity=Gravity.END }
            actions.addView(ui.button(s(R.string.cancel)) { dialog.dismiss() })
            val export=ui.button(s(R.string.export_selected),primary=true) { val on=include.isChecked;dialog.dismiss();go(on) }
            actions.addView(export);box.addView(ui.gaps(actions))
            fun update() {
                val on=include.isChecked;val total=ordinary+if(on)sensitive else 0
                count.text=if(total==0)s(R.string.export_all_sensitive) else resources.getQuantityString(R.plurals.export_count,total,total)
                left.text=resources.getQuantityString(if(on)R.plurals.export_sensitive_included else R.plurals.export_sensitive_excluded,sensitive,sensitive)
                warning.text=s(if(on)R.string.export_sensitive_warning_on else R.string.export_sensitive_warning)
                include.contentDescription="${include.text}. ${warning.text}"
                export.isEnabled=total>0
            }
            include.setOnCheckedChangeListener { _,_ -> update();count.announceForAccessibility("${count.text} ${left.text}") }
            update()
        }
    }
    /** A backup of [only], or of everything. Chosen entries that would all stay out (sensitive, with Include sensitive text off) are said before the password. */
    fun backup(only:Collection<Long>?=null) {
        if(only==null) { askBackup(null);return }
        val withSensitive=AppSettings(activity).backupSensitive
        history { snapshot ->
            val chosen=HistoryExport.inScope(snapshot.entries,only,withSensitive)
            when {
                chosen.isNotEmpty()->askBackup(only)
                HistoryExport.inScope(snapshot.entries,only,true).isNotEmpty()->notify(s(R.string.backup_only_sensitive))
                else->notify(s(R.string.export_nothing))
            }
        }
    }
    private fun askBackup(only:Collection<Long>?) = password(confirm=true) { secret ->
        // A backup of chosen entries holds just those; a full one takes the saved images and the settings along.
        val app=activity.applicationContext
        val withSensitive=AppSettings(app).backupSensitive
        history { snapshot ->
            val chosen=HistoryExport.inScope(snapshot.entries,only,withSensitive)
            if(chosen.isEmpty() && !(only==null && AutoBackup.images(app).isNotEmpty())) { secret.fill('\u0000');notify(s(R.string.export_nothing));return@history }
            val list=exported(chosen)
            val now=System.currentTimeMillis()
            pendingFailure={ secret.fill('\u0000') };pendingEncrypts=true
            // The images are listed when the file is written, not before the file picker: one copied again meanwhile has a new name.
            pendingWrite={ out -> try {
                val folders=list.mapNotNull { it.folder }
                list.size to BackupCodec.encrypt(list,secret,out,now,images=if(only==null)AutoBackup.images(app).map { it.second } else emptyList(),
                    colors=ChipColorStore(app).forBackup(folders),settings=if(only==null)SettingsBackup.collect(app,snapshot,folders.distinct()) else null)
            } finally { secret.fill('\u0000') } }
            create(BackupCodec.fileName(now),BackupCodec.MIME)
        }
    }
    fun restore() {
        if(!client.connected()) { needsRecorder();return }
        try {
            activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"),RESTORE)
        } catch (_:ActivityNotFoundException) { notify(s(R.string.files_app_missing)) }
    }

    /** Handles a file picker result. Returns false for other requests. */
    fun onResult(request:Int,result:Int,data:Intent?):Boolean {
        if(request !in setOf(EXPORT,RESTORE,AUTO_FOLDER))return false
        val uri=data?.data
        if(result!=Activity.RESULT_OK || uri==null) { pendingFailure?.invoke();pendingWrite=null;pendingFailure=null;return true }
        when(request) {
            EXPORT->write(uri)
            RESTORE->read(uri)
            // The folder is kept only once the password is set too: a setup closed before that leaves no access behind.
            AUTO_FOLDER->password(confirm=true) { secret ->
                val app=activity.applicationContext
                // Turned on now, automatic backups follow Include sensitive text as it stands, never a default that changes with them.
                AppSettings(app).let { if(!it.backupSensitiveChosen)it.backupSensitive=it.backupSensitive }
                background {
                    val ok=try { AutoBackup.enable(app,uri,secret) } finally { secret.fill('\u0000') }
                    main.post { notify(s(if(ok)R.string.auto_backup_on else R.string.backup_failed));autoChanged() }
                }
            }
        }
        return true
    }
    private fun write(uri:Uri) {
        val resolver=activity.contentResolver
        val work=pendingWrite ?: run {
            // The screen was rebuilt while the file picker was open, so what was to be written is gone. Do not leave the new, empty file behind.
            background { try { if(resolver.openFileDescriptor(uri,"r")?.use { it.statSize }==0L)DocumentsContract.deleteDocument(resolver,uri) } catch (_:Exception) { } }
            notify(s(R.string.try_again));return
        }
        pendingWrite=null;pendingFailure=null
        // Turning the password into a key takes a moment on slower phones.
        if(pendingEncrypts)working(s(R.string.backup_encrypting))
        background {
            val done=try { resolver.openOutputStream(uri,"wt")!!.use(work) } catch (_:Exception) {
                try { DocumentsContract.deleteDocument(resolver,uri) } catch (_:Exception) { }
                null
            }
            main.post { notify(if(done==null)s(R.string.export_failed) else counted(R.plurals.exported,done.first,R.plurals.exported_images,done.second)) }
        }
    }
    private fun read(uri:Uri) {
        val resolver=activity.contentResolver
        background {
            val header=try { resolver.openInputStream(uri)!!.use { input ->
                ByteArray(4).let { bytes -> var n=0;while(n<4) { val r=input.read(bytes,n,4-n);if(r<0)break;n+=r };bytes.copyOf(n) }
            } } catch (_:Exception) { null }
            val (name,size)=try { resolver.query(uri,arrayOf(android.provider.OpenableColumns.DISPLAY_NAME,android.provider.OpenableColumns.SIZE),null,null,null)?.use {
                if(it.moveToFirst())it.getString(0) to (if(it.isNull(1))-1L else it.getLong(1)) else null } } catch (_:Exception) { null } ?: (null to -1L)
            // The time the provider gives, else the one in a name this app gave the file.
            val modified=try { resolver.query(uri,arrayOf(DocumentsContract.Document.COLUMN_LAST_MODIFIED),null,null,null)?.use { if(it.moveToFirst() && !it.isNull(0))it.getLong(0) else 0L } }
                catch (_:Exception) { null } ?: 0L
            val file=ChosenFile(name,modified.takeIf { it>0 } ?: name?.let { HistoryExport.timeInName(it) } ?: 0L,size)
            main.post {
                when {
                    header==null->notify(s(R.string.restore_failed))
                    // The password is tried while its sheet is open. A wrong one is said under the field and can be typed again: the file stays chosen.
                    BackupCodec.isBackup(header)->password(confirm=false,file=file,verify={ secret,answer ->
                        load(file,{
                            val input=resolver.openInputStream(uri)!!
                            try {
                                val backup=BackupCodec.open(input,secret)
                                if(backup.imageCount>0)Loaded(backup.entries,backup,input) else { input.close()
                                    Loaded(backup.entries,inOrder=true,colors=backup.colors,settings=backup.settings,exportedAt=backup.exportedAt) }
                            } catch (error:Throwable) { try { input.close() } catch (_:Exception) { };throw error }
                        },{ secret.fill('\u0000') },answer)
                    }) { }
                    else->load(file,{ Loaded(resolver.openInputStream(uri)!!.use { HistoryExport.readAny(it) }) })
                }
            }
        }
    }
    /** The name of [file], then its time and size, as far as they are known. */
    private fun describe(box:LinearLayout,file:ChosenFile) {
        if(!file.name.isNullOrBlank())ui.paragraph(box,file.name,strong=true)
        val details=listOfNotNull(file.time.takeIf { it>0 }?.let { DateUtils.formatDateTime(activity,it,DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME) },
            file.size.takeIf { it>=0 }?.let { android.text.format.Formatter.formatShortFileSize(activity,it) })
        if(details.isNotEmpty())ui.paragraph(box,details.joinToString(" · "))
    }
    /** "Restored 3 items · 2 images", or either half alone. */
    private fun counted(items:Int,count:Int,imagesOnly:Int,images:Int):String {
        val resources=activity.resources
        return when {
            images<=0->resources.getQuantityString(items,count,count)
            count<=0->resources.getQuantityString(imagesOnly,images,images)
            else->resources.getQuantityString(items,count,count)+" · "+resources.getQuantityString(R.plurals.images_count,images,images)
        }
    }
    /**
     * [answer] tells the password sheet how its password did: what is wrong with it, or null once the sheet can close.
     * It returns false when the person has closed the sheet in the meantime and no longer wants the file.
     */
    private fun load(file:ChosenFile,decode:()->Loaded,done:()->Unit={},answer:((String?)->Boolean)?=null) {
        background {
            // A wrong, very large file can exhaust memory while it is parsed; that is a failed restore, not a crash.
            val outcome=try { Result.success(decode()) } catch (error:Exception) { Result.failure(error) }
                catch (error:OutOfMemoryError) { Result.failure(error) } finally { done() }
            // Read here, away from the screen: the preview counts the images already saved against the limit.
            val saved=if((outcome.getOrNull()?.images ?: 0)>0) try { ImageStore.list(activity.applicationContext).size } catch (_:Exception) { 0 } else 0
            main.post {
                val loaded=outcome.getOrNull()
                if(answer!=null) {
                    val wrong=loaded==null && (outcome.exceptionOrNull() as? BackupException)?.reason=="WRONG_PASSWORD_OR_DAMAGED"
                    if(wrong) { answer(s(R.string.restore_wrong_password));return@post }
                    if(!answer(null)) { loaded?.close();return@post }
                }
                when {
                    loaded==null->notify(s(when((outcome.exceptionOrNull() as? BackupException)?.reason) {
                        "WRONG_PASSWORD_OR_DAMAGED"->R.string.restore_wrong_password
                        "NOT_AN_EXPORT","NOT_A_BACKUP","UNSUPPORTED_VERSION"->R.string.restore_unknown_file
                        else->R.string.restore_failed
                    }))
                    loaded.entries.isEmpty() && loaded.images==0 && loaded.settings==null-> { loaded.close();notify(s(R.string.export_nothing)) }
                    activity.isFinishing || activity.isDestroyed-> { loaded.close();working(null) }
                    else->preview(file,loaded,saved)
                }
            }
        }
    }
    /** The history's "Delete after" in days, as the screen last heard it; 0 when it never deletes by age. */
    var maxAgeDays:()->Int={ 0 }
    /** Shows that slow work is under way until its result is announced; null takes the notice away. */
    var working:(CharSequence?)->Unit={ }
    /** Nothing is added until the user has seen what the file holds and agreed. Sensitive text is counted there, never shown. */
    private fun preview(file:ChosenFile,loaded:Loaded,saved:Int) {
        working(null)
        val list=loaded.entries
        val resources=activity.resources
        var restoring=false
        sheet(R.string.restore_preview_title) { box,dialog ->
            describe(box,file)
            // What the file holds, as one short list. Pins and folders say how its entries are organised; they are not added to the texts.
            fun count(id:Int,n:Int)=if(n>0)resources.getQuantityString(id,n,n) else null
            val sensitive=list.count { it.sensitive }
            val kept=imageLimitForRestore(ImageStore.limit(activity),loaded.settings?.imageLimit?.takeIf { it in ImageStore.LIMITS },saved,loaded.images)
            val images=if(loaded.images==0)null else when(imagesNote(loaded.images,saved,kept)) {
                ImagesNote.OFF->s(R.string.restore_preview_images_off)
                ImagesNote.NEWEST->activity.getString(R.string.restore_preview_images_kept,loaded.images,kept)
                ImagesNote.NEWEST_WITH_SAVED->resources.getQuantityString(R.plurals.restore_preview_images_kept_saved,loaded.images,loaded.images,kept)
                ImagesNote.ALL->resources.getQuantityString(R.plurals.images_count,loaded.images,loaded.images)
            }
            ui.paragraph(box,listOfNotNull(count(R.plurals.restore_summary_texts,list.size-sensitive),count(R.plurals.restore_summary_sensitive,sensitive),images,
                count(R.plurals.restore_summary_folders,list.mapNotNullTo(HashSet()) { it.folder?.let(::foldCase) }.size),
                count(R.plurals.restore_summary_pinned,list.count { it.pinned }),if(loaded.settings!=null)s(R.string.restore_summary_settings) else null).joinToString("\n"))
            if(list.isNotEmpty()) {
                val seen=HashSet<String>()
                val repeats=loaded.inOrder && list.any { !seen.add(it.text) }
                ui.paragraph(box,s(if(repeats)R.string.restore_summary_repeats else R.string.restore_summary_duplicates))
            }
            // "Delete after" applies to restored items too: say so before anything is done, not after.
            val days=maxAgeDays()
            val old=if(days<=0)0 else (System.currentTimeMillis()-days*86_400_000L).let { cutoff -> list.count { !it.pinned && it.folder.isNullOrBlank() && it.timestamp in 1 until cutoff } }
            if(old>0)ui.paragraph(box,resources.getQuantityString(R.plurals.restore_preview_old,old,old,ageLabel(activity,days)))
            val plain=list.filterNot { it.sensitive }
            val shown=plain.take(3)
            for(entry in shown) {
                val line=(entry.title?.let { "$it · " }?:"")+entry.text.trim().replace(Regex("\\s+")," ").take(200)
                box.addView(ui.text(line,14f).apply {
                    maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END
                    background=ui.shape(ui.color(R.color.secondary_surface),12);setPadding(ui.dp(14),ui.dp(10),ui.dp(14),ui.dp(10))
                },LinearLayout.LayoutParams(-1,-2).apply { bottomMargin=ui.dp(6) })
            }
            val more=plain.size-shown.size
            if(more>0)box.addView(ui.text(resources.getQuantityString(R.plurals.restore_preview_more,more,more),14f,true))
            box.addView(ui.space(12))
            val actions=LinearLayout(activity).apply { gravity=Gravity.END }
            actions.addView(ui.button(s(R.string.cancel)) { dialog.dismiss() })
            actions.addView(ui.button(s(R.string.restore_now),primary=true) {
                // Text and the recorder's settings are written by the recorder; images are not, so a file of images alone needs no recorder.
                if((list.isNotEmpty() || loaded.settings?.history!=null) && !client.connected()) { dialog.dismiss();needsRecorder();return@button }
                restoring=true;dialog.dismiss()
                if(loaded.images>0 || loaded.settings!=null)working(s(R.string.restoring))
                bringBack(loaded)
            })
            box.addView(ui.gaps(actions))
            // Closed any other way (Cancel, Back, a tap outside), the file is let go.
            box.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view:View) {}
                override fun onViewDetachedFromWindow(view:View) { if(!restoring)loaded.close() }
            })
        }
    }
    /**
     * The app's own settings first, so the image limit is in place before images come in; then the images, the entries and the
     * recorder's settings, which keep this phone's protections and every limit that would delete something; then one report.
     */
    private fun bringBack(loaded:Loaded) {
        val app=activity.applicationContext
        val list=loaded.entries
        background {
            val local=loaded.settings?.let { try { SettingsBackup.restoreLocal(app,it,loaded.images) } catch (_:Exception) { null } }
            main.post { restoreImages(loaded) { images,gone,damaged ->
                // A restore brings the colours of its chips. One that fails brings nothing.
                fun colors() { if(!loaded.colors.isEmpty) { ChipColorStore(activity).restore(loaded.colors);colorsChanged() } }
                fun part(id:Int,count:Int)=if(count>0)activity.resources.getQuantityString(id,count,count) else null
                fun settingsThen(counts:String,raised:Int=0) {
                    colors()
                    val history=loaded.settings?.history
                    if(history==null) { report(counts,loaded.settings,local,null,raised=raised);return }
                    // Check the images that actually survived the restore, including older pictures already here.
                    val current=maxAgeDays()
                    background {
                        val days=try { imageSafeAge(current,history.maxAgeDays,ImageStore.list(app).lastOrNull()?.time,System.currentTimeMillis()) }
                            catch (_:Exception) { current }
                        main.post { client.restoreSettings(history.copy(maxAgeDays=days)) {
                            report(counts,loaded.settings,local,it,raised=raised,keptImageAge=days!=history.maxAgeDays)
                        } }
                    }
                }
                // The text was checked in full before the preview. Images after a damaged spot are missing, and that is said.
                if(list.isEmpty())settingsThen(if(damaged)s(R.string.restore_images_damaged) else if(images>0 || gone>0)listOfNotNull(
                    if(images>0)counted(R.plurals.restored,0,R.plurals.restored_images,images) else null,part(R.plurals.restore_removed_images,gone)).joinToString(" · ")
                    else if(loaded.settings!=null)s(R.string.restore_settings_done) else s(R.string.restore_nothing_new))
                // A backup lists the history as it stood, rearranged entries included, so it comes back in that order.
                // Exports, ours and other apps', go by time: some list the oldest first.
                else client.importEntries(HistoryExport.importItems(list,System.currentTimeMillis(),loaded.exportedAt),inOrder=loaded.inOrder) { response ->
                    // Entries that could not be added leave the images and the app's settings already restored: those are said too.
                    if(!response.getBoolean("ok")) report(listOfNotNull(s(when(response.getString("issue")) { "HISTORY_STORAGE_FULL"->R.string.restore_pinned_full
                            "IMPORT_TOO_LARGE"->R.string.restore_no_room;else->R.string.restore_failed }),
                        if(images>0)counted(R.plurals.restored,0,R.plurals.restored_images,images) else null,part(R.plurals.restore_removed_images,gone)).joinToString(" · "),
                        loaded.settings,local,null,failed=true)
                    else {
                        // A recorder from before "removed" was reported leaves it out: 0.
                        val added=response.getInt("added");val merged=response.getInt("merged");val skipped=response.getInt("skipped");val removed=response.getInt("removed")
                        val expired=response.getInt("expired");val refused=response.getInt("refused")
                        val unchanged=removed==0 && gone==0 && expired==0 && refused==0
                        // A restore with more items than the limit raises it rather than leave some out, and says so.
                        val raised=if(response.getBoolean("limitRaised"))response.getInt("limit") else 0
                        // Items the age or storage limit turned away are counted apart, so the number restored is what is really there.
                        // Saved items and images the limits removed to make room are said too: nothing leaves without a word.
                        val counts=when {
                            added==0 && images==0 && skipped==0 && unchanged->s(R.string.restore_nothing_new)
                            added==0 && images==0 && merged==0 && unchanged->s(R.string.restore_all_skipped)
                            else->listOfNotNull(if(added>0 || images>0)counted(R.plurals.restored,added,R.plurals.restored_images,images) else null,
                                part(R.plurals.already_saved,merged),part(R.plurals.restore_skipped,skipped),part(R.plurals.restore_expired,expired),
                                if(refused>0)activity.resources.getQuantityString(R.plurals.restore_refused,refused,refused,s(R.string.skip_sensitive)) else null,
                                part(R.plurals.restore_removed,removed),part(R.plurals.restore_removed_images,gone)).joinToString(" · ")
                        }
                        val changed=if(response.getBoolean("keptRepeats"))s(R.string.restore_kept_repeats) else null
                        val warning=if(damaged)s(R.string.restore_images_damaged) else null
                        settingsThen(listOfNotNull(counts,warning,changed).joinToString("\n"),raised)
                    }
                }
            } }
        }
    }
    /**
     * Says how a restore went: the counts alone, or for a backup with settings also what stayed as it was on this phone and what
     * needs the person. Closing a report of changed preferences draws the screen again with them.
     */
    private fun report(counts:String,settings:BackupSettings?,local:SettingsBackup.Local?,recorder:Bundle?,failed:Boolean=false,raised:Int=0,keptImageAge:Boolean=false) {
        working(null)
        // A limit raised by the restore, as the backup's own settings then left it.
        val limit=recorder?.takeIf { it.getBoolean("ok") && it.containsKey("limit") }?.getInt("limit") ?: raised
        val raisedLine=if(raised==0)null else if(limit==UNLIMITED)s(R.string.restore_limit_unlimited) else activity.getString(R.string.restore_limit_raised,limit)
        if(settings==null) { notify(listOfNotNull(counts,raisedLine).joinToString("\n"));return }
        val resources=activity.resources
        val lines=arrayListOf(counts)
        if(raisedLine!=null)lines+=raisedLine
        lines+=s(when {
            local==null->R.string.restore_settings_failed
            failed->R.string.restore_settings_app_only
            settings.history!=null && recorder?.getBoolean("ok")!=true->R.string.restore_settings_failed
            else->R.string.restore_settings_done
        })
        val kept=(recorder?.getStringArrayList("kept").orEmpty()+local?.kept.orEmpty()).map { key -> s(when(key) {
            HistorySettings.KEPT_SKIP->R.string.skip_sensitive
            HistorySettings.KEPT_AUTO_DELETE->R.string.auto_delete_sensitive
            HistorySettings.KEPT_DUPLICATES->R.string.duplicate_handling
            "app_lock"->R.string.app_lock
            "allow_screenshots"->R.string.block_screenshots
            "hide_recents"->R.string.hide_recents
            "hide_sensitive"->R.string.hide_sensitive
            "exclude_sensitive_search"->R.string.exclude_sensitive_search
            "lock_after"->R.string.lock_after
            else->R.string.restore_name_backup_sensitive_off
        }) }
        if(kept.isNotEmpty())lines+=activity.getString(R.string.restore_kept,kept.joinToString(", "))
        val limits=listOfNotNull(if(recorder?.getBoolean("keptLimit")==true)s(R.string.history_limit) else null,
            if(keptImageAge || recorder?.getBoolean("keptAge")==true)s(R.string.delete_after) else null,
            if(recorder?.getBoolean("keptStorage")==true)s(R.string.storage_limit) else null,
            if(local?.keptImageLimit==true)s(R.string.restore_name_image_limit) else null,
            if(recorder?.getBoolean("keptSkipOff")==true)s(R.string.restore_name_skip_off) else null,
            if(recorder?.getBoolean("keptAutoDeleteOff")==true)s(R.string.restore_name_auto_delete_off) else null)
        if(limits.isNotEmpty())lines+=activity.getString(R.string.restore_kept_limits,limits.joinToString(", "))
        if(local?.lockNeedsScreenLock==true)lines+=s(R.string.restore_lock_needs_screen_lock)
        local?.appsMissing?.takeIf { it>0 }?.let { lines+=resources.getQuantityString(R.plurals.restore_apps_missing,it,it) }
        if(local?.autoBackup==true && !AutoBackup.enabled(activity))lines+=s(R.string.restore_auto_backup_again)
        if(local?.alertsBlocked==true)lines+=s(R.string.restore_alerts_blocked)
        if(activity.isFinishing || activity.isDestroyed)return
        sheet(R.string.restore_done_title) { box,dialog ->
            lines.forEach { ui.paragraph(box,it) }
            box.addView(ui.foot(ui.button(s(R.string.ok)) { dialog.dismiss() }))
            if(local?.changed==true)box.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(view:View) {}
                override fun onViewDetachedFromWindow(view:View) { if(!activity.isChangingConfigurations && !activity.isFinishing && !activity.isDestroyed)settingsChanged() }
            })
        }
    }
    /**
     * Streams the backup's images into the image store, then reports how many are new here, how many saved before
     * the limit removed to make room, and whether the file broke off.
     */
    private fun restoreImages(loaded:Loaded,done:(Int,Int,Boolean)->Unit) {
        val backup=loaded.backup
        if(backup==null || ImageStore.limit(activity)==0) { loaded.close();done(0,0,false);return }
        val app=activity.applicationContext
        background {
            // Counted by content: one already here, or dropped again by the limit, is not "restored".
            fun contents()=ImageStore.list(app).mapNotNullTo(HashSet()) { it.name.split('-',limit=3).getOrNull(1) }
            val before=contents();var damaged=false
            try {
                val now=System.currentTimeMillis()
                backup.images { time,bytes -> ImageStore.add(app,bytes,time.takeIf { it in 1..now } ?: now) }
            } catch (_:Exception) { damaged=true } finally { loaded.close() }
            val (saved,gone)=imagesChanged(before,contents())
            main.post { done(saved,gone,damaged) }
        }
    }

    /**
     * Asks for a password and hands it to [done]. A password that can be wrong goes to [verify] instead, while the sheet
     * stays open: [verify] answers with what is wrong, or with null when the sheet can close.
     * The password of a chosen [file] is asked under the file's name, time and size, with a way to choose another one.
     */
    private fun password(confirm:Boolean,file:ChosenFile?=null,verify:((CharArray,(String?)->Boolean)->Unit)?=null,done:(CharArray)->Unit) {
        sheet(if(confirm)R.string.backup_password_title else R.string.restore_password_title) { box,dialog ->
            if(file!=null) {
                describe(box,file)
                ui.actionRow(box,s(R.string.restore_choose_other),R.drawable.ic_folder) { dialog.dismiss();restore() }
                box.addView(ui.space(12))
            }
            ui.paragraph(box,s(if(confirm)R.string.backup_password_body else R.string.restore_password_body))
            fun field(hint:Int)=EditText(activity).apply {
                this.hint=s(hint);isSingleLine=true;textSize=17f;setTextColor(ui.ink);setHintTextColor(ui.muted);isSaveEnabled=false
                inputType=InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                // A password field switches to a typewriter face by itself; the hint reads like every other field.
                typeface=android.graphics.Typeface.DEFAULT
                importantForAutofill=View.IMPORTANT_FOR_AUTOFILL_NO
                background=ui.field();setPadding(ui.dp(16),ui.dp(14),ui.dp(16),ui.dp(14))
            }
            val first=field(R.string.password);box.addView(first,LinearLayout.LayoutParams(-1,-2))
            val firstNote=ui.fieldNote(first);box.addView(firstNote)
            val second=if(confirm)field(R.string.password_again).also { box.addView(ui.space(12));box.addView(it,LinearLayout.LayoutParams(-1,-2)) } else null
            val secondNote=second?.let { ui.fieldNote(it).also { note -> box.addView(note) } }
            box.addView(ui.space(12))
            val actions=LinearLayout(activity).apply { gravity=Gravity.END }
            actions.addView(ui.button(s(R.string.cancel)) { dialog.dismiss() })
            lateinit var go:Button
            go=ui.button(s(R.string.continue_action),primary=true) {
                val typed=first.text
                if(confirm && typed.length<BackupCodec.MIN_PASSWORD_LENGTH) { ui.fault(firstNote,first,s(R.string.password_short));return@button }
                if(typed.isEmpty()) { first.requestFocus();return@button }
                if(second!=null && secondNote!=null && second.text.toString()!=typed.toString()) { ui.fault(secondNote,second,s(R.string.password_mismatch));return@button }
                val secret=CharArray(typed.length).also { android.text.TextUtils.getChars(typed,0,typed.length,it,0) }
                if(verify==null) { first.text.clear();second?.text?.clear();dialog.dismiss();done(secret);return@button }
                // Turning the password into a key takes a moment on slower phones: the line under the field says what is going on.
                // The field stays as it is, so the keyboard does not leave and come back.
                go.isEnabled=false;ui.fault(firstNote,first,null)
                firstNote.text=s(R.string.restore_opening);firstNote.visibility=View.VISIBLE;firstNote.announceForAccessibility(firstNote.text)
                verify(secret) { problem ->
                    if(!dialog.isShowing)return@verify false
                    go.isEnabled=true
                    if(problem==null) { first.text.clear();dialog.dismiss() }
                    else { ui.fault(firstNote,first,problem);first.selectAll() }
                    true
                }
            }
            actions.addView(go)
            box.addView(ui.gaps(actions))
            first.post { first.requestFocus() }
        }
    }

    /** The Backup & export page: the encrypted backup and its restore first, with the backup's preferences, then the readable exports. */
    fun page(pages:DetailPages,back:()->Unit):View = pages.page(s(R.string.backup_export),back) { content,_ ->
        lateinit var box:Ui.Group
        fun switch(label:Int,body:String,checked:Boolean):Pair<Switch,TextView> {
            val control=Switch(activity).apply { text=s(label);textSize=16f;ui.switchRoom(this,true);isChecked=checked }
            ui.styleSwitch(control);box.addView(control,LinearLayout.LayoutParams(-1,-2));box.row(control)
            val text=ui.text(body,14f,true).apply { setPadding(0,0,0,ui.dp(12)) };box.addView(text,LinearLayout.LayoutParams(-1,-2));ui.switchNote(control,text);box.attach(text)
            control.contentDescription="${control.text}. $body"
            return control to text
        }
        val settings=AppSettings(activity)
        // The two things to do with a backup on one surface, what goes into one on the next.
        ui.sectionHeading(content,s(R.string.backup_heading));box=ui.group(content)
        ui.preferenceRow(box,s(R.string.backup_create),s(R.string.backup_create_summary)) { backup() }
        ui.preferenceRow(box,s(R.string.restore),s(R.string.restore_summary)) { restore() }
        content.addView(ui.space(12));box=ui.group(content)
        if(ImageStore.limit(activity)>0)switch(R.string.backup_images,s(R.string.backup_images_body),settings.backupImages).first
            .setOnCheckedChangeListener { _,value -> settings.backupImages=value }
        var updating=false
        val sensitive=switch(R.string.backup_sensitive,s(R.string.backup_sensitive_body),settings.backupSensitive).first
        sensitive.setOnCheckedChangeListener { _,value -> if(!updating)settings.backupSensitive=value }
        val (auto,autoBody)=switch(R.string.auto_backup,"",false)
        val refresh:()->Unit={
            updating=true;auto.isChecked=AutoBackup.enabled(activity);sensitive.isChecked=settings.backupSensitive;updating=false
            val (last,ok)=AutoBackup.last(activity)
            autoBody.text=when {
                !auto.isChecked->s(R.string.auto_backup_summary)
                !ok->s(R.string.auto_backup_failed)
                last==0L->s(R.string.auto_backup_pending)
                else->activity.getString(if(AutoBackup.missingImages(activity))R.string.auto_backup_last_partial else R.string.auto_backup_last,
                    relativeTime(activity,last).replaceFirstChar { it.lowercase() })
            }
            auto.contentDescription="${auto.text}. ${autoBody.text}"
        }
        // Only a page on screen takes the updates: the search in Settings also builds this page, off screen, to read its rows.
        auto.addOnAttachStateChangeListener(object:View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view:View) { autoChanged=refresh }
            override fun onViewDetachedFromWindow(view:View) {}
        })
        auto.setOnCheckedChangeListener { _,value ->
            if(updating)return@setOnCheckedChangeListener
            if(value) {
                autoChanged()
                try { activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE),AUTO_FOLDER) }
                catch (_:ActivityNotFoundException) { notify(s(R.string.files_app_missing)) }
            } else { val app=activity.applicationContext;background { AutoBackup.disable(app);main.post { autoChanged() } } }
        }
        refresh();AutoBackup.watch(activity,autoWatch)
        ui.sectionHeading(content,s(R.string.export_heading));box=ui.group(content)
        ui.preferenceRow(box,s(R.string.export_text),s(R.string.export_text_summary)) { export(HistoryExport.Format.TEXT) }
        ui.preferenceRow(box,s(R.string.export_csv),s(R.string.export_csv_summary)) { export(HistoryExport.Format.CSV) }
        ui.preferenceRow(box,s(R.string.export_json),s(R.string.export_json_summary)) { export(HistoryExport.Format.JSON) }
        ui.note(content,s(R.string.export_privacy))
    }
    /**
     * Called once the Backup & export page is on screen, never when it is only built (Settings search builds it to index its rows).
     * Automatic backups made before Include sensitive text left it out. They go on doing so until the person chooses, once:
     * closing the notice another way leaves it to ask next time.
     */
    fun shown() {
        val settings=AppSettings(activity)
        if(!AutoBackup.enabled(activity) || settings.backupSensitiveChosen)return
        activity.window.decorView.post {
            if(activity.isFinishing || activity.isDestroyed || settings.backupSensitiveChosen)return@post
            sheet(R.string.backup_sensitive_notice_title) { box,dialog ->
                ui.paragraph(box,s(R.string.backup_sensitive_notice_body))
                val actions=LinearLayout(activity).apply { gravity=Gravity.END }
                actions.addView(ui.button(s(R.string.not_now)) { settings.backupSensitive=false;dialog.dismiss();autoChanged() })
                actions.addView(ui.button(s(R.string.backup_sensitive_include),primary=true) { settings.backupSensitive=true;dialog.dismiss();autoChanged() })
                box.addView(ui.gaps(actions))
            }
        }
    }
}

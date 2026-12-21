package app.klipino.ui

import android.content.Context
import android.content.Intent
import app.klipino.client.ImageStore
import app.klipino.client.RecorderAlerts
import app.klipino.core.BackupSettings
import app.klipino.core.HistorySettings
import app.klipino.core.Snapshot

/** The same limit for the preview and the restore. Don't re-enable saving, or lower the
 * limit if the two sets of pictures could no longer fit together. */
internal fun imageLimitForRestore(current:Int,requested:Int?,saved:Int,incoming:Int):Int = when {
    current==0 || requested==null -> current
    requested<current && requested<saved+incoming -> current
    else -> requested
}

/** The recorder checks texts before shortening Delete after. Images share that setting. */
internal fun imageSafeAge(current:Int,requested:Int,oldest:Long?,now:Long):Int =
    if(requested>0 && (current==0 || requested<current) && oldest!=null && oldest<now-requested*86_400_000L)current else requested

/** The settings an encrypted backup takes along from this phone, and how a restore puts back the ones the app keeps itself. */
internal object SettingsBackup {
    /** This phone's settings, for a full backup of [snapshot] whose entries use [folders]. Reads storage: call it off the main thread. */
    fun collect(context:Context,snapshot:Snapshot,folders:List<String>)=BackupSettings(HistorySettings.of(snapshot),AppSettings(context).forBackup(),
        ImageStore.limit(context),ImageStore.quality(context).name,RecorderAlerts.enabled(context),FolderOrder(context).forBackup(folders),AutoBackup.enabled(context))

    /**
     * What a restore of the app's own settings left as it was or could not do: the protections kept ([BackupSettings.PROTECTIONS] keys),
     * App lock waiting for a screen lock, an image limit that would have deleted images, apps to skip that are not installed here,
     * whether the backup was made with automatic backups on, and whether recorder alerts came back on while notifications are not allowed.
     * [changed]: a preference the screen shows is different now.
     */
    class Local(val kept:List<String>,val lockNeedsScreenLock:Boolean,val keptImageLimit:Boolean,val appsMissing:Int,val autoBackup:Boolean,val changed:Boolean,
                val alertsBlocked:Boolean=false)

    /** Restores what [settings] holds of the app's own settings; the recorder's go through [app.klipino.client.DaemonClient.restoreSettings]. Off the main thread. */
    fun restoreLocal(context:Context,settings:BackupSettings,incomingImages:Int):Local {
        val app=AppSettings(context)
        // Each protection as it is in force here; one never saved reads as its default.
        val here:(String)->Any?={ key -> when(key) {
            "app_lock"->AppLock.enabled(context,app)
            "allow_screenshots"->app.allowScreenshots
            "hide_recents"->app.hideRecents
            "backup_sensitive"->app.backupSensitive
            // Settled as the app starts (AppSettings.settleHideSensitive): on for an install from before the switch, which always hid sensitive text.
            "hide_sensitive"->app.hideSensitive
            "exclude_sensitive_search"->app.excludeSensitiveSearch
            "lock_after"->app.lockAfter.toString()
            else->app.saved(key)
        } }
        val merge=BackupSettings.mergeApp(here,settings.app,AppLock.available(context))
        val changed=merge.write.any { (key,value) -> app.saved(key)!=value }
        app.restore(merge.write)
        // Re-check under the same lock as ImageStore.keep: a picture can arrive while the preview is open.
        var keptImages=false
        settings.imageLimit?.takeIf { it in ImageStore.LIMITS }?.let { limit ->
            synchronized(ImageStore) {
                val current=ImageStore.limit(context)
                val chosen=imageLimitForRestore(current,limit,ImageStore.list(context).size,incomingImages)
                if(chosen!=current)ImageStore.setLimit(context,chosen)
                keptImages=chosen!=limit
            }
        }
        settings.imageQuality?.let { name -> ImageStore.Quality.entries.firstOrNull { it.name==name } }?.let { ImageStore.setQuality(context,it) }
        settings.recorderAlerts?.let { RecorderAlerts.setEnabled(context,it) }
        val alertsBlocked=settings.recorderAlerts==true && !context.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
        FolderOrder(context).restore(settings.folderOrder)
        // Apps to skip are found the way "Don't record from" lists them.
        val apps=settings.history?.excludedApps.orEmpty()
        val missing=if(apps.isEmpty())0 else {
            val installed=context.packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0)
                .mapTo(HashSet()) { it.activityInfo.packageName }
            apps.count { it !in installed }
        }
        return Local(merge.kept,merge.lockNeedsScreenLock,keptImages,missing,settings.autoBackup,changed,alertsBlocked)
    }
}

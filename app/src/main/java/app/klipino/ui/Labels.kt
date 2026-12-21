package app.klipino.ui

import android.content.Context
import android.os.Bundle
import app.klipino.R
import app.klipino.core.HISTORY_BYTES_BUDGET
import app.klipino.core.UNLIMITED

/** Shared wording for retention choices, used by Settings and its choice sheets. */
fun limitLabel(context:Context,value:Int):String=
    if(value>=UNLIMITED)context.getString(R.string.limit_unlimited) else java.text.NumberFormat.getIntegerInstance().format(value)
fun ageLabel(context:Context,days:Int):String=when(days) {
    0->context.getString(R.string.age_never)
    365->context.getString(R.string.age_year)
    else->context.resources.getQuantityString(R.plurals.age_days,days,days)
}
fun storageLabel(context:Context,mb:Int):String=
    if(mb==0)context.getString(R.string.storage_max,HISTORY_BYTES_BUDGET/(1024*1024)) else context.getString(R.string.storage_mb,mb)
/**
 * What a screen reader says for the folder [name] where it stands beside All, Pinned or No folder: a folder named like one
 * of them is read as "Folder All" and so on, so each spoken choice means one thing. Null for any other name, which is read as it is.
 */
fun folderSpoken(context:Context,name:String):String? =
    if(listOf(R.string.filter_all,R.string.filter_pinned,R.string.picker_pinned,R.string.no_folder).any { context.getString(it).equals(name.trim(),ignoreCase=true) })
        context.getString(R.string.folder_named,name) else null
/** A passed self-test or any text saved since connecting proves copies are being recorded. */
fun recordingConfirmed(status:Bundle)=status.getString("selfTest")=="PASS" || status.getLong("lastSaved")>0

/** "Just now" under a minute, then "5 minutes ago" and so on. */
fun relativeTime(context:android.content.Context,time:Long,now:Long=System.currentTimeMillis()):String =
    // A copy made a moment after [now] was read is still "Just now", not "In 0 minutes".
    if(now-time in -android.text.format.DateUtils.MINUTE_IN_MILLIS+1 until android.text.format.DateUtils.MINUTE_IN_MILLIS)context.getString(app.klipino.R.string.just_now)
    else android.text.format.DateUtils.getRelativeTimeSpanString(time,now,android.text.format.DateUtils.MINUTE_IN_MILLIS).toString()

/**
 * The Shizuku app under the name this phone shows for it, in its app list and under its icon, when exactly one is installed.
 * Otherwise the name of the one the setup guide offers to download.
 */
fun serviceAppName(context:Context):String {
    val packages=context.packageManager
    val installed=app.klipino.client.DaemonClient.MANAGERS.filter { packages.getLaunchIntentForPackage(it)!=null }.singleOrNull()
    val label=installed?.let { try { packages.getApplicationInfo(it,0).loadLabel(packages).toString().trim() } catch (_:android.content.pm.PackageManager.NameNotFoundException) { null } }
    return label?.takeIf { it.isNotEmpty() } ?: context.getString(R.string.service_app_default)
}

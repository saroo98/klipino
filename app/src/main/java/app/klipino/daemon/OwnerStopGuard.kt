package app.klipino.daemon

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Binder
import app.klipino.core.StoreException
import app.klipino.core.isDeliberateUserStop
import app.klipino.core.isUpdateKill

/** Event-driven checks under shell identity, before both reading and committing a copy. */
class OwnerStopGuard(private val context:Context,private val uid:Int) {
    private val startedAt=System.currentTimeMillis()
    @Volatile var issue="";private set
    /** One copy is read and then committed a few milliseconds apart; Android 15 also reports it twice. */
    @Volatile private var passedAt=Long.MIN_VALUE
    @Suppress("DEPRECATION")
    fun check():Boolean {
        val now=android.os.SystemClock.elapsedRealtime()
        if(now-passedAt in 0..REUSE_MS)return true
        val identity=Binder.clearCallingIdentity()
        return try {
            val info=context.packageManager.getApplicationInfo(context.packageName,0)
            if(info.uid!=uid || !info.enabled || info.flags and ApplicationInfo.FLAG_STOPPED!=0) {
                issue="OWNER_STOPPED";false
            } else {
                val exits=context.getSystemService(ActivityManager::class.java)
                    .getHistoricalProcessExitReasons(context.packageName,0,16)
                // The same rule as the app's, so the two never disagree about an update.
                val updated=context.packageManager.getPackageInfo(context.packageName,0).lastUpdateTime
                val stopped=exits.any { isDeliberateUserStop(it.reason==ApplicationExitInfo.REASON_USER_REQUESTED,it.description,context.packageName) &&
                    !isUpdateKill(it.timestamp,updated,it.description) && it.timestamp>startedAt }
                issue=if(stopped)"OWNER_STOPPED" else ""
                if(!stopped)passedAt=now
                !stopped
            }
        } catch (_:Exception) { issue="OWNER_STOP_CHECK_UNAVAILABLE";false }
        finally { Binder.restoreCallingIdentity(identity) }
    }
    fun verify() { passedAt=Long.MIN_VALUE;if(!check())throw StoreException(issue) }
    private companion object { const val REUSE_MS=400L }
}

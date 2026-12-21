package app.klipino.client

import android.content.Context
import android.content.SharedPreferences
import android.provider.Settings
import app.klipino.core.RecoveryOptions

class RecorderPreferences(private val context: Context) {
    private val prefs = context.getSharedPreferences("recorder_recovery", Context.MODE_PRIVATE)
    private fun flag(key:String,default:Boolean,invalid:Boolean=default)=try { prefs.getBoolean(key,default) } catch (_:ClassCastException) { invalid }
    fun options() = RecoveryOptions(
        flag("setup_completed",false),flag("automatic",true,false),
        flag("after_boot",true,false),flag("explicit_stop",false,true),
        try { prefs.getInt("activated_boot",-1) } catch (_:ClassCastException) { -1 }
    )
    val explicitStartTime: Long get() = try { prefs.getLong("explicit_start_time",0) } catch (_:ClassCastException) { 0 }
    val acknowledgedExit: Long get() = try { prefs.getLong("acknowledged_exit",0) } catch (_:ClassCastException) { 0 }
    /** Whether the last explicit Connect is waiting for the user's answer in the service app.
     * Missing or invalid means no, so a force stop keeps counting as the user's stop. */
    val waitingForService: Boolean get() = flag("waiting_for_service",false)
    fun bootCount(): Int? = try {
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT).takeIf { it >= 0 }
    } catch (_: Exception) { null }
    // Call critical writes on the client worker. Failure must not be acknowledged as saved.
    private fun save(change:SharedPreferences.Editor.()->Unit):Boolean {
        val previous=prefs.all
        if(prefs.edit().apply(change).commit())return true
        // SharedPreferences changes its memory even when commit fails. Restore it before
        // callers read options, so a failed Stop cannot hide an independently running helper.
        val restore=prefs.edit().clear()
        previous.forEach { (key,value) -> when(value) {
            is Boolean->restore.putBoolean(key,value)
            is Int->restore.putInt(key,value)
            is Long->restore.putLong(key,value)
            is Float->restore.putFloat(key,value)
            is String->restore.putString(key,value)
            is Set<*>->restore.putStringSet(key,value.filterIsInstance<String>().toSet())
        } }
        restore.commit()
        return false
    }
    /** Stop pauses the recorder, so the Start that follows owes it a resume, however long the service takes to come back. */
    val resumeOnConnect: Boolean get() = flag("resume_on_connect",false)
    fun markResumed():Boolean=save { putBoolean("resume_on_connect",false) }
    /** [resume] is set by a Start that follows the user's Stop, in the same write that ends the stop. */
    fun activate(resume:Boolean=false):Boolean=save { if(resume)putBoolean("resume_on_connect",true);putBoolean("explicit_stop",false);putInt("activated_boot",bootCount() ?: -1);putLong("explicit_start_time",System.currentTimeMillis());putBoolean("waiting_for_service",false) }
    fun completeSetup():Boolean=save { putBoolean("setup_completed",true) }
    fun markWaitingForService():Boolean=save { putBoolean("waiting_for_service",true) }
    fun markConnected():Boolean=save { putBoolean("waiting_for_service",false) }
    /** The app's lastUpdateTime when it last attached a recorder: a recorder that is older than the install runs the code it replaced. */
    val recorderInstall: Long get() = try { prefs.getLong("recorder_install",0) } catch (_:ClassCastException) { 0 }
    fun markRecorderInstall(time:Long):Boolean=save { putLong("recorder_install",time) }
    fun stop(exitTime:Long=0):Boolean=save { putBoolean("explicit_stop",true);putBoolean("resume_on_connect",false);putLong("acknowledged_exit",maxOf(acknowledgedExit,exitTime)) }
    /** Records an exit as seen without treating it as the user's stop. */
    fun acknowledgeExit(exitTime:Long):Boolean=save { putLong("acknowledged_exit",maxOf(acknowledgedExit,exitTime)) }
    fun setAutomatic(value:Boolean):Boolean=save { putBoolean("automatic",value) }
    fun setAfterBoot(value:Boolean):Boolean=save { putBoolean("after_boot",value) }
}

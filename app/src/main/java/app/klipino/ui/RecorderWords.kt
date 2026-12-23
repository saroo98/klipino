package app.klipino.ui

import android.content.Context
import android.os.Bundle
import app.klipino.R
import app.klipino.core.*

/**
 * The one table of words for the recorder's states: a short name, one sentence that says what the state means for the
 * person, and the label of its single way out. The main page, Settings, the Recorder sheet, Diagnostics, the
 * notifications, the tile, the widget, Quick copy and the picker all read it, so no surface words a state by itself.
 */
object RecorderWords {
    private fun words(state:Situation):Pair<Int,Int> = when(state) {
        Situation.RECORDING->R.string.recording to R.string.state_recording_body
        Situation.PAUSED->R.string.paused to R.string.state_paused_body
        Situation.STOPPED_BY_YOU->R.string.user_stopped_title to R.string.user_stopped_body
        Situation.NOT_STARTED->R.string.state_not_started to R.string.state_not_started_body
        Situation.CONNECTING->R.string.connecting to R.string.checking_storage
        Situation.SERVICE_MISSING->R.string.missing_title to R.string.missing_body
        Situation.SERVICE_STOPPED->R.string.unavailable_title to R.string.unavailable_body
        Situation.ACCESS_NEEDED->R.string.permission_title to R.string.permission_body
        Situation.ACCESS_NEEDED_SUI->R.string.state_access_sui to R.string.sui_permission_body
        Situation.ACCESS_OFF->R.string.denied_title to R.string.denied_body
        Situation.SHELL_NEEDED_SUI->R.string.sui_shell_title to R.string.sui_shell_body
        Situation.SERVICE_UNSUPPORTED->R.string.unsupported_title to R.string.unsupported_body
        Situation.SERVICE_OUTDATED->R.string.outdated_title to R.string.outdated_body
        Situation.SERVICE_ROOT->R.string.root_mode_title to R.string.root_mode_body
        Situation.RECORDER_NOT_STARTED->R.string.helper_start_failed to R.string.helper_start_failed_body
        Situation.WRONG_PROFILE->R.string.state_wrong_profile to R.string.profile_required_body
        Situation.ANDROID_UNSUPPORTED->R.string.state_android_unsupported to R.string.clipboard_unsupported_body
        Situation.HISTORY_FULL->R.string.protect_full_state to R.string.protect_full_state_body
        Situation.FAILED->R.string.attention_title to R.string.attention_body
    }
    fun nameId(state:Situation)=words(state).first
    fun meaningId(state:Situation)=words(state).second
    fun actionId(way:WayOut):Int? = when(way) {
        WayOut.NONE->null
        WayOut.RESUME->R.string.resume
        WayOut.START->R.string.start_recorder
        WayOut.ALLOW->R.string.state_allow
        WayOut.OPEN_SERVICE_APP->R.string.state_open_service
        WayOut.SETUP_GUIDE->R.string.setup_help
        WayOut.TRY_AGAIN->R.string.try_again
        WayOut.DIAGNOSTICS->R.string.diagnostics
    }
    /** Any of the table's strings, with the Shizuku app under the name this phone shows for it. */
    fun text(context:Context,id:Int):String=context.getString(id,serviceAppName(context))
    fun name(context:Context,state:Situation)=text(context,nameId(state))
    fun meaning(context:Context,state:Situation)=text(context,meaningId(state))
    fun action(context:Context,state:Situation):String?=actionId(state.way)?.let { text(context,it) }
}

/**
 * How far the recorder got, as a status says it. DaemonClient adds what it knows itself (how far the connection got, the
 * person's own stop) to every page it hands out; [offline] stands in where a status comes without that.
 */
fun recorderStateOf(status:Bundle,offline:Boolean):RecorderState {
    val stage=status.getString("connectionStage").let { name -> ConnectionStage.entries.firstOrNull { it.name==name } }
        ?: if(offline)ConnectionStage.FAILED else ConnectionStage.CONNECTED
    val paused=status.getBoolean("paused")
    // Only the recorder itself says whether it is listening; a status read from the saved file cannot.
    val active=if(status.containsKey("active"))status.getBoolean("active") else !paused
    return recorderState(stage,paused,active,recordingConfirmed(status),status.getString("issue").orEmpty().isNotEmpty())
}
/** The state as the person is told about it: [state] with what the status knows about a stop of their own and about the cause of a fault. */
fun situationOf(status:Bundle,state:RecorderState):Situation=situation(state,status.getBoolean("explicitStop"),
    issueKind(status.getString("connectionIssue").orEmpty().ifEmpty { status.getString("issue").orEmpty() }),status.getBoolean("waitingForOwner"),
    status.getBoolean("serviceIsSui"),status.getBoolean("firstSetup"))
fun situationOf(status:Bundle,offline:Boolean):Situation=situationOf(status,recorderStateOf(status,offline))

package app.klipino.client

import android.app.*
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import app.klipino.ClipApplication
import app.klipino.R
import app.klipino.core.NoticeButton
import app.klipino.core.NotificationDateFormat
import app.klipino.core.Situation
import app.klipino.core.noticeButtons
import app.klipino.ui.AppSettings
import app.klipino.ui.ClipboardPayload
import app.klipino.ui.MainActivity
import app.klipino.ui.RecorderWords

/** Optional Android supervisor; only the authorized Shizuku helper reads the clipboard. */
class RecordingRecoveryService : Service() {
    private val client get()=(application as ClipApplication).daemon
    private var stopFailed=false
    /** A Pause or Resume from this notification that the recorder did not confirm: its message, shown until the state changes. */
    private var failure=0
    private var failedIn:Situation?=null
    /** When the recorder confirmed a Pause from here. Resume takes that button's place, so a second tap right after is not taken as Resume. */
    private var pausedAt=0L
    private var resumedAt=0L
    private var displayed:Any?=null
    /** Set when recording stopped without the person: this notification then sounds once and shows on the lock screen, instead of a second one beside it. */
    private var alerting=false
    private val changed:()->Unit={ if(client.shouldStopRecovery())stopSelf() else updateNotification() }
    override fun onCreate() {
        super.onCreate()
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL,getString(R.string.recovery_channel),NotificationManager.IMPORTANCE_LOW)
                .apply { description=getString(R.string.recovery_channel_body);setShowBadge(false) })
        val state=client.situation()
        displayed=key(state)
        val notice=notification(state,false)
        // Android can refuse a foreground start (for example from the background); stop quietly then.
        try {
            if(Build.VERSION.SDK_INT>=34)startForeground(7,notice,ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(7,notice)
        } catch (_:Exception) { client.recoveryRefused();stopSelf();return }
        // From here on this notification names the state; an alert of its own would say the same a second time.
        running=this;RecorderAlerts.hide(this)
        client.addListener(changed);client.setRecoveryActive(true)
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action==STOP)client.stopRecording { result ->
            if(result.getBoolean("ok"))stopSelf()
            else if(client.preferences.options().explicitlyStopped) {
                // The user's Stop blocks recovery even when the helper did not confirm shutdown.
                stopSelf();RecorderAlerts.stopUnconfirmed(this)
            }
            else { stopFailed=true;updateNotification() }
        }
        // Pause sets the state rather than switching it, so a repeated tap keeps it paused. The notification changes only once the recorder confirms.
        // A button left over from a state that has already ended (the helper stopped as it was tapped) only brings the notification up to date.
        // A tap in the same place within TAP_GUARD_MS of a confirmed Pause or Resume is taken as a repeated tap.
        else if(intent?.action==PAUSE) { val from=client.situation()
            if(!from.working) { displayed=null;updateNotification() }
            else if(SystemClock.elapsedRealtime()-resumedAt>=TAP_GUARD_MS)client.command({ it.setPaused(true) }) { result ->
                if(answered(result,from,true,R.string.notice_pause_failed))pausedAt=SystemClock.elapsedRealtime()
            }
        }
        else if(intent?.action==RESUME) {
            val from=client.situation()
            if(from!=Situation.PAUSED) { displayed=null;updateNotification() }
            else if(SystemClock.elapsedRealtime()-pausedAt>=TAP_GUARD_MS)client.command({ it.setPaused(false) }) { result ->
                if(answered(result,from,false,R.string.notice_resume_failed))resumedAt=SystemClock.elapsedRealtime()
            }
        }
        else if(intent?.action==COPY_DATE) {
            val date=NotificationDateFormat.format(AppSettings(this).notificationDatePattern)
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipboardPayload.text(getString(R.string.app_name),date))
        }
        else if(intent?.action==REFRESH) { displayed=null;updateNotification() }
        else if(!client.initialized)return START_STICKY
        else if(!client.recoveryAllowed()){stopSelf();return START_NOT_STICKY}
        return if(client.shouldStopRecovery())START_NOT_STICKY else START_STICKY
    }
    /** Confirmed only when the recorder reports the state that was asked for. Returns whether it was. */
    private fun answered(result:android.os.Bundle,from:Situation,paused:Boolean,failed:Int):Boolean {
        val confirmed=result.getBoolean("ok") && result.containsKey("paused") && result.getBoolean("paused")==paused
        failure=if(confirmed)0 else failed;failedIn=from
        displayed=null;updateNotification()
        return confirmed
    }
    /** What the notification shows; it is posted again only when this changes. */
    private fun key(state:Situation)=listOf(state,stopFailed,failure,alerting,RecorderWords.name(this,state))
    private fun notification(state:Situation,sound:Boolean):Notification {
        val open=PendingIntent.getActivity(this,7,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stop=PendingIntent.getService(this,8,Intent(this,RecordingRecoveryService::class.java).setAction(STOP),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if(alerting)RecorderAlerts.channel(this)
        val builder=Notification.Builder(this,if(alerting)RecorderAlerts.CHANNEL else CHANNEL).setSmallIcon(R.drawable.ic_klipino_system)
            .setContentIntent(open).setOngoing(true).setOnlyAlertOnce(!sound).setShowWhen(false)
            .setVisibility(if(alerting)Notification.VISIBILITY_PUBLIC else Notification.VISIBILITY_SECRET)
        // The state under its one name, with its one way out: Resume while paused, the service app while that is not running, and so on.
        if(stopFailed)builder.setContentTitle(getString(R.string.recovery_stop_failed)) else RecorderAlerts.describe(this,builder,state)
        failure.takeIf { it!=0 && !stopFailed }?.let { getString(it).let { text -> builder.setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)) } }
        for(button in noticeButtons(state,AppSettings(this).notificationActions)) when(button) {
            // The state's way out (Resume while paused) was added with its name.
            NoticeButton.WAY_OUT->{}
            NoticeButton.PAUSE->builder.addAction(Notification.Action.Builder(null,getString(R.string.notice_pause),
                PendingIntent.getService(this,13,Intent(this,RecordingRecoveryService::class.java).setAction(PAUSE),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
            // Tapping the notification opens the app; this action opens the small picker over any app. Not offered while a state asks for something else first.
            NoticeButton.QUICK_COPY->builder.addAction(Notification.Action.Builder(null,getString(R.string.shortcut_quick_copy),
                PendingIntent.getActivity(this,10,Intent(this,app.klipino.ui.PickerActivity::class.java)
                    .setAction(app.klipino.ui.PickerActivity.ACTION_QUICK_COPY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
            // Stop ends the waiting too: after it nothing is shown, in the shade or as an alert, because the person did it.
            NoticeButton.STOP->builder.addAction(Notification.Action.Builder(null,getString(R.string.stop_recorder),stop).build())
            NoticeButton.COPY_DATE->builder.addAction(Notification.Action.Builder(null,getString(R.string.copy_date),
                PendingIntent.getService(this,14,Intent(this,RecordingRecoveryService::class.java).setAction(COPY_DATE),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
        }
        return builder.build()
    }
    private fun updateNotification(sound:Boolean=false) {
        val state=client.situation()
        if(state!=failedIn)failure=0
        // Recording again: back to the quiet channel.
        if(state.working || state==Situation.PAUSED)alerting=false
        val next=key(state)
        // Clipboard changes do not change this notification; avoid Android dropping a real state change.
        if(next==displayed && !sound)return
        getSystemService(NotificationManager::class.java).notify(7,notification(state,sound))
        displayed=next
    }
    override fun onDestroy() { if(running===this)running=null;client.removeListener(changed);client.setRecoveryActive(false);super.onDestroy() }
    override fun onBind(intent:Intent?):IBinder?=null
    companion object {
        const val CHANNEL="recording_recovery";const val STOP="app.klipino.STOP_RECORDER";const val RESUME="app.klipino.RESUME_RECORDER";const val PAUSE="app.klipino.PAUSE_RECORDER";const val COPY_DATE="app.klipino.COPY_DATE";const val REFRESH="app.klipino.REFRESH_NOTICE"
        /** The service whose notification is up, if any. Main thread only. */
        private var running:RecordingRecoveryService?=null
        /** How long after a confirmed Pause (or Resume) from the notification a tap on Resume (or Pause), in the same place, is taken as a repeated tap. */
        private const val TAP_GUARD_MS=1000L
        /** Raises the ongoing notification as the alert. False when it is not up, so the caller shows an alert of its own. */
        fun alert():Boolean {
            val service=running ?: return false
            service.alerting=true;service.updateNotification(sound=true);return true
        }
    }
}

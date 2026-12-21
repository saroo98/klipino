package app.klipino.client

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import app.klipino.ClipApplication
import app.klipino.R
import app.klipino.core.Situation
import app.klipino.core.WayOut
import app.klipino.ui.MainActivity
import app.klipino.ui.RecorderWords

/** Tells the user when recording stopped without their action, so it never stops silently. */
object RecorderAlerts {
    const val CHANNEL = "recorder_alerts"
    private const val ID = 11
    /** Whether the alert of its own is up. The ongoing recorder notification, when there is one, carries the alert instead. */
    @Volatile private var up = false
    private fun prefs(context: Context) = context.getSharedPreferences("recorder_alerts", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getBoolean("enabled", true)
    fun setEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean("enabled", value).apply()
        if (!value) cancel(context)
    }
    fun channel(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.alert_channel), NotificationManager.IMPORTANCE_DEFAULT)
                .apply { description = context.getString(R.string.alert_channel_body); setShowBadge(false) })
    }
    /** A number only this app knows. It marks a request as the app's own, so no other app can make Klipino start or resume the recorder. */
    private fun proof(context: Context): Long {
        val saved = prefs(context).getLong("proof", 0)
        if (saved != 0L) return saved
        var made = 0L
        while (made == 0L) made = java.security.SecureRandom().nextLong()
        prefs(context).edit().putLong("proof", made).apply()
        return made
    }
    /** Opens Klipino, which then takes the way out of the recorder's state. For the surfaces that cannot take it themselves. */
    fun fixIntent(context: Context): Intent = Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_RECORDER_FIX)
        .putExtra("proof", proof(context)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    /** Whether [intent] is such a request, made by this app. */
    fun fixAsked(context: Context, intent: Intent) = intent.action == MainActivity.ACTION_RECORDER_FIX && intent.getLongExtra("proof", 0) == proof(context)
    /**
     * What every recorder notification says: the state under its one name, what it means when the person has to do
     * something, and that state's one way out as its button. Resume works from the notification itself; the service
     * app opens directly; every other way out opens Klipino, which then takes it.
     */
    fun describe(context: Context, builder: Notification.Builder, state: Situation): Notification.Builder {
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        builder.setContentTitle(RecorderWords.name(context, state))
        if (state.needsPerson) RecorderWords.meaning(context, state).let { builder.setContentText(it).setStyle(Notification.BigTextStyle().bigText(it)) }
        val label = RecorderWords.action(context, state) ?: return builder
        val manager = if (state.way != WayOut.OPEN_SERVICE_APP) null else try {
            // Only when exactly one known service app is installed; otherwise Klipino asks which.
            (context.applicationContext as ClipApplication).daemon.managerPackage()?.let { context.packageManager.getLaunchIntentForPackage(it) }
        } catch (_: Exception) { null }
        val way = when {
            state.way == WayOut.RESUME -> PendingIntent.getService(context, 11,
                Intent(context, RecordingRecoveryService::class.java).setAction(RecordingRecoveryService.RESUME), flags)
            manager != null -> PendingIntent.getActivity(context, 9, manager.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), flags)
            else -> PendingIntent.getActivity(context, 12, fixIntent(context), flags)
        }
        return builder.addAction(Notification.Action.Builder(null, label, way).build())
    }
    private fun post(context: Context, state: Situation, sound: Boolean) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        try {
            channel(context)
            val open = PendingIntent.getActivity(context, 11, Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            manager.notify(ID, describe(context, Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_klipino_system)
                .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(!sound)
                .setVisibility(Notification.VISIBILITY_PUBLIC), state).build())
            up = true
        } catch (_: Exception) { }
    }
    /** A reply to Stop, separate from automatic recovery. Never offer Start or Resume here.
     * Use the alert ID so a later successful connection clears it, but don't let follow()
     * replace this warning with the normal "stopped by you" state. */
    fun stopUnconfirmed(context: Context) {
        try {
            channel(context)
            val notice = Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_klipino_system)
                .setContentTitle(context.getString(R.string.stop_unconfirmed))
                .setVisibility(Notification.VISIBILITY_SECRET).build()
            context.getSystemService(NotificationManager::class.java)?.notify(ID, notice)
        } catch (_: Exception) { }
    }
    /** A stop the person chose, or a pause, is no news to them: nothing is shown for it. */
    private fun worthTelling(state: Situation) = state.needsPerson && state != Situation.STOPPED_BY_YOU && state != Situation.PAUSED && state != Situation.NOT_STARTED
    /** Recording stopped by itself while a reconnect was still being tried: the person is told once that attempt ends without recording. */
    @Volatile private var owed = false
    private fun raise(context: Context, state: Situation) {
        owed = false
        // The ongoing notification already names the state: it is raised instead, so one state never has two notifications.
        if (RecordingRecoveryService.alert()) hide(context) else post(context, state, true)
    }
    fun stopped(context: Context, state: Situation) {
        if (!enabled(context)) return
        if (state == Situation.CONNECTING) owed = true else if (worthTelling(state)) raise(context, state)
    }
    /** For a start that finds the recorder down. Said once, then not again until it has been connected. */
    fun stillStopped(context: Context, state: Situation) {
        if (prefs(context).getBoolean("told", false)) return
        prefs(context).edit().putBoolean("told", true).apply()
        stopped(context, state)
    }
    /**
     * Keeps the alert in step with the state: an alert that is owed is raised once the state has a name, and one that is
     * up changes its name and its button quietly, and goes when nothing is asked of the person any more.
     */
    fun follow(context: Context, state: Situation) {
        if (state == Situation.CONNECTING) return
        if (owed && worthTelling(state)) return raise(context, state)
        owed = false
        if (!up) return
        if (worthTelling(state)) post(context, state, false) else hide(context)
    }
    /** Takes the alert of its own away, for example when the ongoing notification takes over. */
    fun hide(context: Context) {
        up = false
        try { context.getSystemService(NotificationManager::class.java)?.cancel(ID) } catch (_: Exception) { }
    }
    fun cancel(context: Context) {
        owed = false
        hide(context)
        if (prefs(context).getBoolean("told", false)) prefs(context).edit().putBoolean("told", false).apply()
    }
}

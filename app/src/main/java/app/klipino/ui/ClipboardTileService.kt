package app.klipino.ui

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.view.WindowManager
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.klipino.R
import java.lang.ref.WeakReference

class ClipboardTileService:TileService() {
    private val settings by lazy { AppSettings(this) }
    companion object {
        // The attached QS window owns its dialog. A transient service unbind
        // must not close it; a weak reference also permits detached windows to die.
        private var quick:WeakReference<QuickCopyDialog>?=null
        private const val UNLOCK_RETRY_MS=300L
    }
    private val main=android.os.Handler(android.os.Looper.getMainLooper())
    private val client get()=(application as app.klipino.ClipApplication).daemon
    private val changed:()->Unit={ publishTile() }
    private val preferences=SharedPreferences.OnSharedPreferenceChangeListener { _,key ->
        if(key==null || key=="tile_mode" || key=="tile_enabled")publishTile()
    }
    private fun trace(event:String) { if(app.klipino.BuildConfig.DEBUG)android.util.Log.d("KlipinoTileTrace","${android.os.SystemClock.uptimeMillis()} tile $event") }
    override fun onCreate() { super.onCreate();trace("created") }
    private fun historyIntent()=Intent(this,MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        .setAction(MainActivity.ACTION_OPEN_HISTORY)
    private fun historyLaunch()=PendingIntent.getActivity(this,0,historyIntent(),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    // The Intent overload is required below API 34 and forbidden on API 34+.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun openHistory(fix:Boolean=false) {
        // With [fix] the app then takes the way out of the recorder's state, which the panel in the shade cannot do itself.
        val intent=if(fix)app.klipino.client.RecorderAlerts.fixIntent(this).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP) else historyIntent()
        if(Build.VERSION.SDK_INT>=34)startActivityAndCollapse(if(fix)PendingIntent.getActivity(this,2,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) else historyLaunch())
        else startActivityAndCollapse(intent)
    }
    /** The floating picker asks for the phone's unlock itself, which a panel inside the shade cannot do. */
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    @Suppress("DEPRECATION")
    private fun openPicker() {
        val intent=Intent(this,PickerActivity::class.java).setAction(PickerActivity.ACTION_QUICK_COPY).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if(Build.VERSION.SDK_INT>=34)startActivityAndCollapse(PendingIntent.getActivity(this,1,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        else startActivityAndCollapse(intent)
    }
    override fun onStartListening() {
        super.onStartListening()
        trace("listening tile=${qsTile!=null}")
        settings.register(preferences);client.addListener(changed);publishTile()
    }
    override fun onStopListening() { settings.unregister(preferences);client.removeListener(changed);super.onStopListening() }
    override fun onTileRemoved() { quick?.get()?.dismiss();quick=null;super.onTileRemoved() }
    override fun onDestroy() { main.removeCallbacksAndMessages(null);settings.unregister(preferences);client.removeListener(changed);super.onDestroy() }
    private fun publishTile() {
        qsTile?.apply {
            val title=packageManager.getServiceInfo(ComponentName(this@ClipboardTileService,ClipboardTileService::class.java),0).loadLabel(packageManager)
            // The small line says what a tap does. A recorder that is paused, stopped or not running is named there instead, in the words every page uses.
            val now=client.situation()
            val tap=getString(if(settings.tileMode=="quick")R.string.quick_copy else R.string.tile_subtitle)
            val detail=if(now.needsPerson)RecorderWords.name(this@ClipboardTileService,now) else tap
            // What a tap does is always said, so a changed choice in Settings reaches the published tile while its small line names the state.
            // Each fact once: the name, what a tap does, then the state, as a screen reader names a switch and then says whether it is on.
            // The state goes last because some phones add the small line to the end of the description unless it already ends with it.
            val description=if(detail==tap)"$title, $tap" else "$title, $tap, $detail"
            val availability=if(settings.tileEnabled)Tile.STATE_INACTIVE else Tile.STATE_UNAVAILABLE
            val launch=if(settings.tileEnabled && settings.tileMode=="history")historyLaunch() else null
            // onBind acknowledges the connection. Only changed state needs an
            // update; unchanged updates lower our priority against other tiles.
            if(label?.toString()==title.toString() && subtitle?.toString()==detail &&
                contentDescription?.toString()==description && state==availability &&
                (Build.VERSION.SDK_INT<34 || activityLaunchForClick==launch))return
            label=title;subtitle=detail;contentDescription=description;state=availability
            // A direct Activity launch asks SystemUI to expand the tile into a
            // task, even for a tiny floating window. Quick mode uses showDialog.
            if(Build.VERSION.SDK_INT>=34)activityLaunchForClick=launch
            updateTile()
        }
    }
    override fun onClick() {
        super.onClick()
        if(!settings.tileEnabled)return
        // Never over the lock screen. Right after a swipe unlock the keyguard can still read as showing while it goes away,
        // so it is looked at once more a moment later instead of leaving the tap to do nothing.
        var again=true
        lateinit var action:()->Unit
        action={
            if(settings.tileEnabled && isLocked && again) { again=false;main.postDelayed(action,UNLOCK_RETRY_MS) }
            else if(settings.tileEnabled && !isLocked) {
                if(settings.tileMode=="history")openHistory()
                else if(AppLock.locked(this,settings))openPicker()
                else {
                    // Two presses can arrive before the first panel is on screen; the second must find it, not stack another.
                    val existing=quick?.get()?.takeIf { it.open }
                    val dialog=existing ?: QuickCopyDialog(this) { fix -> openHistory(fix) }
                    quick=WeakReference(dialog)
                    dialog.setOnDismissListener { if(quick?.get()===dialog)quick=null }
                    try { showDialog(dialog);existing?.refresh() }
                    catch(_:WindowManager.BadTokenException) {
                        dialog.dismiss();quick=null
                        // Use full history if Android rejects the dialog window.
                        openHistory()
                    }
                }
            }
        }
        if(isLocked)unlockAndRun(action) else action()
    }
}

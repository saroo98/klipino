package app.klipino
import android.app.Application
import app.klipino.client.DaemonClient
class ClipApplication:Application() {
    val daemon:DaemonClient by lazy { DaemonClient(this) }
    override fun onCreate() {
        super.onCreate()
        // First, before anything is written: whether this install saved anything before it had the Hide sensitive text choice.
        app.klipino.ui.AppSettings(this).settleHideSensitive {
            app.klipino.ui.AppSettings.savedBefore(java.io.File(dataDir,"shared_prefs").list(),app.klipino.client.PrivateHistory.hasHistory(this))
        }
        daemon
        // A choice of light or dark that came with a restored backup, or was made before the phone could be told.
        app.klipino.ui.AppSettings(this).tellNightMode()
        Thread({ app.klipino.ui.AutoBackup.ensureScheduled(this) },"Klipino-start").start()
        app.klipino.client.ImageStore.addListener { app.klipino.ui.HistoryWidget.refresh(this) }
        // A history kept from the last read goes as soon as no screen of the app is started, also while the recovery service runs.
        registerActivityLifecycleCallbacks(object:ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity:android.app.Activity) { screens++;app.klipino.client.PrivateHistory.screenStarted() }
            override fun onActivityStopped(activity:android.app.Activity) { screens--;app.klipino.client.PrivateHistory.screenStopped(activity.isChangingConfigurations) }
            override fun onActivityCreated(activity:android.app.Activity,state:android.os.Bundle?) {}
            override fun onActivityResumed(activity:android.app.Activity) {}
            override fun onActivityPaused(activity:android.app.Activity) {}
            override fun onActivitySaveInstanceState(activity:android.app.Activity,state:android.os.Bundle) {}
            override fun onActivityDestroyed(activity:android.app.Activity) {}
        })
    }
    /** How many of the app's screens are started. A history read for the widget alone is let go at once when none is. Main thread. */
    @Volatile var screens=0;private set
    // A history read for the offline list, an export or the widget can be as large as the history itself.
    // Once the app is out of sight it is let go; the next read loads it again from the files.
    override fun onTrimMemory(level:Int) {
        super.onTrimMemory(level)
        if(level>=TRIM_MEMORY_UI_HIDDEN)app.klipino.client.PrivateHistory.release()
    }
}

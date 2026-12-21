package app.klipino.ui

import android.app.Activity
import android.os.Build
import android.view.Window
import android.view.WindowManager

object ScreenPrivacy {
    fun apply(window:Window?,settings:AppSettings) {
        // Before Android 13 only this flag keeps a locked app's text out of the Recents preview.
        val locking=Build.VERSION.SDK_INT<33 && window!=null && AppLock.enabled(window.context,settings)
        if(settings.allowScreenshots && !locking)window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
    }
    fun apply(activity:Activity,settings:AppSettings) {
        apply(activity.window,settings)
        if(Build.VERSION.SDK_INT>=33)activity.setRecentsScreenshotEnabled(!settings.hideRecents && !AppLock.enabled(activity,settings))
    }
    fun motionEnabled(settings:AppSettings)=settings.motion && android.animation.ValueAnimator.areAnimatorsEnabled()
}

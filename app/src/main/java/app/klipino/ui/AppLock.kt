package app.klipino.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import app.klipino.R

/**
 * Optional lock in front of saved text. The phone's own unlock opens it: a fingerprint, or the PIN,
 * pattern or password of the screen lock. Klipino never sees or stores any of them.
 *
 * The lock hides the screens that show saved text. Recording goes on behind it, and the saved
 * history stays encrypted on the phone exactly as it is without the lock.
 */
object AppLock {
    /** Unlocked in this process. A fresh process always starts locked. */
    private var open=false
    /** Screens that show saved text and are on screen now. */
    private var showing=0
    /** When the last of them went away (elapsed time, so the clock cannot be turned back); 0 while one is showing. */
    private var leftAt=0L
    /** That screen went away only to be rebuilt, as on rotation. */
    private var rebuilding=false
    private var asking:CancellationSignal?=null
    private var listener:((Boolean)->Unit)?=null
    private var endedAt=0L

    /** A phone without a screen lock has nothing to ask for, so the lock does not apply there. */
    fun available(context:Context)=context.getSystemService(KeyguardManager::class.java)?.isDeviceSecure==true
    fun enabled(context:Context,settings:AppSettings=AppSettings(context))=settings.appLock && available(context)

    /** True while saved text must stay hidden. Ask when a screen comes forward, before anything is shown. */
    fun locked(context:Context,settings:AppSettings=AppSettings(context)):Boolean {
        if(!enabled(context,settings))return false
        if(open && showing==0 && leftAt!=0L) {
            val away=SystemClock.elapsedRealtime()-leftAt
            if(away>=settings.lockAfter*60_000L && !(rebuilding && away<REBUILD_MS))open=false
        }
        return !open
    }
    /** A screen that shows saved text came forward. */
    fun shown() { showing++;leftAt=0;rebuilding=false }
    /** It went away. [rebuilding] when Android is only recreating it, which is not leaving. */
    fun left(rebuilding:Boolean=false) {
        showing=(showing-1).coerceAtLeast(0)
        if(showing==0) { leftAt=SystemClock.elapsedRealtime();this.rebuilding=rebuilding }
    }
    /** Turning the lock on or off in Settings happens on an unlocked screen. */
    fun unlocked() { open=true }
    /** True right after the unlock sheet was closed without unlocking, so a screen does not put it straight back up. */
    fun justDeclined()=SystemClock.elapsedRealtime()-endedAt<DECLINE_MS

    /**
     * Shows the phone's unlock sheet. [done] is told whether it succeeded; a second call while the
     * sheet is up moves the answer to the newer screen and tells the earlier one "no".
     */
    fun ask(activity:Activity,done:(Boolean)->Unit) {
        val earlier=listener;listener=done
        earlier?.invoke(false)
        if(asking==null)show(activity,true)
    }
    private fun show(activity:Activity,again:Boolean) {
        val signal=CancellationSignal();asking=signal
        val shownAt=SystemClock.elapsedRealtime()
        fun finish(ok:Boolean) {
            if(asking!==signal)return
            asking=null
            if(ok)open=true else endedAt=SystemClock.elapsedRealtime()
            val told=listener;listener=null;told?.invoke(ok)
        }
        /** Asks again once the closed sheet has given the screen its focus back; gives up if that does not happen. */
        fun askAgain(checks:Int) {
            if(asking!==signal)return
            if(checks==0 || activity.isFinishing || activity.isDestroyed)finish(false)
            else if(activity.hasWindowFocus())show(activity,false)
            else Handler(Looper.getMainLooper()).postDelayed({ askAgain(checks-1) },SETTLE_MS)
        }
        try {
            BiometricPrompt.Builder(activity).setTitle(activity.getString(R.string.unlock_title))
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build().authenticate(signal,activity.mainExecutor,object:BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result:BiometricPrompt.AuthenticationResult) { finish(true) }
                    override fun onAuthenticationError(code:Int,message:CharSequence) {
                        // Android itself can close the sheet while it is still appearing: a moment after Home was
                        // pressed, or while the launcher still counts as the app in front. If this screen has the
                        // focus again afterwards, nobody chose to close the sheet: ask once more.
                        val early=code==BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED && SystemClock.elapsedRealtime()-shownAt<EARLY_MS
                        if(early && again)askAgain(SETTLE_CHECKS) else finish(false)
                    }
                })
        } catch(_:Exception) { finish(false) }
    }

    private const val REBUILD_MS=3_000L
    private const val DECLINE_MS=1_500L
    private const val EARLY_MS=1_500L
    private const val SETTLE_MS=150L
    private const val SETTLE_CHECKS=14
}

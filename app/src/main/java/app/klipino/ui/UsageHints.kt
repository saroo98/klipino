package app.klipino.ui

import android.content.Context

/**
 * What the person has already done on the main list, kept on this phone only. The line under the list that teaches
 * "tap to copy, hold to select" is shown until both were used: a few copies by tap and one selection by hold.
 */
class UsageHints(context:Context) {
    private val saved=context.getSharedPreferences("usage_hints",Context.MODE_PRIVATE)
    val learned get()=saved.getInt("taps",0)>=TAPS && saved.getBoolean("held",false)
    /** At a large font size the line says only "Hold to select", until the first hold. */
    val heldOnce get()=saved.getBoolean("held",false)
    fun tapped() { val taps=saved.getInt("taps",0);if(taps<TAPS)saved.edit().putInt("taps",taps+1).apply() }
    fun held() { if(!saved.getBoolean("held",false))saved.edit().putBoolean("held",true).apply() }
    companion object {
        private const val TAPS=3
        /** Whether the font is large enough for the short line, which the list and its hint decide alike. */
        fun shortLine(context:Context)=context.resources.configuration.fontScale>1.3f
    }
}

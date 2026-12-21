package app.klipino.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import app.klipino.R
import app.klipino.core.MAX_TEXT_BYTES
import app.klipino.core.utf8Length

/** Share target: saves shared text (such as a link) to history without showing a screen.
 * Works with or without the recorder; saveShared keeps it in the encrypted inbox until it connects. */
class ShareActivity:Activity() {
    override fun onCreate(state:Bundle?) {
        super.onCreate(state)
        // A recreated instance must not save twice; the first one still reports its result.
        if(state!=null){finish();return}
        val text=try { sharedText() } catch(_:RuntimeException) { "" } // Malformed extras from the sender.
        when {
            text.isEmpty()->done(R.string.share_nothing)
            text.length>MAX_TEXT_BYTES || utf8Length(text)>MAX_TEXT_BYTES->done(R.string.share_too_long)
            else->(applicationContext as app.klipino.ClipApplication).daemon.saveShared(text) { saved ->
                done(if(saved)R.string.share_saved else R.string.share_failed)
            }
        }
    }
    /** EXTRA_TEXT, else the first clip item. The subject (often a page title) is never prepended,
     * so a shared link stays a link that pastes cleanly. */
    private fun sharedText():String {
        if(intent.action!=Intent.ACTION_SEND)return ""
        val value=intent.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: intent.clipData?.takeIf { it.itemCount>0 }?.getItemAt(0)?.text
        return value?.toString()?.trim().orEmpty()
    }
    private fun done(message:Int) { Toast.makeText(applicationContext,message,Toast.LENGTH_SHORT).show();finish() }
}

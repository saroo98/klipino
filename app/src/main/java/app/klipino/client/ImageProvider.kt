package app.klipino.client

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import app.klipino.core.SHELL_UID
import java.io.FileInputStream
import java.io.FileNotFoundException
import java.io.FileOutputStream

/**
 * Lets another app read one saved image while it is on the clipboard or being shared (Android grants
 * that per image), and lets the recorder hand over an image that was just copied. Not exported.
 */
class ImageProvider:ContentProvider() {
    companion object {
        fun authority(context:Context)=context.packageName+".images"
        /** The link to the image [name]: it carries the image's [ImageStore.link], not its name, which holds the time it was saved and a digest of its bytes. */
        fun uri(context:Context,name:String):Uri=Uri.Builder().scheme("content").authority(authority(context)).appendPath("image").appendPath(ImageStore.link(context,name)).build()
        /** Only ever granted to the recorder's shell identity, so it may reach this provider at all. */
        fun inbox(context:Context):Uri=Uri.Builder().scheme("content").authority(authority(context)).appendPath("inbox").build()
    }
    private fun image(uri:Uri):ImageStore.Image? {
        val parts=uri.pathSegments
        if(parts.size!=2 || parts[0]!="image")return null
        // A link made before links stopped carrying the name may still be on the clipboard: it keeps working until the image is gone.
        return ImageStore.linked(context!!,parts[1]) ?: ImageStore.find(context!!,parts[1])
    }
    // Before the first image can arrive, so a save that has just begun is never mistaken for a leftover.
    override fun onCreate():Boolean { try { context?.let(ImageStore::tidy) } catch(_:Exception) {};return true }
    override fun getType(uri:Uri)=image(uri)?.mime
    override fun query(uri:Uri,projection:Array<String>?,selection:String?,arguments:Array<String>?,order:String?):Cursor? {
        val image=image(uri) ?: return null
        val columns=projection ?: arrayOf(OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE)
        return MatrixCursor(columns).apply { addRow(columns.map { column -> when(column) {
            OpenableColumns.DISPLAY_NAME->"image."+image.mime.substringAfter('/').substringBefore('+')
            OpenableColumns.SIZE->image.size
            else->null
        } }) }
    }
    override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor {
        if(mode!="r")throw FileNotFoundException("READ_ONLY")
        val image=image(uri) ?: throw FileNotFoundException("IMAGE_GONE")
        val stored=ImageStore.open(context!!,image.name) ?: throw FileNotFoundException("IMAGE_GONE")
        // A reader may close early, for instance after looking only at the header. That is not an error.
        return try {
            openPipeHelper(uri,image.mime,null,stored) { output,_,_,_,data ->
                try { data?.use { source -> FileOutputStream(output.fileDescriptor).use { source.copyTo(it,1 shl 16) } } } catch(_:java.io.IOException) {}
            }
        } catch(error:Exception) { try { stored.close() } catch(_:java.io.IOException) {};throw error }
    }
    /** The recorder passes the open file of an image that was just copied; it is read and checked here. */
    override fun call(method:String,arg:String?,extras:Bundle?):Bundle? {
        if(method!="image" || Binder.getCallingUid()!=SHELL_UID)throw SecurityException("RECORDER_REQUIRED")
        @Suppress("DEPRECATION")
        val descriptor=extras?.getParcelable<ParcelFileDescriptor>("image") ?: return null
        val saved=try {
            descriptor.use { file ->
                val length=extras.getLong("length",-1);val offset=extras.getLong("offset",0)
                FileInputStream(file.fileDescriptor).use { input ->
                    // A second try after a failed one starts from the beginning again; a pipe cannot be moved and needs no moving.
                    try { input.channel.position(offset) } catch(error:java.io.IOException) { if(offset>0)throw error }
                    val now=System.currentTimeMillis()
                    ImageStore.add(context!!,input,extras.getLong("time",now).takeIf { it in 1..now } ?: now,length,copied=true)
                }
            }
        } catch(_:Exception) { false }
        return Bundle().apply { putBoolean("ok",saved) }
    }
    override fun insert(uri:Uri,values:ContentValues?):Uri?=null
    override fun delete(uri:Uri,selection:String?,arguments:Array<String>?)=0
    override fun update(uri:Uri,values:ContentValues?,selection:String?,arguments:Array<String>?)=0
}

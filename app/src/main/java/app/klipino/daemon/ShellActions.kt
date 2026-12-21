package app.klipino.daemon

import android.content.res.AssetFileDescriptor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Process
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent

/** Hidden APIs stay exclusively inside the Shizuku shell process. Exact known layouts only; anything else does nothing. */
internal object ShellActions {
    private const val SHELL="com.android.shell"
    private const val STRING="java.lang.String"
    private const val SOURCE="android.content.AttributionSource"

    /** Ctrl+V for the window the owner has just returned to. */
    fun paste() {
        val manager=try { Class.forName("android.hardware.input.InputManagerGlobal").getMethod("getInstance").invoke(null) }
            catch(_:ReflectiveOperationException) { Class.forName("android.hardware.input.InputManager").getMethod("getInstance").invoke(null) }
        val inject=manager!!.javaClass.getMethod("injectInputEvent",InputEvent::class.java,Int::class.javaPrimitiveType)
        val now=SystemClock.uptimeMillis();val control=KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON
        for(action in intArrayOf(KeyEvent.ACTION_DOWN,KeyEvent.ACTION_UP))
            inject.invoke(manager,KeyEvent(now,now,action,KeyEvent.KEYCODE_V,0,control,KeyCharacterMap.VIRTUAL_KEYBOARD,0,0,InputDevice.SOURCE_KEYBOARD),0)
    }

    @android.annotation.TargetApi(31)
    private fun attribution():Any=android.content.AttributionSource.Builder(Process.myUid()).setPackageName(SHELL).build()

    /** Providers reached as shell; every one is released again on close. */
    private class Providers(private val userId:Int):AutoCloseable {
        private val activity=Class.forName("android.app.ActivityManager").getMethod("getService").invoke(null)!!
        private val token=Binder()
        private val acquired=ArrayList<String>()
        fun get(authority:String):Any? {
            val holder=activity.javaClass.getMethod("getContentProviderExternal",String::class.java,Int::class.javaPrimitiveType,IBinder::class.java,String::class.java)
                .invoke(activity,authority,userId,token,"Klipino") ?: return null
            acquired.add(authority)
            return holder.javaClass.getField("provider").get(holder)
        }
        override fun close() {
            val release=activity.javaClass.getMethod("removeContentProviderExternalAsUser",String::class.java,IBinder::class.java,Int::class.javaPrimitiveType)
            acquired.forEach { try { release.invoke(activity,it,token,userId) } catch(_:Throwable) {} }
        }
    }

    /**
     * Opens a copied image. Android grants it to shell when shell reads the clipboard, and only while
     * it is still on the clipboard, so it is opened at once. The file is passed on without being read here.
     */
    fun openImage(uri:Uri,userId:Int,ownerAuthority:String):AssetFileDescriptor? {
        val authority=uri.authority?.substringAfter('@')?.takeIf { it.isNotEmpty() && it!=ownerAuthority } ?: return null
        Providers(userId).use { providers ->
            val source=providers.get(authority) ?: return null
            for(open in source.javaClass.methods.filter { it.name=="openAssetFile" }) {
                val arguments:Array<Any?> = when(open.parameterTypes.map { it.name }) {
                    listOf(STRING,STRING,"android.net.Uri",STRING,"android.os.ICancellationSignal") -> arrayOf(SHELL,null,uri,"r",null)
                    listOf(SOURCE,"android.net.Uri",STRING,"android.os.ICancellationSignal") -> arrayOf(attribution(),uri,"r",null)
                    else -> continue
                }
                return open.invoke(source,*arguments) as? AssetFileDescriptor
            }
            return null
        }
    }

    /**
     * Hands an opened image to the owner's own storage. True or false is the owner's answer;
     * null means the owner could not be reached, so the image should wait.
     */
    fun deliverImage(file:AssetFileDescriptor,time:Long,userId:Int,ownerAuthority:String):Boolean? {
        Providers(userId).use { providers ->
            val owner=try { providers.get(ownerAuthority) } catch(_:Exception) { null } ?: return null
            val extras=Bundle().apply {
                putParcelable("image",file.parcelFileDescriptor);putLong("offset",file.startOffset);putLong("length",file.length);putLong("time",time)
            }
            for(call in owner.javaClass.methods.filter { it.name=="call" }) {
                val arguments:Array<Any?> = when(call.parameterTypes.map { it.name }) {
                    listOf(STRING,STRING,STRING,STRING,STRING,"android.os.Bundle") -> arrayOf(SHELL,null,ownerAuthority,"image",null,extras)
                    listOf(SOURCE,STRING,STRING,STRING,"android.os.Bundle") -> arrayOf(attribution(),ownerAuthority,"image",null,extras)
                    else -> continue
                }
                return try { (call.invoke(owner,*arguments) as? Bundle)?.getBoolean("ok")==true }
                    catch(_:java.lang.reflect.InvocationTargetException) { null }
            }
            return false
        }
    }
}

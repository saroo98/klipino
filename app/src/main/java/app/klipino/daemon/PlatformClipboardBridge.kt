package app.klipino.daemon

import android.content.ClipData
import android.os.*
import android.os.Process
import app.klipino.core.ClipboardArguments
import app.klipino.core.ClipboardCopyTracker
import app.klipino.core.HistoryClock
import app.klipino.core.HistoryTime
import app.klipino.core.Entry
import app.klipino.core.Expiry
import app.klipino.core.sensitiveMatch
import app.klipino.core.MAX_COPIED_IMAGES
import app.klipino.core.MAX_TEXT_BYTES
import app.klipino.core.StoreException
import java.lang.reflect.Method
import java.lang.reflect.Proxy

/** Hidden APIs stay exclusively inside the Shizuku shell process. */
class PlatformClipboardBridge(
    private val userId: Int,
    private val onCopy: (CopiedText) -> Unit,
    private val canRead: () -> Boolean,
    private val captureSensitive: () -> Boolean,
    private val sensitiveEntries: () -> List<Entry>,
    private val clock: HistoryClock,
    private val wantSource: () -> Boolean,
    private val ownAuthority: String,
    private val wantImages: () -> Boolean,
    private val onImages: (List<android.net.Uri>, String?) -> Unit,
    private val onFailure: (String) -> Unit
) : java.io.Closeable {
    data class CopiedText(val text: String?, val sensitive: Boolean, val oversized: Boolean, val time: Long, val capturedAt: HistoryTime,
        val inheritedExpiry: Expiry? = null, val source: String? = null)
    /** How the copying app is identified for exclusions: "clip source", or "unavailable" when this phone does not say. */
    @Volatile var sourceMethod = ""; private set
    private var sourceRead: Method? = null
    private lateinit var clipboard: Any
    private lateinit var systemBinder: IBinder
    private lateinit var listener: Any
    private lateinit var readMethod: Method
    private lateinit var removeMethod: Method
    private val copies=ClipboardCopyTracker()
    private var lastImages: Pair<Long, List<android.net.Uri>>? = null
    @Volatile var registered = false; private set
    var signature: String = "Not connected"; private set
    private val death = IBinder.DeathRecipient { registered = false; onFailure("SYSTEM_CLIPBOARD_DISCONNECTED") }

    fun start() {
        // Shell only: as root, Android clears the clipboard instead of reading it (see serviceStage).
        check(Process.myUid() == app.klipino.core.SHELL_UID) { "WIRELESS_SHIZUKU_SHELL_REQUIRED" }
        val serviceManager = Class.forName("android.os.ServiceManager")
        systemBinder = serviceManager.getMethod("getService", String::class.java).invoke(null, "clipboard") as? IBinder
            ?: error("SYSTEM_CLIPBOARD_UNAVAILABLE")
        val iface = Class.forName("android.content.IClipboard")
        val stub = Class.forName("android.content.IClipboard\$Stub")
        clipboard = stub.getMethod("asInterface", IBinder::class.java).invoke(null, systemBinder)
        val callbackClass = Class.forName(ClipboardArguments.LISTENER)
        val listenerBinder = object : Binder() {
            override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                if (code == IBinder.INTERFACE_TRANSACTION) { reply?.writeString(ClipboardArguments.LISTENER); return true }
                if (code == IBinder.FIRST_CALL_TRANSACTION) {
                    if (getCallingUid() != 1000) throw SecurityException("SYSTEM_CALLBACK_REQUIRED")
                    data.enforceInterface(ClipboardArguments.LISTENER)
                    val identity = clearCallingIdentity()
                    try { readImmediately() } finally { restoreCallingIdentity(identity) }
                    return true
                }
                return super.onTransact(code, data, reply, flags)
            }
        }
        listener = Proxy.newProxyInstance(callbackClass.classLoader, arrayOf(callbackClass)) { proxy, method, args ->
            when (method.name) {
                "asBinder" -> listenerBinder
                "dispatchPrimaryClipChanged" -> { readImmediately(); null }
                "toString" -> "KlipinoPrimaryClipListener"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.getOrNull(0)
                else -> throw UnsupportedOperationException("UNKNOWN_CALLBACK_METHOD")
            }
        }
        listenerBinder.attachInterface(listener as IInterface, ClipboardArguments.LISTENER)
        signature=iface.methods.filter { it.name in setOf("getPrimaryClip","addPrimaryClipChangedListener","removePrimaryClipChangedListener") }
            .joinToString("; ") { it.name+"("+it.parameterTypes.joinToString(",") { type -> type.simpleName }+")" }.take(1200)
        readMethod = select(iface, "getPrimaryClip", false)
        val add = select(iface, "addPrimaryClipChangedListener", true)
        removeMethod = select(iface, "removePrimaryClipChangedListener", true)
        signature = "read=" + readMethod.parameterTypes.joinToString(",") { it.simpleName } + "; listen=" + add.parameterTypes.joinToString(",") { it.simpleName }
        sourceRead = try { select(iface, "getPrimaryClipSource", false) } catch (_: Exception) { null }
        // Known before the first copy, so Don't record from can warn before an app is ticked on a phone that never names it.
        sourceMethod = if (sourceRead == null) "unavailable" else ""
        systemBinder.linkToDeath(death, 0)
        try {
            // Probe access without importing old clipboard text into the archive.
            check(canRead()) { "OWNER_STOPPED" }
            // Remember it before subscribing: its pending classification is not a new copy.
            rememberCurrentCopy(invoke(readMethod) as? ClipData)
            invoke(add)
            registered = true
        } catch (t: Throwable) {
            try { invoke(removeMethod) } catch (_: Throwable) {}
            registered = false
            systemBinder.unlinkToDeath(death, 0)
            throw t
        }
    }

    private fun select(iface: Class<*>, name: String, needsListener: Boolean): Method {
        val candidates = iface.methods.filter { it.name == name }.sortedByDescending { it.parameterCount }
        for (method in candidates) {
            if ((method.parameterTypes.firstOrNull()?.name == ClipboardArguments.LISTENER) != needsListener) continue
            try { ClipboardArguments.resolve(method.parameterTypes.map { it.name }, listener, userId); return method }
            catch (_: java.io.IOException) {}
        }
        throw StoreException("UNSUPPORTED_CLIPBOARD_SIGNATURE_$name")
    }
    private fun invoke(method: Method): Any? {
        val identity = Binder.clearCallingIdentity()
        try { return method.invoke(clipboard, *ClipboardArguments.resolve(method.parameterTypes.map { it.name }, listener, userId)) }
        finally { Binder.restoreCallingIdentity(identity) }
    }
    private fun rememberCurrentCopy(clip:ClipData?) {
        if(clip==null)return
        val sensitive = clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true
        if (sensitive && !captureSensitive())return
        val raw = if (clip.itemCount == 1) clip.getItemAt(0).text else null
        if(raw!=null && raw.length<=MAX_TEXT_BYTES)copies.isRepeat(clip.description.timestamp,raw.toString(),sensitive)
    }
    /** Android 12 and later report one copy twice (the second notice adds where it came from). A copy that is only counted, not read, must count once. */
    @Volatile private var lastSkipped=0L
    private fun firstNotice(clip:ClipData):Boolean {
        val stamp=clip.description.timestamp
        if(stamp>0 && stamp==lastSkipped)return false
        lastSkipped=stamp;return true
    }
    private fun readImmediately() {
        try {
            if(!canRead())return
            // Keep the classification snapshot throughout the Binder read. The
            // worker may expire its copy while getPrimaryClip is in flight.
            val retained=sensitiveEntries()
            val capturedAt=clock.now()
            val time=System.currentTimeMillis()
            val clip = invoke(readMethod) as? ClipData ?: return
            val sensitive = clip.description.extras?.getBoolean("android.content.extra.IS_SENSITIVE", false) == true
            if (sensitive && !captureSensitive()) { if (firstNotice(clip)) onCopy(CopiedText(null, true, false, time,capturedAt)); return }
            // Do not coerce URIs, read providers, or resolve HTML/Intents.
            val raw = if (clip.itemCount == 1) clip.getItemAt(0).text else null
            if (raw != null && raw.length > MAX_TEXT_BYTES) { if (firstNotice(clip)) onCopy(CopiedText(null, sensitive, true, time,capturedAt)); return }
            // Images are never read here: their locations go to the owner, who asked for images to be kept.
            val images = if (raw == null && clip.description.hasMimeType("image/*"))
                (0 until minOf(clip.itemCount, MAX_COPIED_IMAGES)).mapNotNull { clip.getItemAt(it).uri?.takeIf { uri -> uri.scheme == "content" } } else emptyList()
            if (images.isNotEmpty()) {
                if (images.all { it.authority?.substringAfter('@') == ownAuthority }) return // The owner's own image, copied back.
                if (!sensitive && wantImages()) {
                    val stamp = clip.description.timestamp to images
                    if (stamp != lastImages) { lastImages = stamp; onImages(images, if (wantSource()) sourcePackage() else null) }
                    return
                }
            }
            val text=raw?.toString()
            // Source metadata can change without another copy. Track the source flag,
            // not inherited expiry, so a late notification cannot restore deleted text.
            if(text!=null && copies.isRepeat(clip.description.timestamp,text,sensitive))return
            val inherited=text?.let { sensitiveMatch(retained,it,capturedAt) }
            val source=if(text!=null && wantSource()) sourcePackage() else null
            onCopy(CopiedText(text, sensitive || inherited!=null, false, time,capturedAt,inherited?.expiry,source))
        } catch (_: Throwable) { onFailure("CLIPBOARD_READ_FAILED") }
    }
    /**
     * Package that made the current clip, as Android's clip source names it when shell may read it; null when that is unknown.
     * The app on screen is no answer: the copy can come from a service, a notification or a floating window over it.
     */
    private fun sourcePackage(): String? {
        val method = sourceRead ?: run { sourceMethod = "unavailable"; return null }
        return try { sourceMethod = "clip source"; invoke(method) as? String }
        catch (t: Throwable) {
            // Only a method the phone does not have is given up for good; any other failure leaves just this copy unnamed.
            val cause = (t as? java.lang.reflect.InvocationTargetException)?.targetException ?: t
            if (cause is NoSuchMethodException || cause is NoSuchMethodError) { sourceRead = null; sourceMethod = "unavailable" }
            null
        }
    }
    override fun close() {
        if (registered) try { invoke(removeMethod) } catch (_: Throwable) {}
        registered = false
        if (::systemBinder.isInitialized) try { systemBinder.unlinkToDeath(death, 0) } catch (_: Throwable) {}
    }
}

package app.klipino.client

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.LruCache
import app.klipino.core.ChunkOpener
import app.klipino.core.ChunkSealer
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The time before which saved images are past "Delete after" ([days]; 0 is never), or Long.MIN_VALUE
 * while nothing may go: as for text, deleting by age cannot be undone, so it waits while the clock is
 * more than a day ahead of where the time since boot puts it. [bootWall] is this boot's wall time as
 * first seen.
 */
internal fun imageCutoff(days:Int,wall:Long,elapsed:Long,bootWall:Long):Long =
    if(days<=0 || wall-elapsed-bootWall>DAY_MS)Long.MIN_VALUE else wall-days*DAY_MS
private const val DAY_MS=86_400_000L
/**
 * How far a picture [width] by [height] is thinned while it is decoded so that its longest side comes
 * out at [longest] or just above: 1, 2, 4 and so on. Decoding a huge picture at full size first would
 * need all of its pixels in memory at once.
 */
internal fun imageSample(width:Int,height:Int,longest:Int):Int {
    var sample=1
    while(longest>0 && maxOf(width,height)/(sample*2)>=longest)sample*=2
    return sample
}
/** The size at which a picture [width] by [height] has its longest side at most [longest], in the same proportions. Never larger than it is. */
internal fun imageFit(width:Int,height:Int,longest:Int):Pair<Int,Int> {
    val side=maxOf(width,height)
    if(longest<=0 || side<=longest)return width to height
    return maxOf(1,Math.round(width.toLong()*longest/side.toDouble()).toInt()) to maxOf(1,Math.round(height.toLong()*longest/side.toDouble()).toInt())
}
/**
 * Whether the first bytes of a picture of [type] show one still image that can be decoded and written again.
 * A picture that moves (an animated WebP or PNG, a sequence of frames) would lose all but its first frame,
 * and a kind not named here is left alone.
 */
internal fun imageStill(type:String?,input:InputStream):Boolean = try {
    val data=DataInputStream(input)
    fun name()=String(ByteArray(4).also(data::readFully),Charsets.ISO_8859_1)
    fun pass(count:Long) { var left=count;while(left>0) { val skipped=data.skipBytes(minOf(left,1L shl 16).toInt());if(skipped<=0) { data.readByte();left-- } else left-=skipped } }
    when(type) {
        "image/jpeg"->true
        // "RIFF", size, "WEBP", then the first part: only the extended form can hold an animation, flagged in its first byte.
        "image/webp"->{ pass(12);if(name()!="VP8X")true else { pass(4);data.readUnsignedByte() and 2==0 } }
        // The animation part of a PNG comes before its first image data.
        "image/png"->{
            pass(8);var still:Boolean?=null;var parts=0
            while(still==null && parts++<256) {
                val length=data.readInt().toLong() and 0xffffffffL
                when(name()) { "acTL"->still=false;"IDAT","IEND"->still=true;else->pass(length+4) }
            }
            still==true
        }
        // The first box names what the file holds; these brands are sequences of frames.
        "image/heif","image/heic","image/avif"->{
            val length=data.readInt()
            if(name()!="ftyp" || length !in 16..4096)false else {
                val brands=(listOf(name())+run { pass(4);(0 until (length-16)/4).map { name() } })
                brands.none { it in setOf("msf1","hevc","hevx","hevm","hevs","avis") }
            }
        }
        else->false
    }
} catch(_:java.io.IOException) { false }

/**
 * Copied images, kept apart from the text history: one encrypted file and one encrypted thumbnail
 * each in app storage, newest first. Files are written and read in authenticated 1 MiB chunks
 * (the backup's construction), so an image is never held whole in memory.
 *
 *     file = "CHIM" | version u8 = 1 | noncePrefix[8] | chunks
 */
object ImageStore {
    /** One image. It is written and read in pieces, so this bounds storage, not memory. */
    const val MAX_BYTES=64L*1024*1024
    /** All saved images together; beyond it the oldest go first, as with the count. */
    private const val TOTAL_BYTES=1024L*1024*1024
    // Enough for the largest size the app draws a saved image at; images saved before this was raised keep their 256.
    private const val THUMB_PX=384
    private const val HEADER_SIZE=13
    // CHIM: a fixed part of the file format, kept from the app's former name, so images saved before still open.
    private val MAGIC=byteArrayOf('C'.code.toByte(),'H'.code.toByte(),'I'.code.toByte(),'M'.code.toByte(),1)
    /** Derives the image key. A fixed part of the file format, kept from the app's former name, so images saved before still open. */
    internal const val KEY_LABEL="ClipHistory images"
    private const val LINK_LABEL="Klipino image links"
    val LIMITS=listOf(0,10,20,50,100,200)
    /** How a copied image is kept: exactly as copied, or written again lighter with its longest side at most [longest] pixels. */
    enum class Quality(val longest:Int,val level:Int) { ORIGINAL(0,100),HIGH(2560,90),SMALLER(1600,80) }
    /** [size] is the image's own size, without the encryption around it. */
    data class Image(val name:String,val time:Long,val mime:String,val size:Long)
    val io:ExecutorService=Executors.newSingleThreadExecutor { task -> Thread(task,"Klipino-images") }
    private val listeners=CopyOnWriteArrayList<()->Unit>()
    private val thumbnails=LruCache<String,Bitmap>(24) // a little more than the home screen shows
    private val random=SecureRandom()

    fun addListener(listener:()->Unit) { listeners.add(listener) }
    fun removeListener(listener:()->Unit) { listeners.remove(listener) }
    /** How many images are saved, for callers that must not wait for the store. */
    @Volatile var count=0
        private set
    // A widget refresh can wait for another thread to read list(). Never make that call
    // while holding the image store lock. The count is still current when a save returns.
    private fun notifyChanged(context:Context) { context.mainExecutor.execute { listeners.forEach { it() } } }
    private fun changed(context:Context) { count=list(context).size;notifyChanged(context) }
    private fun preferences(context:Context)=context.getSharedPreferences("images",Context.MODE_PRIVATE)
    /** How many images are kept; 0 turns saving off. */
    fun limit(context:Context)=try { preferences(context).getInt("limit",20).takeIf { it in LIMITS } ?: 20 } catch(_:ClassCastException) { 20 }
    fun setLimit(context:Context,value:Int) {
        require(value in LIMITS);preferences(context).edit().putInt("limit",value).apply()
        trim(context);changed(context)
    }
    /** Applies to images copied from now on; the ones already saved stay as they are. */
    fun quality(context:Context)=try { Quality.valueOf(preferences(context).getString("quality",null) ?: "ORIGINAL") } catch(_:RuntimeException) { Quality.ORIGINAL }
    fun setQuality(context:Context,value:Quality) { preferences(context).edit().putString("quality",value.name).apply() }
    /** "Delete after" in days, as last heard from the history it belongs to; images follow it. */
    fun maxAge(context:Context,days:Int) {
        if(days<0 || stored(context,"days",0)==days)return
        preferences(context).edit().putInt("days",days).apply()
        io.execute { try { changed(context) } catch(_:Exception) {} }
    }
    private fun stored(context:Context,name:String,fallback:Int)=try { preferences(context).getInt(name,fallback) } catch(_:ClassCastException) { fallback }
    private var boot=-1
    private var bootWall=Long.MIN_VALUE
    @Synchronized private fun cutoff(context:Context):Long {
        val wall=System.currentTimeMillis();val elapsed=SystemClock.elapsedRealtime()
        if(bootWall==Long.MIN_VALUE) {
            // Kept for this boot, so closing the app does not make a date that was set ahead look right.
            val prefs=preferences(context)
            boot=try { Settings.Global.getInt(context.contentResolver,Settings.Global.BOOT_COUNT) } catch(_:Exception) { -1 }
            val known=try { prefs.getLong("bootWall",Long.MIN_VALUE) } catch(_:ClassCastException) { Long.MIN_VALUE }
            bootWall=if(boot>=0 && known!=Long.MIN_VALUE && stored(context,"boot",-1)==boot)known
                else (wall-elapsed).also { if(boot>=0)prefs.edit().putInt("boot",boot).putLong("bootWall",it).apply() }
        }
        return imageCutoff(stored(context,"days",0),wall,elapsed,bootWall)
    }
    private fun folder(context:Context)=File(context.noBackupFilesDir,"images").apply { mkdirs() }
    private fun full(context:Context,name:String)=File(folder(context),"$name.img")
    private fun small(context:Context,name:String)=File(folder(context),"$name.thm")
    /** Names are "time-hash-type"; the type may itself contain a dash. */
    private fun parse(file:File):Image? {
        val name=file.name.removeSuffix(".img");val parts=name.split('-',limit=3)
        val time=parts.getOrNull(0)?.toLongOrNull() ?: return null
        if(parts.size!=3)return null
        return Image(name,time,"image/"+parts[2],ChunkSealer.plainSize(file.length(),HEADER_SIZE))
    }
    private fun valid(name:String)=name.isNotEmpty() && name.all { it.isLetterOrDigit() || it in "-+." } && !name.startsWith(".")
    /** Newest first. Images past "Delete after" are deleted here, so nothing that reads the store can show one. */
    @Synchronized fun list(context:Context):List<Image> {
        val cutoff=cutoff(context)
        val (kept,old)=folder(context).listFiles { file -> file.name.endsWith(".img") }?.mapNotNull(::parse).orEmpty().partition { it.time>=cutoff }
        var gone=false
        old.forEach { if(full(context,it.name).delete())gone=true;small(context,it.name).delete() }
        // Screens and the widget drew these: tell them, away from this lock. Only for a file that really went, so a failed delete cannot repeat this forever.
        if(gone) { count=kept.size;notifyChanged(context) }
        return kept.sortedByDescending { it.time }
    }
    fun find(context:Context,name:String)=if(valid(name))full(context,name).takeIf { it.isFile }?.let(::parse)?.takeIf { it.time>=cutoff(context) } else null
    /**
     * What stands for the image [name] in the link another app gets when it is copied or shared: a digest with a key of its
     * own, derived from the history key, so the link shows neither when the image was saved nor anything of its bytes.
     */
    fun link(context:Context,name:String)=link(linkKey(context),name)
    /** The saved image whose [link] is [value], if it is still kept. */
    fun linked(context:Context,value:String):Image? = try {
        val key=linkKey(context)
        folder(context).listFiles { file -> file.name.endsWith(".img") }?.mapNotNull(::parse)?.firstOrNull { link(key,it.name)==value }?.let { find(context,it.name) }
    } catch(_:Exception) { null }
    private fun linkKey(context:Context)=SecretKeySpec(Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(HistoryKeys.load(context).bytes,"HmacSHA256"));doFinal(LINK_LABEL.toByteArray())
    },"HmacSHA256")
    private fun link(key:SecretKeySpec,name:String)=Mac.getInstance("HmacSHA256").run { init(key);doFinal(name.toByteArray()) }.copyOf(16).joinToString("") { "%02x".format(it) }

    // A key of its own, derived from the history key, so the two stores never share one.
    private fun key(context:Context)=SecretKeySpec(Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(HistoryKeys.load(context).bytes,"HmacSHA256"));doFinal(KEY_LABEL.toByteArray())
    },"AES")
    /** Encrypts into [file] whatever [fill] writes. */
    private fun write(context:Context,file:File,fill:(OutputStream)->Unit) {
        val header=MAGIC+ByteArray(8).also(random::nextBytes)
        FileOutputStream(file).use { out ->
            out.write(header)
            val sealer=ChunkSealer(out,key(context),header,MAX_BYTES)
            fill(sealer);sealer.finish();out.fd.sync()
        }
    }
    /** The decrypted contents of [file]. Reading fails if the file was changed or cut short. */
    private fun read(context:Context,file:File):InputStream? = try {
        val input=DataInputStream(BufferedInputStream(FileInputStream(file),1 shl 16))
        try {
            val header=ByteArray(HEADER_SIZE).also(input::readFully)
            if(!header.copyOf(MAGIC.size).contentEquals(MAGIC))error("IMAGE_FORMAT")
            ChunkOpener(input,key(context),header,MAX_BYTES)
        } catch(error:Exception) { input.close();throw error }
    } catch(_:Exception) { null }
    fun open(context:Context,name:String)=if(valid(name))read(context,full(context,name)) else null

    /**
     * Saves what [input] holds if it is an image, reading at most [wanted] bytes when that is known.
     * One already saved moves to the top instead of being stored twice: an image is known by the bytes
     * it arrived with, also when a lighter copy of it is what gets kept. Copied again while "Image quality"
     * keeps images as they are, one that was saved lighter gives way to the exact picture.
     * [copied] is true for an image that was just copied, which "Image quality" applies to; one that
     * comes back from a backup is kept as it was saved.
     */
    fun add(context:Context,input:InputStream,time:Long=System.currentTimeMillis(),wanted:Long=-1,copied:Boolean=false):Boolean {
        if(limit(context)==0)return false
        // Streamed to its own file first, outside the lock: a large image takes a while.
        val incoming=File(folder(context),"in-${System.nanoTime()}.new")
        var reduced:File?=null
        return try {
            val digest=MessageDigest.getInstance("SHA-256");var total=0L
            write(context,incoming) { out ->
                val chunk=ByteArray(1 shl 16)
                while(wanted<0 || total<wanted) {
                    val read=input.read(chunk,0,if(wanted<0)chunk.size else minOf(chunk.size.toLong(),wanted-total).toInt())
                    if(read<0)break
                    total+=read
                    if(total>MAX_BYTES)error("IMAGE_TOO_LARGE")
                    digest.update(chunk,0,read);out.write(chunk,0,read)
                }
            }
            val hash=digest.digest().take(8).joinToString("") { "%02x".format(it) }
            if(total>0 && copied)reduced=lighter(context,incoming,total,hash)
            total>0 && keep(context,reduced ?: incoming,hash,time,copied && quality(context)==Quality.ORIGINAL)
        } catch(_:Exception) { false } finally { incoming.delete();reduced?.delete() }
    }
    private val encoding=Any()
    /**
     * A lighter copy of the image in [incoming] ([size] bytes) as "Image quality" asks, or null to keep it as copied:
     * the choice is Original, the image is already saved, it moves or cannot be decoded, or the copy came out no smaller.
     * A photo becomes a JPEG, a picture with see-through parts a PNG; PNG and WebP keep their kind.
     */
    private fun lighter(context:Context,incoming:File,size:Long,hash:String):File? {
        val quality=quality(context)
        if(quality==Quality.ORIGINAL || list(context).any { it.name.split('-',limit=3).getOrNull(1)==hash })return null
        // One at a time: several images copied together must not all be decoded at once.
        return synchronized(encoding) {
            val result=File(folder(context),"re-${System.nanoTime()}.new")
            try {
                val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
                read(context,incoming)?.use { BitmapFactory.decodeStream(it,null,bounds) }
                val type=bounds.outMimeType
                if(bounds.outWidth<=0 || bounds.outHeight<=0 || read(context,incoming)?.use { imageStill(type,it) }!=true)return@synchronized null
                // A PNG holds its pixels exactly: written again at the same size it would not get lighter.
                if(type=="image/png" && maxOf(bounds.outWidth,bounds.outHeight)<=quality.longest)return@synchronized null
                // Only these two leave turning the picture upright to whoever shows it; the other kinds arrive upright.
                val turn=if(type=="image/jpeg" || type=="image/webp")read(context,incoming)?.use { upright(it) } else null
                val decoded=read(context,incoming)?.use { BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply {
                    inSampleSize=imageSample(bounds.outWidth,bounds.outHeight,quality.longest)
                }) } ?: return@synchronized null
                val (width,height)=imageFit(decoded.width,decoded.height,quality.longest)
                val matrix=(turn ?: Matrix()).apply { preScale(width.toFloat()/decoded.width,height.toFloat()/decoded.height) }
                val picture=if(matrix.isIdentity)decoded else Bitmap.createBitmap(decoded,0,0,decoded.width,decoded.height,matrix,true)
                val format=when {
                    type=="image/webp"->Bitmap.CompressFormat.WEBP_LOSSY
                    type=="image/png" || picture.hasAlpha()->Bitmap.CompressFormat.PNG
                    else->Bitmap.CompressFormat.JPEG
                }
                // The brighter highlights some cameras save beside a photo can only be written back into a JPEG.
                val brighter=Build.VERSION.SDK_INT>=34 && decoded.hasGainmap() && !(format==Bitmap.CompressFormat.JPEG && picture.hasGainmap())
                var written=false
                if(!brighter)write(context,result) { written=picture.compress(format,quality.level,it) }
                if(picture!==decoded)picture.recycle()
                decoded.recycle()
                if(written && ChunkSealer.plainSize(result.length(),HEADER_SIZE)<size)result else { result.delete();null }
            } catch(_:Exception) { result.delete();null } catch(_:OutOfMemoryError) { result.delete();null }
        }
    }
    /** How a picture must be turned or mirrored to stand the way its orientation tag says, or null if it already does. */
    // The faults lint warns of are in Android versions older than this app runs on, and the app takes no library for this.
    @android.annotation.SuppressLint("ExifInterface")
    private fun upright(input:InputStream):Matrix? = try {
        val matrix=Matrix()
        // The tag's values as the standard numbers them: 2 mirrored, 3 upside down, 4 flipped, 6 and 8 on a side, 5 and 7 on a side and mirrored.
        when(android.media.ExifInterface(input).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION,1)) {
            2->matrix.setScale(-1f,1f)
            3->matrix.setRotate(180f)
            4->matrix.setScale(1f,-1f)
            5->{ matrix.setRotate(90f);matrix.postScale(-1f,1f) }
            6->matrix.setRotate(90f)
            7->{ matrix.setRotate(270f);matrix.postScale(-1f,1f) }
            8->matrix.setRotate(270f)
        }
        matrix.takeUnless { it.isIdentity }
    } catch(_:Exception) { null }
    @Synchronized private fun keep(context:Context,incoming:File,hash:String,time:Long,exact:Boolean=false):Boolean {
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        read(context,incoming)?.use { BitmapFactory.decodeStream(it,null,bounds) }
        if(bounds.outWidth<=0 || bounds.outHeight<=0)return false
        val type=bounds.outMimeType?.takeIf { it.startsWith("image/") }?.substring(6)?.filter { it.isLetterOrDigit() || it in "-+." }?.takeIf { it.isNotEmpty() } ?: return false
        val name="$time-$hash-$type"
        var existing=list(context).firstOrNull { it.name.split('-',limit=3).getOrNull(1)==hash }
        // Sealed the same way, the same bytes make a file of the same length: another length is a lighter copy of this image.
        if(existing!=null && exact && full(context,existing.name).length()!=incoming.length()) {
            full(context,existing.name).delete();small(context,existing.name).delete();existing=null
        }
        if(existing!=null) {
            // A copy made now moves it to the top; an older one from a backup leaves it where it is.
            if(time>existing.time) { full(context,existing.name).renameTo(full(context,name));small(context,existing.name).renameTo(small(context,name)) }
        } else {
            var sample=1
            while(maxOf(bounds.outWidth,bounds.outHeight)/(sample*2)>=THUMB_PX)sample*=2
            val decoded=read(context,incoming)?.use { BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply { inSampleSize=sample }) } ?: return false
            val scale=THUMB_PX.toFloat()/maxOf(decoded.width,decoded.height)
            val thumbnail=if(scale<1f)Bitmap.createScaledBitmap(decoded,maxOf(1,(decoded.width*scale).toInt()),maxOf(1,(decoded.height*scale).toInt()),true) else decoded
            try {
                write(context,small(context,name)) { thumbnail.compress(Bitmap.CompressFormat.WEBP_LOSSY,80,it) }
                if(!incoming.renameTo(full(context,name)))error("IMAGE_NOT_SAVED")
            } catch(error:Exception) { small(context,name).delete();full(context,name).delete();throw error }
            thumbnails.put(hash,thumbnail)
        }
        trim(context);changed(context);return true
    }
    /** Keeps the newest images within the chosen count and a fixed share of storage. */
    @Synchronized private fun trim(context:Context) {
        val limit=limit(context);var total=0L
        list(context).forEachIndexed { index,image ->
            total+=image.size
            if(index>=limit || total>TOTAL_BYTES) { full(context,image.name).delete();small(context,image.name).delete() }
        }
    }
    fun thumbnail(context:Context,image:Image):Bitmap? {
        val hash=image.name.split('-',limit=3).getOrNull(1) ?: return null
        thumbnails.get(hash)?.let { return it }
        return read(context,small(context,image.name))?.use { BitmapFactory.decodeStream(it) }?.also { thumbnails.put(hash,it) }
    }
    /** A screen-sized copy for looking at; the saved file itself is never changed. */
    fun preview(context:Context,image:Image,longest:Int):Bitmap? {
        val file=full(context,image.name)
        val bounds=BitmapFactory.Options().apply { inJustDecodeBounds=true }
        // Reading only the size decodes nothing, so its result says nothing about success.
        (read(context,file) ?: return null).use { BitmapFactory.decodeStream(it,null,bounds) }
        if(bounds.outWidth<=0 || bounds.outHeight<=0)return null
        var sample=1
        while(maxOf(bounds.outWidth,bounds.outHeight)/sample>longest)sample*=2
        return read(context,file)?.use { BitmapFactory.decodeStream(it,null,BitmapFactory.Options().apply { inSampleSize=sample }) }
    }
    /** Deleted images wait here until the Undo notice goes; [names] null means all of them. */
    @Synchronized fun trash(context:Context,names:List<String>?=null) {
        emptyTrash(context)
        list(context).filter { names==null || it.name in names }.forEach { image ->
            for(file in listOf(full(context,image.name),small(context,image.name)))file.renameTo(File(file.path+".del"))
        }
        changed(context)
    }
    @Synchronized fun restoreTrash(context:Context) {
        folder(context).listFiles { file -> file.name.endsWith(".del") }?.forEach { it.renameTo(File(it.path.removeSuffix(".del"))) }
        trim(context);changed(context)
    }
    @Synchronized fun emptyTrash(context:Context) {
        folder(context).listFiles { file -> file.name.endsWith(".del") }?.forEach { it.delete() }
    }
    private fun headed(file:File)=try { file.inputStream().use { input -> ByteArray(MAGIC.size).let { input.read(it)==it.size && it.contentEquals(MAGIC) } } } catch(_:java.io.IOException) { false }
    /** At process start: whatever an interrupted save or delete left behind. */
    @Synchronized fun tidy(context:Context) {
        emptyTrash(context)
        // A file without this format's heading can never be opened; kept, it would only show as an empty tile.
        folder(context).listFiles { file -> file.name.endsWith(".img") && !headed(file) }?.forEach { it.delete() }
        val files=folder(context).listFiles() ?: return
        val kept=files.mapNotNullTo(HashSet()) { it.name.takeIf { name -> name.endsWith(".img") }?.removeSuffix(".img") }
        files.filter { it.name.endsWith(".new") || it.name.endsWith(".tmp") || (it.name.endsWith(".thm") && it.name.removeSuffix(".thm") !in kept) }.forEach { it.delete() }
        count=kept.size
    }
}

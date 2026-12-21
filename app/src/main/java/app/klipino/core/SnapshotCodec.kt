package app.klipino.core

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.MessageDigest

/**
 * Bounded, versioned binary format. Hash is for corruption detection, not encryption.
 *
 * A snapshot is written and read as a stream, one entry at a time, so neither side ever holds the
 * encoded history as a whole: a history may be far larger than what is safe to allocate in one piece.
 */
object SnapshotCodec {
    private const val MAGIC = 0x434C4831 // CLH1: a fixed part of the file format, kept from the app's former name
    private const val VERSION = 4
    private const val HASH_SIZE = 32
    private const val HEADER_SIZE = 56
    /** Working buffer of either direction; the largest single record (a 64 KiB text with its labels) fits in it. */
    private const val BUFFER_SIZE = 1 shl 17

    /** What [read] found: the snapshot, how many entries it holds (also when they were not kept) and its checksum. */
    class Decoded(val snapshot: Snapshot, val count: Int, val checksum: ByteArray)

    fun encode(s: Snapshot): ByteArray = ByteArrayOutputStream(size(s).toInt()).also { write(s, it) }.toByteArray()

    /** Encoded size of [s], checked against the limit. Throws like [write] would, before anything is written. */
    fun size(s: Snapshot): Long {
        validate(s)
        var length=HEADER_SIZE.toLong()+HASH_SIZE
        for(app in s.excludedApps)length+=1+utf8Length(app)
        for(entry in s.entries)length+=entry.encodedSize
        if(length>MAX_SNAPSHOT_BYTES)throw StoreException("SNAPSHOT_TOO_LARGE")
        return length
    }

    /** Streams [s] to [out] and returns the checksum written at its end. */
    fun write(s: Snapshot, out: OutputStream): ByteArray {
        size(s)
        val digest=MessageDigest.getInstance("SHA-256")
        val bytes=ByteArray(BUFFER_SIZE)
        val buffer=ByteBuffer.wrap(bytes)
        fun flush() { digest.update(bytes,0,buffer.position());out.write(bytes,0,buffer.position());buffer.clear() }
        fun room(count:Int) { if(buffer.remaining()<count)flush() }
        buffer.putInt(MAGIC);buffer.putInt(VERSION);buffer.putLong(s.generation);buffer.putInt(s.limit);buffer.putLong(s.nextId)
        buffer.put(if(s.paused)1.toByte() else 0.toByte());buffer.put(s.duplicateMode.value.toByte());buffer.putInt(s.entries.size)
        buffer.put(if(s.captureSensitive)1.toByte() else 0.toByte());buffer.put(if(s.autoDeleteSensitive)1.toByte() else 0.toByte());buffer.putInt(s.sensitiveMinutes)
        buffer.putInt(s.maxAgeDays);buffer.putInt(s.storageMb);buffer.putInt(s.cleanFlags);buffer.putInt(s.excludedApps.size)
        for(app in s.excludedApps) { val name=app.toByteArray(Charsets.UTF_8);room(1+name.size);buffer.put(name.size.toByte());buffer.put(name) }
        for(entry in s.entries) {
            val text=entry.text.toByteArray(Charsets.UTF_8)
            val title=entry.title?.toByteArray(Charsets.UTF_8)
            val folder=entry.folder?.toByteArray(Charsets.UTF_8)
            // Java replaces a lone surrogate with one '?' byte; utf8Length counts it as three.
            val size=21+text.size+(if(entry.expiry==null)0 else 12)+(title?.let { 2+it.size }?:0)+(folder?.let { 2+it.size }?:0)
            if(text.size>MAX_TEXT_BYTES || entry.encodedSize!=size)throw StoreException("INVALID_TEXT")
            room(size)
            buffer.putLong(entry.id);buffer.putLong(entry.timestamp)
            buffer.put(((if(entry.sensitive)1 else 0) or (if(entry.expiry!=null)2 else 0) or (if(entry.pinned)4 else 0) or
                (if(title!=null)8 else 0) or (if(folder!=null)16 else 0)).toByte())
            entry.expiry?.let { buffer.putInt(it.boot);buffer.putLong(it.elapsed) }
            buffer.putInt(text.size);buffer.put(text)
            title?.let { buffer.putShort(it.size.toShort());buffer.put(it) }
            folder?.let { buffer.putShort(it.size.toShort());buffer.put(it) }
        }
        flush()
        return digest.digest().also(out::write)
    }

    fun decode(bytes: ByteArray): Snapshot {
        if (bytes.size < 33 + HASH_SIZE || bytes.size > MAX_SNAPSHOT_BYTES) throw StoreException("SNAPSHOT_SIZE_INVALID")
        // Bytes that are all at hand are checked as a whole before any of them is parsed.
        val bodyLength = bytes.size - HASH_SIZE
        val hash = MessageDigest.getInstance("SHA-256").run { update(bytes, 0, bodyLength); digest() }
        if (!MessageDigest.isEqual(hash, bytes.copyOfRange(bodyLength, bytes.size))) throw StoreException("CHECKSUM_MISMATCH")
        return read(ByteArrayInputStream(bytes)).snapshot
    }

    /** The generation a snapshot claims in its first bytes. Only [read] says whether the snapshot is valid. */
    fun generation(input: InputStream): Long {
        val source=Source(input)
        if(source.int()!=MAGIC || source.int() !in 1..VERSION)throw StoreException("UNSUPPORTED_SNAPSHOT")
        return source.long().also { if(it<1)throw StoreException("INVALID_SNAPSHOT_STATE") }
    }

    /**
     * Reads a snapshot piece by piece and checks all of it. [each] is given every entry in order. With [keep]
     * false the entries are not kept, so a slot can be verified, or compared with the history in memory,
     * without holding a second history. A stream that comes from an encrypted slot has authenticated every
     * piece before it is parsed here; the checksum at the end is checked as well.
     */
    fun read(input: InputStream, keep: Boolean = true, each: ((Int, Entry) -> Unit)? = null): Decoded {
        try {
            val source=Source(input)
            if (source.int() != MAGIC) throw StoreException("UNSUPPORTED_SNAPSHOT")
            val version = source.int()
            if (version !in 1..VERSION) throw StoreException("UNSUPPORTED_SNAPSHOT")
            val generation = source.long(); val limit = source.int(); val nextId = source.long()
            val pausedByte = source.byte()
            if (pausedByte !in 0..1) throw StoreException("INVALID_PAUSE_FLAG")
            val mode = if (version == 1) DuplicateMode.UNIQUE_TEXT else DuplicateMode.fromValue(source.byte())
            val count = source.int()
            if (count !in 0..MAX_ENTRY_COUNT || (version < 4 && count > 500)) throw StoreException("INVALID_ENTRY_COUNT")
            // Versions 1 and 2 had no choice to store, so they take the current default.
            val capture=if(version>=3)source.byte() else if(DEFAULT_CAPTURE_SENSITIVE)1 else 0
            val autoDelete=if(version>=3)source.byte() else 1
            val minutes=if(version>=3)source.int() else 5
            if(capture !in 0..1 || autoDelete !in 0..1)throw StoreException("INVALID_SENSITIVE_POLICY")
            val maxAge=if(version>=4)source.int() else 0
            val storage=if(version>=4)source.int() else 0
            val clean=if(version>=4)source.int() else 0
            val excludedCount=if(version>=4)source.int() else 0
            if(excludedCount !in 0..MAX_EXCLUDED_APPS)throw StoreException("INVALID_EXCLUDED_APPS")
            val excluded=List(excludedCount) { source.string(source.byte() and 0xff) }
            val entries = ArrayList<Entry>(if(keep)minOf(count,100_000) else 0)
            val settings=Snapshot(generation, limit, nextId, pausedByte == 1, entries, mode,capture==1,autoDelete==1,minutes,
                maxAge,storage,clean,excluded).also(::validateSettings)
            var previousId=nextId
            for(index in 0 until count) {
                val id = source.long(); val timestamp = source.long()
                val flags=if(version>=3)source.byte() else 0
                if(flags !in 0..(if(version>=4)31 else 3) || flags and 3==2 || flags and 5==5)throw StoreException("INVALID_SENSITIVE_FLAGS")
                val expiry=if(flags and 2!=0)Expiry(source.int(),source.long()) else null
                val length = source.int()
                if (length !in 1..MAX_TEXT_BYTES) throw StoreException("INVALID_TEXT_LENGTH")
                // A slot that is only being checked gets every check an entry gets, without its text being built.
                val decoded=if(keep || each!=null)source.string(length) else { source.check(length);null }
                val title=if(flags and 8!=0)source.string(source.short()) else null
                val folder=if(flags and 16!=0)source.string(source.short()) else null
                if(decoded==null)validateFields(id,previousId,timestamp,length,flags and 1!=0,expiry,flags and 4!=0,title,folder)
                else {
                    val entry=Entry(id, timestamp, decoded,flags and 1!=0,expiry,flags and 4!=0,title,folder)
                    validateEntry(entry,previousId)
                    if(keep)entries.add(entry)
                    each?.invoke(index,entry)
                }
                previousId=id
            }
            val checksum=source.checksum()
            if(!MessageDigest.isEqual(checksum,source.trailer()))throw StoreException("CHECKSUM_MISMATCH")
            return Decoded(settings,count,checksum)
        } catch (e: StoreException) { throw e
        } catch (_: java.nio.charset.CharacterCodingException) { throw StoreException("MALFORMED_SNAPSHOT")
        // A failure to read the file is not a damaged snapshot: it is passed on as it is.
        } catch (e: IOException) { throw e
        } catch (_: Exception) { throw StoreException("MALFORMED_SNAPSHOT") }
    }

    /** Buffered reading that hashes exactly the bytes the snapshot body consumed, a buffer at a time. */
    private class Source(private val input: InputStream) {
        private val digest=MessageDigest.getInstance("SHA-256")
        private val bytes=ByteArray(BUFFER_SIZE)
        private val view=ByteBuffer.wrap(bytes)
        private var at=0
        private var end=0
        private var hashed=0
        private var total=0L
        private var ended=false
        /** Makes [count] bytes available at [at]. A snapshot that ends before them is cut short. */
        private fun need(count:Int) {
            if(end-at>=count)return
            digest.update(bytes,hashed,at-hashed)
            bytes.copyInto(bytes,0,at,end);end-=at;at=0;hashed=0
            while(end<count) {
                val n=if(ended)-1 else input.read(bytes,end,bytes.size-end)
                if(n<0) { ended=true;throw StoreException("SNAPSHOT_TRUNCATED") }
                end+=n;total+=n
                if(total>MAX_SNAPSHOT_BYTES)throw StoreException("SNAPSHOT_SIZE_INVALID")
            }
        }
        fun byte():Int { need(1);return bytes[at++].toInt() }
        fun short():Int { need(2);return (view.getShort(at).toInt() and 0xffff).also { at+=2 } }
        fun int():Int { need(4);return view.getInt(at).also { at+=4 } }
        fun long():Long { need(8);return view.getLong(at).also { at+=8 } }
        /**
         * Text is strict UTF-8. Plain ASCII, most of what people copy, always is, and is turned into text in one step.
         * Anything else is decoded, and bytes that are not well formed are repaired while decoding: repaired text
         * does not turn back into the same bytes, so it is found by turning it back.
         */
        @Suppress("DEPRECATION","PLATFORM_CLASS_MAPPED_TO_KOTLIN")
        fun string(length:Int):String {
            if(length<0 || length>MAX_TEXT_BYTES)throw StoreException("INVALID_TEXT_LENGTH")
            need(length)
            return (if(plain(length))java.lang.String(bytes,0,at,length) as String else exact(length)).also { at+=length }
        }
        /** Checks text like [string] does, without keeping it. */
        fun check(length:Int) {
            if(length<0 || length>MAX_TEXT_BYTES)throw StoreException("INVALID_TEXT_LENGTH")
            need(length)
            if(!plain(length))exact(length)
            at+=length
        }
        private fun plain(length:Int):Boolean {
            var seen=0
            for(i in at until at+length)seen=seen or bytes[i].toInt()
            return seen and 0x80==0
        }
        private fun exact(length:Int):String {
            val text=String(bytes,at,length,Charsets.UTF_8)
            val again=text.toByteArray(Charsets.UTF_8)
            var same=again.size==length;var i=0
            while(same && i<length) { same=again[i]==bytes[at+i];i++ }
            if(!same)throw StoreException("MALFORMED_SNAPSHOT")
            return text
        }
        /** Hash of everything consumed so far: the snapshot body. */
        fun checksum():ByteArray { digest.update(bytes,hashed,at-hashed);hashed=at;return digest.digest() }
        /** The stored hash, which must be the last thing in the stream. */
        fun trailer():ByteArray {
            need(HASH_SIZE)
            val stored=bytes.copyOfRange(at,at+HASH_SIZE);at+=HASH_SIZE
            if(at!=end || (!ended && input.read()!=-1))throw StoreException("TRAILING_DATA")
            return stored
        }
    }

    private fun validate(s: Snapshot) {
        validateSettings(s)
        var previousId = s.nextId
        for (entry in s.entries) {
            validateEntry(entry, previousId)
            // A text that cannot be written back exactly must be refused before the slot is touched, not part way through it.
            if (!entry.storable) throw StoreException("INVALID_TEXT")
            previousId = entry.id
        }
    }

    private fun validateSettings(s: Snapshot) {
        // Pinned entries are kept beyond the limit, so the count is bounded only by the byte budget.
        if (s.generation < 1 || !validLimit(s.limit) || s.nextId < 1 || s.entries.size > MAX_ENTRY_COUNT) throw StoreException("INVALID_SNAPSHOT_STATE")
        if(s.sensitiveMinutes !in 1..1440)throw StoreException("INVALID_SENSITIVE_POLICY")
        if(s.maxAgeDays !in 0..3650 || !validStorage(s.storageMb) || s.cleanFlags !in 0..3 ||
            s.excludedApps.size>MAX_EXCLUDED_APPS || s.excludedApps.any { it.isEmpty() || it.length>255 || utf8Length(it)>255 })
            throw StoreException("INVALID_SETTINGS")
    }

    /** [previousId] is the id of the entry before this one, or the snapshot's next id for the first. */
    private fun validateEntry(entry: Entry, previousId: Long) =
        validateFields(entry.id,previousId,entry.timestamp,entry.text.length,entry.sensitive,entry.expiry,entry.pinned,entry.title,entry.folder)

    /** [textLength] is the text's length in characters, or in bytes, which is never less, where the text was not built. */
    private fun validateFields(id: Long, previousId: Long, timestamp: Long, textLength: Int, sensitive: Boolean, expiry: Expiry?,
        pinned: Boolean, title: String?, folder: String?) {
        if (id <= 0 || id >= previousId || timestamp < 0 || textLength == 0) throw StoreException("INVALID_ENTRY")
        // decode already checked byte length and strict UTF-8. encode checks
        // byte length and surrogate validity while obtaining its text bytes.
        if (textLength > MAX_TEXT_BYTES) throw StoreException("INVALID_TEXT")
        if(expiry!=null && (!sensitive || expiry.boot<0 || expiry.elapsed<=0))throw StoreException("INVALID_EXPIRY")
        if(pinned && sensitive)throw StoreException("INVALID_ENTRY")
        if(title!=null && (title.isEmpty() || title.length>MAX_TITLE_LENGTH) ||
            folder!=null && (folder.isEmpty() || folder.length>MAX_FOLDER_LENGTH))throw StoreException("INVALID_ENTRY")
    }
}

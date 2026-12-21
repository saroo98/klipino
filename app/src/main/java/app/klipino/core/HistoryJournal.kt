package app.klipino.core

import java.io.Closeable
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Append-only encrypted journal of new entries saved since the last full snapshot.
 *
 * A capture then costs one small write and one fsync instead of re-encrypting and rewriting
 * the whole history. Every full snapshot write resets the journal, so it stays small.
 *
 * Layout, written only with positional I/O (the shell helper can't truncate app files):
 *  - header, [HEADER] bytes: magic CHJ1 | version | base generation | random salt (16) | zeros
 *  - records from [HEADER]: length (4) | nonce (12) | AES-256-GCM(record)
 * The associated data binds magic, version, storage identity, owner, base generation, salt and the
 * record index. A record therefore only replays on top of the exact snapshot it extends, in order.
 * Replay stops at the first record that does not authenticate: a torn tail is a copy that was
 * never acknowledged, the same guarantee a torn snapshot write gives.
 */
class HistoryJournal(private val file: RandomAccess, dataKey: ByteArray, storageId: ByteArray,
    applicationId: String) : Closeable {
    private var key: SecretKeySpec? = SecretKeySpec(dataKey.copyOf(), "AES")
    private val owner = applicationId.toByteArray(Charsets.UTF_8)
    private val storage = storageId.copyOf()
    private var salt = ByteArray(16)
    /** Generation the records extend, or -1 before a valid header is known. */
    var base = -1L; private set
    var records = 0; private set
    var end = HEADER.toLong(); private set
    /** Until a reset completes, or after a failed append, bytes past [end] may hold old records. */
    private var tailUnknown = true
    val full get() = records >= MAX_RECORDS || end >= MAX_BYTES

    init {
        require(dataKey.size == 32 && storageId.size == 16 && owner.size in 1..256)
    }

    private class Scan(val entries: List<Entry>, val base: Long, val salt: ByteArray, val end: Long)

    /** Entries appended on top of [generation]. A journal for another generation is stale: empty. */
    fun load(generation: Long): List<Entry> {
        val scan = scan(generation)
        base = scan.base; salt = scan.salt; records = scan.entries.size; end = scan.end
        return scan.entries
    }

    /** What a fresh start would replay, without moving this writer's position. */
    fun peek(generation: Long): List<Entry> = scan(generation).entries

    private fun scan(generation: Long): Scan {
        val empty = Scan(emptyList(), -1, salt, HEADER.toLong())
        val size = file.size()
        if (size < HEADER || generation < 1) return empty
        val header = ByteArray(HEADER).also { readFully(0, it) }
        val input = ByteBuffer.wrap(header)
        if (input.int != MAGIC || input.int != VERSION) return empty
        val headerBase = input.long
        val headerSalt = ByteArray(16).also(input::get)
        if (headerBase != generation) return empty
        val loaded = ArrayList<Entry>()
        var at = HEADER.toLong()
        val lengthBytes = ByteArray(4)
        while (loaded.size < MAX_RECORDS && at + 4 <= size) {
            readFully(at, lengthBytes)
            val length = ByteBuffer.wrap(lengthBytes).int
            if (length !in MIN_SEALED..MAX_SEALED || at + 4 + length > size) break
            val sealed = ByteArray(length).also { readFully(at + 4, it) }
            val entry = open(sealed, headerBase, headerSalt, loaded.size)?.let(::decodeEntry) ?: break
            loaded.add(entry)
            at += 4 + length
        }
        return Scan(loaded, headerBase, headerSalt, at)
    }

    /** Starts an empty journal on top of [generation] and erases older records. */
    fun reset(generation: Long) {
        require(generation >= 1)
        val oldEnd = minOf(if (tailUnknown) maxOf(end, file.size()) else end, MAX_BYTES + 4L + MAX_SEALED)
        val fresh = ByteArray(16).also(random::nextBytes)
        val header = ByteBuffer.allocate(HEADER).putInt(MAGIC).putInt(VERSION).putLong(generation).put(fresh).array()
        // Invalidate first, so a crash part way never leaves old records under a header they match.
        base = -1
        writeFully(0, header)
        val zeros = ByteArray(64 * 1024)
        var at = HEADER.toLong()
        while (at < oldEnd) {
            val count = minOf(zeros.size.toLong(), oldEnd - at).toInt()
            writeFully(at, zeros, count); at += count
        }
        file.sync()
        salt = fresh; base = generation; records = 0; end = HEADER.toLong(); tailUnknown = false
    }

    /** Durably appends [entry] on top of [base]. */
    fun append(entry: Entry) {
        check(base >= 1 && !full) { "JOURNAL_NOT_READY" }
        require(!entry.sensitive && entry.expiry == null)
        val sealed = seal(encodeEntry(entry), records)
        val framed = ByteBuffer.allocate(4 + sealed.size).putInt(sealed.size).put(sealed).array()
        try { writeFully(end, framed); file.sync() } catch (error: java.io.IOException) { tailUnknown = true; throw error }
        end += framed.size; records++
    }

    private fun associated(base: Long, salt: ByteArray, index: Int) = ByteBuffer.allocate(4 + 4 + 16 + 4 + owner.size + 8 + 16 + 4)
        .putInt(MAGIC).putInt(VERSION).put(storage).putInt(owner.size).put(owner)
        .putLong(base).put(salt).putInt(index).array()

    private fun seal(plain: ByteArray, index: Int): ByteArray {
        val nonce = ByteArray(12).also(random::nextBytes)
        val encrypted = try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.ENCRYPT_MODE, key ?: throw StoreException("HISTORY_KEY_CLOSED"), GCMParameterSpec(128, nonce))
                updateAAD(associated(base, salt, index)); doFinal(plain)
            }
        } catch (_: GeneralSecurityException) { throw StoreException("HISTORY_ENCRYPTION_FAILED") }
        return nonce + encrypted
    }

    private fun open(sealed: ByteArray, base: Long, salt: ByteArray, index: Int): ByteArray? = try {
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key ?: throw StoreException("HISTORY_KEY_CLOSED"), GCMParameterSpec(128, sealed, 0, 12))
            updateAAD(associated(base, salt, index)); doFinal(sealed, 12, sealed.size - 12)
        }
    } catch (_: GeneralSecurityException) { null }

    private fun encodeEntry(entry: Entry): ByteArray {
        val text = entry.text.toByteArray(Charsets.UTF_8)
        val title = entry.title?.toByteArray(Charsets.UTF_8)
        val folder = entry.folder?.toByteArray(Charsets.UTF_8)
        if (text.isEmpty() || text.size > MAX_TEXT_BYTES || (title?.size ?: 0) > MAX_LABEL_BYTES || (folder?.size ?: 0) > MAX_LABEL_BYTES)
            throw StoreException("INVALID_TEXT")
        // Same check as the snapshot: a lone surrogate would be stored as '?' here and then be refused
        // by every later full save.
        if (21 + text.size + (title?.let { 2 + it.size } ?: 0) + (folder?.let { 2 + it.size } ?: 0) != entry.encodedSize)
            throw StoreException("INVALID_TEXT")
        val flags = (if (entry.pinned) 4 else 0) or (if (title != null) 8 else 0) or (if (folder != null) 16 else 0)
        return ByteBuffer.allocate(22 + text.size + (title?.let { 2 + it.size } ?: 0) + (folder?.let { 2 + it.size } ?: 0))
            .put(TYPE_ADD).putLong(entry.id).putLong(entry.timestamp).put(flags.toByte()).putInt(text.size).put(text)
            .apply { title?.let { putShort(it.size.toShort()).put(it) }; folder?.let { putShort(it.size.toShort()).put(it) } }.array()
    }

    private fun decodeEntry(plain: ByteArray): Entry? = try {
        val input = ByteBuffer.wrap(plain)
        if (input.get() != TYPE_ADD) null else {
            val id = input.long; val time = input.long; val flags = input.get().toInt()
            val decoder = Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
            fun string(length: Int): String {
                require(length in 0..input.remaining())
                val slice = input.slice().apply { limit(length) }
                return decoder.reset().decode(slice).toString().also { input.position(input.position() + length) }
            }
            val length = input.int
            if (id < 1 || time < 0 || flags and 3 != 0 || flags !in 0..31 || length !in 1..MAX_TEXT_BYTES) null
            else {
                val text = string(length)
                val title = if (flags and 8 != 0) string(input.short.toInt() and 0xffff) else null
                val folder = if (flags and 16 != 0) string(input.short.toInt() and 0xffff) else null
                if (input.hasRemaining() || title?.isEmpty() == true || folder?.isEmpty() == true) null
                else Entry(id, time, text, pinned = flags and 4 != 0, title = title, folder = folder)
            }
        }
    } catch (_: Exception) { null }

    private fun readFully(offset: Long, bytes: ByteArray) {
        var done = 0
        while (done < bytes.size) {
            val count = file.read(offset + done, bytes, done, bytes.size - done)
            if (count <= 0) throw StoreException("JOURNAL_TRUNCATED")
            done += count
        }
    }

    private fun writeFully(offset: Long, bytes: ByteArray, length: Int = bytes.size) {
        var done = 0
        while (done < length) {
            val count = file.write(offset + done, bytes, done, length - done)
            if (count <= 0) throw java.io.IOException("WRITE_MADE_NO_PROGRESS")
            done += count
        }
    }

    override fun close() { key = null; file.close() }

    companion object {
        const val HEADER = 64
        const val MAX_RECORDS = 512
        const val MAX_BYTES = 4L * 1024 * 1024
        private const val MAGIC = 0x43484A31 // CHJ1: a fixed part of the file format, kept from the app's former name
        private const val VERSION = 1
        private const val TYPE_ADD: Byte = 1
        private const val MIN_SEALED = 12 + 16 + 23
        private const val MAX_LABEL_BYTES = 1024
        private const val MAX_SEALED = 12 + 16 + 22 + MAX_TEXT_BYTES + 2 * (2 + MAX_LABEL_BYTES)
        private val random = SecureRandom()
    }
}

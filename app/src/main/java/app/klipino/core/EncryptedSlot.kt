package app.klipino.core

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encryption surrounds the existing snapshot and durable framing. No plaintext writes.
 *
 * Version 2, written from the first save on, is sealed in authenticated 1 MiB chunks (the backup's
 * construction), so a snapshot is never held whole, neither as plaintext nor as ciphertext:
 *
 *     "CLE1" | version i32 = 2 | salt[16] | noncePrefix[8] | chunks
 *
 * Every write draws a new salt and uses a key of its own, HMAC-SHA256(data key, "ClipHistory slot" | salt),
 * so no nonce can repeat however often the slot is rewritten. Each chunk authenticates the storage
 * identity, the owner, the slot, the salt, its own place in the file and whether it is the last one:
 * a chunk that is moved, dropped, cut short, taken from the other slot or left over from an earlier
 * write does not open. The generation is part of the snapshot inside, as before.
 *
 * Version 1, one AES-256-GCM message for the whole snapshot, is still read.
 */
class EncryptedSlot(
    private val slot: Slot, dataKey: ByteArray, storageId: ByteArray,
    applicationId: String, slotId: Int, private val allowLegacy: Boolean = false
) : Slot {
    private var key: SecretKeySpec? = SecretKeySpec(dataKey, "AES")
    private val associated: ByteArray
    /** What version 2 authenticates before the salt and nonce prefix of one write. */
    private val chunkContext: ByteArray
    init {
        require(dataKey.size == 32 && storageId.size == 16 && slotId in 0..1)
        val owner = applicationId.toByteArray(Charsets.UTF_8)
        require(owner.size in 1..256)
        fun context(version: Int) = ByteBuffer.allocate(8 + 16 + 1 + 4 + owner.size)
            .putInt(MAGIC).putInt(version).put(storageId).put(slotId.toByte())
            .putInt(owner.size).put(owner).array()
        associated = context(VERSION_WHOLE); chunkContext = context(VERSION)
    }
    override fun read(): ByteArray = open()?.use { it.readBytes() } ?: byteArrayOf()
    /** The snapshot as a stream. Version 2 opens a chunk at a time; anything older is small and is read whole. */
    override fun open(): InputStream? {
        val raw = slot.open() ?: return null
        var chunked = false
        try {
            val data = DataInputStream(raw)
            val head = ByteArray(8)
            val current = try { data.readFully(head); ByteBuffer.wrap(head).let { it.int == MAGIC && it.int == VERSION } } catch (_: EOFException) { false }
            if (current) {
                val fresh = ByteArray(SALT_SIZE + PREFIX_SIZE)
                try { data.readFully(fresh) } catch (_: EOFException) { throw StoreException("ENCRYPTED_SIZE_INVALID") }
                return Checked(ChunkOpener(data, writeKey(fresh), chunkContext + fresh, MAX_SNAPSHOT_BYTES.toLong())).also { chunked = true }
            }
        } finally { if (!chunked) raw.close() }
        return whole().inputStream()
    }
    /** A version 1 file, or a snapshot from before encryption while that is still allowed. */
    private fun whole(): ByteArray {
        val bytes = slot.read()
        if (!isEncrypted(bytes)) {
            if (allowLegacy) { SnapshotCodec.decode(bytes); return bytes }
            throw StoreException("ENCRYPTED_HISTORY_REQUIRED")
        }
        if (bytes.size !in (OVERHEAD + 1)..MAX_WHOLE_BYTES) throw StoreException("ENCRYPTED_SIZE_INVALID")
        val input = ByteBuffer.wrap(bytes)
        input.int
        if (input.int != VERSION_WHOLE) throw StoreException("UNSUPPORTED_ENCRYPTION_VERSION")
        val nonce = ByteArray(12).also(input::get)
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, key ?: throw StoreException("HISTORY_KEY_CLOSED"), GCMParameterSpec(128, nonce))
                updateAAD(associated)
                doFinal(bytes, 20, bytes.size - 20)
            }
        } catch (_: GeneralSecurityException) { throw StoreException("HISTORY_AUTHENTICATION_FAILED") }
    }
    override fun writeAndSync(bytes: ByteArray) {
        if (bytes.isEmpty() || bytes.size > MAX_SNAPSHOT_BYTES) throw StoreException("SNAPSHOT_SIZE_INVALID")
        writeAndSync { out: OutputStream -> out.write(bytes) }
    }
    override fun writeAndSync(fill: (OutputStream) -> Unit) {
        val fresh = ByteArray(SALT_SIZE + PREFIX_SIZE).also(random::nextBytes)
        val sealing = writeKey(fresh)
        slot.writeAndSync { out: OutputStream ->
            out.write(ByteBuffer.allocate(8).putInt(MAGIC).putInt(VERSION).array()); out.write(fresh)
            val sealer = ChunkSealer(out, sealing, chunkContext + fresh, MAX_SNAPSHOT_BYTES.toLong())
            try { fill(sealer); sealer.finish() }
            catch (_: BackupException) { throw StoreException("SNAPSHOT_SIZE_INVALID") }
            catch (_: GeneralSecurityException) { throw StoreException("HISTORY_ENCRYPTION_FAILED") }
        }
    }
    /** The key of one write. [fresh] starts with that write's salt. */
    private fun writeKey(fresh: ByteArray): SecretKeySpec {
        val data = key ?: throw StoreException("HISTORY_KEY_CLOSED")
        val derived = try {
            Mac.getInstance("HmacSHA256").run { init(SecretKeySpec(data.encoded, "HmacSHA256")); update(KEY_LABEL); update(fresh, 0, SALT_SIZE); doFinal() }
        } catch (_: GeneralSecurityException) { throw StoreException("HISTORY_ENCRYPTION_FAILED") }
        try { return SecretKeySpec(derived, "AES") } finally { derived.fill(0) }
    }
    /** Reports a chunk that does not open the way the rest of the store reports a damaged snapshot. */
    private class Checked(private val opener: InputStream) : InputStream() {
        override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff }
        override fun read(b: ByteArray, off: Int, len: Int): Int = try { opener.read(b, off, len) }
            catch (error: BackupException) { throw StoreException(if (error.reason == "TOO_LARGE") "ENCRYPTED_SIZE_INVALID" else "HISTORY_AUTHENTICATION_FAILED") }
        override fun close() = opener.close()
    }
    override fun close() { key = null; slot.close() }
    companion object {
        private const val MAGIC = 0x434C4531 // CLE1: a fixed part of the file format, kept from the app's former name
        private const val VERSION = 2
        private const val VERSION_WHOLE = 1
        private const val SALT_SIZE = 16
        private const val PREFIX_SIZE = 8
        /** A fixed part of the file format, kept from the app's former name, so histories saved before still open. */
        private val KEY_LABEL = "ClipHistory slot".toByteArray()
        const val OVERHEAD = 36 // version 1: version header + nonce + authentication tag
        /** Largest version 1 file: such files were only written while a history was at most 32 MiB. */
        private const val MAX_WHOLE_BYTES = 33 * 1024 * 1024 + OVERHEAD
        /** Largest file of either version: the header, the largest snapshot and the overhead of its chunks. */
        val MAX_ENCRYPTED_BYTES = (8 + SALT_SIZE + PREFIX_SIZE + ChunkSealer.sealedSize(MAX_SNAPSHOT_BYTES.toLong())).toInt()
        private val random = SecureRandom()
        fun isEncrypted(bytes: ByteArray) = bytes.size >= 4 && ByteBuffer.wrap(bytes, 0, 4).int == MAGIC
    }
}

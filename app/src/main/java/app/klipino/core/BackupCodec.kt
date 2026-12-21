package app.klipino.core

import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.time.ZoneId
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** One image for a backup: when it was copied, and a way to read its file. */
class BackupImage(val time: Long, val open: () -> InputStream)

/**
 * Password-encrypted backup, streamed in 1 MiB AES-256-GCM chunks.
 *
 *     header = "CHBK" | version u8 | iterations i32 | salt[16] | noncePrefix[8]     (33 bytes)
 *     chunk  = last u8 (0|1) | length i32 (ciphertext + 16-byte tag, 16..1 MiB+16) | ciphertext+tag
 *
 * key = PBKDF2WithHmacSHA256(password, salt, iterations, 256). Chunk i uses nonce = noncePrefix | i (i32)
 * and AAD = header | i (i32) | last, so reordering, dropping, truncating or appending chunks fails.
 * Every chunk is authenticated before its plaintext is parsed; nothing may follow the last chunk.
 *
 * Version 1 plaintext is the JSON export. Version 2 is written only when images are included:
 *
 *     imageCount i32 | blocks(JSON export) | imageCount x ( time i64 | blocks(image file) )
 *     blocks = ( length i32 (1..64 KiB) | bytes )* | end i32 (0, or -1 if the image could not be read in full)
 *
 * The JSON export may end with the chip colours ("chip_colors", see [HistoryExport.write]) and the settings ("settings",
 * [BackupSettings]). They do not change the version: a reader that predates them skips the field and restores everything
 * else, where a new version would refuse the file.
 *
 * Versions 3 and 4 are versions 1 and 2 with sensitive entries in the JSON export ("sensitive", with their "expires" deadline).
 * They are written only when a backup holds sensitive text, so a reader that predates them refuses the file instead of
 * restoring passwords as ordinary text. Every backup without sensitive text is written as before.
 */
object BackupCodec {
    /** A fixed part of the file format, kept from the app's former name, so older backups and exports still open. */
    const val EXTENSION = "chbackup"
    const val MIME = "application/octet-stream"
    const val DEFAULT_ITERATIONS = 600_000
    const val MIN_PASSWORD_LENGTH = 8
    /**
     * Plaintext cap, enforced on both sides so we never write a backup we would refuse to read.
     * The JSON of a history is larger than its snapshot; the cap keeps the room it always had, two and a half times the largest one.
     */
    const val MAX_PLAINTEXT_BYTES = MAX_SNAPSHOT_BYTES / 2 * 5
    /** Images in one backup, and the size of the largest one; enforced on both sides like the text cap. */
    const val MAX_IMAGES = 1000
    const val MAX_IMAGE_BYTES = 64L shl 20
    private const val MAX_WITH_IMAGES_BYTES = MAX_PLAINTEXT_BYTES + (1L shl 30)
    private const val MIN_ITERATIONS = 10_000
    private const val MAX_ITERATIONS = 10_000_000
    private const val VERSION: Byte = 1
    private const val VERSION_IMAGES: Byte = 2
    private const val VERSION_SENSITIVE: Byte = 3
    private const val VERSION_SENSITIVE_IMAGES: Byte = 4
    private const val HEADER_SIZE = 33
    private const val SALT_OFFSET = 9
    private const val BLOCK_SIZE = 1 shl 16
    internal const val DAMAGED = "WRONG_PASSWORD_OR_DAMAGED"
    private const val UNREADABLE = "IMAGE_UNREADABLE"
    /** CHBK: a fixed part of the file format, kept from the app's former name, so older backups still open. */
    private val MAGIC = byteArrayOf('C'.code.toByte(), 'H'.code.toByte(), 'B'.code.toByte(), 'K'.code.toByte())

    /**
     * A decrypted backup. Its entries, chip colours and settings (null in a backup made before them) are ready; its images are
     * streamed once, in file order, by [images]. [exportedAt] is when it was made, 0 if unknown.
     */
    class Opened internal constructor(val entries: List<ExportEntry>, val imageCount: Int, private val plain: DataInputStream,
                                      val colors: ChipColorSet = ChipColorSet(), val settings: BackupSettings? = null, val exportedAt: Long = 0) : Closeable {
        private var read = false
        /** Hands each image to [take] as a stream that ends with that image. A damaged file throws BackupException. */
        fun images(take: (time: Long, bytes: InputStream) -> Unit) {
            if (read || imageCount == 0) return
            read = true
            try {
                repeat(imageCount) {
                    val time = plain.readLong()
                    val blocks = BlockInput(plain, MAX_IMAGE_BYTES)
                    try { take(time, blocks) } finally { blocks.drain() }
                }
                if (plain.read() != -1) throw BackupException(DAMAGED)
            } catch (_: EOFException) { throw BackupException(DAMAGED) }
        }
        override fun close() = plain.close()
    }

    /** Returns how many of [images] went in whole; one that could not be read is left out, not fatal. [colors] and [settings] travel in the JSON export. */
    fun encrypt(entries: List<ExportEntry>, password: CharArray, out: OutputStream, exportedAt: Long,
                random: SecureRandom = SecureRandom(), iterations: Int = DEFAULT_ITERATIONS, images: List<BackupImage> = emptyList(),
                colors: ChipColorSet = ChipColorSet(), settings: BackupSettings? = null): Int {
        require(password.size >= MIN_PASSWORD_LENGTH) { "Password too short" }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) { "Iterations out of range" }
        require(images.size <= MAX_IMAGES) { "Too many images" }
        val sensitive = entries.any { it.sensitive }
        val version = when { images.isEmpty() -> if (sensitive) VERSION_SENSITIVE else VERSION; sensitive -> VERSION_SENSITIVE_IMAGES; else -> VERSION_IMAGES }
        val header = ByteBuffer.allocate(HEADER_SIZE).put(MAGIC).put(version).putInt(iterations)
            .put(ByteArray(16).also(random::nextBytes)).put(ByteArray(8).also(random::nextBytes)).array()
        val sealer = ChunkSealer(out, deriveKey(password, header, iterations), header,
            if (images.isEmpty()) MAX_PLAINTEXT_BYTES.toLong() else MAX_WITH_IMAGES_BYTES)
        out.write(header)
        var whole = 0
        if (images.isEmpty()) HistoryExport.write(HistoryExport.Format.JSON, entries, sealer, exportedAt, colors = colors, settings = settings)
        else {
            sealer.write(ByteBuffer.allocate(4).putInt(images.size).array())
            BlockOutput(sealer, MAX_PLAINTEXT_BYTES.toLong()).let { HistoryExport.write(HistoryExport.Format.JSON, entries, it, exportedAt, colors = colors, settings = settings); it.end(true) }
            val buffer = ByteArray(BLOCK_SIZE)
            for (image in images) {
                sealer.write(ByteBuffer.allocate(8).putLong(image.time).array())
                val blocks = BlockOutput(sealer, MAX_IMAGE_BYTES)
                // An image that cannot be read is marked as such; it must not make the whole backup fail.
                val input = try { image.open() } catch (_: IOException) { null }
                var complete = false
                try {
                    while (input != null) {
                        val n = try { input.read(buffer) } catch (_: IOException) { break }
                        if (n < 0) { complete = true; break }
                        blocks.write(buffer, 0, n)
                    }
                } finally { try { input?.close() } catch (_: IOException) { } }
                blocks.end(complete)
                if (complete) whole++
            }
        }
        sealer.finish()
        out.flush()
        return whole
    }

    /** Throws BackupException with reason NOT_A_BACKUP, UNSUPPORTED_VERSION, WRONG_PASSWORD_OR_DAMAGED, TOO_LARGE. */
    fun decrypt(input: InputStream, password: CharArray, maxEntries: Int = MAX_ENTRY_COUNT): List<ExportEntry> = open(input, password, maxEntries).entries

    /** Like [decrypt], and leaves [input] positioned for [Opened.images]. The caller closes [input]. */
    fun open(input: InputStream, password: CharArray, maxEntries: Int = MAX_ENTRY_COUNT): Opened {
        val data = DataInputStream(input)
        val header = ByteArray(HEADER_SIZE)
        fun fill(from: Int, to: Int) = try { data.readFully(header, from, to - from) } catch (_: EOFException) { throw BackupException("NOT_A_BACKUP") }
        fill(0, MAGIC.size + 1)
        if (!isBackup(header)) throw BackupException("NOT_A_BACKUP")
        val version = header[MAGIC.size]
        val withImages = version == VERSION_IMAGES || version == VERSION_SENSITIVE_IMAGES
        if (version != VERSION && version != VERSION_SENSITIVE && !withImages) throw BackupException("UNSUPPORTED_VERSION")
        fill(MAGIC.size + 1, HEADER_SIZE)
        val iterations = ByteBuffer.wrap(header, MAGIC.size + 1, 4).int
        if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) throw BackupException("NOT_A_BACKUP")
        val key = try { deriveKey(password, header, iterations) }
            catch (_: GeneralSecurityException) { throw BackupException(DAMAGED) }
            catch (_: IllegalArgumentException) { throw BackupException(DAMAGED) } // e.g. empty password on some providers
        val plain = DataInputStream(ChunkOpener(data, key, header, if (withImages) MAX_WITH_IMAGES_BYTES else MAX_PLAINTEXT_BYTES.toLong()))
        return try {
            fun opened(json: InputStream, count: Int) = HistoryExport.readJsonWhole(json, maxEntries).let { Opened(it.entries, count, plain, it.colors, it.settings, it.exportedAt) }
            if (!withImages) opened(plain, 0)
            else {
                val count = plain.readInt()
                if (count !in 1..MAX_IMAGES) throw BackupException(DAMAGED)
                opened(BlockInput(plain, MAX_PLAINTEXT_BYTES.toLong()), count)
            }
        } catch (e: BackupException) { throw if (e.reason == "NOT_AN_EXPORT") BackupException(DAMAGED) else e }
        catch (_: EOFException) { throw BackupException(DAMAGED) }
    }

    /** True if the bytes start with the backup magic. */
    fun isBackup(header: ByteArray): Boolean = header.size >= MAGIC.size && MAGIC.indices.all { header[it] == MAGIC[it] }

    fun fileName(exportedAt: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        "Klipino-backup-${HistoryExport.fileStamp(exportedAt, zone)}.$EXTENSION"

    private fun deriveKey(password: CharArray, header: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password, header.copyOfRange(SALT_OFFSET, SALT_OFFSET + 16), iterations, 256)
        try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try { return SecretKeySpec(bytes, "AES") } finally { bytes.fill(0) }
        } finally { spec.clearPassword() }
    }

    /** Writes a stream as length-prefixed blocks, so its end is known without knowing its size first. */
    private class BlockOutput(private val out: OutputStream, private val limit: Long) : OutputStream() {
        private val buffer = ByteArray(BLOCK_SIZE)
        private var size = 0
        private var total = 0L
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            total += len
            if (total > limit) throw BackupException("TOO_LARGE")
            var from = off
            while (from < off + len) {
                if (size == BLOCK_SIZE) block()
                val n = minOf(off + len - from, BLOCK_SIZE - size)
                b.copyInto(buffer, size, from, from + n); size += n; from += n
            }
        }
        private fun block() {
            if (size > 0) { out.write(ByteBuffer.allocate(4).putInt(size).array()); out.write(buffer, 0, size); size = 0 }
        }
        fun end(complete: Boolean) { block(); out.write(ByteBuffer.allocate(4).putInt(if (complete) 0 else -1).array()) }
    }

    /** Reads one run of blocks and reports its end; an image its writer could not finish fails at that point. */
    private class BlockInput(private val input: DataInputStream, private val limit: Long) : InputStream() {
        private var left = 0
        private var total = 0L
        private var ended = false
        private var unreadable = false
        override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (len == 0) return 0
            try {
                if (left == 0 && !ended) when (val next = input.readInt()) {
                    0 -> ended = true
                    -1 -> { ended = true; unreadable = true }
                    in 1..BLOCK_SIZE -> { left = next; total += next; if (total > limit) throw BackupException("TOO_LARGE") }
                    else -> throw BackupException(DAMAGED)
                }
                if (ended) { if (unreadable) throw BackupException(UNREADABLE); return -1 }
                val n = input.read(b, off, minOf(len, left))
                if (n < 0) throw BackupException(DAMAGED)
                left -= n
                return n
            } catch (_: EOFException) { throw BackupException(DAMAGED) }
        }
        /** Skips what the reader left unread, so the next record starts in the right place. */
        fun drain() {
            val skipped = ByteArray(8192)
            try { while (read(skipped, 0, skipped.size) >= 0) { } } catch (e: BackupException) { if (e.reason != UNREADABLE) throw e }
        }
    }
}

private const val CHUNK_SIZE = 1 shl 20
private const val TAG_SIZE = 16
private const val CHUNK_OVERHEAD = 5 + TAG_SIZE

/** The nonce prefix is the last 8 bytes of [header]; the whole header is authenticated with every chunk. */
private fun Cipher.start(mode: Int, key: SecretKeySpec, header: ByteArray, index: Int, last: Boolean): Cipher = apply {
    val nonce = ByteBuffer.allocate(12).put(header, header.size - 8, 8).putInt(index).array()
    init(mode, key, GCMParameterSpec(TAG_SIZE * 8, nonce))
    updateAAD(ByteBuffer.allocate(header.size + 5).put(header).putInt(index).put(flag(last)).array())
}
private fun flag(last: Boolean): Byte = if (last) 1 else 0

/** Buffers one chunk; a chunk is sealed only once more data arrives, so the final one is known at finish(). */
internal class ChunkSealer(private val out: OutputStream, private val key: SecretKeySpec, private val header: ByteArray, private val limit: Long) : OutputStream() {
    companion object {
        /** Plaintext size of a sealed stream of [length] bytes that follows a header of [headerSize]. */
        fun plainSize(length: Long, headerSize: Int): Long {
            val body = length - headerSize
            if (body < CHUNK_OVERHEAD) return 0
            return body - CHUNK_OVERHEAD * ((body + CHUNK_SIZE + CHUNK_OVERHEAD - 1) / (CHUNK_SIZE + CHUNK_OVERHEAD))
        }
        /** Size of the chunks that hold [plain] bytes, without a header. */
        fun sealedSize(plain: Long): Long = plain + CHUNK_OVERHEAD * maxOf(1L, (plain + CHUNK_SIZE - 1) / CHUNK_SIZE)
    }
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private val buffer = ByteArray(CHUNK_SIZE)
    private var size = 0
    private var index = 0
    private var total = 0L
    override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
    override fun write(b: ByteArray, off: Int, len: Int) {
        total += len
        if (total > limit) throw BackupException("TOO_LARGE")
        var from = off
        while (from < off + len) {
            if (size == CHUNK_SIZE) seal(last = false)
            val n = minOf(off + len - from, CHUNK_SIZE - size)
            b.copyInto(buffer, size, from, from + n); size += n; from += n
        }
    }
    fun finish() { seal(last = true); buffer.fill(0) }
    private fun seal(last: Boolean) {
        val sealed = cipher.start(Cipher.ENCRYPT_MODE, key, header, index, last).doFinal(buffer, 0, size)
        out.write(ByteBuffer.allocate(5).put(flag(last)).putInt(sealed.size).array())
        out.write(sealed)
        size = 0; index++
    }
}

/** Decrypts and authenticates chunk by chunk; end of stream is only reported after the final chunk. */
internal class ChunkOpener(private val input: DataInputStream, private val key: SecretKeySpec, private val header: ByteArray, private val limit: Long) : InputStream() {
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private var chunk = ByteArray(0)
    private var pos = 0
    private var index = 0
    private var total = 0L
    private var done = false
    override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xFF }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (pos == chunk.size) { if (done) return -1; next() }
        val n = minOf(len, chunk.size - pos)
        chunk.copyInto(b, off, pos, pos + n); pos += n
        return n
    }
    override fun close() = input.close()
    private fun next() {
        try {
            val last = input.read()
            if (last != 0 && last != 1) throw BackupException(BackupCodec.DAMAGED) // includes end of stream: truncated
            val length = input.readInt()
            if (length !in TAG_SIZE..CHUNK_SIZE + TAG_SIZE) throw BackupException(BackupCodec.DAMAGED)
            val sealed = ByteArray(length).also(input::readFully)
            chunk = cipher.start(Cipher.DECRYPT_MODE, key, header, index, last == 1).doFinal(sealed)
            pos = 0; index++; total += chunk.size
            if (total > limit) throw BackupException("TOO_LARGE")
            if (last == 1) { done = true; if (input.read() != -1) throw BackupException(BackupCodec.DAMAGED) }
        } catch (_: EOFException) { throw BackupException(BackupCodec.DAMAGED) }
        catch (_: GeneralSecurityException) { throw BackupException(BackupCodec.DAMAGED) }
    }
}

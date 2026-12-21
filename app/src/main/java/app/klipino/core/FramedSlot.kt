package app.klipino.core

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer

interface RandomAccess : java.io.Closeable {
    fun size(): Long
    fun read(offset: Long, destination: ByteArray, start: Int, count: Int): Int
    fun write(offset: Long, source: ByteArray, start: Int, count: Int): Int
    fun sync()
}

/**
 * Length-prefixed snapshots, deliberately without truncate/chmod/rename.
 * Android permits shell to read/write an app-provided FD, not change its attributes.
 * Obsolete tail bytes are overwritten with zeros after a smaller snapshot is written.
 */
class FramedSlot(private val file: RandomAccess, private val maxBytes: Int = MAX_SNAPSHOT_BYTES) : Slot {
    /** Length of the stored payload, or 0 for a file that was never written. */
    private fun length(): Int {
        val size = file.size()
        if (size == 0L) return 0
        if (size < 4L || size > maxBytes + 4L) throw StoreException("FRAME_SIZE_INVALID")
        val header = ByteArray(4); readFully(0, header)
        val length = ByteBuffer.wrap(header).int
        if (length !in 1..maxBytes || length.toLong() + 4 > size) throw StoreException("FRAME_LENGTH_INVALID")
        return length
    }
    override fun read(): ByteArray {
        val length = length()
        return if (length == 0) byteArrayOf() else ByteArray(length).also { readFully(4, it) }
    }
    /** The payload as a stream of positional reads, so a large one is never held whole. */
    override fun open(): InputStream? {
        val end = 4L + length()
        if (end == 4L) return null
        return object : InputStream() {
            private var at = 4L
            override fun read(): Int { val one = ByteArray(1); return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (at >= end) return -1
                val count = file.read(at, b, off, minOf(len.toLong(), end - at).toInt())
                if (count <= 0) throw StoreException("FRAME_TRUNCATED")
                at += count
                return count
            }
        }
    }
    override fun writeAndSync(bytes: ByteArray) {
        if (bytes.isEmpty() || bytes.size > maxBytes) throw StoreException("FRAME_PAYLOAD_INVALID")
        writeAndSync { out: OutputStream -> out.write(bytes) }
    }
    /** Writes the payload as it is produced. Its length is stored last, so a write that stops part way leaves the slot invalid. */
    override fun writeAndSync(fill: (OutputStream) -> Unit) {
        val oldSize = file.size()
        if (oldSize > maxBytes + 4L) throw StoreException("FRAME_SIZE_INVALID")
        // Past the end of its snapshot a slot holds only zeros, because every save clears what lies past its own end.
        // So only the old snapshot's bytes need clearing, not the whole file, which never shrinks: after one large
        // history every small save would otherwise write the file's full size again. A slot without a valid length
        // (a write that stopped part way, or damage) is cleared to its end.
        val oldEnd = try { length() + 4L } catch (_: StoreException) { oldSize }
        // Invalidate the target while writing. The other slot remains available.
        writeFully(0, ByteArray(4), 0, 4)
        var length = 0L
        fill(object : OutputStream() {
            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
            override fun write(b: ByteArray, off: Int, len: Int) {
                if (length + len > maxBytes) throw StoreException("FRAME_PAYLOAD_INVALID")
                writeFully(4 + length, b, off, len); length += len
            }
        })
        if (length == 0L) throw StoreException("FRAME_PAYLOAD_INVALID")
        val zeros = ByteArray(1 shl 16)
        var at = length + 4L
        while (at < oldEnd) {
            val count = minOf(zeros.size.toLong(), oldEnd-at).toInt()
            writeFully(at, zeros, 0, count); at += count
        }
        writeFully(0, ByteBuffer.allocate(4).putInt(length.toInt()).array(), 0, 4)
        file.sync()
    }
    private fun readFully(offset: Long, bytes: ByteArray) {
        var done=0
        while(done<bytes.size) {
            val count=file.read(offset+done,bytes,done,bytes.size-done)
            if(count<=0)throw StoreException("FRAME_TRUNCATED")
            done+=count
        }
    }
    private fun writeFully(offset: Long, bytes: ByteArray, start: Int, length: Int) {
        var done=0
        while(done<length) {
            val count=file.write(offset+done,bytes,start+done,length-done)
            if(count<=0)throw IOException("WRITE_MADE_NO_PROGRESS")
            done+=count
        }
    }
    override fun close()=file.close()
}

package app.klipino.client

import android.content.Context
import android.util.AtomicFile
import app.klipino.core.*
import java.io.File
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Texts shared into Klipino while the recorder is not connected. Only the recorder writes
 * history, so these wait here, encrypted with the history key, until it connects and imports them.
 * Offline reads show them on top of saved history in the meantime.
 *
 * Never call into PrivateHistory while holding this object's lock: offline reads hold
 * PrivateHistory's lock and then read the inbox. The offline cache notices inbox changes by
 * itself, because the inbox file is part of its file stamps.
 */
object LocalInbox {
    data class Item(val text: String, val time: Long, val pinned: Boolean = false, val title: String? = null, val folder: String? = null)
    private const val MAGIC_PLAIN = 0x43484931 // CHI1: text and time only, written by 1.5.0 builds before notes kept their labels
    private const val MAGIC = 0x43484932 // CHI2: also pin, title and folder
    // CHI1 and CHI2 are fixed parts of the file format, kept from the app's former name.
    internal const val MAX_ITEMS = 500
    fun file(context: Context) = File(context.noBackupFilesDir, "history-inbox.bin")

    /**
     * The waiting items; empty only when there is no inbox. A file that cannot be read, or does not open with the history key,
     * throws: it is never taken for an empty inbox, so a later save or removal does not write over the items still in it.
     */
    @Synchronized fun items(context: Context): List<Item> {
        val target = file(context)
        if (!target.exists() && !File(target.path + ".bak").exists()) return emptyList()
        val material = HistoryKeys.load(context)
        return decode(AtomicFile(target).readFully(), material.bytes, material.storageId)
    }

    internal fun decode(bytes: ByteArray, key: ByteArray, storageId: ByteArray): List<Item> {
        if (bytes.size < 4 + 12 + 16) throw StoreException("INBOX_UNREADABLE")
        val magic = ByteBuffer.wrap(bytes, 0, 4).int
        if (magic != MAGIC && magic != MAGIC_PLAIN) throw StoreException("INBOX_UNREADABLE")
        val plain = try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, bytes, 4, 12))
                updateAAD(aad(magic, storageId)); doFinal(bytes, 16, bytes.size - 16)
            }
        } catch (_: Exception) { throw StoreException("INBOX_UNREADABLE") }
        return try {
            val input = ByteBuffer.wrap(plain)
            fun string() = String(ByteArray(input.int).also(input::get), Charsets.UTF_8)
            List(input.int.coerceIn(0, MAX_ITEMS)) {
                val time = input.long; val text = string()
                if (magic == MAGIC_PLAIN) Item(text, time)
                else Item(text, time, input.get().toInt() == 1, string().ifEmpty { null }, string().ifEmpty { null })
            }
        } catch (_: Exception) { throw StoreException("INBOX_UNREADABLE") } finally { plain.fill(0) }
    }

    /** Adds [text] unless it is already waiting. Returns false when it could not be saved. */
    @Synchronized fun add(context: Context, text: String, time: Long = System.currentTimeMillis(),
        pinned: Boolean = false, title: String? = null, folder: String? = null): Boolean {
        if (text.isEmpty() || utf8Length(text) > MAX_TEXT_BYTES) return false
        val current = try { items(context) } catch (error: Exception) {
            // Read in full but it does not open: kept aside until history is cleared, so new texts can wait again. A failed read refuses.
            if (error !is StoreException || error.reason != "INBOX_UNREADABLE" || !setAside(context)) return false
            emptyList()
        }
        val item = Item(text, time, pinned, cleanLabel(title, MAX_TITLE_LENGTH), cleanLabel(folder, MAX_FOLDER_LENGTH))
        return write(context, added(current, item) ?: return false)
    }

    /**
     * [current] with [item] on top. The same text already waiting keeps its pin, title and folder, as it would in history.
     * Null when the inbox is full: nothing already waiting is dropped to make room.
     */
    internal fun added(current: List<Item>, item: Item): List<Item>? {
        val same = current.firstOrNull { it.text == item.text }
        val rest = if (same == null) current else current.filterNot { it.text == item.text }
        if (rest.size >= MAX_ITEMS) return null
        val merged = if (same == null) item else item.copy(pinned = item.pinned || same.pinned,
            title = item.title ?: same.title, folder = item.folder ?: same.folder)
        return listOf(merged) + rest
    }

    private fun setAside(context: Context): Boolean = try {
        !HistoryKeys.load(context).pending &&
            file(context).renameTo(File(context.noBackupFilesDir, "history-inbox.unreadable-${System.currentTimeMillis()}.bin"))
    } catch (_: Exception) { false }

    /** Removes items the recorder has imported, keeping any shared in the meantime. Leaves an inbox it cannot read as it is. */
    @Synchronized fun remove(context: Context, imported: List<Item>) {
        val left = items(context).filterNot { it in imported }
        if (left.isEmpty()) AtomicFile(file(context)).delete() else write(context, left)
    }

    /** Shows waiting items on top of offline history, newest first. */
    fun merge(context: Context, snapshot: Snapshot): Snapshot {
        val waiting = try { items(context) } catch (_: Exception) { emptyList() }
        if (waiting.isEmpty()) return snapshot
        val present = snapshot.entries.mapTo(HashSet()) { it.text }
        val fresh = waiting.filter { it.text !in present }
        val entries = fresh.mapIndexed { index, item -> Entry(snapshot.nextId + fresh.size - 1 - index, item.time.coerceAtLeast(0), item.text,
            pinned = item.pinned, title = item.title, folder = item.folder) }
        return snapshot.copy(nextId = snapshot.nextId + fresh.size, entries = entries + snapshot.entries)
    }

    private fun aad(magic: Int, storageId: ByteArray) = ByteBuffer.allocate(4 + storageId.size).putInt(magic).put(storageId).array()

    /** The inbox file's bytes for [items]: magic, nonce and the sealed list. */
    internal fun encode(items: List<Item>, key: ByteArray, storageId: ByteArray): ByteArray {
        val encoded = items.map { item -> listOf(item.text, item.title.orEmpty(), item.folder.orEmpty()).map { it.toByteArray(Charsets.UTF_8) } }
        val plain = ByteBuffer.allocate(4 + encoded.sumOf { 21 + it.sumOf { part -> part.size } }).apply {
            putInt(items.size)
            items.forEachIndexed { index, item ->
                val (text, title, folder) = encoded[index]
                putLong(item.time).putInt(text.size).put(text).put(if (item.pinned) 1.toByte() else 0.toByte())
                    .putInt(title.size).put(title).putInt(folder.size).put(folder)
            }
        }.array()
        val nonce = ByteArray(12).also(SecureRandom()::nextBytes)
        val sealed = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            updateAAD(aad(MAGIC, storageId)); doFinal(plain)
        }
        plain.fill(0)
        return ByteBuffer.allocate(4).putInt(MAGIC).array() + nonce + sealed
    }

    private fun write(context: Context, items: List<Item>): Boolean = try {
        val material = HistoryKeys.load(context)
        if (material.pending) throw StoreException("HISTORY_MIGRATION_REQUIRED")
        val bytes = encode(items, material.bytes, material.storageId)
        val atomic = AtomicFile(file(context))
        val output = atomic.startWrite()
        try {
            output.write(bytes)
            output.fd.sync(); atomic.finishWrite(output)
            android.system.Os.chmod(file(context).path, 384)
        } catch (error: Exception) { atomic.failWrite(output); throw error }
        true
    } catch (_: Exception) { false }
}

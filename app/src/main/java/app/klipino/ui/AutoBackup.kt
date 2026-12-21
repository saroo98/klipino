package app.klipino.ui

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import app.klipino.core.BackupImage
import app.klipino.client.ImageStore
import app.klipino.client.PrivateHistory
import app.klipino.core.BackupCodec
import app.klipino.core.BackupSettings
import app.klipino.core.ChipColorSet
import app.klipino.core.ExportEntry
import app.klipino.core.HistoryExport
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Optional daily encrypted backup into a folder the user picked. The backup password is kept
 * encrypted by a key that never leaves the Android Keystore. The newest [KEEP] complete backups are kept.
 * A backup is written only when history has changed and is not empty, so days without changes
 * (or a history that was cleared or lost) never push the last good backup out.
 * Only files this app made are ever deleted: it remembers each one's document id and the exact name it got. A name that
 * merely looks like an automatic backup proves nothing.
 */
object AutoBackup {
    private const val JOB_DAILY = 4201
    private const val JOB_NOW = 4202
    private const val ALIAS = "klipino-auto-backup"
    /** Names this app gives its automatic backups. */
    private const val PREFIX = "Klipino-auto-"
    private const val KEEP = 7
    private const val FOLDER_ACCESS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
    private fun prefs(context: Context) = context.getSharedPreferences("auto_backup", Context.MODE_PRIVATE)
    fun enabled(context: Context) = prefs(context).getString("tree", null) != null
    /** Calls [listener] after each backup attempt is recorded, until it is unregistered or collected. */
    fun watch(context: Context, listener: android.content.SharedPreferences.OnSharedPreferenceChangeListener) =
        prefs(context).registerOnSharedPreferenceChangeListener(listener)
    /** Time of the last backup (0 if none) and whether the last attempt worked. */
    fun last(context: Context) = prefs(context).let { it.getLong("last", 0) to it.getBoolean("ok", true) }
    /** True when some images could not be read for the newest backup. */
    fun missingImages(context: Context) = prefs(context).getBoolean("missing", false)
    /** What turning backups off forgets. Which backups the app made stays, so turning them on again does not leave the old ones behind. */
    private val SETUP = listOf("tree", "secret", "last", "ok", "missing", "digest")

    /**
     * Keeps access to [tree], saves the password and schedules the daily backup. True only when all of that is in place;
     * otherwise everything is undone, the folder access included. It waits on the Keystore and on storage: call it off the main thread.
     */
    @Synchronized fun enable(context: Context, tree: Uri, password: CharArray): Boolean {
        try {
            context.contentResolver.takePersistableUriPermission(tree, FOLDER_ACCESS)
            val bytes = Charsets.UTF_8.encode(CharBuffer.wrap(password)).let { buffer -> ByteArray(buffer.remaining()).also(buffer::get) }
            val sealed = try {
                val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
                cipher.iv + cipher.doFinal(bytes)
            } finally { bytes.fill(0) }
            val saved = prefs(context).edit().apply { SETUP.forEach { remove(it) } }.putString("tree", tree.toString()).putString("secret", Base64.encodeToString(sealed, Base64.NO_WRAP)).commit()
            if (saved && scheduleDaily(context)) {
                // The first backup now. Should Android refuse this one, the daily job makes it.
                context.getSystemService(JobScheduler::class.java)
                    .schedule(JobInfo.Builder(JOB_NOW, ComponentName(context, Job::class.java)).setOverrideDeadline(1_000).build())
                return true
            }
        } catch (_: Exception) { }
        stop(context, tree)
        return false
    }

    private fun scheduleDaily(context: Context) =
        context.getSystemService(JobScheduler::class.java).schedule(JobInfo.Builder(JOB_DAILY, ComponentName(context, Job::class.java))
            .setPeriodic(24 * 60 * 60 * 1000L).setRequiresBatteryNotLow(true).setPersisted(true).build()) == JobScheduler.RESULT_SUCCESS

    /**
     * Android drops an app's scheduled jobs when the app is force-stopped, which some phones also do
     * when recent apps are cleared. Called at every app start so the daily backup comes back by itself.
     */
    fun ensureScheduled(context: Context) {
        try {
            if (enabled(context) && context.getSystemService(JobScheduler::class.java).getPendingJob(JOB_DAILY) == null) scheduleDaily(context)
        } catch (_: Exception) { }
    }

    /** Turns automatic backups off and lets go of the folder and the password. Call it off the main thread. */
    @Synchronized fun disable(context: Context) = stop(context, prefs(context).getString("tree", null)?.let(Uri::parse))

    private fun stop(context: Context, tree: Uri?) {
        // Include sensitive text follows automatic backups until it is chosen: it is kept as it stands, so it does not turn on by itself here.
        AppSettings(context).let { if (!it.backupSensitiveChosen) it.backupSensitive = it.backupSensitive }
        try { context.getSystemService(JobScheduler::class.java).run { cancel(JOB_DAILY); cancel(JOB_NOW) } } catch (_: Exception) { }
        prefs(context).edit().apply { SETUP.forEach { remove(it) } }.commit()
        tree?.let { try { context.contentResolver.releasePersistableUriPermission(it, FOLDER_ACCESS) } catch (_: Exception) { } }
        try { KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS) } catch (_: Exception) { }
    }

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
        }.generateKey()
    }

    private fun password(context: Context): CharArray {
        val sealed = Base64.decode(prefs(context).getString("secret", null) ?: error("NO_PASSWORD"), Base64.NO_WRAP)
        val plain = Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, 12)); doFinal(sealed, 12, sealed.size - 12)
        }
        return Charsets.UTF_8.decode(ByteBuffer.wrap(plain)).let { buffer -> CharArray(buffer.remaining()).also(buffer::get) }.also { plain.fill(0) }
    }

    /** Writes one backup now. Returns false when it should be retried later. [stopped] says Android has stopped the job. */
    fun run(context: Context, stopped: () -> Boolean = { false }): Boolean {
        val tree = Uri.parse(prefs(context).getString("tree", null) ?: return true)
        val secret = try { password(context) } catch (_: Exception) { record(context, false); return true }
        return try {
            val now = System.currentTimeMillis()
            val snapshot = PrivateHistory.readOffline(context)
            // Sensitive text goes in while Include sensitive text is on, with its deadline in wall time.
            val clock = app.klipino.client.AndroidHistoryClock(context).now()
            val entries = HistoryExport.inScope(snapshot.entries, null, AppSettings(context).backupSensitive).map { HistoryExport.exported(it, clock, now) }
            val resolver = context.contentResolver
            val images = images(context)
            val folders = entries.mapNotNull { it.folder }
            val colors = ChipColorStore(context).forBackup(folders)
            val settings = SettingsBackup.collect(context, snapshot, folders.distinct())
            val digest = digest(entries, images.map { it.first }, colors, settings)
            // Nothing to back up yet is not a backup: the summary must not claim one was made.
            if (entries.isEmpty() && images.isEmpty()) return true
            val prefs = prefs(context)
            val outcome = once(digest, load = { Made.read(prefs, tree) }, store = { it.write(prefs, tree) }, list = { children(context, tree) },
                delete = { id -> try { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id)) } catch (_: Exception) { false } }) { started ->
                if (stopped()) return@once null
                val folder = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                val document = DocumentsContract.createDocument(resolver, folder, BackupCodec.MIME, fileName(now)) ?: error("CREATE_FAILED")
                try {
                    // The provider may have named it otherwise, "… (1)" beside a file of the same name: the name it got is kept.
                    val name = try { resolver.query(document, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }
                        catch (_: Exception) { null }
                    val doc = Doc(DocumentsContract.getDocumentId(document), name ?: fileName(now))
                    started(doc)
                    // An image that could not be read just now is missing from this file: it is kept apart, and tomorrow tries again.
                    val count = resolver.openOutputStream(document, "wt")!!.use { BackupCodec.encrypt(entries, secret, it, now, images = images.map { image -> image.second }, colors = colors, settings = settings) }
                    doc to (count == images.size)
                } catch (error: Exception) { DocumentsContract.deleteDocument(resolver, document); throw error }
            }
            // A stopped job is run again by Android, so there is nothing to record yet.
            if (outcome != Outcome.STOPPED) record(context, true, wrote = outcome != Outcome.UNCHANGED, missing = outcome == Outcome.PARTIAL)
            outcome != Outcome.STOPPED
        } catch (_: Exception) { record(context, false); false } finally { secret.fill('\u0000') }
    }

    internal enum class Outcome { UNCHANGED, COMPLETE, PARTIAL, STOPPED }

    /** A document in the folder. */
    internal data class Doc(val id: String, val name: String)
    /** The documents a folder lists; [complete] is false while the provider is still loading more. */
    internal class Listing(val docs: List<Doc>, val complete: Boolean = true)

    /**
     * The backups this app made in the folder: the complete ones oldest first, with the [digest] of the newest, the ones
     * missing an image, and the ones begun but never finished (the app was closed or killed while writing). Files the app did
     * not make are never in here.
     */
    internal data class Made(val digest: String?, val complete: List<Doc>, val partial: List<Doc>, val unfinished: List<Doc> = emptyList()) {
        /** Throws when it cannot be saved: a backup the app forgot it made would never be deleted. */
        fun write(prefs: android.content.SharedPreferences, tree: Uri) {
            fun json(docs: List<Doc>) = org.json.JSONArray(docs.map { org.json.JSONArray(listOf(it.id, it.name)) }).toString()
            if (!prefs.edit().putString("digest", digest).putString("made_in", tree.toString()).putString("complete", json(complete))
                    .putString("partial", json(partial)).putString("unfinished", json(unfinished)).commit()) error("SAVE_FAILED")
        }
        companion object {
            /** What the app made in [tree]; nothing when the records are of another folder. */
            fun read(prefs: android.content.SharedPreferences, tree: Uri): Made {
                if (prefs.getString("made_in", null) != tree.toString()) return Made(null, emptyList(), emptyList())
                fun docs(key: String) = prefs.getString(key, null)?.let { org.json.JSONArray(it) }?.let { list ->
                    List(list.length()) { list.getJSONArray(it).let { doc -> Doc(doc.getString(0), doc.getString(1)) } } } ?: emptyList()
                return Made(prefs.getString("digest", null), docs("complete"), docs("partial"), docs("unfinished"))
            }
        }
    }

    /**
     * Finds each of [records] in [listing], as it is listed now. A file is the record's only under the exact name it got:
     * the one with its id, or else the one file alone of that name (a provider may list a document under another id than
     * the one it gave when it was made). A renamed file is not found. Null when not found.
     */
    private fun locate(records: List<Doc>, listing: Listing): List<Doc?> {
        val byName = listing.docs.groupBy { it.name }
        val taken = HashSet<String>()
        val first = records.map { record -> byName[record.name]?.firstOrNull { it.id == record.id }?.also { taken.add(it.id) } }
        return records.mapIndexed { i, record -> first[i] ?: byName[record.name]?.singleOrNull()?.takeIf { taken.add(it.id) } }
    }

    private val writing = Any()
    /**
     * Writes a backup with [write] unless the history is unchanged ([digest] is the newest complete backup's) and that backup
     * is still in the folder. [write] hands the new document to its argument before it writes into it, then returns it and
     * whether everything went in, or null when the job was stopped first. A document handed over is recorded as unfinished
     * until the backup is: if the app is closed or killed while writing, a later run deletes that empty or partial file, but
     * only once its own backup is written or the newest complete one is found unchanged. A file can stay recorded as unfinished
     * although it was written in full (the record of it could not be saved), so it never goes before something replaces it.
     * Only a complete backup is counted, and only then are the oldest complete ones beyond [KEEP] deleted.
     * A backup missing an image is kept apart: it replaces the one before it of its kind, and the next run tries again.
     * Only backups this app recorded, and found in the folder, go to [delete], by the id the folder lists them under.
     * A record not found is forgotten only when the folder was listed in full ([list]); then the file was moved or renamed.
     * One at a time: turning backups on starts the daily job and a job for now together, and a job Android stops keeps
     * running beside the one it starts next. Without this both wrote the same backup twice, "… (1)" beside the first.
     */
    internal fun once(digest: String, load: () -> Made, store: (Made) -> Unit, list: () -> Listing,
                      delete: (String) -> Boolean, write: (started: (Doc) -> Unit) -> Pair<Doc, Boolean>?): Outcome = synchronized(writing) {
        val made = load()
        val listing = list()
        /** The record as it is now, or null to forget it. */
        fun current(found: Pair<Doc, Doc?>) = found.second ?: found.first.takeUnless { listing.complete }
        /** Deletes what it finds of [old]; keeps a record it could not delete, or could not find while the folder was loading. */
        fun remove(old: List<Pair<Doc, Doc?>>) = old.mapNotNull { found -> found.second?.takeUnless { delete(it.id) } ?: found.first.takeIf { found.second == null && !listing.complete } }
        val unfinished = made.unfinished.zip(locate(made.unfinished, listing))
        val complete = made.complete.zip(locate(made.complete, listing))
        val partial = made.partial.zip(locate(made.partial, listing))
        // While the folder is still loading, a backup not listed yet is not taken as missing.
        val newest = complete.lastOrNull()
        if (digest == made.digest && newest != null && (newest.second != null || !listing.complete)) {
            remove(unfinished).let { left -> if (left != made.unfinished) store(made.copy(unfinished = left)) }
            return Outcome.UNCHANGED
        }
        val (doc, whole) = write { started -> store(made.copy(unfinished = made.unfinished + started)) } ?: return Outcome.STOPPED
        if (!whole) { store(Made(made.digest, complete.mapNotNull(::current), remove(partial) + doc, remove(unfinished))); return Outcome.PARTIAL }
        val all = complete.filter { current(it) != null } + (doc to doc)
        store(Made(digest, remove(all.dropLast(KEEP)) + all.takeLast(KEEP).mapNotNull(::current), remove(partial), remove(unfinished)))
        Outcome.COMPLETE
    }

    /** The saved images a full backup takes along, by name, when the user wants them in it. */
    fun images(context: Context): List<Pair<String, BackupImage>> {
        if (!AppSettings(context).backupImages) return emptyList()
        val app = context.applicationContext
        return ImageStore.list(app).take(BackupCodec.MAX_IMAGES).map { image ->
            image.name to BackupImage(image.time) { ImageStore.open(app, image.name) ?: throw java.io.IOException("IMAGE_GONE") }
        }
    }

    /**
     * What the backup would hold, so an unchanged history is not written again. Without chip colours the digest is what it was before them.
     * A deadline counts to the minute: read again later, its wall time can differ by a few milliseconds.
     */
    private fun digest(entries: List<ExportEntry>, images: List<String>, colors: ChipColorSet, settings: BackupSettings): String {
        val hash = java.security.MessageDigest.getInstance("SHA-256")
        fun add(value: String?) { val bytes = (value ?: "").toByteArray(Charsets.UTF_8); hash.update(ByteBuffer.allocate(4).putInt(if (value == null) -1 else bytes.size).array()); hash.update(bytes) }
        for (entry in entries) {
            hash.update(ByteBuffer.allocate(9).putLong(entry.timestamp).put(if (entry.pinned) 1 else 0).array())
            add(entry.text); add(entry.title); add(entry.folder)
            if (entry.sensitive) { add("sensitive"); hash.update(ByteBuffer.allocate(8).putLong((entry.expires + 30_000) / 60_000).array()) }
        }
        images.forEach(::add) // An image's name holds its time and a hash of its contents.
        if (!colors.isEmpty) { add("chip_colors"); add(colors.all); add(colors.pinned); colors.folders.forEach { (name, color) -> add(name); add(color) } }
        add("settings"); add(java.io.StringWriter().also { w -> settings.writeJson(w) { value -> w.write("\""); w.write(value.replace("\"", "\\\"")); w.write("\"") } }.toString())
        return Base64.encodeToString(hash.digest(), Base64.NO_WRAP)
    }

    /** The documents in the folder. A query that fails throws, so nothing is taken as missing by mistake. */
    private fun children(context: Context, tree: Uri): Listing {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val found = ArrayList<Doc>()
        val projection = arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME)
        return (context.contentResolver.query(children, projection, null, null, null) ?: error("FOLDER_UNREADABLE")).use { cursor ->
            while (cursor.moveToNext()) cursor.getString(0)?.let { id -> found.add(Doc(id, cursor.getString(1) ?: "")) }
            Listing(found, !cursor.extras.getBoolean(DocumentsContract.EXTRA_LOADING))
        }
    }

    internal fun fileName(now: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()) = PREFIX + HistoryExport.fileStamp(now, zone) + "." + BackupCodec.EXTENSION

    /**
     * [wrote]: a backup was made, so its time is shown. A failed run, or one that found nothing changed, leaves the time of
     * the last backup. [missing]: some images could not be read for the newest backup.
     */
    private fun record(context: Context, ok: Boolean, wrote: Boolean = false, missing: Boolean = false) {
        if (!enabled(context)) return
        prefs(context).edit().apply { if (wrote) putLong("last", System.currentTimeMillis()); if (ok) putBoolean("missing", missing) }.putBoolean("ok", ok).apply()
    }

    class Job : JobService() {
        /** The attempt running for each job, by the flag that tells it Android has stopped it. */
        private val running = java.util.concurrent.ConcurrentHashMap<Int, java.util.concurrent.atomic.AtomicBoolean>()
        override fun onStartJob(params: JobParameters): Boolean {
            val stopped = java.util.concurrent.atomic.AtomicBoolean().also { running[params.jobId] = it }
            Thread {
                val retry = !run(applicationContext, stopped::get)
                // A stopped attempt has been let go already: Android runs the job again, and that run finishes it.
                if (running.remove(params.jobId, stopped)) jobFinished(params, retry)
            }.start()
            return true
        }
        override fun onStopJob(params: JobParameters): Boolean { running.remove(params.jobId)?.set(true); return true }
    }
}

package app.klipino.ui

import android.graphics.Shader
import android.graphics.Paint
import android.graphics.Matrix
import android.graphics.Canvas
import android.graphics.BitmapShader
import android.graphics.Bitmap
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import android.widget.Toast
import app.klipino.R
import app.klipino.ClipApplication
import app.klipino.client.DaemonClient
import app.klipino.client.ImageStore
import app.klipino.client.PrivateHistory
import app.klipino.core.Entry
import app.klipino.core.Situation
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/** Home-screen list of saved images, then pinned and recent clips. Tapping one copies it without opening the app. */
class HistoryWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = draw(context, manager, ids)
    /** The widget was resized: it is drawn again in the layout for its new size. */
    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: android.os.Bundle) = draw(context, manager, intArrayOf(id))

    companion object {
        private const val EXTRA_ID = "id"
        private const val EXTRA_IMAGE = "image"
        private const val EXTRA_MARK = "mark"
        private val IMAGE_SLOTS = intArrayOf(R.id.widget_image_1, R.id.widget_image_2, R.id.widget_image_3, R.id.widget_image_4)
        private const val MAX_ROWS = 30
        private const val PREVIEW_CHARS = 200
        /** Rows asked of the recorder at a time, and at most this many pages for one update. */
        private const val PAGE = 100
        private const val MAX_PAGES = 5
        /** A text up to this long is kept whole with a row read from the file, so a tap copies it without reading the file again. */
        private const val KEEP_CHARS = 4096
        private val WHITESPACE = Regex("\\s+")
        /** Whether the widget was last drawn for a locked app; null before the first draw in this process. */
        @Volatile private var drawnLocked: Boolean? = null
        /** Signalled when the recorder's state changes. */
        private val stateLock = ReentrantLock()
        private val stateChanged = stateLock.newCondition()

        @Suppress("DEPRECATION") // RemoteCollectionItems needs API 31 and a blocking read on the main thread.
        private fun draw(context: Context, manager: AppWidgetManager, ids: IntArray) {
            val locked = AppLock.enabled(context)
            drawnLocked = locked
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java)
                .setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE)
            // Mutable so each row's fill-in intent can add its entry id. The target component is explicit.
            val copy = PendingIntent.getBroadcast(context, 0, Intent(context, CopyReceiver::class.java),
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val settings = AppSettings(context)
            val background = settings.widgetBackground
            // Once the wallpaper shows through, the line of an empty widget is drawn in the text colour.
            val empty = if (background == "solid") R.id.widget_empty else R.id.widget_empty_strong
            // A recorder that is paused, stopped or not running is named under the heading, in the words every page uses.
            // A tap opens Klipino, which then takes that state's way out.
            val state = (context.applicationContext as? ClipApplication)?.daemon?.told?.takeIf { it.needsPerson }
            /** Widget [id] in one of its layouts: [tight] with the state line in place of the heading. */
            fun frame(id: Int, tight: Boolean) = RemoteViews(context.packageName, R.layout.widget_history).apply {
                setInt(R.id.widget_root, "setBackgroundResource", when (background) {
                    "soft" -> R.drawable.widget_background_soft; "clear" -> R.drawable.widget_background_clear; else -> R.drawable.widget_background
                })
                setOnClickPendingIntent(R.id.widget_open, open)
                // Each widget has its own list, which leaves out the pictures where its size has no room for them.
                setRemoteAdapter(R.id.widget_list, Intent(context, Service::class.java).putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                    .setData(android.net.Uri.parse("klipino-widget:$id")))
                setViewVisibility(if (background == "solid") R.id.widget_empty_strong else R.id.widget_empty, View.GONE)
                // Over the wallpaper the quieter grey of the marks can fall below 3:1: the clear background draws them in the text colour.
                setViewVisibility(R.id.widget_chevron, if (background == "clear") View.GONE else View.VISIBLE)
                setViewVisibility(R.id.widget_chevron_strong, if (background == "clear") View.VISIBLE else View.GONE)
                setEmptyView(R.id.widget_list, empty)
                setPendingIntentTemplate(R.id.widget_list, copy)
                setViewVisibility(R.id.widget_state, if (state != null) View.VISIBLE else View.GONE)
                // Where the widget is too low for both, the state line, which asks for something, takes the heading's place. Set
                // either way: the launcher may lay a new drawing over the views of the last one, which keep what is not set again.
                setViewVisibility(R.id.widget_open, if (tight && state != null) View.GONE else View.VISIBLE)
                if (state != null) {
                    val name = RecorderWords.name(context, state)
                    val way = RecorderWords.action(context, state)
                    setTextViewText(R.id.widget_state_name, name)
                    setTextViewText(R.id.widget_state_action, way.orEmpty())
                    // Over the wallpaper the accent colour can be hard to read.
                    setTextColor(R.id.widget_state_action, context.getColor(if (background == "clear") R.color.ink else R.color.accent))
                    setContentDescription(R.id.widget_state, if (way == null) name else "$name. $way")
                    setOnClickPendingIntent(R.id.widget_state, if (way == null) open else PendingIntent.getActivity(context, 3,
                        app.klipino.client.RecorderAlerts.fixIntent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
                }
                // With the app lock on the home screen shows no saved text at all: the app, behind its lock, does.
                // An empty widget says in one more line what fills it, unless the line above already asks for something first.
                fun hint(first: Int, second: Int) = context.getString(first) + if (state == null) "\n" + context.getString(second) else ""
                setTextViewText(empty, if (locked) context.getString(R.string.widget_locked)
                    else if (settings.widgetShows == "pinned") hint(R.string.picker_no_pinned, R.string.widget_no_pinned_body)
                    else hint(R.string.widget_empty, R.string.empty_body))
                setOnClickPendingIntent(empty, open)
            }
            // Each size gets the fullest layout that still leaves two whole rows (one at the smallest): the line of pictures gives way
            // first, then the heading to the state line. The sizes are the ones the launcher reports for the widget. It may measure in
            // its own units when it picks among sizes itself (one launcher picked as if the widget were a tenth taller than it is), so
            // each layout is chosen here for each size reported: from Android 12 for each size, before that for each way the phone is turned.
            val plain = heights(context, state != null).first
            // A new size may bring or take away the pictures, which the list draws. Asked before the new frame is sent: some phones
            // (Pixels on Android 17) answer it by reading the rows, then sending again the frame the launcher had, in turn with the
            // frame sent next. Asked after it, the old frame came back over the new one: a new background or state line never showed.
            manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
            ids.forEach { id ->
                val options = manager.getAppWidgetOptions(id)
                fun layout(height: Float) = frame(id, tight = height > 0f && height < plain)
                val sizes = sizes(options)
                if (app.klipino.BuildConfig.DEBUG) trace("size $sizes, ${options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT)}-" +
                    "${options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)} dp high, layouts from ${heights(context, state != null)}", SystemClock.elapsedRealtime())
                manager.updateAppWidget(id, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && sizes.isNotEmpty()) RemoteViews(sizes.associateWith { layout(it.height) })
                    else RemoteViews(layout(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT).toFloat()), layout(options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).toFloat())))
            }
        }

        /** Asks every placed widget to reload its rows. Cheap, never throws, and a no-op when none are placed. */
        @Suppress("DEPRECATION")
        fun refresh(context: Context) {
            try {
                val manager = AppWidgetManager.getInstance(context) ?: return
                val ids = manager.getAppWidgetIds(ComponentName(context, HistoryWidget::class.java))
                if (ids.isEmpty()) return
                // The app lock went on or off (also when the phone's screen lock was set or removed): redraw the frame too.
                // So does every change from Android 15 on: there the phone puts the rows into the widget's views itself, and a
                // change of the rows alone is added to the views it stored last, with the pictures again, while the old pictures
                // stay. After some forty changes the views pass the size Android allows and the widget stops changing. A new
                // drawing starts from nothing.
                if (drawnLocked != AppLock.enabled(context) || Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) draw(context, manager, ids)
                else manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
            } catch (_: Exception) { }
        }
        /** Redraws every placed widget after the app lock or one of the widget's own settings was switched. */
        fun update(context: Context) { drawnLocked = null; stateLock.withLock { stateChanged.signalAll() }; refresh(context) }
        /** The phone's screen lock can be set or removed while the app is away, and the app lock goes with it. */
        fun syncLock(context: Context) { if (drawnLocked != AppLock.enabled(context)) refresh(context) }

        /** One row as the widget draws it: [text] is the whole text when [complete], else its start; [kept]: pinned or in a folder, so "Delete after" leaves it. */
        private class Item(val id: Long, val time: Long, val text: String, val title: String?, val pinned: Boolean, val complete: Boolean, val kept: Boolean)
        /** Rows read from the saved file, kept while its files stay as they were: a few rows, never the whole history. */
        private class Kept(val files: List<Long>, val shows: String, val items: List<Item>, val maxAgeDays: Int)
        @Volatile private var kept: Kept? = null

        /**
         * Pinned clips first, then the rest, each in the order of the history; or only one of the two, as chosen in Settings.
         * Sensitive clips never reach the launcher. While the recorder is connected the rows are a page asked of it, as the
         * app's own lists do; without it they come from the saved file, read again only once it has changed. Null when
         * nothing could be read now, so the widget keeps what it shows ([showing] says it shows rows already).
         */
        private fun load(context: Context, showing: Boolean): List<Item>? {
            if (AppLock.enabled(context)) { kept = null; return emptyList() }
            val shows = AppSettings(context).widgetShows
            val daemon = daemon(context)
            val started = SystemClock.elapsedRealtime()
            return if (daemon?.connected() == true) fromRecorder(daemon, shows).also { trace("rows from the recorder: ${it?.size}", started) }
            // A recorder still connecting (it reads a large history first) redraws the widget once it is there: until then the rows stay.
            else if (showing && daemon?.told == Situation.CONNECTING) null
            else try { fromFile(context, shows) } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
        }
        /** The recorder client once this process knows whether the recorder runs. */
        private fun daemon(context: Context): DaemonClient? {
            val daemon = (context.applicationContext as? ClipApplication)?.daemon ?: return null
            // A process just started for the widget is still finding out: a few seconds' wait spares a read of the whole file.
            // Each change of the recorder's state redraws the widget through update(), which ends the wait.
            val until = SystemClock.elapsedRealtime() + 4_000
            stateLock.withLock {
                while (daemon.told.let { it == null || it == Situation.CONNECTING }) stateChanged.await((until - SystemClock.elapsedRealtime()).takeIf { it > 0 } ?: break, TimeUnit.MILLISECONDS)
            }
            return daemon
        }
        private fun fromRecorder(daemon: DaemonClient, shows: String): List<Item>? {
            val items = ArrayList<Item>()
            // Pinned ones first (unless only recent ones are wanted), then the rest; a few pages at most.
            for (pinnedOnly in if (shows == "recent") listOf(false) else if (shows == "pinned") listOf(true) else listOf(true, false)) {
                var offset = 0; var pages = 0
                while (items.size < MAX_ROWS && pages++ < MAX_PAGES) {
                    val read = daemon.livePage(pinnedOnly, offset, PAGE) ?: return null
                    read.rows.filter { !it.sensitive && (pinnedOnly || shows == "recent" || !it.pinned) }
                        .forEach { items += Item(it.id, it.time, it.preview, it.title, it.pinned, it.complete, it.pinned || it.folder != null) }
                    offset += read.rows.size
                    if (read.rows.size < PAGE || offset >= read.total) break
                }
            }
            return items.take(MAX_ROWS)
        }
        /** Each history file's size and time: any change to the saved history changes one of them. */
        private fun files(context: Context): List<Long> =
            (context.noBackupFilesDir.listFiles { file -> file.name.startsWith("history-") } ?: emptyArray()).sortedBy { it.name }
                .flatMap { listOf(it.name.hashCode().toLong(), it.length(), it.lastModified()) }
        private fun fromFile(context: Context, shows: String): List<Item> {
            val started = SystemClock.elapsedRealtime()
            val files = files(context)
            val reuse = kept?.takeIf { it.files == files && it.shows == shows }
            val rows = reuse ?: run {
                kept = null
                val history = PrivateHistory.readOffline(context)
                // Read for the widget alone, the whole history is let go at once; a screen of the app that is open keeps it.
                if ((context.applicationContext as? ClipApplication)?.screens == 0) PrivateHistory.release()
                val items = history.entries.asSequence().filter { !it.sensitive && (shows != "pinned" || it.pinned) }
                    // The saved order, which is the order of the app's own list and holds an arrangement made by hand.
                    .sortedWith(compareByDescending<Entry> { shows != "recent" && it.pinned })
                    .take(MAX_ROWS).map { Item(it.id, it.timestamp, it.text.take(KEEP_CHARS), it.title, it.pinned, it.text.length <= KEEP_CHARS, it.isProtected) }.toList()
                Kept(files, shows, items, history.maxAgeDays).also { kept = it }
            }
            trace("rows from ${if (reuse != null) "the last read" else "the file"}: ${rows.items.size}", started)
            // Text past "Delete after" that is neither pinned nor in a folder leaves the widget as it leaves the list, also between two reads.
            val cutoff = if (rows.maxAgeDays == 0) Long.MIN_VALUE else System.currentTimeMillis() - rows.maxAgeDays * 86_400_000L
            return rows.items.filter { it.kept || it.time >= cutoff }
        }
        /**
         * The whole text and the title of a row that was tapped, from the recorder, else from the last read while the files are
         * unchanged, else from the file.
         */
        private fun text(context: Context, id: Long): Pair<String, String?>? {
            val started = SystemClock.elapsedRealtime()
            val daemon = daemon(context)
            if (daemon?.connected() == true) daemon.liveText(id)?.let { trace("copy from the recorder", started); return if (it.sensitive) null else it.text?.let { text -> text to it.title } }
            kept?.takeIf { it.files == files(context) }?.items?.firstOrNull { it.id == id && it.complete }?.let { trace("copy from the last read", started); return it.text to it.title }
            return PrivateHistory.readOffline(context).entries.firstOrNull { it.id == id && !it.sensitive }?.let { it.text to it.title }.also {
                if ((context.applicationContext as? ClipApplication)?.screens == 0) PrivateHistory.release()
                trace("copy from the file", started)
            }
        }

        /** The newest images as small rounded tiles: the launcher draws plain bitmaps, so the corners are part of them. */
        private fun loadImages(context: Context): List<Pair<String, Bitmap>> = try {
            val settings = AppSettings(context)
            val choice = settings.widgetImages
            val metrics = context.resources.displayMetrics
            val size = (imageSide(choice) * metrics.density).toInt()
            // Clear room around the picture, part of the bitmap: 4dp, or more for a small picture, which still gets a 48dp touch area.
            val edge = maxOf((4 * metrics.density).toInt(), ((48 * metrics.density).toInt() - size + 1) / 2)
            // Three large images fit the narrowest widget, four of the others.
            val slots = if (choice == "large") IMAGE_SLOTS.size - 1 else IMAGE_SLOTS.size
            // Images cannot be pinned, so a widget of pinned clips has none.
            (if (choice == "off" || AppLock.enabled(context) || settings.widgetShows == "pinned") emptyList() else ImageStore.list(context)).take(slots).mapNotNull { image ->
                val source = ImageStore.thumbnail(context, image) ?: return@mapNotNull null
                val scale = size.toFloat() / minOf(source.width, source.height)
                val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
                    shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                        setLocalMatrix(Matrix().apply { setScale(scale, scale); postTranslate(edge + (size - source.width * scale) / 2f, edge + (size - source.height * scale) / 2f) })
                    }
                }
                image.name to Bitmap.createBitmap(size + 2 * edge, size + 2 * edge, Bitmap.Config.ARGB_8888).also {
                    // The launcher shows the picture at its own size in dp, pixel for pixel on this screen.
                    it.density = metrics.densityDpi
                    Canvas(it).drawRoundRect(edge.toFloat(), edge.toFloat(), (edge + size).toFloat(), (edge + size).toFloat(), size / 5f, size / 5f, paint)
                }
            }
        } catch (_: Exception) { emptyList() } catch (_: OutOfMemoryError) { emptyList() }
        /** The sizes the launcher reports for a widget, from Android 12. */
        @Suppress("DEPRECATION")
        private fun sizes(options: android.os.Bundle): List<android.util.SizeF> = if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) emptyList()
            else options.getParcelableArrayList<android.util.SizeF>(AppWidgetManager.OPTION_APPWIDGET_SIZES).orEmpty().distinct().take(16)
        /**
         * How high widget [id] is on a home screen that stands upright, its tallest reported size; 0 when the launcher has not said.
         * Not as the app is turned: an update often comes while another app, or this one, is in landscape and the home screen
         * stays upright, and the line of pictures then went until the next update made upright.
         */
        private fun heightNow(context: Context, id: Int): Float {
            val options = AppWidgetManager.getInstance(context).getAppWidgetOptions(id)
            return sizes(options).maxOfOrNull { it.height } ?: options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT).toFloat()
        }
        /** Whether widget [id] has room for its pictures above two whole rows. */
        private fun roomForPictures(context: Context, id: Int): Boolean {
            val state = (context.applicationContext as? ClipApplication)?.daemon?.told?.needsPerson == true
            return heightNow(context, id).let { it <= 0f || it >= heights(context, state).second }
        }
        /** The heights from which the widget has room for two whole rows under its heading and state line, then also for its pictures. */
        private fun heights(context: Context, state: Boolean): Pair<Float, Float> {
            val settings = AppSettings(context)
            val choice = settings.widgetImages
            val side = imageSide(choice)
            // Each picture is drawn with clear room around it, as loadImages does.
            val picture = if (choice == "off" || settings.widgetShows == "pinned") 0 else side + 2 * maxOf(4, (48 - side + 1) / 2)
            return WidgetSpace.heights(settings.widgetLines, textSize(settings.widgetText), context.resources.configuration.fontScale, state, picture)
        }
        /** Small, medium or large pictures in dp. */
        private fun imageSide(choice: String) = when (choice) { "small" -> 36; "large" -> 64; else -> 48 }
        /** Small, medium or large text in sp. */
        private fun textSize(choice: String) = when (choice) { "small" -> 12f; "large" -> 16f; else -> 14f }

        /** Debug builds log what a widget read cost, with the process's memory high-water mark, to check it against a whole-file read. */
        private fun trace(what: String, started: Long) {
            if (!app.klipino.BuildConfig.DEBUG) return
            val memory = try { File("/proc/self/status").readLines().filter { it.startsWith("VmHWM") || it.startsWith("VmRSS") }.joinToString(", ") { it.replace(WHITESPACE, " ") } } catch (_: Exception) { "" }
            android.util.Log.d("KlipinoWidget", "$what: ${SystemClock.elapsedRealtime() - started} ms; $memory")
        }

        private fun preview(text: String) =
            text.take(PREVIEW_CHARS * 4).replace(WHITESPACE, " ").trim().take(PREVIEW_CHARS)
    }

    /** Hands the launcher a factory for the list rows. */
    class Service : RemoteViewsService() {
        override fun onGetViewFactory(intent: Intent): RemoteViewsFactory = Rows(applicationContext, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID))
    }

    /** Row factory. The launcher calls it on binder threads, where blocking reads are allowed. */
    private class Rows(private val context: Context, private val id: Int) : RemoteViewsService.RemoteViewsFactory {
        /** Images, entries and how Settings wants them drawn: replaced together so a row never mixes two reads. */
        private class Shown(val images: List<Pair<String, Bitmap>> = emptyList(), val rows: List<Item> = emptyList(), val lines: Int = 2, val text: Float = 14f, val clear: Boolean = false) {
            // Images share the first row.
            val shift = if (images.isEmpty()) 0 else 1
        }
        @Volatile private var data = Shown()
        override fun onCreate() { }
        override fun onDataSetChanged() {
            val settings = AppSettings(context)
            // Rows that could not be read now (the recorder stopped halfway, the file is busy, memory ran short) stay as they were.
            // The pictures are the list's first row: they stay out where the widget is too low for them and two whole rows.
            data = Shown(if (roomForPictures(context, id)) loadImages(context) else emptyList(), load(context, data.rows.isNotEmpty()) ?: data.rows, settings.widgetLines,
                textSize(settings.widgetText), settings.widgetBackground == "clear")
        }
        override fun onDestroy() { data = Shown() }
        override fun getCount() = data.let { it.rows.size + it.shift }
        override fun getLoadingView(): RemoteViews? = null
        override fun getViewTypeCount() = 2
        override fun getItemId(position: Int) = data.let { if (position < it.shift) Long.MIN_VALUE else it.rows.getOrNull(position - it.shift)?.id ?: -1L }
        override fun hasStableIds() = true

        override fun getViewAt(position: Int): RemoteViews {
            val shown = data
            if (position < shown.shift) return RemoteViews(context.packageName, R.layout.widget_images).apply {
                IMAGE_SLOTS.forEachIndexed { index, slot ->
                    val image = shown.images.getOrNull(index)
                    setViewVisibility(slot, if (image != null) View.VISIBLE else View.GONE)
                    if (image != null) {
                        setImageViewBitmap(slot, image.second)
                        // Each picture has its own name for a screen reader: its place in the line, the newest first.
                        setContentDescription(slot, context.getString(R.string.widget_image, index + 1))
                        setOnClickFillInIntent(slot, Intent().putExtra(EXTRA_IMAGE, image.first))
                    }
                }
            }
            return row(shown.rows.getOrNull(position - shown.shift), shown)
        }
        private fun row(entry: Item?, shown: Shown) = RemoteViews(context.packageName, R.layout.widget_row).apply {
            if (entry == null) return@apply
            val title = entry.title
            // A title takes the first line of an item; with one line per item it stands alone.
            val lines = if (title != null) shown.lines - 1 else shown.lines
            setViewVisibility(R.id.widget_row_title, if (title != null) View.VISIBLE else View.GONE)
            if (title != null) setTextViewText(R.id.widget_row_title, preview(title))
            setViewVisibility(R.id.widget_row_text, if (lines > 0) View.VISIBLE else View.GONE)
            setTextViewText(R.id.widget_row_text, preview(entry.text))
            setInt(R.id.widget_row_text, "setMaxLines", maxOf(1, lines))
            setTextViewTextSize(R.id.widget_row_title, TypedValue.COMPLEX_UNIT_SP, shown.text)
            setTextViewTextSize(R.id.widget_row_text, TypedValue.COMPLEX_UNIT_SP, shown.text)
            setViewVisibility(R.id.widget_row_pin, if (entry.pinned && !shown.clear) View.VISIBLE else View.GONE)
            setViewVisibility(R.id.widget_row_pin_strong, if (entry.pinned && shown.clear) View.VISIBLE else View.GONE)
            setOnClickFillInIntent(R.id.widget_row, Intent().putExtra(EXTRA_ID, entry.id).putExtra(EXTRA_MARK, WidgetRow.mark(entry.text, entry.title)))
        }
    }

    /** Copies the tapped entry or image. The read runs off the main thread; the clipboard write on it. */
    class CopyReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val app = context.applicationContext
            val id = intent.getLongExtra(EXTRA_ID, -1L)
            val name = intent.getStringExtra(EXTRA_IMAGE)
            val mark = if (intent.hasExtra(EXTRA_MARK)) intent.getIntExtra(EXTRA_MARK, 0) else null
            val pending = goAsync()
            Thread {
                var moved = false
                val clip = try {
                    // A row drawn before the app lock went on copies nothing.
                    if (AppLock.enabled(app)) null else if (name != null) ImageStore.find(app, name)?.let { ImageStrip.clip(app, it) }
                    // The entry at this place is no longer the one the row showed (pinned entries were moved, or it was edited).
                    else text(app, id)?.let { (text, title) -> if (WidgetRow.mark(text, title) == mark) ClipData.newPlainText("Klipino", text) else { moved = true; null } }
                } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
                app.mainExecutor.execute {
                    try {
                        // Gone or changed since the widget was drawn: redraw it so the row does not stay.
                        if (clip == null) { toast(app, if (moved) R.string.widget_changed else R.string.widget_gone); refresh(app) } else {
                            app.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                            // Android 13 and later show their own copy confirmation.
                            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) toast(app, R.string.widget_copied)
                        }
                    } catch (_: Exception) {
                    } finally { pending.finish() }
                }
            }.start()
        }

        private fun toast(context: Context, message: Int) = Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
    }
}

/**
 * A tapped row names its entry by id, and an id is a place in the list: after pinned entries are moved, the id a row was drawn
 * with can name another entry until the widget redraws. The row therefore also carries a mark of what it showed, and a tap copies
 * only the entry that still matches it. The mark is made from the start of the text, which the recorder sends with each row
 * ([SearchPreview.snippet]), and the title, both of which the launcher has already; never the whole text.
 */
internal object WidgetRow {
    fun mark(text: String, title: String?): Int = (app.klipino.core.SearchPreview.snippet(text, "") + "\u0000" + title.orEmpty()).hashCode()
}

/** What the widget's layouts measure, in dp. The widget chooses its layout for a size by these; a test holds them to the layout files. */
internal object WidgetSpace {
    /** Around the whole widget: 4dp above, 8dp below. */
    const val AROUND = 12f
    /** The heading, and the state line. */
    const val LINE = 48f
    /** The least a row takes, the room above and below its lines, and the line between two rows. */
    const val ROW = 56f
    const val ROW_PADDING = 12f
    const val DIVIDER = 1f
    /** Above and below the line of pictures. */
    const val PICTURES_PADDING = 6f
    /** A line of text takes about this many times its size: 19dp for 14sp on a phone. */
    const val LINE_HEIGHT = 1.36f

    /**
     * The heights from which there is room for the heading, the state line (when [state] is shown) and two whole rows of [lines]
     * lines of [text] sp at the phone's font [scale], then also for a line of pictures [picture] dp high (0 for none). The second
     * row counts as whole once its lines show: the room under them may go. The heading's 16sp name, or the state line's name in
     * two lines, can make those taller than 48dp at a large font size.
     */
    fun heights(lines: Int, text: Float, scale: Float, state: Boolean, picture: Int): Pair<Float, Float> {
        val row = maxOf(ROW, 2 * ROW_PADDING + lines * LINE_HEIGHT * text * scale) + DIVIDER
        val plain = AROUND + maxOf(LINE, LINE_HEIGHT * 16f * scale) + (if (state) maxOf(LINE, 2 * LINE_HEIGHT * 14f * scale) else 0f) + 2 * row - (ROW_PADDING - 2f)
        return plain to plain + if (picture > 0) picture + 2 * PICTURES_PADDING else 0f
    }
}

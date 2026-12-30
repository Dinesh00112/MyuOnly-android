package local.musicplayer

import android.app.usage.StorageStatsManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.storage.StorageManager
import android.text.format.Formatter
import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.io.File

/** How full the phone is, in whole percent. */
internal fun percentUsed(total: Long, free: Long) = if (total <= 0) 0 else ((total - free) * 100 / total).toInt().coerceIn(0, 100)

/**
 * What uses space, and a page to clear it. Everything the app keeps is in its own folders, for which Android has no permission to ask:
 * other apps cannot read them, and they go when the app is removed.
 */
object Storage {
    const val HIGH = 75 // percent of the phone from which it is pointed out

    class Use(val percent: Int, val free: Long, val songs: Long, val unfinished: Long, val covers: Long, val leftovers: Long, val own: Long, val app: Long) {
        val all get() = songs + unfinished + covers + leftovers + own + app
        val unneeded get() = covers + leftovers
        val isHigh get() = percent >= HIGH
    }

    var last: Use? = null // as measured the last time
        private set
    private var at = 0L
    private var measuring = false
    private val screen = Handler(Looper.getMainLooper())

    /** Measures again if the last time was a while ago, or [now]. Answers on the main thread. */
    fun measure(context: Context, now: Boolean = false, done: (Use) -> Unit) {
        val time = android.os.SystemClock.elapsedRealtime()
        if (!now && (measuring || last != null && time - at < 20_000)) return
        at = time
        measuring = true
        val app = context.applicationContext
        Thread {
            val use = runCatching { read(app) }.onFailure { android.util.Log.w("MusicPlayer", "Storage", it) }.getOrNull()
            screen.post { measuring = false; if (use != null) { last = use; done(use) } }
        }.start()
    }

    private fun size(file: File): Long = if (file.isDirectory) file.listFiles().orEmpty().sumOf { size(it) } else file.length()
    /** Files in the cache that nothing needs: not the covers, which are counted apart, and not what Android itself keeps there. */
    private fun leftovers(app: Context) = app.cacheDir.listFiles().orEmpty().filter { it.name != "covers" && !it.name.startsWith("oat") && !(it.name == "update.apk" && Updates.working) }

    private fun read(app: Context): Use {
        val stats = app.getSystemService(StorageStatsManager::class.java)
        val free = stats.getFreeBytes(StorageManager.UUID_DEFAULT)
        val songs = Downloads.finishedSize()
        val unfinished = Downloads.unfinishedSize()
        val folders = listOf("shared_prefs", "databases", "files").sumOf { size(File(app.dataDir, it)) }
        return Use(
            percentUsed(stats.getTotalBytes(StorageManager.UUID_DEFAULT), free), free, songs, unfinished, size(File(app.cacheDir, "covers")), leftovers(app).sumOf { size(it) },
            (folders - songs - unfinished).coerceAtLeast(0), File(app.applicationInfo.sourceDir).length()
        )
    }

    /** What nothing is lost with: pictures that are fetched again when they are shown, and files that were left over. */
    private fun clearCache(main: MainActivity, done: () -> Unit) {
        val app = main.applicationContext
        Thread {
            runCatching { YouTube.pictures.cache?.evictAll() }
            leftovers(app).forEach { it.deleteRecursively() }
            screen.post { Updates.forget(); done() }
        }.start()
    }

    fun words(main: MainActivity) = last?.let { if (it.isHigh) "Your phone is ${it.percent}% full. Clear some space" else "${bytes(main, it.all)} used by Oryth" } ?: "What uses space, and clearing it"

    private fun bytes(context: Context, size: Long) = Formatter.formatShortFileSize(context, size)

    fun open(main: MainActivity) {
        val window = Screen(main, R.layout.storage)
        val page = window.page
        page.findViewById<ImageButton>(R.id.storageClose).setOnClickListener { window.dismiss() }
        val list = page.findViewById<LinearLayout>(R.id.storageList)

        fun row(use: Use, name: String, about: String, size: Long, button: String? = null, run: () -> Unit = {}) {
            val row = main.layoutInflater.inflate(R.layout.storage_row, list, false)
            row.findViewById<TextView>(R.id.name).text = name
            row.findViewById<TextView>(R.id.by).text = about
            row.findViewById<TextView>(R.id.size).text = bytes(main, size)
            row.findViewById<LinearProgressIndicator>(R.id.progress).progress = if (use.all == 0L) 0 else (size * 100 / use.all).toInt()
            row.findViewById<Button>(R.id.clear).apply {
                visibility = if (button == null) View.GONE else View.VISIBLE
                text = button
                contentDescription = "$button: $name"
                isEnabled = size > 0
                setOnClickListener { Haptics.play(Haptics.Kind.TAP); run() }
            }
            list.addView(row)
        }

        fun draw(use: Use) {
            if (!window.isShowing) return
            fun again() = measure(main, now = true) { draw(it); main.redraw() }
            fun sure(title: String, words: String, button: String, run: () -> Unit) {
                MaterialAlertDialogBuilder(main).setTitle(title).setMessage(words).setNegativeButton("Keep", null).setPositiveButton(button) { _, _ -> run() }.show()
            }
            fun clearCache() = clearCache(main) { main.say("Cleared ${bytes(main, use.unneeded)}"); again() }

            // Red with white words, so it stands out in every theme and colour.
            val plain = if (use.isHigh) android.graphics.Color.WHITE else main.getColor(R.color.text)
            page.findViewById<View>(R.id.storagePanel).backgroundTintList = if (use.isHigh) android.content.res.ColorStateList.valueOf(main.getColor(R.color.warning)) else null
            page.findViewById<TextView>(R.id.storagePhone).apply { text = "Your phone is ${use.percent}% full"; setTextColor(plain) }
            page.findViewById<TextView>(R.id.storageFree).apply { text = "${bytes(main, use.free)} free. Oryth uses ${bytes(main, use.all)}."; setTextColor(if (use.isHigh) plain else main.getColor(R.color.dim)) }
            page.findViewById<LinearProgressIndicator>(R.id.storageBar).apply { progress = use.percent; setIndicatorColor(if (use.isHigh) plain else main.accent()); if (use.isHigh) trackColor = 0xFFD98C87.toInt() }
            page.findViewById<View>(R.id.storageHigh).visibility = if (use.isHigh) View.VISIBLE else View.GONE
            page.findViewById<Button>(R.id.storageClear).apply {
                text = if (use.unneeded > 0) "Clear unneeded data (${bytes(main, use.unneeded)})" else "Nothing unneeded to clear"
                isEnabled = use.unneeded > 0
                setOnClickListener { Haptics.play(Haptics.Kind.TAP); clearCache() }
            }

            list.removeAllViews()
            val songs = Downloads.songs
            val waiting = Downloads.waiting
            row(use, "Downloaded songs", if (songs.size == 1) "1 song, plays without internet" else "${songs.size} songs, play without internet", use.songs, "Delete all") {
                sure(if (songs.size == 1) "Delete the downloaded song?" else "Delete all ${songs.size} downloaded songs?", "They stay in your playlists and liked songs, and then play over the internet. To delete only some, open Downloads and select them.", "Delete all") { Downloads.remove(songs); again() }
            }
            if (waiting.isNotEmpty() || use.unfinished > 0) row(use, "Unfinished downloads", if (waiting.size == 1) "1 song on the way or paused" else "${waiting.size} songs on the way or paused", use.unfinished.coerceAtLeast(1), "Cancel all") {
                sure("Cancel the unfinished downloads?", "What has arrived of them is deleted. The finished songs stay.", "Cancel all") { Downloads.remove(waiting); again() }
            }
            row(use, "Cache", "Album pictures and leftover files. They come back when needed", use.unneeded, "Clear") { clearCache() }
            row(use, "Your music data", "Playlists, liked songs, history and settings. Kept", use.own)
            row(use, "The app", "Needed for Oryth to run", use.app)
        }
        window.show()
        last?.let { draw(it) }
        measure(main, now = true) { draw(it) }
    }
}

package local.musicplayer

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.Executors

/** Songs kept on the phone, inside the app's own folder. Used from the main thread, except where noted. */
object Downloads {
    private lateinit var prefs: SharedPreferences
    private lateinit var folder: File
    private val screen = Handler(Looper.getMainLooper())

    var songs = listOf<Song>() // finished, the latest first
        private set
    var waiting = listOf<Song>()
        private set
    var percent = 0 // of the first waiting song
        private set
    var changed: () -> Unit = {}
    var problem: (String) -> Unit = {}

    fun open(context: Context) {
        prefs = context.getSharedPreferences("playlist", Context.MODE_PRIVATE)
        folder = File(context.filesDir, "songs").apply { mkdirs() }
        songs = readSongs(prefs.getString("downloads", null)).filter { file(it.id) != null }
        waiting = readSongs(prefs.getString("downloading", null))
    }

    /** From any thread: the finished audio of this song, if it was downloaded. */
    fun file(id: String) = File(folder, "$id.audio").takeIf { it.exists() }
    /** From any thread. */
    fun cover(id: String) = File(folder, "$id.jpg").takeIf { it.exists() }

    fun has(song: Song) = songs.any { it.id == song.id }
    fun isWaiting(song: Song) = waiting.any { it.id == song.id }
    fun size() = songs.sumOf { file(it.id)?.length() ?: 0 }

    fun add(context: Context, more: List<Song>) {
        waiting = waiting + more.filter { !has(it) && !isWaiting(it) }.map { it.copy(queued = false) }
        save()
        resume(context)
    }

    fun resume(context: Context) { if (waiting.isNotEmpty()) context.startForegroundService(Intent(context, DownloadService::class.java)) }

    fun remove(song: Song) {
        songs = songs.filter { it.id != song.id }
        waiting = waiting.filter { it.id != song.id }
        for (end in listOf("audio", "jpg", "part")) File(folder, "${song.id}.$end").delete()
        save()
    }

    private fun save() {
        fun text(list: List<Song>) = JSONArray(list.map { it.toJson() }).toString()
        prefs.edit().putString("downloads", text(songs)).putString("downloading", text(waiting)).apply()
        changed()
    }

    // The rest runs in the download thread

    private fun <T> onScreen(run: () -> T): T = java.util.concurrent.FutureTask(run).also { screen.post(it) }.get()

    /** Downloads until nothing is waiting. */
    fun work(show: (Song, Int, Int) -> Unit) {
        while (true) {
            val (song, left) = onScreen { waiting.firstOrNull()?.also { percent = 0 } to waiting.size }
            if (song == null) return
            show(song, 0, left)
            try {
                fetch(song) { done -> onScreen { percent = done; changed(); isWaiting(song) }.also { show(song, done, left) } }
                onScreen { if (isWaiting(song)) { waiting = waiting.filter { it.id != song.id }; songs = listOf(song) + songs; save() } else remove(song) }
            } catch (e: Removed) {
                File(folder, "${song.id}.part").delete()
            } catch (e: SongUnavailable) {
                onScreen { waiting = waiting.filter { it.id != song.id }; save(); problem("“${song.title}” is not available to download") }
            } catch (e: IOException) {
                android.util.Log.w("MusicPlayer", "Download failed", e)
                onScreen { changed(); problem("Downloads paused. They go on when you open the app with internet.") }
                return
            }
        }
    }

    private class Removed : IOException()

    /** [progress] answers whether the song is still wanted. */
    private fun fetch(song: Song, progress: (Int) -> Boolean) {
        val part = File(folder, "${song.id}.part")
        var total = Long.MAX_VALUE
        var at = 0L
        var failures = 0
        FileOutputStream(part).use { out ->
            while (at < total) try {
                val request = Request.Builder().url(YouTube.link(song.id)).header("Range", "bytes=$at-${at + 1024 * 1024 - 1}").build()
                YouTube.http.newCall(request).execute().use {
                    if (it.code != 206) { YouTube.forget(song.id); throw IOException("YouTube refused the audio (${it.code})") }
                    val size = it.header("Content-Range")!!.substringAfterLast('/').toLong()
                    if (total != Long.MAX_VALUE && size != total) throw IOException("The audio changed")
                    total = size
                    val bytes = it.body!!.bytes()
                    if (bytes.isEmpty()) throw IOException("The connection closed early")
                    out.write(bytes)
                    at += bytes.size
                }
                failures = 0
                if (!progress((at * 100 / total).toInt())) throw Removed()
            } catch (e: SongUnavailable) {
                throw e
            } catch (e: Removed) {
                throw e
            } catch (e: IOException) {
                if (++failures > 4) throw e
                Thread.sleep(1500L * failures)
            }
        }
        val address = artUrl(song.art, 544) ?: uploadPicture(song.id, "hqdefault")
        runCatching {
            YouTube.pictures.newCall(Request.Builder().url(address).build()).execute().use { if (it.isSuccessful) File(folder, "${song.id}.jpg").writeBytes(it.body!!.bytes()) }
        }
        if (!part.renameTo(File(folder, "${song.id}.audio"))) throw IOException("Could not save the song")
    }
}

/** Keeps downloading while the app is in the background. */
class DownloadService : Service() {
    private val worker = Executors.newSingleThreadExecutor()
    private var working = false
    private val screen = Handler(Looper.getMainLooper())

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        val notices = getSystemService(NotificationManager::class.java)
        notices.createNotificationChannel(NotificationChannel("downloads", "Downloads", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notice = NotificationCompat.Builder(this, "downloads").setSmallIcon(R.drawable.ic_download).setContentTitle("Downloading songs").setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
        ServiceCompat.startForeground(this, 7, notice.build(), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        if (working) return START_NOT_STICKY
        working = true
        worker.execute {
            try {
                Downloads.work { song, percent, left ->
                    notices.notify(7, notice.setContentTitle(song.title).setContentText(if (left > 1) "$left songs left" else "Downloading").setProgress(100, percent, false).build())
                }
            } finally {
                screen.post { working = false; ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE); stopSelf() }
            }
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, type: Int) { stopSelf() }
    override fun onDestroy() { worker.shutdownNow(); super.onDestroy() }
}

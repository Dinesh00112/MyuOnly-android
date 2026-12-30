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
import okhttp3.Call
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** The song to start next: the first one waiting that is not on its way and not in [skip], if fewer than [most] are on their way. */
internal fun nextDownload(waiting: List<String>, running: Set<String>, skip: Set<String>, most: Int) =
    if (running.size >= most) null else waiting.firstOrNull { it !in running && it !in skip }

/** How fast something arrives, over the last seconds. */
internal class Speed {
    private val samples = ArrayDeque<Pair<Long, Long>>() // when, and how many bytes had arrived until then

    fun add(ms: Long, bytes: Long) {
        samples.addLast(ms to bytes)
        while (samples.size > 2 && ms - samples.first().first > 8000) samples.removeFirst()
    }
    /** Bytes in a second. 0 while it is not known. */
    val now: Long get() {
        val (from, before) = samples.firstOrNull() ?: return 0
        val (to, after) = samples.last()
        return if (to - from < 900) 0 else (after - before) * 1000 / (to - from)
    }
}

internal fun speedWords(bytes: Long) = if (bytes >= 1_000_000) String.format(java.util.Locale.ROOT, "%.1f MB/s", bytes / 1e6) else "${bytes / 1000} KB/s"

/** The time [bytes] take at this [speed], or null when nothing arrives. */
internal fun timeLeft(bytes: Long, speed: Long): String? {
    if (speed < 1000) return null
    val seconds = bytes / speed + 1
    return when { seconds < 60 -> "$seconds s left"; seconds < 3600 -> "${(seconds + 59) / 60} min left"; else -> "${seconds / 3600} h ${seconds / 60 % 60} min left" }
}

/** Songs kept on the phone, inside the app's own folder. Used from the main thread, except where noted. */
object Downloads {
    const val AT_ONCE = 5 // the other songs wait for their turn

    private lateinit var prefs: SharedPreferences
    private lateinit var folder: File
    private val screen = Handler(Looper.getMainLooper())

    var songs = listOf<Song>() // finished, the latest first
        private set(all) { field = all; finishedIds = all.mapTo(HashSet()) { it.id }; allSize = -1 }
    var waiting = listOf<Song>() // with the ones on their way
        private set(all) { field = all; waitingIds = all.mapTo(HashSet()) { it.id } }
    private var finishedIds = setOf<String>()
    private var waitingIds = setOf<String>()
    private var allSize = -1L // of the finished songs, or -1 until it is asked for
    var changed: () -> Unit = {}
    /** Every second while songs are on their way. */
    var progress: () -> Unit = {}
    var problem: (String) -> Unit = {}

    fun open(context: Context) {
        prefs = context.getSharedPreferences("playlist", Context.MODE_PRIVATE)
        folder = File(context.filesDir, "songs").apply { mkdirs() }
        // What an interrupted download left behind
        folder.listFiles()?.forEach { if (it.name.endsWith(".part") || it.name.endsWith(".jpg") && file(it.name.removeSuffix(".jpg")) == null) it.delete() }
        songs = Lists.songs("downloads").filter { file(it.id) != null }
        waiting = Lists.songs("downloading").filter { !has(it) }
        paused = prefs.getStringSet("downloads paused", null).orEmpty().filter { id -> waiting.any { it.id == id } }.toSet()
    }

    /** From any thread: the finished audio of this song, if it was downloaded. */
    fun file(id: String) = File(folder, "$id.audio").takeIf { it.exists() }
    /** From any thread. */
    fun cover(id: String) = File(folder, "$id.jpg").takeIf { it.exists() }

    fun has(song: Song) = song.id in finishedIds
    fun isWaiting(song: Song) = song.id in waitingIds
    /** How much of the song has arrived, or null when nothing of it has. */
    fun percent(song: Song) = (running[song.id] ?: held[song.id]?.takeIf { it.total > 0 })?.percent
    fun isRunning(song: Song) = song.id in running
    fun isPaused(song: Song) = song.id in paused
    /** What a waiting song is doing, in words. */
    fun state(song: Song): String {
        val job = running[song.id] ?: held[song.id]
        val size = job?.takeIf { it.total > 0 }?.let { String.format(java.util.Locale.ROOT, "%.1f of %.1f MB", it.at / 1e6, it.total / 1e6) }
        return when {
            song.id in paused -> listOfNotNull("Paused", size).joinToString(", ")
            job == null || song.id !in running -> "In queue"
            size == null -> "Starting"
            else -> listOfNotNull(size, timeLeft(job.total - job.at, job.speed.now)).joinToString(", ")
        }
    }
    val pausedCount get() = paused.size
    val runningCount get() = running.size
    /** How far all of them are together, from 0 to 100. */
    val allPercent get() = (finished + waiting.size).let { if (it == 0) 0 else (finished * 100 + running.values.sumOf { job -> job.percent }) / it }
    /** The speed of the network for all songs together, and the time until the last one is there. */
    fun speedAndTime(): String {
        if (running.isEmpty()) return "Nothing is downloading now"
        val now = speed.now
        if (now < 1000) return "Measuring the speed…"
        // The size of a song is only known once it has started. Until then it is guessed from its length.
        val known = running.values.filter { it.total > 0 && it.song.seconds > 0 }
        val perSecond = if (known.isEmpty()) 17_000 else known.sumOf { it.total } / known.sumOf { it.song.seconds }
        val left = waiting.filter { it.id !in paused }.sumOf { song -> running[song.id]?.takeIf { it.total > 0 }?.let { it.total - it.at } ?: (song.seconds * perSecond) }
        return listOfNotNull(speedWords(now), timeLeft(left, now)?.let { "about $it" }).joinToString(", ")
    }
    fun size(): Long { if (allSize < 0) allSize = songs.sumOf { file(it.id)?.length() ?: 0 }; return allSize }

    fun add(context: Context, more: List<Song>) {
        waiting = waiting + more.filter { !has(it) && !isWaiting(it) }.distinctBy { it.id }.map { it.copy(queued = false) }
        save()
        resume(context)
    }

    fun resume(context: Context) { if (waiting.any { it.id !in paused }) context.startForegroundService(Intent(context, DownloadService::class.java)) }

    /** Stops songs for now. What has arrived is kept, and the next in the queue take their places. */
    fun pause(some: List<Song>) {
        val ids = some.filter { isWaiting(it) }.map { it.id }.toSet()
        paused += ids
        for (id in ids) running.remove(id)?.let { job -> held[id] = job; job.stop() }
        save()
        start()
    }

    /** Goes on with paused songs. They are the next ones to start. */
    fun unpause(context: Context, some: List<Song>) {
        val ids = some.map { it.id }.filter { it in paused }.toSet()
        paused -= ids
        waiting = waiting.filter { it.id in ids } + waiting.filter { it.id !in ids }
        save()
        resume(context)
    }

    /** What the unfinished songs take up. Reads the folder, so not for the main thread. */
    fun unfinishedSize() = folder.listFiles().orEmpty().filter { it.name.endsWith(".part") }.sumOf { it.length() }
    /** What the finished songs and their covers take up. Reads the folder, so not for the main thread. */
    fun finishedSize() = folder.listFiles().orEmpty().filter { !it.name.endsWith(".part") }.sumOf { it.length() }

    /** Deletes finished songs, and cancels the ones that are waiting or on their way. Nothing of them stays on the phone. */
    fun remove(gone: List<Song>) {
        val ids = gone.map { it.id }.toSet()
        for (id in ids) {
            running.remove(id)?.let { it.stop(); it.clean() }
            held.remove(id)?.clean()
            for (end in listOf("audio", "jpg")) File(folder, "$id.$end").delete()
        }
        failed -= ids
        paused -= ids
        songs = songs.filter { it.id !in ids }
        waiting = waiting.filter { it.id !in ids }
        save()
        start()
    }

    private fun save() {
        Lists.put("downloads", songs)
        Lists.put("downloading", waiting)
        if (prefs.getStringSet("downloads paused", null).orEmpty() != paused) prefs.edit().putStringSet("downloads paused", paused).apply()
        changed()
    }

    // The songs on their way

    /** One try at a song, or the rest of [before], which was paused. The files of each have their own names, so a cancelled one that is still ending cannot touch a new one of the same song. */
    private class Job(val song: Song, number: Int, before: Job? = null) {
        val audio: File = before?.audio ?: File(folder, "${song.id}.$number.part")
        val cover = File(folder, "${song.id}.$number.jpg.part")
        @Volatile var at: Long = before?.at ?: 0L // bytes that have arrived
        @Volatile var total: Long = before?.total ?: 0L // 0 until it is known
        val percent get() = if (total == 0L) 0 else (at * 100 / total).toInt()
        val speed = Speed()
        private val end = CountDownLatch(1)
        @Volatile private var call: Call? = null
        val stopped get() = end.count == 0L

        fun stop() { end.countDown(); call?.cancel() }
        fun clean() { audio.delete(); cover.delete() }
        /** Waits, but not longer than until the song is cancelled. */
        fun rest(ms: Long) { end.await(ms, TimeUnit.MILLISECONDS) }
        fun ask(client: okhttp3.OkHttpClient, request: Request): okhttp3.Response {
            val next = client.newCall(request)
            call = next
            if (stopped) throw Stopped()
            return next.execute()
        }
    }
    private class Stopped : IOException()

    private val workers = Executors.newCachedThreadPool()
    private val running = LinkedHashMap<String, Job>()
    private var paused = setOf<String>() // by the person
    private val held = HashMap<String, Job>() // the paused ones that had begun
    private val failed = mutableSetOf<String>() // tried again once after the others, and the next time the downloads are started
    private var again = false
    private var failuresInARow = 0
    private var jobs = 0
    private var finished = 0 // since the service started
    private var service: DownloadService? = null
    private val received = java.util.concurrent.atomic.AtomicLong()
    private var speed = Speed()
    private val ticker = object : Runnable {
        override fun run() {
            val now = android.os.SystemClock.elapsedRealtime()
            speed.add(now, received.get())
            running.values.forEach { it.speed.add(now, it.at) }
            progress()
            show()
            screen.postDelayed(this, 1000)
        }
    }

    /** The service is there, so songs can be fetched. */
    fun begin(from: DownloadService) {
        if (service == null) { finished = 0; speed = Speed(); screen.removeCallbacks(ticker); screen.post(ticker) }
        service = from
        failed.clear()
        again = false
        failuresInARow = 0
        start()
    }

    /** The service has to end. The songs that were on their way wait for the next time. */
    fun halt() {
        service = null
        screen.removeCallbacks(ticker)
        if (running.isEmpty()) return
        running.values.forEach { it.stop(); it.clean() }
        running.clear()
        changed()
    }

    /** Fills the free places, and ends the service when there is nothing left to do. */
    private fun start(): Unit {
        val from = service ?: return
        // When this many fail one after another there is probably no internet, so the rest is not tried.
        while (failuresInARow < AT_ONCE) {
            val id = nextDownload(waiting.map { it.id }, running.keys, failed + paused, AT_ONCE) ?: break
            val job = Job(waiting.first { it.id == id }, ++jobs, held.remove(id))
            running[id] = job
            workers.execute { work(job) }
        }
        if (running.isEmpty() && failed.isNotEmpty() && failuresInARow < AT_ONCE && !again) {
            // YouTube refuses a song now and then when many are asked for.
            again = true
            failed.clear()
            return start()
        }
        changed()
        if (running.isNotEmpty()) return show()
        service = null
        screen.removeCallbacks(ticker)
        if (failed.isNotEmpty() || failuresInARow >= AT_ONCE) problem(if (folder.usableSpace < 20_000_000) "The phone is full, so the downloads stopped. See Profile, Storage." else "Downloads stopped. They go on the next time you open the app with internet.")
        from.finish()
    }

    private fun show() {
        val title = if (running.size == 1) running.values.first().song.title else "Downloading ${running.size} songs"
        val later = waiting.size - running.size - paused.size
        service?.show(title, (if (later > 0) "$later in queue, " else "") + speedAndTime().replaceFirstChar { if (later > 0) it.lowercase() else it.uppercase() }, allPercent)
    }

    /** The job ended by itself. One that was cancelled is no longer looked at. */
    private fun ended(job: Job, error: Exception?) {
        val song = job.song
        if (job.stopped) { if (held[song.id]?.audio != job.audio && running[song.id]?.audio != job.audio) job.audio.delete(); job.cover.delete(); return }
        running.remove(song.id)
        val saved = error == null && job.audio.renameTo(File(folder, "${song.id}.audio"))
        if (saved) {
            if (job.cover.exists()) job.cover.renameTo(File(folder, "${song.id}.jpg"))
            songs = listOf(song) + songs
            finished++
            failuresInARow = 0
        }
        job.clean()
        if (saved || error is SongUnavailable) { waiting = waiting.filter { it.id != song.id }; save() }
        else { failed += song.id; failuresInARow++ }
        if (error is SongUnavailable) problem("“${song.title}” is not available to download")
        start()
    }

    // The rest runs in the download threads

    private fun work(job: Job) {
        val error = try { fetch(job); null } catch (e: Exception) {
            if (!job.stopped) android.util.Log.w("MusicPlayer", "Download failed", e)
            e
        }
        screen.post { ended(job, error) }
    }

    private fun fetch(job: Job) {
        val song = job.song
        val bytes = ByteArray(32 * 1024)
        var failures = 0
        RandomAccessFile(job.audio, "rw").use { out ->
            while (job.total == 0L || job.at < job.total) try {
                if (job.stopped) throw Stopped()
                val request = Request.Builder().url(YouTube.link(song.id)).header("Range", "bytes=${job.at}-${job.at + 1024 * 1024 - 1}").build()
                job.ask(YouTube.http, request).use {
                    if (it.code != 206) { YouTube.forget(song.id); throw IOException("YouTube refused the audio (${it.code})") }
                    val size = it.header("Content-Range")!!.substringAfterLast('/').toLong()
                    if (job.total != 0L && size != job.total) { job.at = 0; job.total = 0; throw IOException("The audio changed") }
                    job.total = size
                    val from = it.body!!.byteStream()
                    out.seek(job.at)
                    var some = false
                    while (true) {
                        val count = from.read(bytes)
                        if (count < 0) break
                        if (job.stopped) throw Stopped()
                        out.write(bytes, 0, count)
                        job.at += count
                        received.addAndGet(count.toLong())
                        some = true
                    }
                    if (!some) throw IOException("The connection closed early")
                }
                failures = 0
                if (job.at == job.total) out.setLength(job.total)
            } catch (e: SongUnavailable) {
                throw e
            } catch (e: IOException) {
                if (job.stopped || ++failures > 4) throw e
                job.rest(1500L * failures)
            }
        }
        val address = artUrl(song.art, 544) ?: uploadPicture(song.id, "hqdefault")
        runCatching {
            job.ask(YouTube.pictures, Request.Builder().url(address).build()).use { if (it.isSuccessful) job.cover.writeBytes(it.body!!.bytes()) }
        }
    }
}

/** Keeps downloading while the app is in the background. */
class DownloadService : Service() {
    private val notices by lazy { getSystemService(NotificationManager::class.java) }
    private val notice by lazy {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        NotificationCompat.Builder(this, "downloads").setSmallIcon(R.drawable.ic_download).setContentTitle("Downloading songs").setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true)
    }
    private var lastStart = 0

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        lastStart = id
        notices.createNotificationChannel(NotificationChannel("downloads", "Downloads", NotificationManager.IMPORTANCE_LOW))
        ServiceCompat.startForeground(this, 7, notice.build(), if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0)
        Downloads.begin(this)
        return START_NOT_STICKY
    }

    fun show(title: String, words: String, percent: Int) = notices.notify(7, notice.setContentTitle(title).setContentText(words).setProgress(100, percent, false).build())

    /** Ends, unless more songs were asked for in the meantime. */
    fun finish() { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE); stopSelf(lastStart) }

    override fun onTimeout(startId: Int, type: Int) { Downloads.halt(); finish() }
    override fun onDestroy() { Downloads.halt(); super.onDestroy() }
}

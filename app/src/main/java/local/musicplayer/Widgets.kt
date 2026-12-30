package local.musicplayer

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import android.widget.RemoteViews
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import okhttp3.Request
import java.util.concurrent.Executors

/** The home screen widgets. They are redrawn only when the song, the play button or the mood changes, never on a timer. */
object Widgets {
    private val drawing = Executors.newSingleThreadExecutor()
    private val pictures = object : LinkedHashMap<String, Bitmap>(8, 0.75f, true) { override fun removeEldestEntry(old: Map.Entry<String, Bitmap>) = size > 6 }
    @Volatile private var song: Song? = null
    @Volatile private var playing = false

    fun show(context: Context, now: Song?, isPlaying: Boolean) {
        if (now?.id == song?.id && isPlaying == playing) return
        song = now
        playing = isPlaying
        draw(context)
    }

    /** Call on the main thread. */
    fun draw(context: Context) {
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app)
        fun ids(kind: Class<*>) = manager.getAppWidgetIds(ComponentName(app, kind))
        val players = ids(PlayerWidget::class.java)
        val moods = ids(MoodWidget::class.java)
        val picks = ids(PicksWidget::class.java)
        val weeks = ids(WeekWidget::class.java)
        if (players.isEmpty() && moods.isEmpty() && picks.isEmpty() && weeks.isEmpty()) return
        val prefs = app.getSharedPreferences("playlist", Context.MODE_PRIVATE)
        val now = song ?: Lists.songs("songs").getOrNull(prefs.getInt("current", 0))
        val isPlaying = playing
        val showsMood = moods.isNotEmpty() || weeks.isNotEmpty()
        val mood = if (showsMood) Mood.now() else null
        val minutes = if (showsMood) Report(dayStart(0), Long.MAX_VALUE).minutes else 0
        if (weeks.isNotEmpty()) manager.updateAppWidget(weeks, week(app, mood, minutes))
        val quick = if (picks.isEmpty()) emptyList() else quick()
        drawing.execute {
            runCatching {
                if (players.isNotEmpty()) manager.updateAppWidget(players, player(app, now, isPlaying))
                if (moods.isNotEmpty()) manager.updateAppWidget(moods, mood(app, mood, minutes))
                if (picks.isNotEmpty()) manager.updateAppWidget(picks, picks(app, quick))
            }.onFailure { android.util.Log.w("MusicPlayer", "Widget failed", it) }
        }
    }

    /** Asks the home screen to add a widget, showing it as it will look. */
    fun add(context: Context, kind: Class<*>, failed: () -> Unit) {
        val app = context.applicationContext
        val manager = AppWidgetManager.getInstance(app)
        if (!manager.isRequestPinAppWidgetSupported) return failed()
        val prefs = app.getSharedPreferences("playlist", Context.MODE_PRIVATE)
        val now = song ?: Lists.songs("songs").getOrNull(prefs.getInt("current", 0))
        val mood = Mood.now()
        val minutes = Report(dayStart(0), Long.MAX_VALUE).minutes
        val quick = quick()
        drawing.execute {
            val look = runCatching { when (kind) {
                PlayerWidget::class.java -> player(app, now, playing)
                MoodWidget::class.java -> mood(app, mood, minutes)
                WeekWidget::class.java -> week(app, mood, minutes)
                else -> picks(app, quick)
            } }.getOrNull()
            android.os.Handler(app.mainLooper).post {
                val asked = runCatching { manager.requestPinAppWidget(ComponentName(app, kind), look?.let { android.os.Bundle().apply { putParcelable(AppWidgetManager.EXTRA_APPWIDGET_PREVIEW, it) } }, null) }
                if (asked.getOrDefault(false) != true) failed()
            }
        }
    }

    private fun quick() = (Store.recent.take(2) + Store.most + Store.recent + Store.liked).distinctBy { it.id }.take(4)

    internal fun press(app: Context, action: String, id: String = ""): PendingIntent = PendingIntent.getBroadcast(
        app, 0, Intent(app, WidgetPress::class.java).setAction(action).setData(android.net.Uri.parse("widget:$action/$id")), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )
    private fun opening(app: Context, action: String?) = PendingIntent.getActivity(
        app, if (action == null) 1 else 2, Intent(app, MainActivity::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun player(app: Context, song: Song?, playing: Boolean) = RemoteViews(app.packageName, R.layout.widget_player).apply {
        setTextViewText(R.id.name, song?.title ?: "Oryth")
        setTextViewText(R.id.by, song?.channel ?: "Tap to choose a song")
        setImageViewResource(R.id.play, if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        setContentDescription(R.id.play, if (playing) "Pause" else "Play")
        val cover = song?.let { cover(it) }
        if (cover == null) { setImageViewResource(R.id.art, R.drawable.ic_logo); setViewVisibility(R.id.back, View.GONE) }
        else {
            setImageViewBitmap(R.id.art, round(cover, 20f))
            // The cover, shrunk very small and stretched again, gives a soft background without any work for the phone later.
            setImageViewBitmap(R.id.back, round(Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(cover, 6, 6, true), 240, 240, true), 0f))
            setViewVisibility(R.id.back, View.VISIBLE)
        }
        setOnClickPendingIntent(R.id.widget, opening(app, null))
        for ((id, action) in listOf(R.id.prev to "previous", R.id.play to "play", R.id.next to "next")) setOnClickPendingIntent(id, press(app, action))
    }

    private fun mood(app: Context, mood: Mood?, minutes: Int) = RemoteViews(app.packageName, R.layout.widget_mood).apply {
        setTextViewText(R.id.name, mood?.title ?: "Your mood")
        setTextViewText(R.id.by, if (minutes == 0) "Play a few songs" else "$minutes min today")
        setInt(R.id.tint, "setColorFilter", mood?.color ?: 0xFF3D9BFF.toInt())
        setOnClickPendingIntent(R.id.widget, opening(app, MainActivity.SHOW_MOOD))
        setOnClickPendingIntent(R.id.play, if (mood == null) press(app, "play") else opening(app, MainActivity.SHOW_MOOD))
    }

    /** The dashboard: the mood now, the week's minutes and main mood, and a bar for each day. */
    private fun week(app: Context, mood: Mood?, today: Int) = RemoteViews(app.packageName, R.layout.widget_week).apply {
        val week = Report(dayStart(6), Long.MAX_VALUE)
        setTextViewText(R.id.name, mood?.title ?: week.moods.firstOrNull()?.first?.title ?: "Your mood")
        setTextViewText(R.id.by, if (mood != null) "right now" else if (week.moods.isEmpty()) "Play a few songs" else "this week")
        setTextViewText(R.id.minutes, "$today min today\n${week.minutes} min this week")
        setTextViewText(R.id.singer, week.topSinger?.let { "Top singer: $it" } ?: "")
        val letters = java.text.SimpleDateFormat("EEEEE", java.util.Locale.getDefault())
        val chart = WeekChart(app, (6 downTo 0).map { Report(dayStart(it), dayStart(it - 1)) }, (6 downTo 0).map { letters.format(java.util.Date(dayStart(it))) })
        val scale = app.resources.displayMetrics.density
        val wide = (190 * scale).toInt()
        val tall = (110 * scale).toInt()
        chart.measure(View.MeasureSpec.makeMeasureSpec(wide, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(tall, View.MeasureSpec.EXACTLY))
        chart.layout(0, 0, wide, tall)
        setImageViewBitmap(R.id.chart, Bitmap.createBitmap(wide, tall, Bitmap.Config.ARGB_8888).also { chart.draw(Canvas(it)) })
        setContentDescription(R.id.chart, chart.contentDescription)
        setOnClickPendingIntent(R.id.widget, opening(app, MainActivity.SHOW_MOOD))
    }

    private fun picks(app: Context, songs: List<Song>) = RemoteViews(app.packageName, R.layout.widget_picks).apply {
        for ((i, id) in listOf(R.id.pick1, R.id.pick2, R.id.pick3, R.id.pick4).withIndex()) {
            val song = songs.getOrNull(i)
            setViewVisibility(id, if (song == null) View.INVISIBLE else View.VISIBLE)
            if (song == null) continue
            cover(song)?.let { setImageViewBitmap(id, round(it, 24f)) } ?: setImageViewResource(id, R.drawable.cover_empty)
            setContentDescription(id, "Play ${song.title}")
            setOnClickPendingIntent(id, press(app, "song", song.id))
        }
        setOnClickPendingIntent(R.id.widget, opening(app, null))
    }

    /** For Origin Island, which shows the same covers. Everything given here is done one after the other. */
    fun withCover(song: Song, then: (Bitmap?) -> Unit) = drawing.execute { then(cover(song)) }
    fun inOrder(job: Runnable) = drawing.execute(job)

    private fun cover(song: Song): Bitmap? = pictures[song.id] ?: runCatching {
        val bytes = Downloads.cover(song.id)?.readBytes()
            ?: YouTube.pictures.newCall(Request.Builder().url(artUrl(song.art, 226) ?: uploadPicture(song.id, "hqdefault")).build()).execute().use { if (it.isSuccessful) it.body!!.bytes() else return null }
        val all = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val side = minOf(all.width, all.height)
        Bitmap.createScaledBitmap(Bitmap.createBitmap(all, (all.width - side) / 2, (all.height - side) / 2, side, side), 240, 240, true)
    }.getOrNull()?.also { pictures[song.id] = it }

    private fun round(from: Bitmap, radius: Float): Bitmap = Bitmap.createBitmap(from.width, from.height, Bitmap.Config.ARGB_8888).also {
        Canvas(it).drawRoundRect(0f, 0f, from.width.toFloat(), from.height.toFloat(), radius, radius, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(from, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) })
    }
}

abstract class DrawnWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = Widgets.draw(context)
}
class PlayerWidget : DrawnWidget()
class MoodWidget : DrawnWidget()
class PicksWidget : DrawnWidget()
class WeekWidget : DrawnWidget()

/** A button on a widget. It works while the app is closed too. */
class WidgetPress : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val waiting = goAsync()
        val future = MediaController.Builder(app, SessionToken(app, ComponentName(app, PlaybackService::class.java))).buildAsync()
        future.addListener({
            runCatching {
                val player = future.get()
                when (intent.action) {
                    "play" -> if (player.isPlaying) player.pause() else { player.prepare(); player.play() }
                    "next" -> { player.seekToNextMediaItem(); player.prepare(); player.play() }
                    "previous" -> { player.seekToPreviousMediaItem(); player.prepare(); player.play() }
                    "song" -> {
                        val id = intent.data?.schemeSpecificPart?.substringAfter('/')
                        (Store.recent + Store.most + Store.liked).firstOrNull { it.id == id }?.let { song -> player.setMediaItem(song.toItem()); player.prepare(); player.play() }
                    }
                }
            }.onFailure { android.util.Log.w("MusicPlayer", "Widget button failed", it) }
            // The connection stays a moment, so the player can start before it is let go.
            android.os.Handler(app.mainLooper).postDelayed({ MediaController.releaseFuture(future); waiting.finish() }, 4000)
        }, app.mainExecutor)
    }
}

package local.musicplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import androidx.media3.common.Player

/**
 * The playing song in Origin Island, around the camera of vivo and iQOO phones.
 *
 * Their own music player there shows only the apps on a fixed list of vivo's. A Live Update of Android 16 is open to every app,
 * and OriginOS 6 shows it in the island. Other phones need none of this: they show every app's music by themselves.
 */
object OriginIsland {
    private const val NOTICE = 7100
    private const val CHANNEL = "island"
    private val isHere = Build.VERSION.SDK_INT >= 36 && (listOf(Build.MANUFACTURER, Build.BRAND).any { it.equals("vivo", true) || it.equals("iqoo", true) })
    @Volatile private var showing: String? = null // the song in the island

    /** Call on the main thread when the song, or whether it plays, may have changed. */
    fun follow(context: Context, player: Player) {
        if (!isHere) return
        val song = player.currentMediaItem?.toSong()
        // A song that is still loading counts as playing, or the island would close and open between songs.
        val on = player.playWhenReady && (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
        if (song == null || !on) return hide(context)
        val app = context.applicationContext
        val follows = Party.isGuest // the main phone chooses the songs
        showing = song.id
        Widgets.withCover(song) { cover -> if (showing == song.id) runCatching { show(app, song, cover, follows) }.onFailure { android.util.Log.w("MusicPlayer", "Island failed", it) } }
    }

    fun hide(context: Context) {
        if (!isHere || showing == null) return
        showing = null
        val app = context.applicationContext
        // In the same row as showing, so a notice on its way does not come after this.
        Widgets.inOrder { app.getSystemService(NotificationManager::class.java).cancel(NOTICE) }
    }

    @android.annotation.SuppressLint("NewApi") // isHere is false before Android 16
    private fun show(app: Context, song: Song, cover: Bitmap?, follows: Boolean) {
        val notices = app.getSystemService(NotificationManager::class.java)
        if (!notices.canPostPromotedNotifications()) return // without the island it would only be a second notice of the same song
        notices.createNotificationChannel(NotificationChannel(CHANNEL, "Song in Origin Island", NotificationManager.IMPORTANCE_LOW))
        fun button(icon: Int, words: String, action: String) = Notification.Action.Builder(Icon.createWithResource(app, icon), words, Widgets.press(app, action)).build()
        val open = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val notice = Notification.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_logo).setContentTitle(song.title).setContentText(song.channel).setLargeIcon(cover)
            .setShortCriticalText(shortTitle(song.title)).setContentIntent(open).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setCategory(Notification.CATEGORY_TRANSPORT).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setTimeoutAfter((if (song.seconds > 0) song.seconds * 1000 else 3600_000) + 600_000) // goes away by itself if the phone ends the app
            .addExtras(android.os.Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
        if (!follows) notice.addAction(button(R.drawable.ic_prev, "Previous", "previous"))
        notice.addAction(button(R.drawable.ic_pause, "Pause", "play"))
        if (!follows) notice.addAction(button(R.drawable.ic_next, "Next", "next"))
        notices.notify(NOTICE, notice.build())
    }
}

/** The first words of a title that fit beside the camera. */
internal fun shortTitle(title: String, most: Int = 12): String {
    val name = title.substringBefore(" (").substringBefore(" - ").substringBefore(" | ").trim().ifEmpty { title.trim() }
    if (name.length <= most) return name
    val words = name.take(most + 1).substringBeforeLast(' ', "").trimEnd(' ', ',', '-', '&')
    return words.ifEmpty { name.take(most - 1) + "…" }
}

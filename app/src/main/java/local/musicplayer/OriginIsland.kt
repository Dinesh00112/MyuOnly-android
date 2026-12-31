package local.musicplayer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.media3.common.Player

/**
 * The playing song in Origin Island, around the camera of vivo and iQOO phones.
 *
 * Their own music player there shows only the apps on a fixed list of vivo's. So we ask for the same look with a notice of our own:
 * a round cover left of the camera, vivo's moving wave right of it, and a card with buttons when it is opened. The phone writes on
 * the notice whether it took it. If it did not, the song is shown as a Live Update of Android 16, which OriginOS 6 shows for every
 * app, with words in place of the wave. Other phones need none of this: they show every app's music by themselves.
 */
object OriginIsland {
    private const val NOTICE = 7100
    private const val CHANNEL = "island"
    private const val CARD_CHANNEL = "island_card" // vivo takes a card only from an important channel, and a channel cannot be raised later
    private const val CARD = "VIVO_SUPERX_TAG"
    private const val PAUSED_FOR = 5 * 60_000L // how long a paused song stays in the island
    private val isHere = Build.VERSION.SDK_INT >= 36 && (listOf(Build.MANUFACTURER, Build.BRAND).any { it.equals("vivo", true) || it.equals("iqoo", true) })
    @Volatile private var showing: String? = null // the song in the island
    @Volatile private var takesCards: Boolean? = null // null until the phone has answered
    private var turn = false
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** Call on the main thread when the song, or whether it plays, may have changed. */
    fun follow(context: Context, player: Player) {
        if (!isHere) return
        val song = player.currentMediaItem?.toSong()
        // A song that is still loading counts as playing, or the island would close and open between songs.
        val on = player.playWhenReady && (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
        // A paused song keeps its card for a while with a still wave, as in vivo's own player. A Live Update leaves at once.
        val rests = !player.playWhenReady && player.playbackState == Player.STATE_READY && showing != null && takesCards == true
        if (song == null || !on && !rests) return hide(context)
        val app = context.applicationContext
        val follows = Party.isGuest // the main phone chooses the songs
        showing = song.id
        Widgets.withCover(song) { cover -> if (showing == song.id) runCatching { if (takesCards != false) card(app, song, cover, follows, on) else show(app, song, cover, follows) }.onFailure { android.util.Log.w("MusicPlayer", "Island failed", it) } }
    }

    fun hide(context: Context) {
        if (!isHere || showing == null) return
        showing = null
        val app = context.applicationContext
        // In the same row as showing, so a notice on its way does not come after this.
        Widgets.inOrder { app.getSystemService(NotificationManager::class.java).run { cancel(NOTICE); cancel(CARD, NOTICE) } }
    }

    private fun button(app: Context, icon: Int, words: String, action: String) = Notification.Action.Builder(Icon.createWithResource(app, icon), words, Widgets.press(app, action)).build()

    private fun buttons(app: Context, follows: Boolean, playing: Boolean) = listOfNotNull(
        if (follows) null else button(app, R.drawable.ic_prev, "Previous", "previous"),
        if (playing) button(app, R.drawable.ic_pause, "Pause", "play") else button(app, R.drawable.ic_play, "Play", "play"),
        if (follows) null else button(app, R.drawable.ic_next, "Next", "next")
    )

    private fun opening(app: Context) = PendingIntent.getActivity(app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private fun lasts(song: Song) = (if (song.seconds > 0) song.seconds * 1000 else 3600_000) + 600_000 // goes away by itself if the phone ends the app

    /** vivo's own kind of notice. It must not ask to be a Live Update as well, or the phone draws only that. */
    private fun card(app: Context, song: Song, cover: Bitmap?, follows: Boolean, playing: Boolean) {
        val notices = app.getSystemService(NotificationManager::class.java)
        notices.createNotificationChannel(NotificationChannel(CARD_CHANNEL, "Song in Origin Island", NotificationManager.IMPORTANCE_HIGH).apply { setSound(null, null); enableVibration(false); setShowBadge(false) })
        val open = opening(app)
        turn = !turn
        val words = song.channel.ifBlank { "Oryth" } + if (turn) "\u200B" else "" // the island is drawn again only when the words change
        val picture = cover?.let { Icon.createWithBitmap(circle(it)) } ?: Icon.createWithResource(app, R.mipmap.ic_launcher)
        val large = cover?.let { Icon.createWithBitmap(it) } ?: picture
        val extras = islandCard(song.title, words, picture, large, buttons(app, follows, playing), open, playing, waveColours(cover))
        notices.notify(CARD, NOTICE, Notification.Builder(app, CARD_CHANNEL).setSmallIcon(R.drawable.ic_logo).setContentTitle(song.title).setContentText(words).setLargeIcon(large)
            .setContentIntent(open).setOngoing(playing).setOnlyAlertOnce(true).setShowWhen(false).setCategory(Notification.CATEGORY_TRANSPORT).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setTimeoutAfter(if (playing) lasts(song) else PAUSED_FOR).addExtras(extras).build())
        if (takesCards == null) main.postDelayed({ if (takesCards == null && showing == song.id) Widgets.inOrder { learn(app, song, cover, follows) } }, 1000)
    }

    /** Reads the phone's answer on the first card, and shows a Live Update in its place if it was refused. */
    private fun learn(app: Context, song: Song, cover: Bitmap?, follows: Boolean) {
        if (takesCards != null || showing != song.id) return
        val notices = app.getSystemService(NotificationManager::class.java)
        val answer = notices.activeNotifications.firstOrNull { it.tag == CARD }?.notification?.extras?.let { @Suppress("DEPRECATION") it.get("SUPERX_VALUE") }
        android.util.Log.i("MusicPlayer", "Island card: $answer")
        takesCards = answer?.toString() == "true"
        if (takesCards == true) return
        notices.cancel(CARD, NOTICE)
        runCatching { show(app, song, cover, follows) }.onFailure { android.util.Log.w("MusicPlayer", "Island failed", it) }
    }

    @android.annotation.SuppressLint("NewApi") // isHere is false before Android 16
    private fun show(app: Context, song: Song, cover: Bitmap?, follows: Boolean) {
        val notices = app.getSystemService(NotificationManager::class.java)
        if (!notices.canPostPromotedNotifications()) return // without the island it would only be a second notice of the same song
        notices.createNotificationChannel(NotificationChannel(CHANNEL, "Song in Origin Island", NotificationManager.IMPORTANCE_LOW))
        val notice = Notification.Builder(app, CHANNEL).setSmallIcon(cover?.let { Icon.createWithBitmap(circle(it)) } ?: Icon.createWithResource(app, R.drawable.ic_logo)).setContentTitle(song.title).setContentText(song.channel).setLargeIcon(cover)
            .setShortCriticalText(shortTitle(song.title)).setContentIntent(opening(app)).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setCategory(Notification.CATEGORY_TRANSPORT).setVisibility(Notification.VISIBILITY_PUBLIC)
            .setTimeoutAfter(lasts(song))
            .addExtras(android.os.Bundle().apply { putBoolean("android.requestPromotedOngoing", true) })
        buttons(app, follows, playing = true).forEach { notice.addAction(it) }
        notices.notify(NOTICE, notice.build())
    }
}

/** What vivo's phones read from a notice to draw the island and the card that opens from it. */
private fun islandCard(title: String, words: String, round: Icon, large: Icon, buttons: List<Notification.Action>, open: PendingIntent, playing: Boolean, colours: List<String>) = Bundle().apply {
    val card = "notification.superx"
    val island = "island.superx"
    putInt("$card.operation", 0) // show or change
    putInt("$card.template", 8) // a cover, two lines and up to three buttons
    putString("$card.scene", "TIMER") // vivo has no name for music here. This one was seen to be open to every app
    putBoolean("$card.showNotify", false) // the song notification is already in the panel
    putBoolean("$card.sound", false)
    putBoolean("$card.dismissWhenKill", true)
    putBoolean("$card.disableInvertColor", true)
    putInt("$card.displays", 256) // the island only, so the panel keeps one player
    putParcelable("$card.clickResp", open)
    putBundle("$card.baseInfos", Bundle().apply {
        putParcelable("$card.baseInfos.icon", large)
        putCharSequence("$card.baseInfos.title", title)
        putCharSequence("$card.baseInfos.content", words)
        putInt("$card.baseInfos.subInfo", 0)
    })
    putBundle("$card.infos", Bundle().apply {
        putInt("$card.infos.btnType", 1)
        putStringArrayList("$card.infos.btnTextList", ArrayList(buttons.map { it.title.toString() }))
        putParcelableArrayList("$card.infos.btnIconList", ArrayList(buttons.map { it.getIcon() }))
        putIntegerArrayList("$card.infos.btnTextColorList", ArrayList(buttons.map { Color.WHITE }))
        putIntegerArrayList("$card.infos.btnColorList", ArrayList(buttons.map { 0xFF262626.toInt() }))
        putParcelableArrayList("$card.infos.btnClickRespList", ArrayList(buttons.map { it.actionIntent }))
    })
    putBundle("$card.shortInfos", Bundle().apply {
        putParcelable("$card.shortInfos.image", large)
        putString("$card.shortInfos.coreInfoShort", title)
        putString("$card.shortInfos.describeShort", words)
    })
    putBundle("$card.island", Bundle().apply {
        putInt("$island.leftTemplate", 1) // a picture
        putBundle("$island.leftInfo", Bundle().apply { putParcelable("$island.leftInfo.icon", round); putString("$island.leftInfo.content", "") })
        putInt("$island.rightTemplate", 1) // the wave, which the phone draws and moves
        putBundle("$island.rightInfo", Bundle().apply {
            putStringArrayList("$island.rightInfo.waveColor", ArrayList(colours))
            putInt("$island.rightInfo.waveState", if (playing) 1 else 2)
        })
        putBoolean("$island.forceShow", true)
        putBoolean("$island.showBarWhenCard", false)
        putInt("$island.islandClick", 0) // a touch opens the card
        putParcelable("$island.clickResp", open)
    })
    putBundle("$card.capsule", Bundle().apply {
        putInt("$card.capsule.state", 1)
        putParcelable("$card.capsule.icon", round)
        putString("$card.capsule.content", shortTitle(title))
    })
}

private fun circle(from: Bitmap): Bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888).also {
    val small = Bitmap.createScaledBitmap(from, 96, 96, true)
    Canvas(it).drawCircle(48f, 48f, 48f, Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(small, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) })
}

/** Two colours of the cover for the wave. */
private fun waveColours(cover: Bitmap?): List<String> {
    val four = Bitmap.createScaledBitmap(cover ?: return listOf("#FFFFFF"), 2, 2, true)
    return listOf(four.getPixel(0, 0), four.getPixel(1, 1)).map { seen ->
        val hsv = FloatArray(3).also { Color.colorToHSV(seen, it) }
        waveColour(hsv[0], hsv[1], hsv[2])
    }.map { (h, s, v) -> "#%06X".format(Color.HSVToColor(floatArrayOf(h, s, v)) and 0xFFFFFF) }
}

/** The same colour, light enough to be seen on the black island. A grey stays grey. */
internal fun waveColour(hue: Float, strength: Float, light: Float) = Triple(hue, if (strength < 0.12f) strength else strength.coerceIn(0.45f, 0.8f), light.coerceAtLeast(0.85f))

/** The first words of a title that fit beside the camera. */
internal fun shortTitle(title: String, most: Int = 12): String {
    val name = title.substringBefore(" (").substringBefore(" - ").substringBefore(" | ").trim().ifEmpty { title.trim() }
    if (name.length <= most) return name
    val words = name.take(most + 1).substringBeforeLast(' ', "").trimEnd(' ', ',', '-', '&')
    return words.ifEmpty { name.take(most - 1) + "…" }
}

package local.musicplayer

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.CommandButton
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaNotification
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList

/**
 * The usual song notification, but it stays while a song plays. The library makes one that can be swiped away at any time.
 * If a phone lets it be swiped all the same, it comes back. A paused or stopped song can be swiped away as before.
 */
@UnstableApi
class SongNotice(private val service: PlaybackService) : MediaNotification.Provider {
    private val usual = DefaultMediaNotificationProvider.Builder(service).build()
    private val back = PendingIntent.getService(service, 0, Intent(service, PlaybackService::class.java).setAction(BACK), PendingIntent.FLAG_IMMUTABLE)

    override fun createNotification(session: MediaSession, buttons: ImmutableList<CommandButton>, actions: MediaNotification.ActionFactory, changed: MediaNotification.Provider.Callback): MediaNotification =
        stay(session, usual.createNotification(session, buttons, actions) { changed.onNotificationChanged(stay(session, it)) }) // comes again when the cover has loaded

    private fun stay(session: MediaSession, made: MediaNotification) = made.also {
        val player = session.player
        if (!player.playWhenReady || player.playbackState == Player.STATE_IDLE || player.playbackState == Player.STATE_ENDED) return@also
        it.notification.flags = it.notification.flags or Notification.FLAG_ONGOING_EVENT
        it.notification.deleteIntent = back
    }

    override fun handleCustomCommand(session: MediaSession, action: String, extras: Bundle) = usual.handleCustomCommand(session, action, extras)
    override fun getNotificationChannelInfo() = usual.notificationChannelInfo

    companion object { const val BACK = "local.musicplayer.NOTICE_BACK" }
}

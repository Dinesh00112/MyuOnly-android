package local.musicplayer

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.json.JSONObject

fun Song.toItem(): MediaItem = MediaItem.Builder().setMediaId(id).setUri("yt://v/$id").setMediaMetadata(
    MediaMetadata.Builder().setTitle(title).setArtist(channel).setDurationMs(seconds * 1000)
        .setArtworkUri(Downloads.cover(id)?.let(Uri::fromFile) ?: Uri.parse(artUrl(art, 544) ?: uploadPicture(id, "mqdefault")))
        .setExtras(android.os.Bundle().apply { putString("art", art); putBoolean("queued", queued) }).build()
).build()

fun MediaItem.toSong() = mediaMetadata.run {
    Song(mediaId, title.toString(), artist?.toString().orEmpty(), (durationMs ?: 0) / 1000, extras?.getString("art").orEmpty(), extras?.getBoolean("queued") == true)
}

/** The picture of an ordinary upload, which has no album cover. It is shown cropped to a square. */
fun uploadPicture(id: String, kind: String) = "https://i.ytimg.com/vi/$id/$kind.jpg"

/** The same cover at another size: its address ends in the size, such as =w120-h120-l90-rj. */
fun artUrl(art: String, size: Int) = art.ifEmpty { null }?.replace(ART_SIZE, "=w$size-h$size")
private val ART_SIZE = Regex("=w\\d+-h\\d+")

fun Song.toJson(): JSONObject = JSONObject().put("id", id).put("title", title).put("channel", channel).put("seconds", seconds).put("art", art).apply { if (queued) put("queued", true) }

/** Holds the player and playlist, so music continues with the screen off or the app in the background. */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var session: MediaSession
    private lateinit var party: PartySync
    private val prefs by lazy { getSharedPreferences("playlist", MODE_PRIVATE) }

    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(SongNotice(this))
        // 2.0 had a second notice of the song for vivo's Origin Island. It is gone, and so are its settings in the phone.
        getSystemService(android.app.NotificationManager::class.java).run { deleteNotificationChannel("island"); deleteNotificationChannel("island_card") }
        val retries = object : DefaultLoadErrorHandlingPolicy(6) {
            override fun getRetryDelayMsFor(info: LoadErrorHandlingPolicy.LoadErrorInfo) =
                if (info.exception.isUnavailable() || info.exception.isOnlyWhole()) C.TIME_UNSET else super.getRetryDelayMsFor(info)
        }
        // The beat is taken from the sound itself, so the app needs no microphone permission.
        val sound = object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildAudioSink(context: android.content.Context, floats: Boolean, params: Boolean) =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context).build().let(::BeatSink)
            override fun buildAudioRenderers(context: android.content.Context, extensions: Int, codecs: androidx.media3.exoplayer.mediacodec.MediaCodecSelector, fallback: Boolean,
                sink: androidx.media3.exoplayer.audio.AudioSink, handler: android.os.Handler, listener: androidx.media3.exoplayer.audio.AudioRendererEventListener, out: ArrayList<androidx.media3.exoplayer.Renderer>) {
                out += object : androidx.media3.exoplayer.audio.MediaCodecAudioRenderer(context, codecAdapterFactory, codecs, fallback, handler, listener, sink) {
                    // Between rare wake-ups the player's idea of where the song is goes wrong by up to 0.2 seconds. That saves the battery and matters to nobody but the phones of a party.
                    override fun getDurationToProgressUs(position: Long, now: Long, listening: Boolean): Long =
                        if (Party.isOn) 10_000 else super.getDurationToProgressUs(position, now, listening)
                }
            }
        }
        val player = ExoPlayer.Builder(this, sound)
            .setMediaSourceFactory(SongSource.Factory(DataSource.Factory { YouTubeDataSource() }, retries))
            .setTrackSelector(androidx.media3.exoplayer.trackselection.DefaultTrackSelector(this, QuickStart()))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .experimentalSetDynamicSchedulingEnabled(true) // wakes the phone only when there is sound to prepare
            .build()
        player.addAnalyticsListener(object : androidx.media3.exoplayer.analytics.AnalyticsListener {
            override fun onAudioInputFormatChanged(time: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, format: androidx.media3.common.Format, reuse: androidx.media3.exoplayer.DecoderReuseEvaluation?) {
                Quality.now = (format.bitrate / 1000).coerceAtLeast(0)
                android.util.Log.i("MusicPlayer", "Quality: ${Quality.now} at ${player.currentPosition / 1000} s")
            }
        })
        Quality.changed = {
            // Loads the rest of this song again in the new quality, from where it is.
            if (player.playbackState != Player.STATE_IDLE && player.playbackState != Player.STATE_ENDED && player.currentMediaItem?.let { Downloads.file(it.mediaId) } == null) { player.stop(); player.prepare() }
        }
        restore(player)
        player.repeatMode = prefs.getInt("repeat", Player.REPEAT_MODE_OFF)
        SleepTimer.changed = { followTimer(player) }
        player.addListener(object : Player.Listener {
            override fun onTimelineChanged(timeline: Timeline, reason: Int) {
                if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) save(player)
            }
            override fun onMediaItemTransition(item: MediaItem?, reason: Int) {
                save(player)
                follow(item?.toSong(), player.isPlaying, again = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
                Widgets.show(this@PlaybackService, item?.toSong(), player.playWhenReady)
                keepGoing(player)
                if (Party.isGuest) return
                // Songs already heard are kept for the previous button only, so not many are needed.
                screen.post { if (player.currentMediaItemIndex > 30 && player.repeatMode != Player.REPEAT_MODE_ALL) player.removeMediaItems(0, player.currentMediaItemIndex - 30) }
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state != Player.STATE_ENDED) return
                if (SleepTimer.atSongEnd) { rest(player); SleepTimer.off() } else keepGoing(player)
            }
            override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) { if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) SleepTimer.off() }
            override fun onRepeatModeChanged(mode: Int) {
                if (Party.isGuest) return
                prefs.edit().putInt("repeat", mode).apply()
                if (mode == Player.REPEAT_MODE_ALL) forgetOlder(player) else keepGoing(player)
            }
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                follow(player.currentMediaItem?.toSong(), isPlaying)
                Widgets.show(this@PlaybackService, player.currentMediaItem?.toSong(), isPlaying)
                if (isPlaying) {
                    failed = 0
                    if (SleepTimer.end > 0) { if (SleepTimer.left == 0L && !fading) SleepTimer.off() else followTimer(player) } // the phone may have slept while paused
                    keepGoing(player)
                }
            }
            override fun onPlayerError(error: PlaybackException) {
                if (error.isOnlyWhole()) return player.prepare()
                if (Party.isGuest) return // the main phone chooses the next song
                if (error.isUnavailable() && player.hasNextMediaItem() && failed++ < minOf(player.mediaItemCount, 5)) { // a repeated list must not go round forever
                    player.seekToNextMediaItem()
                    player.prepare()
                }
            }
        })
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        // In a party that someone else leads, this phone can only stop and rejoin the music.
        val remote = object : androidx.media3.common.ForwardingPlayer(player) {
            override fun play() = if (Party.isGuest) party.hold(false) else super.play()
            override fun pause() = if (Party.isGuest) party.hold(true) else super.pause()
            override fun setPlayWhenReady(on: Boolean) = if (Party.isGuest) party.hold(!on) else super.setPlayWhenReady(on)
            // Some phones ask the music to stop when its notice is swiped. A playing song goes on; pause comes first.
            override fun stop() { if (!playWhenReady) super.stop() }
        }
        session = MediaSession.Builder(this, remote).setSessionActivity(open).setCallback(object : MediaSession.Callback {
            // Items arrive from the screen without their address, so it is put back here.
            override fun onAddMediaItems(session: MediaSession, controller: MediaSession.ControllerInfo, items: List<MediaItem>): ListenableFuture<List<MediaItem>> =
                Futures.immediateFuture(items.map { it.toSong().toItem() })
            override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
                val usual = super.onConnect(session, controller)
                return if (!Party.isGuest) usual else MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(usual.availableSessionCommands).setAvailablePlayerCommands(FOLLOWING).build()
            }
        }).build()
        fun allow(commands: Player.Commands) { for (one in session.connectedControllers) session.setAvailableCommands(one, MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS, commands) }
        party = PartySync(player, joined = { waiting.clear(); allow(FOLLOWING) }, left = {
            // The person's own list comes back, as it was before the party.
            player.stop()
            if (!restore(player)) player.clearMediaItems()
            player.repeatMode = prefs.getInt("repeat", Player.REPEAT_MODE_OFF)
            followTimer(player)
            allow(MediaSession.ConnectionResult.DEFAULT_PLAYER_COMMANDS)
        })
    }

    private fun rest(player: Player) { if (Party.isGuest) party.hold(true) else player.pause() }

    private var failed = 0 // songs in a row that could not be played

    /** Only the list the person started is repeated, not what was played before it. */
    private fun forgetOlder(player: Player) {
        val first = prefs.getString("list start", null) ?: return
        val at = (player.currentMediaItemIndex downTo 0).firstOrNull { it < player.mediaItemCount && player.getMediaItemAt(it).mediaId == first } ?: return
        if (at > 0) player.removeMediaItems(0, at)
    }

    // The sleep timer

    private var fading = false
    private var fade = Runnable {}

    private fun followTimer(player: ExoPlayer) {
        screen.removeCallbacks(fade)
        if (fading) { fading = false; player.volume = 1f }
        player.pauseAtEndOfMediaItems = SleepTimer.atSongEnd
        if (SleepTimer.end == 0L) return
        fade = Runnable {
            if (!player.isPlaying) return@Runnable if (fading) { fading = false; player.volume = 1f; SleepTimer.off() } else if (SleepTimer.left == 0L) SleepTimer.off() else Unit
            if (SleepTimer.left > 0) return@Runnable Unit.also { screen.postDelayed(fade, SleepTimer.left) }
            fading = true
            player.volume = (player.volume - 0.05f).coerceAtLeast(0f)
            if (player.volume > 0) screen.postDelayed(fade, 250) // about five seconds of fading
            else { rest(player); SleepTimer.off() }
        }
        screen.postDelayed(fade, SleepTimer.left)
    }

    // Similar songs, when the playlist is about to run out

    private val finder = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val screen = android.os.Handler(android.os.Looper.getMainLooper())
    private val waiting = ArrayDeque<Song>() // found, but not in the playlist yet
    private val suggested = HashSet<String>()
    private var finding = false
    private val names by lazy { Names(this) }

    private fun keepGoing(player: Player) {
        val song = player.currentMediaItem?.toSong() ?: return
        if (Party.isGuest || finding || !player.playWhenReady || player.repeatMode != Player.REPEAT_MODE_OFF || player.mediaItemCount - player.currentMediaItemIndex > 2 || !prefs.getBoolean("similar", true)) return
        // A song the person picked starts a new direction.
        if (song.id !in suggested) waiting.clear()
        if (waiting.isNotEmpty()) return addSimilar(player)
        finding = true
        finder.execute {
            val found = runCatching { YouTube.similar(song.id) }.onFailure { android.util.Log.w("MusicPlayer", "No similar songs", it) }.getOrDefault(emptyList())
                .let { names.sameLanguage(it, song) }.also { Links.put(song.id, it) }.ifEmpty { Links[song.id].orEmpty() } // the remembered ones, while YouTube limits searches
            screen.post {
                finding = false
                Store.moodOf(song.id)?.let { mood -> for (one in found) Store.moods.putIfAbsent(one.id, mood) }
                waiting.addAll(Recommend.next(found, Listening.now(Taste.now()))) // close to YouTube's order: ranking by taste alone brought in favourite singers of other languages
                suggested += song.id
                if (!Party.isGuest && found.isNotEmpty() && player.currentMediaItem?.mediaId == song.id) addSimilar(player)
            }
        }
    }

    private fun addSimilar(player: Player) {
        val songs = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).toSong() } + Store.recent
        val ids = songs.map { it.id }.toMutableSet()
        val titles = songs.map { Films.withoutNotes(it.title) }.toMutableSet()
        val next = mutableListOf<Song>()
        while (next.size < 5 && waiting.isNotEmpty()) waiting.removeFirst().let { if (ids.add(it.id) && titles.add(Films.withoutNotes(it.title))) next += it }
        if (next.isEmpty()) return
        suggested += next.map { it.id }
        val ended = player.playbackState == Player.STATE_ENDED
        player.addMediaItems(next.map { it.toItem() })
        if (ended) { player.seekToNextMediaItem(); player.prepare() }
    }

    private var saved: List<Song>? = null // the list as it was last written

    private fun save(player: Player) {
        if (Party.isGuest) return // this phone's own list waits for the end of the party
        val songs = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).toSong() }
        if (songs != saved) { saved = songs; Lists.put("songs", songs) }
        if (prefs.getInt("current", -1) != player.currentMediaItemIndex) prefs.edit().putInt("current", player.currentMediaItemIndex).apply()
    }

    // What was heard. A song counts as played after half a minute, or half of a short song.

    private var following: Song? = null
    private var listened = 0L
    private var since = 0L // when the current stretch of listening began, or 0 while paused
    private var counted = false
    private var started = 0L // when this listen began, by the clock
    private val count = Runnable { following?.let { counted = true; Store.count(it, skipped = false); note(it); Widgets.draw(this) } }

    /** Writes the time listened so far in the diary. */
    private fun note(song: Song) {
        val now = android.os.SystemClock.elapsedRealtime()
        Store.listened(song, started, ((listened + if (since > 0) now - since else 0) / 1000).toInt(), Beat.feel())
    }

    private fun follow(song: Song?, playing: Boolean, again: Boolean = false) {
        val now = android.os.SystemClock.elapsedRealtime()
        screen.removeCallbacks(count)
        if (since > 0) listened += now - since
        since = 0
        following?.let { if (counted) note(it) }
        if (again || song?.id != following?.id) {
            started = System.currentTimeMillis()
            Beat.newSong()
            following?.let { if (!counted && listened in 1000..20_000 && song != null) Store.count(it, skipped = true) }
            following = song
            listened = 0
            counted = false
            if (song != null && playing) Store.played(song)
        } else if (playing && song != null && Store.recent.firstOrNull()?.id != song.id) Store.played(song)
        since = if (playing) now else 0
        val enough = if (song == null) 0 else minOf(30_000L, song.seconds * 500)
        if (playing && !counted && song != null) screen.postDelayed(count, (enough - listened).coerceAtLeast(0))
    }

    /** The list is read before the player changes, as every change of the player is saved. */
    private fun restore(player: Player): Boolean {
        val items = Lists.songs("songs").map { it.toItem() }
        if (items.isNotEmpty()) player.setMediaItems(items, prefs.getInt("current", 0).coerceIn(items.indices), 0)
        return items.isNotEmpty()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo) = session

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == SongNotice.BACK) triggerNotificationUpdate()
        return super.onStartCommand(intent, flags, startId)
    }

    /** Swiping the app away from the recent apps stops the music. */
    override fun onTaskRemoved(rootIntent: Intent?) = pauseAllPlayersAndStopSelf()

    override fun onDestroy() {
        party.close()
        SleepTimer.changed = null
        Quality.changed = null
        SleepTimer.off()
        finder.shutdownNow()
        screen.removeCallbacksAndMessages(null)
        Widgets.show(this, session.player.currentMediaItem?.toSong(), false)
        session.player.release()
        session.release()
        Lists.settle()
        super.onDestroy()
    }
}

/** What a guest of a party can do: everything but change the songs or the place in them. */
private val FOLLOWING = Player.Commands.Builder().addAllCommands().removeAll(
    Player.COMMAND_SEEK_TO_DEFAULT_POSITION, Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM, Player.COMMAND_SEEK_TO_PREVIOUS,
    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM, Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_MEDIA_ITEM, Player.COMMAND_SEEK_BACK, Player.COMMAND_SEEK_FORWARD,
    Player.COMMAND_SET_SPEED_AND_PITCH, Player.COMMAND_SET_SHUFFLE_MODE, Player.COMMAND_SET_REPEAT_MODE, Player.COMMAND_SET_MEDIA_ITEM, Player.COMMAND_CHANGE_MEDIA_ITEMS, Player.COMMAND_STOP
).build()

private fun Throwable.isOnlyWhole() = generateSequence(this) { it.cause }.any { it is OnlyWhole }
private fun Throwable.isUnavailable() = generateSequence(this) { it.cause }.any { it is SongUnavailable }

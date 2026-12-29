package local.musicplayer

import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.sign

/**
 * Keeps the player of a guest at the same place in the same song as the main phone's.
 *
 * The main phone says at what time of its clock the song was where. A guest knows that clock, so it can tell where the song is now.
 * When it is far off, it goes to a place a little ahead, waits there and starts at the right moment. When it is a little off, it plays slightly faster or slower for a while.
 */
@OptIn(UnstableApi::class)
class PartySync(private val player: ExoPlayer, private val joined: () -> Unit, private val left: () -> Unit) {
    private enum class Phase { STOPPED, AIMING, STARTING, PLAYING }

    private val screen = Handler(Looper.getMainLooper())
    private var following = false

    init {
        Party.roleChanged = ::follow
        Party.heard = ::hear
        player.addListener(object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (Party.isHost && events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) tell()
            }
            override fun onPlayWhenReadyChanged(on: Boolean, reason: Int) {
                // Another app, unplugged headphones or the sleep timer stopped the music here.
                if (following && !on && reason != Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) hold(true)
            }
        })
        follow()
    }

    fun close() {
        Party.roleChanged = null
        Party.heard = null
        screen.removeCallbacksAndMessages(null)
        Party.end()
    }

    private fun follow() {
        screen.removeCallbacks(beat)
        if (Party.isHost) { quietSince = Party.myNow; beat.run() }
        if (Party.isGuest && !following) {
            following = true
            held = false
            list = emptyList()
            places.clear()
            phase = Phase.STOPPED
            player.pause()
            player.pauseAtEndOfMediaItems = false
            joined()
        } else if (!Party.isGuest && following) {
            following = false
            screen.removeCallbacks(step)
            screen.removeCallbacks(start)
            screen.removeCallbacks(normal)
            player.pause()
            player.playbackParameters = PlaybackParameters.DEFAULT
            left()
        }
        if (following) { screen.removeCallbacks(step); step.run() }
    }

    // The main phone

    private var quietSince = 0.0
    private val beat: Runnable = object : Runnable {
        override fun run() {
            if (!Party.isHost) return
            tell()
            note()
            for (i in 0..19) screen.postDelayed({ val (a, b) = Ear.heard(); val now = Party.myNow; android.util.Log.d("MyuEar", "${(now % 1e6).toInt()} exact ${a?.let { now - it }?.toInt()} simple ${b?.let { now - it }?.toInt()} player ${(now - player.currentPosition).toInt()}") }, i * 100L)
            if (player.playWhenReady && player.playbackState == Player.STATE_READY) quietSince = Party.myNow
            // Android stops an app that plays nothing for this long, and the party keeps ten phones awake.
            if (Party.myNow - quietSince > 10 * 60_000) return Party.end("The party ended, as nothing played for 10 minutes")
            screen.postDelayed(this, 2000)
        }
    }

    private var told = ""
    private var number = 0
    private fun tell() {
        val songs = JSONArray()
        var at = player.currentMediaItemIndex
        val line = player.currentTimeline
        val mode = if (player.repeatMode == Player.REPEAT_MODE_ALL) Player.REPEAT_MODE_ALL else Player.REPEAT_MODE_OFF
        while (at != C.INDEX_UNSET && at < player.mediaItemCount && songs.length() < AHEAD) {
            songs.put(player.getMediaItemAt(at).toSong().copy(queued = false).toJson())
            at = line.getNextWindowIndex(at, mode, false)
            if (at == player.currentMediaItemIndex) break
        }
        val text = songs.toString()
        if (text != told) { told = text; number++ }
        Party.tell(JSONObject().put("t", "play").put("list", number).put("songs", songs).put("place", player.currentPosition).put("clock", Party.myNow).put("on", player.isPlaying).put("one", player.repeatMode == Player.REPEAT_MODE_ONE))
    }

    // A guest

    /** The person paused the music on this phone only. */
    var held = false
        private set

    private var list = listOf<Song>()
    private var on = false
    private val places = ArrayDeque<Double>() // when the song began by the main phone's clock, as told the last few times
    private var phase = Phase.STOPPED
    private var target = 0.0
    private var ahead = 700.0 // how far ahead to aim, for the phone to be ready in time
    private var startTime = 60.0 // from asking the player to start until there is sound; learned
    private var learning = false
    private var settled = 0.0 // the player's place is not exact right after a change
    private val drifts = ArrayDeque<Double>()
    private var lastAim = 0.0
    private var patience = 3000.0 // grows when aiming again and again does not help
    private var lastPrepare = 0.0

    fun hold(on: Boolean) {
        if (!on && !held) return
        held = on
        if (on) stop() else phase = Phase.STOPPED
        if (!on && following) { screen.removeCallbacks(step); step.run() }
    }

    private fun hear(words: JSONObject) {
        if (!following) return
        val songs = if (!words.has("songs")) list else runCatching { words.getJSONArray("songs").let { all -> (0 until minOf(all.length(), AHEAD)).map { safe(all.getJSONObject(it)) } } }.getOrElse { return }
        val began = words.optDouble("clock") - words.optDouble("place")
        if (began.isNaN()) return
        val nowOn = words.optBoolean("on")
        if (songs.firstOrNull()?.id != list.firstOrNull()?.id || nowOn != on || places.isNotEmpty() && abs(began - middle(places)) > 150) { places.clear(); drifts.clear() }
        places.addLast(began)
        while (places.size > 5) places.removeFirst()
        list = songs
        on = nowOn
        val repeat = if (words.optBoolean("one")) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        if (player.repeatMode != repeat) player.repeatMode = repeat
        arrange()
    }

    /** What the main phone says is not trusted blindly: it chooses songs, not addresses. */
    private fun safe(one: JSONObject): Song {
        val id = one.getString("id")
        require(id.matches(Regex("[\\w-]{11}")))
        val art = one.optString("art")
        val from = android.net.Uri.parse(art)
        val known = from.scheme == "https" && listOf("googleusercontent.com", "ytimg.com", "ggpht.com").any { from.host == it || from.host.orEmpty().endsWith(".$it") }
        return Song(id, one.getString("title").take(300), one.optString("channel").take(300), one.optLong("seconds").coerceIn(0, 86_400), if (known) art else "")
    }

    private fun place(): Double? = if (places.isEmpty()) null else Party.hostNow?.let { it - middle(places) + early }
    private fun middle(all: Collection<Double>) = all.sorted()[all.size / 2]
    private fun remaining() = player.duration.let { if (it == C.TIME_UNSET) Long.MAX_VALUE else it - player.currentPosition }

    /** Makes the player's songs the same as the main phone's, without disturbing the ones already loaded. */
    private fun arrange() {
        val now = list.firstOrNull() ?: return stop().also { if (player.mediaItemCount > 0) player.clearMediaItems() }
        val index = player.currentMediaItemIndex
        val mine = player.currentMediaItem?.mediaId
        val next = if (index + 1 < player.mediaItemCount) player.getMediaItemAt(index + 1).mediaId else null
        if (mine != now.id) {
            // At the end of a song one phone is a moment before the other.
            if (phase == Phase.PLAYING && player.isPlaying) {
                if (mine == list.getOrNull(1)?.id && player.currentPosition < 3000 && (place() ?: 0.0) > now.seconds * 1000 - 5000) return
                if (next == now.id && remaining() < 1500) return
            }
            stop()
            if (next == now.id) player.seekTo(index + 1, 0) else player.setMediaItems(list.map { it.toItem() }, 0, (place() ?: 0.0).toLong().coerceIn(0, now.seconds * 1000))
        }
        if (player.currentMediaItemIndex > 0) player.removeMediaItems(0, player.currentMediaItemIndex)
        var same = 1
        while (same < list.size && same < player.mediaItemCount && player.getMediaItemAt(same).mediaId == list[same].id) same++
        if (same < player.mediaItemCount || same < list.size) player.replaceMediaItems(same, player.mediaItemCount, list.drop(same).map { it.toItem() })
        if (player.playbackState == Player.STATE_IDLE) prepare()
    }

    private fun prepare() {
        if (Party.myNow - lastPrepare < 8000 && player.playerError != null) return
        lastPrepare = Party.myNow
        player.prepare()
    }

    private fun stop() {
        phase = Phase.STOPPED
        screen.removeCallbacks(start)
        screen.removeCallbacks(normal)
        if (player.playWhenReady) player.pause()
        if (player.playbackParameters != PlaybackParameters.DEFAULT) player.playbackParameters = PlaybackParameters.DEFAULT
        drifts.clear()
        change = 0.0
        exact = false
    }

    private val step: Runnable = object : Runnable {
        override fun run() {
            if (!following) return
            work()
            screen.postDelayed(this, if (on && !held) 100 else 500)
        }
    }

    private fun work() {
        if (held) return
        if (!on) return stop()
        if (player.playbackSuppressionReason != Player.PLAYBACK_SUPPRESSION_REASON_NONE) { if (phase == Phase.PLAYING) phase = Phase.STOPPED; return } // a phone call, for example
        if (player.playbackState == Player.STATE_IDLE) { phase = Phase.STOPPED; return prepare() }
        val now = place() ?: return
        if (player.currentMediaItem?.mediaId != list.firstOrNull()?.id) return // between two songs
        when (phase) {
            Phase.STOPPED -> aim(now)
            Phase.AIMING -> if (player.playbackState == Player.STATE_READY) {
                val wait = target - now - startTime
                if (wait < -40) { ahead = (ahead * 1.4).coerceAtMost(4000.0); aim(now) }
                else { phase = Phase.STARTING; screen.postDelayed(start, wait.toLong().coerceAtLeast(0)) }
            } else if (player.playbackState == Player.STATE_ENDED) phase = Phase.STOPPED
            Phase.STARTING -> {}
            Phase.PLAYING -> correct(now)
        }
    }

    private fun aim(now: Double) {
        val length = player.duration.takeIf { it != C.TIME_UNSET } ?: list[0].seconds.times(1000)
        if (now < -5000 || length > 0 && now + ahead > length - 500) return stop() // the next song is about to begin
        stop()
        phase = Phase.AIMING
        lastAim = Party.myNow
        target = (now + ahead).coerceAtLeast(0.0)
        player.seekTo(target.toLong())
        target = target.toLong().toDouble()
    }

    private val start = Runnable {
        if (phase != Phase.STARTING || held || !on) return@Runnable
        phase = Phase.PLAYING
        learning = true
        settled = Party.myNow + 1200
        player.play()
    }

    private var change = 0.0 // of the speed, while making up for a drift

    /** Phones take the new speed up sooner or later, so the place is watched until the drift is gone. What is already prepared, some 0.4 seconds, still follows. */
    private fun finish(drift: Double) {
        drifts.addLast(drift)
        while (drifts.size > 5) drifts.removeFirst()
        if (drifts.size == 5 && middle(drifts) * sign(change) <= abs(change) * 400) { screen.removeCallbacks(normal); normal.run() }
    }

    private val normal = Runnable {
        change = 0.0
        player.playbackParameters = PlaybackParameters.DEFAULT
        settled = Party.myNow + 1500 // sound that is already prepared still has the other speed
        drifts.clear()
    }

    private fun correct(now: Double) {
        if (player.playbackState == Player.STATE_ENDED) { if (now < 5000) phase = Phase.STOPPED; return } // the main phone repeats the song
        if (!player.isPlaying) { settled = Party.myNow + 1000; drifts.clear(); return }
        val drift = now - player.currentPosition
        if (change != 0.0) return finish(drift)
        if (Party.myNow < settled) return
        val length = player.duration
        if (length != C.TIME_UNSET && abs(drift) > length - 5000) return // one phone has begun the song again and the other is about to
        drifts.addLast(drift)
        while (drifts.size > WATCHED) drifts.removeFirst()
        if (drifts.size < WATCHED) return
        val off = middle(drifts)
        if (learning) { learning = false; if (abs(off) < 400) startTime = (startTime + off * 0.6).coerceIn(0.0, 400.0) }
        exact = abs(off) < 40
        if (Party.myNow - lastNote > 2000) { lastNote = Party.myNow; note(); android.util.Log.i("MusicPlayer", "Party: off by ${"%.1f".format(off)} ms") }
        when {
            abs(off) > 250 -> {
                if (Party.myNow - lastAim < patience) return
                patience = if (Party.myNow - lastAim < patience * 2) (patience * 2).coerceAtMost(30_000.0) else 3000.0
                android.util.Log.i("MusicPlayer", "Party: off by ${off.toInt()} ms, starting again")
                aim(now)
            }
            abs(off) > 20 -> { // less cannot be heard
                change = sign(off) * (abs(off) / 3000).coerceIn(0.01, 0.04)
                settled = Double.MAX_VALUE
                player.playbackParameters = PlaybackParameters((1 + change).toFloat())
                drifts.clear()
                screen.postDelayed(normal, (abs(off) * 1.5 / abs(change)).toLong()) // at the latest
            }
        }
    }
    private var lastNote = 0.0

    /** Written in the log for tests/party.py, which compares two phones. */
    private fun note() { if (player.isPlaying) android.util.Log.i("MusicPlayer", "Party: place ${player.currentMediaItem?.mediaId} ${player.currentPosition} ${Party.myNow.toLong()}") }

    companion object {
        private const val AHEAD = 12 // songs a guest knows of
        private const val WATCHED = 25 // how many times the place is looked at, ten times a second, before it is corrected
        /** Whether this phone is in time with the main one. The screen shows it. */
        var exact = false
            private set
        /** For people whose speaker or headphones are late: how much earlier this phone plays, in milliseconds. */
        var early = 0
            set(value) { field = value.coerceIn(-500, 500) }
    }
}

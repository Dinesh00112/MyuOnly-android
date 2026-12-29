package local.musicplayer

import android.content.Context
import android.media.AudioTimestamp
import android.media.AudioTrack
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.DefaultAudioTrackProvider

/** Knows the phone's sound output, and how much of it was heard and when. */
@OptIn(UnstableApi::class)
@Suppress("DEPRECATION")
object Ear : DefaultAudioSink.AudioTrackProvider {
    @Volatile private var track: AudioTrack? = null
    private val usual = DefaultAudioTrackProvider()
    override fun getAudioTrack(config: AudioSink.AudioTrackConfig, attributes: AudioAttributes, session: Int, context: Context?): AudioTrack =
        usual.getAudioTrack(config, attributes, session, context).also { track = it }

    /** Milliseconds of sound heard since the output was opened, as of now, by the exact way and by the simple way. */
    fun heard(): Pair<Double?, Double?> = runCatching {
        val out = track ?: return null to null
        val stamp = AudioTimestamp()
        val rate = out.sampleRate / 1000.0
        val exact = if (out.getTimestamp(stamp) && stamp.framePosition > 0) stamp.framePosition / rate + (System.nanoTime() - stamp.nanoTime) / 1e6 else null
        exact to (out.playbackHeadPosition.toLong() and 0xFFFFFFFFL) / rate
    }.getOrDefault(null to null)
}

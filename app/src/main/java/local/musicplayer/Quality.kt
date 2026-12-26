package local.musicplayer

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.util.Clock
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.CompositeMediaSource
import androidx.media3.exoplayer.source.MediaPeriod
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.chunk.MediaChunk
import androidx.media3.exoplayer.source.chunk.MediaChunkIterator
import androidx.media3.exoplayer.trackselection.AdaptiveTrackSelection
import androidx.media3.exoplayer.upstream.Allocator
import androidx.media3.exoplayer.upstream.BandwidthMeter
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.google.common.collect.ImmutableList

/** How good the sound of streamed songs is. Downloads are always the best there is. */
object Quality {
    val NAMES = listOf("Automatic", "Low, uses the least data", "Medium", "High")
    private lateinit var prefs: SharedPreferences
    fun open(context: Context) { prefs = context.getSharedPreferences("playlist", Context.MODE_PRIVATE) }

    var changed: (() -> Unit)? = null
    /** 0 is automatic. */
    var chosen: Int
        get() = prefs.getInt("quality", 0).coerceIn(NAMES.indices)
        set(value) { if (value != chosen) { prefs.edit().putInt("quality", value).apply(); changed?.invoke() } }
    @Volatile var now = 0 // thousand bits a second of what plays, or 0 when not known
}

/**
 * Follows the speed of the internet. With nothing loaded yet, such as after skipping, a song starts with the smallest piece,
 * so that it is heard sooner. The next piece, some 10 seconds on, is already as good as the speed allows.
 */
@OptIn(UnstableApi::class)
class QuickStart : AdaptiveTrackSelection.Factory() {
    override fun createAdaptiveTrackSelection(
        group: TrackGroup, tracks: IntArray, type: Int, meter: BandwidthMeter, checkpoints: ImmutableList<AdaptiveTrackSelection.AdaptationCheckpoint>
    ): AdaptiveTrackSelection = object : AdaptiveTrackSelection(
        group, tracks, type, meter, 5_000L, DEFAULT_MAX_DURATION_FOR_QUALITY_DECREASE_MS.toLong(), DEFAULT_MIN_DURATION_TO_RETAIN_AFTER_DISCARD_MS.toLong(),
        DEFAULT_MAX_WIDTH_TO_DISCARD, DEFAULT_MAX_HEIGHT_TO_DISCARD, DEFAULT_BANDWIDTH_FRACTION, DEFAULT_BUFFERED_FRACTION_TO_LIVE_EDGE_FOR_QUALITY_INCREASE, checkpoints, Clock.DEFAULT
    ) {
        private var hurry = false
        override fun updateSelectedTrack(position: Long, loaded: Long, available: Long, queue: List<MediaChunk>, next: Array<out MediaChunkIterator>) {
            hurry = queue.isEmpty() && loaded < 1_000_000
            super.updateSelectedTrack(position, loaded, available, queue, next)
        }
        // When none may be chosen, the smallest is.
        override fun canSelectFormat(format: Format, bitrate: Int, speed: Long) = !hurry && super.canSelectFormat(format, bitrate, speed)
    }
}

/** Decides only when a song is about to be loaded where it comes from: its download, or YouTube in several qualities. */
@OptIn(UnstableApi::class)
class SongSource(private val item: MediaItem, private val whole: MediaSource.Factory, private val pieces: MediaSource.Factory) : CompositeMediaSource<Int>() {
    private lateinit var source: MediaSource

    override fun getMediaItem() = item
    override fun prepareSourceInternal(listener: TransferListener?) {
        super.prepareSourceInternal(listener)
        val id = item.mediaId
        source = if (Downloads.file(id) != null || id in YouTube.onlyWhole) whole.createMediaSource(item)
            else pieces.createMediaSource(item.buildUpon().setUri("yt://list/$id").build())
        prepareChildSource(0, source)
    }
    override fun onChildSourceInfoRefreshed(id: Int, child: MediaSource, timeline: Timeline) = refreshSourceInfo(timeline)
    override fun createPeriod(id: MediaSource.MediaPeriodId, allocator: Allocator, start: Long): MediaPeriod = source.createPeriod(id, allocator, start)
    override fun releasePeriod(period: MediaPeriod) = source.releasePeriod(period)

    class Factory(data: DataSource.Factory, retries: LoadErrorHandlingPolicy) : MediaSource.Factory {
        private val whole = ProgressiveMediaSource.Factory(data).setLoadErrorHandlingPolicy(retries)
        private val pieces = DashMediaSource.Factory(data).setLoadErrorHandlingPolicy(retries)
        override fun createMediaSource(item: MediaItem): MediaSource = SongSource(item, whole, pieces)
        override fun getSupportedTypes() = intArrayOf(C.CONTENT_TYPE_OTHER)
        override fun setDrmSessionManagerProvider(provider: DrmSessionManagerProvider) = this
        override fun setLoadErrorHandlingPolicy(policy: LoadErrorHandlingPolicy) = this
    }
}

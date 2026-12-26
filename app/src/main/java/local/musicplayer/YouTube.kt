package local.musicplayer

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSourceException
import androidx.media3.datasource.DataSpec
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import org.schabi.newpipe.extractor.exceptions.ExtractionException
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import org.schabi.newpipe.extractor.search.SearchInfo
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.min

data class Song(val id: String, val title: String, val channel: String, val seconds: Long, val art: String = "", val queued: Boolean = false) // queued: the person put it in the queue

/** A film's songs together. [about] tells films with the same name apart. [songs] is empty until the album is picked. */
data class Album(val name: String, val art: String, val songs: List<Song>, val id: String = "", val about: String = "")

/** Where the next results are: a [token] for songs, or a [page] for ordinary uploads. */
class More(val token: String? = null, val text: String = "", val page: Page? = null)

class Results(val albums: List<Album>, val songs: List<Song>, val more: More?)

/** The video cannot be played at all, so trying again is pointless. */
class SongUnavailable(message: String?, cause: Throwable) : IOException(message, cause)

/** The song can only be played as one file. */
class OnlyWhole : IOException("This song has no list of qualities")

object YouTube {
    private const val AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
    private const val REUSE_MS = 3 * 3600 * 1000L // audio links stay valid for about 6 hours

    val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
    /** Keeps covers on the phone, so each is downloaded once. A cover never changes at its address. */
    lateinit var pictures: OkHttpClient
        private set
    fun keepPictures(folder: java.io.File) {
        pictures = http.newBuilder().cache(okhttp3.Cache(folder, 60L * 1024 * 1024))
            .addNetworkInterceptor { chain ->
                val reply = chain.proceed(chain.request())
                if (reply.isSuccessful) reply.newBuilder().removeHeader("Pragma").header("Cache-Control", "public, max-age=2592000").build() else reply
            }.build()
    }
    private val links = ConcurrentHashMap<String, Pair<List<AudioStream>, Long>>()

    init {
        NewPipe.init(object : Downloader() {
            override fun execute(request: org.schabi.newpipe.extractor.downloader.Request): org.schabi.newpipe.extractor.downloader.Response {
                val builder = Request.Builder().url(request.url())
                    .method(request.httpMethod(), request.dataToSend()?.toRequestBody())
                    .header("User-Agent", AGENT)
                request.headers().forEach { (name, values) ->
                    builder.removeHeader(name)
                    values.forEach { builder.addHeader(name, it) }
                }
                http.newCall(builder.build()).execute().use {
                    if (it.code == 403 || it.code == 429) throw ReCaptchaException("YouTube refused the request (${it.code})", request.url())
                    return org.schabi.newpipe.extractor.downloader.Response(
                        it.code, it.message, it.headers.toMultimap(), it.body?.string(), it.request.url.toString()
                    )
                }
            }
        })
    }

    @Volatile var songsPausedUntil = 0L

    /** The first results. With [film], the searched film's songs are gathered in an album. */
    fun search(text: String, film: Boolean): Results {
        if (System.currentTimeMillis() > songsPausedUntil) try {
            val listed = if (film) java.util.concurrent.CompletableFuture.supplyAsync({ Music.albums(text) }, Films.ASKING) else null
            val found = Music.search(text)
            val albums = if (listed == null) emptyList() else runCatching { Films.albums(text, found.songs, listed.get()) }
                .onFailure { android.util.Log.w("MusicPlayer", "Albums failed", it); if (it.cause is ReCaptchaException) pauseSongs(it.cause as Exception) }.getOrDefault(emptyList())
            if (found.songs.isNotEmpty()) return Results(albums, found.songs.map { it.song }, found.more)
        } catch (e: java.io.InterruptedIOException) {
            throw e
        } catch (e: Exception) {
            pauseSongs(e)
        }
        return videos(text, null)
    }

    /** The results after the ones that gave [more]. */
    fun more(more: More): Results {
        if (more.token == null) return videos(more.text, more.page)
        if (System.currentTimeMillis() < songsPausedUntil) throw IOException("YouTube is limiting song searches")
        return try {
            Music.more(more.token).let { found -> Results(emptyList(), found.songs.map { it.song }, found.more) }
        } catch (e: ReCaptchaException) {
            pauseSongs(e)
            throw e
        }
    }

    /** Songs to play after this one. Empty while YouTube limits searches. */
    fun similar(id: String): List<Song> {
        if (System.currentTimeMillis() < songsPausedUntil) return emptyList()
        return try { Music.similar(id) } catch (e: ReCaptchaException) { pauseSongs(e); emptyList() }
    }

    /** Too many searches: YouTube is left alone for a while instead of asking again. */
    private fun pauseSongs(e: Exception) {
        android.util.Log.w("MusicPlayer", "Song search failed", e)
        if (e is ReCaptchaException) songsPausedUntil = System.currentTimeMillis() + 30 * 60 * 1000
    }

    /** Any upload, without an album cover, for when no song matches or YouTube refuses song searches. */
    private fun videos(text: String, page: Page?): Results {
        val service = ServiceList.YouTube
        val query = service.searchQHFactory.fromQuery(text, listOf("videos"), "")
        val (items, next) = if (page == null) SearchInfo.getInfo(service, query).let { it.relatedItems to it.nextPage }
            else SearchInfo.getMoreItems(service, query, page).let { it.items to it.nextPage }
        val songs = items.filterIsInstance<StreamInfoItem>().filter { it.duration > 0 } // live streams have no duration
            .map { Song(service.streamLHFactory.fromUrl(it.url).id, it.name, it.uploaderName.orEmpty(), it.duration) }.distinctBy { it.id }
        return Results(emptyList(), songs, if (Page.isValid(next)) More(text = text, page = next) else null)
    }

    fun suggest(text: String): List<String> = ServiceList.YouTube.suggestionExtractor.suggestionList(text)

    /** The sound of a song in every quality, the best last. */
    private fun sounds(id: String): List<AudioStream> {
        links[id]?.let { (found, at) -> if (System.currentTimeMillis() - at < REUSE_MS) return found }
        val streams = try {
            StreamInfo.getInfo(ServiceList.YouTube, "https://www.youtube.com/watch?v=$id").audioStreams
        } catch (e: ContentNotAvailableException) {
            throw SongUnavailable(e.message, e)
        } catch (e: ExtractionException) {
            throw IOException("Could not read the audio from YouTube", e)
        }
        val usable = streams.filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
        val original = usable.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }
        val found = original.ifEmpty { usable }.sortedBy { it.averageBitrate }
        if (found.isEmpty()) throw IOException("YouTube gave no audio for this video")
        links[id] = found to System.currentTimeMillis()
        return found
    }

    /** The address of one quality, or of the best. */
    fun link(id: String, itag: Int? = null): String =
        sounds(id).let { all -> if (itag == null) all.last() else all.firstOrNull { it.itag == itag } ?: throw IOException("YouTube no longer has this quality") }.content

    /** Songs that YouTube does not describe well enough to change their quality while they play. */
    val onlyWhole: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** A list of the qualities of a song in the DASH format, for the player to choose from piece by piece. */
    fun list(id: String): ByteArray {
        val ready = sounds(id).filter { it.indexEnd > 0 && it.initEnd > 0 && it.itagItem != null }
        // One kind of sound only, or the player could not change between them without a gap.
        val opus = ready.filter { it.codec.orEmpty().startsWith("opus") }
        val kind = opus.ifEmpty { ready.filter { it.codec.orEmpty().startsWith("mp4a") }.let { all -> all.filter { it.itagItem!!.sampleRate == all.last().itagItem!!.sampleRate } } }.distinctBy { it.itag }
        val length = kind.maxOfOrNull { it.itagItem!!.approxDurationMs } ?: 0
        if (kind.isEmpty() || length <= 0) { onlyWhole += id; throw OnlyWhole() }
        val wanted = when (Quality.chosen) { 0 -> kind; 1 -> kind.take(1); 2 -> listOf(kind[kind.size / 2]); else -> kind.takeLast(1) }
        val type = if (opus.isEmpty()) "audio/mp4" else "audio/webm"
        return buildString {
            append("""<MPD xmlns="urn:mpeg:dash:schema:mpd:2011" type="static" profiles="urn:mpeg:dash:profile:isoff-on-demand:2011" minBufferTime="PT1.5S" mediaPresentationDuration="PT${length / 1000}.${"%03d".format(java.util.Locale.ROOT, length % 1000)}S"><Period><AdaptationSet contentType="audio" mimeType="$type">""")
            for (one in wanted) append("""<Representation id="${one.itag}" bandwidth="${maxOf(one.bitrate, one.averageBitrate * 1000, 1)}" codecs="${one.codec}" audioSamplingRate="${one.itagItem!!.sampleRate.takeIf { it > 0 } ?: 48000}"><AudioChannelConfiguration schemeIdUri="urn:mpeg:dash:23003:3:audio_channel_configuration:2011" value="${one.itagItem!!.audioChannels.takeIf { it > 0 } ?: 2}"/><BaseURL>yt://v/$id/${one.itag}</BaseURL><SegmentBase indexRange="${one.indexStart}-${one.indexEnd}"><Initialization range="${one.initStart}-${one.initEnd}"/></SegmentBase></Representation>""")
            append("</AdaptationSet></Period></MPD>")
        }.toByteArray()
    }

    fun forget(id: String) { links.remove(id) }
}

/** Reads yt://v/VIDEO_ID, or yt://v/VIDEO_ID/QUALITY, as audio, in 1 MB pieces because YouTube slows down open-ended requests. yt://list/VIDEO_ID is the list of qualities. */
@UnstableApi
class YouTubeDataSource : BaseDataSource(true) {
    private var spec: DataSpec? = null
    private var response: Response? = null
    private var body: InputStream? = null
    private var position = 0L
    private var pieceEnd = 0L
    private var end = Long.MAX_VALUE
    private var started = false
    private var saved: java.io.RandomAccessFile? = null // a downloaded song
    private var list: ByteArray? = null
    private lateinit var id: String
    private var itag: Int? = null

    override fun getUri(): Uri? = spec?.uri

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        spec = dataSpec
        position = dataSpec.position
        id = dataSpec.uri.pathSegments[0]
        itag = dataSpec.uri.pathSegments.getOrNull(1)?.toInt()
        if (dataSpec.uri.host == "list") {
            val text = YouTube.list(id)
            list = text
            end = text.size.toLong()
            return end - position
        }
        if (itag == null) Downloads.file(id)?.let { file ->
            if (position > file.length()) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
            saved = java.io.RandomAccessFile(file, "r").apply { seek(position) }
            end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) file.length() else min(file.length(), position + dataSpec.length)
            return end - position
        }
        end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) Long.MAX_VALUE else position + dataSpec.length
        val total = openPiece()
        end = min(end, total)
        started = true
        transferStarted(dataSpec)
        return end - position
    }

    private fun openPiece(): Long {
        closePiece()
        val last = min(position + PIECE, end) - 1
        val request = Request.Builder().url(YouTube.link(id, itag)).header("Range", "bytes=$position-$last").build()
        val reply = YouTube.http.newCall(request).execute()
        response = reply
        if (reply.code == 416) throw DataSourceException(PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE)
        if (reply.code != 206) {
            YouTube.forget(id)
            android.util.Log.w("MusicPlayer", "$id at $position: HTTP ${reply.code}")
            throw IOException("YouTube refused the audio (${reply.code})")
        }
        body = reply.body!!.byteStream()
        val total = reply.header("Content-Range")!!.substringAfterLast('/').toLong()
        pieceEnd = min(last + 1, total)
        return total
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (position >= end) return C.RESULT_END_OF_INPUT
        list?.let {
            val count = min(length.toLong(), end - position).toInt()
            it.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
            position += count
            return count
        }
        saved?.let {
            val count = it.read(buffer, offset, min(length.toLong(), end - position).toInt())
            if (count < 0) return C.RESULT_END_OF_INPUT
            position += count
            return count
        }
        if (position >= pieceEnd) openPiece()
        val count = body!!.read(buffer, offset, min(length.toLong(), pieceEnd - position).toInt())
        if (count < 0) throw IOException("The connection closed early")
        position += count
        bytesTransferred(count)
        return count
    }

    private fun closePiece() {
        response?.close()
        response = null
        body = null
    }

    override fun close() {
        closePiece()
        saved?.close()
        saved = null
        list = null
        spec = null
        if (started) {
            started = false
            transferEnded()
        }
    }

    private companion object { const val PIECE = 1024 * 1024L }
}

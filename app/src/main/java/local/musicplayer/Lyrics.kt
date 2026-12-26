package local.musicplayer

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/** at is when the line is sung, in milliseconds, or null when the lyrics carry no times. */
class Line(val at: Long?, val words: String)

/** Lyrics from the free LRCLIB service. */
object Lyrics {
    private val known = ConcurrentHashMap<String, List<Line>>()
    private val languages = listOf("tamil", "telugu", "hindi", "malayalam", "kannada", "punjabi", "english")
    private val stamp = Regex("""\[(\d+):(\d+(?:\.\d+)?)](.*)""")

    fun find(song: Song): List<Line> {
        known[song.id]?.let { return it }
        val title = song.title.replace(Regex("""\s*[(\[].*?[)\]]"""), "")
            .replace(Regex("""\s+-\s+(${languages.joinToString("|")})\s*$""", RegexOption.IGNORE_CASE), "").trim().ifEmpty { song.title }
        val artist = song.channel.split(",", "&").first().trim()
        val best = pick(ask("track_name" to title, "artist_name" to artist), song, title)
            ?: pick(ask("q" to title), song, title)
        val lines = best?.let(::read).orEmpty()
        known[song.id] = lines
        return lines
    }

    private fun ask(vararg fields: Pair<String, String>): List<JSONObject> {
        val url = "https://lrclib.net/api/search".toHttpUrl().newBuilder().apply { fields.forEach { (name, value) -> addQueryParameter(name, value) } }.build()
        YouTube.http.newCall(Request.Builder().url(url).header("User-Agent", "MusicPlayer/1.0").build()).execute().use {
            if (!it.isSuccessful) throw IOException("Lyrics service answered ${it.code}")
            val all = JSONArray(it.body!!.string())
            return (0 until all.length()).map(all::getJSONObject)
        }
    }

    /** The same song in another language often has the same length, so a different language is ruled out by name. */
    private fun pick(found: List<JSONObject>, song: Song, title: String): JSONObject? {
        val wanted = languages.filter { it in song.title.lowercase() }
        return found.filter { entry ->
            val name = entry.optString("trackName").lowercase()
            val named = languages.filter { it in name }
            abs(entry.optDouble("duration", 0.0) - song.seconds) <= 3 && title.lowercase() in name &&
                (named.isEmpty() || wanted.isEmpty() || named.any { it in wanted }) && read(entry).isNotEmpty()
        }.minByOrNull { entry ->
            val name = entry.optString("trackName").lowercase()
            (if (entry.isNull("syncedLyrics")) 100.0 else 0.0) + (if (wanted.isNotEmpty() && wanted.none { it in name }) 10.0 else 0.0) +
                abs(entry.optDouble("duration", 0.0) - song.seconds)
        }
    }

    private fun read(entry: JSONObject): List<Line> {
        val timed = if (entry.isNull("syncedLyrics")) emptyList() else entry.getString("syncedLyrics").lines().mapNotNull { row ->
            stamp.matchEntire(row.trim())?.destructured?.let { (minutes, seconds, words) ->
                Line(((minutes.toLong() * 60 + seconds.toDouble()) * 1000).toLong(), words.trim())
            }
        }
        if (timed.isNotEmpty() || entry.isNull("plainLyrics")) return timed
        return entry.getString("plainLyrics").trim().lines().filter { it.isNotBlank() }.map { Line(null, it.trim()) }
    }
}

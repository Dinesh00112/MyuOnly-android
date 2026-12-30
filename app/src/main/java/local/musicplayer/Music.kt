package local.musicplayer

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.schabi.newpipe.extractor.exceptions.ReCaptchaException
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A song, and the album YouTube Music lists it on. */
class Found(val song: Song, val album: String, val albumId: String?)

/** YouTube Music, which has clean names, albums and square covers. */
object Music {
    class Reply(val songs: List<Found>, val more: More?)

    private val LENGTH = Regex("[\\d:]+")

    fun search(text: String) = page(ask("search", JSONObject().put("query", text).put("params", "EgWKAQIIAWoKEAkQBRAKEAMQBA=="))) // songs only
    fun more(token: String) = page(ask("search", JSONObject().put("continuation", token)))

    /** An album on YouTube Music. [songs] stays empty until it is opened. */
    data class Listed(val id: String, val title: String, val by: String, val year: String, val art: String, val songs: List<Song> = emptyList(), val count: Int = 0)

    private fun words(part: JSONObject?) = part?.optJSONArray("runs").objects().joinToString("") { it.optString("text") }

    /** Albums on YouTube Music's own list, which says who made them and when. */
    fun albums(text: String): List<Listed> = all(ask("search", JSONObject().put("query", text).put("params", "EgWKAQIYAWoKEAkQBRAKEAMQBA==")), "musicResponsiveListItemRenderer").mapNotNull { item ->
        if (item !is JSONObject) return@mapNotNull null
        val texts = item.optJSONArray("flexColumns").objects().map { words(it.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text")) }
        val about = texts.getOrNull(1).orEmpty().split(" • ")
        val id = albumId(item)
        if (id == null || about[0] !in listOf("Album", "EP")) return@mapNotNull null
        val art = all(item.opt("thumbnail"), "thumbnails").flatMap { (it as? JSONArray).objects() }.lastOrNull()?.optString("url").orEmpty()
        Listed(id, texts[0], about.drop(1).dropLast(1).joinToString(" • "), about.last(), art)
    }

    /** The photo of a singer, or nothing when YouTube Music does not know them. */
    fun photo(name: String): String {
        val first = all(ask("search", JSONObject().put("query", name).put("params", "EgWKAQIgAWoKEAkQBRAKEAMQBA==")), "musicResponsiveListItemRenderer").firstOrNull() as? JSONObject ?: return ""
        val found = words((first.optJSONArray("flexColumns").objects().firstOrNull()?.optJSONObject("musicResponsiveListItemFlexColumnRenderer"))?.optJSONObject("text"))
        fun plain(text: String) = text.lowercase().filter { it.isLetterOrDigit() } // "A.R. Rahman" is "A. R. Rahman"
        if (plain(found) != plain(name)) return ""
        return all(first.opt("thumbnail"), "thumbnails").flatMap { (it as? JSONArray).objects() }.lastOrNull()?.optString("url").orEmpty()
    }

    /** The album a song is on. Its id is empty when there is none. */
    fun albumOf(song: Song): Listed {
        val name = Films.withoutNotes(song.title)
        val singers = Taste.singers(song).map { it.lowercase() }
        val all = search("${song.title} ${singers.firstOrNull().orEmpty()}").songs.filter { it.albumId != null }
        val found = all.firstOrNull { it.song.id == song.id } ?: all.firstOrNull { Films.withoutNotes(it.song.title) == name && Taste.singers(it.song).any { one -> one.lowercase() in singers } }
        return Listed(found?.albumId.orEmpty(), found?.album.orEmpty(), found?.song?.channel.orEmpty(), "", found?.song?.art.orEmpty())
    }

    /** The album with its songs, and its year when that was not known. */
    fun open(album: Listed): Listed {
        val reply = ask("browse", JSONObject().put("browseId", album.id))
        val head = all(reply, "musicResponsiveHeaderRenderer").firstOrNull() as? JSONObject
        val year = Regex("\\b(19|20)\\d\\d\\b").find(words(head?.optJSONObject("subtitle")))?.value ?: album.year
        val by = words(head?.optJSONObject("straplineTextOne")).ifEmpty { album.by }
        return album.copy(by = by, year = year, songs = songs(reply).map { it.song.copy(art = it.song.art.ifEmpty { album.art }, channel = it.song.channel.ifEmpty { by }) })
    }

    /** About 50 songs that go well after this one: the same style, singers and films. */
    fun similar(id: String): List<Song> = all(ask("next", JSONObject().put("videoId", id).put("playlistId", "RDAMVM$id").put("isAudioOnly", true)), "playlistPanelVideoRenderer").mapNotNull { item ->
        if (item !is JSONObject) return@mapNotNull null
        fun words(name: String) = item.optJSONObject(name)?.optJSONArray("runs").objects().joinToString("") { it.optString("text") }
        val art = item.optJSONObject("thumbnail")?.optJSONArray("thumbnails").objects().lastOrNull()?.optString("url").orEmpty()
        val seconds = words("lengthText").split(":").fold(0L) { sum, part -> sum * 60 + (part.toLongOrNull() ?: 0) }
        Song(item.optString("videoId"), words("title"), words("longBylineText").substringBefore(" • "), seconds, if ("googleusercontent" in art) art else "")
    }.filter { it.id.isNotEmpty() && it.seconds in 60..600 } // no hour-long collections

    private fun ask(endpoint: String, body: JSONObject): JSONObject {
        val client = JSONObject().put("clientName", "WEB_REMIX").put("hl", "en")
            .put("clientVersion", SimpleDateFormat("'1.'yyyyMMdd'.01.00'", Locale.US).format(Date()))
        body.put("context", JSONObject().put("client", client))
        val request = Request.Builder().url("https://music.youtube.com/youtubei/v1/$endpoint?prettyPrint=false")
            .header("User-Agent", "Mozilla/5.0").header("Origin", "https://music.youtube.com")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        YouTube.http.newCall(request).execute().use {
            if (it.code == 403 || it.code == 429) throw ReCaptchaException("YouTube refused the request (${it.code})", request.url.toString())
            if (!it.isSuccessful) throw IOException("YouTube Music answered ${it.code}")
            return JSONObject(it.body!!.string())
        }
    }

    private fun page(reply: JSONObject) =
        Reply(songs(reply), all(reply, "nextContinuationData").firstNotNullOfOrNull { (it as? JSONObject)?.optString("continuation")?.ifEmpty { null } }?.let { More(token = it) })

    /** Every value stored under this name, anywhere in YouTube's nested reply. */
    private fun all(node: Any?, name: String, into: MutableList<Any> = mutableListOf()): List<Any> {
        when (node) {
            is JSONObject -> for (key in node.keys()) if (key == name) into += node.get(key) else all(node.get(key), name, into)
            is JSONArray -> for (i in 0 until node.length()) all(node.get(i), name, into)
        }
        return into
    }

    private fun JSONArray?.objects() = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

    private fun songs(reply: JSONObject): List<Found> = all(reply, "musicResponsiveListItemRenderer").mapNotNull { item ->
        if (item !is JSONObject) return@mapNotNull null
        val columns = item.optJSONArray("flexColumns").objects().map {
            it.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text")?.optJSONArray("runs").objects()
        }
        val texts = columns.map { runs -> runs.joinToString("") { it.optString("text") } }
        val fixed = all(item.optJSONArray("fixedColumns"), "runs").flatMap { (it as? JSONArray).objects() }.map { it.optString("text") } // albums keep the length here
        val details = texts.getOrNull(1).orEmpty().ifEmpty { null }?.split(" • ").orEmpty() + fixed
        val id = item.optJSONObject("playlistItemData")?.optString("videoId").orEmpty()
        if ("GREY_OUT" in item.optString("musicItemRendererDisplayPolicy")) return@mapNotNull null // listed but not playable
        if (id.isEmpty() || details.isEmpty() || !LENGTH.matches(details.last())) return@mapNotNull null
        val seconds = details.last().split(":").fold(0L) { sum, part -> sum * 60 + (part.toLongOrNull() ?: 0) }
        val art = all(item.opt("thumbnail"), "thumbnails").flatMap { (it as? JSONArray).objects() }.lastOrNull()?.optString("url").orEmpty()
        val link = columns.flatten().lastOrNull { run -> albumId(run) != null }
        Found(Song(id, texts[0], if (details.size > 1) details[0] else "", seconds, art), link?.optString("text").orEmpty(), link?.let { albumId(it) })
    }.distinctBy { it.song.id }

    private fun albumId(run: JSONObject) = all(run, "browseId").firstOrNull { it.toString().startsWith("MPREb") }?.toString()
}

/** Gathers a film's songs. A song names its film in its title, as in 'Shararat (From "Dhurandhar")', or through its album. */
object Films {
    private val FILM = Regex("""[(\[](?:from|movie:?|film:?)\s+(?:the (?:movie|film) )?["“”']*([^"“”)\]]+)""", RegexOption.IGNORE_CASE)
    private val WORD = Regex("""[\p{L}\p{M}\p{N}_]+""")
    private val NOTES = Regex("""[(\[].*""")
    private val ALBUM_END = Regex("""\s*[-–|]\s+|\s*[(\[]""")
    private val YEAR = Regex("(19|20)\\d\\d")
    private val SCORE = Regex("soundtrack|motion picture|score", RegexOption.IGNORE_CASE)
    private val EDITION = Regex("\\b(deluxe|extended|background score|instrumental|remix|karaoke|jukebox)\\b", RegexOption.IGNORE_CASE)
    private val LANGUAGE = Regex("[(\\[][^)\\]]*\\b(hindi|tamil|telugu|malayalam|kannada|punjabi|english|marathi|bengali|gujarati|odia|assamese|bhojpuri)\\b", RegexOption.IGNORE_CASE)
    private val FILLER = ("song songs movie movies film films album all full audio video ost soundtrack jukebox of from " +
        "hindi tamil telugu malayalam kannada punjabi english").split(" ").toSet()

    private fun plain(text: String) = WORD.findAll(text.lowercase()).joinToString(" ") { it.value }
    private val clean = Memo(3000) { text -> plain(text.replace(NOTES, "")).ifEmpty { plain(text) } }
    fun withoutNotes(text: String) = clean[text]

    /** The film a title names, or null. */
    private val films = Memo(3000) { title -> FILM.find(title)?.let { plain(it.groupValues[1]) }.orEmpty() }
    fun named(title: String) = films[title].ifEmpty { null }

    private fun filmOf(found: Found): String {
        (FILM.find(found.song.title) ?: FILM.find(found.album))?.let { return it.groupValues[1].trim() }
        // A single is named after its song, which says nothing about a film.
        return if (withoutNotes(found.album) == withoutNotes(found.song.title)) "" else found.album.split(ALBUM_END)[0].trim()
    }

    /** Whether two names differ by a few letters only, as with a spelling mistake. */
    private fun nearly(first: String, second: String): Boolean {
        val a = first.replace(" ", "")
        val b = second.replace(" ", "")
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1)
            next[0] = i
            for (j in 1..b.length) next[j] = minOf(row[j] + 1, next[j - 1] + 1, row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            row = next
        }
        return row.last() <= maxOf(a.length, b.length) / 4
    }

    /** What is left of a search without words such as "movie songs" and the year, as in "sita ramam 2022". */
    private fun wordsOf(text: String): String {
        val words = plain(text).split(" ").filter { it !in FILLER }
        return words.filter { !YEAR.matches(it) }.ifEmpty { words }.joinToString(" ")
    }

    private fun nameOf(album: Music.Listed) = plain(album.title.split(ALBUM_END)[0])

    /** Every film that fits the search, the closest first. Films with the same name are told apart by their album. */
    private fun matches(text: String, songs: List<Found>, listed: List<Music.Listed>): List<Music.Listed> {
        val albums = LinkedHashMap<String, Music.Listed>()
        for (album in listed) albums.getOrPut(album.id) { album }
        for (found in songs) {
            // A single is named after its song, which says nothing about a film.
            val id = found.albumId ?: continue
            if (withoutNotes(found.album) == withoutNotes(found.song.title) || FILM.containsMatchIn(found.album)) continue
            val album = albums[id] ?: Music.Listed(id, found.album, found.song.channel, "", found.song.art)
            albums[id] = album.copy(count = album.count + 1)
        }
        val tagged = songs.map { if (isTagged(it)) plain(filmOf(it)) else "" }
        val words = wordsOf(text).split(" ").filter { it.isNotEmpty() }
        // "devara ntr" has a word that is not in the film's name, so it is also tried without its last words.
        for (size in words.size downTo 1) {
            val part = words.take(size).joinToString(" ")
            val whole = size == words.size
            if (!whole && part.length < 4) break
            val found = albums.values.mapNotNull { album ->
                val name = nameOf(album)
                val tags = tagged.count { it == name }
                val count = album.count + tags
                if (name.isEmpty() || " $name " in " ${plain(album.by)} ") return@mapNotNull null // a singer's own collection
                val isFilm = SCORE.containsMatchIn(album.title) || tags > 0
                val rank = when {
                    name == part || whole && nearly(name, part) -> if (isFilm || count > 1) 0 else return@mapNotNull null
                    " $part " in " $name " && (whole || name.startsWith(part)) -> if (isFilm || count > 2 && name.startsWith(part)) 1 else return@mapNotNull null
                    else -> return@mapNotNull null
                }
                Match(album, rank, EDITION.containsMatchIn(album.title), count, name != part)
            }
            if (found.isNotEmpty()) return found.sortedWith(compareBy({ it.rank }, { it.edition }, { -it.count }, { it.near })).take(8).map { it.album }
        }
        return emptyList()
    }

    private class Match(val album: Music.Listed, val rank: Int, val edition: Boolean, val count: Int, val near: Boolean)
    private fun isTagged(found: Found) = FILM.containsMatchIn(found.song.title) || FILM.containsMatchIn(found.album)

    private fun shown(album: Music.Listed): Album {
        val language = LANGUAGE.find(album.title)?.groupValues?.get(1).orEmpty().lowercase().replaceFirstChar { it.uppercase() }
        val edition = EDITION.find(album.title)?.value.orEmpty().lowercase().replaceFirstChar { it.uppercase() }
        return Album(album.title.split(ALBUM_END)[0].trim(), album.art, album.songs, album.id, listOf(language, edition, album.year, album.by).filter { it.isNotEmpty() }.joinToString(", "))
    }

    /** The matching films as albums, each with its songs. */
    fun albums(text: String, songs: List<Found>, listed: List<Music.Listed>): List<Album> {
        val films = matches(text, songs, listed)
        if (films.isEmpty()) { // songs can name a film that has no album yet
            val wanted = wordsOf(text)
            val same = songs.filter { wanted.isNotEmpty() && FILM.containsMatchIn(it.song.title) && plain(filmOf(it)).let { name -> name == wanted || nearly(name, wanted) } }
            return if (same.size > 1) listOf(Album(filmOf(same[0]), same[0].song.art, same.map { it.song })) else emptyList()
        }
        // Every album is opened, so one with nothing to play is never shown.
        val opened = films.map { album -> java.util.concurrent.CompletableFuture.supplyAsync({
            try { Music.open(album).takeIf { it.songs.isNotEmpty() } }
            catch (e: org.schabi.newpipe.extractor.exceptions.ReCaptchaException) { throw e } // a refusal still stops the search
            catch (e: Exception) { null }
        }, ASKING) }.mapNotNull { it.join() }
        val first = opened.firstOrNull() ?: return emptyList()
        val name = nameOf(first)
        val extra = songs.filter { it.albumId == first.id || FILM.containsMatchIn(it.song.title) && plain(filmOf(it)) == name }.map { it.song }
        return (listOf(first.copy(songs = (first.songs + extra).distinctBy { withoutNotes(it.title) })) + opened.drop(1))
            .map(::shown).distinctBy { plain(it.name) + "/" + it.about }
    }

    val ASKING: java.util.concurrent.ExecutorService = java.util.concurrent.ThreadPoolExecutor(0, 5, 10, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.SynchronousQueue(), java.util.concurrent.ThreadPoolExecutor.CallerRunsPolicy())
}

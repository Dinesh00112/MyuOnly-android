package local.musicplayer

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

data class Playlist(val id: String, val name: String, val songs: List<Song>)

/** How often a song was heard, and how often it was skipped soon after it started. */
class Heard(val song: Song, var plays: Int, var skips: Int, var last: Long, var mood: String? = null)

/** The answers from the one-time questions. */
data class Choices(val languages: List<String> = emptyList(), val artists: List<String> = emptyList(), val actors: List<String> = emptyList())

/** The person's own songs: likes, playlists and what was played. Used from the main thread only. */
object Store {
    private lateinit var prefs: SharedPreferences
    private val read = HashMap<String, Any>() // lists already read, so drawing the screen does not read them again
    fun open(context: Context) {
        prefs = context.getSharedPreferences("playlist", Context.MODE_PRIVATE)
        Thread { heardThen.run(); diaryThen.run() }.start() // the longest two are read while the screen is being made
    }

    private fun songs(name: String): List<Song> { @Suppress("UNCHECKED_CAST") return read.getOrPut(name) { Lists.songs(name) } as List<Song> }
    private fun put(name: String, songs: List<Song>) { read[name] = songs; Lists.put(name, songs) }

    var recent: List<Song> // the latest first
        get() = songs("recent")
        private set(songs) = put("recent", songs)
    fun played(song: Song) { recent = (listOf(song.copy(queued = false)) + recent.filter { it.id != song.id }).take(100) }

    val liked get() = songs("liked")
    fun isLiked(song: Song) = liked.any { it.id == song.id }
    fun like(song: Song, on: Boolean) = liked.filter { it.id != song.id }.let { put("liked", if (on) listOf(song.copy(queued = false)) + it else it) }

    /** Songs the person does not want suggested. */
    val hidden get() = songs("hidden")
    fun isHidden(song: Song) = hidden.any { it.id == song.id }
    fun hide(song: Song, on: Boolean) = hidden.filter { it.id != song.id }.let { put("hidden", if (on) (listOf(song.copy(queued = false)) + it).take(500) else it) }

    // The one-time questions

    val isSetUp get() = "choices" in prefs
    /** The tour was finished or skipped. It goes with the backup, so it is not shown again on another phone. */
    var toured
        get() = prefs.getBoolean("toured", false)
        set(now) = prefs.edit().putBoolean("toured", now).apply()
    var choices: Choices
        get() = readChoices(prefs.getString("choices", null))
        set(now) = prefs.edit().putString("choices", JSONObject().put("languages", JSONArray(now.languages)).put("artists", JSONArray(now.artists)).put("actors", JSONArray(now.actors)).toString()).apply()
    private fun readChoices(text: String?) = JSONObject(text ?: "{}").run {
        fun words(name: String) = optJSONArray(name).let { all -> (0 until (all?.length() ?: 0)).map { all!!.getString(it) } }
        Choices(words("languages"), words("artists"), words("actors"))
    }

    /** The mood of songs found in a row such as love or party songs, and of songs similar to those. YouTube does not name a song's genre. */
    val moods = object : LinkedHashMap<String, String>() { override fun removeEldestEntry(old: Map.Entry<String, String>) = size > 5000 }
    fun moodOf(id: String) = moods[id] ?: heard[id]?.mood

    // Playlists

    var playlists: List<Playlist>
        get() { @Suppress("UNCHECKED_CAST") return read.getOrPut("playlists") { Lists.read("playlists") { Playlist(it.words("id"), it.words("name"), readSongs(it.words("songs"))) } } as List<Playlist> }
        private set(all) {
            read["playlists"] = all
            Lists.put("playlists") { out -> out.beginArray(); for (one in all) out.beginObject().name("id").value(one.id).name("name").value(one.name).name("songs").value(songsText(one.songs)).endObject(); out.endArray() }
        }

    fun createPlaylist(name: String, songs: List<Song> = emptyList()): Playlist =
        Playlist(java.util.UUID.randomUUID().toString(), name, songs.map { it.copy(queued = false) }).also { playlists = playlists + it }
    fun deletePlaylist(id: String) { playlists = playlists.filter { it.id != id } }
    fun renamePlaylist(id: String, name: String) { playlists = playlists.map { if (it.id == id) it.copy(name = name) else it } }
    fun setSongs(id: String, songs: List<Song>) { playlists = playlists.map { if (it.id == id) it.copy(songs = songs) else it } }

    // What was heard

    private val same = HashMap<Song, Song>() // the diary names the same songs again and again, which are kept in memory once
    private fun songIn(one: Map<*, *>) = (one["song"] as? Map<*, *>)?.let(::songOf)?.let { same.getOrPut(it) { it } }
    private val heardThen = java.util.concurrent.FutureTask {
        LinkedHashMap<String, Heard>().apply {
            for (one in Lists.read("heard") { one -> songIn(one)?.let { Heard(it, one.number("plays").toInt(), one.number("skips").toInt(), one.number("last"), one.words("mood").ifEmpty { null }) } }) put(one.song.id, one)
        }
    }
    val heard: LinkedHashMap<String, Heard> by lazy { heardThen.get() }
    val most get() = heard.values.filter { it.plays > 0 }.sortedWith(compareByDescending<Heard> { it.plays }.thenByDescending { it.last }).map { it.song }.take(100)
    fun plays(song: Song) = heard[song.id]?.plays ?: 0

    fun count(song: Song, skipped: Boolean) {
        val one = heard.getOrPut(song.id) { Heard(song.copy(queued = false), 0, 0, 0) }
        if (skipped) one.skips++ else one.plays++
        one.mood = moods[song.id] ?: one.mood
        one.last = System.currentTimeMillis()
        saveHeard()
    }

    private fun saveHeard() {
        while (heard.size > 1000) heard.values.minByOrNull { it.last }?.let { heard.remove(it.song.id) }
        Mood.heardMore()
        val all = heard.values.map { Heard(it.song, it.plays, it.skips, it.last, it.mood) }
        Lists.put("heard") { out ->
            out.beginArray()
            for (one in all) { out.beginObject().name("song").song(one.song).name("plays").value(one.plays).name("skips").value(one.skips).name("last").value(one.last); one.mood?.let { out.name("mood").value(it) }; out.endObject() }
            out.endArray()
        }
    }

    // When songs were listened to, for the mood page. Two months are kept.

    private val diaryThen = java.util.concurrent.FutureTask {
        Lists.read("diary") { one -> songIn(one)?.let { Listen(one.number("time"), it, one.number("seconds").toInt(), Mood.entries.firstOrNull { mood -> mood.name == one.words("mood") }) } }.toMutableList().also { same.clear() }
    }
    val diary: MutableList<Listen> by lazy { diaryThen.get() }

    /** Called again while the same song goes on, with the time so far. [start] tells one listen from another. */
    fun listened(song: Song, start: Long, seconds: Int, feel: Mood?) {
        val last = diary.lastOrNull()
        if (last?.time == start) { last.seconds = seconds; last.feel = feel ?: last.feel } else diary += Listen(start, song.copy(queued = false), seconds, null).also { it.feel = feel }
        diary.last().mood // worked out now, while it is known in which row the song was found
        diary.removeAll { it.time < System.currentTimeMillis() - 60L * 24 * 3600_000 }
        while (diary.size > 3000) diary.removeAt(0)
        saveDiary()
    }

    private fun saveDiary() {
        val all = diary.map { Listen(it.time, it.song, it.seconds, it.settled) }
        Lists.put("diary") { out ->
            out.beginArray()
            for (one in all) { out.beginObject().name("time").value(one.time).name("seconds").value(one.seconds).name("song").song(one.song); one.known?.let { out.name("mood").value(it.name) }; out.endObject() }
            out.endArray()
        }
    }

    // A backup file

    fun backup(): String = JSONObject().put("app", "Music Player").put("version", 1).apply {
        for (name in listOf("liked", "recent", "playlists", "heard", "diary", "hidden")) put(name, JSONArray(Lists.text(name)))
        put("choices", JSONObject(prefs.getString("choices", null) ?: "{}"))
        put("toured", toured)
    }.toString()

    /** Adds what is in the file to what is here. Nothing here is lost. Fails before changing anything when the file is not a backup. */
    fun restore(text: String) {
        val all = JSONObject(text)
        require(all.optString("app") == "Music Player") { "Not a Music Player backup" }
        fun songs(name: String) = readSongs(all.getJSONArray(name).toString())
        val oldLiked = songs("liked")
        val oldRecent = songs("recent")
        val oldLists = objects(all.getJSONArray("playlists").toString()).map { Playlist(it.getString("id"), it.getString("name"), readSongs(it.getString("songs"))) }
        val oldHeard = objects(all.getJSONArray("heard").toString()).map {
            Heard(readSongs(JSONArray().put(it.getJSONObject("song")).toString())[0], it.getInt("plays"), it.getInt("skips"), it.getLong("last"), it.optString("mood").ifEmpty { null })
        }
        val oldDiary = objects(all.optJSONArray("diary")?.toString()).map { Listen(it.getLong("time"), readSongs(JSONArray().put(it.getJSONObject("song")).toString())[0], it.getInt("seconds"), Mood.entries.firstOrNull { mood -> mood.name == it.optString("mood") }) }
        val oldChoices = readChoices(all.optJSONObject("choices")?.toString())
        if (oldChoices != Choices()) choices.let { choices = Choices((it.languages + oldChoices.languages).distinct(), (it.artists + oldChoices.artists).distinct(), (it.actors + oldChoices.actors).distinct()) }
        put("liked", (liked + oldLiked).distinctBy { it.id })
        put("hidden", (hidden + readSongs(all.optJSONArray("hidden")?.toString())).distinctBy { it.id }.take(500))
        recent = (recent + oldRecent).distinctBy { it.id }.take(100)
        val now = playlists
        playlists = now.map { list -> list.copy(songs = (list.songs + oldLists.firstOrNull { it.id == list.id }?.songs.orEmpty()).distinctBy { it.id }) } +
            oldLists.filter { old -> now.none { it.id == old.id } }
        for (old in oldHeard) heard.getOrPut(old.song.id) { Heard(old.song, 0, 0, 0) }.let {
            it.plays = maxOf(it.plays, old.plays); it.skips = maxOf(it.skips, old.skips); it.last = maxOf(it.last, old.last); it.mood = it.mood ?: old.mood
        }
        saveHeard()
        val times = diary.map { it.time }.toSet()
        diary += oldDiary.filter { it.time !in times }
        diary.sortBy { it.time }
        saveDiary()
        if (all.optBoolean("toured")) toured = true
    }

    private fun objects(text: String?) = JSONArray(text ?: "[]").let { all -> (0 until all.length()).map { all.getJSONObject(it) } }
}

/**
 * What the person likes, worked out on the phone from the first questions, plays, skips, likes, playlists and downloads.
 * Each singer and film gets points. Songs heard lately count more than songs heard long ago.
 */
class Taste private constructor(private val points: Map<String, Double>, val favourites: List<Song>, val singers: List<String>, val moods: Map<String, Double>, val weights: Map<String, Double>) {
    fun match(song: Song): Double {
        val best = points.values.maxOrNull()?.takeIf { it > 0 } ?: return 0.0
        return (signs(song).sumOf { points[it] ?: 0.0 } / best).coerceIn(-1.0, 1.0)
    }

    /** Keeps the given order for the most part, and moves songs up or down by how well they match. */
    fun rank(songs: List<Song>) = songs.withIndex().sortedByDescending { (i, song) -> match(song) - i.toDouble() / songs.size }.map { it.value }

    companion object {
        private val BETWEEN = Regex("\\s*(?:,|&|\\bfeat\\.?|\\bx\\b)\\s*", RegexOption.IGNORE_CASE)
        private const val MONTH = 30 * 24 * 3600 * 1000.0

        private val singersIn = Memo(3000) { names -> names.split(BETWEEN).map { it.trim() }.filter { it.length > 2 && it != "Various Artists" } }
        fun singers(song: Song) = singersIn[song.channel]
        private fun signs(song: Song) = singers(song).map { "by ${it.lowercase()}" } + listOfNotNull(Films.named(song.title)?.let { "film $it" })

        fun now(): Taste {
            val songs = HashMap<String, Pair<Song, Double>>()
            fun add(song: Song, more: Double) { songs[song.id] = song to (songs[song.id]?.second ?: 0.0) + more }
            for (one in Store.heard.values) add(one.song, (one.plays - 0.7 * one.skips) * Math.pow(0.5, (System.currentTimeMillis() - one.last) / MONTH))
            for (song in Store.liked) add(song, 3.0)
            for (list in Store.playlists) for (song in list.songs) add(song, 2.0)
            for (song in Downloads.songs) add(song, 1.5)
            for (song in Store.hidden) add(song, -1.0)
            val points = HashMap<String, Double>()
            val names = HashMap<String, String>()
            val moods = HashMap<String, Double>()
            for (name in Store.choices.artists) { points["by ${name.lowercase()}"] = 6.0; names[name.lowercase()] = name }
            for ((song, more) in songs.values) {
                for (sign in signs(song)) points[sign] = (points[sign] ?: 0.0) + more
                for (name in singers(song)) names.putIfAbsent(name.lowercase(), name)
                Store.moodOf(song.id)?.let { moods[it] = (moods[it] ?: 0.0) + more }
            }
            return Taste(
                points, songs.values.filter { it.second > 0 }.sortedByDescending { it.second }.map { it.first },
                names.keys.filter { (points["by $it"] ?: 0.0) >= 2 }.sortedByDescending { points["by $it"] }.map { names.getValue(it) }, moods, songs.mapValues { it.value.second }
            )
        }
    }
}

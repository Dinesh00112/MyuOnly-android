package local.musicplayer

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Which songs go well after which, remembered on the phone. Every time similar songs are looked up they are kept here,
 * so suggestions can be worked out from many songs at once, without asking YouTube each time.
 */
object Links {
    private const val SONGS = 120 // songs whose similar ones are remembered, the least used go first
    private const val EACH = 30
    private const val FRESH = 14L * 24 * 3600_000
    private class Entry(val at: Long, val songs: List<Song>)

    private var file: File? = null
    private var read = false
    private val all = object : LinkedHashMap<String, Entry>(64, 0.75f, true) { override fun removeEldestEntry(old: Map.Entry<String, Entry>) = size > SONGS }

    fun open(folder: File) { file = File(folder, "links.json") }

    @Synchronized private fun entries(): LinkedHashMap<String, Entry> {
        if (!read) {
            read = true
            runCatching {
                val saved = JSONObject(file?.takeIf { it.exists() }?.readText() ?: "{}")
                for (id in saved.keys()) saved.getJSONObject(id).let { all[id] = Entry(it.getLong("at"), readSongs(it.getJSONArray("songs").toString())) }
            }
        }
        return all
    }

    @Synchronized operator fun get(id: String): List<Song>? = entries()[id]?.songs
    @Synchronized fun isFresh(id: String) = entries()[id]?.let { System.currentTimeMillis() - it.at < FRESH } == true

    /** Called from a background thread, as it writes a file. */
    @Synchronized fun put(id: String, songs: List<Song>) {
        if (songs.isEmpty()) return
        entries()[id] = Entry(System.currentTimeMillis(), songs.filter { it.id != id }.take(EACH))
        val text = JSONObject().apply { for ((one, entry) in all) put(one, JSONObject().put("at", entry.at).put("songs", JSONArray(entry.songs.map { it.toJson() }))) }.toString()
        runCatching {
            val new = File(file!!.path + ".new")
            new.writeText(text)
            new.renameTo(file!!)
        }
    }
}

/** What the suggestions are worked out from: a picture of the person's listening at one moment. */
class Listening(
    val loved: List<Pair<Song, Double>>, // with how much, the most loved first
    val known: Set<String>,
    val unwanted: Set<String>, // told not to suggest, or skipped again and again
    val justPlayed: Set<String>,
    val habits: Map<String, Double> = emptyMap(), // how often a song is played around this time of the day
    val together: Map<String, Map<String, Double>> = emptyMap(), // songs that were played close after each other
    val lately: List<String> = emptyList(), // the last few songs, the latest first
    val match: (Song) -> Double = { 0.0 },
    val fits: (Song) -> Double = { 1.0 } // less than 1 for a song that seems to be in a language the person did not choose
) {
    private val knownTitles = loved.map { Films.withoutNotes(it.first.title) }.toSet()
    fun knows(song: Song) = song.id in known || Films.withoutNotes(song.title) in knownTitles
    fun allows(song: Song) = song.id !in unwanted && Recommend.isSong(song)

    companion object {
        private const val HOUR = 3600_000L

        /** From the main thread. */
        fun now(taste: Taste, fits: (Song) -> Double = { 1.0 }): Listening {
            val now = System.currentTimeMillis()
            val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            val habits = HashMap<String, Double>()
            val heardWell = HashMap<String, Double>() // songs heard to the end count more than those left halfway
            val clock = Calendar.getInstance()
            for (one in Store.diary) {
                clock.timeInMillis = one.time
                val apart = abs(clock.get(Calendar.HOUR_OF_DAY) - hour).let { minOf(it, 24 - it) }
                if (apart <= 2) habits[one.song.id] = (habits[one.song.id] ?: 0.0) + 1.0 / (1 + apart)
                if (one.song.seconds > 0) heardWell[one.song.id] = (heardWell[one.song.id] ?: 0.0) + (one.seconds.toDouble() / one.song.seconds).coerceAtMost(1.0) - 0.5
            }
            val liked = Store.liked.map { it.id }.toSet()
            val loved = taste.favourites.filter { Recommend.isSong(it) && (it.art.isNotEmpty() || it.id in liked) }
                .map { it to (taste.weights[it.id] ?: 0.0) + 0.5 * (heardWell[it.id] ?: 0.0).coerceIn(-2.0, 4.0) }.filter { it.second > 0 }.sortedByDescending { it.second }
            val skipped = Store.heard.values.filter { it.skips >= 2 && it.skips > 2 * it.plays && it.song.id !in liked }.map { it.song.id }
            return Listening(
                loved, Store.heard.keys + Store.recent.map { it.id } + liked, (Store.hidden.map { it.id } + skipped).toSet(),
                Store.recent.take(15).map { it.id }.toSet(), habits, pairs(Store.diary),
                Store.diary.takeLast(3).filter { now - it.time < HOUR }.map { it.song.id }.reversed(), taste::match, fits
            )
        }

        /** Songs played within the same half hour, the closer the stronger. */
        fun pairs(diary: List<Listen>): Map<String, Map<String, Double>> {
            val found = HashMap<String, HashMap<String, Double>>()
            for (i in diary.indices) for (j in i + 1..minOf(i + 3, diary.size - 1)) {
                val a = diary[i]
                val b = diary[j]
                if (b.time - a.time > HOUR / 2) break
                if (a.song.id == b.song.id) continue
                for ((one, other) in listOf(a to b, b to a)) found.getOrPut(one.song.id) { HashMap() }.merge(other.song.id, 1.0 / (j - i), Double::plus)
            }
            return found
        }
    }
}

/**
 * The app's own suggestions. Songs that go well with many of the person's favourites come first, then their singers and films,
 * the time of the day and what they played just now. Skipped songs stay away, and no singer fills a row alone.
 */
object Recommend {
    private val NOT_A_SONG = Regex("\\b(podcast|interview|trailer|teaser|episode|jukebox|full album|full movie|speech|audiobook|press meet|scenes?|comedy|reaction|non ?stop)\\b", RegexOption.IGNORE_CASE)
    fun isSong(song: Song) = song.seconds in 60..600 && !NOT_A_SONG.containsMatchIn(song.title)

    /** How well each unknown song goes with all the favourites together, from 0 to about 1. */
    private fun related(who: Listening, links: (String) -> List<Song>?): List<Pair<Song, Double>> {
        val songs = HashMap<String, Song>()
        val points = HashMap<String, Double>()
        for ((seed, much) in who.loved.take(60)) {
            // What goes with the songs of the last hour counts for more, so that suggestions follow what the person is into now.
            val now = if (seed.id in who.lately) 2.0 else 1.0
            links(seed.id)?.forEachIndexed { i, song ->
                songs.putIfAbsent(song.id, song)
                points.merge(song.id, now * sqrt(much) / (i + 8), Double::plus)
            }
        }
        val best = points.values.maxOrNull() ?: return emptyList()
        return points.map { (id, much) -> songs.getValue(id).let { it to (0.65 * much / best + 0.35 * who.match(it)) * who.fits(it) } }
    }

    /** New songs: none the person already plays. */
    fun discover(who: Listening, links: (String) -> List<Song>?, count: Int = 40, random: Random = Random) =
        spread(related(who, links).filter { who.allows(it.first) && !who.knows(it.first) }, count, random)

    /** Two familiar songs for each new one, fitting this time of the day and the songs played just now. */
    fun quick(who: Listening, links: (String) -> List<Song>?, count: Int = 20, random: Random = Random): List<Song> {
        val most = who.loved.firstOrNull()?.second ?: return emptyList()
        val habit = who.habits.values.maxOrNull() ?: 1.0
        val familiar = spread(who.loved.filter { it.first.id !in who.justPlayed && who.allows(it.first) }.map { (song, much) ->
            val beside = who.lately.withIndex().sumOf { (i, id) -> (who.together[id]?.get(song.id) ?: 0.0) / (i + 1) }
            song to sqrt(much / most) + 0.5 * (who.habits[song.id] ?: 0.0) / habit + 0.4 * beside.coerceAtMost(1.5)
        }, count, random)
        return mixed(familiar, discover(who, links, count / 2, random), count)
    }

    /** What goes with one song. Other favourites that agree move a song up. */
    fun like(seed: Song, who: Listening, links: (String) -> List<Song>?, count: Int = 30, random: Random = Random): List<Song> {
        val near = links(seed.id) ?: return emptyList()
        val others = related(who, links).associate { it.first.id to it.second }
        return spread(near.withIndex().filter { (_, song) -> song.id != seed.id && who.allows(song) }.map { (i, song) ->
            song to 1.0 - i.toDouble() / near.size + 0.4 * (others[song.id] ?: 0.0) - if (who.knows(song)) 0.4 else 0.0
        }, count, random)
    }

    /** A mix around a singer: the person's favourites of theirs, and what goes with those. */
    fun mix(singer: String, who: Listening, links: (String) -> List<Song>?, count: Int = 30, random: Random = Random): List<Song> {
        val theirs = who.loved.filter { (song, _) -> who.allows(song) && Taste.singers(song).any { it.equals(singer, true) } }
        val near = discover(Listening(theirs, who.known, who.unwanted, who.justPlayed, match = who.match, fits = who.fits), links, count, random)
        return mixed(spread(theirs, count, random, alone = true), near, count)
    }

    /** Singers the person does not play yet, whose songs go well with their favourites. Each comes with one of those songs. */
    fun artists(who: Listening, links: (String) -> List<Song>?, known: List<String>, count: Int = 10): List<Pair<String, Song>> {
        val old = (known + who.loved.flatMap { Taste.singers(it.first) }).map { it.lowercase() }.toSet()
        val points = HashMap<String, Double>()
        val best = HashMap<String, Pair<String, Song>>()
        for ((song, much) in related(who, links).sortedByDescending { it.second }) if (who.allows(song)) for (name in Taste.singers(song)) if (name.lowercase() !in old) {
            points.merge(name.lowercase(), much.coerceAtLeast(0.0), Double::plus)
            best.putIfAbsent(name.lowercase(), name to song)
        }
        return points.entries.sortedByDescending { it.value }.take(count).map { best.getValue(it.key) }
    }

    /** The albums of the favourite songs, the most loved first. A single is left out, as it is only the song again. */
    fun albums(songs: List<Song>, albumOf: Map<String, Music.Listed>, weights: Map<String, Double>, count: Int = 10): List<Music.Listed> =
        songs.mapNotNull { song -> albumOf[song.id]?.takeIf { it.id.isNotEmpty() && Films.withoutNotes(it.title) != Films.withoutNotes(song.title) }?.let { it to (weights[song.id] ?: 0.0) } }
            .groupBy { it.first.id }.values.sortedByDescending { all -> all.sumOf { it.second } }.take(count).map { it.first().first }

    /** Songs that were played often, but not for three weeks. */
    fun forgotten(heard: Collection<Heard>, unwanted: Set<String>, now: Long = System.currentTimeMillis()) =
        heard.filter { it.plays >= 3 && it.plays > it.skips && now - it.last > 21L * 24 * 3600_000 && it.song.id !in unwanted && isSong(it.song) }
            .sortedByDescending { it.plays }.map { it.song }.take(40)

    /** The order of the songs that play by themselves: mostly the given one, as it follows the song just played. A good match moves up a few places only. */
    fun next(songs: List<Song>, who: Listening) =
        songs.withIndex().filter { who.allows(it.value) }.sortedBy { (i, song) -> i.toDouble() / songs.size - 0.15 * who.match(song) }.map { it.value }

    /** The chosen languages, the most listened to first. [songs] are the favourites with their languages and how much each is loved. */
    fun byListening(chosen: List<String>, songs: List<Pair<List<String>, Double>>): List<String> {
        val much = HashMap<String, Double>()
        for ((languages, weight) in songs) for (one in languages) much.merge(one, weight.coerceAtLeast(0.0) / languages.size, Double::plus)
        return chosen.sortedByDescending { much[it] ?: 0.0 } // those never heard keep the order they were chosen in
    }

    /** One list out of several, taking a song from each in turn, without the same song twice. */
    fun blend(lists: List<List<Song>>, count: Int = 40): List<Song> =
        (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
            .distinctBy { Films.withoutNotes(it.title) }.take(count)

    private fun mixed(familiar: List<Song>, new: List<Song>, count: Int): List<Song> {
        val a = ArrayDeque(familiar)
        val b = ArrayDeque(new)
        return buildList {
            while (size < count && (a.isNotEmpty() || b.isNotEmpty())) add(if (b.isEmpty() || a.isNotEmpty() && size % 3 != 2) a.removeFirst() else b.removeFirst())
        }.distinctBy { it.id }
    }

    /** The best first, but each further song of the same singer counts less, and the same song in another version is left out. A little chance keeps rows from looking the same every day. */
    private fun spread(songs: List<Pair<Song, Double>>, count: Int, random: Random, alone: Boolean = false): List<Song> {
        class One(val song: Song, val points: Double) { val singers = Taste.singers(song).map { it.lowercase() } }
        val left = songs.map { (song, much) -> One(song, much.coerceAtLeast(0.01) * (0.9 + 0.2 * random.nextDouble())) }.sortedByDescending { it.points }.take(count * 6).toMutableList()
        val used = HashMap<String, Int>()
        val titles = HashSet<String>()
        return buildList {
            while (size < count && left.isNotEmpty()) {
                val best = left.maxByOrNull { one -> if (alone) one.points else one.points * 0.75.pow(one.singers.maxOfOrNull { used[it] ?: 0 } ?: 0) }!!
                left -= best
                if (!titles.add(Films.withoutNotes(best.song.title))) continue
                for (one in best.singers) used.merge(one, 1, Int::plus)
                add(best.song)
            }
        }
    }
}

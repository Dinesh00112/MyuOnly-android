package local.musicplayer

import android.content.Context
import android.content.SharedPreferences
import android.util.AtomicFile
import android.util.JsonReader
import android.util.JsonToken
import android.util.JsonWriter
import android.util.Log
import java.io.File
import java.io.Reader
import java.io.StringReader
import java.io.StringWriter
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * The person's lists, each in a file of its own in the app's private folder, which other apps cannot read and Android encrypts.
 *
 * Up to version 1.24 they were all kept among the settings. Those stay in memory as a whole and are written again as a whole for
 * every small change, which got slower the more was listened to. Whatever version an update comes from, [open] moves the lists here.
 */
object Lists {
    private val NAMES = listOf("liked", "recent", "hidden", "playlists", "heard", "diary", "songs", "downloads", "downloading")
    private lateinit var folder: File
    private lateinit var old: SharedPreferences
    @Volatile private var left = setOf<String>() // still among the settings, because they could not be moved
    private val writer = Executors.newSingleThreadExecutor()
    private val waiting = HashMap<String, (JsonWriter) -> Unit>()

    fun open(context: Context) {
        folder = File(context.filesDir, "library").apply { mkdirs() }
        old = context.getSharedPreferences("playlist", Context.MODE_PRIVATE)
        move()
    }

    private fun file(name: String) = AtomicFile(File(folder, "$name.json"))

    /**
     * Moves what an older version, or a phone backup made by one, left among the settings. A list leaves the settings only after its
     * file was read back and is the same, so nothing is lost when the phone is full or switched off on the way. Then the next start tries again.
     */
    private fun move() {
        val there = NAMES.filter { it in old }
        if (there.isEmpty()) return
        val moved = there.filter { name ->
            runCatching {
                val text = old.getString(name, null).orEmpty()
                write(name) { it.write(text) }
                file(name).readFully().decodeToString() == text
            }.onFailure { Log.w("MusicPlayer", "$name was not moved", it) }.getOrDefault(false)
        }
        left = there.toSet() - moved.toSet()
        old.edit().apply { moved.forEach { remove(it) } }.commit()
    }

    /** The whole new file is written before it takes the place of the old one. */
    private fun write(name: String, fill: (java.io.Writer) -> Unit) {
        val file = file(name)
        val out = file.startWrite()
        try {
            out.bufferedWriter().let { fill(it); it.flush() }
            file.finishWrite(out)
        } catch (e: Throwable) {
            file.failWrite(out)
            throw e
        }
    }

    /** Saves a list away from the screen. [fill] runs in another thread, so it must not look at anything that can change. Of several changes in a row only the last is written. */
    fun put(name: String, fill: (JsonWriter) -> Unit) {
        synchronized(waiting) { waiting[name] = fill }
        writer.execute {
            val now = synchronized(waiting) { waiting.remove(name) } ?: return@execute
            runCatching {
                write(name) { now(JsonWriter(it)) }
                if (name in left) { old.edit().remove(name).commit(); left -= name }
            }.onFailure {
                Log.w("MusicPlayer", "$name was not saved", it)
                synchronized(waiting) { waiting.putIfAbsent(name, now) } // goes along with the next change
            }
        }
    }
    fun put(name: String, songs: List<Song>) = put(name) { it.songs(songs) }

    /** Waits a moment until everything is on the phone's storage, for when the app may be closed. */
    fun settle() { runCatching { writer.submit {}.get(1, TimeUnit.SECONDS) } }

    /** A list as it is saved, for a backup. */
    fun text(name: String): String = writer.submit(Callable { source(name).use { it.readText() } }).get().ifBlank { "[]" }

    private fun source(name: String): Reader =
        if (name in left) StringReader(old.getString(name, null).orEmpty())
        else runCatching { file(name).openRead().bufferedReader() }.getOrElse { StringReader("") }

    /** Reads a list piece by piece. A damaged entry is left out, and of a damaged file everything before the damage is kept. The file as it was is put aside. */
    fun <T : Any> read(name: String, entry: (Map<*, *>) -> T?): List<T> {
        val found = ArrayList<T>()
        if (source(name).use { entries(it) { one -> entry(one)?.let(found::add) } }) return found
        runCatching {
            val good = ArrayList<Map<*, *>>()
            source(name).use { entries(it) { one -> if (entry(one) != null) good += one } }
            File(folder, "$name.damaged").writeText(source(name).use { it.readText() })
            val text = org.json.JSONArray(good).toString()
            writer.execute { if (synchronized(waiting) { name !in waiting }) runCatching { write(name) { it.write(text) }; if (name in left) { old.edit().remove(name).commit(); left -= name } } }
        }.onFailure { Log.w("MusicPlayer", "$name was not mended", it) }
        return found
    }
    fun songs(name: String): List<Song> = read(name, ::songOf)
}

/** Hands over one entry after the other. Answers whether all of the text was in order. An empty one is: nothing was saved yet. */
private fun entries(text: Reader, take: (Map<*, *>) -> Any?): Boolean {
    var fine = true
    var any = false
    try {
        val reader = JsonReader(text).apply { isLenient = true }
        reader.beginArray()
        any = true
        while (reader.hasNext()) if ((reader.value() as? Map<*, *>)?.let { one -> runCatching { take(one) }.getOrNull() } == null) fine = false
        reader.endArray()
    } catch (e: Exception) {
        if (e is java.io.EOFException && !any) return true
        Log.w("MusicPlayer", "A list is damaged: $e")
        fine = false
    }
    return fine
}

/** Numbers stay as they are written, and are made into numbers where they are used. */
private fun JsonReader.value(): Any? = when (peek()) {
    JsonToken.BEGIN_OBJECT -> HashMap<String, Any?>().also { beginObject(); while (hasNext()) it[nextName()] = value(); endObject() }
    JsonToken.BEGIN_ARRAY -> ArrayList<Any?>().also { beginArray(); while (hasNext()) it += value(); endArray() }
    JsonToken.BOOLEAN -> nextBoolean()
    JsonToken.NULL -> { nextNull(); null }
    else -> nextString()
}

internal fun Map<*, *>.words(name: String) = this[name]?.toString().orEmpty()
internal fun Map<*, *>.number(name: String): Long = words(name).let { it.toLongOrNull() ?: it.toDoubleOrNull()?.toLong() } ?: 0

internal fun songOf(one: Map<*, *>): Song? {
    val id = one.words("id").ifEmpty { return null }
    return Song(id, one.words("title"), one.words("channel"), one.number("seconds"), one.words("art"), one["queued"] == true)
}

/** The songs in a text. Entries that are no songs are left out. */
fun readSongs(text: String?): List<Song> = ArrayList<Song>().also { all -> if (!text.isNullOrBlank()) entries(StringReader(text)) { songOf(it)?.let(all::add) } }

internal fun JsonWriter.song(song: Song): JsonWriter {
    beginObject().name("id").value(song.id).name("title").value(song.title).name("channel").value(song.channel).name("seconds").value(song.seconds).name("art").value(song.art)
    if (song.queued) name("queued").value(true)
    return endObject()
}
internal fun JsonWriter.songs(songs: List<Song>) { beginArray(); for (song in songs) song(song); endArray() }
internal fun songsText(songs: List<Song>) = StringWriter().also { JsonWriter(it).songs(songs) }.toString()

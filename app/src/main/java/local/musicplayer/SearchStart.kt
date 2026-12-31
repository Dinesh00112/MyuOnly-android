package local.musicplayer

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import org.json.JSONArray
import org.json.JSONObject

/**
 * What the Search page shows before anything is searched: the latest searches, and the singers, albums and songs the person plays most.
 * YouTube is only asked for what the songs do not say themselves, which is their album and a photo of their singers. The answers are remembered.
 */
class SearchStart(private val main: MainActivity) {
    private val store by lazy { main.getSharedPreferences("search", Context.MODE_PRIVATE) }
    private val place by lazy { main.findViewById<LinearLayout>(R.id.searchStartRows) }

    var recent: List<String> // the latest first
        get() = JSONArray(store.getString("recent", "[]")).let { all -> (0 until all.length()).map { all.getString(it) } }
        private set(all) = store.edit().putString("recent", JSONArray(all).toString()).apply()
    fun remember(words: String) { recent = (listOf(words) + recent.filter { !it.equals(words, true) }).take(20) }

    /** The album of each song that was looked up. Its id is empty when there is none. */
    private val albums: LinkedHashMap<String, Music.Listed> by lazy {
        LinkedHashMap<String, Music.Listed>().apply {
            val all = JSONObject(store.getString("albums", "{}")!!)
            for (id in all.keys()) all.getJSONObject(id).let { put(id, Music.Listed(it.getString("id"), it.getString("title"), it.getString("by"), "", it.getString("art"))) }
        }
    }
    /** Photos of singers, by their name in small letters. Empty when there is none. */
    private val photos: LinkedHashMap<String, String> by lazy {
        LinkedHashMap<String, String>().apply { val all = JSONObject(store.getString("photos", "{}")!!); for (name in all.keys()) put(name, all.getString(name)) }
    }

    private var drawing = 0
    private var shown: List<Any?>? = null // what the page was made of, or null when something is still missing
    private var looking = false

    fun draw() {
        val taste = Taste.now()
        val now = listOf(recent, taste.singers, taste.favourites.map { it.id }, Store.most.take(10).map { it.id }, main.browse)
        if (now == shown) return // drawing it again would only flicker
        shown = now
        val mine = ++drawing
        place.removeAllViews()
        fun section() = LinearLayout(main).apply { orientation = LinearLayout.VERTICAL; place.addView(this, LinearLayout.LayoutParams(-1, -2)) }

        drawRecent(section())
        val singers = taste.singers.take(12)
        val faces = HashMap<String, ImageView>()
        if (singers.isNotEmpty()) section().let { it.addView(main.heading("Your top artists", 22f)); it.addView(artists(singers, taste.favourites, faces)) }
        val albumPlace = section()
        drawAlbums(albumPlace, taste)
        val newPlace = section() // between the albums and the songs, which often have the same covers
        val most = Store.most.take(10)
        if (most.size > 2) section().let { it.addView(main.heading("Your most played songs", 22f)); it.addView(songs(most)) }
        section().let(::drawBrowse)

        val who = Listening.now(taste)
        main.lookups.execute {
            val found = Recommend.artists(who, Links::get, singers + taste.singers)
            main.runOnUiThread {
                if (main.isDestroyed || mine != drawing) return@runOnUiThread
                if (found.size > 2) { newPlace.addView(main.heading("Artists you might like", 22f)); newPlace.addView(artists(found.map { it.first }, found.map { it.second }, faces)) }
                lookUp(taste, singers + if (found.size > 2) found.map { it.first } else emptyList(), faces) { if (mine == drawing) drawAlbums(albumPlace, taste) }
            }
        }
    }

    private fun drawRecent(into: LinearLayout) {
        into.removeAllViews()
        val words = recent.take(6)
        if (words.isEmpty()) return
        val head = LinearLayout(main).apply { gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(0, 0, main.dp(8), 0) }
        head.addView(main.heading("Recent searches", 22f), LinearLayout.LayoutParams(0, -2, 1f))
        head.addView(MaterialButton(main, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            text = "Clear"
            contentDescription = "Clear recent searches"
            translationY = main.dp(4).toFloat()
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); recent = emptyList(); drawRecent(into); shown = null }
        }, LinearLayout.LayoutParams(-2, main.dp(48)))
        into.addView(head)
        for (one in words) into.addView(pane(main, main.layoutInflater.inflate(R.layout.suggestion, into, false).apply {
            findViewById<TextView>(R.id.words).run { text = one; setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_history, 0, 0, 0) }
            findViewById<ImageButton>(R.id.fill).run {
                setImageResource(R.drawable.ic_close)
                contentDescription = "Remove: $one"
                setOnClickListener { Haptics.play(Haptics.Kind.TAP); recent = recent.filter { it != one }; drawRecent(into); shown = null }
            }
            setBackgroundResource(android.util.TypedValue().also { main.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }.resourceId)
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); main.search(one) }
        }), LinearLayout.LayoutParams(-1, main.dp(56)).apply { setMargins(main.dp(14), main.dp(4), main.dp(14), main.dp(4)) })
    }

    /** The most played singers, as a row, for Library too. */
    fun topArtists(): View? = Taste.now().let { taste -> taste.singers.take(12).takeIf { it.isNotEmpty() }?.let { artists(it, taste.favourites, HashMap()) } }

    /** Round pictures of singers. Until the photo is found, a cover from [songs] stands in. */
    private fun artists(names: List<String>, songs: List<Song>, faces: HashMap<String, ImageView>): View {
        val row = LinearLayout(main).apply { setPadding(main.dp(12), 0, main.dp(12), 0) }
        for (name in names) row.addView(main.layoutInflater.inflate(R.layout.artist, row, false).apply {
            // Some songs shout: "ALKA YAGNIK".
            val shown = if (name.length > 4 && name == name.uppercase() && name != name.lowercase()) name.lowercase().split(" ").joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } } else name
            findViewById<TextView>(R.id.name).text = shown
            val face = findViewById<ImageView>(R.id.art)
            face.clipToOutline = true
            faces[name.lowercase()] = face
            val photo = photos[name.lowercase()].orEmpty()
            val cover = songs.firstOrNull { song -> Taste.singers(song).any { it.equals(name, true) } }
            if (photo.isNotEmpty()) main.showCover(face, Song(name, name, "", 0, photo), 240) else if (cover != null) main.showCover(face, cover, 240) else face.setImageResource(R.drawable.cover_empty)
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); main.searchFrom(shown) }
        })
        return main.sideways(row)
    }

    private fun drawAlbums(into: LinearLayout, taste: Taste) {
        into.removeAllViews()
        val top = Recommend.albums(taste.favourites, albums, taste.weights)
        if (top.isEmpty()) return
        val row = LinearLayout(main).apply { setPadding(main.dp(12), 0, main.dp(12), 0) }
        for (one in top) row.addView(main.layoutInflater.inflate(R.layout.card, row, false).apply {
            findViewById<TextView>(R.id.name).text = one.title
            findViewById<TextView>(R.id.by).text = one.by
            findViewById<ImageView>(R.id.art).let { it.clipToOutline = true; main.showCover(it, Song(one.id, one.title, "", 0, one.art), 360) }
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); main.showAlbum(Album(one.title, one.art, emptyList(), one.id, one.by)) }
        })
        into.addView(main.heading("Albums you play most", 22f))
        into.addView(main.sideways(row))
    }

    private fun songs(songs: List<Song>): View {
        val row = LinearLayout(main).apply { setPadding(main.dp(12), 0, main.dp(12), 0) }
        for (song in songs) row.addView(main.layoutInflater.inflate(R.layout.card, row, false).apply {
            findViewById<TextView>(R.id.name).text = song.title
            findViewById<TextView>(R.id.by).text = song.channel
            findViewById<ImageView>(R.id.art).let { it.clipToOutline = true; main.showCover(it, song, 360) }
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); main.playNow(song) }
            setOnLongClickListener { Haptics.play(Haptics.Kind.TAP); main.showOptions(song); true }
        })
        return main.sideways(row)
    }

    private fun drawBrowse(into: LinearLayout) {
        into.addView(main.heading("Browse", 22f))
        for (pair in main.browse.chunked(2)) {
            val line = LinearLayout(main).apply { setPadding(main.dp(14), 0, main.dp(14), 0) }
            for ((title, words) in pair) line.addView(MaterialCardView(main).apply {
                foreground = GlassDrawable(main, 18 * main.resources.displayMetrics.density, R.color.pane)
                radius = main.dp(24) * Glass.round; cardElevation = 0f; strokeWidth = 0
                setCardBackgroundColor(main.getColor(R.color.panel))
                addView(TextView(main).apply { text = title; textSize = 16f; typeface = android.graphics.Typeface.create("sans-serif-medium", 0); setTextColor(main.getColor(R.color.text)); gravity = android.view.Gravity.CENTER_VERTICAL; minHeight = main.dp(72); setPadding(main.dp(16), main.dp(8), main.dp(12), main.dp(8)) }, ViewGroup.LayoutParams(-1, -1))
                setOnClickListener { Haptics.play(Haptics.Kind.TAP); main.search(words, remember = false) }
            }, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(main.dp(5), main.dp(5), main.dp(5), main.dp(5)) })
            if (pair.size == 1) line.addView(View(main), LinearLayout.LayoutParams(0, 1, 1f).apply { setMargins(main.dp(5), 0, main.dp(5), 0) })
            into.addView(line)
        }
    }

    /** Finds the albums of the favourite songs and the photos of the singers that are not known yet. */
    private fun lookUp(taste: Taste, names: List<String>, faces: Map<String, ImageView>, found: () -> Unit) {
        val songs = taste.favourites.filter { Recommend.isSong(it) }.take(30).filter { it.id !in albums }
        val singers = names.filter { it.lowercase() !in photos }
        if (looking) shown = null // the rest is looked up the next time
        if (looking || songs.isEmpty() && singers.isEmpty()) return
        looking = true
        main.lookups.execute {
            // When YouTube does not answer, the rest waits for another time.
            val done = runCatching {
                for (name in singers) {
                    val photo = Music.photo(name)
                    main.runOnUiThread {
                        photos[name.lowercase()] = photo
                        if (photo.isNotEmpty() && !main.isDestroyed) faces[name.lowercase()]?.let { main.showCover(it, Song(name, name, "", 0, photo), 240) }
                    }
                }
                for (song in songs) { val album = Music.albumOf(song); main.runOnUiThread { albums[song.id] = album } }
            }
            main.runOnUiThread {
                looking = false
                if (done.isFailure) shown = null
                while (albums.size > 300) albums.remove(albums.keys.first())
                while (photos.size > 300) photos.remove(photos.keys.first())
                val all = JSONObject()
                for ((id, one) in albums) all.put(id, JSONObject().put("id", one.id).put("title", one.title).put("by", one.by).put("art", one.art))
                store.edit().putString("albums", all.toString()).putString("photos", JSONObject(photos as Map<*, *>).toString()).apply()
                if (!main.isDestroyed) found()
            }
        }
    }
}

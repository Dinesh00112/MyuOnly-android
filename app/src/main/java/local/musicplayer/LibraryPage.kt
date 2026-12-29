package local.musicplayer

import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import com.google.android.material.card.MaterialCardView
import android.widget.TextView
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** The Library tab, and the full list of a Home row: the queue, downloads, history and playlists, and the songs of the one that is open. */
class LibraryPage(private val main: MainActivity) {
    private val list = view<RecyclerView>(R.id.songs)
    private var songs = listOf<Song>()
    private var dragging = false
    private var entriesShown = listOf<Triple<String, String, String>>()

    private fun <T : View> view(id: Int): T = main.findViewById(id)
    private fun click(id: Int, run: () -> Unit) = view<View>(id).setOnClickListener { Haptics.play(Haptics.Kind.TAP); run() }
    /** The list on screen: on Home the row that was opened, in Library the chosen entry. */
    private val shown get() = if (main.isHome) category?.first else if (main.isLibrary) opened else null
    private fun playlist() = Store.playlists.firstOrNull { it.id == shown }
    private val canOrder get() = shown == QUEUE && !Party.isGuest || playlist() != null

    private val mover: ItemTouchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(ItemTouchHelper.UP or ItemTouchHelper.DOWN, 0) {
        private var from = -1
        override fun isLongPressDragEnabled() = canOrder
        override fun onSwiped(row: RecyclerView.ViewHolder, direction: Int) {}
        override fun onMove(all: RecyclerView, row: RecyclerView.ViewHolder, target: RecyclerView.ViewHolder): Boolean {
            val a = row.bindingAdapterPosition
            val b = target.bindingAdapterPosition
            songs = songs.toMutableList().apply { add(b, removeAt(a)) }
            adapter.notifyItemMoved(a, b)
            Haptics.play(Haptics.Kind.MOVE)
            return true
        }
        override fun onSelectedChanged(row: RecyclerView.ViewHolder?, state: Int) {
            super.onSelectedChanged(row, state)
            if (state != ItemTouchHelper.ACTION_STATE_DRAG || row == null) return
            dragging = true
            from = row.bindingAdapterPosition
            Haptics.play(Haptics.Kind.MOVE)
            row.itemView.setBackgroundColor(main.getColor(R.color.panel))
            row.itemView.animate().translationZ(12f)
        }
        override fun clearView(all: RecyclerView, row: RecyclerView.ViewHolder) {
            super.clearView(all, row)
            row.itemView.animate().translationZ(0f)
            row.itemView.background = null
            dragging = false
            val to = row.bindingAdapterPosition
            if (from >= 0 && to >= 0 && from != to) if (shown == QUEUE) main.moveInQueue(songs[to], from, to) else shown?.let { Store.setSongs(it, songs) }
            from = -1
            draw()
        }
    })

    private val adapter: RecyclerView.Adapter<RecyclerView.ViewHolder> = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = songs.size
        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onCreateViewHolder(parent: ViewGroup, type: Int): RecyclerView.ViewHolder {
            val row = main.layoutInflater.inflate(R.layout.row, parent, false)
            row.findViewById<View>(R.id.art).clipToOutline = true
            row.foreground = main.obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let { all -> all.getDrawable(0).also { all.recycle() } }
            val holder = object : RecyclerView.ViewHolder(row) {}
            row.setOnClickListener { holder.bindingAdapterPosition.takeIf { it >= 0 }?.let { Haptics.play(Haptics.Kind.TAP); play(it) } }
            row.findViewById<View>(R.id.drag).setOnTouchListener { _, event -> if (event.actionMasked == MotionEvent.ACTION_DOWN) mover.startDrag(holder); true }
            return holder
        }
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, index: Int) {
            val song = songs[index]
            val extra = when {
                shown == DOWNLOADS && Downloads.isWaiting(song) -> if (Downloads.waiting.first().id == song.id) "Downloading, ${Downloads.percent}%" else "Waiting to download"
                shown == MOST -> Store.plays(song).let { if (it == 1) "Played once" else "Played $it times" }
                shown == QUEUE && song.queued -> "In your queue"
                else -> null
            }
            main.fillSongRow(holder.itemView, song, extra) { main.showOptions(song, inQueue = if (shown == QUEUE) holder.bindingAdapterPosition else null, inPlaylist = playlist()?.id) }
            holder.itemView.findViewById<View>(R.id.drag).visibility = if (canOrder) View.VISIBLE else View.GONE
        }
    }

    init {
        list.layoutManager = LinearLayoutManager(main)
        list.adapter = adapter
        list.itemAnimator = null
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(view: RecyclerView, x: Int, y: Int) {
                val words = shown?.takeIf { it.startsWith(ROW) }?.removePrefix(ROW) ?: return
                if ((list.layoutManager as LinearLayoutManager).findLastVisibleItemPosition() >= songs.size - 5) main.loadMoreOf(words) { if (shown == ROW + words) draw() }
            }
        })
        mover.attachToRecyclerView(list)
        click(R.id.closeCollection) { if (!main.leaveQueue()) open(null) }
        click(R.id.collectionPlay) { play(-1) }
        click(R.id.collectionDownload) { main.download(songs) }
        click(R.id.collectionMore) {
            if (shown == QUEUE) return@click main.clearQueue()
            val now = playlist() ?: return@click
            MaterialAlertDialogBuilder(main).setTitle(now.name).setItems(arrayOf("Rename", "Delete playlist")) { _, which ->
                if (which == 0) askName("Rename playlist", now.name) { Store.renamePlaylist(now.id, it); draw() }
                else MaterialAlertDialogBuilder(main).setTitle("Delete “${now.name}”?").setMessage("The songs stay in your other playlists and downloads.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ -> Store.deletePlaylist(now.id); open(null) }.show()
            }.show()
        }
    }

    private fun play(index: Int) {
        if (songs.isEmpty()) return
        if (shown == QUEUE) main.playInQueue(index.coerceAtLeast(0)) else main.playAll(songs, index)
    }

    fun open(key: String?) {
        main.beforeQueue = null
        if (main.isHome) category = null else opened = key
        list.scrollToPosition(0)
        draw()
        main.updateBack()
    }

    /** Shows all songs of a Home row. */
    fun openRow(key: String, title: String) {
        category = key to title
        list.scrollToPosition(0)
        draw()
        main.updateBack()
    }

    fun setRoom(room: Int) { for (id in listOf(R.id.library, R.id.songs)) view<View>(id).setPadding(0, 0, 0, room) }

    fun draw() {
        if (dragging) return
        if (!main.isHome && !main.isLibrary) { view<View>(R.id.homePage).visibility = View.GONE; view<View>(R.id.collection).visibility = View.GONE; return }
        val key = shown
        val list = playlist()
        val row = key?.takeIf { it.startsWith(ROW) }?.removePrefix(ROW)?.let(main::songsOf)
        val names = mapOf(QUEUE to "Queue", DOWNLOADS to "Downloads", LIKED to "Liked songs", RECENT to "Recently played", MOST to "Most played")
        val name = names[key] ?: list?.name ?: row?.let { category?.second }
        if (main.isHome && name == null) category = null
        view<View>(R.id.homePage).visibility = if (main.isHome && name == null) View.VISIBLE else View.GONE
        view<View>(R.id.library).visibility = if (name == null) View.VISIBLE else View.GONE
        view<View>(R.id.collection).visibility = if (name == null) View.GONE else View.VISIBLE
        if (name == null) { if (main.isLibrary) drawEntries(); return }
        view<View>(R.id.closeCollection).contentDescription = if (main.beforeQueue != null) "Back to the player" else if (main.isHome) "Back to Home" else "Back to Profile"

        songs = when (key) {
            QUEUE -> main.queue()
            DOWNLOADS -> Downloads.waiting + Downloads.songs
            LIKED -> Store.liked
            RECENT -> Store.recent
            MOST -> Store.most
            else -> list?.songs ?: row!!
        }
        view<TextView>(R.id.collectionName).text = name
        view<TextView>(R.id.collectionSize).text = if (key == QUEUE) "${count(songs)} next" + (if (Party.isGuest) ", chosen by ${Party.hostName}" else ", drag to change the order") else if (key == DOWNLOADS) downloadsSize() else count(songs)
        view<View>(R.id.collectionPlay).visibility = if (songs.isEmpty() || key == QUEUE) View.GONE else View.VISIBLE
        view<View>(R.id.collectionDownload).visibility = if (key == DOWNLOADS || key == QUEUE || songs.all { Downloads.has(it) || Downloads.isWaiting(it) }) View.GONE else View.VISIBLE
        view<ImageView>(R.id.collectionMore).apply {
            visibility = if (list != null || key == QUEUE && songs.isNotEmpty() && !Party.isGuest) View.VISIBLE else View.GONE
            setImageResource(if (key == QUEUE) R.drawable.ic_remove else R.drawable.ic_more)
            contentDescription = if (key == QUEUE) "Clear the queue" else "Playlist options"
        }
        view<TextView>(R.id.empty).apply {
            visibility = if (songs.isEmpty()) View.VISIBLE else View.GONE
            text = when (key) {
                QUEUE -> "Nothing is next. Choose “Add to queue” from a song’s three dots."
                DOWNLOADS -> "Songs you download play without internet. Choose “Download” from a song’s three dots."
                LIKED -> "Songs you like show up here."
                RECENT, MOST -> "Songs you play show up here."
                else -> "This playlist is empty. Choose “Add to playlist” from a song’s three dots."
            }
        }
        adapter.notifyDataSetChanged()
    }

    private fun count(songs: List<Song>) = if (songs.size == 1) "1 song" else "${songs.size} songs"
    private fun downloadsSize() = count(Downloads.songs) + ", ${Downloads.size() / 1_000_000} MB" + if (Downloads.waiting.isEmpty()) "" else ", ${Downloads.waiting.size} on the way"

    private fun drawEntries() {
        val icons = mapOf(QUEUE to R.drawable.ic_queue, DOWNLOADS to R.drawable.ic_download, LIKED to R.drawable.ic_heart, RECENT to R.drawable.ic_history, MOST to R.drawable.ic_most, MOOD to R.drawable.ic_mood, PARTY to R.drawable.ic_party, ABOUT to R.drawable.ic_logo, ACCOUNT to R.drawable.ic_person)
        val lists = Store.playlists
        val entries = listOf(
            if (DriveBackup.isOn) Triple(ACCOUNT, DriveBackup.account.ifEmpty { "Google account" }, main.signIn.state()) else Triple(ACCOUNT, "Guest", "Sign in to sync your data"),
            Triple(QUEUE, "Queue", count(main.queue()) + " next"), Triple(DOWNLOADS, "Downloads", downloadsSize()), Triple(LIKED, "Liked songs", count(Store.liked)),
            Triple(PARTY, "Party mode", Party.words().ifEmpty { "Play the same music on up to ${Party.MOST} more phones" }),
            Triple(MOOD, "My mood", (Mood.now()?.let { "${it.title} right now" } ?: "Your moods and weekly report")), Triple(RECENT, "Recently played", count(Store.recent)), Triple(MOST, "Most played", count(Store.most))
        ) + lists.map { Triple(it.id, it.name, count(it.songs) + (it.songs.firstOrNull()?.let { song -> ", ${song.title}" } ?: "")) } + Triple(ABOUT, "About", Updates.words() ?: "Updates, code, bugs and support")
        val place = view<LinearLayout>(R.id.entries)
        if (entries == entriesShown) return
        entriesShown = entries
        place.removeAllViews()
        val byKey = entries.associateBy { it.first }
        fun dp(size: Int) = (size * main.resources.displayMetrics.density).toInt()

        fun fill(into: View, entry: Triple<String, String, String>): View {
            val (key, name, about) = entry
            into.findViewById<TextView>(R.id.name).text = name
            into.findViewById<TextView>(R.id.by).text = about
            val art = into.findViewById<ImageView>(R.id.art)
            val first = lists.firstOrNull { it.id == key }?.songs?.firstOrNull()
            if (first != null) { art.clipToOutline = true; art.scaleType = ImageView.ScaleType.CENTER_CROP; main.showCover(art, first, 160) }
            else { art.setImageResource(icons[key] ?: R.drawable.ic_list); art.setColorFilter(main.accent()) }
            into.setOnClickListener { Haptics.play(Haptics.Kind.TAP); if (key == MOOD) main.mood.open(true) else if (key == PARTY) main.party.open() else if (key == ABOUT) AboutPage.open(main) else if (key == ACCOUNT) main.signIn.touched() else open(key) }
            return into
        }

        /** Rows that belong together stand on one rounded panel. */
        fun panel(rows: List<Triple<String, String, String>>) {
            val card = MaterialCardView(main).apply { radius = dp(22).toFloat(); cardElevation = 0f; strokeWidth = 0; setCardBackgroundColor(main.getColor(R.color.panel)) }
            val inside = LinearLayout(main).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, dp(6)) }
            for (entry in rows) inside.addView(fill(main.layoutInflater.inflate(R.layout.entry, inside, false), entry))
            card.addView(inside)
            place.addView(card, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(dp(5), dp(8), dp(5), 0) })
        }
        /** The heading of a section, with a button at its right when it has one. */
        fun heading(words: String, button: View? = null) {
            val line = LinearLayout(main).apply { gravity = android.view.Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(10), dp(12), 0, 0) }
            line.addView(TextView(main).apply {
                text = words; textSize = 18f; setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(main.getColor(R.color.text))
                androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (button != null) line.addView(button, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)))
            place.addView(line)
        }

        panel(listOf(byKey.getValue(ACCOUNT)))
        heading("My library")
        for (pair in listOf(listOf(LIKED, DOWNLOADS), listOf(RECENT, MOST))) {
            val line = LinearLayout(main)
            for (key in pair) line.addView(fill(main.layoutInflater.inflate(R.layout.library_card, line, false), byKey.getValue(key)))
            place.addView(line)
        }
        panel(listOf(PARTY, MOOD, QUEUE).map { byKey.getValue(it) })
        heading("Playlists", com.google.android.material.button.MaterialButton(main, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            text = "New playlist"; setIconResource(R.drawable.ic_add); iconTint = textColors
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); askName("New playlist", "") { name -> open(Store.createPlaylist(name).id) } }
        })
        if (lists.isEmpty()) place.addView(TextView(main).apply { text = "No playlists yet. Touch “New playlist” to make one."; textSize = 14f; setTextColor(main.getColor(R.color.dim)); setPadding(dp(10), dp(4), dp(10), 0) })
        else panel(lists.map { byKey.getValue(it.id) })
        panel(listOf(byKey.getValue(ABOUT)))
        place.setPadding(dp(9), 0, dp(9), dp(16))
    }

    /** Lets the person tick the playlists a song is in. It can be in as many as they want. */
    fun addTo(song: Song) {
        val plain = song.copy(queued = false)
        fun create() = askName("New playlist", "") { name -> Store.createPlaylist(name, listOf(plain)); main.say("Added to $name"); draw() }
        val lists = Store.playlists
        if (lists.isEmpty()) return create()
        val before = lists.map { list -> list.songs.any { it.id == song.id } }
        val now = before.toBooleanArray()
        fun save() {
            lists.forEachIndexed { i, list ->
                val songs = Store.playlists.firstOrNull { it.id == list.id }?.songs ?: return@forEachIndexed
                if (now[i] != before[i]) Store.setSongs(list.id, if (now[i]) songs + plain else songs.filter { it.id != song.id })
            }
            if (!now.contentEquals(before.toBooleanArray())) main.say("Playlists saved")
            draw()
        }
        MaterialAlertDialogBuilder(main).setTitle("Add to playlists").setMultiChoiceItems(lists.map { it.name }.toTypedArray(), now) { _, i, on -> Haptics.play(Haptics.Kind.TAP); now[i] = on }
            .setNeutralButton("New playlist") { _, _ -> save(); create() }.setNegativeButton("Cancel", null).setPositiveButton("Done") { _, _ -> save() }.show()
    }

    private fun askName(title: String, now: String, done: (String) -> Unit) {
        val field = EditText(main).apply { setText(now); setSelection(now.length); hint = "Name"; isSingleLine = true; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        val side = (24 * main.resources.displayMetrics.density).toInt()
        val box = FrameLayout(main).apply { setPadding(side, side / 3, side, 0); addView(field) }
        val dialog = MaterialAlertDialogBuilder(main).setTitle(title).setView(box).setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ -> field.text.toString().trim().let { if (it.isNotEmpty()) done(it) } }.create()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        field.requestFocus()
    }

    companion object {
        const val QUEUE = "queue"
        const val DOWNLOADS = "downloads"
        const val LIKED = "liked"
        const val RECENT = "recent"
        const val MOST = "most"
        const val ROW = "row:" // followed by the words the row was found with
        const val MOOD = "@mood"
        const val PARTY = "@party"
        const val ABOUT = "@about"
        const val ACCOUNT = "@account"
        var category: Pair<String, String>? = null // the Home row that is open: its key and title
        var opened: String? = null // kept when Android redraws the screen for a new theme
    }
}

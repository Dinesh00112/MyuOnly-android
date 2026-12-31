package local.musicplayer

import android.text.InputType
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.children
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.CircularProgressIndicator
import com.google.android.material.progressindicator.LinearProgressIndicator

/** The songs picked after the finger went from one place in the list to another: all between the two are added to [before], or taken out of it. */
internal fun picked(before: Set<String>, ids: List<String>, from: Int, to: Int, add: Boolean): Set<String> {
    val between = ids.subList(minOf(from, to), maxOf(from, to) + 1)
    return if (add) before + between else before - between.toSet()
}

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
            rowsDrawn = null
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
            row.setOnClickListener { holder.bindingAdapterPosition.takeIf { it >= 0 }?.let { Haptics.play(Haptics.Kind.TAP); if (selecting) pick(it, it, songs[it].id !in chosen) else play(it) } }
            row.findViewById<View>(R.id.drag).setOnTouchListener { _, event -> if (event.actionMasked == MotionEvent.ACTION_DOWN) mover.startDrag(holder); true }
            return holder
        }
        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, index: Int) {
            val song = songs[index]
            val extra = when {
                shown == MOST -> Store.plays(song).let { if (it == 1) "Played once" else "Played $it times" }
                shown == QUEUE && song.queued -> "In your queue"
                else -> null
            }
            main.fillSongRow(holder.itemView, song, extra) { main.showOptions(song, inQueue = if (shown == QUEUE) holder.bindingAdapterPosition else null, inPlaylist = playlist()?.id) }
            holder.itemView.findViewById<View>(R.id.drag).visibility = if (canOrder) View.VISIBLE else View.GONE
            fillDownload(holder.itemView, song)
            mark(holder.itemView, song)
        }
    }

    /** What only the list of downloads shows in a row: how far the song is, and buttons to pause and to cancel it. */
    private fun fillDownload(row: View, song: Song) {
        val waits = shown == DOWNLOADS && Downloads.isWaiting(song)
        val percent = if (waits) Downloads.percent(song) else null
        val paused = waits && Downloads.isPaused(song)
        row.findViewById<TextView>(R.id.status).apply { visibility = if (waits) View.VISIBLE else View.GONE; if (waits) text = Downloads.state(song) }
        row.findViewById<ImageView>(R.id.art).apply { if (percent == null) clearColorFilter() else setColorFilter(0x99000000.toInt()) }
        row.findViewById<CircularProgressIndicator>(R.id.progress).apply { visibility = if (percent == null) View.GONE else View.VISIBLE; progress = percent ?: 0 }
        row.findViewById<TextView>(R.id.percent).apply { visibility = if (percent == null) View.GONE else View.VISIBLE; text = "$percent%" }
        if (shown == DOWNLOADS && selecting) row.findViewById<View>(R.id.saved).visibility = View.GONE
        // A row that has just moved under the finger is not the one that was meant.
        fun steady() = Downloads.isWaiting(song) && android.os.SystemClock.uptimeMillis() - (moved[song.id] ?: 0) > 400
        row.findViewById<ImageView>(R.id.hold).apply {
            visibility = if (waits && !selecting) View.VISIBLE else View.GONE
            if (!waits) return@apply
            setImageResource(if (paused) R.drawable.ic_play else R.drawable.ic_pause)
            contentDescription = (if (paused) "Continue download: " else "Pause download: ") + song.title
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); if (steady()) { if (paused) Downloads.unpause(main, listOf(song)) else Downloads.pause(listOf(song)) } }
        }
        row.findViewById<ImageView>(R.id.more).apply {
            visibility = if (shown == DOWNLOADS && selecting) View.GONE else View.VISIBLE
            setImageResource(if (waits) R.drawable.ic_close else R.drawable.ic_more)
            if (!waits) return@apply // the three dots were set already
            contentDescription = "Cancel download: ${song.title}"
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); if (steady()) { Downloads.remove(listOf(song)); main.say("Download cancelled") } }
        }
    }

    // Choosing downloads to delete

    var selecting = false
        private set
    private var chosen = setOf<String>()
    private var title = ""
    private var drawn: String? = null // the list that is on screen

    /** The finger goes over the songs to choose them, after a long press, or from the ticks at the left while choosing. */
    private val picker = object : RecyclerView.SimpleOnItemTouchListener() {
        private var start = -1
        private var before = setOf<String>()
        private var adding = true
        private var y = 0f
        private val presses = GestureDetector(main, object : GestureDetector.SimpleOnGestureListener() {
            override fun onLongPress(event: MotionEvent) { if (shown == DOWNLOADS && start < 0) begin(event) }
        })
        /** Scrolls while the finger is near the top or bottom of the list. */
        private val scroller = object : Runnable {
            override fun run() {
                if (start < 0) return
                val zone = 72 * main.resources.displayMetrics.density
                val past = if (y < zone) y - zone else (y - (list.height - list.paddingBottom - zone)).coerceAtLeast(0f)
                if (past != 0f) { list.scrollBy(0, (past.coerceIn(-zone, zone) / 5).toInt()); reach() }
                list.postOnAnimation(this)
            }
        }

        private fun begin(event: MotionEvent) {
            val at = list.findChildViewUnder(event.x, event.y)?.let(list::getChildAdapterPosition)?.takeIf { it in songs.indices } ?: return
            start = at
            y = event.y
            before = chosen
            adding = songs[at].id !in chosen
            dragging = true
            if (!selecting) { selecting = true; drawHeader(); list.children.forEach { row -> list.findContainingViewHolder(row)?.let { bind(it) } } }
            pick(at, at, adding, before)
            Haptics.play(Haptics.Kind.MOVE)
            list.postOnAnimation(scroller)
        }
        private fun reach() {
            val inside = y.coerceIn(0f, (list.height - list.paddingBottom - 1).toFloat().coerceAtLeast(0f))
            val at = list.findChildViewUnder(list.width / 2f, inside)?.let(list::getChildAdapterPosition) ?: if (inside > 0) songs.size - 1 else return
            if (at in songs.indices && pick(start, at, adding, before)) Haptics.play(Haptics.Kind.MOVE)
        }
        private fun end() {
            start = -1
            dragging = false
            list.removeCallbacks(scroller)
            draw() // the list may have changed meanwhile
        }
        private fun follow(event: MotionEvent) {
            y = event.y
            when (event.actionMasked) { MotionEvent.ACTION_MOVE -> reach(); MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> end() }
        }

        override fun onInterceptTouchEvent(view: RecyclerView, event: MotionEvent): Boolean {
            presses.onTouchEvent(event)
            if (start >= 0) { follow(event); return true }
            if (selecting && event.actionMasked == MotionEvent.ACTION_DOWN && event.x < 56 * main.resources.displayMetrics.density) begin(event)
            return start >= 0
        }
        override fun onTouchEvent(view: RecyclerView, event: MotionEvent) { if (start >= 0) follow(event) }
    }

    fun select(on: Boolean) {
        selecting = on
        chosen = emptySet()
        draw()
    }

    /** Chooses the songs from one place to another, or no longer. Answers whether that changed anything. */
    private fun pick(from: Int, to: Int, add: Boolean, before: Set<String> = chosen): Boolean {
        val now = picked(before, songs.map { it.id }, from, to, add)
        if (now == chosen) return false
        choose(now)
        return true
    }

    private fun choose(ids: Set<String>) {
        chosen = ids
        drawHeader()
        for (row in list.children) songs.getOrNull(list.getChildAdapterPosition(row))?.let { mark(row, it) }
    }

    private fun mark(row: View, song: Song) {
        val on = selecting && song.id in chosen
        if (on) row.setBackgroundColor(main.getColor(R.color.panel)) else row.background = null
        row.findViewById<ImageView>(R.id.tick).apply {
            visibility = if (selecting) View.VISIBLE else View.GONE
            setImageResource(if (on) R.drawable.ic_done else R.drawable.ic_circle)
            setColorFilter(if (on) main.accent() else main.getColor(R.color.dim))
            contentDescription = if (on) "Selected" else "Not selected"
        }
    }

    private fun deleteChosen() {
        val gone = songs.filter { it.id in chosen }
        val coming = gone.count { Downloads.isWaiting(it) }
        val ready = gone.size - coming
        if (gone.isEmpty()) return
        MaterialAlertDialogBuilder(main).setTitle("${if (ready == 0) "Cancel" else "Delete"} ${if (gone.size == 1) "1 download" else "${gone.size} downloads"}?")
            .setMessage(listOfNotNull(
                if (ready > 0) "${count(gone.filter { !Downloads.isWaiting(it) })} will be removed from this phone." else null,
                if (coming > 0) "${if (coming == 1) "1 download" else "$coming downloads"} that did not finish will be cancelled." else null,
                "Your playlists and liked songs stay as they are."
            ).joinToString(" "))
            .setNegativeButton("Keep", null).setPositiveButton(if (ready == 0) "Cancel downloads" else "Delete") { _, _ ->
                selecting = false
                chosen = emptySet()
                Downloads.remove(gone)
                main.say("${if (gone.size == 1) "Download" else "${gone.size} downloads"} ${if (ready == 0) "cancelled" else "deleted"}")
            }.show()
    }

    /** More of the songs has arrived. Only the rows on screen are filled again, so touches and scrolling are not disturbed. */
    fun progress() {
        if (shown != DOWNLOADS) return
        drawNow()
        for (row in list.children) list.getChildViewHolder(row).let { if (songs.getOrNull(it.bindingAdapterPosition)?.let(Downloads::isWaiting) == true) bind(it) }
    }

    /** What the downloads are doing: how many, how fast, and how long it still takes. */
    private fun drawNow() {
        val waiting = Downloads.waiting.size
        view<View>(R.id.downloadsNow).visibility = if (shown == DOWNLOADS && waiting > 0 && !selecting) View.VISIBLE else View.GONE
        if (shown != DOWNLOADS || waiting == 0) return
        val now = Downloads.runningCount
        view<TextView>(R.id.downloadsCount).text = listOfNotNull(if (now > 0) "$now downloading" else null, (waiting - now - Downloads.pausedCount).let { if (it > 0) "$it in queue" else null }, Downloads.pausedCount.let { if (it > 0) "$it paused" else null }).joinToString(", ")
        view<TextView>(R.id.downloadsSpeed).text = Downloads.speedAndTime()
        view<LinearProgressIndicator>(R.id.downloadsProgress).progress = Downloads.allPercent
    }

    /** The part of the downloads a song is in. */
    private fun part(song: Song) = if (!Downloads.isWaiting(song)) "Downloaded" else if (Downloads.isRunning(song)) "Downloading now" else if (Downloads.isPaused(song)) "Paused" else "In queue"
    private var parts = listOf<String>() // of each song on screen, when the list is in parts

    /** Writes the name of each part above its first song. */
    private val headings = object : RecyclerView.ItemDecoration() {
        private val density = main.resources.displayMetrics.density
        private val height = (38 * density).toInt()
        private val paint = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            textSize = android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP, 14f, main.resources.displayMetrics)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        private fun starts(at: Int) = at in parts.indices && (at == 0 || parts[at - 1] != parts[at])
        override fun getItemOffsets(out: android.graphics.Rect, row: View, all: RecyclerView, state: RecyclerView.State) { out.set(0, if (starts(all.getChildAdapterPosition(row))) height else 0, 0, 0) }
        override fun onDraw(canvas: android.graphics.Canvas, all: RecyclerView, state: RecyclerView.State) {
            paint.color = main.accent()
            for (row in all.children) {
                val at = all.getChildAdapterPosition(row)
                if (starts(at)) canvas.drawText("${parts[at]} (${parts.count { it == parts[at] }})", 20 * density, row.top - 11 * density, paint)
            }
        }
    }
    private val moved = HashMap<String, Long>() // when each song last changed its place

    private fun bind(row: RecyclerView.ViewHolder) { if (row.bindingAdapterPosition in songs.indices) adapter.onBindViewHolder(row, row.bindingAdapterPosition) }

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
        list.addOnItemTouchListener(picker)
        list.addItemDecoration(headings)
        click(R.id.selectAll) { choose(songs.map { it.id }.toSet()) }
        click(R.id.selectNone) { choose(emptySet()) }
        click(R.id.selectDelete) { deleteChosen() }
        click(R.id.selectPause) {
            val some = songs.filter { it.id in chosen && Downloads.isWaiting(it) }
            val going = some.filter { !Downloads.isPaused(it) }
            select(false)
            if (going.isNotEmpty()) Downloads.pause(going) else Downloads.unpause(main, some)
        }
        click(R.id.closeCollection) { if (selecting) select(false) else if (!main.leaveQueue()) open(null) }
        click(R.id.collectionPlay) { play(-1) }
        click(R.id.collectionDownload) { main.download(songs) }
        click(R.id.collectionMore) {
            if (shown == QUEUE) return@click main.clearQueue()
            if (shown == DOWNLOADS) return@click select(true)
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

    fun setRoom(room: Int) { for (id in listOf(R.id.library, R.id.songs)) view<View>(id).run { setPadding(0, paddingTop, 0, room) } }

    fun draw() {
        if (dragging) return
        if (selecting && shown != DOWNLOADS) { selecting = false; chosen = emptySet() }
        if (!main.isHome && !main.isLibrary) { drawn = null; view<View>(R.id.homePage).visibility = View.GONE; view<View>(R.id.collection).visibility = View.GONE; return }
        val key = shown
        val list = playlist()
        val row = key?.takeIf { it.startsWith(ROW) }?.removePrefix(ROW)?.let(main::songsOf)
        val names = mapOf(QUEUE to "Queue", DOWNLOADS to "Downloads", LIKED to "Liked songs", RECENT to "Recently played", MOST to "Most played")
        val name = names[key] ?: list?.name ?: row?.let { category?.second }
        if (main.isHome && name == null) category = null
        view<View>(R.id.homePage).visibility = if (main.isHome && name == null) View.VISIBLE else View.GONE
        for (id in listOf(R.id.library, R.id.libraryHead)) view<View>(id).visibility = if (name == null) View.VISIBLE else View.GONE
        view<View>(R.id.collection).visibility = if (name == null) View.GONE else View.VISIBLE
        if (name == null) { drawn = null; if (main.isLibrary) drawEntries(); return }
        songs = when (key) {
            QUEUE -> main.queue()
            DOWNLOADS -> (Downloads.waiting.sortedBy { if (Downloads.isRunning(it)) 0 else if (Downloads.isPaused(it)) 1 else 2 } + Downloads.songs).let { all ->
                // While songs are being chosen they keep their places, also when one finishes.
                val places = if (selecting && drawn == key) songs.withIndex().associate { it.value.id to it.index } else emptyMap()
                all.sortedBy { places[it.id] ?: -1 }.also { now ->
                    if (drawn != key) return@also
                    val before = songs.withIndex().associate { it.value.id to it.index }
                    now.forEachIndexed { at, song -> if (before[song.id] != at) moved[song.id] = android.os.SystemClock.uptimeMillis() }
                }
            }
            LIKED -> Store.liked
            RECENT -> Store.recent
            MOST -> Store.most
            else -> list?.songs ?: row!!
        }
        if (selecting) { chosen = chosen.intersect(songs.map { it.id }.toSet()); if (songs.isEmpty()) selecting = false }
        title = name
        drawn = key
        // While songs are being chosen each row says itself what it is, as they no longer stand in parts.
        parts = if (key == DOWNLOADS && !selecting && Downloads.waiting.isNotEmpty()) songs.map(::part) else emptyList()
        drawHeader()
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
        // The rows are made again only when something in them changed.
        val now = listOf(key, songs, main.playingId, canOrder, System.identityHashCode(Downloads.songs), if (key == MOST) songs.map(Store::plays) else null)
        if (key == DOWNLOADS || selecting || now != rowsDrawn) adapter.notifyDataSetChanged()
        rowsDrawn = if (key == DOWNLOADS || selecting) null else now
    }
    private var rowsDrawn: List<Any?>? = null

    /** The line above the songs: the name and buttons of the list, or what can be done with the chosen songs. */
    private fun drawHeader() {
        val key = shown
        val list = playlist()
        view<ImageView>(R.id.closeCollection).apply {
            setImageResource(if (selecting) R.drawable.ic_close else R.drawable.ic_back)
            contentDescription = if (selecting) "Stop selecting" else if (main.beforeQueue != null) "Back to the player" else if (main.isHome) "Back to Home" else "Back to Library"
        }
        view<TextView>(R.id.collectionName).text = if (selecting) "${chosen.size} selected" else title
        view<TextView>(R.id.collectionSize).text = when {
            selecting -> "Hold a song and drag to select more"
            key == QUEUE -> "${count(songs)} next" + (if (Party.isGuest) ", chosen by ${Party.hostName}" else ", drag to change the order")
            key == DOWNLOADS -> downloadsSize()
            else -> count(songs)
        }
        view<View>(R.id.collectionPlay).visibility = if (songs.isEmpty() || key == QUEUE || selecting) View.GONE else View.VISIBLE
        view<View>(R.id.collectionDownload).visibility = if (key == DOWNLOADS || key == QUEUE || songs.all { Downloads.has(it) || Downloads.isWaiting(it) }) View.GONE else View.VISIBLE
        view<ImageView>(R.id.collectionMore).apply {
            visibility = if (list != null || key == QUEUE && songs.isNotEmpty() && !Party.isGuest || key == DOWNLOADS && songs.isNotEmpty() && !selecting) View.VISIBLE else View.GONE
            setImageResource(when (key) { QUEUE -> R.drawable.ic_remove; DOWNLOADS -> R.drawable.ic_select; else -> R.drawable.ic_more })
            contentDescription = when (key) { QUEUE -> "Clear the queue"; DOWNLOADS -> "Select songs"; else -> "Playlist options" }
        }
        drawNow()
        view<View>(R.id.selectBar).visibility = if (selecting) View.VISIBLE else View.GONE
        view<View>(R.id.selectAll).isEnabled = chosen.size < songs.size
        for (id in listOf(R.id.selectNone, R.id.selectDelete)) view<View>(id).isEnabled = chosen.isNotEmpty()
        if (selecting) {
            val coming = songs.filter { it.id in chosen && Downloads.isWaiting(it) }
            view<TextView>(R.id.selectPause).apply {
                visibility = if (coming.isEmpty()) View.GONE else View.VISIBLE
                text = if (coming.all { Downloads.isPaused(it) }) "Continue" else "Pause"
            }
            view<TextView>(R.id.selectDelete).text = if (coming.isNotEmpty() && coming.size == chosen.size) "Cancel" else "Delete"
        }
    }

    private fun count(songs: List<Song>) = if (songs.size == 1) "1 song" else "${songs.size} songs"
    private fun downloadsSize() = count(Downloads.songs) + ", ${Downloads.size() / 1_000_000} MB" + if (Downloads.waiting.isEmpty()) "" else ", ${Downloads.waiting.size} on the way"

    private fun drawEntries() {
        val icons = mapOf(QUEUE to R.drawable.ic_queue, DOWNLOADS to R.drawable.ic_download, LIKED to R.drawable.ic_heart, RECENT to R.drawable.ic_history, MOST to R.drawable.ic_most, MOOD to R.drawable.ic_mood, PARTY to R.drawable.ic_party, ABOUT to R.drawable.ic_logo, HELP to R.drawable.ic_help, STORAGE to R.drawable.ic_storage, ACCOUNT to R.drawable.ic_person)
        val lists = Store.playlists
        val entries = listOf(
            if (DriveBackup.isOn) Triple(ACCOUNT, DriveBackup.account.ifEmpty { "Google account" }, main.signIn.state()) else Triple(ACCOUNT, "Guest", "Sign in to sync your data"),
            Triple(QUEUE, "Queue", count(main.queue()) + " next"), Triple(DOWNLOADS, "Downloads", downloadsSize()), Triple(LIKED, "Liked songs", count(Store.liked)),
            Triple(PARTY, "Party mode", Party.words().ifEmpty { "Play the same music on up to ${Party.MOST} more phones" }),
            Triple(MOOD, "My mood", (Mood.now()?.let { "${it.title} right now" } ?: "Your moods and weekly report")), Triple(RECENT, "Recently played", count(Store.recent)), Triple(MOST, "Most played", count(Store.most))
        ) + lists.map { Triple(it.id, it.name, count(it.songs) + (it.songs.firstOrNull()?.let { song -> ", ${song.title}" } ?: "")) } + Triple(STORAGE, "Storage", Storage.words(main)) + Triple(HELP, "Help", "The tour, and answers to questions") + Triple(ABOUT, "About", Updates.words() ?: "Updates, code, bugs and support")
        Storage.measure(main) { if (main.isLibrary && opened == null) draw() }
        val place = view<LinearLayout>(R.id.entries)
        if (entries == entriesShown) return
        entriesShown = entries
        place.removeAllViews()
        val byKey = entries.associateBy { it.first }
        fun dp(size: Int) = (size * main.resources.displayMetrics.density).toInt()

        fun fill(into: View, entry: Triple<String, String, String>): View {
            val (key, name, about) = entry
            into.tag = key // the tour finds the row by this
            into.findViewById<TextView>(R.id.name).text = name
            into.findViewById<TextView>(R.id.by).apply { text = about; setTextColor(main.getColor(if (key == STORAGE && Storage.last?.isHigh == true) R.color.accent_red else R.color.dim)) }
            val art = into.findViewById<ImageView>(R.id.art)
            val first = lists.firstOrNull { it.id == key }?.songs?.firstOrNull()
            if (first != null) { art.clipToOutline = true; art.scaleType = ImageView.ScaleType.CENTER_CROP; main.showCover(art, first, 160) }
            else { art.setImageResource(icons[key] ?: R.drawable.ic_list); art.setColorFilter(main.accent()); art.background = GlassDrawable(main, 16 * main.resources.displayMetrics.density, R.color.field) }
            into.setOnClickListener { Haptics.play(Haptics.Kind.TAP); if (key == MOOD) main.mood.open(true) else if (key == PARTY) main.party.open() else if (key == HELP) HelpPage.open(main) else if (key == ABOUT) AboutPage.open(main) else if (key == STORAGE) Storage.open(main) else if (key == ACCOUNT) main.signIn.touched() else open(key) }
            return into
        }

        /** Every row stands in its own box of glass. */
        fun panel(rows: List<Triple<String, String, String>>) {
            for (entry in rows) {
                // The same blurring glass as the small player, over the waves behind.
                val box = FrameLayout(main).apply {
                    clipToOutline = true
                    outlineProvider = object : android.view.ViewOutlineProvider() {
                        override fun getOutline(view: View, outline: android.graphics.Outline) = outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
                    }
                }
                box.addView(FrostedView(main).apply { still = main.findViewById(R.id.waves) }, FrameLayout.LayoutParams(-1, -1))
                box.addView(fill(main.layoutInflater.inflate(R.layout.entry, box, false), entry), FrameLayout.LayoutParams(-1, -1))
                place.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(72)).apply { setMargins(dp(5), dp(4), dp(5), dp(4)) })
            }
        }
        /** The heading of a section, with a button at its right when it has one. */
        fun heading(words: String, button: View? = null) {
            val line = LinearLayout(main).apply { gravity = android.view.Gravity.CENTER_VERTICAL; minimumHeight = dp(60); setPadding(dp(10), dp(12), 0, 0) }
            line.addView(TextView(main).apply {
                text = words; textSize = 22f; typeface = android.graphics.Typeface.create("sans-serif-black", android.graphics.Typeface.BOLD); letterSpacing = -0.02f; setTextColor(main.getColor(R.color.text))
                androidx.core.view.ViewCompat.setAccessibilityHeading(this, true)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (button != null) line.addView(button, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(48)))
            place.addView(line)
        }

        heading("Account")
        panel(listOf(byKey.getValue(ACCOUNT)))
        heading("Your music")
        panel(listOf(LIKED, DOWNLOADS, RECENT, MOST).map { byKey.getValue(it) })
        heading("Listening")
        panel(listOf(PARTY, MOOD, QUEUE).map { byKey.getValue(it) })
        heading("Playlists", com.google.android.material.button.MaterialButton(main, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
            text = "New playlist"; setIconResource(R.drawable.ic_add); iconTint = textColors
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); askName("New playlist", "") { name -> open(Store.createPlaylist(name).id) } }
        })
        if (lists.isEmpty()) place.addView(TextView(main).apply { text = "No playlists yet. Touch “New playlist” to make one."; textSize = 14f; setTextColor(main.getColor(R.color.dim)); setPadding(dp(10), dp(4), dp(10), 0) })
        else panel(lists.map { byKey.getValue(it.id) })
        heading("App")
        panel(listOf(STORAGE, HELP, ABOUT).map { byKey.getValue(it) })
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
        const val HELP = "@help"
        const val STORAGE = "@storage"
        const val ACCOUNT = "@account"
        var category: Pair<String, String>? = null // the Home row that is open: its key and title
        var opened: String? = null // kept when Android redraws the screen for a new theme
    }
}

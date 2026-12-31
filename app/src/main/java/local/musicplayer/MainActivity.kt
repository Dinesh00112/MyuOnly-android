package local.musicplayer

import android.animation.ValueAnimator
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.RenderEffect
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.TransitionDrawable
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.util.LruCache
import android.view.KeyEvent
import android.view.PixelCopy
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.ImageView
import androidx.core.animation.doOnEnd
import kotlin.math.abs
import android.view.MotionEvent
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.media3.common.PlaybackException
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.chip.Chip
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.common.util.concurrent.ListenableFuture
import okhttp3.Request
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

private data class Sizes(val group: Int, val names: List<String>, val now: Int, val keep: (Int) -> Unit)

class MainActivity : AppCompatActivity() {
    enum class Page { HOME, SEARCH, PLAYLIST }

    val lookups = pool()
    private val pictures = pool()

    /**
     * Four workers that drop what arrives after the screen is gone. Something that finishes late, such as the measuring of
     * storage, may still draw a page and ask for its pictures, and that used to stop the app.
     */
    private fun pool() = ThreadPoolExecutor(4, 4, 0, TimeUnit.MILLISECONDS, LinkedBlockingQueue<Runnable>(), ThreadPoolExecutor.DiscardPolicy())
    private val covers = object : LruCache<String, Bitmap>(minOf(Runtime.getRuntime().maxMemory() / 8 / 1024, if (Phone.light) 8_000 else 24_000).toInt()) { override fun sizeOf(url: String, picture: Bitmap) = picture.byteCount / 1024 }
    private val prefs by lazy { getSharedPreferences("playlist", MODE_PRIVATE) }
    private var connecting: ListenableFuture<MediaController>? = null
    private var player: MediaController? = null

    private var page = Page.HOME
    val isHome get() = page == Page.HOME
    val isLibrary get() = page == Page.PLAYLIST
    private var playerOpen = false
    private var settingsOpen = false
    private var seeking = false
    private var lastTick = 0
    private lateinit var setup: SetupPage
    val signIn = SignInPage(this)
    private val searchStart = SearchStart(this)
    fun topArtists() = searchStart.topArtists()
    /** Whether the first questions cover the app. */
    private val tour = Tour(this)
    private val asking get() = tour.isOpen || ::setup.isInitialized && (setup.isOpen || signIn.isOpen)
    private val names by lazy { Names(this) }
    private lateinit var library: LibraryPage
    private var albums = listOf<Album>() // every film with the searched name
    private var album: Album? = null // the picked one, shown above the other results
    private var others = listOf<Song>()
    private var results = listOf<Song>() // the album's songs, then the others
    private var more: More? = null
    private var loadingMore = false
    private var moreFailed = false
    private var suggestions = listOf<String>()
    private var suggesting = false
    private var note = "Find any song, artist or film."
    private var lastSearch = ""
    private var searchNumber = 0
    private var suggestNumber = 0
    private var shelves = HashMap<String, Shelf>() // home rows already loaded, by search words
    private var rowsShown = FIRST_ROWS // more home rows are added while scrolling down
    private var shelvesFailed = false
    private var taste = Taste.now()

    private var lyricsOn = false
    private var lyricsFor: String? = null // the song whose lyrics are on screen
    private var lines = listOf<Line>()
    private var lineNow = -1
    private var lyricsTouched = 0L
    private var shownOn: Boolean? = null
    private var drawnLists: List<Any?>? = null
    private var shownCover: String? = null

    private val tabs by lazy { findViewById<BottomNavigationView>(R.id.tabs) }
    private val rail by lazy { findViewById<com.google.android.material.navigationrail.NavigationRailView>(R.id.rail) }
    private var sideBars = 0
    private var typing = false
    private val hud by lazy { Hud(this) }
    private val calm by lazy { Calm(this) }

    /** Arranges the screen for its size: phones, foldables, tablets, and phones on their side. */
    private fun fit() {
        val root = findViewById<View>(R.id.root)
        val width = root.width - sideBars
        val height = root.height
        if (width <= 0 || height <= 0) return
        val wide = width >= dp(600)
        rail.visibility = if (wide) View.VISIBLE else View.GONE
        tabs.visibility = if (wide || typing) View.GONE else View.VISIBLE
        findViewById<View>(R.id.tabGlass).visibility = tabs.visibility

        fun side(space: Int, widest: Int) = ((space - dp(widest)) / 2).coerceAtLeast(0)
        fun View.sides(margin: Int) {
            val place = layoutParams as ViewGroup.MarginLayoutParams
            if (place.leftMargin != margin || place.rightMargin != margin) { place.leftMargin = margin; place.rightMargin = margin; layoutParams = place }
        }
        val area = if (wide) width - dp(80) else width // long lines are hard to read, so lists keep to the middle
        for (id in listOf(R.id.searchPage, R.id.playlistPage, R.id.collection)) findViewById<View>(id).sides(side(area, 840))
        findViewById<View>(R.id.mini).sides(maxOf(dp(16), side(area, 720)))
        findViewById<View>(R.id.tabGlass).sides(maxOf(dp(16), side(area, 232))) // the tabs are a small dock of their own in the middle
        for (id in listOf(R.id.settingsBody, R.id.setupScroll, R.id.signInScroll, R.id.moodBody)) findViewById<View>(id).sides(side(width, 640))

        // The cover stands beside the buttons when there is more room at the sides than above.
        val beside = width > height && (wide || height < dp(480))
        val body = findViewById<LinearLayout>(R.id.fullBody)
        val picture = findViewById<View>(R.id.fullPicture)
        val words = findViewById<View>(R.id.fullWords)
        val all = ViewGroup.LayoutParams.MATCH_PARENT
        body.orientation = if (beside) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        picture.layoutParams = if (beside) LinearLayout.LayoutParams(0, all, 1f) else LinearLayout.LayoutParams(all, 0, 1f)
        words.layoutParams = if (beside) LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(40) } else LinearLayout.LayoutParams(all, ViewGroup.LayoutParams.WRAP_CONTENT)
        val edge = maxOf(dp(8), side(width, if (beside) 1100 else 560))
        findViewById<View>(R.id.fullInner).updatePadding(left = edge, right = edge)
        showHud()
    }

    private fun showHud() {
        if (player == null) return // still connecting
        val root = findViewById<View>(R.id.root)
        val busy = typing || settingsOpen || mood.isOpen || asking
        hud.update(prefs.getBoolean("hud", true) && player?.currentMediaItem != null, root.width > root.height, busy, playerOpen)
        full.keepScreenOn = hud.isOpen && player?.isOn() == true // a paused song lets the phone sleep
        showBars()
    }

    /** The phone's own bars leave for the full screen, and for the player of a phone on its side. */
    private fun showBars() {
        val hide = hud.isOpen || calm.isOpen
        if (hide == barsHidden) return
        barsHidden = hide
        WindowCompat.getInsetsController(window, full).run {
            systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (hide) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
    }
    private var barsHidden = false
    private val query by lazy { findViewById<EditText>(R.id.query) }
    private val seek by lazy { findViewById<WaveSeek>(R.id.seek) }
    private val full by lazy { findViewById<SwipeLayout>(R.id.full) }

    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(Phone.sized(base))

    override fun onCreate(state: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(state)
        Accent.entries.getOrNull(prefs.getInt("accent", 0))?.takeIf { it.style != 0 }?.let {
            // Putting the colour in also lays Material's own colours over the theme, so the app's theme goes back on top.
            if (it == Accent.Custom) { applyOwnColour(this, ownColour); theme.applyStyle(R.style.Base, true) }
            theme.applyStyle(it.style, true)
        }
        // After the colours, which may lay the base theme over again.
        listOf(R.style.Corners_Square, R.style.Corners_Soft).getOrNull(Phone.corners)?.let { theme.applyStyle(it, true) }
        Phone.renew(window)
        setContentView(R.layout.main)
        sizeBars()
        tabs.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> centreTabs() }
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val keyboard = insets.getInsets(WindowInsetsCompat.Type.ime())
            findViewById<View>(R.id.content).setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, keyboard.bottom))
            for (id in listOf(R.id.settings, R.id.mood)) findViewById<View>(id).setPadding(bars.left, bars.top, bars.right, bars.bottom)
            findViewById<View>(R.id.signIn).setPadding(bars.left, bars.top, bars.right, bars.bottom)
            findViewById<View>(R.id.setup).setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, keyboard.bottom))
            // The player is a card that floats clear of every edge.
            (full.layoutParams as ViewGroup.MarginLayoutParams).setMargins(bars.left + dp(16), bars.top + dp(28), bars.right + dp(16), bars.bottom + dp(12))
            full.requestLayout()
            findViewById<View>(R.id.fullInner).updatePadding(top = 0, bottom = dp(8))
            sideBars = bars.left + bars.right
            typing = insets.isVisible(WindowInsetsCompat.Type.ime())
            fit()
            WindowInsetsCompat.CONSUMED
        }
        // Also called when a foldable opens, a tablet turns, or the app shares the screen with another.
        findViewById<View>(R.id.root).addOnLayoutChangeListener { view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) view.post { fit(); if (page == Page.HOME && oldRight > 0) drawHome() }
        }
        // The small player and the tabs float over the lists, so their ends can be scrolled clear of them.
        findViewById<View>(R.id.dock).addOnLayoutChangeListener { view, _, top, _, bottom, _, oldTop, _, oldBottom ->
            // Not while the small player is folding away: the lists would move under the finger.
            if (bottom - top != oldBottom - oldTop && !folds && folded < 0.01f) view.post { roomBelow(view.height) }
        }
        onBackPressedDispatcher.addCallback(this, back)
        // The tops of Search and of a list of songs are glass too: what scrolls begins below them and runs under them.
        for (id in listOf(R.id.frost, R.id.tabFrost, R.id.searchFrost, R.id.collectionFrost, R.id.libraryFrost)) findViewById<FrostedView>(id).waves = findViewById(R.id.waves)
        fun under(top: Int, frost: Int, behind: Int, then: (Int) -> Unit) {
            findViewById<FrostedView>(frost).behind = findViewById(behind)
            findViewById<View>(top).addOnLayoutChangeListener { view, _, _, _, bottom, _, _, _, oldBottom ->
                if (bottom != oldBottom) view.post { then(bottom + (view.parent as View).top) }
            }
        }
        under(R.id.searchTop, R.id.searchFrost, R.id.searchReload) { room ->
            for (id in listOf(R.id.results, R.id.searchStart, R.id.suggestions, R.id.note)) findViewById<View>(id).updatePadding(top = room + if (id == R.id.note) dp(20) else 0)
            findViewById<SwipeRefreshLayout>(R.id.searchReload).setProgressViewOffset(false, room - dp(48), room + dp(16))
        }
        under(R.id.libraryTop, R.id.libraryFrost, R.id.libraryUnder) { room -> findViewById<View>(R.id.library).updatePadding(top = room) }
        under(R.id.collectionTop, R.id.collectionFrost, R.id.songsUnder) { room ->
            findViewById<View>(R.id.songs).updatePadding(top = room)
            findViewById<View>(R.id.empty).updatePadding(top = room + dp(20))
        }
        findViewById<View>(R.id.query).background = GlassDrawable(this, tone = R.color.field)
        glassSettings()
        for (id in listOf(R.id.downloadsNow, R.id.storagePanel, R.id.storageList)) findViewById<View>(id)?.background = GlassDrawable(this, 24 * resources.displayMetrics.density, R.color.field)
        // The player too: its words and buttons lie on a pane of glass over the blurred cover, and the cover has the same shine.
        val dot = resources.displayMetrics.density
        // The card is the same glass as the small player: what lies behind it, blurred and bent along the rim.
        findViewById<FrostedView>(R.id.fullFrost).let {
            it.behind = findViewById(R.id.content)
            it.waves = findViewById(R.id.waves)
            it.lifted = { full.translationY } // taken as for the open card, so that moving it costs no new blur
            it.once = true
            it.softest = 9f
            it.clear = true
            it.prism = 14f
        }
        findViewById<View>(R.id.play).background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0), null,
            android.graphics.drawable.GradientDrawable().apply { setColor(-1); cornerRadius = 44 * dot * Glass.round })
        findViewById<View>(R.id.fullDim).setOnClickListener { openPlayer(false) }
        findViewById<View>(R.id.fullArt).foreground = GlassDrawable(this, 16 * dot, android.R.color.transparent)
        for (id in listOf(R.id.miniArt, R.id.fullArt, R.id.calmArt)) findViewById<View>(id).clipToOutline = true

        tabs.isItemActiveIndicatorEnabled = false // the bubble of jelly marks the tab instead
        tabs.setOnItemSelectedListener { item ->
            findViewById<JellyBar>(R.id.tabGlass).sync()
            val next = when (item.itemId) { R.id.tabHome -> Page.HOME; R.id.tabSearch -> Page.SEARCH; else -> Page.PLAYLIST }
            rail.menu.findItem(item.itemId).isChecked = true
            if (next != page) { LibraryPage.category = null; beforeQueue = null; if (started) Haptics.play(Haptics.Kind.TABS); open(next) }
            true
        }
        tabs.setOnItemReselectedListener { if (page == Page.SEARCH) typeSearch() else library.open(null) }
        rail.setOnItemSelectedListener { item -> if (tabs.selectedItemId != item.itemId) tabs.selectedItemId = item.itemId; true }
        rail.setOnItemReselectedListener { if (page == Page.SEARCH) typeSearch() else library.open(null) }
        library = LibraryPage(this)
        click(R.id.openSettings) { openSettings(true) }
        click(R.id.listen) { if (query.text.isEmpty()) listen() else clearSearch() }
        click(R.id.openQueue) { openQueue() }
        Downloads.changed = downloadsChanged
        Downloads.progress = { library.progress() }
        Party.changed = { draw(); party.draw() }
        Party.problem = { say(it, long = true) }
        Downloads.problem = { say(it, long = true) }
        click(R.id.mini) { openPlayer(true) }
        for (id in listOf(R.id.miniLike, R.id.fullLike)) click(id) {
            val song = player?.currentMediaItem?.toSong() ?: return@click
            Store.like(song, !Store.isLiked(song))
            draw()
            Motion.pop(findViewById(id), 0.6f)
        }
        click(R.id.close) { openPlayer(false) }
        val words = findViewById<View>(R.id.miniArt).parent as ViewGroup
        swipeSongs(findViewById(R.id.mini), listOf(words.getChildAt(0), words.getChildAt(1)))
        swipeSongs(findViewById(R.id.fullArt), listOf(findViewById(R.id.fullArt)))
        click(R.id.fullMore) { player?.currentMediaItem?.let { showOptions(it.toSong(), inPlayer = true) } }
        for (id in listOf(R.id.openParty, R.id.partyNote)) click(id) { party.open() }
        click(R.id.prev) { if (!led()) player?.run { seekToPreviousMediaItem(); begin() } }
        for (id in listOf(R.id.next, R.id.miniNext)) click(id) { if (!led()) player?.run { seekToNextMediaItem(); begin() } }
        for (id in listOf(R.id.play, R.id.miniPlay)) click(id) {
            player?.run { if (isOn()) pause() else { if (playbackState == Player.STATE_ENDED) seekToDefaultPosition(); begin() } }
        }
        click(R.id.openCalm) { openCalm(true) }
        click(R.id.shuffle) { shuffle(!shuffled); draw() }
        click(R.id.repeat) {
            if (led()) return@click
            player?.run {
                repeatMode = when (repeatMode) { Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL; Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE; else -> Player.REPEAT_MODE_OFF }
                say(when (repeatMode) { Player.REPEAT_MODE_ALL -> "Repeating all songs in the list"; Player.REPEAT_MODE_ONE -> "Repeating this song"; else -> "Repeat is off" })
                draw()
            }
        }
        click(R.id.timer) { chooseTimer() }
        lyricsOn = prefs.getBoolean("lyrics", false)
        setUpSwipes()
        findViewById<View>(R.id.lyrics).setOnTouchListener { _, _ -> lyricsTouched = System.currentTimeMillis(); false }
        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                if (fromUser) { text(R.id.at, clock(value.toLong())); if (value / 10 != lastTick) { lastTick = value / 10; Haptics.play(Haptics.Kind.SEEK) } }
            }
            override fun onStartTrackingTouch(bar: SeekBar) { seeking = true }
            override fun onStopTrackingTouch(bar: SeekBar) { seeking = false; if (led()) position() else player?.seekTo(bar.progress * 1000L) }
        })

        query.setOnEditorActionListener { _, action, event ->
            if (action == EditorInfo.IME_ACTION_SEARCH || event?.action == KeyEvent.ACTION_DOWN) search(query.text.toString())
            true
        }
        query.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                query.removeCallbacks(askSuggestions)
                findViewById<ImageButton>(R.id.listen).run {
                    setImageResource(if (query.text.isEmpty()) R.drawable.ic_mic else R.drawable.ic_close)
                    contentDescription = if (query.text.isEmpty()) "Find a song by listening" else "Clear the search"
                }
                if (query.hasFocus()) query.postDelayed(askSuggestions, 150)
            }
        })
        findViewById<ListView>(R.id.suggestions).apply {
            adapter = suggestionAdapter
            setOnItemClickListener { _, _, index, _ -> search(suggestions[index]) }
        }
        findViewById<ListView>(R.id.results).apply {
            addHeaderView(layoutInflater.inflate(R.layout.album, this, false), null, true) // selectable, or the list would open below it
            addFooterView(layoutInflater.inflate(R.layout.more, this, false).also { it.findViewById<ProgressBar>(R.id.moreSpinner).indeterminateDrawable = LiquidDrawable(themed(R.attr.shineFrom), themed(R.attr.shineTo)) }, null, false)
            adapter = resultAdapter
            setOnItemClickListener { _, _, index, _ -> results.getOrNull(index - headerViewsCount)?.let { Haptics.play(Haptics.Kind.TAP); playNow(it) } }
            setOnScrollListener(object : android.widget.AbsListView.OnScrollListener {
                override fun onScrollStateChanged(list: android.widget.AbsListView, state: Int) {}
                override fun onScroll(list: android.widget.AbsListView, first: Int, visible: Int, total: Int) {
                    if (visible > 0 && first + visible >= total - 5) loadMore()
                }
            })
        }
        for (id in listOf(R.id.frost, R.id.tabFrost)) findViewById<FrostedView>(id).behind = findViewById(R.id.under)
        click(R.id.moreFailed) { moreFailed = false; loadMore() }
        click(R.id.albumDownload) { album?.let { download(it.songs) } }
        click(R.id.albumPlay) { album?.let { playAll(it.songs) } }
        findViewById<View>(R.id.albumArt).clipToOutline = true
        (findViewById<View>(R.id.home).parent as View).setOnScrollChangeListener { _, _, _, _, _ -> addHomeRows(); placeCovers() }
        if (!started) showSplash()
        started = true
        YouTube.songsPausedUntil = shelfStore.getLong("paused until", 0)
        startScreen()
        showAmbient()
        readBeat()
        setUpReload()
        findViewById<View>(R.id.root).post { Edges.soften(findViewById<View>(R.id.root)) }
        setup = SetupPage(this, names) {
            shelves.keys.removeAll { it.startsWith("@") }
            shelfStore.edit().apply { for (key in shelfStore.all.keys) if (key.startsWith("@")) remove(key) }.apply()
            rowsShown = FIRST_ROWS
            openSettings(false)
            show(Page.HOME)
            drawHome()
            welcome()
        }
        isNew = !Store.isSetUp
        signIn.start()
        if (!Store.isSetUp && !asking) { if (DriveBackup.isOn) setup.open() else signIn.open() } // the questions come after the login page, unless a backup answers them
        else if (!prefs.getBoolean("notices asked", false)) { prefs.edit().putBoolean("notices asked", true).apply(); askForNotices() }
        val old = kept
        kept = null
        if (old == null) open(Page.HOME) else {
            albums = old.albums
            album = old.album
            others = old.others
            results = old.results
            more = old.more
            rowsShown = old.rowsShown
            lastSearch = old.lastSearch
            note = old.note
            shelves = old.shelves
            open(old.page)
            show(old.page)
            if (old.settings) openSettings(true, animate = false)
            old.picture?.let { picture ->
                RevealView(this, picture, old.x, old.y).let {
                    findViewById<ViewGroup>(R.id.root).addView(it, ViewGroup.LayoutParams(-1, -1))
                    it.post { it.start() }
                }
            }
        }
        drawLyrics(false)
        if (state == null) follow(intent)
    }

    fun redraw() { draw(); AboutPage.draw() }

    override fun onStart() {
        super.onStart()
        Updates.screen = this
        Updates.seen(this)
        // Boxes about an update wait for the opening to end. The tour is only for someone who has neither finished nor skipped it.
        val tell = { if (!asking) News.look(this) { if (Store.isSetUp && !Store.toured) tour.open { Updates.look(this) } else Updates.look(this) } }
        if (opening?.isRunning == true) afterOpening = tell else tell()
        val future = MediaController.Builder(this, SessionToken(this, ComponentName(this, PlaybackService::class.java))).buildAsync()
        connecting = future
        future.addListener({
            if (connecting === future) player = runCatching { future.get() }.getOrNull()?.also { it.addListener(listener) }
            draw()
            tick()
        }, mainExecutor)
        if (started) findViewById<View>(R.id.pages).let { Liquid.ripple(it) }
        if (page == Page.HOME) drawHome(again = false)
        placeCovers()
        Downloads.resume(this)
        DriveBackup.changed = { signIn.draw(); if (isLibrary && LibraryPage.opened == null) library.draw() }
        signIn.draw()
        DriveBackup.sync(this) { if (page == Page.HOME && !asking) drawHome(again = false) }
    }

    private var isNew = false // the first questions were not answered yet when the app was opened

    /** After the first questions: the tour, and then the one thing Android has to ask. */
    private fun welcome() {
        fun ask() { if (!prefs.getBoolean("notices asked", false)) { prefs.edit().putBoolean("notices asked", true).apply(); askForNotices() } }
        if (!isNew) return ask()
        isNew = false
        if (Store.toured) ask() else tour.open { ask() }
    }

    /** Signing in was skipped, or done, which may have brought back songs and answers. */
    fun signInDone(restored: Boolean = false) {
        if (!Store.isSetUp) return setup.open()
        if (restored) shelves.keys.removeAll { it.startsWith("@") }
        draw()
        if (page == Page.HOME) drawHome()
        if (isNew) welcome()
    }

    override fun onStop() {
        DriveBackup.changed = {}
        if (Updates.screen === this) Updates.screen = null
        // The home screen icon changes once the app is out of sight, as some phones close an app whose icon changes while it is open.
        if (!isChangingConfigurations) AppIcon.show(this, AppIcon.nearest(Accent.entries.getOrNull(prefs.getInt("accent", 0)) ?: Accent.Brand, ownColour))
        shelfStore.edit().putLong("paused until", YouTube.songsPausedUntil).apply()
        seek.removeCallbacks(ticker)
        seek.removeCallbacks(beat)
        Beat.watched = false
        connecting?.let { MediaController.releaseFuture(it) }
        connecting = null
        player = null
        super.onStop()
    }

    /** Out of sight, the app keeps only the pictures it would show at once. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN) { covers.evictAll(); placeCovers(0) } else if (level >= TRIM_MEMORY_RUNNING_LOW) covers.trimToSize(covers.maxSize() / 4)
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        if (isChangingConfigurations) kept = Kept(page, albums, album, others, results, more, rowsShown, lastSearch, note, shelves, settingsOpen, picture, revealX, revealY)
    }

    override fun onDestroy() {
        // When the app is opened again from another icon, the new screen is there before the old one ends, and has to keep its updates.
        if (!isChangingConfigurations && Downloads.changed === downloadsChanged) { Downloads.changed = {}; Downloads.progress = {}; Party.changed = null; Party.problem = null }
        opening?.cancel()
        News.leave(this)
        lookups.shutdownNow()
        pictures.shutdownNow()
        super.onDestroy()
    }

    private val downloadsChanged: () -> Unit = { draw() }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = draw()
        override fun onPlayerError(error: PlaybackException) {
            val reason = generateSequence<Throwable>(error) { it.cause }.last().message ?: error.errorCodeName
            say("Could not play this song: $reason", long = true)
        }
    }

    // The loading screen, shown once when the app starts

    private fun showSplash() {
        if (!ValueAnimator.areAnimatorsEnabled()) return
        val splash = findViewById<View>(R.id.splash)
        val logo = findViewById<LogoView>(R.id.splashLogo)
        val ends = (Accent.entries.getOrNull(prefs.getInt("accent", 0)) ?: Accent.Brand).ends(ownColour)
        val echoes = findViewById<EchoView>(R.id.splashEchoes)
        val app = findViewById<View>(R.id.content)
        val short = Phone.light
        logo.plain = short
        echoes.visibility = if (short) View.GONE else View.VISIBLE
        for (layer in listOf(logo, echoes)) { layer.first = ends.first; layer.last = ends.second }
        splash.visibility = View.VISIBLE
        WindowCompat.getInsetsController(window, splash).run { isAppearanceLightStatusBars = false; isAppearanceLightNavigationBars = false }
        val from = if (short) Opening.SHORT_FROM else 0f
        val to = if (short) Opening.HOLD + 0.2f else Opening.END
        val leave = to - 0.25f
        var frames = 0
        var slow = 0
        var t = from
        var skipped = false
        // It keeps its own time: it lasts as long on phones set to faster animations, and a slow start of the app does not swallow its beginning.
        val film = android.animation.TimeAnimator()
        film.setTimeListener { _, _, passed ->
            // A phone that cannot keep up does without the blur and the echoes. The first frames are slow on every phone.
            if (++frames > 6 && passed > 40 && ++slow == 6) { logo.plain = true; echoes.visibility = View.GONE }
            t = if (skipped && t < leave) leave else t + passed.coerceAtMost(50) / 1000f
            logo.seconds = t
            logo.focus()
            if (echoes.visibility == View.VISIBLE) echoes.seconds = t
            val gone = Opening.part(t, leave, to)
            splash.alpha = 1 - gone
            if (!short) (1.08f - 0.08f * Opening.out(gone)).let { size -> app.scaleX = size; app.scaleY = size } // the app comes nearer too
            if (t < to) return@setTimeListener
            film.end()
            app.scaleX = 1f
            app.scaleY = 1f
            splash.visibility = View.GONE
            WindowCompat.getInsetsController(window, splash).run { isAppearanceLightStatusBars = !isNight; isAppearanceLightNavigationBars = !isNight }
            afterOpening?.invoke()
            afterOpening = null
        }
        opening = film
        splash.setOnClickListener { skipped = true }
        film.start()
    }
    private var opening: android.animation.Animator? = null
    private var afterOpening: (() -> Unit)? = null

    private val isNight get() = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES

    // Playing

    private fun Player.begin() { prepare(); play() }
    private fun Player.isOn() = playWhenReady && playbackState != Player.STATE_IDLE && playbackState != Player.STATE_ENDED

    private fun Player.upcoming() = (currentMediaItemIndex + 1 until mediaItemCount).map { getMediaItemAt(it).toSong() }
    fun queue() = player?.upcoming().orEmpty()

    val party = PartyPage(this) // made at once, as Android wants to know early who gets the scanned code
    fun registerScanner(found: (String?) -> Unit) = registerForActivityResult(com.journeyapps.barcodescanner.ScanContract()) { found(it.contents) }
    /** In a party of another phone, that phone chooses the songs. Says so when the person tries to. */
    private fun led(): Boolean = Party.isGuest.also { if (it) say("${Party.hostName} chooses the songs. Leave the party to play your own.") }

    /** A song from the film shown in the search brings the rest of its album: onwards from it, then the ones before it. */
    fun playNow(song: Song) {
        val film = album?.songs.orEmpty()
        val at = if (page == Page.SEARCH) film.indexOfFirst { it.id == song.id } else -1
        if (at < 0) playAll(listOf(song)) else playAll(film.drop(at) + film.take(at), 0)
    }

    /** Plays these songs from [start] on, or from any song when shuffling and no start is given. What was coming next is replaced, except songs the person queued. */
    fun playAll(songs: List<Song>, start: Int = -1) {
        if (songs.isEmpty() || led()) return
        if (!shuffled) return playInOrder(songs, start.coerceAtLeast(0))
        val first = if (start < 0) songs.indices.random() else start
        val rest = songs.drop(first + 1) + songs.take(first)
        keepOrder(rest)
        playInOrder(listOf(songs[first]) + rest.shuffled(), 0)
    }

    // Shuffle mixes what comes next, so the queue always shows the true order. The old order is kept for when it is turned off.

    private val shuffled get() = prefs.getBoolean("shuffle", false)
    private fun keepOrder(songs: List<Song>) = prefs.edit().putString("order", songs.joinToString(" ") { it.id }).apply()

    private fun shuffle(on: Boolean) {
        if (led()) return
        prefs.edit().putBoolean("shuffle", on).apply()
        say(if (on) "Shuffle is on" else "Shuffle is off")
        player?.run {
            val (queued, rest) = upcoming().partition { it.queued }
            if (rest.size < 2) return@run
            val next = if (on) { keepOrder(rest); rest.shuffled() } else {
                val order = prefs.getString("order", "")!!.split(" ").withIndex().associate { it.value to it.index }
                rest.sortedBy { order[it.id] ?: Int.MAX_VALUE }
            }
            removeMediaItems(currentMediaItemIndex + 1, mediaItemCount)
            addMediaItems((queued + next).map { it.toItem() })
        }
    }

    private fun chooseTimer() {
        val times = listOf(15, 30, 45, 60, 90, 120)
        fun name(minutes: Int) = if (minutes < 60) "$minutes minutes" else if (minutes % 60 == 0) "${minutes / 60} hour${if (minutes > 60) "s" else ""}" else "${minutes / 60} hour ${minutes % 60} minutes"
        val choices = times.map { name(it) to { SleepTimer.stopIn(it) } } + ("At the end of this song" to { SleepTimer.stopAtSongEnd() }) + ("Another time…" to { typeTimer() })
        question(this).setTitle(if (SleepTimer.isOn) SleepTimer.words() else "Stop the music after")
            .setItems(choices.map { it.first }.toTypedArray()) { _, i -> Haptics.play(Haptics.Kind.TAP); choices[i].second(); timerSet() }
            .apply { if (SleepTimer.isOn) setNeutralButton("Turn off timer") { _, _ -> SleepTimer.off(); timerSet() } }
            .setNegativeButton("Cancel", null).show()
    }

    private fun typeTimer() {
        val field = EditText(this).apply { hint = "Minutes"; inputType = android.text.InputType.TYPE_CLASS_NUMBER; filters = arrayOf(android.text.InputFilter.LengthFilter(3)) }
        val box = android.widget.FrameLayout(this).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(field) }
        val dialog = question(this).setTitle("Stop the music after").setView(box).setNegativeButton("Cancel", null)
            .setPositiveButton("Start") { _, _ -> field.text.toString().toIntOrNull()?.takeIf { it > 0 }?.let { SleepTimer.stopIn(it); timerSet() } }.create()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        field.requestFocus()
    }

    private fun timerSet() { if (SleepTimer.isOn) say(SleepTimer.words()); draw() }

    private fun playInOrder(songs: List<Song>, start: Int) {
        prefs.edit().putString("list start", songs[0].id).apply()
        player?.run {
            val queued = upcoming().filter { it.queued && it.id != songs[start].id }
            if (mediaItemCount > 0) removeMediaItems(currentMediaItemIndex + 1, mediaItemCount)
            val at = mediaItemCount
            val order = songs.take(start + 1).map { it.copy(queued = false) } + queued + songs.drop(start + 1).map { it.copy(queued = false) }
            addMediaItems(order.map { it.toItem() })
            seekToDefaultPosition(at + start)
            if (repeatMode == Player.REPEAT_MODE_ALL && at > 0) removeMediaItems(0, at) // only this list is repeated
            begin()
        }
    }

    // The queue. Places count from the song after the current one.

    fun playInQueue(place: Int) { if (!led()) player?.run { if (currentMediaItemIndex + 1 + place < mediaItemCount) { seekToDefaultPosition(currentMediaItemIndex + 1 + place); begin() } } }

    /** The queue may have moved on while the song was dragged, so the song is found again. */
    fun moveInQueue(song: Song, from: Int, to: Int) {
        if (led()) return
        player?.run {
            val first = currentMediaItemIndex + 1
            val now = queue().map { it.id }
            val place = if (now.getOrNull(from) == song.id) from else now.indexOf(song.id)
            if (place >= 0) moveMediaItem(first + place, first + to.coerceAtMost(now.size - 1))
        }
    }

    fun clearQueue() { if (!led()) player?.run { if (mediaItemCount > currentMediaItemIndex + 1) removeMediaItems(currentMediaItemIndex + 1, mediaItemCount) } }

    /** Queued songs come before the rest of the album or list that is playing. */
    private fun addToQueue(song: Song, first: Boolean) {
        if (led()) return
        player?.run {
            val item = song.copy(queued = true).toItem()
            if (mediaItemCount == 0) { addMediaItem(item); return@run say("Added to the queue") }
            queue().indexOfFirst { it.id == song.id }.let { if (it >= 0) removeMediaItem(currentMediaItemIndex + 1 + it) }
            val place = if (first) 0 else queue().takeWhile { it.queued }.size
            addMediaItem(currentMediaItemIndex + 1 + place, item)
            say(if (first) "Playing next" else "Added to the queue")
        }
    }

    fun download(songs: List<Song>) {
        val fresh = songs.filter { !Downloads.has(it) && !Downloads.isWaiting(it) }
        if (fresh.isEmpty()) return say("Already downloaded")
        askForNotices(forDownload = true)
        Downloads.add(this, fresh)
        say(if (fresh.size == 1) "Downloading. See Library, Downloads." else "Downloading ${fresh.size} songs${if (fresh.size > Downloads.AT_ONCE) ", ${Downloads.AT_ONCE} at a time" else ""}. See Library, Downloads.")
    }

    // The three-dot menu

    /** [inQueue] is the song's place when the menu is opened from the queue, and [inPlaylist] the playlist it is opened from. */
    fun showOptions(song: Song, inQueue: Int? = null, inPlaylist: String? = null, inPlayer: Boolean = false) {
        lateinit var sheet: android.app.Dialog
        val view = layoutInflater.inflate(R.layout.sheet, null)
        view.findViewById<TextView>(R.id.name).text = song.title
        view.findViewById<TextView>(R.id.by).text = "${song.channel}  ${clock(song.seconds)}"
        view.findViewById<View>(R.id.more).visibility = View.GONE
        view.findViewById<ImageView>(R.id.art).let { it.clipToOutline = true; showCover(it, song, 160) }
        val options = view.findViewById<LinearLayout>(R.id.options)
        fun option(icon: Int, words: String, run: () -> Unit) = options.addView(
            (layoutInflater.inflate(R.layout.option, options, false) as TextView).apply {
                text = words
                setCompoundDrawablesRelativeWithIntrinsicBounds(icon, 0, 0, 0)
                setOnClickListener { sheet.dismiss(); run() }
            }
        )
        if (inPlayer) {
            option(R.drawable.ic_quality, "Sound quality: ${Quality.NAMES[Quality.chosen].substringBefore(',')}") { chooseQuality() }
            option(R.drawable.ic_lyrics, if (lyricsOn) "Hide lyrics" else "Show lyrics") { setLyrics(!lyricsOn) }
        }
        val isLiked = Store.isLiked(song)
        if (song.id != player?.currentMediaItem?.mediaId) {
            option(R.drawable.ic_play, "Play now") { if (inQueue == null) playNow(song) else playInQueue(inQueue) }
            option(R.drawable.ic_queue_next, "Play next") { addToQueue(song, first = true) }
            if (inQueue == null || !song.queued) option(R.drawable.ic_queue, "Add to queue") { addToQueue(song, first = false) }
        }
        option(R.drawable.ic_add, "Add to playlist") { library.addTo(song) }
        option(R.drawable.ic_heart, if (isLiked) "Remove from liked songs" else "Like") {
            Store.like(song, !isLiked)
            say(if (isLiked) "Removed from liked songs" else "Added to liked songs")
            if (page == Page.HOME) drawHome() else draw()
        }
        val isHidden = Store.isHidden(song)
        if (isHidden || !isLiked) option(if (isHidden) R.drawable.ic_add else R.drawable.ic_remove, if (isHidden) "Suggest this song again" else "Don’t suggest this song") {
            Store.hide(song, !isHidden)
            if (!isHidden) for ((words, shelf) in shelves) if (words.startsWith("@")) { shelf.songs = shelf.songs.filter { it.id != song.id }; if (words != FORGOTTEN) saveShelf(words, shelf) }
            say(if (isHidden) "This song can be suggested again" else "This song will not be suggested")
            if (page == Page.HOME) drawHome() else draw()
        }
        if (Downloads.has(song)) option(R.drawable.ic_remove, "Remove download") { Downloads.remove(listOf(song)) }
        else if (Downloads.isWaiting(song)) option(R.drawable.ic_remove, "Cancel download") { Downloads.remove(listOf(song)) }
        else option(R.drawable.ic_download, "Download") { download(listOf(song)) }
        if (song.channel.isNotEmpty()) option(R.drawable.ic_person, "More from ${song.channel}") {
            if (playerOpen) openPlayer(false)
            show(Page.SEARCH)
            search(song.channel)
        }
        option(R.drawable.ic_share, "Share") {
            val link = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${song.title}\nhttps://music.youtube.com/watch?v=${song.id}")
            startActivity(Intent.createChooser(link, null))
        }
        if (inQueue != null && !Party.isGuest) option(R.drawable.ic_remove, "Remove from queue") {
            // The queue may have moved on while the menu was open.
            player?.run { queue().indexOfFirst { it.id == song.id }.let { if (it >= 0) removeMediaItem(currentMediaItemIndex + 1 + it) } }
        }
        if (inPlaylist != null) option(R.drawable.ic_remove, "Remove from this playlist") {
            Store.playlists.firstOrNull { it.id == inPlaylist }?.let { list -> Store.setSongs(list.id, list.songs.filter { it.id != song.id }) }
            draw()
        }
        sheet = popup(this, view)
        sheet.show()
    }

    /** The quality choices, each with a line saying what it is for. */
    private fun chooseQuality() {
        val saved = player?.currentMediaItem?.let { Downloads.file(it.mediaId) } != null
        lateinit var sheet: android.app.Dialog
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(20), dp(12), dp(20)) }
        list.addView(TextView(this).apply { text = "Sound quality"; textSize = 20f; setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(getColor(R.color.text)); setPadding(dp(12), 0, dp(12), dp(12)) })
        val hints = listOf(if (saved) "This song is downloaded, in the best quality" else if (Quality.chosen == 0 && Quality.now > 0) "Follows your internet speed. Now ${Quality.now} kbps" else "Follows your internet speed",
            "Least data, starts fastest", "Balanced", "Best sound, most data")
        for ((i, name) in listOf("Automatic", "Low", "Medium", "High").withIndex()) list.addView(LinearLayout(this).apply {
            val on = i == Quality.chosen
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(10))
            minimumHeight = dp(64)
            background = android.graphics.drawable.GradientDrawable().apply { cornerRadius = dp(16) * Glass.round; setColor(if (on) tint() else 0) }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply { text = name; textSize = 16f; setTextColor(getColor(R.color.text)) })
                addView(TextView(context).apply { text = hints[i]; textSize = 13f; setTextColor(getColor(R.color.dim)) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (on) addView(ImageView(context).apply { setImageResource(R.drawable.ic_done); setColorFilter(accent()) }, LinearLayout.LayoutParams(dp(24), dp(24)))
            isSelected = on
            setOnClickListener {
                Haptics.play(Haptics.Kind.TAP)
                Quality.chosen = i
                sheet.dismiss()
                drawQuality()
                if (saved) say("This song is downloaded, so it stays in the best quality")
            }
        }, LinearLayout.LayoutParams(-1, -2))
        sheet = popup(this, android.widget.ScrollView(this).apply { addView(list) })
        sheet.show()
    }

    private fun drawQuality() {
        (findViewById<com.google.android.material.chip.ChipGroup>(R.id.qualityChips).getChildAt(Quality.chosen) as? Chip)?.isChecked = true
    }

    // A popup, sheet or question takes the focus. The screen behind it is then seen through glass.
    override fun onWindowFocusChanged(focused: Boolean) {
        super.onWindowFocusChanged(focused)
        if (focused == blurred) blurBehind(!focused)
    }
    private var blurred = false

    private fun blurBehind(on: Boolean) {
        blurred = on
        if (Build.VERSION.SDK_INT < 31 || Phone.light) return
        val screen = findViewById<View>(R.id.root)
        ValueAnimator.ofFloat(if (on) 0f else 1f, if (on) 1f else 0f).setDuration(250).apply {
            addUpdateListener {
                val radius = floatArrayOf(60f, 40f, 16f)[Phone.glass] * (it.animatedValue as Float)
                screen.setRenderEffect(if (radius < 1f) null else RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
            }
        }.start()
    }

    private var notice: TextView? = null
    private val hideNotice = Runnable {
        val going = notice ?: return@Runnable
        notice = null
        going.animate().alpha(0f).translationY(-dp(24).toFloat()).setDuration(200).withEndAction { (going.parent as? ViewGroup)?.removeView(going) }
    }

    /** A short notice: a pill of glass that drops from the top and leaves by itself. */
    fun say(words: String, long: Boolean = false) {
        val root = findViewById<android.widget.FrameLayout>(R.id.root)
        val box = notice ?: TextView(this).also {
            notice = it
            it.background = GlassDrawable(this, tone = R.color.sheet)
            it.setTextColor(getColor(R.color.text))
            it.textSize = 14f
            it.gravity = android.view.Gravity.CENTER
            it.setPadding(dp(20), dp(12), dp(20), dp(12))
            it.elevation = dp(12).toFloat()
            it.accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            val top = ViewCompat.getRootWindowInsets(root)?.getInsets(WindowInsetsCompat.Type.statusBars())?.top ?: 0
            root.addView(it, android.widget.FrameLayout.LayoutParams(-2, -2, android.view.Gravity.TOP or android.view.Gravity.CENTER_HORIZONTAL).apply { setMargins(dp(24), top + dp(8), dp(24), 0) })
            it.alpha = 0f
            it.translationY = -dp(40).toFloat()
        }
        box.text = words
        box.animate().alpha(1f).setDuration(150).withEndAction(null)
        Motion.spring(box, androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_Y, 0f, Motion.POP)
        box.removeCallbacks(hideNotice)
        box.postDelayed(hideNotice, if (long) 4000 else 2200)
    }


    // Moving around

    fun startTour() = tour.open()

    /** The tour asks for a screen: whatever else is open is closed. */
    fun tourGo(next: Page, player: Boolean = false, settings: Boolean = false) {
        if (calm.isOpen) openCalm(false)
        if (mood.isOpen) mood.open(false)
        leaveQueue()
        if (library.selecting) library.select(false)
        if (LibraryPage.opened != null || LibraryPage.category != null) library.open(null)
        if (page != next) show(next) else if (next == Page.HOME) (findViewById<View>(R.id.home).parent as View).scrollTo(0, 0)
        if (next == Page.SEARCH && (lastSearch.isNotEmpty() || query.text.isNotEmpty())) clearSearch()
        hideKeyboard()
        if (settings != settingsOpen) openSettings(settings)
        if (player != playerOpen) openPlayer(player)
    }

    /** A row of Home, its heading and its songs, or the whole page where there is no such row. */
    fun homeRow(title: String): List<View?> {
        val home = findViewById<LinearLayout>(R.id.home)
        for (i in 0 until home.childCount - 1) {
            val head = home.getChildAt(i) as? ViewGroup ?: continue
            if ((head.getChildAt(0) as? TextView)?.text == title) return listOf(head, home.getChildAt(i + 1))
        }
        return listOf(findViewById(R.id.pages))
    }

    private fun show(next: Page) { tabs.selectedItemId = when (next) { Page.HOME -> R.id.tabHome; Page.SEARCH -> R.id.tabSearch; Page.PLAYLIST -> R.id.tabPlaylist } }

    /** Called when a tab is chosen. To change page from code, use show, which also moves the tab. */
    private fun open(next: Page) {
        page = next
        fold(false)
        findViewById<View>(R.id.searchPage).visibility = if (page == Page.SEARCH) View.VISIBLE else View.GONE
        findViewById<View>(R.id.playlistPage).visibility = if (page == Page.PLAYLIST) View.VISIBLE else View.GONE
        if (page != Page.SEARCH) hideKeyboard()
        if (started && Motion.on) findViewById<View>(R.id.pages).apply {
            alpha = 0.4f; animate().alpha(1f).setDuration(180)
            translationY = dp(18).toFloat()
            Motion.spring(this, androidx.dynamicanimation.animation.DynamicAnimation.TRANSLATION_Y, 0f, Motion.SCREEN)
            Motion.jelly(this, 0.3f)
        }
        if (page == Page.HOME) drawHome(again = false)
        if (page == Page.SEARCH && lastSearch.isEmpty()) searchStart.draw()
        draw()
        updateBack()
    }

    /** Sliding left on [area] goes to the next song and right to the previous one. [moving] follows the finger. */
    @android.annotation.SuppressLint("ClickableViewAccessibility") // taps still reach the area's own click
    private fun swipeSongs(area: View, moving: List<View>) {
        val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
        var startX = 0f
        var startY = 0f
        var sliding = false
        var busy = false
        fun place(x: Float) = moving.forEach {
            val part = x / area.width.coerceAtLeast(1)
            it.translationX = x; it.alpha = (1 - abs(part)).coerceIn(0f, 1f)
            // The big cover turns away in depth as it leaves.
            if (area.id == R.id.fullArt && Motion.on) { it.cameraDistance = 12000 * resources.displayMetrics.density; it.rotationY = part * 28 }
        }
        fun slide(from: Float, to: Float, time: Long, done: () -> Unit = {}) = ValueAnimator.ofFloat(from, to).setDuration(time).apply {
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { place(it.animatedValue as Float) }
            doOnEnd { done() }
        }.start()
        fun canGo(next: Boolean) = !Party.isGuest && player?.run { if (next) hasNextMediaItem() else hasPreviousMediaItem() } == true
        var lifting = false // the small player is being pulled up into the big one
        area.setOnTouchListener { _, event ->
            val x = event.rawX - startX
            // With no song on that side, the cover only gives a little.
            val shown = if (canGo(x < 0)) x else x / 5
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startX = event.rawX; startY = event.rawY; sliding = false; lifting = false; !area.isClickable }
                MotionEvent.ACTION_MOVE -> {
                    val up = startY - event.rawY
                    if (!sliding && !lifting && !busy && area.id == R.id.mini && up > slop && up > abs(x)) {
                        lifting = true
                        area.parent.requestDisallowInterceptTouchEvent(true)
                        area.isPressed = false
                        area.cancelLongPress()
                        playerMove?.cancel()
                        placePlayer(1f)
                        full.visibility = View.VISIBLE
                    }
                    if (lifting) {
                        // Never quite closed or open while the finger is down, so that neither screen is put away.
                        placePlayer((1 - up / travel().coerceAtLeast(1f)).coerceIn(0.001f, 0.999f))
                        return@setOnTouchListener true
                    }
                    if (!sliding && !busy && abs(x) > slop && abs(x) > abs(event.rawY - startY)) {
                        sliding = true
                        area.parent.requestDisallowInterceptTouchEvent(true)
                        area.isPressed = false
                        area.cancelLongPress()
                    }
                    if (sliding) place(shown)
                    sliding
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (lifting) {
                        lifting = false
                        val up = startY - event.rawY
                        val flicked = event.eventTime - event.downTime < 300 && up > dp(40)
                        val speed = -up / (event.eventTime - event.downTime).coerceAtLeast(1) * 1000 / travel().coerceAtLeast(1f)
                        if (event.actionMasked == MotionEvent.ACTION_UP && (flicked || up > travel() * 0.25f)) openPlayer(true, speed)
                        else movePlayer(1f, speed, { Motion.jelly(findViewById(R.id.mini)) }) { full.visibility = View.GONE }
                        return@setOnTouchListener true
                    }
                    if (!sliding) return@setOnTouchListener false
                    sliding = false
                    val fast = event.eventTime - event.downTime < 250 && abs(x) > dp(32)
                    if (event.actionMasked == MotionEvent.ACTION_UP && canGo(x < 0) && (fast || abs(x) > area.width / 4)) {
                        val away = if (x < 0) -area.width.toFloat() else area.width.toFloat()
                        busy = true
                        Haptics.play(Haptics.Kind.CHANGE)
                        slide(shown, away, 140) {
                            player?.run { if (x < 0) seekToNextMediaItem() else seekToPreviousMediaItem(); begin() }
                            slide(-away, 0f, 220) { busy = false }
                        }
                    } else slide(shown, 0f, 200)
                    true
                }
                else -> sliding || lifting
            }
        }
    }

    // The full player. It follows the finger on its way to the mini player, and blurs between the cover and the lyrics.

    private var playerPart = 1f // 0 is open, 1 is closed
    private var behind = 0f // how blurred the screen behind the player is
    private var playerMove: androidx.dynamicanimation.animation.SpringAnimation? = null
    private var lyricsPart = 0f // 0 is the cover, 1 the lyrics
    private var lyricsMove: ValueAnimator? = null

    private fun blur(view: View, radius: Float) {
        if (Build.VERSION.SDK_INT >= 31) view.setRenderEffect(if (Phone.light) null else if (radius < 1f) null else RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
    }

    private fun glide(from: Float, to: Float, time: Long, ease: android.animation.TimeInterpolator, step: (Float) -> Unit, done: () -> Unit = {}): ValueAnimator {
        var stopped = false
        return ValueAnimator.ofFloat(from, to).setDuration(time).apply {
            interpolator = ease
            addUpdateListener { step(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: android.animation.Animator) { stopped = true }
                override fun onAnimationEnd(animation: android.animation.Animator) { if (!stopped) done() }
            })
            start()
        }
    }

    /** Where a view is laid out inside another, whatever it is being moved or scaled by. */
    private fun spot(view: View, inside: View): Pair<Float, Float> {
        var x = 0f
        var y = 0f
        var at = view
        while (at !== inside) { x += at.left; y += at.top; at = at.parent as? View ?: break }
        return x to y
    }

    /** How far down the full player travels: to where the mini player stands. */
    private fun travel(): Float {
        val root = findViewById<View>(R.id.root)
        val mini = findViewById<View>(R.id.mini)
        return if (mini.height > 0) spot(mini, root).second - full.top else root.height.toFloat()
    }

    // The player shrinks into the mini player, its cover flying to the small one, while the page behind comes into focus.
    private fun placePlayer(part: Float) {
        val opens = (part < 1f) != (playerPart < 1f)
        playerPart = part
        if (opens) player?.currentMediaItem?.let { drawArt(it.toSong()) }
        val root = findViewById<View>(R.id.root)
        val mini = findViewById<View>(R.id.mini)
        val down = travel()
        full.translationY = down * part
        full.alpha = ((1 - part) / 0.25f).coerceIn(0f, 1f)
        findViewById<View>(R.id.fullDim).run { alpha = 1 - part; visibility = if (part < 1f) View.VISIBLE else View.GONE }
        val moving = part > 0f && part < 1f
        // The screen behind goes soft and dim as the player rises, and stays so round the card.
        // In a few steps: a new blur of a whole page for every frame is what made this stutter.
        val soft = kotlin.math.round(5 * minOf(1f, (1 - part) * 2.2f)) * 4f
        if (soft != behind) {
            behind = soft
            blur(findViewById(R.id.content), soft)
            blur(findViewById(R.id.waves), soft)
        }

        val small = if (mini.height > 0) spot(mini, root) else 0f to down
        // Between the small player and the card there is one capsule of glass, changing shape.
        val left = (small.first - full.left) * part
        val right = full.width + (small.first + mini.width - full.right) * if (mini.width > 0) part else 0f
        val tall = full.height + ((if (mini.height > 0) mini.height else full.height) - full.height) * part
        full.flow(part, left, right, tall)
        // The buttons run together into one drop on the way down and part again on the way up.
        for (row in goo) row.follow((1 - part * 2.2f).coerceIn(0f, 1f))

        val rest = (1 - part * 1.6f).coerceIn(0f, 1f)
        val inner = findViewById<android.view.ViewGroup>(R.id.fullInner)
        inner.getChildAt(0).alpha = rest
        findViewById<View>(R.id.fullWords).alpha = rest

        val picture = findViewById<View>(R.id.fullPicture)
        val art = findViewById<View>(R.id.fullArt)
        val thumb = findViewById<View>(R.id.miniArt)
        val flies = part > 0f && lyricsPart == 0f && art.width > 0 && thumb.width > 0
        picture.pivotX = 0f
        picture.pivotY = 0f
        val size = if (flies) 1 + (thumb.width.toFloat() / art.width - 1) * part else 1f
        picture.scaleX = size
        picture.scaleY = size
        if (flies) {
            val from = spot(art, full)
            val to = spot(thumb, root).let { it.first - full.left to it.second - full.top }
            val frame = spot(picture, full)
            picture.translationX = from.first + (to.first - from.first) * part - frame.first - (from.first - frame.first) * size
            picture.translationY = from.second + (to.second - from.second) * part - down * part - frame.second - (from.second - frame.second) * size
        } else {
            picture.translationX = 0f
            picture.translationY = 0f
        }
    }

    /** Only play, pause, next and previous run together. */
    private val goo by lazy { listOf(findViewById<GooRow>(R.id.goo)) }

    private fun movePlayer(to: Float, speed: Float = 0f, arrive: () -> Unit = {}, done: () -> Unit = {}) {
        playerMove?.cancel()
        // Part way is never past the ends: the screen behind must not be shown through the top of the player.
        val arrived = Motion.arriving(playerPart, to, arrive)
        playerMove = Motion.glide(playerPart, to, speed, Motion.PLAYER, { placePlayer(it.coerceIn(0f, 1f)); arrived(it) }, done)
    }

    fun openPlayer(open: Boolean, speed: Float = 0f) {
        playerOpen = open
        hud.moved(open)
        tick()
        playerMove?.cancel()
        val force = 0.35f + kotlin.math.abs(speed) / 5
        if (open) {
            if (full.visibility != View.VISIBLE) { placePlayer(1f); full.visibility = View.VISIBLE }
            movePlayer(0f, speed, { Motion.jelly(full, force) })
            full.post { for (row in goo) row.part() }
            full.post { Liquid.ripple(findViewById(R.id.fullInner)) }
            drawLyrics(false)
            if (gestures && !prefs.getBoolean("gestures told", false)) { prefs.edit().putBoolean("gestures told", true).apply(); say("Swipe up for lyrics, down to close") }
        } else {
            for (row in goo) row.hold()
            movePlayer(1f, speed, { Motion.jelly(findViewById(R.id.mini), force) }) { full.visibility = View.GONE }
        }
        WindowCompat.getInsetsController(window, full).run { isAppearanceLightStatusBars = !isNight && !open; isAppearanceLightNavigationBars = !isNight && !open }
        updateBack()
        showHud()
    }

    private enum class Swipe { LYRICS, COVER, CLOSE }
    private var swipe = Swipe.CLOSE
    private var lyricsWereTouched = 0L
    private val gestures get() = prefs.getBoolean("gestures", true)

    private fun setUpSwipes() {
        full.pressed = { lyricsWereTouched = lyricsTouched }
        full.starts = { up, x, y ->
            val lyrics = findViewById<View>(R.id.lyrics)
            fun View.holds(): Boolean { val at = IntArray(2).also(::getLocationOnScreen); return x >= at[0] && x < at[0] + width && y >= at[1] && y < at[1] + height }
            // Lyrics that follow the song are left by swiping down. After the person scrolls them, that scrolls them back instead.
            val leaves = !lyrics.holds() || lyrics.scrollY == 0 || lines.any { it.at != null } && System.currentTimeMillis() - lyricsWereTouched > 4000
            val next = if (up) Swipe.LYRICS.takeIf { !lyricsOn } else if (!lyricsOn) Swipe.CLOSE else Swipe.COVER.takeIf { leaves }
            (gestures && playerOpen && next != null && !seek.holds()).also {
                if (!it) return@also
                swipe = next!!
                if (swipe == Swipe.CLOSE) playerMove?.cancel() else lyricsMove?.cancel()
                if (swipe == Swipe.LYRICS) { lyricsOn = true; loadLyrics() }
            }
        }
        full.moved = { far ->
            when (swipe) {
                Swipe.LYRICS -> placeLyrics((-far / (full.height * 0.4f)).coerceIn(0f, 1f))
                Swipe.COVER -> placeLyrics((1 - far / (full.height * 0.4f)).coerceIn(0f, 1f))
                Swipe.CLOSE -> placePlayer((far / travel().coerceAtLeast(1f)).coerceIn(0f, 1f))
            }
        }
        full.ended = { far, speed, broken ->
            val toward = if (swipe == Swipe.LYRICS) -1 else 1
            val done = !broken && (speed * toward > dp(500) || far * toward > full.height * 0.15f && speed * toward > -dp(200))
            if (done) Haptics.play(Haptics.Kind.CHANGE)
            when (swipe) {
                Swipe.LYRICS -> setLyrics(done)
                Swipe.COVER -> setLyrics(!done)
                Swipe.CLOSE -> (speed / travel().coerceAtLeast(1f)).let { flung -> if (done) openPlayer(false, flung) else movePlayer(0f, flung) }
            }
        }
    }

    // The queue can be opened from the player. Going back then leads to the player, over the page that was below it.

    class Place(val page: Page, val opened: String?, val category: Pair<String, String>?)
    var beforeQueue: Place? = null

    private fun openQueue() {
        val from = Place(page, LibraryPage.opened, LibraryPage.category)
        openPlayer(false)
        show(Page.PLAYLIST)
        library.open(LibraryPage.QUEUE)
        beforeQueue = from
        library.draw()
    }

    fun leaveQueue(): Boolean {
        val from = beforeQueue ?: return false
        beforeQueue = null
        show(from.page)
        LibraryPage.opened = from.opened
        LibraryPage.category = from.category
        library.draw()
        if (player?.currentMediaItem != null) openPlayer(true)
        updateBack()
        return true
    }

    /** The full screen stands over everything, also over the player. */
    fun openCalm(open: Boolean) {
        if (open == calm.isOpen || open && player?.currentMediaItem == null) return
        if (open) calm.open() else calm.close()
        showBars()
        updateBack()
        draw()
    }

    private val back = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            when {
                tour.isOpen -> tour.back()
                calm.isOpen -> openCalm(false)
                signIn.isOpen -> if (!DriveBackup.busy) signIn.back()
                setup.isOpen -> if (!setup.back()) moveTaskToBack(true)
                mood.isOpen -> mood.open(false)
                settingsOpen -> openSettings(false)
                playerOpen -> openPlayer(false)
                library.selecting -> library.select(false)
                beforeQueue != null -> leaveQueue()
                page == Page.PLAYLIST && LibraryPage.opened != null || page == Page.HOME && LibraryPage.category != null -> library.open(null)
                suggesting -> { suggesting = false; hideKeyboard(); draw(); updateBack() }
                page == Page.SEARCH && (lastSearch.isNotEmpty() || query.text.isNotEmpty()) -> { hideKeyboard(); clearSearch() }
                else -> show(Page.HOME)
            }
        }
    }

    fun updateBack() { back.isEnabled = tour.isOpen || calm.isOpen || asking || mood.isOpen || settingsOpen || playerOpen || suggesting || page != Page.HOME || LibraryPage.category != null }

    // Settings

    private var picture: Bitmap? = null // the old theme, while changing to a new one
    private var revealX = 0f
    private var revealY = 0f

    // The one permission the person has to give. Music controls show without it, but the progress of downloads does not.
    private val askNotices = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { given ->
        if (!given && noticesForDownload && !prefs.getBoolean("notices explained", false)) {
            prefs.edit().putBoolean("notices explained", true).apply()
            explainOff("Notifications are off", "Songs download all the same, but you will not see their progress outside the app.")
        }
    }
    private var noticesForDownload = false

    /** Android asks for a permission only twice. After that it can only be given in the phone's settings. */
    fun explainOff(title: String, words: String) {
        question(this).setTitle(title).setMessage("$words You can turn it on in the settings of this app.").setNegativeButton("Not now", null)
            .setPositiveButton("Open settings") { _, _ -> runCatching { startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", packageName, null))) } }.show()
    }

    private fun askForNotices(forDownload: Boolean = false) {
        noticesForDownload = forDownload
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            askNotices.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }

    private val saveBackup = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")) { place ->
        if (place != null) say(runCatching { contentResolver.openOutputStream(place, "wt")!!.use { it.write(Store.backup().toByteArray()) } }.fold({ "Backup saved" }, { "Could not save the backup" }))
    }
    private val openBackup = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { place ->
        if (place != null) say(runCatching { Store.restore(contentResolver.openInputStream(place)!!.use { it.readBytes().decodeToString() }) }.fold({ "Backup restored" }, { "This file is not a Oryth backup" }))
        draw()
    }

    private fun setUpHaptics() {
        val switch = findViewById<MaterialSwitch>(R.id.hapticsSwitch)
        val more = findViewById<View>(R.id.hapticsMore)
        fun show() { more.visibility = if (Haptics.possible && Haptics.on) View.VISIBLE else View.GONE }
        switch.visibility = if (Haptics.possible) View.VISIBLE else View.GONE
        findViewById<View>(R.id.hapticsSection).visibility = switch.visibility
        switch.isChecked = Haptics.on
        switch.setOnClickListener { Haptics.on = switch.isChecked; if (Haptics.on) Haptics.feel(); show() }
        show()
        fun chip(words: String, on: Boolean) = Chip(this, null, com.google.android.material.R.attr.chipStyle).apply { text = words; isCheckable = true; isChecked = on }
        val strengths = findViewById<com.google.android.material.chip.ChipGroup>(R.id.hapticsStrength).apply { isSingleSelection = true; isSelectionRequired = true }
        Haptics.STRENGTHS.forEachIndexed { i, words ->
            strengths.addView(chip(words, false).apply { id = View.generateViewId(); isChecked = Haptics.strength == i; setOnClickListener { Haptics.strength = i; Haptics.feel() } })
        }
        val kinds = findViewById<com.google.android.material.chip.ChipGroup>(R.id.hapticsKinds)
        for (kind in Haptics.Kind.entries) kinds.addView(chip(kind.words, Haptics.uses(kind)).apply { setOnClickListener { Haptics.use(kind, isChecked); if (isChecked) Haptics.feel() } })
    }

    /** The icon and its word stand in the middle of the bar, at any height and with any size of letters. */
    private fun centreTabs() {
        fun each(view: View) {
            if (view.id == com.google.android.material.R.id.navigation_bar_item_content_container) {
                var top = view.top
                var parent = view.parent as View
                while (parent !== tabs) { top += parent.top; parent = parent.parent as View }
                view.translationY = (tabs.height - view.height) / 2f - top
            } else if (view is ViewGroup) for (at in 0 until view.childCount) each(view.getChildAt(at))
        }
        each(tabs)
    }

    /** The small player and the tabs, as tall as was chosen. */
    private fun sizeBars() {
        val how = Phone.bars
        fun View.size(width: Int? = null, height: Int) { layoutParams = layoutParams.also { if (width != null) it.width = dp(width); it.height = dp(height) } }
        findViewById<View>(R.id.miniRow).size(height = intArrayOf(52, 60, 72)[how])
        val art = intArrayOf(36, 42, 50)[how]
        findViewById<View>(R.id.miniArt).size(art, art)
        val tall = intArrayOf(50, 56, 64)[how]
        tabs.minimumHeight = dp(tall)
        tabs.size(height = tall)
        tabs.itemPaddingTop = 0
        tabs.itemPaddingBottom = 0
        tabs.itemIconSize = dp(intArrayOf(17, 19, 21)[how])
        val words = intArrayOf(R.style.TabWordsLow, R.style.TabWords, R.style.TabWordsTall)[how]
        tabs.itemTextAppearanceInactive = words
        tabs.itemTextAppearanceActive = words
    }

    private var settingsFilled = false
    /** Filled when they are opened for the first time, so that the app starts faster. */
    private fun setUpSettings() {
        if (settingsFilled) return
        settingsFilled = true
        val themes = findViewById<com.google.android.material.chip.ChipGroup>(R.id.themes).apply { isSingleSelection = true; isSelectionRequired = true }
        val modes = listOf("System default" to AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM, "Light" to AppCompatDelegate.MODE_NIGHT_NO, "Dark" to AppCompatDelegate.MODE_NIGHT_YES)
        for ((name, mode) in modes) themes.addView(Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
            id = View.generateViewId()
            text = name
            isCheckable = true
            isChecked = themeOf(context) == mode
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); if (themeOf(context) != mode) setTheme(mode, this) }
        })
        findViewById<View>(R.id.glassChoice).visibility = if (Phone.light || Build.VERSION.SDK_INT < 31) View.GONE else View.VISIBLE
        val glasses = findViewById<com.google.android.material.chip.ChipGroup>(R.id.glassChips).apply { isSingleSelection = true; isSelectionRequired = true }
        val corners = findViewById<com.google.android.material.chip.ChipGroup>(R.id.cornerChips).apply { isSingleSelection = true; isSelectionRequired = true }
        Glass.CORNERS.forEachIndexed { i, words -> corners.addView(Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
            id = View.generateViewId(); text = words; isCheckable = true; isChecked = Phone.corners == i
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); if (Phone.corners != i) { Phone.corners = i; recreate() } }
        }) }
        for ((group, names, now, keep) in listOf(
            Sizes(R.id.barChips, listOf("Low", "Medium", "Tall"), Phone.bars) { Phone.bars = it },
            Sizes(R.id.sizeChips, listOf("Smaller", "Normal", "Larger"), Phone.size) { Phone.size = it })) {
            val chips = findViewById<com.google.android.material.chip.ChipGroup>(group).apply { isSingleSelection = true; isSelectionRequired = true }
            names.forEachIndexed { i, words -> chips.addView(Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                id = View.generateViewId(); text = words; isCheckable = true; isChecked = now == i
                setOnClickListener { Haptics.play(Haptics.Kind.TAP); if (now != i) { keep(i); recreate() } }
            }) }
        }
        Glass.NAMES.forEachIndexed { i, words -> glasses.addView(Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
            id = View.generateViewId(); text = words; isCheckable = true; isChecked = Phone.glass == i
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); Phone.glass = i; Glass.renew(window.decorView) }
        }) }
        val qualities = findViewById<com.google.android.material.chip.ChipGroup>(R.id.qualityChips).apply { isSingleSelection = true; isSelectionRequired = true }
        listOf("Auto", "Low", "Medium", "High").forEachIndexed { i, words -> qualities.addView(Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
            id = View.generateViewId(); text = words; isCheckable = true; isChecked = Quality.chosen == i; setOnClickListener { Haptics.play(Haptics.Kind.TAP); Quality.chosen = i }
        }) }
        setUpScreen()
        findViewById<MaterialSwitch>(R.id.ambientSwitch).apply {
            isChecked = prefs.getBoolean("ambient", true)
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); prefs.edit().putBoolean("ambient", isChecked).apply(); showAmbient(); this@MainActivity.findViewById<WavesView>(R.id.waves).colour(); Glass.renew(window.decorView) }
        }
        drawSwatches()
        findViewById<MaterialSwitch>(R.id.gesturesSwitch).apply {
            isChecked = gestures
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); prefs.edit().putBoolean("gestures", isChecked).apply() }
        }
        findViewById<MaterialSwitch>(R.id.hudSwitch).apply {
            isChecked = prefs.getBoolean("hud", true)
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); prefs.edit().putBoolean("hud", isChecked).apply() }
        }
        findViewById<MaterialSwitch>(R.id.similarSwitch).apply {
            isChecked = prefs.getBoolean("similar", true)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("similar", on).apply() }
        }
        findViewById<MaterialSwitch>(R.id.googleSwitch).apply {
            isChecked = prefs.getBoolean("google backup", false)
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("google backup", on).apply(); android.app.backup.BackupManager(context).dataChanged() }
        }
        click(R.id.saveBackup) { saveBackup.launch("music-player-backup.json") }
        click(R.id.restoreBackup) { openBackup.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }
        click(R.id.changeChoices) { setup.open() }
        click(R.id.addWidget) {
            val kinds = listOf("Player" to PlayerWidget::class.java, "Mood dashboard" to WeekWidget::class.java, "My mood" to MoodWidget::class.java, "Quick picks" to PicksWidget::class.java)
            question(this).setTitle("Add a widget").setItems(kinds.map { it.first }.toTypedArray()) { _, i ->
                Widgets.add(this, kinds[i].second) { say("Hold an empty place on your home screen, then choose Widgets") }
            }.show()
        }
        setUpHaptics()
        val lyrics = findViewById<MaterialSwitch>(R.id.lyricsSwitch)
        lyrics.isChecked = lyricsOn
        fun chip(words: String, on: Boolean, press: Chip.() -> Unit) = Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
            id = View.generateViewId(); text = words; isCheckable = true; isChecked = on; setOnClickListener { Haptics.play(Haptics.Kind.TAP); press(); readBeat() }
        }
        val beatMore = findViewById<View>(R.id.beatMore)
        findViewById<MaterialSwitch>(R.id.beatSwitch).apply {
            isChecked = prefs.getBoolean("beat", !Phone.light)
            beatMore.visibility = if (isChecked) View.VISIBLE else View.GONE
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); prefs.edit().putBoolean("beat", isChecked).apply(); beatMore.visibility = if (isChecked) View.VISIBLE else View.GONE; readBeat() }
        }
        val bright = findViewById<com.google.android.material.chip.ChipGroup>(R.id.beatStrength).apply { isSingleSelection = true; isSelectionRequired = true }
        listOf("Soft", "Normal", "Bright").forEachIndexed { i, words -> bright.addView(chip(words, prefs.getInt("beat strength", 1) == i) { prefs.edit().putInt("beat strength", i).apply() }) }
        findViewById<com.google.android.material.slider.Slider>(R.id.beatSensitivity).apply {
            value = (prefs.getInt("beat sensitivity", 50) / 10 * 10).coerceIn(0, 100).toFloat()
            addOnChangeListener { _, now, byHand -> if (byHand) { Haptics.play(Haptics.Kind.TAP); prefs.edit().putInt("beat sensitivity", now.toInt()).apply(); readBeat() } }
        }
        val colours = findViewById<com.google.android.material.chip.ChipGroup>(R.id.beatColour).apply { isSingleSelection = true; isSelectionRequired = true }
        listOf("Album art", "My colour").forEachIndexed { i, words -> colours.addView(chip(words, prefs.getInt("beat colour", 0) == i) { prefs.edit().putInt("beat colour", i).apply() }) }
        val places = findViewById<com.google.android.material.chip.ChipGroup>(R.id.beatPlaces)
        for ((words, key) in listOf("Full player" to "beat full", "Mini player" to "beat mini")) places.addView(chip(words, prefs.getBoolean(key, true)) { prefs.edit().putBoolean(key, isChecked).apply() })
        click(R.id.closeSettings) { openSettings(false) }
        lyrics.setOnClickListener {
            lyricsOn = lyrics.isChecked
            prefs.edit().putBoolean("lyrics", lyricsOn).apply()
            drawLyrics(false)
        }
    }

    /** How often the screen is renewed, where it can do more than 60 times a second, and the effects that slow phones do without. */
    private fun setUpScreen() {
        val rates = Phone.rates(this)
        if (rates.size > 1) {
            findViewById<View>(R.id.rateMore).visibility = View.VISIBLE
            val group = findViewById<com.google.android.material.chip.ChipGroup>(R.id.rateChips).apply { isSingleSelection = true; isSelectionRequired = true }
            val now = Phone.rate.takeIf { it in rates } ?: 0
            for (rate in listOf(0) + rates) group.addView(Chip(this, null, com.google.android.material.R.attr.chipStyle).apply {
                id = View.generateViewId(); text = if (rate == 0) "Automatic" else "$rate Hz"; isCheckable = true; isChecked = rate == now
                setOnClickListener { Haptics.play(Haptics.Kind.TAP); Phone.rate = rate; Phone.renew(window) }
            })
        }
        val light = findViewById<MaterialSwitch>(R.id.lightSwitch)
        light.isChecked = Phone.light
        light.setOnClickListener {
            Haptics.play(Haptics.Kind.TAP)
            Phone.light = light.isChecked
            if ("beat" !in prefs) { // the glow goes along until the person chooses it for themselves
                findViewById<MaterialSwitch>(R.id.beatSwitch).isChecked = !light.isChecked
                findViewById<View>(R.id.beatMore).visibility = if (light.isChecked) View.GONE else View.VISIBLE
            }
            readBeat()
            for (id in listOf(R.id.frost, R.id.tabFrost)) findViewById<View>(id).invalidate()
        }
    }

    /** Android redraws the whole screen for a new theme. A picture of the old one is kept, so the new one can spread over it. */
    /** Versions up to 1.25 gave the phone's own first screen the chosen colour. The opening now starts in the dark, so that is undone. */
    private fun startScreen() {
        if (Build.VERSION.SDK_INT >= 31) splashScreen.setSplashScreenTheme(android.content.res.Resources.ID_NULL)
    }

    /** The soft colours of the cover behind the full player. */
    private fun glassSettings() {
        val body = findViewById<LinearLayout>(R.id.settingsBody)
        val waves = findViewById<WavesView>(R.id.waves)
        findViewById<View>(R.id.settings).background = object : android.graphics.drawable.ColorDrawable(getColor(R.color.bg)) {
            override fun draw(canvas: android.graphics.Canvas) { super.draw(canvas); waves.paintWaves(canvas) }
        }
        fun glass(card: View) {
            card.background = GlassDrawable(this, 28 * resources.displayMetrics.density, R.color.field)
            card.clipToOutline = true
            card.setPadding(0, 0, 0, dp(10))
        }
        fun place() = LinearLayout.LayoutParams(-1, -2).apply { setMargins(0, dp(6), 0, dp(6)) }
        fun isLine(view: View) = view.javaClass == View::class.java
        val all = (0 until body.childCount).map(body::getChildAt)
        body.removeAllViews()
        var card: LinearLayout? = null
        for (view in all) {
            if (isLine(view)) { card = null; continue }
            if (view.id == R.id.hapticsSection) { // a section of its own, which hides as a whole
                val own = view as LinearLayout
                for (i in own.childCount - 1 downTo 0) if (isLine(own.getChildAt(i))) own.removeViewAt(i)
                glass(own)
                body.addView(own, place())
                card = null
                continue
            }
            val into = card ?: LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; glass(this); body.addView(this, place()) }.also { card = it }
            into.addView(view)
        }
        body.setPadding(dp(10), body.paddingTop, dp(10), body.paddingBottom)
    }

    private fun showAmbient() {
        findViewById<View>(R.id.backdrop).visibility = if (prefs.getBoolean("ambient", true)) View.VISIBLE else View.INVISIBLE
    }

    private val ownColour get() = prefs.getInt("own colour", 0xFF3D9BFF.toInt())

    private fun pickColour() {
        val preview = TextView(this).apply { text = "Buttons, links and switches"; textSize = 16f; gravity = android.view.Gravity.CENTER; setPadding(0, dp(8), 0, 0) }
        val dark = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        fun show(colour: Int) = preview.setTextColor(readable(colour, dark))
        val picker = ColourPicker(this, ownColour) { show(it) }
        show(ownColour)
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; addView(preview); addView(picker) }
        question(this).setTitle("Your own colour").setView(body)
            .setPositiveButton("Use this colour") { _, _ ->
                prefs.edit().putInt("own colour", picker.colour).putInt("accent", Accent.Custom.ordinal).apply()
                recreate()
            }.setNegativeButton("Cancel", null).show()
    }

    private fun drawSwatches() {
        val row = findViewById<LinearLayout>(R.id.colours)
        val chosen = prefs.getInt("accent", 0)
        for (accent in Accent.entries.sortedBy { it == Accent.Custom }) if (accent != Accent.Custom || Build.VERSION.SDK_INT >= 30) row.addView(ImageView(this).apply {
            val dot = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL; setSize(dp(32), dp(32))
                // Your own colour shows as all the colours together.
                if (accent == Accent.Custom) { gradientType = android.graphics.drawable.GradientDrawable.SWEEP_GRADIENT; colors = intArrayOf(0xFFFF4444.toInt(), 0xFFFFCC33.toInt(), 0xFF44DD66.toInt(), 0xFF33CCFF.toInt(), 0xFF6666FF.toInt(), 0xFFEE44CC.toInt(), 0xFFFF4444.toInt()) }
                else if (accent == Accent.Brand) setColor(getColor(R.color.accent))
                else { orientation = android.graphics.drawable.GradientDrawable.Orientation.TL_BR; colors = accent.ends(ownColour).toList().toIntArray() }
            }
            if (accent.ordinal == chosen) dot.setStroke(dp(3), getColor(R.color.text))
            setImageDrawable(android.graphics.drawable.InsetDrawable(dot, dp(8)))
            contentDescription = if (accent == Accent.Custom) "Your own colour" else if (accent == Accent.Brand) "Oryth cyan and violet" else "${accent.name} colour"
            isSelected = accent.ordinal == chosen
            setOnClickListener {
                Haptics.play(Haptics.Kind.TAP)
                if (accent == Accent.Custom) return@setOnClickListener pickColour()
                if (accent.ordinal == prefs.getInt("accent", 0)) return@setOnClickListener
                prefs.edit().putInt("accent", accent.ordinal).apply()
                recreate()
            }
        }, LinearLayout.LayoutParams(0, dp(48), 1f))
    }

    private fun setTheme(mode: Int, toggle: View) {
        prefs.edit().putInt("theme", mode).apply()
        startScreen()
        val root = findViewById<View>(R.id.root)
        val place = IntArray(2).also(toggle::getLocationInWindow)
        revealX = place[0] + toggle.width / 2f
        revealY = place[1] + toggle.height / 2f
        val change = { AppCompatDelegate.setDefaultNightMode(mode) }
        if (!ValueAnimator.areAnimatorsEnabled()) return change()
        val shot = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        val corner = IntArray(2).also(root::getLocationInWindow)
        PixelCopy.request(window, Rect(corner[0], corner[1], corner[0] + root.width, corner[1] + root.height), shot, { result ->
            if (result == PixelCopy.SUCCESS) picture = shot
            change()
            // When the look stays the same, the screen is not redrawn and the picture is not needed.
            root.post { if (!isChangingConfigurations) picture = null }
        }, root.handler)
    }

    // Mood

    val mood by lazy { MoodPage(this) }
    private fun rowFor(mood: Mood) = rowWords(MOODS.first { it.third == mood.rows[0] }.second)

    /** Songs of this mood: the person's own first, then others that fit their taste. */
    fun playMood(mood: Mood) {
        val words = rowFor(mood)
        val own = taste.favourites.filter { Mood.of(it) == mood }.take(10)
        lookups.execute {
            val found = runCatching { YouTube.search(words, film = false).songs }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val more = found.getOrDefault(emptyList())
                for (song in more) Store.moods.putIfAbsent(song.id, mood.rows[0])
                val songs = (own + taste.rank(more)).distinctBy { Films.withoutNotes(it.title) }
                if (songs.isEmpty()) say("No songs found. Check your internet.") else { playAll(songs); say("Playing ${mood.title.lowercase()} songs") }
            }
        }
    }

    // Finding a song by listening. Google's own song search does this for free, and is on nearly every phone.

    private fun listen() {
        player?.pause()
        runCatching { startActivity(Intent("com.google.android.googlequicksearchbox.MUSIC_SEARCH")) }
            .onSuccess { say("When Google finds the song, share it to Oryth or type its name here") }
            .onFailure { say("This needs the Google app on your phone") }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        follow(intent)
    }

    /** What another app or a widget asked for. */
    private fun follow(intent: Intent) {
        val words = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            android.provider.MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH -> intent.getStringExtra(android.app.SearchManager.QUERY)
            Intent.ACTION_VIEW -> { val link = intent.dataString; if (!asking) party.invited(link); null }
            SHOW_MOOD -> { if (!asking) { openPlayer(false); mood.open(true) }; null }
            else -> null
        }
        intent.action = null // not again when the screen is redrawn
        val clean = words?.replace(Regex("https?://\\S+"), " ")?.lines()?.firstOrNull { it.isNotBlank() }?.replace(Regex("[\"“”]"), "")?.trim()?.take(100)
        if (clean.isNullOrEmpty() || asking) return
        if (playerOpen) openPlayer(false)
        if (mood.isOpen) mood.open(false)
        show(Page.SEARCH)
        search(clean)
    }

    private val touch by lazy { Touch(this) }
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        touch.on(window.decorView, event)
        watchScroll(event)
        return super.dispatchTouchEvent(event)
    }

    private var scrollFrom = 0f
    private var scrollAcross = 0f
    private var scrolls = false
    private var folded = 0f // 0 is the whole small player, 1 the capsule
    private var folds = false
    private var folding: androidx.dynamicanimation.animation.SpringAnimation? = null

    /** A finger going up the page folds the small player away to a capsule; going down brings it back. */
    private fun watchScroll(event: MotionEvent) {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val dock = findViewById<View>(R.id.dock)
                val top = IntArray(2).also(dock::getLocationInWindow)[1]
                scrolls = !playerOpen && !settingsOpen && event.y < top
                scrollFrom = event.y; scrollAcross = event.x
            }
            MotionEvent.ACTION_MOVE -> if (scrolls) {
                val down = event.y - scrollFrom
                if (abs(down) > dp(28) && abs(down) > abs(event.x - scrollAcross)) { fold(down < 0); scrollFrom = event.y; scrollAcross = event.x }
            }
        }
    }

    fun fold(on: Boolean) {
        if (folds == on) return
        folds = on
        folding?.cancel()
        val arrived = Motion.arriving(folded, if (on) 1f else 0f) { Motion.jelly(findViewById(R.id.mini), 0.4f) }
        folding = Motion.glide(folded, if (on) 1f else 0f, 0f, Motion.SCREEN, { placeFold(it); arrived(it) }) {}
    }

    /** A small capsule keeps the cover and play or pause, with the light of the beat behind them; the rest makes room. */
    private fun placeFold(part: Float) {
        folded = part
        val mini = findViewById<View>(R.id.mini)
        val dock = findViewById<View>(R.id.dock)
        val place = mini.layoutParams as android.widget.LinearLayout.LayoutParams
        val t = part.coerceIn(0f, 1f)
        val whole = dock.width - place.leftMargin - place.rightMargin
        val small = dp(94)
        place.gravity = android.view.Gravity.CENTER_HORIZONTAL
        place.width = if (part <= 0.001f || whole <= small) ViewGroup.LayoutParams.MATCH_PARENT else (whole + (small - whole) * part.coerceIn(0f, 1.04f)).toInt()
        mini.layoutParams = place
        // The whole capsule is lower too, with a smaller cover and button.
        fun between(from: Int, to: Int) = (dp(from) + (dp(to) - dp(from)) * t).toInt()
        fun View.size(width: Int?, height: Int) { layoutParams = layoutParams.also { if (width != null) it.width = width; it.height = height } }
        val row = findViewById<View>(R.id.miniRow)
        row.size(null, between(intArrayOf(52, 60, 72)[Phone.bars], 38))
        row.setPaddingRelative(between(12, 6), 0, between(8, 4), 0)
        val art = between(intArrayOf(36, 42, 50)[Phone.bars], 28)
        findViewById<View>(R.id.miniArt).size(art, art)
        findViewById<View>(R.id.miniPlay).run { size(between(44, 32), between(44, 32)); val pad = between(10, 7); setPadding(pad, pad, pad, pad) }
        val words = findViewById<View>(R.id.miniTitle).parent as View
        words.setPadding(between(12, 0), 0, between(12, 0), 0)
        val gone = (1 - t * 2).coerceAtLeast(0f)
        for (id in listOf(R.id.miniTitle, R.id.miniBy, R.id.miniProgress)) findViewById<View>(id).alpha = gone
        for (id in listOf(R.id.miniLike, R.id.miniNext)) findViewById<View>(id).run { alpha = gone; visibility = if (t > 0.5f) View.GONE else View.VISIBLE }
    }

    private fun openSettings(open: Boolean, animate: Boolean = true) {
        settingsOpen = open
        if (!open) { readBeat(); followBeat() }
        val settings = findViewById<View>(R.id.settings)
        if (open) {
            setUpSettings()
            findViewById<MaterialSwitch>(R.id.lyricsSwitch).isChecked = lyricsOn
            settings.translationX = 0f
            if (animate) Liquid.reveal(settings) else settings.visibility = View.VISIBLE
        } else Liquid.hide(settings)
        updateBack()
    }

    // Lyrics

    private fun placeLyrics(part: Float) {
        lyricsPart = part
        val cover = findViewById<View>(R.id.fullArt)
        val lyrics = findViewById<View>(R.id.lyrics)
        cover.alpha = 1 - part
        cover.translationY = -dp(48) * part
        blur(cover, if (part == 1f) 0f else 70 * part)
        lyrics.visibility = if (part > 0) View.VISIBLE else View.GONE
        lyrics.alpha = part
        lyrics.translationY = dp(64) * (1 - part)
        blur(lyrics, if (part == 0f) 0f else 50 * (1 - part))
    }

    private fun drawLyrics(animate: Boolean) {
        lyricsMove?.cancel()
        val to = if (lyricsOn) 1f else 0f
        if (animate) lyricsMove = glide(lyricsPart, to, 350, EASE, ::placeLyrics) else placeLyrics(to)
        loadLyrics()
    }

    private fun setLyrics(on: Boolean) {
        lyricsOn = on
        prefs.edit().putBoolean("lyrics", on).apply()
        drawLyrics(true)
        tick()
    }

    private fun loadLyrics() {
        val song = player?.currentMediaItem?.toSong() ?: return
        if (!lyricsOn || !playerOpen || lyricsFor == song.id) return
        lyricsFor = song.id
        showLines(listOf(Line(null, "Loading lyrics…")))
        lookups.execute {
            val found = runCatching { Lyrics.find(song) }
            runOnUiThread {
                if (lyricsFor != song.id) return@runOnUiThread
                showLines(found.getOrNull()?.ifEmpty { listOf(Line(null, "No lyrics found for this song.")) }
                    ?: listOf(Line(null, "Could not load the lyrics. Hide and show them to try again.")))
                if (found.isFailure) lyricsFor = null
            }
        }
    }

    private fun showLines(next: List<Line>) {
        lines = next
        lineNow = -1
        lyricsTouched = 0
        val box = findViewById<LinearLayout>(R.id.lines)
        box.removeAllViews()
        for (line in next) box.addView((layoutInflater.inflate(R.layout.line, box, false) as TextView).apply {
            text = line.words.ifEmpty { "♪" }
            if (line.at != null) {
                alpha = 0.45f
                setOnClickListener { lyricsTouched = 0; if (!led()) player?.seekTo(line.at) }
            }
        })
        findViewById<ScrollView>(R.id.lyrics).scrollTo(0, 0)
        followLyrics()
    }

    private fun followLyrics() {
        if (!lyricsOn || !playerOpen) return
        val now = player?.currentPosition ?: return
        val index = lines.indexOfLast { it.at != null && it.at <= now + 150 }
        if (index == lineNow) return
        val box = findViewById<LinearLayout>(R.id.lines)
        box.getChildAt(lineNow)?.let { it.animate().alpha(0.45f).setDuration(250); Motion.scale(it, 1f, Motion.SCREEN) }
        lineNow = index
        val line = box.getChildAt(index) ?: return
        line.animate().alpha(1f).setDuration(250)
        line.pivotX = 0f
        line.pivotY = line.height / 2f
        Motion.scale(line, 1.06f, Motion.POP)
        // Lines further off are out of focus, where the phone can do that cheaply.
        if (!Phone.spare) for (i in 0 until box.childCount) blur(box.getChildAt(i), if (index < 0) 0f else (abs(i - index) - 1).coerceIn(0, 3) * 1.2f * resources.displayMetrics.density)
        // Leave the page alone for a moment after the person scrolls it.
        if (System.currentTimeMillis() - lyricsTouched > 4000) findViewById<ScrollView>(R.id.lyrics).run {
            post { smoothScrollTo(0, line.top - (height - line.height) / 2) }
        }
    }

    // Searching

    private fun typeSearch() {
        query.requestFocus()
        getSystemService(InputMethodManager::class.java).showSoftInput(query, 0)
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(query.windowToken, 0)
        query.clearFocus()
    }

    private val askSuggestions = Runnable {
        val words = query.text.toString().trim()
        val mine = ++suggestNumber
        if (words.isEmpty()) return@Runnable if (lastSearch.isEmpty()) showSuggestions(emptyList()) else clearSearch()
        lookups.execute {
            val found = runCatching { YouTube.suggest(words) }.getOrDefault(emptyList())
            runOnUiThread { if (mine == suggestNumber) showSuggestions(found) }
        }
    }

    private fun showSuggestions(found: List<String>) {
        suggestions = found
        suggesting = found.isNotEmpty()
        draw()
        updateBack()
    }

    /** Back to the start of the Search page. */
    private fun clearSearch() {
        query.setText("")
        query.removeCallbacks(askSuggestions)
        searchNumber++
        suggestNumber++
        suggesting = false
        lastSearch = ""
        albums = emptyList()
        others = emptyList()
        pick(null)
        more = null
        loadingMore = false
        findViewById<SwipeRefreshLayout>(R.id.searchReload).isRefreshing = false
        searchStart.draw()
        draw()
        updateBack()
    }

    /** Opens an album without searching for it. */
    fun showAlbum(one: Album) {
        hideKeyboard()
        query.setText(one.name)
        query.removeCallbacks(askSuggestions)
        searchNumber++
        suggestNumber++
        suggesting = false
        lastSearch = one.name
        albums = listOf(one)
        others = emptyList()
        more = null
        loadingMore = false
        openAlbum(one)
        updateBack()
    }

    /** Searches from wherever the person is, going to Search first. */
    fun searchFrom(words: String) { show(Page.SEARCH); search(words) }

    fun search(words: String, remember: Boolean = true) {
        val text = words.trim()
        if (text.isEmpty()) return
        if (remember) searchStart.remember(text)
        hideKeyboard()
        query.setText(text)
        query.removeCallbacks(askSuggestions)
        suggestNumber++ // drop suggestions still on their way
        suggesting = false
        albums = emptyList()
        others = emptyList()
        pick(null)
        more = null
        note = "Searching…"
        lastSearch = text
        draw()
        updateBack()
        runSearch(reload = false)
    }

    private fun runSearch(reload: Boolean) {
        val text = lastSearch
        val mine = ++searchNumber
        lookups.execute {
            val found = runCatching { YouTube.search(text, film = true) }
            runOnUiThread {
                if (isDestroyed || mine != searchNumber) return@runOnUiThread
                findViewById<SwipeRefreshLayout>(R.id.searchReload).isRefreshing = false
                val page = found.getOrNull()
                val songs = page?.albums?.firstOrNull()?.songs.orEmpty() + page?.songs.orEmpty()
                val worse = songs.none { it.art.isNotEmpty() } && results.any { it.art.isNotEmpty() }
                if (reload) reloaded(found.isFailure)
                if (reload && (found.isFailure || worse)) return@runOnUiThread
                albums = page?.albums.orEmpty()
                others = page?.songs.orEmpty()
                pick(albums.firstOrNull())
                more = page?.more
                loadingMore = false
                moreFailed = false
                note = if (found.isFailure) "Search failed. Check your internet, then drag down to try again." else "No songs found. Try other words."
                draw()
                findViewById<ListView>(R.id.results).run { setSelection(0); scheduleLayoutAnimation() }
            }
        }
    }

    /** Adds the next results when the end of the list comes near. */
    private fun loadMore() {
        val from = more ?: return
        if (loadingMore || moreFailed) return
        loadingMore = true
        drawMore()
        val mine = searchNumber
        lookups.execute {
            val found = runCatching { YouTube.more(from) }
            runOnUiThread {
                if (isDestroyed || mine != searchNumber) return@runOnUiThread
                loadingMore = false
                found.onSuccess {
                    val known = results.map { song -> song.id }.toSet()
                    val fresh = it.songs.filter { song -> song.id !in known }
                    others = others + fresh
                    pick(album)
                    more = if (fresh.isEmpty()) null else it.more
                }.onFailure { moreFailed = true }
                draw()
            }
        }
    }

    private fun drawMore() {
        findViewById<View>(R.id.moreSpinner).visibility = if (loadingMore) View.VISIBLE else View.GONE
        findViewById<View>(R.id.moreFailed).visibility = if (moreFailed && more != null) View.VISIBLE else View.GONE
    }

    /** Shows this film's songs above the other results. */
    private fun pick(chosen: Album?) {
        album = chosen
        val inAlbum = chosen?.songs.orEmpty().map { it.id }.toSet()
        results = chosen?.songs.orEmpty() + others.filter { it.id !in inAlbum }
    }

    private fun openAlbum(chosen: Album) {
        pick(chosen)
        draw()
        if (chosen.songs.isNotEmpty()) return
        val mine = searchNumber
        lookups.execute {
            val found = runCatching { Music.open(Music.Listed(chosen.id, chosen.name, "", "", chosen.art)).songs }
            runOnUiThread {
                if (isDestroyed || mine != searchNumber) return@runOnUiThread
                val songs = found.getOrDefault(emptyList())
                if (songs.isEmpty() && albums.size == 1) return@runOnUiThread runSearch(reload = false) // the search says what is wrong, or finds it
                if (songs.isEmpty()) return@runOnUiThread say("Could not open this album. Tap it to try again.")
                val full = chosen.copy(songs = songs)
                albums = albums.map { if (it.id == chosen.id) full else it }
                if (album?.id == chosen.id) pick(full)
                draw()
            }
        }
    }

    private var drawnAlbums = listOf<Album>()

    /** The covers of all films with this name, when there are several. */
    private fun drawAlbums() {
        val row = findViewById<LinearLayout>(R.id.albums)
        (row.parent as View).visibility = if (albums.size > 1) View.VISIBLE else View.GONE
        if (drawnAlbums.map { it.id } != albums.map { it.id }) {
            row.removeAllViews()
            (row.parent as HorizontalScrollView).scrollTo(0, 0)
            if (albums.size > 1) for (one in albums) row.addView(layoutInflater.inflate(R.layout.album_card, row, false).apply {
                findViewById<TextView>(R.id.name).text = one.name
                findViewById<TextView>(R.id.by).text = one.about
                findViewById<ImageView>(R.id.art).let { it.clipToOutline = true; showCover(it, Song(one.id, one.name, "", 0, one.art), 240) }
                setOnClickListener { Haptics.play(Haptics.Kind.TAP); albums.firstOrNull { it.id == one.id }?.let(::openAlbum) }
            })
        }
        drawnAlbums = albums
        for ((index, one) in albums.withIndex()) row.getChildAt(index)?.isSelected = one.id == album?.id
    }

    private fun drawAlbum() {
        drawAlbums()
        findViewById<View>(R.id.albumHead).visibility = if (album == null) View.GONE else View.VISIBLE
        val album = album ?: return
        text(R.id.albumName, album.name)
        val size = if (album.songs.isEmpty()) "Loading songs…" else if (album.songs.size == 1) "1 song" else "${album.songs.size} songs"
        text(R.id.albumSize, if (album.about.isEmpty()) "Album, $size" else "${album.about}\n$size")
        findViewById<View>(R.id.albumPlay).isEnabled = album.songs.isNotEmpty()
        findViewById<View>(R.id.albumDownload).isEnabled = album.songs.isNotEmpty()
        showCover(findViewById(R.id.albumArt), (album.songs.firstOrNull() ?: Song(album.id, album.name, "", 0)).copy(art = album.art), 360)
    }

    // Home

    private var homeShown: List<Any?>? = null
    private var rowMissing = false // a row could not be loaded, so it is tried again the next time
    private var quickAt = 0L // when Quick picks were last worked out, also when nothing was found

    private var homeList = listOf<Pair<String, String>>() // all rows Home can have, worked out when it is drawn

    /** Everything Home is made of, the rows last. While it stays the same, the page is left alone. */
    private fun homeNow(): List<Any?> {
        fun ids(songs: List<Song>) = songs.take(ROW_SONGS + 1).map { it.id }
        val rows = homeList.take(rowsShown)
        return listOf(
            languages, signIn.card() != null, Mood.now(), canPick, canSuggest, ids(Store.recent), ids(Store.most), ids(Store.liked),
            ids(Recommend.forgotten(Store.heard.values, Store.hidden.map { it.id }.toSet())), rows
        )
    }
    private val quickIsOld get() = isOld(QUICK) && System.currentTimeMillis() - quickAt >= 2 * 3600_000L

    /** With [again] the page is made again in any case. Otherwise only when something on it changed, or a row could not be loaded. */
    private fun drawHome(again: Boolean = true) {
        val home = findViewById<LinearLayout>(R.id.home)
        taste = Taste.now()
        languages = listening()
        homeList = homeRows(languages)
        val now = homeNow()
        if (!again && home.childCount > 0 && !rowMissing && !(canPick && quickIsOld) && now == homeShown) return
        homeShown = now
        rowMissing = false
        home.removeAllViews()
        val top = LinearLayout(this).apply { gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(dp(20), dp(20), dp(20), dp(4)) }
        top.addView(heading("Home", 34f).apply { setPadding(0, 0, 0, 0); ViewCompat.setAccessibilityHeading(this, true) }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(TextView(this).apply {
            text = DriveBackup.account.take(1).uppercase().ifEmpty { "O" }
            textSize = 17f; gravity = android.view.Gravity.CENTER; setTextColor(accent()); setTypeface(typeface, android.graphics.Typeface.BOLD)
            setBackgroundResource(R.drawable.avatar)
            contentDescription = "Library and account"
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); show(Page.PLAYLIST) }
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        home.addView(top)

        signIn.card()?.let(home::addView)

        Mood.now()?.let { mood -> foundShelf(home, "For your ${mood.title.lowercase()} mood", rowFor(mood)) }
        if (quickIsOld) { shelves.remove(QUICK); quickAt = System.currentTimeMillis() }
        if (canPick) foundShelf(home, "Quick picks", QUICK)
        if (canSuggest) foundShelf(home, "Made for you", FOR_YOU)
        val recent = Store.recent
        if (recent.isNotEmpty()) shelf(home, "Recently played", Shelf(recent, null), LibraryPage.RECENT)
        val most = Store.most
        if (most.size > 2) shelf(home, "Most played", Shelf(most, null), LibraryPage.MOST)
        val forgotten = Recommend.forgotten(Store.heard.values, Store.hidden.map { it.id }.toSet())
        if (forgotten.size > 2) { shelves[FORGOTTEN] = Shelf(forgotten, null); shelf(home, "Forgotten favourites", shelves[FORGOTTEN], LibraryPage.ROW + FORGOTTEN) }
        val liked = Store.liked
        if (liked.isNotEmpty()) shelf(home, "Liked songs", Shelf(liked, null), LibraryPage.LIKED)
        for ((title, words) in homeList.take(rowsShown)) if (words != Mood.now()?.let(::rowFor)) foundShelf(home, title, words)
        home.post { addHomeRows() }
    }

    /** Looks up the next rows only when they come near, which saves data. */
    private fun addHomeRows() {
        val home = findViewById<LinearLayout>(R.id.home)
        val window = home.parent as View
        val rows = homeList
        while (page == Page.HOME && rowsShown < rows.size && home.height > 0 && !home.isLayoutRequested && home.height - window.scrollY - window.height < dp(400)) {
            val (title, words) = rows[rowsShown++]
            foundShelf(home, title, words)
            homeShown = homeShown?.dropLast(1)?.plusElement(rows.take(rowsShown))
        }
    }

    /** Rows of Home far from what is on the screen are not drawn and let go of their pictures. They get them back before they are seen again. */
    private fun placeCovers(margin: Int = findViewById<View>(R.id.root).height * 3 / 4) {
        val home = findViewById<LinearLayout>(R.id.home)
        val window = home.parent as View
        if (home.isLayoutRequested || window.height == 0) return
        for (i in 0 until home.childCount) {
            val row = home.getChildAt(i) as? SidewaysScroll ?: continue
            val near = row.bottom > window.scrollY - margin && row.top < window.scrollY + window.height + margin
            if (near == row.near) continue
            row.near = near
            val cards = row.getChildAt(0) as? ViewGroup ?: continue
            cards.visibility = if (near) View.VISIBLE else View.INVISIBLE // otherwise the phone goes through all of them for each frame
            for (j in 0 until cards.childCount) cards.getChildAt(j).let { card -> (card.tag as? Song)?.let { cardCover(card, it, near) } }
        }
    }
    private fun cardCover(card: View, song: Song, near: Boolean) {
        val art = card.findViewById<ImageView>(R.id.art) ?: return
        if (near) showCover(art, song, if (Phone.light) 240 else 360) else { art.tag = null; art.setImageDrawable(null) }
    }

    private fun foundShelf(home: LinearLayout, title: String, words: String) {
        if (words !in shelves) savedShelf(words)?.let { shelves[words] = it }
        val known = shelves[words]
        val mood = moodOf(words)
        val row = shelf(home, title, known, LibraryPage.ROW + words, mood)
        // The app's own rows leave when there is nothing to put in them.
        fun hideEmpty() { if (words.startsWith("@") && shelves[words]?.songs?.isEmpty() == true) (row.parent as View).let { it.visibility = View.GONE; home.getChildAt(home.indexOfChild(it) - 1)?.visibility = View.GONE } }
        if (known != null) hideEmpty()
        else loadShelf(words) { failed ->
            shelves[words]?.let { if (row.isAttachedToWindow) { fillRow(row, it, mood); hideEmpty() } }
            if (failed) rowMissing = true
            if (failed && !shelvesFailed) {
                shelvesFailed = true
                say("Could not load songs. Check your internet, then drag down to reload.", long = true)
            }
        }
    }

    /** Looks up what goes well after a song, unless it is still remembered. */
    private fun learn(song: Song) {
        if (!Links.isFresh(song.id)) Links.put(song.id, names.sameLanguage(YouTube.similar(song.id), song))
    }

    /** One of the app's own rows. Most of it is worked out from what is remembered, with a few new lookups each time. */
    private fun suggested(words: String, taste: Taste, who: Listening): Results {
        val songs = when {
            words.startsWith(BLEND) -> words.removePrefix(BLEND).let { template ->
                // One language failing to load does not lose the others, but all of them failing is told.
                val found = Recommend.byListening(chosenLanguages, taste.favourites.take(100).map { names.languagesOf(it) to (taste.weights[it.id] ?: 0.0) })
                    .map { name -> runCatching { YouTube.search(template.format(name), film = false).songs } }
                if (found.all { it.isFailure }) found.first().getOrThrow()
                Recommend.blend(found.map { it.getOrDefault(emptyList()).filter(who::allows) })
            }
            words == QUICK -> {
                if (who.loved.take(60).none { Links[it.first.id] != null }) who.loved.take(2).forEach { runCatching { learn(it.first) } } // the first time, there is nothing new to mix in yet
                Recommend.quick(who, Links::get)
            }
            words.startsWith(LIKE) -> words.removePrefix(LIKE).let { id -> who.loved.firstOrNull { it.first.id == id }?.first }?.let { learn(it); Recommend.like(it, who, Links::get) }.orEmpty()
            words.startsWith(MIX) -> words.removePrefix(MIX).let { singer ->
                who.loved.filter { (song, _) -> Taste.singers(song).any { it.equals(singer, true) } }.take(2).forEach { learn(it.first) }
                Recommend.mix(singer, who, Links::get)
            }
            else -> {
                who.loved.take(25).map { it.first }.filter { !Links.isFresh(it.id) }.shuffled().take(3).forEach(::learn)
                Recommend.discover(who, Links::get).ifEmpty { null } ?: starter(taste, who)
            }
        }
        return Results(emptyList(), songs, null)
    }

    /** Until enough was played, the singers chosen at the start fill in. */
    private fun starter(taste: Taste, who: Listening): List<Song> {
        val lists = taste.singers.take(6).shuffled().take(3).map { YouTube.search("$it songs", film = false).songs }
        val mixed = (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
        return taste.rank(mixed.filter { who.allows(it) && !who.knows(it) }.distinctBy { Films.withoutNotes(it.title) }).take(40)
    }

    private fun loadShelf(words: String, done: (failed: Boolean) -> Unit) {
        val taste = taste
        val who = if (words.startsWith("@")) Listening.now(taste, fits(chosenLanguages)) else null
        lookups.execute { loadShelf(words, runCatching { if (who != null) suggested(words, taste, who) else YouTube.search(words, film = false) }, done) }
    }

    private fun loadShelf(words: String, found: Result<Results>, done: (failed: Boolean) -> Unit) {
        runOnUiThread {
            if (isDestroyed) return@runOnUiThread
            if (found.isFailure && words !in shelves) savedShelf(words, old = true)?.let { shelves[words] = it } // without internet, yesterday's songs are better than none
            found.onSuccess { page ->
                // Real songs are not swapped for ordinary uploads while YouTube limits song searches.
                val worse = page.songs.none { it.art.isNotEmpty() } && shelves[words]?.songs.orEmpty().any { it.art.isNotEmpty() }
                if (page.songs.isNotEmpty() && !worse || words !in shelves) shelves[words] = Shelf(page.songs, page.more).also { saveShelf(words, it) }
            }
            done(found.isFailure)
        }
    }

    // Drag down to reload

    private fun setUpReload() {
        for (id in listOf(R.id.homePage, R.id.searchReload)) findViewById<SwipeRefreshLayout>(id).apply {
            setColorSchemeColors(accent())
            setProgressBackgroundColorSchemeColor(getColor(R.color.panel))
            // The circle's picture is changed for flowing strands.
            for (i in 0 until childCount) (getChildAt(i) as? ImageView)?.setImageDrawable(LiquidDrawable(themed(R.attr.shineFrom), themed(R.attr.shineTo)))
        }
        val search = findViewById<SwipeRefreshLayout>(R.id.searchReload)
        search.setOnChildScrollUpCallback { _, _ -> suggesting || lastSearch.isEmpty() || findViewById<View>(R.id.results).canScrollVertically(-1) }
        search.setOnRefreshListener { runSearch(reload = true) }
        val home = findViewById<SwipeRefreshLayout>(R.id.homePage)
        home.setOnRefreshListener {
            shelvesFailed = false
            rowsShown = FIRST_ROWS // the rows further down are looked up again when they are reached
            val rows = homeList.map { it.second }.take(rowsShown) + listOfNotNull(FOR_YOU.takeIf { canSuggest }, QUICK.takeIf { canPick })
            var left = rows.size
            var failed = false
            for (words in rows) loadShelf(words) {
                failed = failed || it
                if (--left == 0) { home.isRefreshing = false; if (page == Page.HOME) drawHome(); reloaded(failed) }
            }
        }
    }

    private fun reloaded(failed: Boolean) {
        val until = YouTube.songsPausedUntil
        if (failed) say("Could not reload. Check your internet and try again.")
        else if (until > System.currentTimeMillis()) say("YouTube is limiting song searches. Album covers can come back after ${android.text.format.DateFormat.getTimeFormat(this).format(until)}.", long = true)
    }

    private val chosenLanguages get() = Store.choices.languages.ifEmpty { names.languages }
    private var languages = listOf<String>() // the chosen ones, the most listened to first
    private val language get() = languages.firstOrNull() ?: chosenLanguages[0]

    private fun listening(): List<String> = Recommend.byListening(chosenLanguages, taste.favourites.take(100).map { names.languagesOf(it) to (taste.weights[it.id] ?: 0.0) })

    /** A song in a language the person did not choose is suggested much less. Most songs do not tell, and count in full. */
    private fun fits(chosen: List<String>): (Song) -> Double = { song -> names.languagesOf(song).let { if (it.isEmpty() || it.any(chosen::contains)) 1.0 else 0.35 } }

    /** A row's search words: for one language, or for all of them blended. */
    private fun rowWords(template: String) = if (languages.size > 1) BLEND + template else template.format(language)
    private val canPick get() = taste.favourites.size >= 4
    private val canSuggest get() = taste.favourites.isNotEmpty() || taste.singers.isNotEmpty()
    /**
     * Where there is more than one language: rows that blend them all, and rows of each on its own. The moods the person
     * plays most come first, with their singers and actors in between.
     */
    private fun homeRows(all: List<String>): List<Pair<String, String>> {
        val trending = MOODS[0]
        val start = buildList {
            if (all.size > 1) add("Trending mix" to BLEND + trending.second)
            for (name in all) add(trending.first.format(name) to trending.second.format(name))
        }
        val moods = MOODS.drop(1).sortedByDescending { taste.moods[it.third] ?: 0.0 }.flatMap { (title, words, _) ->
            buildList {
                if (all.size > 1) add(blendTitle(title) to BLEND + words)
                for (name in all) add(title.format(name) to words.format(name))
            }
        }.iterator()
        fun mine(name: String) = all.any { !names.elsewhere(name, it) }
        val singers = taste.singers.filter(::mine).take(6).map { "More from $it" to "$it songs" }.iterator()
        val actors = Store.choices.actors.filter(::mine).map { "Songs from $it films" to "$it hit film songs" }.iterator()
        // Other favourites take their turn each day.
        val day = kotlin.random.Random(System.currentTimeMillis() / (24 * 3600_000))
        val loved = taste.favourites.filter { Recommend.isSong(it) && it.art.isNotEmpty() && !Store.isHidden(it) }
        val likes = loved.take(12).shuffled(day).take(3).map { "Because you like ${it.title.substringBefore(" (").substringBefore(" [")}" to LIKE + it.id }
        val mixes = loved.take(60).flatMap { Taste.singers(it) }.groupingBy { it }.eachCount().filter { it.value >= 3 && mine(it.key) }.entries.sortedByDescending { it.value }.take(3).map { "${it.key} mix" to MIX + it.key }
        val own = (0 until 3).flatMap { listOfNotNull(likes.getOrNull(it), mixes.getOrNull(it)) }.iterator()
        return buildList {
            addAll(start)
            while (own.hasNext() || moods.hasNext() || singers.hasNext() || actors.hasNext()) for (from in listOf(own, singers, actors, moods)) if (from.hasNext()) add(from.next())
        }
    }

    private fun blendTitle(title: String) = when {
        title.startsWith("New") -> "New songs mix"
        else -> title.replace("%s", "").trim().replace("  ", " ").replaceFirstChar { it.uppercase() } + " mix"
    }

    /** Titles and search words for the tiles of the Search page. */
    val browse get() = MOODS.map { it.first.format(language) to it.second.format(language) }

    private fun moodOf(words: String) = MOODS.firstOrNull { row -> row.third.isNotEmpty() && (words == BLEND + row.second || languages.any { row.second.format(it) == words }) }?.third

    /** Home rows are kept for a day, so opening the app does not search YouTube each time. */
    private val shelfStore by lazy { getSharedPreferences("home", MODE_PRIVATE) }
    private fun savedShelf(words: String, old: Boolean = false): Shelf? {
        if (words !in shelfStore) return null
        if (!old && System.currentTimeMillis() - shelfStore.getLong("$words at", 0) >= 24 * 3600 * 1000L) return null
        return Shelf(readSongs(shelfStore.getString(words, null)), shelfStore.getString("$words more", null)?.let { More(token = it) })
    }
    private fun isOld(words: String) = System.currentTimeMillis() - shelfStore.getLong("$words at", 0) >= 2 * 3600_000L
    private fun saveShelf(words: String, shelf: Shelf) {
        if (shelf.songs.isEmpty() || !words.startsWith("@") && shelf.songs.none { it.art.isNotEmpty() }) return
        shelfStore.edit().putString(words, org.json.JSONArray(shelf.songs.map { it.toJson() }).toString()).putString("$words more", shelf.more?.token)
            .putLong("$words at", System.currentTimeMillis()).apply {
                // Rows about other songs and singers come and go.
                for ((key, at) in shelfStore.all) if (key.startsWith("@") && key.endsWith(" at") && at is Long && System.currentTimeMillis() - at > 3 * 24 * 3600_000L) key.removeSuffix(" at").let { remove(it); remove("$it more"); remove(key) }
            }.apply()
    }

    private fun shelf(home: LinearLayout, title: String, songs: Shelf?, key: String, mood: String? = null): LinearLayout {
        // A row shows at most 10 songs. "More" opens the full list.
        val open = layoutInflater.inflate(R.layout.forward, home, false)
        val head = LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(heading(title, 22f).apply { setPadding(dp(20), dp(20), 0, dp(8)) }, LinearLayout.LayoutParams(-2, -2))
            addView(open)
        }
        open.contentDescription = "More: $title"
        for (view in listOf(head, open)) view.setOnClickListener { if (open.visibility == View.VISIBLE) { Haptics.play(Haptics.Kind.TAP); library.openRow(key, title) } }
        home.addView(head)
        val row = LinearLayout(this).apply { tag = open; setPadding(dp(12), 0, dp(12), 0); minimumHeight = dp(180) }
        if ((0 until home.childCount).none { home.getChildAt(it) is SidewaysScroll }) row.setTag(R.id.home, true) // the first row stands out
        home.addView(sideways(row))
        songs?.let { fillRow(row, it, mood) }
        return row
    }

    /** Shows a few songs, and up to ROW_SONGS while the row is scrolled sideways. The full list looks up more. */
    private fun fillRow(row: LinearLayout, shelf: Shelf, mood: String? = null) {
        row.removeAllViews()
        shelf.mood = mood
        fun add() {
            (row.tag as View).visibility = if (shelf.songs.size > ROW_SONGS || shelf.more != null) View.VISIBLE else View.INVISIBLE
            if (mood != null) for (song in shelf.songs) Store.moods.putIfAbsent(song.id, mood)
            for (song in shelf.songs.take(ROW_SONGS).drop(row.childCount).take(6)) row.addView(layoutInflater.inflate(R.layout.card, row, false).apply {
                findViewById<TextView>(R.id.name).text = song.title
                findViewById<TextView>(R.id.by).text = song.channel
                findViewById<View>(R.id.art).clipToOutline = true
                if (row.getTag(R.id.home) == true) {
                    val wide = resources.getDimensionPixelSize(R.dimen.card_first)
                    layoutParams.width = wide
                    findViewById<View>(R.id.art).layoutParams.run { width = wide - dp(24); height = wide - dp(24) }
                    findViewById<TextView>(R.id.name).textSize = 18f
                    findViewById<TextView>(R.id.by).textSize = 14f
                }
                tag = song
                cardCover(this, song, (row.parent as? SidewaysScroll)?.near != false)
                setOnClickListener { Haptics.play(Haptics.Kind.TAP); playNow(song) }
                setOnLongClickListener { Haptics.play(Haptics.Kind.TAP); showOptions(song); true }
            })
        }
        add()
        val window = row.parent as SidewaysScroll
        row.addOnLayoutChangeListener { _, left, _, right, _, oldLeft, _, oldRight, _ -> if (right - left > oldRight - oldLeft) window.post { window.grown() } }
        window.setOnScrollChangeListener { _, x, _, _, _ ->
            if (row.isLayoutRequested || row.width - x - window.width > dp(320)) return@setOnScrollChangeListener
            if (row.childCount < minOf(ROW_SONGS, shelf.songs.size)) add()
        }
    }

    private fun loadMoreOf(shelf: Shelf, done: () -> Unit) {
        val from = shelf.more ?: return
        if (shelf.loading) return
        shelf.loading = true
        lookups.execute {
            val found = runCatching { YouTube.more(from) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                shelf.loading = false
                val known = shelf.songs.map { it.id }.toSet()
                val fresh = found.getOrNull()?.songs.orEmpty().filter { it.id !in known }
                shelf.songs = shelf.songs + fresh
                shelf.more = if (fresh.isEmpty()) null else found.getOrNull()?.more
                shelf.mood?.let { mood -> for (song in fresh) Store.moods.putIfAbsent(song.id, mood) }
                done()
            }
        }
    }

    fun songsOf(words: String) = shelves[words]?.songs
    fun loadMoreOf(words: String, done: () -> Unit) { shelves[words]?.let { loadMoreOf(it, done) } }

    fun heading(words: String, size: Float) = TextView(this, null, 0, R.style.Heading).apply {
        text = words
        textSize = size
        setPadding(dp(20), dp(20), dp(20), dp(8))
    }

    fun sideways(row: View) = SidewaysScroll(this).apply { isHorizontalScrollBarEnabled = false; addView(row) }
    fun dp(size: Int) = (size * resources.displayMetrics.density).toInt()

    private fun roomBelow(room: Int) {
        findViewById<View>(R.id.home).updatePadding(bottom = dp(16) + room)
        for (id in listOf(R.id.results, R.id.searchStart, R.id.suggestions)) findViewById<View>(id).updatePadding(bottom = room)
        library.setRoom(room)
    }

    // Drawing

    private fun draw() {
        library.draw()
        findViewById<View>(R.id.suggestions).visibility = if (suggesting) View.VISIBLE else View.GONE
        findViewById<View>(R.id.searchStart).visibility = if (!suggesting && lastSearch.isEmpty()) View.VISIBLE else View.GONE
        text(R.id.note, if (suggesting || results.isNotEmpty() || lastSearch.isEmpty()) "" else note)
        drawAlbum()
        drawMore()
        findViewById<ImageButton>(R.id.openParty).isSelected = Party.role != Party.Role.NONE
        text(R.id.partyNote, Party.words())
        findViewById<View>(R.id.partyNote).run { visibility = if (Party.words().isEmpty()) View.GONE else View.VISIBLE }
        val song = player?.currentMediaItem?.toSong()
        // The lists are filled again only when something in them changed, so scrolling is not disturbed.
        val inLists = listOf(System.identityHashCode(results), System.identityHashCode(suggestions), System.identityHashCode(album), song?.id, System.identityHashCode(Downloads.songs))
        if (inLists != drawnLists) { drawnLists = inLists; resultAdapter.notifyDataSetChanged(); suggestionAdapter.notifyDataSetChanged() }

        val mini = findViewById<View>(R.id.mini)
        if ((song != null) != (mini.visibility == View.VISIBLE)) {
            mini.visibility = if (song == null) View.GONE else View.VISIBLE
            mini.alpha = 0f
            mini.animate().alpha(1f).setDuration(300)
        }
        if (song == null) {
            if (playerOpen && player != null) openPlayer(false)
            if (player != null) openCalm(false)
            showHud()
            return
        }
        val on = player!!.isOn()
        val liked = Store.isLiked(song)
        for (id in listOf(R.id.miniLike, R.id.fullLike)) findViewById<ImageButton>(id).apply {
            setImageResource(if (liked) R.drawable.ic_heart else R.drawable.ic_heart_line)
            contentDescription = if (liked) "Remove from liked songs" else "Like"
            if (id == R.id.miniLike) imageTintList = android.content.res.ColorStateList.valueOf(if (liked) accent() else getColor(R.color.text))
        }
        findViewById<ImageButton>(R.id.shuffle).apply { isSelected = shuffled; alpha = if (shuffled) 1f else 0.7f; contentDescription = if (shuffled) "Shuffle is on" else "Shuffle is off" }
        findViewById<ImageButton>(R.id.repeat).apply {
            val mode = player!!.repeatMode
            isSelected = mode != Player.REPEAT_MODE_OFF
            alpha = if (isSelected) 1f else 0.7f
            setImageResource(if (mode == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat)
            contentDescription = when (mode) { Player.REPEAT_MODE_ALL -> "Repeating all songs"; Player.REPEAT_MODE_ONE -> "Repeating this song"; else -> "Repeat is off" }
        }
        val by = if (on && player!!.playbackState == Player.STATE_BUFFERING) "Loading…" else song.channel
        for (id in listOf(R.id.miniTitle, R.id.fullTitle, R.id.calmTitle)) text(id, song.title)
        for (id in listOf(R.id.miniBy, R.id.fullBy, R.id.calmBy)) text(id, by)
        showCover(findViewById(R.id.miniArt), song, 160)
        drawArt(song)
        if (on != shownOn) {
            for (id in listOf(R.id.play, R.id.miniPlay)) findViewById<ImageButton>(id).apply {
                showPlaying(on)
                contentDescription = if (on) "Pause" else "Play"
                if (shownOn != null) Motion.pop(this, 0.84f)
            }
            val size = if (on) 1f else 0.88f
            Motion.scale(findViewById(R.id.fullArt), size, Motion.SCREEN)
            shownOn = on
        }
        showBackdrop(song)
        loadLyrics()
        val before = !Party.isGuest && player!!.hasPreviousMediaItem()
        val more = !Party.isGuest && player!!.hasNextMediaItem()
        for ((id, enabled) in listOf(R.id.prev to before, R.id.next to more, R.id.miniNext to more)) {
            findViewById<View>(id).apply { isEnabled = enabled; alpha = if (enabled) 1f else 0.35f }
        }
        if (calm.isOpen) showCover(findViewById(R.id.calmArt), song, bigCover)
        showHud()
        tick()
    }

    private fun position() {
        val song = player?.currentMediaItem?.toSong() ?: return
        val length = player!!.duration.takeIf { it > 0 }?.div(1000) ?: song.seconds
        val at = player!!.currentPosition / 1000
        placeBar()
        if (calm.isOpen) return calm.place(at.toInt(), length.toInt(), player?.isOn() == true)
        if (!playerOpen) return // only what is on screen is renewed
        text(R.id.length, clock(length))
        text(R.id.timerLeft, SleepTimer.words())
        findViewById<View>(R.id.timer).run { if (isSelected != SleepTimer.isOn) isSelected = SleepTimer.isOn }
        if (seeking) return
        seek.max = length.toInt().coerceAtLeast(1)
        seek.progress = at.toInt()
        text(R.id.at, clock(at))
    }

    // The beat

    private val glow by lazy { findViewById<GlowView>(R.id.glow) }
    private val miniBar by lazy { findViewById<ShineBar>(R.id.miniProgress) }
    private var strength = 0f
    private val beat = Runnable { followBeat() }
    private val beatOn get() = prefs.getBoolean("beat", !Phone.light) && ValueAnimator.areAnimatorsEnabled()

    private var beatBright = 0f
    private var beatFull = true
    private var beatMini = true
    private var beatFelt = false
    private var lastHit = 0L
    private var lastTouch = 0f
    private var beatCurve = 1f // above 1 only hard hits light up, below 1 soft ones do too
    private var artColour: Int? = null
    private var tones: Pair<Int, Int>? = null
    private var toning: ValueAnimator? = null

    /** Takes the screens over to the colours of a new cover, a step at a time. */
    private fun tone(next: Pair<Int, Int>) {
        val waves = findViewById<WavesView>(R.id.waves)
        val from = tones ?: (themed(R.attr.shineFrom) to themed(R.attr.shineTo))
        toning?.cancel()
        fun paint(part: Float) {
            val mix = android.animation.ArgbEvaluator()
            val now = (mix.evaluate(part, from.first, next.first) as Int) to (mix.evaluate(part, from.second, next.second) as Int)
            tones = now
            waves.song = now
        }
        if (!Motion.on || Phone.light) return paint(1f).also { Glass.renew(window.decorView) }
        var step = 0
        toning = ValueAnimator.ofFloat(0f, 1f).setDuration(600).apply {
            // Six steps: the glass over the waves is drawn again for each.
            addUpdateListener { val now = (it.animatedFraction * 6).toInt(); if (now != step) { step = now; paint(now / 6f); Glass.renew(window.decorView) } }
            start()
        }
    }

    /** The beat lights take the colour of the song's picture, or the colour chosen for the app. */
    private fun paintGlow() {
        val colour = artColour.takeIf { prefs.getInt("beat colour", 0) == 0 } ?: glow()
        glow.color = colour
        miniGlow.color = colour
    }

    private fun readBeat() {
        beatBright = if (beatOn) listOf(0.35f, 0.65f, 1f)[prefs.getInt("beat strength", 1).coerceIn(0, 2)] else 0f
        beatFull = prefs.getBoolean("beat full", true)
        beatMini = prefs.getBoolean("beat mini", true)
        beatFelt = Haptics.possible && Haptics.on && Haptics.uses(Haptics.Kind.BEAT)
        beatCurve = Math.pow(2.0, (50 - prefs.getInt("beat sensitivity", 50)) / 25.0).toFloat()
        paintGlow()
    }

    private val miniGlow by lazy { findViewById<MiniGlow>(R.id.miniGlow) }
    private val power by lazy { getSystemService(android.os.PowerManager::class.java) }
    private var lastDrawn = 0L
    private var lastMoved = 0L

    /** The bar's place in the song, down to the millisecond, so that it glides however long the song is. */
    private fun placeBar() {
        val player = player ?: return
        val length = player.duration.takeIf { it > 0 } ?: player.currentMediaItem?.toSong()?.seconds?.times(1000) ?: return
        val part = (player.currentPosition.toFloat() / length.coerceAtLeast(1)).coerceIn(0f, 1f)
        if (playerOpen) { if (!seeking) seek.played = part } else { miniBar.played = part; miniGlow.at = part }
    }

    /** Moves everything that lives with the music in one go: the wave, the bar and the glow, which jumps up with a drum and then fades. */
    private fun followBeat() {
        seek.removeCallbacks(beat)
        val seen = beatBright > 0 && if (playerOpen) beatFull else beatMini
        val felt = beatFelt && playerOpen // the music is felt only while the full player is on the screen
        val free = player?.isPlaying == true && !settingsOpen && !mood.isOpen && !calm.isOpen
        val playing = free && (seen || felt)
        Beat.watched = playing
        val hit = if (playing) Math.pow(Beat.now().toDouble(), beatCurve.toDouble()).toFloat() else 0f
        val time = android.os.SystemClock.elapsedRealtime()
        if (felt && playing) {
            // A hit stands out from what was just felt. The bar sinks again within a fraction of a second.
            val touch = Beat.touched()
            val bar = lastTouch * Math.pow(0.5, (time - lastHit) / 180.0).toFloat()
            if (touch > 0.25f && touch > bar * 1.1f && time - lastHit >= 110) { lastHit = time; lastTouch = touch; Haptics.music(touch) }
        }
        strength = maxOf(hit, strength * Math.pow(0.9945, (time - lastDrawn).coerceIn(0, 200).toDouble()).toFloat())
        if (strength < 0.05f) strength = 0f
        lastDrawn = time
        val light = if (seen) strength * beatBright else 0f
        // A change too small to see is not drawn.
        fun differs(now: Float) = abs(now - light) > 0.04f || light == 0f && now != 0f
        if (playerOpen) { if (differs(glow.alpha)) glow.alpha = light } else if (differs(miniGlow.alpha)) { miniGlow.alpha = light }
        val animated = ValueAnimator.areAnimatorsEnabled()
        val moves = player?.isPlaying == true && animated
        seek.wave.moving = moves
        miniBar.wave.moving = moves
        // At most 25 steps a second, together with the glow: the wave and the bar move about a pixel in each.
        if (free && animated && time - lastMoved >= 38) { lastMoved = time; placeBar(); if (playerOpen) seek.wave.move(time) else miniBar.wave.move(time) }
        // In battery saver everything is slower.
        if (playing || strength > 0) seek.postDelayed(beat, if (power.isPowerSaveMode) 100 else if (Phone.light) 60 else if (playerOpen) 40 else 50) else if (free && animated) seek.postDelayed(beat, if (power.isPowerSaveMode) 150 else if (Phone.light) 80 else 50)
    }

    private val ticker = Runnable { tick() }
    private fun tick() {
        seek.removeCallbacks(ticker)
        if (player == null) return
        position()
        followLyrics()
        followBeat()
        if (player?.isPlaying == true) seek.postDelayed(ticker, if (lyricsOn && playerOpen) 200 else 1000)
    }

    /** The cover, blurred behind the full player. It is shrunk first, which also blurs it on phones without blur effects. */
    private fun showBackdrop(song: Song) {
        val url = coverUrl(song, 160)
        val kept = covers[url]
        if (kept == null || shownCover == url) return
        shownCover = url
        // An upload without an album cover has the same picture for every size, so this may be one that only the screen can read.
        val cover = if (Build.VERSION.SDK_INT >= 26 && kept.config == Bitmap.Config.HARDWARE) kept.copy(Bitmap.Config.ARGB_8888, false) ?: return else kept
        artColour = lively(Bitmap.createScaledBitmap(cover, 1, 1, true).getPixel(0, 0))
        val four = Bitmap.createScaledBitmap(cover, 2, 2, true)
        tone(lively(four.getPixel(0, 0)) to lively(four.getPixel(1, 1)))
        paintGlow()
        val view = findViewById<ImageView>(R.id.backdrop)
        val next = BitmapDrawable(resources, softened(cover))
        val old = (view.drawable as? TransitionDrawable)?.getDrawable(1) ?: getDrawable(android.R.color.transparent)!!
        view.setImageDrawable(TransitionDrawable(arrayOf(old, next)).apply { isCrossFadeEnabled = true; startTransition(600) })
    }

    /** A small, very soft copy. Blurred once for each song, so that the glow over it costs little. */
    private fun softened(cover: Bitmap): Bitmap {
        val size = 48
        val far = 7
        var from = IntArray(size * size).also { Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(cover, 16, 16, true), size, size, true).getPixels(it, 0, size, 0, 0, size, size) }
        repeat(4) { // twice across and twice down: each time the picture is also turned
            val to = IntArray(size * size)
            for (y in 0 until size) for (x in 0 until size) {
                var red = 0; var green = 0; var blue = 0
                for (i in x - far..x + far) { val color = from[y * size + i.coerceIn(0, size - 1)]; red += color shr 16 and 255; green += color shr 8 and 255; blue += color and 255 }
                val count = 2 * far + 1
                to[x * size + y] = (255 shl 24) or (red / count shl 16) or (green / count shl 8) or blue / count
            }
            from = to
        }
        return Bitmap.createBitmap(from, size, size, Bitmap.Config.ARGB_8888)
    }

    /** A brighter version of the cover's color. */
    private fun lively(color: Int): Int {
        val parts = FloatArray(3).also { android.graphics.Color.colorToHSV(color, it) }
        parts[1] = if (parts[1] < 0.12f) parts[1] else (parts[1] * 1.5f).coerceIn(0.45f, 0.85f)
        if (!isNight) parts[1] *= 0.6f // dark words are read over it
        parts[2] = 1f
        return android.graphics.Color.HSVToColor(parts)
    }

    private fun coverUrl(song: Song, size: Int) = artUrl(song.art, size) ?: uploadPicture(song.id, if (size > 400) "hq720" else "hqdefault")

    /** Reads a picture no larger than needed, which saves memory. */
    private fun decode(bytes: ByteArray, size: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        options.inJustDecodeBounds = false
        options.inSampleSize = generateSequence(1) { it * 2 }.takeWhile { minOf(options.outWidth, options.outHeight) / it >= size }.lastOrNull() ?: 1
        if (Phone.light) options.inPreferredConfig = Bitmap.Config.RGB_565
        val picture = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let(::square) ?: return null
        // The larger ones are kept only where the screen is drawn from, and not a second time. The colours are read from the small ones, which stay readable.
        return if (Build.VERSION.SDK_INT >= 28 && size > 160) picture.copy(Bitmap.Config.HARDWARE, false) ?: picture else picture
    }

    private fun loadPicture(url: String, size: Int): Bitmap? = runCatching {
        YouTube.pictures.newCall(Request.Builder().url(url).build()).execute().use { if (it.isSuccessful) decode(it.body!!.bytes(), size) else null }
    }.getOrNull()

    private fun square(it: Bitmap): Bitmap {
        // The middle square. Pictures of uploads that are 4:3 have black bars above and below, which are cut off too.
        val side = if (it.width * 3 == it.height * 4) it.height * 3 / 4 else minOf(it.width, it.height)
        return Bitmap.createBitmap(it, (it.width - side) / 2, (it.height - side) / 2, side, side)
    }

    private val bigCover get() = if (Phone.light) 600 else 1000
    /** The large cover is in memory only while the full player can be seen. */
    private fun drawArt(song: Song) = showCover(findViewById(R.id.fullArt), song, if (playerPart < 1f) bigCover else 160)

    fun showCover(view: ImageView, song: Song, size: Int) {
        val url = coverUrl(song, size)
        if (view.tag == url) return
        view.tag = url
        val ready = covers[url]
        if (ready != null) return view.setImageBitmap(ready)
        val small = if (size > 400) covers[coverUrl(song, 160)] else null // stands in until the large one is here
        if (small != null) view.setImageBitmap(small) else view.setImageResource(R.drawable.cover_empty)
        pictures.execute {
            // The connection sometimes drops, so a failed picture is tried again.
            val picture = (if (Downloads.cover(song.id) != null) runCatching { decode(Downloads.cover(song.id)!!.readBytes(), size) }.getOrNull() else null) ?: loadPicture(url, size) ?: loadPicture(url, size) ?: if ("hq720" in url) loadPicture(uploadPicture(song.id, "hqdefault"), size) else null // some uploads have no large picture
            runOnUiThread {
                if (picture != null) covers.put(url, picture)
                if (view.tag == url) {
                    if (picture != null) { view.setImageBitmap(picture); if (small == null) ValueAnimator.ofInt(0, 255).setDuration(250).apply { addUpdateListener { view.imageAlpha = it.animatedValue as Int } }.start() }
                    else if (small == null) view.tag = null
                }
                if (view.id == R.id.miniArt) player?.currentMediaItem?.let { showBackdrop(it.toSong()) }
            }
        }
    }

    private fun click(id: Int, run: () -> Unit) {
        val kind = when (id) {
            R.id.play, R.id.prev, R.id.next, R.id.miniPlay, R.id.miniNext, R.id.shuffle, R.id.repeat -> Haptics.Kind.PLAYER
            R.id.miniLike, R.id.fullLike -> Haptics.Kind.LIKE
            else -> Haptics.Kind.TAP
        }
        findViewById<View>(id).setOnClickListener { Haptics.play(kind); run() }
    }
    private fun text(id: Int, words: String) = findViewById<TextView>(id).run { if (text.toString() != words) text = words }

    private fun clock(seconds: Long): String {
        val rest = "%02d".format(seconds % 60)
        return if (seconds >= 3600) "%d:%02d:%s".format(seconds / 3600, seconds / 60 % 60, rest) else "${seconds / 60}:$rest"
    }

    val playingId get() = player?.currentMediaItem?.mediaId

    /** Fills a row with a song. [extra] replaces the line below its name. */
    fun fillSongRow(row: View, song: Song, extra: String?, onMore: () -> Unit) {
        val now = song.id == player?.currentMediaItem?.mediaId
        row.findViewById<TextView>(R.id.name).apply { text = song.title; setTextColor(if (now) accent() else getColor(R.color.text)) }
        row.findViewById<TextView>(R.id.by).text = if (extra == null) "${song.channel}  ${clock(song.seconds)}" else "$extra  ${song.channel}"
        row.findViewById<View>(R.id.saved).visibility = if (Downloads.has(song)) View.VISIBLE else View.GONE
        showCover(row.findViewById(R.id.art), song, 160)
        row.findViewById<View>(R.id.more).apply {
            contentDescription = "More options: ${song.title}"
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); onMore() }
        }
    }

    private val resultAdapter = object : BaseAdapter() {
        override fun getCount() = results.size
        override fun getItem(index: Int) = results[index]
        override fun getItemId(index: Int) = index.toLong()
        override fun getView(index: Int, old: View?, parent: ViewGroup): View {
            val row = old ?: layoutInflater.inflate(R.layout.row, parent, false).also { it.findViewById<View>(R.id.art).clipToOutline = true }
            row.setBackgroundColor(if (index < (album?.songs?.size ?: 0)) getColor(R.color.panel) else 0)
            fillSongRow(row, results[index], null) { showOptions(results[index]) }
            return row
        }
    }

    private val suggestionAdapter = object : BaseAdapter() {
        override fun getCount() = suggestions.size
        override fun getItem(index: Int) = suggestions[index]
        override fun getItemId(index: Int) = index.toLong()
        override fun getView(index: Int, old: View?, parent: ViewGroup): View {
            val row = old ?: layoutInflater.inflate(R.layout.suggestion, parent, false)
            val words = suggestions[index]
            row.findViewById<TextView>(R.id.words).text = words
            row.findViewById<View>(R.id.fill).apply {
                contentDescription = "Edit: $words"
                setOnClickListener { query.setText("$words "); query.setSelection(query.length()) }
            }
            return row
        }
    }

    private class Shelf(var songs: List<Song>, var more: More?) { var loading = false; var mood: String? = null }

    /** What stays on screen when Android redraws it for a new theme. */
    private class Kept(
        val page: Page, val albums: List<Album>, val album: Album?, val others: List<Song>, val results: List<Song>, val more: More?, val rowsShown: Int, val lastSearch: String, val note: String, val shelves: HashMap<String, Shelf>,
        val settings: Boolean, val picture: Bitmap?, val x: Float, val y: Float
    )

    companion object {
        const val SHOW_MOOD = "local.musicplayer.MOOD"
        private const val FIRST_ROWS = 2
        private const val ROW_SONGS = 10 // songs in a sideways row
        // The app's own rows. Their names start with @, unlike the words of a search.
        private const val FOR_YOU = "@for you"
        private const val QUICK = "@quick"
        private const val FORGOTTEN = "@forgotten"
        private const val LIKE = "@like "
        private const val BLEND = "@all " // a row that blends the chosen languages
        private const val MIX = "@mix "
        private var kept: Kept? = null
        private var started = false // stays true while the app is in memory
        val EASE = PathInterpolator(0.05f, 0.7f, 0.1f, 1f) // Material's emphasized motion
        val EASE_OUT = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)
        /** The rows of a language: title, words to look for, and mood */
        val MOODS = listOf(
            Triple("Trending in %s", "trending %s songs", ""), Triple("%s love songs", "%s love songs", "love"), Triple("%s party songs", "%s party songs", "party"),
            Triple("New in %s", "new %s songs", ""), Triple("%s melodies", "%s melody songs", "melody"), Triple("Sad %s songs", "sad %s songs", "sad"),
            Triple("%s dance songs", "%s dance songs", "dance"), Triple("Old %s hits", "old %s hit songs", "old"),
            Triple("%s devotional songs", "%s devotional songs", "devotional"), Triple("%s workout songs", "%s workout songs", "workout")
        )
    }
}

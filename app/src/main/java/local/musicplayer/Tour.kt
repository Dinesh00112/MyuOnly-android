package local.musicplayer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * A walk through the app itself: it goes from screen to screen, lights up one thing at a time and says what it does.
 * It can be skipped at any time. Once finished or skipped it does not come back by itself; About can start it again.
 */
class Tour(private val main: MainActivity) {
    private class Step(val title: String, val words: String, val go: () -> Unit, val at: () -> List<View?> = { emptyList() })

    private var overlay: Spotlight? = null
    private var steps = listOf<Step>()
    private var index = 0
    private var ended: () -> Unit = {}
    private var waiting = false
    val isOpen get() = overlay != null || waiting

    /** [after] runs when the tour is closed, whether it was finished or skipped. */
    fun open(after: (() -> Unit)? = null) {
        if (after != null) ended = after
        if (isOpen) return
        waiting = true
        HelpPage.close()
        main.updateBack()
        start()
    }

    /** The opening animation goes first. */
    private fun start() {
        val root = main.findViewById<ViewGroup>(R.id.root)
        if (main.findViewById<View>(R.id.splash).visibility == View.VISIBLE) { root.postDelayed(::start, 200); return }
        waiting = false
        main.tourGo(MainActivity.Page.HOME)
        steps = plan()
        index = 0
        val spot = Spotlight(main)
        overlay = spot
        root.addView(spot, FrameLayout.LayoutParams(-1, -1))
        spot.next.setOnClickListener { Haptics.play(Haptics.Kind.TAP); if (index == steps.lastIndex) end() else show(index + 1) }
        spot.back.setOnClickListener { Haptics.play(Haptics.Kind.TAP); back() }
        spot.skip.setOnClickListener { Haptics.play(Haptics.Kind.TAP); end() }
        spot.alpha = 0f
        spot.animate().alpha(1f).duration = 250
        show(0)
        main.updateBack()
    }

    fun back() { if (index > 0) show(index - 1) else end() }

    private fun end() {
        val spot = overlay ?: return
        overlay = null
        spot.stop()
        (spot.parent as ViewGroup).removeView(spot)
        Store.toured = true
        main.tourGo(MainActivity.Page.HOME)
        main.updateBack()
        DriveBackup.sync(main) {}
        ended.also { ended = {} }()
    }

    private fun show(to: Int) {
        val spot = overlay ?: return
        index = to
        val step = steps[to]
        step.go()
        spot.title.text = step.title
        spot.words.text = step.words
        spot.count.text = "${to + 1} of ${steps.size}"
        spot.back.visibility = if (to == 0) View.INVISIBLE else View.VISIBLE
        spot.skip.visibility = if (to == steps.lastIndex) View.INVISIBLE else View.VISIBLE
        spot.next.text = if (to == steps.lastIndex) "Start listening" else "Next"
        spot.point(step.at)
    }

    private fun plan(): List<Step> {
        fun id(id: Int): View? = main.findViewById(id)
        fun entry(key: String): View? = main.findViewById<ViewGroup>(R.id.entries).findViewWithTag(key)
        fun home() = main.tourGo(MainActivity.Page.HOME)
        fun search() = main.tourGo(MainActivity.Page.SEARCH)
        fun player() = main.tourGo(MainActivity.Page.HOME, player = true)
        fun profile() = main.tourGo(MainActivity.Page.PLAYLIST)
        fun settings() = main.tourGo(MainActivity.Page.PLAYLIST, settings = true)
        val playing = id(R.id.mini)?.visibility == View.VISIBLE
        val playerSteps = if (playing) listOf(
            Step("The small player", "Touch this bar to open the player. Slide it left or right to change the song.", ::home) { listOf(id(R.id.mini)) },
            Step("The player", "Slide the picture for the next or last song. Swipe up for lyrics, and down to close.", ::player) { listOf(id(R.id.fullArt)) },
            Step("Full screen, timer and queue", "Show only the song and the time, stop the music after a while, or see what plays next.", ::player) { listOf(id(R.id.openCalm), id(R.id.timer), id(R.id.openQueue)) },
            Step("Three dots", "Play a song next, put it in a playlist, share it, or choose not to have it suggested again. Songs in lists have these dots too.", ::player) { listOf(id(R.id.fullMore)) }
        ) else listOf(
            Step("The player", "Play any song and a small bar shows here. Touch it for the full player, with lyrics and a sleep timer. The three dots on a song add it to a playlist or share it.", ::home) { listOf(id(R.id.tabs)?.takeIf { it.isShown } ?: id(R.id.rail)) }
        )
        return listOf(
            Step("Home", "Songs picked for you. Touch “More” to see a whole row, and pull the page down for fresh songs.", ::home) { main.homeRow("Quick picks") },
            Step("Search", "Type a song, a singer or a film. A film opens as an album.", ::search) { listOf(id(R.id.query)) },
            Step("Find a song by listening", "Touch the microphone to name a song playing near you. It uses the Google app.", ::search) { listOf(id(R.id.listen)) }
        ) + playerSteps + listOf(
            Step("Downloads", "These songs play without internet. Five download at a time. Hold a song and drag to pause, cancel or delete many.", ::profile) { listOf(entry(LibraryPage.DOWNLOADS)) },
            Step("Liked songs", "Every song you give a heart is here. Your history is just below.", ::profile) { listOf(entry(LibraryPage.LIKED)) },
            Step("Party mode", "Play the same music on up to 10 more phones. The others scan a code to join.", ::profile) { listOf(entry(LibraryPage.PARTY)) },
            Step("My mood and queue", "See your mood from your music, with a weekly report. The queue lets you drag songs into any order.", ::profile) { listOf(entry(LibraryPage.MOOD), entry(LibraryPage.QUEUE)) },
            Step("Storage, Help and About", "See what uses space and clear it. Help has answers and this tour. About has updates and what is new.", ::profile) { listOf(entry(LibraryPage.STORAGE), entry(LibraryPage.HELP), entry(LibraryPage.ABOUT)) },
            Step("Settings", "This button opens the settings. Let’s look inside.", ::profile) { listOf(id(R.id.openSettings)) },
            Step("Your look", "Pick a dark or light theme and your own colour.", ::settings) { listOf(id(R.id.themes), id(R.id.colours)) },
            Step("Sound quality", "Lower quality uses less data.", ::settings) { listOf(id(R.id.qualityChips)) },
            Step("Keep your library safe", "Sign in with Google to back it up to your own Drive, or save it as a file.", ::settings) { listOf(id(R.id.driveRow), id(R.id.saveBackup), id(R.id.restoreBackup)) },
            Step("That’s all", "To see this again, open Profile, then Help, then “Take the tour”.", ::home)
        )
    }
}

/** Dims the screen except for the thing being shown, rings it, and floats the card beside it. It takes every touch. */
private class Spotlight(context: Context) : FrameLayout(context) {
    private val card: View = inflate(context, R.layout.tour_card, null)
    val title: TextView = card.findViewById(R.id.tourTitle)
    val words: TextView = card.findViewById(R.id.tourWords)
    val count: TextView = card.findViewById(R.id.tourStep)
    val next: Button = card.findViewById(R.id.tourNext)
    val back: Button = card.findViewById(R.id.tourBack)
    val skip: Button = card.findViewById(R.id.tourSkip)

    private val density = resources.displayMetrics.density
    private fun dp(size: Int) = size * density
    private var targets: () -> List<View?> = { emptyList() }
    private var goal: RectF? = null
    private var lit: RectF? = null // drawn now, and on its way to the goal
    private var scrollAt = 0L
    private val shade = Paint().apply { color = 0xC8000000.toInt() }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = (context as MainActivity).accent() }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ring.color }

    // The screens under this slide, scroll and fill up, so the thing is looked for again on every frame.
    private val pulse = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 1100
        repeatCount = ValueAnimator.INFINITE
        addUpdateListener { follow(); invalidate() }
    }

    init {
        setWillNotDraw(false)
        isClickable = true
        addView(card, LayoutParams(minOf(resources.displayMetrics.widthPixels - dp(32).toInt(), dp(420).toInt()), -2))
        pulse.start()
    }

    fun stop() = pulse.cancel()

    fun point(at: () -> List<View?>) {
        targets = at
        scrollAt = android.os.SystemClock.uptimeMillis() + 420 // once the new screen has slid in
    }

    private fun follow() {
        val views = targets().filterNotNull().filter { it.isShown && it.width > 0 }
        if (scrollAt != 0L && android.os.SystemClock.uptimeMillis() >= scrollAt) {
            scrollAt = 0
            for (view in views.asReversed()) view.requestRectangleOnScreen(Rect(0, 0, view.width, view.height), true)
            views.lastOrNull()?.let(::clear)
        }
        val origin = IntArray(2).also(::getLocationInWindow)
        val found = views.fold(null as RectF?) { all, view ->
            val at = IntArray(2).also(view::getLocationInWindow)
            val here = RectF((at[0] - origin[0]).toFloat(), (at[1] - origin[1]).toFloat(), at[0] - origin[0] + view.width * view.scaleX, at[1] - origin[1] + view.height * view.scaleY) // a paused song's picture is drawn smaller
            all?.apply { union(here) } ?: here
        }
        goal = found?.apply { inset(-dp(4), -dp(4)); if (!intersect(dp(4), dp(4), width - dp(4), height - dp(4))) setEmpty() }?.takeUnless { it.isEmpty }
        val to = goal
        val now = lit
        lit = when {
            to == null -> null
            now == null -> RectF(to)
            else -> now.apply { left += (to.left - left) / 4; top += (to.top - top) / 4; right += (to.right - right) / 4; bottom += (to.bottom - bottom) / 4 }
        }
        place()
    }

    /** The small player and the tabs lie over the bottom of a page, so a low row is scrolled up past them. */
    private fun clear(view: View) {
        val page = generateSequence(view.parent) { it.parent }.firstOrNull { it is ScrollView } as ScrollView? ?: return
        val over = IntArray(2).also(view::getLocationInWindow)[1] + view.height - (IntArray(2).also(::getLocationInWindow)[1] + height - dp(170).toInt())
        if (over > 0) page.scrollBy(0, over)
    }

    /** Below the thing if the card fits there, else above it, else at the bottom. In the middle when there is nothing to show. */
    private fun place() {
        if (card.height == 0) return
        val bars = ViewCompat.getRootWindowInsets(this)?.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val top = (bars?.top ?: 0) + dp(12)
        val bottom = height - (bars?.bottom ?: 0) - dp(12)
        val around = goal
        val y = when {
            around == null -> (height - card.height) / 2f
            around.bottom + dp(28) + card.height <= bottom -> around.bottom + dp(28)
            around.top - dp(28) - card.height >= top -> around.top - dp(28) - card.height
            else -> bottom - card.height
        }
        val x = (width - card.width) / 2f
        card.translationX = x
        card.translationY = if (card.translationY == 0f) y else card.translationY + (y - card.translationY) / 4
    }

    override fun onDraw(canvas: Canvas) {
        val hole = lit
        if (hole == null) { canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), shade); return }
        val round = minOf(dp(20), hole.height() / 2)
        canvas.drawPath(Path().apply { fillType = Path.FillType.EVEN_ODD; addRect(0f, 0f, width.toFloat(), height.toFloat(), Path.Direction.CW); addRoundRect(hole, round, round, Path.Direction.CW) }, shade)
        val beat = pulse.animatedFraction
        ring.strokeWidth = dp(3); ring.alpha = 255
        canvas.drawRoundRect(hole, round, round, ring)
        // A second ring spreads out from it, to catch the eye.
        val spread = dp(14) * beat
        ring.strokeWidth = dp(2); ring.alpha = (180 * (1 - beat)).toInt()
        canvas.drawRoundRect(hole.left - spread, hole.top - spread, hole.right + spread, hole.bottom + spread, round + spread, round + spread, ring)
        // A dot that floats between the card and the thing.
        val below = card.translationY > hole.centerY()
        val y = if (below) hole.bottom + dp(14) - dp(5) * beat else hole.top - dp(14) + dp(5) * beat
        canvas.drawCircle(hole.centerX(), y, dp(6), dot)
    }
}

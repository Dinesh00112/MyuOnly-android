package local.musicplayer

import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import kotlin.math.abs

/** The full screen: only the song and the time, dim, without the phone's bars. */
class Calm(private val main: MainActivity) {
    private val view = main.findViewById<View>(R.id.calm)
    private val body = main.findViewById<View>(R.id.calmBody)
    private val bar = main.findViewById<ProgressBar>(R.id.calmBar)
    private var moved = 0L
    private var awake = false // the hint shows, and the screen has its usual brightness
    private fun dp(size: Int) = size * main.resources.displayMetrics.density
    val isOpen get() = view.visibility == View.VISIBLE
    private val hint = main.findViewById<View>(R.id.calmHint)
    private val sign = main.findViewById<ImageView>(R.id.calmSign)
    private var playing = false
    private val sleep = Runnable {
        awake = false
        bright(DIM)
        hint.animate().alpha(0f).setDuration(400)
    }

    init {
        view.setOnTouchListener { _, event -> gestures.onTouchEvent(event); true } // a single touch does nothing
        view.setOnClickListener { main.openCalm(false) } // comes only from a screen reader
    }

    fun open() {
        view.visibility = View.VISIBLE
        wake()
    }

    fun close() {
        view.removeCallbacks(sleep)
        view.visibility = View.GONE
        view.keepScreenOn = false
        bright(BRIGHTNESS_OVERRIDE_NONE)
    }

    /** The screen starts with its usual brightness and a hint, and then dims. */
    private fun wake() {
        awake = true
        bright(BRIGHTNESS_OVERRIDE_NONE)
        hint.animate().cancel()
        hint.alpha = 1f
        view.removeCallbacks(sleep)
        view.postDelayed(sleep, 5000)
    }

    /** Shows for a moment what a swipe did. */
    private fun sign(picture: Int) {
        sign.setImageResource(picture)
        sign.animate().cancel()
        sign.alpha = 0.9f; sign.scaleX = 0.7f; sign.scaleY = 0.7f
        sign.animate().alpha(0f).scaleX(1.2f).scaleY(1.2f).setStartDelay(150).setDuration(600)
    }

    /** Uses a button of the player beneath, with all that belongs to it. */
    private fun press(id: Int, picture: Int) {
        val button = main.findViewById<View>(id)
        if (!button.isEnabled && !Party.isGuest) return // a guest is told who chooses the songs
        if (button.isEnabled) sign(picture)
        button.performClick()
    }

    private val gestures = GestureDetector(main, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onDoubleTap(e: MotionEvent): Boolean { Haptics.play(Haptics.Kind.TAP); main.openCalm(false); return true }
        override fun onFling(from: MotionEvent?, to: MotionEvent, speedX: Float, speedY: Float): Boolean {
            val x = to.x - (from ?: return false).x
            val y = to.y - from.y
            when {
                maxOf(abs(x), abs(y)) < dp(48) -> return false
                abs(x) > abs(y) -> if (x < 0) press(R.id.next, R.drawable.ic_next) else press(R.id.prev, R.drawable.ic_prev)
                else -> press(R.id.play, if (playing) R.drawable.ic_pause else R.drawable.ic_play)
            }
            return true
        }
    })

    private fun bright(level: Float) { main.window.attributes = main.window.attributes.apply { screenBrightness = level } }

    fun place(at: Int, length: Int, playing: Boolean) {
        this.playing = playing
        view.keepScreenOn = playing // a paused song lets the phone sleep
        bar.max = length.coerceAtLeast(1)
        bar.progress = at
        val tall = (view.parent as View).height > dp(480)
        main.findViewById<View>(R.id.calmArt).visibility = if (tall) View.VISIBLE else View.GONE
        main.findViewById<TextView>(R.id.calmTitle).maxLines = if (tall) 2 else 1
        // Everything moves a little each minute, so nothing burns into the screen.
        val minute = System.currentTimeMillis() / 60_000
        if (minute == moved) return
        moved = minute
        val step = dp(6)
        body.translationX = (minute % 5 - 2) * step
        body.translationY = (minute / 5 % 5 - 2) * step
    }
}

private const val DIM = 0.08f

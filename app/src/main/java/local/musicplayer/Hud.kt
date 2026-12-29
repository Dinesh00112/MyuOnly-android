package local.musicplayer

import android.view.View
import android.widget.ProgressBar
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/** The big, simple screen that covers the app while a phone with a song is on its side. */
class Hud(private val main: MainActivity) {
    private val view = main.findViewById<View>(R.id.hud)
    private val bar = main.findViewById<ProgressBar>(R.id.hudBar)
    private var closed = false // stays closed until the phone is upright again
    val isOpen get() = view.visibility == View.VISIBLE

    /** Shows or hides the screen. [busy] is true while something else needs the screen, such as the keyboard. Returns whether something changed. */
    fun update(wanted: Boolean, sideways: Boolean, hasSong: Boolean, busy: Boolean, playing: Boolean): Boolean {
        if (!sideways) closed = false else if (busy) closed = true
        val open = wanted && sideways && hasSong && !closed && !main.isInMultiWindowMode && main.resources.configuration.smallestScreenWidthDp < 600
        view.keepScreenOn = open && playing // a paused song lets the phone sleep
        if (open == isOpen) return false
        view.visibility = if (open) View.VISIBLE else View.GONE
        WindowCompat.getInsetsController(main.window, view).run {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (open) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
        }
        main.updateBack()
        return true
    }

    fun close() { closed = true }

    /** Makes room for the full screen, and comes back after it. */
    fun hide() { view.visibility = View.GONE; view.keepScreenOn = false }

    /** Turns the picture upside down as in water, so it reads the right way in the glass above a phone that lies flat. */
    fun mirror(on: Boolean) { view.scaleY = if (on) -1f else 1f }

    fun place(at: Int, length: Int) { bar.max = length.coerceAtLeast(1); bar.progress = at }
}

package local.musicplayer

import android.content.Context
import android.os.SystemClock
import android.widget.HorizontalScrollView
import kotlin.math.abs

/**
 * A row that can grow while it is flung. The usual one decides where the fling ends when it starts, so with cards added
 * on the way it would run past the old end and spring back to it. Here the fling goes on with the speed it has.
 */
class SidewaysScroll(context: Context) : HorizontalScrollView(context) {
    private var speed = 0f // pixels a second
    private var last = 0L
    private var flung = false
    var near = true // whether it is close enough to the screen to have its pictures

    override fun fling(velocity: Int) { flung = true; super.fling(velocity) }

    override fun onScrollChanged(x: Int, y: Int, oldX: Int, oldY: Int) {
        super.onScrollChanged(x, y, oldX, oldY)
        val now = SystemClock.uptimeMillis()
        if (now > last) speed = (x - oldX) * 1000f / (now - last).coerceIn(4, 100)
        last = now
    }

    /** The row became wider. */
    fun grown() { if (flung && SystemClock.uptimeMillis() - last < 60 && abs(speed) > 100) fling(speed.toInt()) }

    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN || event.actionMasked == android.view.MotionEvent.ACTION_MOVE) flung = false
        return super.onTouchEvent(event)
    }
}

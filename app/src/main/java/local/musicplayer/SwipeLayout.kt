package local.musicplayer

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import kotlin.math.abs

/** Notices swipes up and down over everything in it. Sideways swipes, taps and scrolling go on to what is inside. */
class SwipeLayout(context: Context, attributes: AttributeSet?) : FrameLayout(context, attributes) {
    var pressed: () -> Unit = {}
    /** Asked once for each touch, when it turns out to be a swipe [up] or down that began at these screen positions. */
    var starts: (up: Boolean, x: Float, y: Float) -> Boolean = { _, _, _ -> false }
    var moved: (Float) -> Unit = {}
    /** How far it went, its speed at the end in pixels a second, and whether it was broken off. Down is above 0. */
    var ended: (far: Float, speed: Float, broken: Boolean) -> Unit = { _, _, _ -> }

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var fromX = 0f
    private var fromY = 0f
    private var asked = false
    private var swiping = false
    private var lastY = 0f
    private var lastTime = 0L
    private var speed = 0f

    // Screen positions are used, because this view itself moves with the finger.
    private fun look(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                fromX = event.rawX; fromY = event.rawY; lastY = fromY; lastTime = event.eventTime
                speed = 0f; asked = false; swiping = false
                pressed()
            }
            MotionEvent.ACTION_MOVE -> {
                val x = event.rawX - fromX
                val y = event.rawY - fromY
                if (event.eventTime > lastTime) {
                    speed = 0.4f * speed + 0.6f * (event.rawY - lastY) * 1000 / (event.eventTime - lastTime)
                    lastY = event.rawY; lastTime = event.eventTime
                }
                if (!asked && maxOf(abs(x), abs(y)) > slop) {
                    asked = true
                    if (abs(y) > abs(x) && starts(y < 0, fromX, fromY)) { swiping = true; fromY = event.rawY; parent?.requestDisallowInterceptTouchEvent(true) }
                }
                if (swiping) moved(event.rawY - fromY)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (swiping) {
                swiping = false
                ended(event.rawY - fromY, if (event.eventTime - lastTime > 80) 0f else speed, event.actionMasked == MotionEvent.ACTION_CANCEL)
            }
        }
        return swiping
    }

    override fun onInterceptTouchEvent(event: MotionEvent) = look(event)

    @android.annotation.SuppressLint("ClickableViewAccessibility") // it has no click of its own
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN) look(event) // the press was already seen above
        return true
    }
}

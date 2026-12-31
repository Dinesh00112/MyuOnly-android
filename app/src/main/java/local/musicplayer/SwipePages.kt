package local.musicplayer

import android.content.Context
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import kotlin.math.abs

/** Holds the tabs' pages: sliding a finger sideways goes to the page beside. A row that can still scroll that way scrolls instead. */
class SwipePages(context: Context, attributes: AttributeSet) : FrameLayout(context, attributes) {
    /** Whether there is a page that way: 1 is the one to the right, -1 the one to the left. */
    var has: (step: Int) -> Boolean = { false }
    var go: (step: Int) -> Unit = {}

    private val slop = ViewConfiguration.get(context).scaledPagingTouchSlop
    private val flingSpeed = 500 * resources.displayMetrics.density
    private var x0 = 0f
    private var y0 = 0f
    private var sliding = false
    private var speeds: VelocityTracker? = null

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { x0 = event.rawX; y0 = event.rawY; sliding = false; speeds?.recycle(); speeds = VelocityTracker.obtain(); follow(event) }
            MotionEvent.ACTION_MOVE -> {
                follow(event)
                val across = event.rawX - x0
                if (abs(across) > slop && abs(across) > 2 * abs(event.rawY - y0)) {
                    val step = if (across < 0) 1 else -1
                    if (has(step) && !scrolls(this, event.x - across, event.y, step)) {
                        sliding = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
            }
        }
        return sliding
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        follow(event)
        val across = event.rawX - x0
        when (event.actionMasked) {
            // A touch on an empty part of the page comes here without having passed a child.
            MotionEvent.ACTION_MOVE -> if (!sliding) onInterceptTouchEventMove(event) else translationX = across * (if (has(if (across < 0) 1 else -1)) 0.45f else 0.1f)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (sliding) {
                sliding = false
                val speed = speeds?.run { computeCurrentVelocity(1000); xVelocity } ?: 0f
                val step = if (across < 0) 1 else -1
                val far = abs(across) > width / 4 || (abs(speed) > flingSpeed && speed * across > 0)
                if (event.actionMasked == MotionEvent.ACTION_UP && far && has(step)) {
                    go(step)
                    translationX = step * width * 0.3f
                    alpha = 0.3f
                }
                animate().translationX(0f).alpha(1f).setDuration(220).setInterpolator(android.view.animation.DecelerateInterpolator(2f))
            }
        }
        return true
    }

    private fun onInterceptTouchEventMove(event: MotionEvent) {
        val across = event.rawX - x0
        if (abs(across) > slop && abs(across) > 2 * abs(event.rawY - y0)) sliding = true
    }

    private fun follow(event: MotionEvent) {
        // By the finger's place on the screen, as the page itself moves under it.
        val copy = MotionEvent.obtain(event)
        copy.setLocation(event.rawX, event.rawY)
        speeds?.addMovement(copy)
        copy.recycle()
    }

    /** Whether something under the finger can still be scrolled towards [step]. */
    private fun scrolls(group: ViewGroup, x: Float, y: Float, step: Int): Boolean {
        for (i in group.childCount - 1 downTo 0) {
            val child: View = group.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            val cx = x + group.scrollX - child.left - child.translationX
            val cy = y + group.scrollY - child.top - child.translationY
            if (cx < 0 || cy < 0 || cx >= child.width || cy >= child.height) continue
            if (child.canScrollHorizontally(step)) return true
            if (child is ViewGroup && scrolls(child, cx, cy, step)) return true
        }
        return false
    }
}

package local.musicplayer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Rect
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.RelativeLayout
import com.google.android.material.bottomnavigation.BottomNavigationView
import kotlin.math.abs
import kotlin.math.pow

/**
 * The tab bar with a bubble of jelly on the chosen tab. The bubble can be dragged: it follows the finger, stretches with
 * the speed of it and wobbles when it stops. The page only opens where the finger lets go.
 */
class JellyBar(context: Context, attributes: AttributeSet) : RelativeLayout(context, attributes) {
    private val density = resources.displayMetrics.density
    private val bubble = GlassDrawable(context, tone = R.color.mark)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val tabs get() = findViewById<BottomNavigationView>(R.id.tabs)

    private var x = Float.NaN
    private var goes = 0f // the speed of the bubble, pixels a second
    private var stretch = 0f // how much wider than at rest
    private var stretching = 0f
    private var held = 0f // 0 at rest, 1 while the finger has it
    private var finger: Float? = null
    private var pressing = false // a finger is down on the bubble
    private var squeeze = 0f // 1 is fully pressed flat; it springs back past 0 when let go
    private var squeezing = 0f
    private var downX = 0f
    private var downY = 0f
    private var at = 0L
    private var over = 0

    private val places = Rect()
    private fun items() = (0 until tabs.menu.size()).map { tabs.menu.getItem(it).itemId }
    private fun middle(id: Int): Float? {
        val item = tabs.findViewById<View>(id) ?: return null
        if (item.width == 0) return null
        places.set(0, 0, item.width, item.height)
        offsetDescendantRectToMyCoords(item, places)
        return places.exactCenterX()
    }

    private fun nearest(x: Float) = items().minBy { abs((middle(it) ?: 0f) - x) }

    /** The chosen tab changed: the bubble goes there. */
    fun sync() { at = 0L; invalidate() }

    /** The bubble gives under a finger, wherever the touch ends up going. */
    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> if (!x.isNaN() && abs(event.x - x) < 44 * density) { pressing = true; sync() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (pressing) { pressing = false; sync() }
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y }
            MotionEvent.ACTION_MOVE -> if (abs(event.x - downX) > slop && abs(event.x - downX) > abs(event.y - downY)) {
                parent.requestDisallowInterceptTouchEvent(true)
                over = nearest(x)
                finger = event.x
                sync()
                return true
            }
        }
        return false
    }

    @android.annotation.SuppressLint("ClickableViewAccessibility") // a tap on a tab does the same
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y }
            MotionEvent.ACTION_MOVE -> {
                if (finger == null && abs(event.x - downX) <= slop) return true
                finger = event.x
                val now = nearest(event.x)
                if (now != over) { over = now; Haptics.play(Haptics.Kind.TAP) }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val last = finger ?: return true
                finger = null
                // Only now does the page open.
                if (event.actionMasked == MotionEvent.ACTION_UP) nearest(last).let { if (it != tabs.selectedItemId) tabs.selectedItemId = it }
                sync()
            }
        }
        return true
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        for (id in items()) tabs.findViewById<View>(id)?.let { androidx.appcompat.widget.TooltipCompat.setTooltipText(it, null) }
    }

    override fun drawChild(canvas: Canvas, child: View, time: Long): Boolean {
        if (child.id == R.id.tabs) drawBubble(canvas, child)
        return super.drawChild(canvas, child, time)
    }

    private fun drawBubble(canvas: Canvas, bar: View) {
        val half = 36 * density
        val rest = middle(tabs.selectedItemId) ?: return
        val target = finger?.coerceIn(half, width - half) ?: rest
        val lively = !Phone.light && ValueAnimator.areAnimatorsEnabled()
        if (x.isNaN() || !lively) { x = target; goes = 0f; stretch = 0f; stretching = 0f; squeeze = if (pressing) 1f else 0f; squeezing = 0f }
        val now = SystemClock.uptimeMillis()
        var left = if (at == 0L) 0.016f else ((now - at) / 1000f).coerceAtMost(0.05f)
        at = now
        val grip = if (finger != null) 1f else 0f
        held += (grip - held) * (left * 14).coerceAtMost(1f)
        while (lively && left > 0f) { // small steps, so that the springs stay steady
            val step = minOf(left, 0.008f)
            left -= step
            val pull = if (finger != null) 900f else 320f
            val drag = if (finger != null) 52f else 24f
            goes += ((target - x) * pull - goes * drag) * step
            x += goes * step
            // The faster it goes, the longer it gets; when it stops it swings back and forth a few times.
            val wanted = (abs(goes) / density / 1800f).coerceAtMost(0.55f)
            stretching += ((wanted - stretch) * 420f - stretching * 11f) * step
            stretch += stretching * step
            squeezing += (((if (pressing) 1f else 0f) - squeeze) * 600f - squeezing * 14f) * step
            squeeze += squeezing * step
        }
        val wide = (1 + stretch).coerceIn(0.65f, 1.7f) * (1 + 0.12f * held) * (1 + 0.16f * squeeze)
        val tall = (1 + stretch).coerceIn(0.65f, 1.7f).pow(-0.7f) * (1 + 0.16f * held) * (1 - 0.34f * squeeze)
        val cy = (bar.top + bar.bottom) / 2f
        canvas.save()
        canvas.scale(wide, tall, x, cy)
        bubble.setBounds((x - half).toInt(), (cy - 22 * density).toInt(), (x + half).toInt(), (cy + 22 * density).toInt())
        bubble.draw(canvas)
        canvas.restore()
        val moving = finger != null || abs(target - x) > 0.5f || abs(goes) > 4f || abs(stretch) > 0.004f || abs(stretching) > 0.02f || abs(grip - held) > 0.01f ||
            abs(squeezing) > 0.02f || abs((if (pressing) 1f else 0f) - squeeze) > 0.01f
        if (lively && moving) postInvalidateOnAnimation() else { at = 0L; if (!moving) { x = target; goes = 0f } }
    }
}

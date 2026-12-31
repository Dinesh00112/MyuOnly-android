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

/**
 * The tab bar with a bubble of jelly on the chosen tab. The bubble can be dragged: it follows the finger, stretches with
 * the speed of it and wobbles when it stops. The page only opens where the finger lets go.
 */
class JellyBar(context: Context, attributes: AttributeSet) : RelativeLayout(context, attributes) {
    private val density = resources.displayMetrics.density
    private val bubble = GlassDrawable(context, tone = R.color.mark)
    private val colour = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private var tint = 0

    /** The bubble takes some of the colour of the song. */
    fun tone(color: Int) { tint = color and 0xFFFFFF or (0x26 shl 24); invalidate() }
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val tabs get() = findViewById<BottomNavigationView>(R.id.tabs)

    private var x = Float.NaN
    private var lead = 0f // the end that goes first, and its speed
    private var leading = 0f
    private var trail = 0f // the end that follows
    private var trailing = 0f
    private var stretch = 0f // how much longer than at rest, in tabs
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

    override fun drawChild(canvas: Canvas, child: View, time: Long): Boolean =
        if (child.id == R.id.tabs) drawBar(canvas, child, time) else super.drawChild(canvas, child, time)

    private var lift = 0f // 0 is a soft pill resting in the bar, 1 a clear lens standing out of it
    private val lens = android.graphics.Path()
    private val box = android.graphics.RectF()
    private val film = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val accented = android.graphics.Paint()

    /** Where the bubble is and how it is shaped at this moment. False while there is nothing to draw. */
    private fun move(): Boolean {
        val rest = middle(tabs.selectedItemId) ?: return false
        val one = tabs.width / tabs.menu.size().toFloat()
        val target = finger?.coerceIn(tabs.left + one / 2, tabs.right - one / 2) ?: rest
        val lively = ValueAnimator.areAnimatorsEnabled() // the lens is two small drawings, which any phone can do
        if (x.isNaN() || !lively) { x = target; lead = target; trail = target; leading = 0f; trailing = 0f; stretch = 0f; squeeze = if (pressing) 1f else 0f; squeezing = 0f }
        val now = SystemClock.uptimeMillis()
        var left = if (at == 0L) 0.016f else ((now - at) / 1000f).coerceAtMost(0.05f)
        at = now
        val grip = if (finger != null) 1f else 0f
        held += (grip - held) * (left * 14).coerceAtMost(1f)
        // It lifts out of the bar while a finger has it and while it is on its way to another tab.
        val up = if (lively && (finger != null || pressing || abs(target - x) > one / 4)) 1f else 0f
        lift += (up - lift) * (left * if (up > lift) 18 else 9).coerceAtMost(1f)
        while (lively && left > 0f) { // small steps, so that the springs stay steady
            val step = minOf(left, 0.008f)
            left -= step
            leading += ((target - lead) * (if (finger != null) 1800f else 1100f) - leading * (if (finger != null) 76f else 52f)) * step
            lead += leading * step
            trailing += ((target - trail) * (if (finger != null) 800f else 450f) - trailing * (if (finger != null) 48f else 34f)) * step
            trail += trailing * step
            squeezing += (((if (pressing) 1f else 0f) - squeeze) * 600f - squeezing * 16f) * step
            squeeze += squeezing * step
        }
        if (lively) { x = (lead + trail) / 2; stretch = (abs(lead - trail) / one).coerceAtMost(1.2f) }
        val moving = finger != null || abs(target - x) > 0.5f || abs(lead - trail) > 0.5f || abs(leading) > 4f || abs(trailing) > 4f || abs(grip - held) > 0.01f ||
            abs(up - lift) > 0.01f || abs(squeezing) > 0.02f || abs((if (pressing) 1f else 0f) - squeeze) > 0.01f
        if (lively && moving) postInvalidateOnAnimation() else { at = 0L; if (!moving) { x = target; lead = target; trail = target; lift = up } }
        return true
    }

    private fun drawBar(canvas: Canvas, bar: View, time: Long): Boolean {
        if (!move()) return super.drawChild(canvas, bar, time)
        val one = bar.width / tabs.menu.size().toFloat()
        val cy = (bar.top + bar.bottom) / 2f
        val tall = (1 - stretch * 0.22f) * (1 - 0.1f * squeeze)
        val half = one * ((0.45f + 0.19f * lift) * (1 - 0.06f * squeeze) + stretch / 2)
        val high = (bar.height / 2f + density * (-4 + 11 * lift)) * tall
        // At rest it stays within the bar; lifted, it may stand a little past the ends.
        val inset = 4 * density * (1 - lift) - 6 * density * lift
        val middle = x.coerceIn(bar.left + half + inset, (bar.right - half - inset).coerceAtLeast(bar.left + half + inset))
        box.set(middle - half, cy - high, middle + half, cy + high)
        val round = high * Glass.round

        if (lift < 0.99f) {
            bubble.alpha = 255
            bubble.setBounds(box.left.toInt(), box.top.toInt(), box.right.toInt(), box.bottom.toInt())
            bubble.draw(canvas)
            if (tint != 0) { colour.color = tint; canvas.drawRoundRect(box, round, round, colour) }
        }
        if (lift < 0.01f) return super.drawChild(canvas, bar, time)

        lens.rewind()
        lens.addRoundRect(box, round, round, android.graphics.Path.Direction.CW)
        canvas.save()
        canvas.clipOutPath(lens)
        val drawn = super.drawChild(canvas, bar, time)
        canvas.restore()
        // Inside the lens the bar is seen larger, and in the colour of the chosen tab.
        film.style = android.graphics.Paint.Style.FILL
        film.shader = null
        film.color = 0xFFFFFF or ((0x22 * lift).toInt() shl 24)
        canvas.drawPath(lens, film)
        canvas.save()
        canvas.clipPath(lens)
        canvas.scale(1 + 0.16f * lift, 1 + 0.16f * lift, middle, cy)
        accented.colorFilter = android.graphics.PorterDuffColorFilter(context.accent(), android.graphics.PorterDuff.Mode.SRC_IN)
        canvas.saveLayer(null, accented)
        super.drawChild(canvas, bar, time)
        canvas.restore()
        canvas.restore()
        return drawn
    }
}

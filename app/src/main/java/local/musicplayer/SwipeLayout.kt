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

    init { setWillNotDraw(false) } // the card is cut to its shape in draw, which a group with no background otherwise skips

    private val shape = android.graphics.Path()
    private val line = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        style = android.graphics.Paint.Style.STROKE; strokeWidth = 1.2f * resources.displayMetrics.density; color = context.getColor(R.color.edge)
    }
    /** The colours of a prism round the rim: a wide faint fringe, and a finer one on the very edge. */
    private val fringes = listOf(12f to 0x12, 5f to 0x26, 1.8f to 0x80).map { (wide, strength) ->
        android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { style = android.graphics.Paint.Style.STROKE; strokeWidth = wide * resources.displayMetrics.density } to strength
    }
    private val spectrum = android.graphics.SweepGradient(0f, 0f, intArrayOf(0xFFFF5C7A.toInt(), 0xFFFFC14D.toInt(), 0xFF5CFF9D.toInt(), 0xFF4DD2FF.toInt(), 0xFF9B6BFF.toInt(),
        0xFFFF5C7A.toInt(), 0xFFFFC14D.toInt(), 0xFF5CFF9D.toInt(), 0xFF4DD2FF.toInt(), 0xFF9B6BFF.toInt(), 0xFFFF5C7A.toInt()), null)
    private val turned = android.graphics.Matrix()
    private var part = 0f
    private val box = android.graphics.RectF()

    /** Shapes the card [part] of the way from open (0) to the small player (1), within [left], [right] and [tall]. */
    fun flow(part: Float, left: Float, right: Float, tall: Float) {
        this.part = part
        box.set(left, 0f, right, tall)
        invalidate()
    }

    /** One capsule of glass all the way: it is the small player at one end and the card at the other. */
    private fun liquid() {
        val density = resources.displayMetrics.density
        if (part <= 0f || box.isEmpty) box.set(0f, 0f, width.toFloat(), height.toFloat())
        val swell = kotlin.math.sin(Math.PI.toFloat() * part.coerceIn(0f, 1f)) // rounder on the way than at either end
        val round = minOf((34 + 38 * swell) * density * Glass.round, box.width() / 2, box.height() / 2)
        shape.rewind()
        shape.addRoundRect(box, round, round, android.graphics.Path.Direction.CW)
    }

    // The background and all that is inside are cut to the shape.
    override fun draw(canvas: android.graphics.Canvas) {
        liquid()
        canvas.save()
        canvas.clipPath(shape)
        super.draw(canvas)
        if (!Phone.light) prism(canvas) // inside the clip, so only the inner half of each line shows
        canvas.restore()
        canvas.drawPath(shape, line)
    }

    private fun prism(canvas: android.graphics.Canvas) {
        turned.setRotate(-60f)
        turned.postTranslate(box.centerX(), box.centerY())
        spectrum.setLocalMatrix(turned)
        for ((paint, strength) in fringes) {
            paint.shader = spectrum
            paint.alpha = strength
            canvas.drawPath(shape, paint)
        }
    }

    override fun onInterceptTouchEvent(event: MotionEvent) = look(event)

    @android.annotation.SuppressLint("ClickableViewAccessibility") // it has no click of its own
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN) look(event) // the press was already seen above
        return true
    }
}

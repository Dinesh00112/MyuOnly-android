package local.musicplayer

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.SeekBar
import androidx.dynamicanimation.animation.DynamicAnimation
import androidx.dynamicanimation.animation.FloatValueHolder
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import kotlin.math.abs

/**
 * Every spring of the app, in one place. vivo publishes no numbers for OriginOS 7, so these are estimates by eye:
 * a quick answer to the finger, and one small swing past the end before it settles.
 */
object Motion {
    class Kind(val stiffness: Float, val damping: Float)
    /** Something pressed under the finger. */
    val PRESS = Kind(1400f, 0.9f)
    /** Let go: one soft swing back. */
    val RELEASE = Kind(520f, 0.46f)
    /** Whole screens: the player, settings, sheets. */
    val SCREEN = Kind(320f, 0.66f)
    /** The player, slow enough for its drop to be seen parting and running back. */
    val PLAYER = Kind(90f, 0.82f)
    /** Small things that well up: popups, hearts, buttons. */
    val POP = Kind(600f, 0.5f)
    /** What is left in something that has just arrived: a wobble that dies away. */
    val JELLY = Kind(420f, 0.34f)

    /** False when the person has turned animations off in the phone's settings. */
    val on get() = ValueAnimator.areAnimatorsEnabled()

    private fun force(kind: Kind, to: Float) = SpringForce(to).setStiffness(kind.stiffness).setDampingRatio(kind.damping)

    /** Springs a property of a view, from wherever it is and at whatever speed it has, so it can be turned round at any time. */
    fun spring(view: View, property: DynamicAnimation.ViewProperty, to: Float, kind: Kind, speed: Float? = null) {
        val key = property.hashCode()
        @Suppress("UNCHECKED_CAST")
        val all = view.getTag(R.id.springs) as? HashMap<Int, SpringAnimation> ?: HashMap<Int, SpringAnimation>().also { view.setTag(R.id.springs, it) }
        val spring = all.getOrPut(key) { SpringAnimation(view, property) }
        if (!on) { spring.cancel(); property.setValue(view, to); return }
        spring.spring = force(kind, to)
        if (speed != null) spring.setStartVelocity(speed)
        spring.start()
    }

    fun scale(view: View, to: Float, kind: Kind) { spring(view, DynamicAnimation.SCALE_X, to, kind); spring(view, DynamicAnimation.SCALE_Y, to, kind) }

    /**
     * Squash and stretch for something that has just arrived: wider as it gets lower, then the other way, until it is
     * still. [power] is from 0 for a slow arrival to 1 for a hard flick.
     */
    fun jelly(view: View, power: Float = 0.35f) {
        if (!on || Phone.light) return
        val density = view.resources.displayMetrics.density
        // By points rather than by parts, so that a whole page moves no further than a button does.
        val far = (2 + 9 * power.coerceIn(0f, 1f)) * density
        val much = (far / maxOf(view.width, view.height, 1)).coerceIn(0.01f, 0.08f)
        val push = much * kotlin.math.sqrt(JELLY.stiffness) * 1.7f
        spring(view, DynamicAnimation.SCALE_X, 1f, JELLY, push)
        spring(view, DynamicAnimation.SCALE_Y, 1f, JELLY, -push * 0.8f)
    }

    /** A small swell from [from] back to full size. */
    fun pop(view: View, from: Float = 0.7f) {
        if (!on) return
        view.scaleX = from; view.scaleY = from
        scale(view, 1f, POP)
    }

    /**
     * A number on a spring, for movements that are not one property of one view, such as the player on its way up.
     * [speed] is what the finger had, in the number's units a second.
     */
    fun glide(from: Float, to: Float, speed: Float, kind: Kind, step: (Float) -> Unit, done: () -> Unit): SpringAnimation? {
        if (!on) { step(to); done(); return null }
        // Springs work in steps of about one, so parts of a screen are counted in thousandths.
        return SpringAnimation(FloatValueHolder(from * 1000)).apply {
            spring = force(kind, to * 1000)
            setStartVelocity(speed * 1000)
            addUpdateListener { _, value, _ -> step(value / 1000) }
            addEndListener { _, cancelled, _, _ -> if (!cancelled) { step(to); done() } }
            start()
        }
    }
}

/**
 * How every button, row and card answers a finger: it gives a little, a light shows under the finger and follows it,
 * and it springs back. It is set up once for a whole window, so no screen has to do anything for it.
 */
class Touch(private val context: Context) {
    private val density = context.resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var target: View? = null
    private var light: Light? = null
    private var downX = 0f
    private var downY = 0f
    private val at = IntArray(2)
    private var lastX = 0f
    private var lastY = 0f
    private val begin = Runnable { press() }

    fun on(root: View, event: MotionEvent) {
        lastX = event.rawX; lastY = event.rawY
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                release()
                downX = event.rawX; downY = event.rawY
                lastDownX = downX; lastDownY = downY
                target = find(root, downX, downY) ?: return
                root.postDelayed(begin, 40) // a finger that is scrolling has moved on by then
            }
            MotionEvent.ACTION_MOVE -> {
                if (abs(event.rawX - downX) > slop || abs(event.rawY - downY) > slop) { root.removeCallbacks(begin); release() }
                else follow()
            }
            MotionEvent.ACTION_UP -> { root.removeCallbacks(begin); if (light == null) press(); release() } // a quick tap answers too
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> { root.removeCallbacks(begin); release() }
        }
    }

    /** The topmost thing under the finger that does something when pressed. */
    private fun find(view: View, x: Float, y: Float): View? {
        if (view.visibility != View.VISIBLE || view.alpha < 0.1f) return null
        view.getLocationOnScreen(at)
        if (x < at[0] || y < at[1] || x >= at[0] + view.width * view.scaleX || y >= at[1] + view.height * view.scaleY) return null
        // The tab bar has its own jelly, and bars and boxes for words are dragged or typed in.
        if (view is JellyBar || view is SeekBar || view is EditText) return null
        if (view is ViewGroup) for (i in view.childCount - 1 downTo 0) {
            val child = view.getChildAt(i)
            find(child, x, y)?.let { return it }
            if (child.visibility == View.VISIBLE && child.isClickable && child.width >= view.width && child.height >= view.height) return null // it covers all behind it
        }
        val small = view.width < 0.97f * context.resources.displayMetrics.widthPixels || view.height < 160 * density
        return view.takeIf { small && view.isEnabled && (view.isClickable || view.parent is AbsListView) }
    }

    private fun press() {
        val view = target ?: return
        if (light != null) return
        light = Light(view).also { view.overlay.add(it) }
        follow()
        // Wide rows give less than round buttons, so both move by about the same few points.
        Motion.scale(view, 1f - (5 * density / maxOf(view.width, view.height, 1)).coerceIn(0.012f, 0.1f), Motion.PRESS)
    }

    private fun follow() {
        val view = target ?: return
        view.getLocationOnScreen(at)
        light?.move(lastX - at[0], lastY - at[1])
    }

    private fun release() {
        val view = target ?: return
        target = null
        val glow = light ?: return
        light = null
        Motion.scale(view, 1f, Motion.RELEASE)
        ValueAnimator.ofFloat(1f, 0f).setDuration(320).apply {
            addUpdateListener { glow.strength = it.animatedValue as Float; if (glow.strength == 0f) view.overlay.remove(glow) }
            start()
        }
    }

    /** The light under the finger, inside the rounded shape of what is pressed. */
    private class Light(private val view: View) : Drawable() {
        private val density = view.resources.displayMetrics.density
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val shape = Path()
        private var x = 0f
        private var y = 0f
        var strength = 1f
            set(value) { field = value; view.invalidate() }

        fun move(toX: Float, toY: Float) {
            x = toX; y = toY
            val reach = maxOf(48 * density, minOf(view.width, view.height).toFloat())
            paint.shader = RadialGradient(x, y, reach, intArrayOf(0x55FFFFFF, 0x18FFFFFF, 0x00FFFFFF), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
            val round = minOf(view.width, view.height) / 2f * Glass.round
            shape.rewind()
            shape.addRoundRect(RectF(0f, 0f, view.width.toFloat(), view.height.toFloat()), round, round, Path.Direction.CW)
            view.invalidate()
        }

        override fun draw(canvas: Canvas) {
            paint.alpha = (255 * strength).toInt()
            canvas.save()
            canvas.translate(view.scrollX.toFloat(), view.scrollY.toFloat())
            canvas.drawPath(shape, paint)
            canvas.restore()
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(filter: ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    companion object {
        /** Where a finger last came down, so that a popup can grow out of that place. */
        var lastDownX = 0f
        var lastDownY = 0f
    }
}

/** A box in a popup, which answers fingers like the screens do and can be pulled down to put it away. */
class SheetBox(context: Context, private val dismiss: () -> Unit) : FrameLayout(context) {
    private val touch = Touch(context)
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f
    private var pulling = false
    private var speeds: android.view.VelocityTracker? = null

    private val drop = android.graphics.Path()
    private var fromX = 0f
    private var fromY = 0f
    private var grown = 1f // how far the box has welled up
    private var growing: androidx.dynamicanimation.animation.SpringAnimation? = null

    /** Wells the box up out of ([x], [y]), or back into it. */
    fun grow(open: Boolean, x: Float = fromX, y: Float = fromY, done: () -> Unit = {}) {
        fromX = x; fromY = y
        growing?.cancel()
        growing = Motion.glide(if (open && grown == 1f) 0f else grown, if (open) 1f else 0f, 0f, if (open) Motion.POP else Motion.SCREEN, { liquid(it); if (!open && it < 0.04f) done() }) { if (open) Motion.jelly(this, 0.5f); done() }
    }

    private fun liquid(t: Float) {
        grown = t
        // What is inside shows once there is room for it, and past the end the whole drop swells and settles.
        val shown = ((t - 0.45f) / 0.45f).coerceIn(0f, 1f)
        (getChildAt(0) as? ViewGroup)?.let { inside -> for (i in 0 until inside.childCount) inside.getChildAt(i).alpha = shown }
        val swell = 1 + (t - 1).coerceAtLeast(0f) * 0.4f
        scaleX = swell; scaleY = swell
        alpha = (t / 0.15f).coerceIn(0f, 1f)
        invalidate()
    }

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        if (grown >= 0.999f) return super.dispatchDraw(canvas)
        val density = resources.displayMetrics.density
        Liquid.shape(drop, grown, fromX, fromY, width.toFloat(), height.toFloat(), 34 * density * Glass.round, 28 * density)
        canvas.save()
        canvas.clipPath(drop)
        super.dispatchDraw(canvas)
        canvas.restore()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        touch.on(this, event)
        return super.dispatchTouchEvent(event)
    }

    private fun track(event: MotionEvent) {
        // Measured on the screen, so that the box moving under the finger does not upset the speed.
        val copy = MotionEvent.obtain(event).apply { setLocation(event.rawX, event.rawY) }
        speeds?.addMovement(copy)
        copy.recycle()
    }

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { startX = event.rawX; startY = event.rawY; pulling = false; speeds = android.view.VelocityTracker.obtain(); track(event) }
            MotionEvent.ACTION_MOVE -> {
                track(event)
                val down = event.rawY - startY
                // Only when nothing inside can still scroll up.
                if (down > slop && down > abs(event.rawX - startX) && !scrolled(this)) pulling = true
            }
        }
        return pulling
    }

    private fun scrolled(view: View): Boolean = view.canScrollVertically(-1) || view is ViewGroup && (0 until view.childCount).any { scrolled(view.getChildAt(it)) }

    @android.annotation.SuppressLint("ClickableViewAccessibility") // going back or touching outside also closes it
    override fun onTouchEvent(event: MotionEvent): Boolean {
        track(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return true
            MotionEvent.ACTION_MOVE -> {
                val down = event.rawY - startY
                if (down > slop) pulling = true
                if (pulling) translationY = if (down > 0) down else down / 6 // upwards it only gives a little
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                speeds?.computeCurrentVelocity(1000)
                val speed = speeds?.yVelocity ?: 0f
                speeds?.recycle(); speeds = null
                if (event.actionMasked == MotionEvent.ACTION_UP && pulling && (translationY > height / 3f || speed > 900 * resources.displayMetrics.density)) {
                    Haptics.play(Haptics.Kind.CHANGE)
                    animate().translationY(height.toFloat()).alpha(0f).setDuration(160).withEndAction { dismiss() }
                } else Motion.spring(this, DynamicAnimation.TRANSLATION_Y, 0f, Motion.SCREEN, speed)
                pulling = false
            }
        }
        return true
    }
}

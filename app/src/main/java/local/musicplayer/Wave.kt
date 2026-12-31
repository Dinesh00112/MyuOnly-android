package local.musicplayer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.widget.SeekBar
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The played part of a song as a wave. It moves slowly while the song plays and becomes a straight line when it stops.
 * One wavelength is drawn as a small picture and then only repeated and pushed along. Drawing the curve itself again for each step costs the phone many times more.
 */
class Wave(private val view: View, length: Float, private val height: Float, private val thick: Float) {
    var color = 0
    private val length = length.roundToInt().coerceAtLeast(2)
    private val tall = ceil(2 * height + thick).toInt() + 2 // with an empty line above and below
    private val paint = Paint()
    private val place = Matrix()
    private var picture: BitmapShader? = null
    private var drawnSize = -1f
    private var size = 0f // 0 is a straight line, 1 the full wave
    private var shift = 0f
    private var moved = 0L
    private var change: ValueAnimator? = null

    var moving = false
        set(now) {
            if (field == now) return
            field = now
            change?.cancel()
            change = ValueAnimator.ofFloat(size, if (now) 1f else 0f).setDuration(350).apply { addUpdateListener { size = it.animatedValue as Float; view.invalidate() }; start() }
        }

    /** Moves the wave on by the time that has passed. Called some 25 times a second, so each step is about a pixel. */
    fun move(time: Long) {
        shift = (shift + (time - moved).coerceIn(0, 200) * length / 2400f) % length
        moved = time
        view.invalidate()
    }

    private fun wavelength(): BitmapShader {
        val path = Path()
        val half = length / 2f
        var up = -height * size
        path.moveTo(-half, 0f)
        for (i in -1..2) { val x = i * half; path.cubicTo(x + half * 0.3642f, -up, x + half * 0.6358f, -up, x + half, 0f); up = -up }
        val tile = Bitmap.createBitmap(length, tall, Bitmap.Config.ALPHA_8)
        Canvas(tile).run { translate(0f, tall / 2f); drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = thick }) }
        return BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.CLAMP)
    }

    fun draw(canvas: Canvas, from: Float, to: Float, middle: Float) {
        if (to <= from) return
        if (drawnSize != size || picture == null) { drawnSize = size; picture = wavelength() }
        place.setTranslate(from - shift, middle - tall / 2f)
        picture!!.setLocalMatrix(place)
        paint.shader = picture
        paint.color = color
        paint.isFilterBitmap = true
        canvas.drawRect(from, middle - tall / 2f, to, middle + tall / 2f, paint)
    }
}

/** The full player's position bar. Touch and screen readers work as in any other SeekBar; only the drawing differs. */
class WaveSeek(context: Context, attributes: AttributeSet) : SeekBar(context, attributes) {
    private val dp = resources.displayMetrics.density
    val wave = Wave(this, 30 * dp, 3.5f * dp, 4 * dp).apply { color = context.getColor(R.color.full_text) }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = 4 * dp; strokeCap = Paint.Cap.ROUND }

    /** The place in the song, from 0 to 1. The bar itself only knows whole seconds, which would move in jumps. */
    var played = 0f
        set(value) { if (field != value) { field = value; invalidate() } }

    override fun onDraw(canvas: Canvas) {
        val start = paddingLeft.toFloat()
        val end = (width - paddingRight).toFloat()
        val part = if (!isPressed) played else if (max > 0) progress.toFloat() / max else 0f
        val middle = height / 2f
        val right = layoutDirection == LAYOUT_DIRECTION_RTL
        canvas.save()
        if (right) canvas.scale(-1f, 1f, width / 2f, middle)
        val at = start + (end - start) * part
        fun line() {
            paint.color = context.getColor(R.color.full_track)
            if (end > at + 12 * dp) canvas.drawLine(at + 12 * dp, middle, end, middle, paint)
            wave.draw(canvas, start, at, middle)
        }
        line()
        // The knob is a drop of glass. It swells under the finger and magnifies the bar beneath it.
        val wide = (7 + 17 * grow) * dp
        val tall = (7 + 8 * grow) * dp
        if (grow < 0.05f) {
            paint.color = wave.color
            canvas.drawCircle(at, middle, 7 * dp, paint)
        } else {
            drop.rewind()
            drop.addRoundRect(at - wide, middle - tall, at + wide, middle + tall, tall, tall, Path.Direction.CW)
            canvas.save()
            canvas.clipPath(drop)
            canvas.scale(1 + 0.6f * grow, 1 + 0.9f * grow, at, middle)
            line()
            canvas.restore()
            glass.style = Paint.Style.FILL
            glass.color = 0x2EFFFFFF
            canvas.drawPath(drop, glass)
            glass.style = Paint.Style.STROKE
            glass.strokeWidth = 1.5f * dp
            glass.color = 0xB0FFFFFF.toInt()
            canvas.drawPath(drop, glass)
            bubble(canvas, at, middle - tall - 8 * dp)
        }
        canvas.restore()
    }

    /** The time under the finger, in a small pane above the knob. */
    private fun bubble(canvas: Canvas, at: Float, bottom: Float) {
        val seconds = progress
        val words = "%d:%02d".format(seconds / 60, seconds % 60)
        val half = text.measureText(words) / 2 + 12 * dp
        val x = at.coerceIn(half, width - half)
        val rise = 30 * dp * grow.coerceAtMost(1f)
        glass.style = Paint.Style.FILL
        glass.color = ((200 * grow.coerceIn(0f, 1f)).toInt() shl 24) or 0x1C1C1E
        canvas.drawRoundRect(x - half, bottom - rise, x + half, bottom, rise / 2, rise / 2, glass)
        text.alpha = (255 * grow.coerceIn(0f, 1f)).toInt()
        // In a mirrored layout the canvas is turned round, so the words are turned back.
        canvas.save()
        if (layoutDirection == LAYOUT_DIRECTION_RTL) canvas.scale(-1f, 1f, x, bottom)
        canvas.drawText(words, x, bottom - rise / 2 + text.textSize * 0.36f, text)
        canvas.restore()
    }

    private val drop = Path()
    private val glass = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 13 * dp; textAlign = Paint.Align.CENTER; color = -1; typeface = android.graphics.Typeface.DEFAULT_BOLD }
    private var grow = 0f // 0 at rest, 1 while the finger has the knob
        set(value) { field = value; invalidate() }
    private var growing: androidx.dynamicanimation.animation.SpringAnimation? = null

    override fun setPressed(pressed: Boolean) {
        val was = isPressed
        super.setPressed(pressed)
        @Suppress("SENSELESS_COMPARISON") // the bar is pressed once while it is still being made
        if (was == pressed || text == null) return
        growing?.cancel()
        growing = Motion.glide(grow, if (pressed) 1f else 0f, 0f, Motion.POP, { grow = it }, {})
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // The time bubble stands above the bar.
        (parent as? android.view.ViewGroup)?.clipChildren = false
    }
}

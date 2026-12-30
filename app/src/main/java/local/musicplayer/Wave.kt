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
        paint.color = context.getColor(R.color.full_track)
        if (end > at + 12 * dp) canvas.drawLine(at + 12 * dp, middle, end, middle, paint)
        wave.draw(canvas, start, at, middle)
        paint.color = wave.color
        canvas.drawCircle(at, middle, (if (isPressed) 10 else 7) * dp, paint)
        canvas.restore()
    }
}

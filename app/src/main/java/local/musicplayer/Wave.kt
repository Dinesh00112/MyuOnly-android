package local.musicplayer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import android.widget.SeekBar

/** The played part of a song as a wave. It moves slowly while the song plays and becomes a straight line when it stops. */
class Wave(private val view: View, private val length: Float, private val height: Float, thick: Float) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = thick; strokeCap = Paint.Cap.ROUND }
    private val path = Path()
    private var drawnWidth = 0f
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

    /** Moves the wave on by the time that has passed. Called some 30 times a second, so each step is about a pixel. */
    fun move(time: Long) {
        shift = (shift + (time - moved).coerceIn(0, 200) * length / 2400) % length
        moved = time
        view.invalidate()
    }

    fun draw(canvas: Canvas, from: Float, to: Float, middle: Float) {
        if (to <= from) return
        if (drawnWidth < to - from || drawnSize != size) {
            drawnWidth = maxOf(to - from, view.width.toFloat())
            drawnSize = size
            path.rewind()
            path.moveTo(-length, 0f)
            var x = -length
            var up = -height * size
            val half = length / 2
            while (x < drawnWidth + length) { path.cubicTo(x + half * 0.3642f, up, x + half * 0.6358f, up, x + half, 0f); x += half; up = -up }
        }
        canvas.save()
        canvas.clipRect(from, middle - height - paint.strokeWidth, to, middle + height + paint.strokeWidth)
        canvas.translate(from - shift + length / 2, middle)
        canvas.drawPath(path, paint)
        canvas.restore()
    }
}

/** The full player's position bar. Touch and screen readers work as in any other SeekBar; only the drawing differs. */
class WaveSeek(context: Context, attributes: AttributeSet) : SeekBar(context, attributes) {
    private val dp = resources.displayMetrics.density
    val wave = Wave(this, 30 * dp, 3.5f * dp, 4 * dp).apply { paint.color = context.getColor(R.color.full_text) }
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
        paint.color = wave.paint.color
        canvas.drawCircle(at, middle, (if (isPressed) 10 else 7) * dp, paint)
        canvas.restore()
    }
}

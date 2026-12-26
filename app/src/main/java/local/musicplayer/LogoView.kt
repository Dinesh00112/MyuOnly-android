package local.musicplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import androidx.core.view.animation.PathInterpolatorCompat

/** The opening animation: one wave runs through seven sound bars, they read as an M, and then turn into the letter mu of drawable/ic_logo. */
class LogoView(context: Context, attributes: AttributeSet) : View(context, attributes) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val ease = PathInterpolatorCompat.create(0.65f, 0f, 0.35f, 1f)
    private val path = Path()

    /** Time since the animation began. From 2.2 on it is the still letter. */
    var seconds = 0f
        set(value) { field = value; invalidate() }

    override fun onDraw(canvas: Canvas) {
        canvas.scale(width / 108f, width / 108f)
        for ((index, bar) in BARS.withIndex()) {
            val (x, top, bottom) = bar
            val rest = (bottom - top).toFloat()
            val time = part((seconds - index * 0.07f) / 1.1f)
            val morph = eased((seconds - 1.5f - index * 0.02f) / 0.55f)
            val tall = when {
                time < 0.38f -> mix(5f, rest * 1.35f, eased(time / 0.38f))
                time < 0.68f -> mix(rest * 1.35f, rest * 0.6f, eased((time - 0.38f) / 0.3f))
                else -> mix(rest * 0.6f, rest, eased((time - 0.68f) / 0.32f))
            }
            val from = (top + bottom) / 2f - (tall - 5) / 2
            val length = maxOf(0.01f, tall - 5)
            val p = FloatArray(8) { mix(if (it % 2 == 0) x.toFloat() else from + length * (it / 2) / 3, PIECES[index][it], morph) }
            path.rewind()
            path.moveTo(p[0], p[1])
            path.cubicTo(p[2], p[3], p[4], p[5], p[6], p[7])
            paint.strokeWidth = mix(5f, 9f, morph)
            canvas.drawPath(path, paint)
        }
    }

    private fun part(value: Float) = value.coerceIn(0f, 1f)
    private fun eased(value: Float) = ease.getInterpolation(part(value))
    private fun mix(from: Float, to: Float, amount: Float) = from + (to - from) * amount

    private companion object {
        /** Centre, top and bottom of each bar. */
        val BARS = listOf(
            Triple(33, 34, 78),
            Triple(40, 36, 52),
            Triple(47, 43, 59),
            Triple(54, 50, 66),
            Triple(61, 43, 59),
            Triple(68, 36, 52),
            Triple(75, 34, 70),
        )
        /** The piece of the letter each bar turns into, as a curve of four points. */
        val PIECES = listOf(
            floatArrayOf(40f, 29f, 40f, 36.67f, 40f, 44.33f, 40f, 52f),
            floatArrayOf(40f, 52f, 40f, 61f, 40f, 70f, 40f, 79f),
            floatArrayOf(40f, 52f, 40f, 60f, 44f, 65f, 51f, 65f),
            floatArrayOf(51f, 65f, 58f, 65f, 62f, 60f, 62f, 52f),
            floatArrayOf(62f, 29f, 62f, 36.67f, 62f, 44.33f, 62f, 52f),
            floatArrayOf(62f, 52f, 62f, 53f, 62f, 54f, 62f, 55f),
            floatArrayOf(62f, 55f, 62f, 62f, 65f, 65f, 70f, 62f),
        )
    }
}

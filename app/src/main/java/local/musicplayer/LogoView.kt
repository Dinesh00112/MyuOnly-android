package local.musicplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import androidx.core.view.animation.PathInterpolatorCompat

/** The opening animation: one wave runs through sound bars, which settle as the letter mu read as an M. At rest the same shape as drawable/ic_logo. */
class LogoView(context: Context, attributes: AttributeSet) : View(context, attributes) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private val ease = PathInterpolatorCompat.create(0.3f, 0f, 0.2f, 1f)

    /** How far the wave has run. Negative shows the still letter, which is also how it looks from 1.52 on. */
    var seconds = -1f
        set(value) { field = value; invalidate() }

    override fun onDraw(canvas: Canvas) {
        canvas.scale(width / 108f, width / 108f)
        for ((index, bar) in BARS.withIndex()) {
            val (x, top, bottom) = bar
            val rest = (bottom - top).toFloat()
            val time = if (seconds < 0) 1f else ((seconds - index * 0.07f) / 1.1f).coerceIn(0f, 1f)
            val tall = when {
                time < 0.38f -> mix(5f, rest * 1.35f, time / 0.38f)
                time < 0.68f -> mix(rest * 1.35f, rest * 0.6f, (time - 0.38f) / 0.3f)
                else -> mix(rest * 0.6f, rest, (time - 0.68f) / 0.32f)
            }
            val middle = (top + bottom) / 2f
            canvas.drawRoundRect(x - 2.5f, middle - tall / 2, x + 2.5f, middle + tall / 2, 2.5f, 2.5f, paint)
        }
    }

    private fun mix(from: Float, to: Float, part: Float) = from + (to - from) * ease.getInterpolation(part)

    private companion object {
        val BARS = listOf(
            Triple(33, 34, 78),
            Triple(40, 36, 52),
            Triple(47, 43, 59),
            Triple(54, 50, 66),
            Triple(61, 43, 59),
            Triple(68, 36, 52),
            Triple(75, 34, 70),
        )
    }
}

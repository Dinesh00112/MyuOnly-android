package local.musicplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import kotlin.math.PI
import kotlin.math.sin

/** The logo, sound bars that form a play button, with bars that can dance. Same shape as drawable/ic_logo. */
class LogoView(context: Context, attributes: AttributeSet) : View(context, attributes) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }

    /** 0 is the still logo, 1 is full movement. */
    var energy = 0f
        set(value) { field = value; invalidate() }
    var seconds = 0f

    override fun onDraw(canvas: Canvas) {
        val unit = width / 108f
        for ((index, rest) in HEIGHTS.withIndex()) {
            val wave = 0.5f + 0.5f * sin(2 * PI * (SPEEDS[index] * seconds + index * 0.23)).toFloat()
            val tall = rest + (12 + 30 * wave - rest) * energy
            val left = 33f + 12 * index
            canvas.drawRoundRect(left * unit, (54 - tall / 2) * unit, (left + 9) * unit, (54 + tall / 2) * unit, 4.5f * unit, 4.5f * unit, paint)
        }
    }

    private companion object {
        val HEIGHTS = floatArrayOf(42f, 31f, 20f, 11f)
        val SPEEDS = floatArrayOf(1.5f, 2.1f, 1.8f, 2.4f)
    }
}

package local.musicplayer

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.widget.ImageView

/** Play and pause as one shape: the two bars of pause bend into the two halves of the triangle, and back. */
class PlayPause(private val size: Int, private var playing: Boolean) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL_AND_STROKE; strokeJoin = Paint.Join.ROUND; color = -1 }
    private val path = Path()
    private var tint: android.content.res.ColorStateList? = null
    private var part = if (playing) 1f else 0f // 0 is the triangle, 1 the bars
    private var move: androidx.dynamicanimation.animation.SpringAnimation? = null

    fun show(now: Boolean) {
        if (now == playing) return
        playing = now
        move?.cancel()
        move = Motion.glide(part, if (now) 1f else 0f, 0f, Motion.POP, { part = it; invalidateSelf() }, {})
    }

    // Four corners for each half, on the grid of 24 that the other icons use: top left, top right, bottom right, bottom left.
    private val triangle = arrayOf(floatArrayOf(8f, 5f, 13.5f, 8.5f, 13.5f, 15.5f, 8f, 19f), floatArrayOf(13.5f, 8.5f, 19f, 12f, 19f, 12f, 13.5f, 15.5f))
    private val bars = arrayOf(floatArrayOf(6.5f, 5.5f, 9.5f, 5.5f, 9.5f, 18.5f, 6.5f, 18.5f), floatArrayOf(14.5f, 5.5f, 17.5f, 5.5f, 17.5f, 18.5f, 14.5f, 18.5f))

    override fun draw(canvas: Canvas) {
        val unit = minOf(bounds.width(), bounds.height()) / 24f
        val left = bounds.exactCenterX() - 12 * unit
        val top = bounds.exactCenterY() - 12 * unit
        paint.strokeWidth = 1.2f * unit
        path.rewind()
        for (half in 0..1) for (i in 0..3) {
            val x = left + unit * (triangle[half][i * 2] + (bars[half][i * 2] - triangle[half][i * 2]) * part)
            val y = top + unit * (triangle[half][i * 2 + 1] + (bars[half][i * 2 + 1] - triangle[half][i * 2 + 1]) * part)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            if (i == 3) path.close()
        }
        canvas.drawPath(path, paint)
    }

    private fun colour() { paint.color = tint?.getColorForState(state, -1) ?: -1; invalidateSelf() }
    override fun setTintList(tint: android.content.res.ColorStateList?) { this.tint = tint; colour() }
    override fun isStateful() = tint?.isStateful == true
    override fun onStateChange(state: IntArray): Boolean { colour(); return true }
    override fun getIntrinsicWidth() = size
    override fun getIntrinsicHeight() = size
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Shows play or pause on a button, moving from one to the other. */
fun ImageView.showPlaying(playing: Boolean) {
    val shown = drawable as? PlayPause
    if (shown != null) return shown.show(playing)
    val tint = imageTintList
    setImageDrawable(PlayPause((24 * resources.displayMetrics.density).toInt(), playing))
    imageTintList = tint
}

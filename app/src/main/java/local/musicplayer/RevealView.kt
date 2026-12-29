package local.musicplayer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import androidx.core.animation.doOnEnd
import kotlin.math.hypot

/** Covers the screen with a picture of the old theme, and opens a growing circle in it to show the new one. */
class RevealView(context: Context, private val old: Bitmap, private val x: Float, private val y: Float) : View(context) {
    private val hole = Path()

    override fun onDraw(canvas: Canvas) {
        canvas.clipOutPath(hole)
        canvas.drawBitmap(old, 0f, 0f, null)
    }

    override fun onTouchEvent(event: MotionEvent) = true

    fun start() {
        val farthest = hypot(maxOf(x, old.width - x), maxOf(y, old.height - y))
        ValueAnimator.ofFloat(0f, farthest).setDuration(400).apply {
            interpolator = DecelerateInterpolator() // opens at once: a slow start looks like the app is stuck
            addUpdateListener {
                hole.rewind()
                hole.addCircle(x, y, it.animatedValue as Float, Path.Direction.CW)
                invalidate()
            }
            doOnEnd { (parent as? ViewGroup)?.removeView(this@RevealView) }
        }.start()
    }
}

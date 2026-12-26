package local.musicplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View

/** A square for how strong and how light a colour is, over a strip for the colour itself. */
class ColourPicker(context: Context, start: Int, private val changed: (Int) -> Unit) : View(context) {
    private val hsv = FloatArray(3).also { Color.colorToHSV(start, it) }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dp = context.resources.displayMetrics.density
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.WHITE; strokeWidth = 3 * dp; setShadowLayer(4f, 0f, 0f, Color.BLACK) }
    private val square = RectF()
    private val strip = RectF()
    private var onStrip = false
    val colour get() = Color.HSVToColor(hsv)

    override fun onMeasure(width: Int, height: Int) = setMeasuredDimension(MeasureSpec.getSize(width), (260 * dp).toInt())

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        square.set(24 * dp, 12 * dp, width - 24 * dp, height - 68 * dp)
        strip.set(24 * dp, height - 48 * dp, width - 24 * dp, height - 16 * dp)
    }

    override fun onDraw(canvas: Canvas) {
        val pure = Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f))
        paint.shader = LinearGradient(square.left, 0f, square.right, 0f, Color.WHITE, pure, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(square, 16 * dp, 16 * dp, paint)
        paint.shader = LinearGradient(0f, square.top, 0f, square.bottom, 0, Color.BLACK, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(square, 16 * dp, 16 * dp, paint)
        paint.shader = LinearGradient(strip.left, 0f, strip.right, 0f, IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f, 1f, 1f)) }, null, Shader.TileMode.CLAMP)
        canvas.drawRoundRect(strip, 16 * dp, 16 * dp, paint)
        canvas.drawCircle(square.left + hsv[1] * square.width(), square.top + (1 - hsv[2]) * square.height(), 11 * dp, mark)
        canvas.drawCircle(strip.left + hsv[0] / 360 * strip.width(), strip.centerY(), 13 * dp, mark)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) { onStrip = event.y > square.bottom + 10 * dp; parent.requestDisallowInterceptTouchEvent(true) }
        if (onStrip) hsv[0] = ((event.x - strip.left) / strip.width()).coerceIn(0f, 1f) * 359.9f
        else {
            hsv[1] = ((event.x - square.left) / square.width()).coerceIn(0f, 1f)
            hsv[2] = 1 - ((event.y - square.top) / square.height()).coerceIn(0f, 1f)
        }
        invalidate()
        changed(colour)
        return true
    }
}

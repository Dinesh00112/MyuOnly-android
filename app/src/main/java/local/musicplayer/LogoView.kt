package local.musicplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import androidx.core.graphics.PathParser
import android.view.View
import kotlin.math.PI
import kotlin.math.sin

/** The logo, the letter mu over "only", which can pulse. Same shape as drawable/ic_logo. */
class LogoView(context: Context, attributes: AttributeSet) : View(context, attributes) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val mu = PathParser.createPathFromPathData("M45,30V62M45,45C45,52 48,55 53,55C58,55 61,51 61,45M61,30V49C61,53.5 63,55.5 67,54")
    private val only = PathParser.createPathFromPathData("M39,67a4,4 0,1 1,0 8a4,4 0,1 1,0 -8zM47,75V67M47,70C47,66 55,66 55,70V75M60,63V75M65,67L69,75M73,67L67,80")

    /** 0 is the still logo, 1 is full movement. */
    var energy = 0f
        set(value) { field = value; invalidate() }
    var seconds = 0f

    override fun onDraw(canvas: Canvas) {
        canvas.scale(width / 108f, width / 108f)
        val grow = 1 + 0.08f * energy * sin(2 * PI * 1.6 * seconds).toFloat()
        canvas.scale(grow, grow, 54f, 54f)
        paint.strokeWidth = 6.5f
        canvas.drawPath(mu, paint)
        paint.strokeWidth = 3f
        canvas.drawPath(only, paint)
    }
}

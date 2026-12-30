package local.musicplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.PathParser
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * The opening, a short film of the logo. It starts very near a band of sound waves, out of focus. The camera pulls back while the strip
 * they run on bends into the O. The name comes out from behind it, and the camera goes through the O into the app.
 * index.html of the web version has the same film.
 */
object Opening {
    const val HOLD = 2.3f // from here the camera moves into the app
    const val END = 2.75f
    /** The short version for slower phones: the waves curl in and the name comes out, without blur, echoes or camera moves. */
    const val SHORT_FROM = 0.95f

    val letters: List<Path> = listOf("M57,42.6V20.6M57,31A10.4,10.4 0 0 1 67.4,20.6", "M75,20.6V32.6A10,10 0 0 0 95,32.6V20.6M95,32.6V45A10,10 0 0 1 85,55H80",
        "M108,11V34.6A8,8 0 0 0 116,42.6H118M102,20.6H118", "M129,5.4V42.6M129,30.6A10,10 0 0 1 149,30.6V42.6").map { PathParser.createPathFromPathData(it) }

    const val PIECES = 96
    private const val RADIUS = 28f
    private const val TURN = (2 * PI).toFloat()
    val x = FloatArray(PIECES + 1)
    val y = FloatArray(PIECES + 1)

    fun part(t: Float, from: Float, to: Float) = ((t - from) / (to - from)).coerceIn(0f, 1f)
    fun soft(v: Float) = v * v * v * (v * (v * 6 - 15) + 10)
    fun out(v: Float) = 1 - (1 - v).pow(4)
    fun into(v: Float) = v * v * v
    fun mix(from: Float, to: Float, amount: Float) = from + (to - from) * amount

    // The strip the waves run on, the same for all strands of a moment, so it is worked out once
    private var stripTime = Float.NaN
    private var stripEcho = false
    private val baseX = FloatArray(PIECES + 1)
    private val baseY = FloatArray(PIECES + 1)
    private val outX = FloatArray(PIECES + 1)
    private val outY = FloatArray(PIECES + 1)
    private val swell = FloatArray(PIECES + 1) { 3.6f + 2.6f * sin((it / PIECES.toFloat() - 0.75f) * TURN + 0.6f) }

    private fun strip(t: Float, echo: Boolean) {
        if (t == stripTime && echo == stripEcho) return
        stripTime = t
        stripEcho = echo
        val round = if (echo) 0f else soft(part(t, 0.78f, 1.55f))
        val curved = round > 0.001f
        for (i in 0..PIECES) {
            val s = (i / PIECES.toFloat() - 0.5f) * TURN
            val a = s * round
            outX[i] = sin(a)
            outY[i] = -cos(a)
            baseX[i] = if (curved) RADIUS / round * outX[i] else RADIUS * s
            baseY[i] = if (curved) RADIUS / round * (1 + outY[i]) - RADIUS * round else 0f
        }
    }

    /** Puts one of the waves in place for a time, from the faintest strand, 0, to the brightest, 1. An [echo] never bends. */
    fun bend(t: Float, strand: Float, echo: Float = 0f) {
        strip(t, echo != 0f)
        val loud = (0.35f + 0.65f * strand) * if (echo != 0f) 1f else soft(part(t, 0f, 0.6f)) * (1 + 0.5f * sin(PI.toFloat() * part(t, 0.3f, 1.5f)))
        val left = max(0f, 1.7f - t) // the waves run until the O is closed, and stop as the logo
        val shift = strand * PI.toFloat() * 0.95f + if (echo != 0f) echo - t * 5 else 3 * left * left
        for (i in 0..PIECES) {
            val high = swell[i] * loud * sin(5 * (i / PIECES.toFloat() - 0.75f) * TURN + shift)
            x[i] = baseX[i] + high * outX[i]
            y[i] = baseY[i] + high * outY[i]
        }
    }

    /** How far out of focus the picture is, in hundredths of the screen's smaller side. */
    fun blur(t: Float) = 4.5f * (1 - soft(part(t, 0f, 0.5f))) + 2.2f * sin(PI.toFloat() * part(t, 0.72f, 1.4f)).pow(2) + 5 * into(part(t, HOLD + 0.1f, END))
}

/** The camera of the opening. Once it is aimed, it puts points of the scene on the screen. */
private class Lens {
    var x = 0f
    var y = 0f
    var size = 1f // how much larger things are there
    private var zoom = 1f
    private var pan = 0f
    private var cosYaw = 1f; private var sinYaw = 0f
    private var cosPitch = 1f; private var sinPitch = 0f
    private var cosRoll = 1f; private var sinRoll = 0f

    fun aim(t: Float, still: Boolean) = with(Opening) {
        val near = part(t, 0f, 0.8f)
        val back = if (still) 1f else soft(part(t, 0.62f, 1.55f))
        val roll = if (still) 0f else mix(mix(-0.34f, -0.2f, near), 0f, soft(part(t, 0.62f, 1.7f)))
        zoom = mix(mix(4.6f, 3.4f, near), 1f, back) * (1 + 0.07f * sin(PI.toFloat() * part(t, 1.45f, 1.85f))) * (1 + 0.03f * part(t, 1.6f, HOLD))
        pan = mix(mix(-46f, 8f, near), 0f, back)
        val yaw = mix(mix(1.12f, 0.85f, near), 0f, back)
        val pitch = mix(0.5f, 0f, back)
        cosYaw = cos(yaw); sinYaw = sin(yaw); cosPitch = cos(pitch); sinPitch = sin(pitch); cosRoll = cos(roll); sinRoll = sin(roll)
    }

    fun place(fromX: Float, fromY: Float, z: Float) {
        val px = fromX - pan
        val x1 = px * cosYaw + z * sinYaw
        val z1 = -px * sinYaw + z * cosYaw
        val y1 = fromY * cosPitch - z1 * sinPitch
        size = 150 / max(28f, 150 + fromY * sinPitch + z1 * cosPitch) * zoom
        x = (x1 * cosRoll - y1 * sinRoll) * size
        y = (x1 * sinRoll + y1 * cosRoll) * size
    }

    private val shades = IntArray(24)

    /** Draws the wave that was put in place, thicker where it is nearer. */
    fun line(canvas: Canvas, layer: OpeningLayer, paint: Paint, strength: Float, thick: Float, down: Float = 0f, z: Float = 0f) {
        for (i in shades.indices) shades[i] = layer.shade(i / (shades.size - 1f), strength)
        place(Opening.x[0], Opening.y[0] + down, z)
        for (i in 1..Opening.PIECES) {
            val fromX = x
            val fromY = y
            val fromSize = size
            place(Opening.x[i], Opening.y[i] + down, z)
            paint.strokeWidth = thick * (fromSize + size) / 2
            paint.color = shades[((0.5f + (Opening.x[i] + Opening.y[i]) / 90).coerceIn(0f, 1f) * (shades.size - 1)).toInt()]
            canvas.drawLine(fromX, fromY, x, y, paint)
        }
    }
}

/** What both layers of the opening share. */
abstract class OpeningLayer(context: Context, attributes: AttributeSet) : View(context, attributes) {
    /** The colours at the two ends of the waves. */
    var first = 0xFF19E3FF.toInt()
    var last = 0xFF7A3CFF.toInt()
    /** Time since the film began. */
    var seconds = 0f
        set(value) { field = value; invalidate() }
    private val dark = context.getColor(R.color.splash)
    protected val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    /** On the dark ground a fainter line is a darker one. Real transparency would show where the pieces of the line overlap. */
    fun shade(at: Float, amount: Float) = ColorUtils.blendARGB(dark, ColorUtils.blendARGB(first, last, at), amount.coerceIn(0f, 1f))
    protected fun white(amount: Float) = ColorUtils.blendARGB(dark, 0xFFF6F6F6.toInt(), amount.coerceIn(0f, 1f))
    protected val unit get() = min(min(width.toFloat(), height * 0.8f), 620 * resources.displayMetrics.density) / 175
    protected fun soften(radius: Float) {
        if (Build.VERSION.SDK_INT >= 31) setRenderEffect(if (radius < 0.5f) null else RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
    }
}

/** Other waves, far behind and far in front, which stay out of focus. */
class EchoView(context: Context, attributes: AttributeSet) : OpeningLayer(context, attributes) {
    private val lens = Lens()

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) = soften(min(width, height) * 0.028f)

    override fun onDraw(canvas: Canvas): Unit = with(Opening) {
        val seen = part(seconds, 0.05f, 0.5f) * (1 - part(seconds, 1.2f, 1.8f))
        if (seen <= 0f) return@with
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(unit, unit)
        lens.aim(seconds, false)
        for ((z, down, strength, shift) in ECHOES) {
            bend(seconds * 0.8f, 1f, echo = shift)
            lens.line(canvas, this@EchoView, paint, strength * seen, 5f, down, z)
        }
    }

    private data class Echo(val z: Float, val down: Float, val strength: Float, val shift: Float)
    private companion object { val ECHOES = listOf(Echo(70f, -34f, 0.25f, 1f), Echo(50f, 30f, 0.35f, 2.6f), Echo(-46f, 26f, 0.6f, 4.4f)) }
}

/** The line itself, the rings of sound it sends out, and the name. */
class LogoView(context: Context, attributes: AttributeSet) : OpeningLayer(context, attributes) {
    private val lens = Lens()
    /** Without blur, rings, trails and camera moves. */
    var plain = false
    private var softened = false

    override fun onDraw(canvas: Canvas) = with(Opening) {
        val t = seconds
        val name = soft(part(t, 1.6f, 2.05f))
        val scale = mix(1f, 0.62f, name) // the mark becomes the first letter
        val left = -54.5f * name
        val up = -6 * name
        val push = if (plain) 0f else into(part(t, HOLD, END))
        canvas.translate(width / 2f, height / 2f)
        val near = unit * mix(1f, 16f, push)
        canvas.scale(near, near)
        soft(push.pow(0.5f)).let { canvas.translate(54.5f * it, 6 * it) } // towards the middle of the O

        if (!plain) for (start in RINGS) {
            val r = part(t, start, start + 0.75f)
            if (r <= 0f || r >= 1f) continue
            paint.color = shade(r, 0.5f * (1 - r).pow(1.5f))
            paint.strokeWidth = mix(4f, 0.5f, r)
            canvas.drawCircle(left, up, mix(30f, 120f, out(r)), paint)
        }

        canvas.save()
        canvas.translate(left, up)
        canvas.scale(scale, scale)
        val speed = part(t, 0.7f, 1f) * (1 - part(t, 1.3f, 1.6f))
        if (!plain && speed > 0f) for (ghost in 2 downTo 1) { // what the eye still sees of a fast line
            val before = t - ghost * 0.03f
            lens.aim(before, false)
            for (strand in TRAIL) { bend(before, strand); lens.line(canvas, this@LogoView, paint, 0.3f * speed * (1 - ghost / 3f) * strand, 2.2f) }
        }
        lens.aim(t, plain)
        val seen = (if (plain) part(t, SHORT_FROM, SHORT_FROM + 0.15f) else out(part(t, 0f, 0.25f)))
        val last = if (plain) 4 else 8
        for (i in 0..last) { val strand = i / last.toFloat(); bend(t, strand); lens.line(canvas, this@LogoView, paint, seen * (0.35f + 0.65f * strand), (0.7f + 0.9f * strand) * (if (plain) 1.6f else 1f)) }
        canvas.restore()

        if (name > 0f) {
            canvas.translate(-78.5f, -30f)
            canvas.clipRect(78.5f + left + 36 * scale, -20f, 500f, 100f) // the letters come out from behind the mark
            paint.strokeWidth = 4f
            for ((i, letter) in letters.withIndex()) {
                val here = out(part(t, 1.7f + i * 0.06f, 2.12f + i * 0.06f))
                if (here <= 0f) continue
                paint.color = white(here)
                canvas.save()
                canvas.translate(-(1 - here) * (40 + i * 24), 0f)
                canvas.drawPath(letter, paint)
                canvas.restore()
            }
        }
    }

    /** Sets the focus for the time. Called once a frame, before drawing. */
    fun focus() {
        val radius = if (plain) 0f else Opening.blur(seconds) * min(width, height) / 100f
        if (radius < 0.5f && !softened) return
        softened = radius >= 0.5f
        soften(radius)
    }

    private companion object { val RINGS = floatArrayOf(1.42f, 1.56f); val TRAIL = floatArrayOf(0.5f, 1f) }
}

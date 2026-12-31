package local.musicplayer

import android.app.Dialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

private const val TURN = (2 * PI).toFloat()

/** The measures of each strength of glass, from mostly blur to mostly shine. Lengths are in dp. */
object Glass {
    val NAMES = listOf("Blur", "Normal", "Realistic")
    val CORNERS = listOf("Square", "Soft", "Round")
    /** How much of a full rounding the person wants. */
    val round get() = floatArrayOf(0.25f, 0.6f, 1f)[Phone.corners]
    val blur get() = floatArrayOf(26f, 12f, 6f)[Phone.glass]
    val bend get() = floatArrayOf(0f, 26f, 42f)[Phone.glass]
    val rimWidth get() = floatArrayOf(1f, 1f, 1.8f)[Phone.glass]
    /** How strong the white of light across the upper half is. */
    val shine get() = intArrayOf(0, 0, 0x55)[Phone.glass]

    /** A tint of the app, thinner or thicker as this glass is. */
    fun tint(color: Int): Int {
        val alpha = ((color ushr 24) * floatArrayOf(1.2f, 1f, 0.82f)[Phone.glass]).toInt().coerceAtMost(245)
        return color and 0xFFFFFF or (alpha shl 24)
    }

    fun sheen(height: Float) = Paint().apply { shader = LinearGradient(0f, 0f, 0f, height * 0.55f, shine shl 24 or 0xFFFFFF, 0xFFFFFF, Shader.TileMode.CLAMP) }

    /** The reflection on a pane: a soft slanting streak of light, and a little coming back from below. */
    fun gloss(context: Context, box: RectF) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        val dark = context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        fun white(alpha: Int) = ((if (dark) alpha / 3 else alpha) shl 24) or 0xFFFFFF
        val lean = minOf(box.width(), box.height() * 2.5f)
        shader = LinearGradient(box.left, box.top, box.left + lean * 0.8f, box.top + lean * 0.55f,
            intArrayOf(white(0x66), white(0x14), white(0), white(0x8C), white(0x10), white(0), white(0x38)),
            floatArrayOf(0f, 0.22f, 0.42f, 0.54f, 0.66f, 0.82f, 1f), Shader.TileMode.CLAMP)
    }

    /** Draws every pane again after the strength was changed. */
    fun renew(view: View) {
        if (view is FrostedView) view.renew()
        view.invalidate()
        if (view is ViewGroup) for (i in 0 until view.childCount) renew(view.getChildAt(i))
    }
}

/** A rounded piece of glass to lay behind buttons and boxes: a see-through fill and light on its edge. */
class GlassDrawable(context: Context, private val corner: Float = Float.MAX_VALUE, private val tone: Int = R.color.glass) : Drawable() {
    private val density = context.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val base = context.getColor(tone)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = density; color = 0x22000000 }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = density }
    private val box = RectF()
    private var gloss: Paint? = null
    private val context = context

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        box.set(bounds)
        box.inset(density / 2, density / 2)
        gloss = Glass.gloss(context, box)
        val white = 0xFFFFFF
        rim.shader = LinearGradient(box.left, box.top, box.left + box.width() * 0.35f, box.top + box.height() * 1.4f,
            intArrayOf(white or (0xD0 shl 24), white or (0x18 shl 24), white or (0x08 shl 24), white or (0x70 shl 24)),
            floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        val round = minOf(corner, box.height() / 2, box.width() / 2) * Glass.round
        fill.color = Glass.tint(base)
        canvas.drawRoundRect(box, round, round, fill)
        if (Glass.shine > 0 && !Phone.light) canvas.drawRoundRect(box, round, round, Glass.sheen(box.height()).apply { isAntiAlias = true })
        if (!Phone.light) gloss?.let { canvas.drawRoundRect(box, round, round, it) }
        rim.strokeWidth = density * Glass.rimWidth
        canvas.drawRoundRect(box, round, round, edge)
        canvas.drawRoundRect(box, round, round, rim)
    }

    override fun getOutline(outline: android.graphics.Outline) = outline.setRoundRect(bounds, minOf(corner, bounds.height() / 2f, bounds.width() / 2f) * Glass.round)
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** The loading circle: the O of the logo, its strands flowing round. It moves only while it is on the screen. */
class LiquidDrawable(private val first: Int, private val last: Int) : Drawable(), android.graphics.drawable.Animatable {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val path = Path()

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        paint.shader = LinearGradient(bounds.left.toFloat(), bounds.top.toFloat(), bounds.right.toFloat(), bounds.bottom.toFloat(), first, last, Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        val t = (SystemClock.uptimeMillis() % 100_000) / 1000f
        val size = minOf(bounds.width(), bounds.height()).toFloat()
        for (strand in 0..2) {
            path.reset()
            for (i in 0..72) {
                val a = i / 72f * TURN
                val swell = 0.5f + 0.5f * sin(a - t * 2.4f)
                val r = size * (0.29f + 0.055f * swell * sin(5 * a + t * 5 + strand * 1.1f))
                val x = bounds.exactCenterX() + r * cos(a + t)
                val y = bounds.exactCenterY() + r * sin(a + t)
                if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            paint.strokeWidth = size * (0.03f + 0.018f * strand)
            paint.alpha = 110 + 70 * strand
            canvas.drawPath(path, paint)
        }
        if (isVisible) invalidateSelf()
    }

    override fun start() = invalidateSelf()
    override fun stop() {}
    override fun isRunning() = isVisible
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Waves like those of the opening, drifting slowly and faintly behind the screens, for the glass to bend. */
class WavesView(context: Context, attributes: AttributeSet) : View(context, attributes) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val path = Path()
    private val washPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val density = resources.displayMetrics.density
    private val seconds = 8f // the waves stand still, as they were at this moment

    init { setLayerType(LAYER_TYPE_HARDWARE, null) } // nothing here moves, so it is painted once and kept

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) = colour()

    /** Takes the colours of the app again. */
    private var washes = emptyList<Pair<Shader, FloatArray>>()

    fun colour() {
        softly = null
        val ends = intArrayOf(context.themed(R.attr.shineFrom), context.themed(R.attr.shineTo))
        washes = if (!context.getSharedPreferences("playlist", Context.MODE_PRIVATE).getBoolean("ambient", true) || width == 0) emptyList() else
            listOf(floatArrayOf(0.05f, 0.16f, 0.75f), floatArrayOf(1f, 0.38f, 0.65f), floatArrayOf(0f, 0.66f, 0.7f), floatArrayOf(0.95f, 0.9f, 0.75f)).mapIndexed { i, at ->
                val tone = ends[i % 2] and 0xFFFFFF
                val place = floatArrayOf(at[0] * width, at[1] * height, at[2] * width)
                android.graphics.RadialGradient(place[0], place[1], place[2], tone or (0x38 shl 24), tone, Shader.TileMode.CLAMP) as Shader to place
            }
        paint.shader = LinearGradient(0f, 0f, width.toFloat(), 0f, context.themed(R.attr.shineFrom), context.themed(R.attr.shineTo), Shader.TileMode.CLAMP)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) = paintWaves(canvas)

    private var softly: android.graphics.Bitmap? = null

    /** A small and so very soft copy of the waves. They stand still, so it is made once. */
    fun soft(): android.graphics.Bitmap? {
        if (width == 0 || height == 0 || Phone.light) return null
        softly?.let { return it }
        val small = android.graphics.Bitmap.createBitmap(width / SHRINK, height / SHRINK, android.graphics.Bitmap.Config.ARGB_8888)
        Canvas(small).apply { scale(1f / SHRINK, 1f / SHRINK) }.also(::paintWaves)
        return small.also { softly = it }
    }

    /** The waves, also for the glass that lies over them. */
    fun paintWaves(canvas: Canvas) {
        if (Phone.light) return
        for ((shader, at) in washes) canvas.drawCircle(at[0], at[1], at[2], washPaint.apply { this.shader = shader })
        // Two bands, one high and one low, of strands that run a little apart.
        for ((band, place) in floatArrayOf(0.24f, 0.72f).withIndex()) for (strand in 0..5) {
            val part = strand / 5f
            path.reset()
            for (i in 0..48) {
                val x = i / 48f
                val swell = 0.35f + 0.65f * sin((x * 0.8f + band * 0.4f) * PI.toFloat() + seconds * 0.11f).let { it * it }
                val y = height * (place + 0.05f * sin(x * 2.4f + seconds * 0.13f + band * 3)) +
                    46 * density * swell * (0.4f + 0.6f * part) * sin(x * 2.3f * TURN + part * 2.9f + seconds * (if (band == 0) 0.6f else -0.5f))
                if (i == 0) path.moveTo(0f, y) else path.lineTo(x * width, y)
            }
            paint.strokeWidth = density * (0.8f + 1.4f * part)
            paint.alpha = (22 + 46 * part).toInt()
            canvas.drawPath(path, paint)
        }
    }

    companion object { const val SHRINK = 8 }
}

/** A row on its own pane of the small player's glass, over the still waves. */
fun pane(main: MainActivity, row: View): android.widget.FrameLayout = android.widget.FrameLayout(main).apply {
    clipToOutline = true
    outlineProvider = object : android.view.ViewOutlineProvider() {
        override fun getOutline(view: View, outline: android.graphics.Outline) = outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f * Glass.round)
    }
    addView(FrostedView(context).apply { still = main.findViewById(R.id.waves) }, android.widget.FrameLayout.LayoutParams(-1, -1))
    addView(row, android.widget.FrameLayout.LayoutParams(-1, -1))
}

/** A glass box in the middle of the screen, which wells up. What is behind it is blurred by the screen that shows it. */
fun popup(context: Context, content: View): Dialog {
    val density = context.resources.displayMetrics.density
    val dialog = Dialog(context)
    dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
    content.background = GlassDrawable(context, 34 * density, R.color.sheet)
    content.clipToOutline = true
    dialog.setContentView(content)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(0))
        setDimAmount(0.22f)
        setLayout(minOf((360 * density).toInt(), context.resources.displayMetrics.widthPixels - (32 * density).toInt()), ViewGroup.LayoutParams.WRAP_CONTENT)
        setWindowAnimations(0)
    }
    content.scaleX = 0.8f; content.scaleY = 0.72f; content.alpha = 0f
    content.animate().scaleX(1f).setInterpolator(OvershootInterpolator(1.8f)).setDuration(340).start()
    content.animate().alpha(1f).setDuration(160).start()
    android.animation.ObjectAnimator.ofFloat(content, "scaleY", 0.72f, 1f).apply { interpolator = OvershootInterpolator(2.6f); duration = 420 }.start()
    return dialog
}

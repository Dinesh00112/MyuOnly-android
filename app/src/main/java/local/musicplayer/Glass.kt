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
    val blur get() = floatArrayOf(24f, 7f, 5f)[Phone.glass]
    val bend get() = if (Phone.spare) 0f else floatArrayOf(16f, 34f, 48f)[Phone.glass]
    val rimWidth get() = floatArrayOf(1f, 1f, 1.8f)[Phone.glass]
    /** How strong the white of light across the upper half is. */
    val shine get() = intArrayOf(0, 0, 0x55)[Phone.glass]

    /** A tint of the app, thinner or thicker as this glass is. */
    fun tint(color: Int): Int {
        val alpha = ((color ushr 24) * floatArrayOf(1.25f, 0.95f, 0.85f)[Phone.glass]).toInt().coerceAtMost(245)
        return color and 0xFFFFFF or (alpha shl 24)
    }

    fun sheen(height: Float) = Paint().apply { shader = LinearGradient(0f, 0f, 0f, height * 0.55f, shine shl 24 or 0xFFFFFF, 0xFFFFFF, Shader.TileMode.CLAMP) }

    /** Draws every pane again after the strength was changed. */
    fun renew(view: View) {
        if (view is FrostedView) view.renew()
        view.invalidate()
        if (view is ViewGroup) for (i in 0 until view.childCount) renew(view.getChildAt(i))
    }
}

/** A rounded piece of glass to lay behind buttons and boxes: a see-through fill and light on its edge. */
class GlassDrawable(context: Context, private val corner: Float = Float.MAX_VALUE, private val tone: Int = R.color.glass, private val least: Int = 0) : Drawable() {
    private val density = context.resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val base = context.getColor(tone)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = density; color = 0x22000000 }
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = density }
    private val box = RectF()

    override fun onBoundsChange(bounds: android.graphics.Rect) {
        box.set(bounds)
        box.inset(density / 2, density / 2)
        val white = 0xFFFFFF
        rim.shader = LinearGradient(box.left, box.top, box.left + box.width() * 0.35f, box.top + box.height() * 1.4f,
            intArrayOf(white or (0xD0 shl 24), white or (0x18 shl 24), white or (0x08 shl 24), white or (0x70 shl 24)),
            floatArrayOf(0f, 0.35f, 0.65f, 1f), Shader.TileMode.CLAMP)
    }

    override fun draw(canvas: Canvas) {
        val round = minOf(corner, box.height() / 2, box.width() / 2) * Glass.round
        fill.color = Glass.tint(base).let { if ((it ushr 24) >= least) it else it and 0xFFFFFF or (least shl 24) }
        canvas.drawRoundRect(box, round, round, fill)
        if (Glass.shine > 0 && !Phone.light) canvas.drawRoundRect(box, round, round, Glass.sheen(box.height()).apply { isAntiAlias = true })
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

    /** The two colours of the cover of the song that is on, if there is one. */
    var song: Pair<Int, Int>? = null
        set(value) { field = value; colour() }

    fun colour() {
        softly = null
        val ends = intArrayOf(song?.first ?: context.themed(R.attr.shineFrom), song?.second ?: context.themed(R.attr.shineTo))
        washes = if (!context.getSharedPreferences("playlist", Context.MODE_PRIVATE).getBoolean("ambient", true) || width == 0) emptyList() else
            listOf(floatArrayOf(0.05f, 0.16f, 0.75f), floatArrayOf(1f, 0.38f, 0.65f), floatArrayOf(0f, 0.66f, 0.7f), floatArrayOf(0.95f, 0.9f, 0.75f)).mapIndexed { i, at ->
                val tone = ends[i % 2] and 0xFFFFFF
                val place = floatArrayOf(at[0] * width, at[1] * height, at[2] * width)
                android.graphics.RadialGradient(place[0], place[1], place[2], tone or (0x38 shl 24), tone, Shader.TileMode.CLAMP) as Shader to place
            }
        paint.shader = LinearGradient(0f, 0f, width.toFloat(), 0f, ends[0], ends[1], Shader.TileMode.CLAMP)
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

    companion object { const val SHRINK = 3 }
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

/** A glass box in the middle of the screen, which wells up out of the place that was pressed. It can be pulled down to close it. */
fun popup(context: Context, content: View): Dialog {
    val density = context.resources.displayMetrics.density
    val screen = context.resources.displayMetrics
    val dialog = Dialog(context)
    dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
    // Without a blur behind it, the box has to hide what is there by itself.
    content.background = GlassDrawable(context, 34 * density, R.color.sheet, if (Phone.light || android.os.Build.VERSION.SDK_INT < 31) 0xFE else 0)
    content.clipToOutline = true
    val box = SheetBox(context) { dialog.dismiss() }.apply { addView(content) }
    dialog.setContentView(box)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(0))
        setDimAmount(0.22f)
        setLayout(minOf((360 * density).toInt(), screen.widthPixels - (32 * density).toInt()), ViewGroup.LayoutParams.WRAP_CONTENT)
        setWindowAnimations(0)
    }
    if (Motion.on) {
        box.alpha = 0f
        box.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                box.removeOnLayoutChangeListener(this)
                // The box grows from the side of it that the finger is on.
                box.pivotX = (Touch.lastDownX - (screen.widthPixels - box.width) / 2f).coerceIn(0f, box.width.toFloat())
                box.pivotY = (Touch.lastDownY - (screen.heightPixels - box.height) / 2f).coerceIn(0f, box.height.toFloat())
                box.scaleX = 0.6f; box.scaleY = 0.5f
                Motion.scale(box, 1f, Motion.POP)
                box.animate().alpha(1f).setDuration(140).start()
            }
        })
    }
    return dialog
}

/** A question, on the same glass as the other popups. */
fun question(context: Context) = com.google.android.material.dialog.MaterialAlertDialogBuilder(context)
    .setBackground(GlassDrawable(context, 34 * context.resources.displayMetrics.density, R.color.sheet, 0xFE))

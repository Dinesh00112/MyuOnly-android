package local.musicplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.ViewTreeObserver
import androidx.annotation.RequiresApi

/**
 * A pane of glass over what lies behind it: blurred, richer in colour, bent along the rim (Android 13).
 * Before Android 12, and with fewer effects, it is a plain color.
 */
class FrostedView(context: Context, attributes: AttributeSet? = null) : View(context, attributes), ViewTreeObserver.OnPreDrawListener {
    /** The view to blur. It must not contain this one. */
    var behind: View? = null
    /** How far the pane has been moved down from where it rests. It goes on showing what lies behind its resting place. */
    var lifted: () -> Float = { 0f }
    /** Taken once each time the pane comes on the screen: what changes behind a large pane is not worth a new blur each time. */
    var once = false
    /** The least blur, in dp. A large pane with words on it needs more than a small one to stay easy to read. */
    var softest = 0f
    /** No veil of glass colour over what is seen through: a large pane looks foggy with one. */
    var clear = false
    /** How far, in dp, the colours come apart where the rim bends the light, as through a prism. */
    var prism = 0f
    /** What lies further back still. It moves on its own and is taken as it is whenever the copy is renewed. */
    var waves: WavesView? = null

    /** Set for panes with nothing but the still waves behind: they are cheap enough to have many of and to scroll. */
    var still: WavesView? = null
    private val filtered = Paint(Paint.FILTER_BITMAP_FLAG)
    private var drop: RuntimeShader? = null // the liquid over a still background, drawn straight, with no layer of its own
    private val liquid = Paint()
    private var under: android.graphics.BitmapShader? = null
    private var underOf: android.graphics.Bitmap? = null
    private val moved = android.graphics.Matrix()

    private val node = if (Build.VERSION.SDK_INT >= 31) RenderNode("frosted") else null
    private var copied = IntArray(4) // where the last copy was taken
    private val mine = IntArray(2)
    private val theirs = IntArray(2)
    private val density = resources.displayMetrics.density
    private val corner = 36 * density
    private val shape = Path()
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * density; color = context.getColor(R.color.edge) }

    /** Takes the size its parent gets from the other views, and never makes the parent larger. */
    override fun onMeasure(width: Int, height: Int) {
        fun size(spec: Int) = if (MeasureSpec.getMode(spec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(spec) else 0
        setMeasuredDimension(size(width), size(height))
    }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) {
        if (width == 0 || height == 0) return
        val round = minOf(corner, height / 2f, width / 2f) * Glass.round
        shape.reset()
        shape.addRoundRect(0f, 0f, width.toFloat(), height.toFloat(), round, round, Path.Direction.CW)
        if (Build.VERSION.SDK_INT >= 31 && still == null) node!!.setRenderEffect(glass(width.toFloat(), height.toFloat(), round))
        drop = if (Build.VERSION.SDK_INT >= 33 && still != null && Glass.bend > 0f) lens(width.toFloat(), height.toFloat(), round) else null
    }

    /** Takes the chosen strength of glass. */
    fun renew() {
        onSizeChanged(width, height, width, height)
        copied = IntArray(4)
        invalidate()
    }

    @RequiresApi(31)
    private fun glass(width: Float, height: Float, round: Float): RenderEffect {
        val soft = maxOf(Glass.blur, softest) * density
        val richer = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(1.8f) })
        var effect = RenderEffect.createColorFilterEffect(richer, RenderEffect.createBlurEffect(soft, soft, Shader.TileMode.CLAMP))
        if (Build.VERSION.SDK_INT >= 33 && Glass.bend > 0f) {
            val lens = lens(width, height, round)
            effect = RenderEffect.createChainEffect(RenderEffect.createRuntimeShaderEffect(lens, "content"), effect)
        }
        return effect
    }

    @RequiresApi(33)
    private fun lens(width: Float, height: Float, round: Float) = RuntimeShader(LENS).apply {
        setFloatUniform("size", width, height)
        setFloatUniform("corner", round)
        setFloatUniform("edge", minOf(24 * density, height * 0.42f))
        setFloatUniform("bend", Glass.bend * density)
        setFloatUniform("split", prism * density)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (Build.VERSION.SDK_INT >= 31) {
            if (still == null) setLayerType(LAYER_TYPE_HARDWARE, null) // the blur is kept until what lies behind it changes
            viewTreeObserver.addOnPreDrawListener(this)
        }
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(this)
        super.onDetachedFromWindow()
    }

    /** Only renews the copy, in the frame that is being drawn anyway, so it asks for no extra frames. */
    override fun onPreDraw(): Boolean {
        if (still != null) {
            getLocationInWindow(mine)
            if (mine[0] != copied[0] || mine[1] != copied[1]) { copied = intArrayOf(mine[0], mine[1], width, height); invalidate() }
            return true
        }
        val view = behind
        if (once && !isShown) copied = IntArray(4)
        if (Build.VERSION.SDK_INT < 31 || view == null || !isShown || width == 0 || Phone.light) return true
        getLocationInWindow(mine)
        view.getLocationInWindow(theirs)
        mine[1] -= lifted().toInt()
        val place = intArrayOf(theirs[0] - mine[0], theirs[1] - mine[1], width, height)
        // Rounding can put a moving pane a point or two off, which is not worth taking the copy again.
        if (once && node!!.hasDisplayList() && place.indices.all { kotlin.math.abs(place[it] - copied[it]) <= 2 }) return true
        if (!view.isDirty && place.contentEquals(copied) && node!!.hasDisplayList()) return true
        copied = place
        node!!.setPosition(0, 0, width, height)
        val canvas = node.beginRecording()
        try {
            canvas.drawColor(context.getColor(R.color.bg))
            canvas.clipRect(0, 0, width, height) // what lies elsewhere is skipped
            waves?.let { far ->
                val back = IntArray(2).also(far::getLocationInWindow)
                canvas.save()
                canvas.translate((back[0] - mine[0]).toFloat(), (back[1] - mine[1]).toFloat())
                far.paintWaves(canvas)
                canvas.restore()
            }
            canvas.translate((theirs[0] - mine[0]).toFloat(), (theirs[1] - mine[1]).toFloat())
            view.draw(canvas)
        } finally {
            node.endRecording()
        }
        invalidate()
        return true
    }

    /** The still background as it lies under this pane now, bent by the liquid. */
    private fun drawStill(canvas: Canvas, far: WavesView) {
        canvas.drawColor(context.getColor(R.color.bg))
        val picture = far.soft() ?: return
        getLocationInWindow(mine)
        far.getLocationInWindow(theirs)
        if (underOf !== picture) { underOf = picture; under = android.graphics.BitmapShader(picture, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        val source = under ?: return
        moved.setScale(far.width / picture.width.toFloat(), far.height / picture.height.toFloat())
        moved.postTranslate((theirs[0] - mine[0]).toFloat(), (theirs[1] - mine[1]).toFloat())
        source.setLocalMatrix(moved)
        val bent = drop
        if (Build.VERSION.SDK_INT >= 33 && bent != null && canvas.isHardwareAccelerated) {
            bent.setInputShader("content", source)
            liquid.shader = bent
        } else liquid.shader = source
        canvas.drawPaint(liquid)
    }

    override fun onDraw(canvas: Canvas) {
        val far = still
        if (far != null && !Phone.light) {
            canvas.save()
            canvas.clipPath(shape)
            drawStill(canvas, far)
            canvas.drawColor(Glass.tint(context.getColor(R.color.glass)))
            finish(canvas)
            return
        }
        val glass = Build.VERSION.SDK_INT >= 31 && !Phone.light && canvas.isHardwareAccelerated && node!!.hasDisplayList()
        canvas.save()
        canvas.clipPath(shape)
        if (glass && Build.VERSION.SDK_INT >= 31) canvas.drawRenderNode(node!!)
        canvas.drawColor(if (!glass) context.getColor(R.color.bar) else if (clear) context.getColor(R.color.shade) else Glass.tint(context.getColor(R.color.glass)))
        finish(canvas)
    }

    /** Ends what was clipped to the pane's shape. */
    private fun finish(canvas: Canvas) {
        canvas.drawPath(shape, line) // half of it falls outside the clip, which leaves a hairline
        canvas.restore()
    }

    private companion object {
        /**
         * A drop of liquid: the middle swells what is under it a little, so that it seems to move beneath the surface;
         * near the rim it is bent hard, and no bright or mirrored line is drawn round it.
         */
        const val LENS = """
            uniform shader content;
            uniform float2 size;
            uniform float corner;
            uniform float edge;
            uniform float bend;
            uniform float split;
            float outside(float2 p) {
                float2 q = abs(p - size * 0.5) - (size * 0.5 - corner);
                return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - corner;
            }
            float2 inside(float2 p) { return clamp(p, float2(0.5), size - 0.5); }
            half4 main(float2 p) {
                float near = clamp(1.0 + outside(p) / edge, 0.0, 1.0);
                float2 way = float2(outside(p + float2(1.0, 0.0)) - outside(p - float2(1.0, 0.0)),
                                    outside(p + float2(0.0, 1.0)) - outside(p - float2(0.0, 1.0)));
                way /= max(length(way), 0.001);
                float2 swell = size * 0.5 + (p - size * 0.5) * float2(0.97, 0.9);
                float2 at = mix(swell, p, near) - way * bend * near * near;
                half4 seen = content.eval(inside(at));
                float2 apart = way * split * near * near;
                if (split > 0.0 && near > 0.0) {
                    seen.r = content.eval(inside(at - apart)).r;
                    seen.b = content.eval(inside(at + apart)).b;
                }
                return seen;
            }
        """
    }
}

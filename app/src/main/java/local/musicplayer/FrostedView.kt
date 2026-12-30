package local.musicplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.os.Build
import android.util.AttributeSet
import android.view.View
import android.view.ViewTreeObserver

/** Shows a blurred copy of what lies behind it, like frosted glass. Before Android 12 it is a plain color. */
class FrostedView(context: Context, attributes: AttributeSet) : View(context, attributes), ViewTreeObserver.OnPreDrawListener {
    /** The view to blur. It must not contain this one. */
    var behind: View? = null

    private val node = if (Build.VERSION.SDK_INT >= 31) RenderNode("frosted") else null
    private var copied = IntArray(4) // where the last copy was taken
    private val mine = IntArray(2)
    private val theirs = IntArray(2)
    private val radius = 22 * resources.displayMetrics.density

    /** Takes the size its parent gets from the other views, and never makes the parent larger. */
    override fun onMeasure(width: Int, height: Int) {
        fun size(spec: Int) = if (MeasureSpec.getMode(spec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(spec) else 0
        setMeasuredDimension(size(width), size(height))
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (Build.VERSION.SDK_INT >= 31) {
            node!!.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP))
            setLayerType(LAYER_TYPE_HARDWARE, null) // the blur is kept until what lies behind it changes
            viewTreeObserver.addOnPreDrawListener(this)
        }
    }

    override fun onDetachedFromWindow() {
        viewTreeObserver.removeOnPreDrawListener(this)
        super.onDetachedFromWindow()
    }

    /** Only renews the copy, in the frame that is being drawn anyway, so it asks for no extra frames. */
    override fun onPreDraw(): Boolean {
        val view = behind
        if (Build.VERSION.SDK_INT < 31 || view == null || !isShown || width == 0 || Phone.light) return true
        getLocationInWindow(mine)
        view.getLocationInWindow(theirs)
        val place = intArrayOf(theirs[0] - mine[0], theirs[1] - mine[1], width, height)
        if (!view.isDirty && place.contentEquals(copied) && node!!.hasDisplayList()) return true
        copied = place
        node!!.setPosition(0, 0, width, height)
        val canvas = node.beginRecording()
        try {
            canvas.drawColor(context.getColor(R.color.bg))
            canvas.clipRect(0, 0, width, height) // what lies elsewhere is skipped
            canvas.translate((theirs[0] - mine[0]).toFloat(), (theirs[1] - mine[1]).toFloat())
            view.draw(canvas)
        } finally {
            node.endRecording()
        }
        return true
    }

    override fun onDraw(canvas: Canvas) {
        val glass = Build.VERSION.SDK_INT >= 31 && !Phone.light && canvas.isHardwareAccelerated && node!!.hasDisplayList()
        if (glass && Build.VERSION.SDK_INT >= 31) canvas.drawRenderNode(node!!)
        val tint = context.tint()
        canvas.drawColor(if (glass) tint and 0xFFFFFF or (0xA6 shl 24) else tint)
    }
}

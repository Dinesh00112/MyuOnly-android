package local.musicplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.widget.LinearLayout

/**
 * The player's buttons as drops of glass. The one in the middle holds the other two, which pull away from it as the
 * player opens, with a neck of liquid between them until it breaks, and run back into it as the player closes.
 */
class GooRow(context: Context, attributes: AttributeSet) : LinearLayout(context, attributes) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x26FFFFFF }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 0.6f * density; color = 0x24FFFFFF }
    private val whole = Path()
    private val piece = Path()

    /** 0 with the three drops in one, 1 with each in its place. */
    var spread = 1f
        set(value) {
            if (field == value || childCount < 5) return
            field = value
            val middle = getChildAt(2)
            for (side in listOf(getChildAt(0), getChildAt(4))) {
                side.translationX = ((middle.left + middle.right) - (side.left + side.right)) / 2f * (1 - value)
                side.alpha = ((value - 0.25f) / 0.5f).coerceIn(0f, 1f)
            }
            invalidate()
        }

    init { setWillNotDraw(false) }

    /** As round as the person likes their corners: a circle at the most. */
    private fun drop(path: Path, x: Float, y: Float, half: Float) = path.addRoundRect(x - half, y - half, x + half, y + half, half * Glass.round, half * Glass.round, Path.Direction.CW)

    override fun onDraw(canvas: Canvas) {
        if (childCount < 5) return
        val middle = getChildAt(2)
        val cx = (middle.left + middle.right) / 2f
        val cy = (middle.top + middle.bottom) / 2f
        val big = middle.width / 2f * middle.scaleX
        whole.rewind()
        drop(whole, cx, cy, big)
        for (side in listOf(getChildAt(0), getChildAt(4))) {
            val x = (side.left + side.right) / 2f + side.translationX
            val small = side.width / 2f * 0.86f * side.scaleX
            piece.rewind()
            drop(piece, x, cy, small)
            whole.op(piece, Path.Op.UNION)
            // The neck thins as they part, and breaks.
            val apart = kotlin.math.abs(cx - x) - big - small
            val hold = 1 - apart / (36 * density)
            if (hold <= 0f) continue
            val thick = small * 0.85f
            val waist = thick * minOf(hold, 1f)
            val half = (cx + x) / 2
            piece.rewind()
            piece.moveTo(x, cy - thick)
            piece.quadTo(half, cy - 2 * waist + thick, cx, cy - thick)
            piece.lineTo(cx, cy + thick)
            piece.quadTo(half, cy + 2 * waist - thick, x, cy + thick)
            piece.close()
            whole.op(piece, Path.Op.UNION)
        }
        canvas.drawPath(whole, paint)
        canvas.drawPath(whole, line)
    }
}

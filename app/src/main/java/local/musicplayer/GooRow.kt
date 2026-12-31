package local.musicplayer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.widget.ImageButton
import android.widget.LinearLayout

/**
 * A row of buttons, each on a drop of the same glass as the small player. In the playback row, as the player closes they run together into one drop; as it opens
 * they pull apart, with a neck of liquid between neighbours until it breaks.
 */
class GooRow(context: Context, attributes: AttributeSet) : LinearLayout(context, attributes) {
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Glass.tint(context.getColor(R.color.glass)) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 1.2f * density; color = context.getColor(R.color.edge) }
    private val whole = Path()
    private val piece = Path()
    private var parting: ValueAnimator? = null

    private val buttons get() = (0 until childCount).map { getChildAt(it) }.filterIsInstance<ImageButton>()

    /** 0 with the drops in one, 1 with each in its place. */
    private var spread = 1f

    /** Follows the player as it is moved, unless the drops are pulling apart by themselves. */
    fun follow(value: Float) { if (parting == null) place(value) }

    /** Gathers the drops into one and lets them pull apart, a little past their places and back. */
    fun part() {
        parting?.cancel()
        if (!Motion.on) return place(1f)
        place(0f)
        parting = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 620
            startDelay = 160
            interpolator = android.view.animation.PathInterpolator(0.45f, 0f, 0.25f, 1.18f)
            addUpdateListener { place(it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { parting = null; buttons.forEach { Motion.jelly(it, 0.3f) }; invalidate() }
            })
            start()
        }
    }

    /** Stops pulling apart, so that the drops follow the player again. */
    fun hold() { parting?.cancel(); parting = null }

    private fun place(value: Float) {
        spread = value
        val all = buttons
        val middle = all.minByOrNull { kotlin.math.abs((it.left + it.right) / 2f - width / 2f) } ?: return
        for (button in all) {
            button.translationX = (width / 2f - (button.left + button.right) / 2f) * (1 - value)
            // Only one picture shows while they are in one drop.
            button.alpha = if (button === middle) 1f else ((value - 0.2f) / 0.5f).coerceIn(0f, 1f)
        }
        invalidate()
    }

    init { setWillNotDraw(false); clipChildren = false }

    /** As round as the person likes their corners: a circle at the most. */
    private fun drop(path: Path, x: Float, y: Float, half: Float) = path.addRoundRect(x - half, y - half, x + half, y + half, half * Glass.round, half * Glass.round, Path.Direction.CW)

    override fun onDraw(canvas: Canvas) {
        paint.color = Glass.tint(context.getColor(R.color.glass)) // the strength of glass can change while the player is there
        // Where each drop is and how large: the play button's is the whole button, the others a little inside theirs.
        val drops = buttons.filter { it.visibility == VISIBLE }.map {
            val half = it.width / 2f * (if (it.id == R.id.play) 1f else 0.88f) * (it.scaleX + it.scaleY) / 2
            Triple((it.left + it.right) / 2f + it.translationX, (it.top + it.bottom) / 2f, half)
        }.sortedBy { it.first }
        if (drops.isEmpty()) return
        whole.rewind()
        // Necks reach far while the drops are parting, and not at all once they rest.
        val reach = 44 * density * ((1 - spread) * 2.5f).coerceIn(0f, 1f)
        drops.forEachIndexed { i, (x, y, half) ->
            piece.rewind()
            drop(piece, x, y, half)
            whole.op(piece, Path.Op.UNION)
            val (nx, ny, next) = drops.getOrNull(i + 1) ?: return@forEachIndexed
            val hold = if (reach <= 0f) 0f else 1 - (nx - x - half - next) / reach
            if (hold <= 0f) return@forEachIndexed
            val thick = minOf(half, next) * 0.85f
            val waist = thick * minOf(hold, 1f)
            val between = (x + nx) / 2
            piece.rewind()
            piece.moveTo(x, y - thick)
            piece.quadTo(between, y - 2 * waist + thick, nx, ny - thick)
            piece.lineTo(nx, ny + thick)
            piece.quadTo(between, y + 2 * waist - thick, x, y + thick)
            piece.close()
            whole.op(piece, Path.Op.UNION)
        }
        canvas.drawPath(whole, paint)
        canvas.drawPath(whole, line)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        if (parting == null) place(spread)
    }
}

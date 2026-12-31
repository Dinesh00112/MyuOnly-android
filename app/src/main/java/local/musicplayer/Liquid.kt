package local.musicplayer

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.graphics.Outline
import android.graphics.Path
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.View
import android.view.ViewOutlineProvider
import androidx.annotation.RequiresApi
import androidx.core.view.doOnPreDraw
import kotlin.math.PI
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The liquid way things open and close: a capsule of glass wells up where the finger was, stretches and settles into
 * its shape, while a ring of bent glass runs out across the page. Closing runs back into the capsule.
 */
object Liquid {
    /** The shape, [t] of the way (0 is the drop, 1 the whole box), of a box [width] by [height] grown from ([x], [y]). */
    fun shape(path: Path, t: Float, x: Float, y: Float, width: Float, height: Float, corner: Float, drop: Float) {
        val part = t.coerceIn(0f, 1f)
        val tall = part * (0.55f + 0.45f * part) // the height follows the width, which is the stretch
        fun between(from: Float, to: Float, how: Float) = from + (to - from) * how
        val left = between(x - drop, 0f, part)
        val right = between(x + drop, width, part)
        val top = between(y - drop, 0f, tall)
        val bottom = between(y + drop, height, tall)
        val round = minOf(between(drop, corner, part), (right - left) / 2, (bottom - top) / 2).coerceAtLeast(0f)
        path.rewind()
        path.addRoundRect(left, top, right, bottom, round, round, Path.Direction.CW)
    }

    /** Where the last touch was, inside [view]. */
    private fun finger(view: View): Pair<Float, Float> {
        val place = IntArray(2).also(view::getLocationInWindow)
        return (Touch.lastDownX - place[0]).coerceIn(0f, view.width.toFloat()) to (Touch.lastDownY - place[1]).coerceIn(0f, view.height.toFloat())
    }

    /** A page wells up from where the finger was. */
    fun reveal(view: View) {
        view.visibility = View.VISIBLE
        if (!Motion.on) return
        view.doOnPreDraw { ripple(view); clip(view, true) {} }
    }

    /** Shows a page at once, also one that was on its way out. */
    fun stay(view: View) {
        if (view.getTag(R.id.closing) == true) (view.getTag(R.id.liquid) as? Animator)?.cancel()
        view.visibility = View.VISIBLE
    }

    /** A page draws itself back into a drop and is gone. */
    fun hide(view: View, done: () -> Unit = {}) {
        fun gone() { view.visibility = View.GONE; done() }
        if (view.getTag(R.id.closing) == true) return // already on its way
        if (!Motion.on || view.width == 0 || view.visibility != View.VISIBLE) return gone()
        clip(view, false) { gone() }
    }

    private fun clip(view: View, open: Boolean, done: () -> Unit) {
        (view.getTag(R.id.liquid) as? Animator)?.cancel()
        view.setTag(R.id.closing, !open)
        val (x, y) = finger(view)
        val drop = 28 * view.resources.displayMetrics.density
        var t = if (open) 0f else 1f
        view.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(of: View, outline: Outline) {
                fun between(from: Float, to: Float) = (from + (to - from) * t).toInt()
                val swell = sin(PI.toFloat() * t.coerceIn(0f, 1f)) * drop
                outline.setRoundRect(between(x - drop, 0f), between(y - drop, 0f), between(x + drop, of.width.toFloat()), between(y + drop, of.height.toFloat()), (drop * (1 - t).coerceAtLeast(0f) + swell) * Glass.round)
            }
        }
        view.clipToOutline = true
        val run = ValueAnimator.ofFloat(t, 1f - t)
        run.duration = if (open) 300 else 200
        run.interpolator = android.view.animation.PathInterpolator(0.22f, 1f, 0.36f, 1f)
        var arrived = false
        run.addUpdateListener {
            t = it.animatedValue as Float; view.alpha = (t * 4).coerceIn(0f, 1f); view.invalidateOutline()
            if (open && t > 0.96f && !arrived) { arrived = true; Motion.jelly(view, 0.4f) } // as it gets there, not after
        }
        run.addListener(object : AnimatorListenerAdapter() {
            private var cancelled = false
            override fun onAnimationCancel(animation: Animator) { cancelled = true }
            override fun onAnimationEnd(animation: Animator) {
                view.setTag(R.id.closing, false)
                view.alpha = 1f
                view.clipToOutline = false
                view.outlineProvider = ViewOutlineProvider.BACKGROUND
                if (!cancelled) done()
            }
        })
        view.setTag(R.id.liquid, run)
        run.start()
    }

    /** A ring of bent glass, with a little light on it, runs out from the finger across [view]. Android 13. */
    fun ripple(view: View) {
        if (Build.VERSION.SDK_INT < 33 || !Motion.on || Phone.light || Phone.spare || view.width == 0) return
        run(view)
    }

    @RequiresApi(33)
    private fun run(view: View) {
        (view.getTag(R.id.ripple) as? Animator)?.cancel()
        val (x, y) = finger(view)
        val density = view.resources.displayMetrics.density
        val shader = RuntimeShader(RIPPLE)
        shader.setFloatUniform("from", x, y)
        shader.setFloatUniform("size", view.width.toFloat(), view.height.toFloat())
        shader.setFloatUniform("band", 44 * density)
        val far = hypot(maxOf(x, view.width - x), maxOf(y, view.height - y))
        val run = ValueAnimator.ofFloat(0f, 1f).setDuration(360)
        run.addUpdateListener {
            val part = it.animatedValue as Float
            shader.setFloatUniform("radius", part * (far + 60 * density))
            shader.setFloatUniform("strength", 16 * density * (1 - part))
            view.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
        }
        run.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) = view.setRenderEffect(null)
        })
        view.setTag(R.id.ripple, run)
        run.start()
    }

    private const val RIPPLE = """
        uniform shader content;
        uniform float2 from;
        uniform float2 size;
        uniform float radius;
        uniform float band;
        uniform float strength;
        half4 main(float2 p) {
            float2 way = p - from;
            float d = max(length(way), 1.0);
            float k = (d - radius) / band;
            float near = exp(-k * k);
            float2 at = clamp(p - way / d * strength * near * cos(k * 1.6), float2(0.5), size - 0.5);
            half4 seen = content.eval(at);
            seen.rgb += half3(0.004 * near * strength / band * 10.0) * seen.a;
            return seen;
        }
    """
}

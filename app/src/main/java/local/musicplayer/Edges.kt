package local.musicplayer

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.AbsListView
import android.widget.ScrollView
import androidx.annotation.RequiresApi
import androidx.core.widget.NestedScrollView
import androidx.recyclerview.widget.RecyclerView

/**
 * What scrolls towards the top or bottom of a page goes softly out of focus and fades, a little more the nearer it
 * gets. The middle stays sharp, and so does an end of the page that has nothing further to scroll to. Android 13.
 */
object Edges {
    /** Does this for every page that scrolls up and down below [root]. */
    fun soften(root: View) {
        if (Build.VERSION.SDK_INT < 33 || Phone.light || Phone.spare) return
        if (root is ScrollView || root is NestedScrollView || root is AbsListView || root is RecyclerView) Edge(root).attach()
        else if (root is ViewGroup) for (i in 0 until root.childCount) soften(root.getChildAt(i))
    }

    @RequiresApi(33)
    private class Edge(private val view: View) : ViewTreeObserver.OnPreDrawListener, View.OnAttachStateChangeListener {
        private val density = view.resources.displayMetrics.density
        private val across = RuntimeShader(BLUR)
        private val down = RuntimeShader(BLUR)
        private var top = 0f // how strong each edge is now
        private var bottom = 0f
        private var set = ""

        fun attach() {
            view.addOnAttachStateChangeListener(this)
            if (view.isAttachedToWindow) onViewAttachedToWindow(view)
        }

        override fun onViewAttachedToWindow(v: View) = view.viewTreeObserver.addOnPreDrawListener(this)
        override fun onViewDetachedFromWindow(v: View) = view.viewTreeObserver.removeOnPreDrawListener(this)

        override fun onPreDraw(): Boolean {
            if (!view.isShown || view.width == 0 || view.height == 0) return true
            // It comes in with the first stretch of scrolling, so that a heading barely moved is still sharp.
            val gone = when (view) { is RecyclerView -> view.computeVerticalScrollOffset(); is AbsListView -> Int.MAX_VALUE; else -> view.scrollY }
            val wantTop = if (view.canScrollVertically(-1)) (gone / (96 * density)).coerceAtMost(1f) else 0f
            val wantBottom = if (view.canScrollVertically(1)) 1f else 0f
            top = step(top, wantTop)
            bottom = step(bottom, wantBottom)
            // The bands reach as far as whatever floats over that end of the page.
            val high = maxOf(56 * density, view.paddingTop.toFloat()).coerceAtMost(view.height / 4f)
            val low = maxOf(72 * density, view.paddingBottom.toFloat()).coerceAtMost(view.height / 4f)
            val now = "$top $bottom $high $low ${view.width} ${view.height}"
            if (now == set) return true
            set = now
            if (top == 0f && bottom == 0f) view.setRenderEffect(null) else {
                for ((shader, way) in listOf(across to (1f to 0f), down to (0f to 1f))) {
                    shader.setFloatUniform("size", view.width.toFloat(), view.height.toFloat())
                    shader.setFloatUniform("bands", high, low)
                    shader.setFloatUniform("strength", top, bottom)
                    shader.setFloatUniform("way", way.first, way.second)
                    shader.setFloatUniform("radius", 14 * density)
                }
                across.setFloatUniform("fade", 0f)
                down.setFloatUniform("fade", 0.85f)
                view.setRenderEffect(RenderEffect.createChainEffect(
                    RenderEffect.createRuntimeShaderEffect(down, "content"), RenderEffect.createRuntimeShaderEffect(across, "content")))
            }
            if (top != wantTop || bottom != wantBottom) view.postInvalidateOnAnimation()
            return true
        }

        private fun step(now: Float, to: Float) = if (kotlin.math.abs(to - now) < 0.06f) to else now + (to - now) * 0.2f
    }

    private const val BLUR = """
        uniform shader content;
        uniform float2 size;
        uniform float2 bands;
        uniform float2 strength;
        uniform float2 way;
        uniform float radius;
        uniform float fade;
        half4 main(float2 p) {
            float t = clamp(1.0 - p.y / bands.x, 0.0, 1.0) * strength.x;
            float b = clamp(1.0 - (size.y - p.y) / bands.y, 0.0, 1.0) * strength.y;
            float near = max(t, b);
            if (near <= 0.001) return content.eval(p);
            float soft = near * near * (3.0 - 2.0 * near); // no line where it begins
            float2 apart = way * radius * soft / 5.0;
            half4 sum = half4(0.0);
            float all = 0.0;
            for (int i = -5; i <= 5; i++) {
                float weight = exp(-float(i * i) / 12.0);
                sum += content.eval(clamp(p + apart * float(i), float2(0.5), size - 0.5)) * weight;
                all += weight;
            }
            return sum / all * (1.0 - fade * soft * soft);
        }
    """
}

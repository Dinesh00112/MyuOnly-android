package local.musicplayer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout

/** A cover with its names. Artists, tagged "boxed", sit in a frosted glass box; albums and songs are left plain, shaded only while chosen. */
class AlbumBox(context: Context, attributes: AttributeSet) : LinearLayout(context, attributes) {
    private val density = resources.displayMetrics.density
    private val glass = GlassDrawable(context, 20 * density, R.color.glass)
    private val colours = Paint(Paint.FILTER_BITMAP_FLAG)
    private val chosen = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = context.themed(com.google.android.material.R.attr.colorSecondaryContainer) }
    private val box = RectF()
    private val round = Path()
    private var cover: Drawable? = null
    private var blurred: Bitmap? = null

    init { setWillNotDraw(false) }

    override fun onDraw(canvas: Canvas) {
        val gap = (4 * density).toInt() // between one box and the next
        box.set(gap.toFloat(), gap.toFloat(), (width - gap).toFloat(), (height - gap).toFloat())
        round.rewind()
        val bend = 20 * density * Glass.round
        round.addRoundRect(box, bend, bend, Path.Direction.CW)
        if (tag != "boxed") {
            if (isSelected) canvas.drawPath(round, chosen)
            return
        }
        val now = findViewById<ImageView>(R.id.art)?.drawable
        if (now !== cover) {
            cover = now
            // A handful of dots, stretched again, is a very soft blur that costs next to nothing.
            blurred = if (Phone.light) null else (now as? BitmapDrawable)?.bitmap?.let { picture ->
                runCatching { Bitmap.createScaledBitmap(Bitmap.createScaledBitmap(picture, 32, 32, true), 6, 6, true) }.getOrNull()
            }
        }
        canvas.save()
        canvas.clipPath(round)
        val dark = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        colours.alpha = if (dark) 150 else 70 // names are read over it
        blurred?.let { canvas.drawBitmap(it, null, box, colours) }
        if (isSelected) canvas.drawPath(round, chosen)
        canvas.restore()
        glass.setBounds(box.left.toInt(), box.top.toInt(), box.right.toInt(), box.bottom.toInt())
        glass.draw(canvas)
    }

    /** A cover that arrives later draws the box again. */
    override fun onDescendantInvalidated(child: View, target: View) {
        super.onDescendantInvalidated(child, target)
        if (target is ImageView && target.drawable !== cover) invalidate()
    }

    override fun dispatchSetSelected(selected: Boolean) {
        super.dispatchSetSelected(selected)
        invalidate()
    }
}

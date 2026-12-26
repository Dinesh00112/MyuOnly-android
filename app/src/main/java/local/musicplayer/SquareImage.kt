package local.musicplayer

import android.content.Context
import android.util.AttributeSet
import android.widget.ImageView

/** A picture that is as large a square as its space allows. */
class SquareImage(context: Context, attributes: AttributeSet) : ImageView(context, attributes) {
    override fun onMeasure(width: Int, height: Int) {
        val side = MeasureSpec.makeMeasureSpec(minOf(MeasureSpec.getSize(width), MeasureSpec.getSize(height)), MeasureSpec.EXACTLY)
        super.onMeasure(side, side)
    }
}

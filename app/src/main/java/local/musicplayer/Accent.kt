package local.musicplayer

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.util.TypedValue
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.ColorResourcesOverride

/** The colour of buttons, links, bars and switches, as the person chose it. */
enum class Accent(val style: Int, val swatch: Int) {
    Teal(0, R.color.accent), Blue(R.style.Accent_Blue, R.color.accent_blue), Purple(R.style.Accent_Purple, R.color.accent_purple),
    Pink(R.style.Accent_Pink, R.color.accent_pink), Orange(R.style.Accent_Orange, R.color.accent_orange), Red(R.style.Accent_Red, R.color.accent_red), Custom(R.style.Accent_Custom, R.color.accent_custom)
}

/** The person's own colour, made darker for a light screen or lighter for a dark one until it can be read. */
fun readable(colour: Int, dark: Boolean): Int {
    var out = colour or (0xFF shl 24)
    val towards = if (dark) Color.WHITE else Color.BLACK
    var steps = 0
    while (steps++ < 40 && (if (dark) ColorUtils.calculateLuminance(out) < 0.3 else ColorUtils.calculateLuminance(out) > 0.18)) out = ColorUtils.blendARGB(out, towards, 0.08f)
    return out
}

/** Puts the person's own colour in the place kept for it. Phones older than Android 11 cannot do this. */
fun applyOwnColour(context: Context, colour: Int) {
    if (Build.VERSION.SDK_INT < 30) return
    val dark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    val accent = readable(colour, dark)
    ColorResourcesOverride.getInstance()?.applyIfPossible(context, mapOf(R.color.accent_custom to accent,
        R.color.on_accent_custom to if (dark) 0xFF0B1416.toInt() else Color.WHITE,
        R.color.tint_custom to ColorUtils.blendARGB(context.getColor(R.color.bg), accent, 0.28f)))
}

private fun Context.themed(attribute: Int) = TypedValue().also { theme.resolveAttribute(attribute, it, true) }.data

/** The chosen colour. Only an activity's context knows it. */
fun Context.accent() = themed(androidx.appcompat.R.attr.colorPrimary)

/** The soft version of the chosen colour. */
fun Context.tint() = themed(com.google.android.material.R.attr.colorSecondaryContainer)

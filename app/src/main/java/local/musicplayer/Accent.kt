package local.musicplayer

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.util.TypedValue
import androidx.core.graphics.ColorUtils
import com.google.android.material.color.ColorResourcesOverride

/** The colour of buttons, links, bars and switches, as the person chose it. Its place in the list is what is saved, so new ones go last. */
enum class Accent(val style: Int, private val from: Long, private val to: Long) {
    Brand(0, 0xFF19E3FF, 0xFF7A3CFF), Blue(R.style.Accent_Blue, 0xFF5CD0FF, 0xFF3D63F0),
    Purple(R.style.Accent_Purple, 0xFFDDB0FF, 0xFF6A45F0), Pink(R.style.Accent_Pink, 0xFFFF9FB8, 0xFFC83CD0),
    Orange(R.style.Accent_Orange, 0xFFFFD06B, 0xFFF0523C), Red(R.style.Accent_Red, 0xFFFFA070, 0xFFE0306A),
    Custom(R.style.Accent_Custom, 0, 0), Teal(R.style.Accent_Teal, 0xFF5CF0B8, 0xFF1590C0);

    /** The two ends of its gradient at full brightness, for the opening and the dots in Settings. [own] is the person's own colour. */
    fun ends(own: Int) = if (this == Custom) turned(own, -OWN_TURN, 0.12f) to turned(own, OWN_TURN, -0.08f) else from.toInt() to to.toInt()
}

private const val OWN_TURN = 24f

/** The same colour a little further round the colour circle, and lighter or darker. */
private fun turned(colour: Int, degrees: Float, lighter: Float): Int {
    val hsl = FloatArray(3)
    ColorUtils.colorToHSL(colour or (0xFF shl 24), hsl)
    hsl[0] = (hsl[0] + degrees + 360) % 360
    hsl[2] = (hsl[2] + lighter).coerceIn(0f, 1f)
    return ColorUtils.HSLToColor(hsl)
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
        R.color.shine_custom_from to readable(turned(accent, -OWN_TURN, 0f), dark), R.color.shine_custom_to to readable(turned(accent, OWN_TURN, 0f), dark),
        R.color.tint_custom to ColorUtils.blendARGB(context.getColor(R.color.bg), accent, 0.28f)))
}

private fun Context.themed(attribute: Int) = TypedValue().also { theme.resolveAttribute(attribute, it, true) }.data

/** The chosen colour. Only an activity's context knows it. */
fun Context.accent() = themed(androidx.appcompat.R.attr.colorPrimary)

/** The colour as light: the app's own colour shines blue, between its cyan and its violet. */
fun Context.glow() = accent().let { if (it == getColor(R.color.accent)) getColor(R.color.brand) else it }

/** The soft version of the chosen colour. */
fun Context.tint() = themed(com.google.android.material.R.attr.colorSecondaryContainer)

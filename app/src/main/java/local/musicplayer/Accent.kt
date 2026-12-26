package local.musicplayer

import android.content.Context
import android.util.TypedValue

/** The colour of buttons, links, bars and switches, as the person chose it. */
enum class Accent(val style: Int, val swatch: Int) {
    Teal(0, R.color.accent), Blue(R.style.Accent_Blue, R.color.accent_blue), Purple(R.style.Accent_Purple, R.color.accent_purple),
    Pink(R.style.Accent_Pink, R.color.accent_pink), Orange(R.style.Accent_Orange, R.color.accent_orange), Red(R.style.Accent_Red, R.color.accent_red)
}

private fun Context.themed(attribute: Int) = TypedValue().also { theme.resolveAttribute(attribute, it, true) }.data

/** The chosen colour. Only an activity's context knows it. */
fun Context.accent() = themed(androidx.appcompat.R.attr.colorPrimary)

/** The soft version of the chosen colour. */
fun Context.tint() = themed(com.google.android.material.R.attr.colorSecondaryContainer)

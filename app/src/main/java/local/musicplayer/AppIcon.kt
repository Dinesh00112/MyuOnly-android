package local.musicplayer

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color

/**
 * The logo wears the chosen colour. Inside the app it can be any colour. Android only lets the home screen icon be one of
 * those built into the app, so a colour of the person's own gets the nearest one.
 */
object AppIcon {
    /** The colours that have an icon, and the icon's name in the manifest. "IconTeal" is the oldest one: a new name would take the app off people's home screens. */
    private val names = linkedMapOf(Accent.Brand to "IconTeal", Accent.Teal to "IconSea", Accent.Blue to "IconBlue", Accent.Purple to "IconPurple", Accent.Pink to "IconPink", Accent.Orange to "IconOrange", Accent.Red to "IconRed")
    private val aliases = names.keys.toList()
    private val colours = mapOf(Accent.Brand to "#3D9BFF", Accent.Teal to "#0E8E81", Accent.Blue to "#2F6FDB", Accent.Purple to "#7C4DE0", Accent.Pink to "#D63F87", Accent.Orange to "#E8702A", Accent.Red to "#DC4238")

    private fun hue(colour: Int) = FloatArray(3).also { Color.colorToHSV(colour, it) }

    fun nearest(accent: Accent, own: Int): Accent {
        if (accent != Accent.Custom) return accent
        val (wanted, strength) = hue(own)
        if (strength < 0.15f) return Accent.Brand // greys have no colour to match
        return aliases.minBy { val away = Math.abs(hue(Color.parseColor(colours.getValue(it)))[0] - wanted); minOf(away, 360 - away) }
    }

    /** Switches the home screen icon. The new one goes on before the old one goes off, so there is always one to press. */
    fun show(context: Context, accent: Accent) {
        val packages = context.packageManager
        fun alias(one: Accent) = ComponentName(context, "local.musicplayer.${names[one]}")
        fun isOn(one: Accent) = when (packages.getComponentEnabledSetting(alias(one))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> one == Accent.Brand
            else -> false
        }
        if (isOn(accent) && aliases.count(::isOn) == 1) return
        fun set(one: Accent, on: Boolean) = packages.setComponentEnabledSetting(alias(one),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        set(accent, true)
        for (other in aliases) if (other != accent && isOn(other)) set(other, false)
    }
}

package local.musicplayer

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import androidx.core.graphics.ColorUtils

/**
 * The logo wears the chosen colour. Inside the app it can be any colour. Android only lets the home screen icon be one of
 * those built into the app, so a colour of the person's own gets the nearest one.
 */
object AppIcon {
    private val aliases = listOf(Accent.Teal, Accent.Blue, Accent.Purple, Accent.Pink, Accent.Orange, Accent.Red)
    private val ends = mapOf(Accent.Teal to ("#14A08F" to "#075A52"), Accent.Blue to ("#3A7BD5" to "#163F7A"), Accent.Purple to ("#8B5CD6" to "#44247A"),
        Accent.Pink to ("#D6518F" to "#7A1D4A"), Accent.Orange to ("#E07B2E" to "#83400C"), Accent.Red to ("#DC534C" to "#7F1F1C"))

    private fun hue(colour: Int) = FloatArray(3).also { Color.colorToHSV(colour, it) }

    fun nearest(accent: Accent, own: Int): Accent {
        if (accent != Accent.Custom) return accent
        val (wanted, strength) = hue(own)
        if (strength < 0.15f) return Accent.Teal // greys have no colour to match
        return aliases.minBy { val away = Math.abs(hue(Color.parseColor(ends.getValue(it).first))[0] - wanted); minOf(away, 360 - away) }
    }

    /** The background of the logo inside the app. */
    fun background(accent: Accent, own: Int): GradientDrawable {
        val colours = ends[accent]?.let { intArrayOf(Color.parseColor(it.first), Color.parseColor(it.second)) }
            ?: intArrayOf(ColorUtils.blendARGB(own, Color.BLACK, 0.15f), ColorUtils.blendARGB(own, Color.BLACK, 0.55f))
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, colours)
    }

    /** Switches the home screen icon. The new one goes on before the old one goes off, so there is always one to press. */
    fun show(context: Context, accent: Accent) {
        val packages = context.packageManager
        fun alias(one: Accent) = ComponentName(context, "local.musicplayer.Icon${one.name}")
        fun isOn(one: Accent) = when (packages.getComponentEnabledSetting(alias(one))) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> one == Accent.Teal
            else -> false
        }
        if (isOn(accent) && aliases.count(::isOn) == 1) return
        fun set(one: Accent, on: Boolean) = packages.setComponentEnabledSetting(alias(one),
            if (on) PackageManager.COMPONENT_ENABLED_STATE_ENABLED else PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP)
        set(accent, true)
        for (other in aliases) if (other != accent && isOn(other)) set(other, false)
    }
}

package local.musicplayer

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Small vibrations. The person chooses in Settings how strong they are and what they are for. */
object Haptics {
    enum class Kind(val words: String, val normally: Boolean) {
        TAP("Buttons and songs", true), PLAYER("Play, next and previous", true), LIKE("Liking a song", true), TABS("Changing tabs", true),
        CHANGE("Swiping in the player", true), MOVE("Dragging songs", true), SEEK("Sliding through a song", false), BEAT("Music, harder on stronger beats", true)
    }
    val STRENGTHS = listOf("Light", "Medium", "Strong", "Maximum")

    private lateinit var prefs: SharedPreferences
    private var vibrator: Vibrator? = null

    fun open(context: Context) {
        prefs = context.getSharedPreferences("playlist", Context.MODE_PRIVATE)
        vibrator = (if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java).defaultVibrator
            else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java))?.takeIf { it.hasVibrator() }
    }

    val possible get() = vibrator != null
    var on: Boolean
        get() = prefs.getBoolean("haptics", true)
        set(value) = prefs.edit().putBoolean("haptics", value).apply()
    var strength: Int
        get() = prefs.getInt("haptics strength", 0).coerceIn(0, 3)
        set(value) = prefs.edit().putInt("haptics strength", value).apply()
    fun uses(kind: Kind): Boolean = prefs.getBoolean("haptics $kind", if (kind in listOf(Kind.PLAYER, Kind.LIKE, Kind.TABS)) uses(Kind.TAP) else kind.normally) // these three were once part of the first
    fun use(kind: Kind, yes: Boolean) = prefs.edit().putBoolean("haptics $kind", yes).apply()

    fun play(kind: Kind) { if (on && uses(kind)) feel() }

    /** Whether the motor has Android's finely made clicks and ticks, which stop sharply instead of ringing on. */
    private val crisp by lazy {
        Build.VERSION.SDK_INT >= 30 && vibrator?.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK, VibrationEffect.Composition.PRIMITIVE_TICK) == true
    }

    /**
     * One light tap, made for what the phone's motor can do: its own tick or click where it has them, a short soft pulse
     * where only the force can be set, and the shortest pulse that can still be felt on a plain on and off motor.
     */
    fun feel() {
        val vibrator = vibrator ?: return
        val level = strength
        val effect = when {
            Build.VERSION.SDK_INT >= 30 && crisp -> VibrationEffect.startComposition()
                .addPrimitive(if (level < 2) VibrationEffect.Composition.PRIMITIVE_TICK else VibrationEffect.Composition.PRIMITIVE_CLICK, listOf(0.35f, 0.65f, 0.45f, 0.7f)[level])
                .compose()
            vibrator.hasAmplitudeControl() -> VibrationEffect.createOneShot(listOf(10L, 13L, 16L, 20L)[level], listOf(45, 75, 115, 160)[level])
            else -> VibrationEffect.createOneShot(listOf(14L, 18L, 23L, 30L)[level], VibrationEffect.DEFAULT_AMPLITUDE)
        }
        buzz(effect, touch = true)
    }

    /** A hit in the music, [level] from 0 to 1: a tick that grows a little with the hit, and never lasts long enough to hum. */
    fun music(level: Float) {
        if (!on || !uses(Kind.BEAT)) return
        val vibrator = vibrator ?: return
        val much = level.coerceIn(0f, 1f)
        val effect = when {
            Build.VERSION.SDK_INT >= 30 && crisp -> VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, (0.15f + 0.45f * much) * listOf(0.6f, 0.9f, 1.2f, 1.5f)[strength])
                .compose()
            vibrator.hasAmplitudeControl() -> VibrationEffect.createOneShot(8L + 2 * strength, 25 + (listOf(40, 65, 90, 120)[strength] * much).toInt())
            else -> VibrationEffect.createOneShot(10 + (listOf(4, 7, 10, 14)[strength] * much).toLong(), VibrationEffect.DEFAULT_AMPLITUDE)
        }
        buzz(effect, touch = false)
    }

    /**
     * Taps are sent as touch feedback and beats as media, so that the phone's own strength settings apply to them.
     */
    private fun buzz(effect: VibrationEffect, touch: Boolean) {
        val vibrator = vibrator ?: return
        if (Build.VERSION.SDK_INT >= 33) vibrator.vibrate(effect, VibrationAttributes.createForUsage(if (touch) VibrationAttributes.USAGE_TOUCH else VibrationAttributes.USAGE_MEDIA))
        else @Suppress("DEPRECATION") vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(if (touch) AudioAttributes.USAGE_ASSISTANCE_SONIFICATION else AudioAttributes.USAGE_MEDIA).build())
    }
}

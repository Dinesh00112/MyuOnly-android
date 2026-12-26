package local.musicplayer

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioAttributes
import android.media.AudioManager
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
    private var sound: AudioManager? = null

    fun open(context: Context) {
        prefs = context.getSharedPreferences("playlist", Context.MODE_PRIVATE)
        sound = context.getSystemService(AudioManager::class.java)
        vibrator = (if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java).defaultVibrator
            else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java))?.takeIf { it.hasVibrator() }
    }

    val possible get() = vibrator != null
    var on: Boolean
        get() = prefs.getBoolean("haptics", true)
        set(value) = prefs.edit().putBoolean("haptics", value).apply()
    var strength: Int
        get() = prefs.getInt("haptics strength", 2).coerceIn(0, 3)
        set(value) = prefs.edit().putInt("haptics strength", value).apply()
    fun uses(kind: Kind): Boolean = prefs.getBoolean("haptics $kind", if (kind in listOf(Kind.PLAYER, Kind.LIKE, Kind.TABS)) uses(Kind.TAP) else kind.normally) // these three were once part of the first
    fun use(kind: Kind, yes: Boolean) = prefs.edit().putBoolean("haptics $kind", yes).apply()

    fun play(kind: Kind) { if (on && uses(kind)) feel() }

    /** A hit in the music, [level] from 0 to 1. Harder hits push with more force where the motor allows it, and longer everywhere. */
    fun music(level: Float) {
        if (!on || !uses(Kind.BEAT)) return
        val much = level.coerceIn(0f, 1f)
        val most = listOf(22L, 34L, 50L, 70L)[strength]
        val length = 10 + (most * much * much).toLong()
        buzz(length, if (vibrator?.hasAmplitudeControl() == true) 40 + (listOf(110, 160, 210, 215)[strength] * much).toInt() else VibrationEffect.DEFAULT_AMPLITUDE)
    }

    /**
     * The ready-made clicks of Android are weak on many phones, so length and force are set here. A motor whose force cannot
     * be set only gets stronger with more time. Android scales each vibration by the phone's setting for its use: touch and
     * media are often low or off, and media is dropped in battery saver. The one for alarms is normally the highest and is not
     * dropped, so that one is used, except while a call rings, whose own vibration it would cut off. An app cannot get past
     * the phone's main vibration switch.
     */
    fun feel() {
        if (vibrator?.hasAmplitudeControl() == true) buzz(listOf(18L, 28L, 45L, 70L)[strength], listOf(120, 200, 255, 255)[strength])
        else buzz(listOf(25L, 45L, 75L, 110L)[strength], VibrationEffect.DEFAULT_AMPLITUDE)
    }

    private fun buzz(length: Long, force: Int) {
        val vibrator = vibrator ?: return
        val effect = VibrationEffect.createOneShot(length, force)
        val calm = sound?.mode == AudioManager.MODE_NORMAL
        if (Build.VERSION.SDK_INT >= 33) vibrator.vibrate(effect, VibrationAttributes.createForUsage(if (calm) VibrationAttributes.USAGE_ALARM else VibrationAttributes.USAGE_MEDIA))
        else @Suppress("DEPRECATION") vibrator.vibrate(effect, AudioAttributes.Builder().setUsage(if (calm) AudioAttributes.USAGE_ALARM else AudioAttributes.USAGE_MEDIA).build())
    }
}

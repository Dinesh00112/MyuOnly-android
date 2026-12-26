package local.musicplayer

import android.os.SystemClock

/** Stops the music after a time the person chooses, or when the song ends. The screen sets it and the player follows it; both run in the same process. */
object SleepTimer {
    var end = 0L // on the clock that also runs while the phone sleeps, or 0
        private set
    var atSongEnd = false
        private set
    var changed: (() -> Unit)? = null // the player

    val isOn get() = end > 0 || atSongEnd
    val left get() = (end - SystemClock.elapsedRealtime()).coerceAtLeast(0)

    fun stopIn(minutes: Int) = set(SystemClock.elapsedRealtime() + minutes * 60_000L, false)
    fun stopAtSongEnd() = set(0, true)
    fun off() = set(0, false)

    private fun set(end: Long, atSongEnd: Boolean) {
        this.end = end
        this.atSongEnd = atSongEnd
        changed?.invoke()
    }

    /** Such as "Stops in 24 min". */
    fun words() = when {
        atSongEnd -> "Stops after this song"
        end > 0 -> { val minutes = (left + 59_999) / 60_000; "Stops in " + if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min" }
        else -> ""
    }
}

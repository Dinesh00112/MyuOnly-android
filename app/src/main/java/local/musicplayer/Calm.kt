package local.musicplayer

import android.app.AutomaticZenRule
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.notification.Condition
import android.service.notification.ZenPolicy
import android.util.Log
import android.view.View
import android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
import android.widget.ProgressBar
import androidx.annotation.RequiresApi
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** The full screen: only the song and the time, dim, without the phone's bars, and with notifications held back if allowed. */
class Calm(private val main: MainActivity) {
    private val view = main.findViewById<View>(R.id.calm)
    private val body = main.findViewById<View>(R.id.calmBody)
    private val bar = main.findViewById<ProgressBar>(R.id.calmBar)
    private val prefs = main.getSharedPreferences("calm", 0)
    private var moved = 0L
    val isOpen get() = view.visibility == View.VISIBLE
    private val sleep = Runnable { buttons(false) }

    init { view.setOnClickListener { touched() } }

    fun open() {
        view.visibility = View.VISIBLE
        bars(false)
        touched()
        Quiet.set(main, true)
        if (!Quiet.isAllowed(main) && !prefs.getBoolean("asked", false)) {
            prefs.edit().putBoolean("asked", true).apply()
            askForQuiet()
        }
    }

    fun close() {
        view.removeCallbacks(sleep)
        view.visibility = View.GONE
        view.keepScreenOn = false
        bright(BRIGHTNESS_OVERRIDE_NONE)
        bars(true)
        Quiet.set(main, false)
    }

    fun askForQuiet() {
        MaterialAlertDialogBuilder(main).setTitle("Hold back notifications too?")
            .setMessage("Android needs your permission for this. In the list that opens, allow μOnly to use Do Not Disturb. It is on only while the full screen shows. Calls and alarms still come through.")
            .setPositiveButton("Open the list") { _, _ -> runCatching { main.startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }.onFailure { main.say("This phone has no such list") } }
            .setNegativeButton("Not now", null).show()
    }

    /** The buttons stay for a few seconds after a touch. */
    fun touched() { buttons(true); view.removeCallbacks(sleep); view.postDelayed(sleep, 5000) }

    private fun buttons(shown: Boolean) {
        for (id in listOf(R.id.calmButtons, R.id.calmClose)) main.findViewById<View>(id).visibility = if (shown) View.VISIBLE else View.INVISIBLE
        bright(if (shown) BRIGHTNESS_OVERRIDE_NONE else 0.08f)
    }

    private fun bright(level: Float) { main.window.attributes = main.window.attributes.apply { screenBrightness = level } }

    private fun bars(shown: Boolean) = WindowCompat.getInsetsController(main.window, view).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (shown) show(WindowInsetsCompat.Type.systemBars()) else hide(WindowInsetsCompat.Type.systemBars())
    }

    fun place(at: Int, length: Int, playing: Boolean) {
        view.keepScreenOn = playing // a paused song lets the phone sleep
        bar.max = length.coerceAtLeast(1)
        bar.progress = at
        main.findViewById<View>(R.id.calmArt).visibility = if (view.height > 480 * main.resources.displayMetrics.density) View.VISIBLE else View.GONE
        // Everything moves a little each minute, so nothing burns into the screen.
        val minute = System.currentTimeMillis() / 60_000
        if (minute == moved) return
        moved = minute
        val step = 6 * main.resources.displayMetrics.density
        body.translationX = (minute % 5 - 2) * step
        body.translationY = (minute / 5 % 5 - 2) * step
    }
}

/** Holds back notifications with Do Not Disturb, if the person allowed it. */
object Quiet {
    private val CONDITION = Uri.parse("condition://local.musicplayer/full-screen")
    private var before = NotificationManager.INTERRUPTION_FILTER_ALL
    private var isOn = false

    fun isAllowed(main: MainActivity) = main.getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted

    fun set(main: MainActivity, on: Boolean) {
        val manager = main.getSystemService(NotificationManager::class.java)
        if (!manager.isNotificationPolicyAccessGranted) { isOn = false; return }
        runCatching {
            if (Build.VERSION.SDK_INT >= 29) rule(main, manager, on)
            else if (on != isOn) {
                if (on) { before = manager.currentInterruptionFilter; if (before == NotificationManager.INTERRUPTION_FILTER_ALL) manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY) }
                else if (before == NotificationManager.INTERRUPTION_FILTER_ALL) manager.setInterruptionFilter(before)
            }
            isOn = on
        }.onFailure { Log.w("MusicPlayer", "Notifications could not be held back", it) }
    }

    /** A rule of its own leaves the person's own Do Not Disturb settings as they are. */
    @RequiresApi(29)
    private fun rule(main: MainActivity, manager: NotificationManager, on: Boolean) {
        val known = manager.automaticZenRules.entries.firstOrNull { it.value.conditionId == CONDITION }
        if (known == null && !on) return
        val policy = ZenPolicy.Builder().disallowAllSounds().allowMedia(true).allowAlarms(true).allowCalls(ZenPolicy.PEOPLE_TYPE_ANYONE).allowRepeatCallers(true).hideAllVisualEffects().build()
        val id = known?.key ?: manager.addAutomaticZenRule(AutomaticZenRule("μOnly full screen", null, ComponentName(main, MainActivity::class.java), CONDITION, policy, NotificationManager.INTERRUPTION_FILTER_PRIORITY, true))
        manager.setAutomaticZenRuleState(id, Condition(CONDITION, "", if (on) Condition.STATE_TRUE else Condition.STATE_FALSE))
    }
}

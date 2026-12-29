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
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
import android.view.animation.OvershootInterpolator
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.core.graphics.ColorUtils
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.abs

/** The full screen: only the song and the time, dim, without the phone's bars. Notifications arrive as a light around the edge and a small card. */
class Calm(private val main: MainActivity) {
    private val view = main.findViewById<View>(R.id.calm)
    private val body = main.findViewById<View>(R.id.calmBody)
    private val bar = main.findViewById<ProgressBar>(R.id.calmBar)
    private val prefs = main.getSharedPreferences("calm", 0)
    private val card = main.findViewById<View>(R.id.calmNotice)
    private val light = main.findViewById<EdgeLight>(R.id.calmLight)
    private val icons = main.findViewById<LinearLayout>(R.id.calmIcons)
    private var moved = 0L
    private var awake = false // the hint shows, and the screen has its usual brightness
    private fun dp(size: Int) = size * main.resources.displayMetrics.density
    val isOpen get() = view.visibility == View.VISIBLE
    private val hint = main.findViewById<View>(R.id.calmHint)
    private val sign = main.findViewById<ImageView>(R.id.calmSign)
    private var playing = false
    private val sleep = Runnable {
        awake = false
        bright(if (card.visibility == View.VISIBLE) 0.35f else DIM)
        hint.animate().alpha(0f).setDuration(400)
    }

    init {
        view.setOnTouchListener { _, event -> gestures.onTouchEvent(event); true } // a single touch does nothing
        view.setOnClickListener { main.openCalm(false) } // comes only from a screen reader
    }

    fun open() {
        view.visibility = View.VISIBLE
        bars(false)
        wake()
        listen(true)
        if (!Notices.isAllowed(main) && !prefs.getBoolean("asked", false)) {
            prefs.edit().putBoolean("asked", true).apply()
            askForNotices()
        }
    }

    fun close() {
        view.removeCallbacks(sleep)
        view.visibility = View.GONE
        view.keepScreenOn = false
        bright(BRIGHTNESS_OVERRIDE_NONE)
        bars(true)
        listen(false)
        view.removeCallbacks(fold)
        card.visibility = View.GONE
        light.stop()
        icons.removeAllViews()
    }

    /** Hears notifications while the full screen is in sight, and keeps the phone's own pop-ups and sounds away meanwhile. */
    fun listen(on: Boolean) {
        if (on) Notices.hear(main, { Quiet.set(main, true) }, ::show) else Notices.stop()
        Quiet.set(main, on)
    }

    private fun show(notice: Notice) {
        val own = MaterialColors.getColor(view, androidx.appcompat.R.attr.colorPrimary)
        val given = notice.colour or (0xFF shl 24)
        val colour = if (notice.colour == 0 || ColorUtils.calculateLuminance(given) < 0.08) own else given // a dark light would not be seen on black
        light.shine(colour)
        main.findViewById<ImageView>(R.id.noticeIcon).apply { setImageDrawable(notice.icon?.mutate()); setColorFilter(colour); visibility = if (notice.icon == null) View.GONE else View.VISIBLE }
        main.findViewById<TextView>(R.id.noticeFrom).text = notice.from.ifEmpty { notice.name }
        main.findViewById<TextView>(R.id.noticeWords).apply { text = notice.words; visibility = if (notice.words.isEmpty()) View.GONE else View.VISIBLE }
        card.contentDescription = listOf(notice.name, notice.from, notice.words).filter { it.isNotEmpty() }.joinToString(", ")
        card.animate().cancel()
        card.visibility = View.VISIBLE
        card.alpha = 0f; card.scaleX = 0.6f; card.scaleY = 0.6f; card.translationY = -dp(40)
        card.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f).setDuration(500).setInterpolator(OvershootInterpolator(1.4f)).withEndAction(null)
        if (!awake) bright(0.35f)
        view.removeCallbacks(fold)
        view.postDelayed(fold, 6000)
        // Afterwards only a small mark under the clock tells that something came.
        for (i in 0 until icons.childCount) if (icons.getChildAt(i).tag == notice.app) return
        if (notice.icon == null || icons.childCount >= 6) return
        icons.addView(ImageView(main).apply {
            tag = notice.app
            setImageDrawable(notice.icon.constantState?.newDrawable()?.mutate() ?: notice.icon)
            setColorFilter(0xFFA0A0A0.toInt())
        }, LinearLayout.LayoutParams(dp(18).toInt(), dp(18).toInt()).apply { marginStart = dp(5).toInt(); marginEnd = dp(5).toInt() })
    }

    private val fold = Runnable {
        if (!awake) bright(DIM)
        card.animate().alpha(0f).scaleX(0.3f).scaleY(0.3f).translationY(dp(30)).setDuration(350).setInterpolator(null).withEndAction { card.visibility = View.GONE }
    }

    fun askForNotices() {
        MaterialAlertDialogBuilder(main).setTitle("Turn notifications into light?")
            .setMessage("In full screen, a notification can run as a light around the edge and show in a small card, in place of the phone’s own pop-up and sound. Calls and alarms still come through.\n\nAndroid needs your permission: allow μOnly in the list that opens. μOnly looks at notifications only while the full screen shows, and never keeps or sends them.\n\nIf Android calls the setting restricted, open the app info of μOnly, touch the three dots and choose “Allow restricted settings”.")
            .setPositiveButton("Open the list") { _, _ -> runCatching { main.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }.onFailure { main.say("This phone has no such list") } }
            .setNegativeButton("Not now", null).show()
    }

    /** The screen starts with its usual brightness and a hint, and then dims. */
    private fun wake() {
        awake = true
        bright(BRIGHTNESS_OVERRIDE_NONE)
        hint.animate().cancel()
        hint.alpha = 1f
        view.removeCallbacks(sleep)
        view.postDelayed(sleep, 5000)
    }

    /** Shows for a moment what a swipe did. */
    private fun sign(picture: Int) {
        sign.setImageResource(picture)
        sign.animate().cancel()
        sign.alpha = 0.9f; sign.scaleX = 0.7f; sign.scaleY = 0.7f
        sign.animate().alpha(0f).scaleX(1.2f).scaleY(1.2f).setStartDelay(150).setDuration(600)
    }

    /** Uses a button of the player beneath, with all that belongs to it. */
    private fun press(id: Int, picture: Int) {
        val button = main.findViewById<View>(id)
        if (!button.isEnabled && !Party.isGuest) return // a guest is told who chooses the songs
        if (button.isEnabled) sign(picture)
        button.performClick()
    }

    private val gestures = GestureDetector(main, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent) = true
        override fun onDoubleTap(e: MotionEvent): Boolean { Haptics.play(Haptics.Kind.TAP); main.openCalm(false); return true }
        override fun onFling(from: MotionEvent?, to: MotionEvent, speedX: Float, speedY: Float): Boolean {
            val x = to.x - (from ?: return false).x
            val y = to.y - from.y
            when {
                maxOf(abs(x), abs(y)) < dp(48) -> return false
                abs(x) > abs(y) -> if (x < 0) press(R.id.next, R.drawable.ic_next) else press(R.id.prev, R.drawable.ic_prev)
                else -> press(R.id.play, if (playing) R.drawable.ic_pause else R.drawable.ic_play)
            }
            return true
        }
    })

    private fun bright(level: Float) { main.window.attributes = main.window.attributes.apply { screenBrightness = level } }

    private fun bars(shown: Boolean) = WindowCompat.getInsetsController(main.window, view).run {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (shown) show(WindowInsetsCompat.Type.systemBars()) else hide(WindowInsetsCompat.Type.systemBars())
    }

    fun place(at: Int, length: Int, playing: Boolean) {
        this.playing = playing
        view.keepScreenOn = playing // a paused song lets the phone sleep
        bar.max = length.coerceAtLeast(1)
        bar.progress = at
        val tall = view.height > dp(480)
        main.findViewById<View>(R.id.calmArt).visibility = if (tall) View.VISIBLE else View.GONE
        main.findViewById<TextView>(R.id.calmTitle).maxLines = if (tall) 2 else 1
        // Everything moves a little each minute, so nothing burns into the screen.
        val minute = System.currentTimeMillis() / 60_000
        if (minute == moved) return
        moved = minute
        val step = dp(6)
        body.translationX = (minute % 5 - 2) * step
        body.translationY = (minute / 5 % 5 - 2) * step
    }
}

private const val DIM = 0.08f

/** Keeps the phone's own pop-ups and sounds away with Do Not Disturb. The permission to hear notifications allows this too. */
object Quiet {
    private val CONDITION = Uri.parse("condition://local.musicplayer/full-screen")
    private var before = NotificationManager.INTERRUPTION_FILTER_ALL
    private var isOn = false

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

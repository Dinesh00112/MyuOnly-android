package local.musicplayer

import android.animation.ValueAnimator
import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.SweepGradient
import android.graphics.drawable.Drawable
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.AttributeSet
import android.view.View
import android.view.animation.LinearInterpolator

/** What the full screen shows of a notification. */
class Notice(val app: String, val from: String, val name: String, val words: String, val icon: Drawable?, val colour: Int)

/** Hears notifications only while the full screen shows. Nothing of them is kept or sent anywhere. */
class Notices : NotificationListenerService() {
    private val seen = HashMap<String, String>()

    override fun onListenerConnected() {
        val heard = connected
        if (heard == null) runCatching { requestUnbind() } else { seen.clear(); heard() }
    }

    override fun onNotificationPosted(note: StatusBarNotification) {
        val show = shown ?: return
        val inside = note.notification
        if (note.packageName == packageName || note.isOngoing || inside.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val rank = Ranking()
        if (currentRanking?.getRanking(note.key, rank) == true && rank.importance < android.app.NotificationManager.IMPORTANCE_DEFAULT) return // it would not have made itself heard
        val hidden = inside.visibility == Notification.VISIBILITY_SECRET
        val from = inside.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val words = if (hidden) "" else inside.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        if (seen.put(note.key, "$from\n$words") == "$from\n$words") return
        val app = runCatching {
            @Suppress("DEPRECATION") val info = inside.extras.getParcelable<ApplicationInfo>("android.appInfo") ?: packageManager.getApplicationInfo(note.packageName, 0)
            packageManager.getApplicationLabel(info).toString()
        }.getOrDefault("Notification")
        val icon = runCatching { inside.smallIcon?.loadDrawable(this) }.getOrNull()
        show(Notice(note.packageName, if (hidden) "" else from, app, words, icon, inside.color))
    }

    companion object {
        /** Set while the full screen shows. Both are called on the main thread. */
        private var connected: (() -> Unit)? = null
        private var shown: ((Notice) -> Unit)? = null

        private fun me(context: Context) = ComponentName(context, Notices::class.java)
        fun isAllowed(context: Context) = androidx.core.app.NotificationManagerCompat.getEnabledListenerPackages(context).contains(context.packageName)

        fun hear(context: Context, ready: () -> Unit, show: (Notice) -> Unit) {
            connected = ready
            shown = show
            if (isAllowed(context)) runCatching { requestRebind(me(context)) }
        }
        fun stop() { connected = null; shown = null }
    }
}

/** A light that runs once around the edge of the screen in the colour of the app that has something to say. */
class EdgeLight(context: Context, attributes: AttributeSet) : View(context, attributes) {
    private val thick = 5 * resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val turn = Matrix()
    private var light: SweepGradient? = null
    private var at = 0f
    private var run: ValueAnimator? = null

    fun shine(colour: Int) {
        run?.cancel()
        if (width == 0) return
        val clear = colour and 0xFFFFFF
        light = SweepGradient(width / 2f, height / 2f, intArrayOf(clear, clear, colour, Color.WHITE, clear, clear), floatArrayOf(0f, 0.55f, 0.85f, 0.93f, 0.96f, 1f))
        run = ValueAnimator.ofFloat(0f, 1f).setDuration(3200).apply {
            interpolator = LinearInterpolator()
            addUpdateListener { at = it.animatedValue as Float; invalidate() }
            start()
        }
    }
    fun stop() { run?.cancel(); light = null; at = 0f; invalidate() }

    override fun onDraw(canvas: Canvas) {
        val shader = light ?: return
        if (at <= 0f || at >= 1f) return
        turn.setRotate(at * 720 - 90, width / 2f, height / 2f)
        shader.setLocalMatrix(turn)
        paint.shader = shader
        val fade = minOf(1f, at * 6, (1 - at) * 4)
        val round = 36 * resources.displayMetrics.density
        for ((size, strength) in listOf(thick * 4 to 50, thick * 2 to 90, thick to 255)) { // a soft glow with a bright core
            paint.strokeWidth = size
            paint.alpha = (strength * fade).toInt()
            canvas.drawRoundRect(size / 2, size / 2, width - size / 2, height - size / 2, round, round, paint)
        }
    }
}

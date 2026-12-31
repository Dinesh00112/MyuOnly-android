package local.musicplayer

import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Signing in with Google for the backup, which can always be skipped, and what the other screens say about it. */
class SignInPage(private val main: MainActivity) {
    private val page by lazy { main.findViewById<View>(R.id.signIn) }
    val isOpen get() = page.visibility == View.VISIBLE
    // Made with the activity, as Android wants to know about it before the screen shows.
    private val google = main.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { DriveBackup.answered(main, it.data, ::ended) }

    /** Called once the screen is there. */
    fun start() {
        main.findViewById<View>(R.id.signInSkip).setOnClickListener { Haptics.play(Haptics.Kind.TAP); skip() }
        main.findViewById<View>(R.id.signInGo).setOnClickListener { Haptics.play(Haptics.Kind.TAP); problem = null; go() }
        main.findViewById<View>(R.id.driveRow).setOnClickListener { Haptics.play(Haptics.Kind.TAP); touched() }
        if (shown) show(true)
        drawRow()
    }

    fun open() { problem = null; show(true) }

    /** The person touched their account, in Settings or on the Profile page. */
    fun touched() = if (DriveBackup.isOn) manage() else open()

    private fun show(on: Boolean) {
        shown = on
        page.visibility = if (on) View.VISIBLE else View.GONE
        main.findViewById<View>(R.id.content).importantForAccessibility = if (on) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        draw()
        main.updateBack()
    }

    /** On the first start this is "Continue as guest", and the person confirms that they know what they miss. */
    private fun skip() {
        if (Store.isSetUp) return leave()
        MaterialAlertDialogBuilder(main).setTitle("Continue as guest?").setMessage("Your data won’t be synced, and your feed and recommendations may be less accurate. You can sign in later in Settings.")
            .setNegativeButton("Go back", null).setPositiveButton("Continue") { _, _ -> leave() }.show()
    }

    /** The back gesture. On the first start there is nothing behind this page, so it leaves the app. */
    fun back() { if (Store.isSetUp) leave() else main.moveTaskToBack(true) }

    private fun leave() {
        show(false)
        later()
        main.signInDone()
    }

    private fun later() = main.getSharedPreferences("drive", 0).edit().putLong("later", System.currentTimeMillis()).apply()

    private fun go() = DriveBackup.signIn(main, { google.launch(IntentSenderRequest.Builder(it.intentSender).build()) }, ::ended)

    /** [failure] is empty when the person closed Google's screen. */
    private fun ended(failure: String?) {
        if (main.isDestroyed) return
        if (failure == null) {
            main.say("Synced with your Google Drive")
            show(false)
            main.signInDone(restored = true)
        } else {
            problem = failure.ifEmpty { null }
            if (isOpen) draw() else if (failure.isNotEmpty()) main.say(failure)
        }
    }

    fun draw() {
        drawRow()
        if (!isOpen) return
        main.findViewById<TextView>(R.id.signInProblem).apply { text = problem.orEmpty(); visibility = if (problem == null) View.GONE else View.VISIBLE }
        main.findViewById<Button>(R.id.signInGo).apply { isEnabled = !DriveBackup.busy; text = if (DriveBackup.busy) "One moment…" else "Sign in with Google" }
        main.findViewById<Button>(R.id.signInSkip).apply { isEnabled = !DriveBackup.busy; text = if (Store.isSetUp) "Not now" else "Continue as guest" }
    }

    /** The row in Settings. */
    private fun drawRow() {
        val signedIn = DriveBackup.isOn && !DriveBackup.busy && DriveBackup.problem == null && DriveBackup.account.isNotEmpty()
        main.findViewById<TextView>(R.id.driveAbout).text = state() + if (signedIn) " as ${DriveBackup.account}" else ""
    }

    /** How the sync is doing. */
    fun state(): String = when {
        DriveBackup.busy -> "Syncing…"
        !DriveBackup.isOn -> "Not signed in. Your data is not synced."
        else -> DriveBackup.problem ?: "Synced ${android.text.format.DateUtils.getRelativeTimeSpanString(DriveBackup.last, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString().replaceFirstChar { it.lowercase() }}"
    }

    private fun manage() {
        if (DriveBackup.busy) return
        val again = DriveBackup.problem != null
        MaterialAlertDialogBuilder(main).setTitle("Google Drive sync")
            .setItems(arrayOf(if (again) "Sign in again" else "Sync now", "Sign out and keep the backup", "Sign out and delete the backup")) { _, which ->
                when (which) {
                    0 -> if (again) go() else DriveBackup.sync(main, now = true) { main.say(it ?: "Synced with your Google Drive") }
                    1 -> DriveBackup.signOut(main, delete = false) { main.say("Signed out. The backup is still in your Drive.") }
                    else -> MaterialAlertDialogBuilder(main).setTitle("Delete the backup?").setMessage("The backup in your Google Drive is deleted for good. Your music on this phone stays.")
                        .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ -> DriveBackup.signOut(main, delete = true) { main.say(it ?: "Signed out, and the backup is deleted") } }.show()
                }
            }.show()
    }

    /** A card for Home: what is missing without signing in, or that syncing has stopped. Null when there is nothing to say. */
    fun card(): View? {
        val broken = DriveBackup.isOn && DriveBackup.problem != null && System.currentTimeMillis() - DriveBackup.last > 3 * 24 * 3600_000L
        val quiet = System.currentTimeMillis() - main.getSharedPreferences("drive", 0).getLong("later", 0) < 30L * 24 * 3600_000
        if (!broken && (DriveBackup.isOn || quiet || Store.heard.values.sumOf { it.plays } < 20 && Store.liked.size < 5) || broken && quiet) return null
        fun dp(size: Int) = (size * main.resources.displayMetrics.density).toInt()
        fun words(text: String, size: Float, color: Int) = TextView(main).apply { this.text = text; textSize = size; setTextColor(main.getColor(color)) }
        val inside = LinearLayout(main).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(16), dp(12), dp(4)) }
        inside.addView(words(if (broken) "Sync has stopped" else "You are not signed in", 17f, R.color.text).apply { setTypeface(typeface, android.graphics.Typeface.BOLD) })
        inside.addView(words(if (broken) DriveBackup.problem!! else "Your data is not synced, and your feed and recommendations may be less accurate.", 14f, R.color.dim).apply { setPadding(0, dp(4), dp(8), 0) })
        val buttons = LinearLayout(main).apply { gravity = android.view.Gravity.END }
        fun button(text: String, run: () -> Unit) = buttons.addView(com.google.android.material.button.MaterialButton(main, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply { this.text = text; minHeight = dp(48); setOnClickListener { Haptics.play(Haptics.Kind.TAP); run() } })
        val card = MaterialCardView(main).apply { radius = dp(22) * Glass.round; cardElevation = 0f; strokeWidth = 0; setCardBackgroundColor(0); foreground = GlassDrawable(main, radius, R.color.pane) }
        button("Not now") { later(); card.visibility = View.GONE }
        button(if (broken) "Sign in again" else "Sign in") { if (broken) go() else open() }
        inside.addView(buttons)
        card.addView(inside)
        card.layoutParams = LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(8), dp(16), dp(4)) }
        return card
    }

    private companion object { // kept when Android redraws the screen for a new theme
        var shown = false
        var problem: String? = null
    }
}

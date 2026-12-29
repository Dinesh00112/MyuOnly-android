package local.musicplayer

import android.view.View
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import java.util.Locale

/** The app's own page about its version, laid out like an app's page in a store: what it is, one button, and what is new. */
object UpdatePage {
    fun open(main: MainActivity) {
        val sheet = BottomSheetDialog(main)
        val page = main.layoutInflater.inflate(R.layout.update, null)
        sheet.setContentView(page)
        page.minimumHeight = main.resources.displayMetrics.heightPixels * 9 / 10
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true
        fun <T : View> at(id: Int) = page.findViewById<T>(id)
        at<ImageView>(R.id.updateIcon).setColorFilter(main.accent())
        at<ImageButton>(R.id.updateClose).setOnClickListener { sheet.dismiss() }
        val installed = Updates.installed(main)
        fun size(bytes: Long) = String.format(Locale.getDefault(), "%.1f MB", bytes / 1_048_576.0)

        fun draw() {
            val found = Updates.found
            val newer = found != null && found.code > installed.first
            val ready = Updates.ready?.takeIf { it.code > installed.first }
            val percent = if (found != null && found.size > 0) (Updates.fetched * 100 / found.size).toInt() else 0
            at<TextView>(R.id.updateStatus).text = Updates.problem ?: when {
                Updates.fetching -> if (percent >= 100) "Installing…" else "Downloading $percent% of ${size(found?.size ?: 0)}"
                Updates.working -> "Checking for updates…"
                ready != null -> "Version ${ready.name} is downloaded"
                newer -> "Update available"
                found != null -> "You’re up to date"
                else -> ""
            }
            at<ProgressBar>(R.id.updateBar).apply {
                visibility = if (Updates.working) View.VISIBLE else View.INVISIBLE
                isIndeterminate = !Updates.fetching || percent == 0 || percent >= 100
                progress = percent
            }
            at<TextView>(R.id.updateHave).text = installed.second
            at<TextView>(R.id.updateNewest).text = found?.name ?: "–"
            at<TextView>(R.id.updateSize).text = found?.let { size(it.size) } ?: "–"
            at<Button>(R.id.updateAct).apply {
                isEnabled = !Updates.working
                text = when { Updates.fetching -> "Updating…"; ready != null -> "Restart and update"; newer -> "Update"; else -> "Check again" }
                setOnClickListener {
                    Haptics.play(Haptics.Kind.TAP)
                    when { ready != null -> Updates.install(main.applicationContext); newer -> Updates.fetch(main); else -> Updates.check() }
                }
            }
            at<View>(R.id.updateNote).visibility = if (newer) View.VISIBLE else View.GONE
            val notes = found?.notes.orEmpty()
            at<View>(R.id.updateNewHeading).visibility = if (notes.isEmpty()) View.GONE else View.VISIBLE
            at<TextView>(R.id.updateNotes).apply { text = notes; visibility = if (notes.isEmpty()) View.GONE else View.VISIBLE }
        }
        Updates.changed = ::draw
        sheet.setOnDismissListener { Updates.changed = null }
        draw()
        sheet.show()
        Updates.check()
    }
}

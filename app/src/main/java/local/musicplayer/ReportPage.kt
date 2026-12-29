package local.musicplayer

import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Takes a problem or an idea from someone who needs no account for it. It is left at a public ntfy.sh topic,
 * where .github/workflows/reports.yml collects it and opens an issue. So the app holds no key to GitHub.
 */
object ReportPage {
    private const val PLACE = "https://ntfy.sh/myuonly-reports-981b4cf929d1eec0" // the same as in .github/reports.py
    private var draft = "" // kept while the app runs, also when sending fails
    private var idea = false
    private var sending = false

    fun open(main: MainActivity) {
        val screen = Screen(main, R.layout.report)
        val page = screen.page
        val field = page.findViewById<EditText>(R.id.reportText)
        val send = page.findViewById<Button>(R.id.reportSend)
        val kinds = page.findViewById<ChipGroup>(R.id.reportKind)
        val phone = "${Build.MANUFACTURER} ${Build.MODEL}".take(60)
        val version = Updates.installed(main).second

        fun hint() { field.hint = if (idea) "What should μOnly do?" else "What did you do, and what went wrong?" }
        fun ready() { send.isEnabled = !sending && draft.isNotBlank(); send.text = if (sending) "Sending…" else "Send" }
        kinds.check(if (idea) R.id.reportIdea else R.id.reportBug)
        kinds.setOnCheckedStateChangeListener { _, on -> Haptics.play(Haptics.Kind.TAP); idea = R.id.reportIdea in on; hint() }
        field.setText(draft)
        field.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) { draft = s.toString(); ready() }
        })
        page.findViewById<TextView>(R.id.reportNote).text = "No account needed. What you write is posted publicly on the app’s GitHub page, so leave out names, numbers and anything private. " +
            "Sent with it: μOnly $version, Android ${Build.VERSION.RELEASE}, $phone."
        page.findViewById<android.view.View>(R.id.reportClose).setOnClickListener { screen.dismiss() }
        send.setOnClickListener {
            if (sending || draft.isBlank()) return@setOnClickListener
            Haptics.play(Haptics.Kind.TAP)
            val words = JSONObject().put("kind", if (idea) "idea" else "bug").put("text", draft.trim()).put("app", version).put("android", Build.VERSION.RELEASE).put("phone", phone).toString()
            sending = true
            field.isEnabled = false
            ready()
            Thread {
                val sent = runCatching { post(words) }.onFailure { Log.w("MusicPlayer", "Report", it) }.isSuccess
                Handler(Looper.getMainLooper()).post {
                    sending = false
                    if (sent) draft = ""
                    if (main.isFinishing || main.isDestroyed) return@post
                    field.isEnabled = true
                    ready()
                    if (!sent) return@post main.say("Could not send. Your words are kept, so try again.")
                    screen.dismiss()
                    MaterialAlertDialogBuilder(main).setTitle("Thank you!").setMessage("Your message is on its way. It shows up on the app’s GitHub page within a few hours, and we read each one ourselves.").setPositiveButton("Done", null).show()
                }
            }.start()
        }
        hint()
        ready()
        screen.show()
    }

    private fun post(words: String) {
        val line = URL(PLACE).openConnection() as HttpURLConnection
        try {
            line.requestMethod = "POST"
            line.connectTimeout = 15000
            line.readTimeout = 20000
            line.doOutput = true
            line.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
            line.setRequestProperty("User-Agent", "MyuOnly")
            line.outputStream.use { it.write(words.toByteArray()) }
            if (line.responseCode != 200) error("HTTP ${line.responseCode}")
        } finally { line.disconnect() }
    }
}

package local.musicplayer

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Updates, the code, a place to report problems, and a way to say thanks. */
object AboutPage {
    private const val CODE = "https://github.com/Dinesh00112/MyuOnly-android"
    private const val UPI = "raj-kasarapu@ptaxis"
    private const val LEAST = 5 // rupees
    private const val STEP = 5
    private const val MOST = 100_000 // UPI itself takes no more

    private var redraw: (() -> Unit)? = null // set while the page is open
    private var shown: Screen? = null

    /** The tour walks the screens under this page, so it has to go first. */
    fun close() { shown?.dismiss() }

    /** Shows how far an update is. */
    fun draw() { redraw?.invoke() }

    fun open(main: MainActivity) {
        val screen = Screen(main, R.layout.about)
        val page = screen.page
        page.findViewById<ImageButton>(R.id.aboutClose).setOnClickListener { screen.dismiss() }
        val list = page.findViewById<LinearLayout>(R.id.aboutList)
        fun row(icon: Int, name: String, about: String, run: () -> Unit): TextView {
            val row = main.layoutInflater.inflate(R.layout.entry, list, false)
            row.findViewById<ImageView>(R.id.art).apply { setImageResource(icon); setColorFilter(main.accent()) }
            row.findViewById<TextView>(R.id.name).text = name
            row.setOnClickListener { Haptics.play(Haptics.Kind.TAP); run() }
            list.addView(row)
            return row.findViewById<TextView>(R.id.by).apply { text = about }
        }
        val version = "You have version ${Updates.installed(main).second}"
        val update = row(R.drawable.ic_download, "Check for updates", version) { Updates.tap(main) }
        row(R.drawable.ic_mood, "What’s new", "What the last versions brought") { News.open(main) }
        row(R.drawable.ic_forward, "Take the tour", "Everything μOnly can do, in simple words") { main.startTour() }
        row(R.drawable.ic_code, "Take me to the app repo", "The code, on GitHub") {
            try { main.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(CODE))) } catch (e: ActivityNotFoundException) { main.say("No browser to open it with") }
        }
        row(R.drawable.ic_bug, "Find a bug, help me improve", "Or ask for something new. No account needed") { ReportPage.open(main) }
        val mine = { update.text = Updates.words() ?: version }
        redraw = mine
        screen.setOnDismissListener { if (redraw === mine) redraw = null; if (shown === screen) shown = null }
        shown = screen
        mine()

        var rupees = LEAST
        val less = page.findViewById<Button>(R.id.aboutLess)
        val more = page.findViewById<Button>(R.id.aboutMore)
        val pay = page.findViewById<Button>(R.id.aboutPay)
        fun show() {
            page.findViewById<TextView>(R.id.aboutAmount).text = "₹$rupees"
            less.isEnabled = rupees > LEAST
            more.isEnabled = rupees < MOST
            pay.text = "Pay ₹$rupees with UPI"
        }
        // Small amounts move in fives, larger ones faster.
        fun step(at: Int) = when { at < 50 -> STEP; at < 200 -> 10; at < 1000 -> 50; else -> 500 }
        less.setOnClickListener { Haptics.play(Haptics.Kind.TAP); rupees = (rupees - step(rupees - 1)).coerceAtLeast(LEAST); show() }
        more.setOnClickListener { Haptics.play(Haptics.Kind.TAP); rupees = (rupees + step(rupees)).coerceAtMost(MOST); show() }
        pay.setOnClickListener {
            Haptics.play(Haptics.Kind.TAP)
            val link = Uri.parse("upi://pay").buildUpon().appendQueryParameter("pa", UPI).appendQueryParameter("pn", "Dinesh")
                .appendQueryParameter("am", rupees.toString()).appendQueryParameter("cu", "INR").build()
            try { main.startActivity(Intent.createChooser(Intent(Intent.ACTION_VIEW, link), "Pay with")) } catch (e: ActivityNotFoundException) { main.say("No UPI app here. Copy the ID instead.") }
        }
        page.findViewById<TextView>(R.id.aboutId).apply {
            text = "UPI ID: $UPI  ·  Copy"
            setOnClickListener {
                main.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("UPI ID", UPI))
                main.say("UPI ID copied")
            }
        }
        show()
        screen.show()
    }
}

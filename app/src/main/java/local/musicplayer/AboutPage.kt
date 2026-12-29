package local.musicplayer

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Button
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog

/** Who made the app, where its code is, and a way to say thanks. */
object AboutPage {
    private const val CODE = "https://github.com/Dinesh00112/MyuOnly-android"
    private const val UPI = "raj-kasarapu@ptaxis"
    private const val LEAST = 5 // rupees
    private const val STEP = 5
    private const val MOST = 100_000 // UPI itself takes no more

    fun open(main: MainActivity) {
        val sheet = BottomSheetDialog(main)
        val page = main.layoutInflater.inflate(R.layout.about, null)
        sheet.setContentView(page)
        page.minimumHeight = main.resources.displayMetrics.heightPixels * 9 / 10
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.behavior.skipCollapsed = true
        page.findViewById<ImageView>(R.id.aboutIcon).setColorFilter(main.accent())
        page.findViewById<ImageButton>(R.id.aboutClose).setOnClickListener { sheet.dismiss() }
        page.findViewById<TextView>(R.id.aboutVersion).text = "Version ${Updates.installed(main).second}"
        page.findViewById<android.view.View>(R.id.aboutCode).setOnClickListener {
            Haptics.play(Haptics.Kind.TAP)
            try { main.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(CODE))) } catch (e: ActivityNotFoundException) { main.say("No browser to open it with") }
        }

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
        sheet.show()
    }
}

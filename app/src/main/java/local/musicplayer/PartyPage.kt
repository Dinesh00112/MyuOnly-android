package local.musicplayer

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.journeyapps.barcodescanner.ScanOptions

/** The sheet of party mode: starting or joining a party, the QR code and the code, and who is there. */
class PartyPage(private val main: MainActivity) {
    private var sheet: BottomSheetDialog? = null
    private var body: LinearLayout? = null
    private var drawn: List<Any?>? = null

    private fun dp(size: Int) = (size * main.resources.displayMetrics.density).toInt()
    private fun tap(run: () -> Unit) = View.OnClickListener { Haptics.play(Haptics.Kind.TAP); run() }

    private val redraw = Runnable { draw() }

    fun open() {
        if (sheet != null) return
        val all = LinearLayout(main).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(20), dp(24), dp(24)) }
        body = all
        drawn = null
        sheet = BottomSheetDialog(main).apply {
            setContentView(ScrollView(main).apply { addView(all) })
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
            setOnDismissListener { all.removeCallbacks(redraw); sheet = null; body = null; main.blurBehind(false) }
            main.blurBehind(true)
            show()
        }
        draw()
    }

    fun draw() {
        val all = body ?: return
        // The address changes when the phone moves to another Wi-Fi or its hotspot is turned on, and whether it is in time changes too.
        all.removeCallbacks(redraw)
        all.postDelayed(redraw, 1000)
        val invitation = if (Party.isHost) Party.invitation() else null
        val now = listOf(Party.role, Party.people, Party.hostName, Party.lost, invitation, PartySync.exact, PartySync.early, Party.isOnline)
        if (now == drawn) return
        drawn = now
        all.removeAllViews()
        when (Party.role) {
            Party.Role.NONE -> {
                title("Party mode")
                words("Up to ${Party.MOST} phones with Oryth join one phone and play the same music at the same moment. They can use mobile data, or the same Wi-Fi or hotspot, which keeps them most exactly in time.")
                button("Start a party on this phone", strong = true) { Party.host(main); wake() }
                button("Scan a party’s QR code") { scan() }
                button("Type a code") { type() }
            }
            Party.Role.HOST -> {
                title("Your party")
                if (invitation == null) words("Connecting… Turn on mobile data, Wi-Fi or this phone’s hotspot, so that others can join.") else {
                    all.addView(ImageView(main).apply { setImageBitmap(picture(invitation)); contentDescription = "QR code to join the party" }, LinearLayout.LayoutParams(dp(232), dp(232)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(16) })
                    all.addView(TextView(main).apply {
                        text = "${Party.code.take(3)} ${Party.code.drop(3)}"; textSize = 36f; letterSpacing = 0.1f; gravity = Gravity.CENTER; setTypeface(null, Typeface.BOLD); setTextColor(main.accent())
                        contentDescription = "Code " + Party.code.toList().joinToString(" ")
                    }, space(12))
                    words("On the other phones, open Library, Party mode, then scan this or type the code. " + if (Party.isOnline) "They can be on mobile data or any Wi-Fi." else "This phone has no internet now, so they must be on the same Wi-Fi or on its hotspot.")
                }
                people(if (Party.people.isEmpty()) "Nobody has joined yet" else "${Party.people.size} of ${Party.MOST} joined")
                button("End the party") { Party.end() }
            }
            Party.Role.JOINING -> { title("Joining the party…"); words("Looking for the main phone."); button("Cancel") { Party.end() } }
            Party.Role.GUEST -> {
                title("At the party of ${Party.hostName}")
                words(if (Party.lost) "Looking for the main phone…" else if (PartySync.exact) "Playing in time with the main phone." else "Following the main phone. Getting in time takes a few seconds.")
                people("${Party.people.size} joined")
                words("Does this phone sound late or early? Bluetooth speakers often are late.")
                all.addView(LinearLayout(main).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    fun move(name: String, by: Int) = addView(MaterialButton(main, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply { text = name; setOnClickListener(tap { PartySync.early += by; draw() }) }, LinearLayout.LayoutParams(0, -2, 1f))
                    move("It is early", -20)
                    addView(TextView(main).apply { text = "${PartySync.early} ms"; gravity = Gravity.CENTER; setTextColor(main.getColor(R.color.text)) }, LinearLayout.LayoutParams(dp(76), -2))
                    move("It is late", 20)
                }, space(8))
                button("Leave the party") { Party.end() }
            }
        }
    }

    private fun space(above: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(above) }
    private fun title(text: String) = body!!.addView(TextView(main).apply { this.text = text; textSize = 22f; setTypeface(null, Typeface.BOLD); setTextColor(main.getColor(R.color.text)) })
    private fun words(text: String) = body!!.addView(TextView(main).apply { this.text = text; textSize = 15f; setTextColor(main.getColor(R.color.dim)) }, space(10))
    private fun button(name: String, strong: Boolean = false, run: () -> Unit) = body!!.addView(
        MaterialButton(main, null, if (strong) com.google.android.material.R.attr.materialButtonStyle else com.google.android.material.R.attr.materialButtonOutlinedStyle).apply { text = name; minHeight = dp(52); setOnClickListener(tap(run)) }, space(if (strong) 20 else 8))
    private fun people(heading: String) {
        body!!.addView(TextView(main).apply { text = heading; textSize = 16f; setTypeface(null, Typeface.BOLD); setTextColor(main.getColor(R.color.text)) }, space(20))
        for (name in Party.people) body!!.addView(TextView(main).apply {
            text = name; textSize = 15f; gravity = Gravity.CENTER_VERTICAL; compoundDrawablePadding = dp(12); setTextColor(main.getColor(R.color.text))
            setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_person, 0, 0, 0)
            compoundDrawableTintList = android.content.res.ColorStateList.valueOf(main.getColor(R.color.dim))
        }, space(8))
    }

    /** Always black on white, as many cameras cannot read it the other way round. */
    private fun picture(words: String): Bitmap {
        val dots = QRCodeWriter().encode(words, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 3))
        val scale = (dp(232) / dots.width).coerceAtLeast(1)
        val size = dots.width * scale
        return Bitmap.createBitmap(IntArray(size * size) { if (dots[it % size / scale, it / size / scale]) Color.BLACK else Color.WHITE }, size, size, Bitmap.Config.RGB_565)
    }

    // Joining

    /** The player stays while nothing plays yet, also when the person looks at another app for a moment. */
    private fun wake() { runCatching { main.startService(Intent(main, PlaybackService::class.java)) } }

    private fun join(code: String, from: Party.Invitation? = null) {
        if (Party.role != Party.Role.NONE) return main.say("Leave the party you are in first")
        Party.join(main, code, from)
        wake()
        open()
    }

    private val scanner = main.registerScanner { text ->
        if (text == null) {
            if (main.checkSelfPermission(android.Manifest.permission.CAMERA) != android.content.pm.PackageManager.PERMISSION_GRANTED) main.explainOff("The camera is off", "Scanning a QR code needs the camera. You can also type the party’s code instead.")
            return@registerScanner
        }
        val invitation = Party.read(text) ?: return@registerScanner main.say("This is not a Oryth party code")
        join(invitation.code, invitation)
    }

    private fun scan() {
        runCatching { scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("Point at the QR code on the main phone").setBeepEnabled(false).setOrientationLocked(false)) }
            .onFailure { main.say("Could not open the camera. Type the code instead.") }
    }

    private fun type() {
        val field = EditText(main).apply { hint = "6 digits"; inputType = InputType.TYPE_CLASS_NUMBER; filters = arrayOf(InputFilter.LengthFilter(6)); textSize = 24f; gravity = Gravity.CENTER; letterSpacing = 0.2f }
        val box = FrameLayout(main).apply { setPadding(dp(24), dp(8), dp(24), 0); addView(field) }
        val dialog = MaterialAlertDialogBuilder(main).setTitle("The code on the main phone").setView(box).setNegativeButton("Cancel", null).setPositiveButton("Join", null).create()
        dialog.window?.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        dialog.show()
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(tap {
            val code = field.text.toString()
            if (code.length == 6) { dialog.dismiss(); join(code) } else field.error = "The code has 6 digits"
        })
        field.requestFocus()
    }

    /** From a link, which any website could open, so the person is asked first. */
    fun invited(link: String?) {
        val invitation = Party.read(link) ?: return main.say("This is not a Oryth party code")
        MaterialAlertDialogBuilder(main).setTitle("Join this party?").setMessage("The main phone will choose what plays here. Your own list comes back afterwards.")
            .setNegativeButton("Cancel", null).setPositiveButton("Join") { _, _ -> join(invitation.code, invitation) }.show()
    }
}

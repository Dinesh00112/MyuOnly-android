package local.musicplayer

import android.graphics.Typeface
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.card.MaterialCardView

/** The tour again, and answers to the questions people have. Each answer must stay true to what the app does. */
object HelpPage {
    private var shown: Screen? = null

    /** The tour walks the screens under this page, so it has to go first. */
    fun close() { shown?.dismiss() }

    fun open(main: MainActivity) {
        val screen = Screen(main, R.layout.help)
        val page = screen.page
        fun dp(size: Int) = (size * main.resources.displayMetrics.density).toInt()
        page.findViewById<ImageButton>(R.id.helpClose).setOnClickListener { screen.dismiss() }
        page.findViewById<Button>(R.id.helpTour).setOnClickListener { Haptics.play(Haptics.Kind.TAP); main.startTour() }
        page.findViewById<Button>(R.id.helpAsk).setOnClickListener { Haptics.play(Haptics.Kind.TAP); ReportPage.open(main) }

        fun words(text: String, size: Float, colour: Int) = TextView(main).apply { this.text = text; textSize = size; setTextColor(colour) }
        val list = page.findViewById<LinearLayout>(R.id.helpList)
        val topics = TOPICS.map { (topic, questions) ->
            val heading = words(topic, 14f, main.accent()).apply { setTypeface(null, Typeface.BOLD); setPadding(dp(6), dp(18), dp(6), dp(8)); ViewCompat.setAccessibilityHeading(this, true) }
            val card = MaterialCardView(main).apply { radius = dp(22) * Glass.round; cardElevation = 0f; strokeWidth = 0; setCardBackgroundColor(0); foreground = GlassDrawable(main, radius, R.color.pane) }
            val inside = LinearLayout(main).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
            val rows = questions.map { (question, answer) ->
                val reply = words(answer, 14f, main.getColor(R.color.dim)).apply { setPadding(dp(16), 0, dp(16), dp(14)); visibility = View.GONE; setLineSpacing(dp(2).toFloat(), 1f) }
                val ask = words(question, 16f, main.getColor(R.color.text)).apply {
                    minHeight = dp(52); gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(dp(16), dp(10), dp(16), dp(10))
                    setBackgroundResource(android.util.TypedValue().also { main.theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }.resourceId)
                    setOnClickListener {
                        Haptics.play(Haptics.Kind.TAP)
                        reply.visibility = if (reply.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                        setTypeface(null, if (reply.visibility == View.VISIBLE) Typeface.BOLD else Typeface.NORMAL)
                    }
                }
                val row = LinearLayout(main).apply { orientation = LinearLayout.VERTICAL; addView(ask); addView(reply) }
                inside.addView(row)
                row to "$topic $question $answer"
            }
            card.addView(inside)
            list.addView(heading)
            list.addView(card, LinearLayout.LayoutParams(-1, -2))
            Triple(heading, card, rows)
        }

        page.findViewById<EditText>(R.id.helpSearch).doAfterTextChanged { typed ->
            val sought = typed.toString().trim().split(' ')
            var any = false
            for ((heading, card, rows) in topics) {
                var here = false
                for ((row, text) in rows) {
                    val fits = sought.all { text.contains(it, ignoreCase = true) }
                    row.visibility = if (fits) View.VISIBLE else View.GONE
                    here = here || fits
                }
                heading.visibility = if (here) View.VISIBLE else View.GONE
                card.visibility = heading.visibility
                any = any || here
            }
            page.findViewById<View>(R.id.helpNone).visibility = if (any) View.GONE else View.VISIBLE
        }

        screen.setOnDismissListener { if (shown === screen) shown = null }
        shown = screen
        screen.show()
    }

    private val TOPICS = listOf(
        "Getting started" to listOf(
            "What is Oryth?" to "Music only, with no ads. It plays songs and film albums, sound only, with no video.",
            "Is it free?" to "Yes, and it has no ads. If you want to support it, Library, About has a way to do that. It is never required.",
            "Do I need an account?" to "No. Everything works as a guest. Signing in with Google only adds a backup of your music and settings in your own Drive.",
            "Does it need the internet?" to "Yes, to search and to play. Songs you have downloaded play without it.",
            "Where does the music come from?" to "The sound comes from YouTube. All music belongs to its owners. YouTube changes often and does not allow this, so it can stop working at any time.",
            "How do I see the tour again?" to "Touch “Take the tour” at the top of this page."
        ),
        "Finding music" to listOf(
            "How do I search?" to "Open Search and type a song, singer, composer or film.",
            "How do I play a whole film album?" to "Search the film’s name and open the album. It plays in order, and similar songs follow.",
            "I don’t know the song’s name" to "Touch the microphone on Search. It opens Google’s song search, which needs the Google app. Share the song it finds to Oryth, or type its name.",
            "Can I open a song from another app?" to "Yes. Share its title or link to Oryth, and it searches for it.",
            "What can I do with a song?" to "Touch the three dots beside it, or hold a song’s picture on Home. You can play it next, add it to the queue or a playlist, like, download or share it.",
            "How do I hear more from a singer?" to "Touch the three dots beside one of their songs, then “More from…”."
        ),
        "The player" to listOf(
            "How do I open and close the player?" to "Touch the small player at the bottom to open it. Swipe down to close it.",
            "How do I change songs?" to "Use the arrows, or swipe left or right on the cover or the small player.",
            "Where are the lyrics?" to "Swipe up on the full player, or use its three dots. Not every song has lyrics. You can keep them shown in Settings.",
            "How do I stop the music after a while?" to "Touch the timer at the top of the player. Choose a time, type your own, or stop at the end of the song.",
            "What is full screen?" to "A dim black screen with only the song and the time, which stays on. Swipe sideways to change songs, up or down to pause or play, and double tap to leave.",
            "What happens when I turn the phone sideways?" to "The player opens by itself and the screen stays on. You can switch this off in Settings.",
            "Does music play with the screen off?" to "Yes. It also goes on while you use other apps, with controls in your notifications.",
            "Why did the music pause?" to "It pauses for calls and other sounds, and when headphones are unplugged or disconnected.",
            "How do shuffle and repeat work?" to "The buttons on the player mix the coming songs, or repeat the list or the one song."
        ),
        "Queue and playlists" to listOf(
            "How do I see what plays next?" to "Touch the queue button on the player, or open Library, Queue.",
            "What is the difference between Play next and Add to queue?" to "Play next puts the song right after this one. Add to queue puts it after the songs you have already queued.",
            "How do I change the order of the queue?" to "Open the queue and drag a song by the handle beside it.",
            "How do I empty the queue?" to "Open the queue and touch the clear button at the top. To remove one song, use its three dots.",
            "How do I make a playlist?" to "Touch “New playlist” in Library, or “Add to playlist” in a song’s three dots. A song can be in many playlists.",
            "How do I rename or delete a playlist?" to "Open it, then touch the three dots at the top. Deleting a playlist keeps your downloaded songs.",
            "Why do songs keep playing after my list ends?" to "“Keep playing similar songs” is on. You can switch it off in Settings."
        ),
        "Downloads and storage" to listOf(
            "How do I download songs?" to "Touch Download in a song’s three dots, or the download button on an album or playlist. They are in Library, Downloads.",
            "How many download at once?" to "Five. The rest wait in a queue. Each shows how far it is, with the speed and time left.",
            "Can I pause or cancel a download?" to "Yes. In Downloads, use the buttons on the song, or select several. Cancelling removes what had arrived.",
            "How do I delete many downloads?" to "Open Downloads and touch the select button. Hold a song and drag to choose more, or use “Select all”.",
            "My downloads stopped" to "Check the internet and the free space, then open Oryth again. Unfinished downloads carry on.",
            "Can other music apps see my downloads?" to "No. They are kept inside Oryth and play only here.",
            "How do I free up space?" to "Open Library, Storage. It shows what uses space and clears what is not needed. Your playlists, likes, history and settings are kept."
        ),
        "Sound and data" to listOf(
            "How do I use less mobile data?" to "Choose Low sound quality in Settings, or download songs while on Wi-Fi.",
            "What does Automatic quality do?" to "It follows your internet speed. Downloads are always the best quality there is.",
            "The music stops to load" to "Your internet may be slow. Try Automatic or Low quality, or play downloaded songs.",
            "A song will not play" to "Check the internet and try again, or try another version from Search. If many songs fail, look for an update in Library, About."
        ),
        "Party mode" to listOf(
            "What is party mode?" to "Up to ten phones join one phone and play the same music at the same moment.",
            "How do friends join?" to "Open Library, Party mode and start a party. They scan its QR code or type its six-digit code. They need Oryth too.",
            "Must we be on the same Wi-Fi?" to "No, mobile data works. The same Wi-Fi or hotspot keeps the phones most exactly in time.",
            "Who chooses the songs?" to "The main phone. When a guest leaves, their own list comes back.",
            "One phone sounds late" to "On that phone, move the early or late setting in Party mode. Bluetooth speakers often are late.",
            "Is a party private?" to "Only people with the code can join. Phones on different networks talk through free public servers, encrypted with a key made from the code."
        ),
        "Suggestions and mood" to listOf(
            "How are songs picked for me?" to "From your first answers and what you play, like, skip and download. It is worked out on your phone.",
            "How do I change my languages or favourite singers?" to "Open Library, the gear, then “Change my languages, artists and actors”.",
            "How do I stop a song being suggested?" to "Touch its three dots, then “Don’t suggest this song”. A liked song has to be unliked first.",
            "How do I get fresh songs?" to "Pull the Home page down.",
            "What is My mood?" to "A guess at your mood from the songs you play, with a weekly report. It is made on your phone and sent nowhere."
        ),
        "Looks and feel" to listOf(
            "How do I change the theme or colour?" to "In Settings, choose light, dark or the phone’s own, and a colour. Making your own colour needs Android 11 or newer.",
            "Can I make it smoother or save battery?" to "In Settings, choose the screen refresh rate, where your phone offers more than one, or switch on “Fewer effects” on a slower phone.",
            "What is Glow with the beat?" to "Lights that move with the music. In Settings you can change how bright and sensitive they are, their colour, or switch them off.",
            "Can I switch off the vibration?" to "Yes. Under Haptics in Settings, switch it off, or choose its strength and what it vibrates for.",
            "How do I add a home screen widget?" to "Settings, “Add a home screen widget”. There is a player, quick picks, your mood and a mood dashboard."
        ),
        "Backup, account and privacy" to listOf(
            "How do I move my music to a new phone?" to "Sign in with Google on both phones, or use Settings, “Save a backup file” and then “Restore from a backup file”.",
            "Are downloaded songs in the backup?" to "No. The backup keeps your lists, likes, history and choices. Download the songs again on the new phone.",
            "Does restoring delete what I have?" to "No. What is in the backup is added to what is on the phone.",
            "What can Oryth see in my Google Drive?" to "Only its own hidden backup folder. It cannot read your other files.",
            "How do I sign out?" to "Touch your account in Library. You can keep the backup in Drive or delete it.",
            "What happens to my data if I uninstall?" to "Your phone may offer “Keep app data”. If you don’t keep it, your songs and playlists are removed, so sign in or save a backup first.",
            "Which permissions are used?" to "Notifications for controls and download progress, and the camera only to scan a party’s code. Oryth never uses the microphone."
        ),
        "Updates and problems" to listOf(
            "How do I update?" to "Oryth looks for a new version when it starts and asks you first. You can also use Library, About, “Check for updates”.",
            "Why does Android ask to allow installing?" to "Oryth installs its own updates, so Android asks you to allow that once.",
            "Where do I see what changed?" to "Library, About, “What’s new”.",
            "How do I report a problem or ask for something?" to "Use the button below. No account is needed. What you write is posted publicly, so leave out anything private.",
            "Can I go back to an older version?" to "Older versions stay on the app’s GitHub releases page. Remove the newer one first. That also removes its data, so back up before that."
        )
    )
}

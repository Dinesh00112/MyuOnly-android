package local.musicplayer

import androidx.appcompat.app.AlertDialog

/** What a version brought, in simple words. */
internal class Version(val code: Long, val name: String, vararg val news: String)

/** The versions to tell about: newer than the last one the person was told about, but not newer than the app. The newest comes first. */
internal fun untold(all: List<Version>, told: Long, installed: Long) = all.filter { it.code in told + 1..installed }.sortedByDescending { it.code }

/** Tells once, after an update, what is new. Every version that is published needs its lines here; publish.sh looks for them. */
object News {
    private val versions = listOf(
        Version(25, "1.24",
            "Five songs download at the same time, and the rest wait in a queue",
            "See how far each download is, how fast it goes and how long it still takes",
            "Pause, cancel or delete one song, or hold and drag to choose many",
            "New Storage page in Library: see what uses space and clear it",
            "Updates ask you once, and install after they are downloaded"),
        Version(26, "1.25",
            "This box, which tells you what is new after an update",
            "A Help page in Library with answers to common questions",
            "A tour that walks you through the app and lights up each thing. You find it again in Library, under Help",
            "Smoother scrolling, less memory and less battery, also on slower phones",
            "Choose the screen refresh rate in Settings, up to 120 Hz where your phone has it",
            "Fewer effects: a new switch in Settings for slower phones",
            "Your songs, playlists and history are stored more safely. Everything from older versions comes along"),
        Version(27, "2.0",
            "μOnly is now Oryth, said “Oh-rith”. It is the same app, with your songs, playlists and history as they were",
            "A new logo: strands of sound that twist into an O",
            "A cleaner look with large titles. Choose another colour in Settings, and the logo, buttons and opening all follow it",
            "A new opening. Touch the screen to skip it",
            "Teal is still there, under Colour in Settings",
            "On vivo and iQOO phones with Android 16, the playing song can show in Origin Island, if the phone allows Live Updates from Oryth",
            "A small floating bar at the bottom. Drag along it and a clear lens follows your finger",
            "Buttons, menus and the player move on quick springs",
            "The full player and its buttons are the same glass as the small player",
            "Home mixes your languages in one row, with a row for each language under it, and suggests closer to what you listen to",
            "Only the current tab, and the progress bars, are in the colour you choose",
            "Vibrations are short and soft",
            "Songs load and play again")
    )
    private const val BEFORE = 24L // the last version that did not tell what is new

    private var box: AlertDialog? = null
    private var on: MainActivity? = null // where the box is shown

    private fun prefs(main: MainActivity) = main.getSharedPreferences("updates", 0)

    /** Looks when the app is opened. Someone who has just installed the app has nothing new to read about. */
    fun look(main: MainActivity, then: () -> Unit) {
        val info = main.packageManager.getPackageInfo(main.packageName, 0)
        val now = Updates.installed(main).first
        val told = prefs(main).getLong("told", if (info.firstInstallTime == info.lastUpdateTime) now else BEFORE)
        val new = untold(versions, told, now)
        // Told only once the box is closed: after an update some phones open the app twice, and the first screen is thrown away.
        val done = { prefs(main).edit().putLong("told", now).apply(); then() }
        if (new.isEmpty()) done() else show(main, new, done)
    }

    /** The person asked for it, under About. */
    fun open(main: MainActivity) = show(main, untold(versions, 0, Updates.installed(main).first).take(3)) {}

    /** The screen goes away, and the box with it. It comes back on the next screen if nobody closed it. */
    fun leave(main: MainActivity) {
        if (on !== main) return
        box?.setOnDismissListener(null)
        box?.dismiss()
        box = null
        on = null
    }

    private fun show(main: MainActivity, new: List<Version>, closed: () -> Unit) {
        if (new.isEmpty() || on === main) return
        on?.let { leave(it) }
        on = main
        fun lines(one: Version) = one.news.joinToString("\n\n") { "•  $it" }
        box = question(main).setTitle("What’s new in ${new.first().name}")
            .setMessage(lines(new.first()) + new.drop(1).joinToString("") { "\n\n\nIn ${it.name}\n\n${lines(it)}" })
            .setPositiveButton("Got it", null).apply { if (!Store.toured) setNeutralButton("Take the tour") { _, _ -> main.startTour() } }
            .setOnDismissListener { box = null; on = null; closed() }.show()
    }
}

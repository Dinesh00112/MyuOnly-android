package local.musicplayer

import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.progressindicator.LinearProgressIndicator

/** A walk through everything the app can do, one subject on a page. It can be skipped at any time, and opened again under About. */
object Tour {
    private class Stop(val icon: Int, val title: String, vararg val points: Pair<Int, String>)

    private val stops = listOf(
        Stop(R.drawable.ic_home, "Home",
            R.drawable.ic_heart to "Songs picked for you from what you play and like",
            R.drawable.ic_forward to "Touch “More” to see a whole row",
            R.drawable.ic_down to "Pull the page down to get fresh songs"),
        Stop(R.drawable.ic_search, "Search",
            R.drawable.ic_search to "Type a song, a singer or a film. A film opens as an album",
            R.drawable.ic_mic to "Touch the microphone to find a song that is playing near you. It uses the Google app"),
        Stop(R.drawable.ic_play, "The player",
            R.drawable.ic_next to "Touch the small bar at the bottom to open the player. Slide the picture left or right to change the song",
            R.drawable.ic_lyrics to "Swipe up for lyrics, and down to close the player",
            R.drawable.ic_timer to "The clock stops the music after a time you choose",
            R.drawable.ic_full to "Full screen shows only the song and the time. Touch twice to leave it"),
        Stop(R.drawable.ic_more, "Three dots on a song",
            R.drawable.ic_queue_next to "Play it next, or add it to your queue",
            R.drawable.ic_add to "Put it in a playlist, like it or share it",
            R.drawable.ic_remove to "Choose “Don’t suggest this song” and it will not be suggested again"),
        Stop(R.drawable.ic_download, "Downloads",
            R.drawable.ic_download to "Downloaded songs play without internet. Five download at a time, and the rest wait",
            R.drawable.ic_pause to "Pause or cancel a song while it downloads",
            R.drawable.ic_select to "Hold a song and drag to choose many, then pause, cancel or delete them"),
        Stop(R.drawable.ic_person, "Profile",
            R.drawable.ic_list to "Your playlists, liked songs, downloads and the songs you played",
            R.drawable.ic_queue to "The queue shows what plays next. Drag songs to change the order",
            R.drawable.ic_mood to "My mood guesses your mood from your music, with a report each week"),
        Stop(R.drawable.ic_party, "Party mode",
            R.drawable.ic_party to "Play the same music on up to 10 more phones at the same time",
            R.drawable.ic_add to "The others join by scanning a QR code or typing a short code"),
        Stop(R.drawable.ic_settings, "Settings",
            R.drawable.ic_edit to "Pick a dark or light theme and your own colour",
            R.drawable.ic_mood to "Let the light glow, or the phone vibrate, with the beat",
            R.drawable.ic_quality to "Choose the sound quality. Lower uses less data",
            R.drawable.ic_home to "Add a home screen widget, or change your languages and singers"),
        Stop(R.drawable.ic_storage, "Your data",
            R.drawable.ic_person to "Sign in with Google to keep your library safe in your own Drive, or save it as a file",
            R.drawable.ic_storage to "Storage shows what uses space, and clears it",
            R.drawable.ic_logo to "About has updates, what is new, this tour, and a place to report a problem")
    )

    /** [ended] runs when the tour is closed, whether it was finished or skipped. */
    fun open(main: MainActivity, ended: () -> Unit = {}) {
        val screen = Screen(main, R.layout.tour)
        val page = screen.page
        val pager = page.findViewById<ViewPager2>(R.id.tourPages)
        val next = page.findViewById<Button>(R.id.tourNext)
        val back = page.findViewById<Button>(R.id.tourBack)
        val skip = page.findViewById<Button>(R.id.tourSkip)
        pager.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun getItemCount() = stops.size
            override fun onCreateViewHolder(parent: ViewGroup, type: Int) = object : RecyclerView.ViewHolder(main.layoutInflater.inflate(R.layout.tour_page, parent, false)) {}
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, index: Int) {
                val stop = stops[index]
                holder.itemView.scrollTo(0, 0)
                holder.itemView.findViewById<ImageView>(R.id.art).apply { setImageResource(stop.icon); setColorFilter(main.accent()) }
                holder.itemView.findViewById<TextView>(R.id.name).text = stop.title
                val points = holder.itemView.findViewById<LinearLayout>(R.id.tourPoints)
                points.removeAllViews()
                for ((icon, words) in stop.points) points.addView(main.layoutInflater.inflate(R.layout.tour_point, points, false).apply {
                    findViewById<ImageView>(R.id.art).apply { setImageResource(icon); setColorFilter(main.accent()) }
                    findViewById<TextView>(R.id.words).text = words
                })
            }
        }
        fun show(at: Int) {
            page.findViewById<TextView>(R.id.tourStep).text = "${at + 1} of ${stops.size}"
            page.findViewById<LinearProgressIndicator>(R.id.tourProgress).setProgressCompat((at + 1) * 100 / stops.size, true)
            back.visibility = if (at == 0) View.INVISIBLE else View.VISIBLE
            skip.visibility = if (at == stops.lastIndex) View.INVISIBLE else View.VISIBLE
            next.text = if (at == stops.lastIndex) "Start listening" else "Next"
        }
        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() { override fun onPageSelected(at: Int) = show(at) })
        next.setOnClickListener { Haptics.play(Haptics.Kind.TAP); if (pager.currentItem == stops.lastIndex) screen.dismiss() else pager.currentItem++ }
        back.setOnClickListener { Haptics.play(Haptics.Kind.TAP); pager.currentItem-- }
        skip.setOnClickListener { Haptics.play(Haptics.Kind.TAP); screen.dismiss() }
        screen.setOnDismissListener { ended() }
        screen.show()
    }
}

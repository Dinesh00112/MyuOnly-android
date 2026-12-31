package local.musicplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** A mood as the person sees it, with the moods of the Home rows that belong to it. */
enum class Mood(val title: String, val about: String, val color: Int, val rows: List<String>) {
    ROMANTIC("Romantic", "Love songs are on your mind.", 0xFFE0567F.toInt(), listOf("love")),
    ENERGETIC("Energetic", "You are picking songs that move.", 0xFFEB8A2F.toInt(), listOf("party", "dance", "workout")),
    CALM("Calm", "Soft melodies, taking it easy.", 0xFF2FA8A0.toInt(), listOf("melody")),
    LOW("Low", "Sad songs today. Be kind to yourself.", 0xFF5B8DEF.toInt(), listOf("sad")),
    NOSTALGIC("Nostalgic", "Back to the old favourites.", 0xFFA97BDB.toInt(), listOf("old")),
    PEACEFUL("Peaceful", "Devotional songs, a quiet mind.", 0xFF8AA64F.toInt(), listOf("devotional"));

    companion object {
        private val WORDS = mapOf(
            ROMANTIC to "love|prema|preme|premi|premani|ishq|pyaar|pyar|mohabbat|kadhal|kaadhal|valentine|romantic|dil|kiss",
            ENERGETIC to "party|dance|dj|remix|mass|beat|boss|teenmaar|dappu|disco|workout|gym|theenmar",
            LOW to "sad|broken|breakup|alone|tears|judaai|bewafa|dard|cry|lonely",
            PEACEFUL to "devotional|bhajan|aarti|stotram|suprabhatam|chalisa|mantra|om|govinda|ayyappa|krishna|shiva|allah|jesus",
            CALM to "lofi|lo-fi|melody|unplugged|acoustic|lullaby|sleep"
        ).mapValues { Regex("\\b(${it.value})\\b", RegexOption.IGNORE_CASE) }

        fun ofRow(row: String?) = entries.firstOrNull { row in it.rows }

        /** A guess, because YouTube names no mood: from the row the song was found in, then its title, then the singer's other songs. */
        fun of(song: Song): Mood? = ofRow(Store.moodOf(song.id)) ?: WORDS.entries.firstOrNull { it.value.containsMatchIn(song.title) }?.key ?: bySinger(song)

        private var ofSingers: Map<String, List<Mood>>? = null // of the songs heard of each singer
        /** What was heard has changed, so the singers' moods are worked out again when they are needed. */
        fun heardMore() { ofSingers = null }

        private fun bySinger(song: Song): Mood? {
            val singer = Taste.singers(song).firstOrNull() ?: return null
            val moods = (ofSingers ?: HashMap<String, MutableList<Mood>>().also { all ->
                for (one in Store.heard.values) ofRow(one.mood)?.let { mood -> for (name in Taste.singers(one.song).distinct()) all.getOrPut(name) { ArrayList() } += mood }
                ofSingers = all
            })[singer].orEmpty()
            val (mood, count) = moods.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return null
            return mood.takeIf { count >= 2 && count * 2 > moods.size }
        }

        /** The mood of the last songs of the past three hours. */
        fun now(): Mood? {
            val last = Store.diary.takeLastWhile { it.time > System.currentTimeMillis() - 3 * 3600_000L }.takeLast(6).mapNotNull { it.mood }
            val (mood, count) = last.groupingBy { it }.eachCount().maxByOrNull { it.value } ?: return null
            return mood.takeIf { count >= 2 }
        }
    }
}

/** One song that was listened to, and for how long. */
class Listen(val time: Long, val song: Song, var seconds: Int, val known: Mood?) {
    var feel: Mood? = null // from its drums, when nothing better is known
    private val named = lazy { known ?: Mood.of(song) }
    val mood get() = named.value ?: feel
    /** The mood without working it out now: that would take long for a full diary, and can wait until someone looks. */
    val settled get() = if (named.isInitialized()) mood else known ?: feel
}

/** Numbers about a stretch of time. */
class Report(from: Long, to: Long) {
    val listens = Store.diary.filter { it.time in from until to }
    val minutes = listens.sumOf { it.seconds } / 60
    val moods = listens.filter { it.mood != null }.groupBy { it.mood!! }.mapValues { (_, all) -> all.sumOf { it.seconds } }.toList().sortedByDescending { it.second }
    val topSong = listens.groupBy { it.song.id }.maxByOrNull { (_, all) -> all.sumOf { it.seconds } }?.value
    val topSinger = listens.flatMap { one -> Taste.singers(one.song).map { it to one.seconds } }.groupBy({ it.first }, { it.second }).maxByOrNull { it.value.sum() }?.key
}

fun dayStart(ago: Int): Long = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0); add(Calendar.DAY_OF_YEAR, -ago) }.timeInMillis

/** Minutes for each of seven days, colored by mood. */
class WeekChart(context: Context, private val days: List<Report>, private val names: List<String>) : View(context) {
    private val scale = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val words = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; textSize = 12 * resources.displayMetrics.scaledDensity; color = context.getColor(R.color.dim) }
    init { contentDescription = days.indices.joinToString(". ") { "${names[it]}, ${days[it].minutes} minutes" + (days[it].moods.firstOrNull()?.let { mood -> ", mostly ${mood.first.title.lowercase()}" } ?: "") } }

    override fun onDraw(canvas: Canvas) {
        val most = days.maxOf { it.minutes }.coerceAtLeast(10)
        val step = width / days.size.toFloat()
        val bottom = height - 24 * scale
        val tall = bottom - 20 * scale
        for ((i, day) in days.withIndex()) {
            val middle = step * (i + 0.5f)
            val half = minOf(step * 0.3f, 16 * scale)
            canvas.drawText(names[i], middle, height - 6 * scale, words)
            val total = day.listens.sumOf { it.seconds }
            if (total == 0) { paint.color = context.getColor(R.color.line); canvas.drawRoundRect(middle - half, bottom - 3 * scale, middle + half, bottom, scale, scale, paint); continue }
            val full = (tall * day.minutes / most).coerceAtLeast(4 * scale)
            var at = bottom
            val parts = day.moods.map { it.first.color to it.second } + (context.getColor(R.color.dim) to total - day.moods.sumOf { it.second })
            for ((color, seconds) in parts) {
                if (seconds <= 0) continue
                val part = full * seconds / total
                paint.color = color
                canvas.drawRect(middle - half, at - part + scale, middle + half, at, paint)
                at -= part
            }
            canvas.drawText(day.minutes.toString(), middle, at - 5 * scale, words)
        }
    }
}

/** The mood now, today and in each week. Everything is worked out on the phone, and only when this page is open. */
class MoodPage(private val main: MainActivity) {
    private val page = main.findViewById<View>(R.id.mood)
    private val body = main.findViewById<LinearLayout>(R.id.moodBody)
    private var week = 0 // how many weeks ago
    var isOpen = false
        private set

    init { main.findViewById<View>(R.id.closeMood).setOnClickListener { Haptics.play(Haptics.Kind.TAP); open(false) } }

    fun open(open: Boolean) {
        isOpen = open
        week = 0
        if (open) draw()
        page.visibility = if (open) View.VISIBLE else View.GONE
        if (open) { page.alpha = 0f; page.animate().alpha(1f).setDuration(200); main.findViewById<ScrollView>(R.id.moodScroll).scrollTo(0, 0) }
        main.updateBack()
    }

    private fun dp(size: Int) = (size * main.resources.displayMetrics.density).toInt()
    private fun words(text: String, size: Float, color: Int = R.color.text, bold: Boolean = false, top: Int = 0) = TextView(main).apply {
        this.text = text; textSize = size; setTextColor(main.getColor(color)); if (bold) typeface = Typeface.DEFAULT_BOLD
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
    }
    private fun card() = LinearLayout(main).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(18), dp(20), dp(18))
        background = GradientDrawable().apply { cornerRadius = dp(20) * Glass.round; setColor(main.getColor(R.color.panel)) }
        body.addView(this, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(16), dp(8), dp(16), dp(8)) })
    }

    private fun draw() {
        body.removeAllViews()
        drawNow()
        drawToday()
        drawWeek()
        body.addView(words("Moods are a guess from the songs you play, made on this phone. Nothing is sent anywhere.", 13f, R.color.dim).apply { setPadding(dp(24), dp(8), dp(24), dp(24)) })
    }

    private fun drawNow() = card().run {
        val now = Mood.now()
        addView(words("Right now", 14f, R.color.dim))
        if (now == null) {
            addView(words("Not sure yet", 26f, bold = true, top = 4))
            addView(words("Play a few songs, and your mood shows up here.", 15f, R.color.dim, top = 4))
            return@run
        }
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(now.color and 0xFFFFFF or (0x66 shl 24), main.getColor(R.color.panel))).apply { cornerRadius = dp(20) * Glass.round }
        addView(words(now.title, 30f, bold = true, top = 4))
        addView(words(now.about, 15f, top = 4))
        addView(Button(main, null, com.google.android.material.R.attr.materialButtonStyle).apply {
            text = "Play ${now.title.lowercase()} songs"
            setOnClickListener { Haptics.play(Haptics.Kind.TAP); main.playMood(now) }
        }, LinearLayout.LayoutParams(-2, dp(52)).apply { topMargin = dp(12) })
    }

    private fun drawToday() = card().run {
        val today = Report(dayStart(0), Long.MAX_VALUE)
        addView(words("Today", 18f, bold = true))
        if (today.listens.isEmpty()) return@run addView(words("No songs played today.", 15f, R.color.dim, top = 6))
        addView(words("${time(today.minutes)} of music, ${today.listens.size} ${if (today.listens.size == 1) "song" else "songs"}", 15f, R.color.dim, top = 4))
        bars(this, today)
    }

    private fun time(minutes: Int) = if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"

    private fun bars(place: LinearLayout, report: Report) {
        val all = report.moods.sumOf { it.second }
        if (all == 0) return place.addView(words("No mood found for these songs.", 14f, R.color.dim, top = 6))
        for ((mood, seconds) in report.moods) {
            val share = seconds * 100 / all
            place.addView(LinearLayout(main).apply {
                gravity = android.view.Gravity.CENTER_VERTICAL
                contentDescription = "${mood.title}, $share percent"
                addView(words(mood.title, 14f).apply { layoutParams = LinearLayout.LayoutParams(dp(88), -2) })
                addView(LinearLayout(main).apply {
                    addView(View(main).apply { background = GradientDrawable().apply { cornerRadius = dp(5).toFloat(); setColor(mood.color) } }, LinearLayout.LayoutParams(0, dp(10), share.coerceAtLeast(3).toFloat()))
                    addView(View(main), LinearLayout.LayoutParams(0, dp(10), (100 - share).toFloat()))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(words("$share%", 13f, R.color.dim).apply { textAlignment = View.TEXT_ALIGNMENT_VIEW_END; layoutParams = LinearLayout.LayoutParams(dp(44), -2) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
    }

    private fun drawWeek() = card().run {
        val days = (6 downTo 0).map { ago -> Report(dayStart(week * 7 + ago), dayStart(week * 7 + ago - 1)) }
        val all = Report(dayStart(week * 7 + 6), dayStart(week * 7 - 1))
        val before = Report(dayStart(week * 7 + 13), dayStart(week * 7 + 6))
        val day = SimpleDateFormat("d MMM", Locale.getDefault())
        addView(LinearLayout(main).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            addView(LinearLayout(main).apply {
                orientation = LinearLayout.VERTICAL
                addView(words("Weekly report", 18f, bold = true))
                addView(words("${day.format(Date(dayStart(week * 7 + 6)))} to ${day.format(Date(dayStart(week * 7)))}", 14f, R.color.dim))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            fun arrow(name: String, turn: Float, on: Boolean, to: Int) = addView(ImageButton(main, null, 0, R.style.Icon).apply {
                setImageResource(R.drawable.ic_forward); rotation = turn; contentDescription = name; isEnabled = on; alpha = if (on) 1f else 0.3f
                setOnClickListener { Haptics.play(Haptics.Kind.TAP); week = to; draw() }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            arrow("Week before", 180f, week < 7 && Store.diary.firstOrNull()?.let { it.time < dayStart(week * 7 + 6) } == true, week + 1)
            arrow("Week after", 0f, week > 0, week - 1)
        })
        if (all.listens.isEmpty()) return@run addView(words("No songs played in this week.", 15f, R.color.dim, top = 6))
        val letters = SimpleDateFormat("EEE", Locale.getDefault())
        addView(WeekChart(main, days, (6 downTo 0).map { letters.format(Date(dayStart(week * 7 + it))) }), LinearLayout.LayoutParams(-1, dp(170)).apply { topMargin = dp(12) })
        addView(words("Minutes a day", 12f, R.color.dim))
        bars(this, all)
        fun fact(name: String, value: String) = addView(LinearLayout(main).apply {
            addView(words(name, 14f, R.color.dim).apply { layoutParams = LinearLayout.LayoutParams(dp(104), -2) })
            addView(words(value, 15f).apply { layoutParams = LinearLayout.LayoutParams(0, -2, 1f) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        val change = all.minutes - before.minutes
        fact("Listened", time(all.minutes) + if (before.listens.isEmpty() || change == 0) "" else ", ${time(kotlin.math.abs(change))} ${if (change > 0) "more" else "less"} than the week before")
        all.moods.firstOrNull()?.let { fact("Main mood", it.first.title) }
        all.topSinger?.let { fact("Top singer", it) }
        all.topSong?.let { fact("Top song", "${it[0].song.title}, ${it.size} ${if (it.size == 1) "time" else "times"}") }
    }
}

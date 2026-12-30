package local.musicplayer

import android.content.Context
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import org.json.JSONArray
import org.json.JSONObject

/** Names to choose from, for each language. */
class Names(context: Context) {
    private val all = JSONObject(context.assets.open("names.json").use { it.readBytes().decodeToString() })
    private fun read(list: JSONArray) = (0 until list.length()).map { list.getString(it) }
    val languages = all.keys().asSequence().toList()
    fun artists(language: String) = read(all.getJSONObject(language).getJSONArray("artists"))
    fun actors(language: String) = read(all.getJSONObject(language).getJSONArray("actors"))

    private val tag by lazy { Regex("[(\\[][^)\\]]*\\b(${languages.joinToString("|")})\\b", RegexOption.IGNORE_CASE) }
    private val singersOf by lazy { languages.associateWith { one -> artists(one).map { it.lowercase() }.toSet() } }

    /** The languages a song seems to be in: named in its title, or else those its singers are listed under. Often unknown. */
    private fun languagesOf(song: Song): List<String> {
        tag.find(song.title)?.let { found -> return languages.filter { it.equals(found.groupValues[1], true) } }
        val who = Taste.singers(song).map { it.lowercase() }
        return languages.filter { one -> who.any { it in singersOf.getValue(one) } }
    }

    /** Leaves out suggestions that look like another language than the song they follow. When that song does not tell, most of the suggestions do. */
    fun sameLanguage(found: List<Song>, after: Song): List<Song> {
        val language = languagesOf(after).singleOrNull() ?: run {
            val votes = found.mapNotNull { languagesOf(it).singleOrNull() }.groupingBy { it }.eachCount().entries.sortedByDescending { it.value }
            votes.firstOrNull()?.takeIf { it.value > 1 && it.value > (votes.getOrNull(1)?.value ?: 0) }?.key
        } ?: return found
        return found.filter { one -> languagesOf(one).let { it.isEmpty() || language in it } }
    }

    private val homes by lazy { HashMap<String, MutableSet<String>>().also { all -> for (one in languages) for (name in artists(one) + actors(one)) all.getOrPut(name.lowercase()) { HashSet() } += one } }
    /** Whether a name is known only for other languages than this one. */
    fun elsewhere(name: String, language: String) =
        homes[name.lowercase()].let { it != null && language !in it }
}

/** The one-time questions: languages, artists and actors. The answers shape Home and the suggestions. */
class SetupPage(private val main: MainActivity, private val names: Names, private val done: () -> Unit) {
    private val page = main.findViewById<View>(R.id.setup)
    private val chips = main.findViewById<ChipGroup>(R.id.setupChips)
    private val field = main.findViewById<EditText>(R.id.setupField)
    val isOpen get() = page.visibility == View.VISIBLE

    init {
        main.findViewById<View>(R.id.setupNext).setOnClickListener { Haptics.play(Haptics.Kind.TAP); addTyped(); next() }
        main.findViewById<View>(R.id.setupSkip).setOnClickListener { Haptics.play(Haptics.Kind.TAP); next() }
        main.findViewById<View>(R.id.setupBack).setOnClickListener { Haptics.play(Haptics.Kind.TAP); back() }
        field.setOnEditorActionListener { _, action, _ -> if (action == EditorInfo.IME_ACTION_DONE) addTyped(); true }
        if (step >= 0) draw()
    }

    fun open() {
        val now = Store.choices
        languages = now.languages
        artists = now.artists
        actors = now.actors
        step = 0
        draw()
    }

    /** False when there is nothing to go back to: the first time, the questions come before the app. */
    fun back(): Boolean {
        if (step > 0) { step--; draw(); return true }
        if (!Store.isSetUp) return false
        close()
        return true
    }

    private fun close() {
        step = -1
        page.visibility = View.GONE
        main.findViewById<View>(R.id.content).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        main.updateBack()
        main.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(field.windowToken, 0)
    }

    private fun next() {
        if (step == 0 && languages.isEmpty()) return main.say("Choose at least one language")
        if (step < 2) { step++; return draw() }
        Store.choices = Choices(languages, artists, actors)
        close()
        done()
    }

    private fun addTyped() {
        val name = field.text.toString().trim()
        field.setText("")
        if (name.isEmpty() || step == 0) return
        if (step == 1) artists = (artists + name).distinctBy { it.lowercase() } else actors = (actors + name).distinctBy { it.lowercase() }
        drawChips()
    }

    private fun draw() {
        page.visibility = View.VISIBLE
        main.findViewById<View>(R.id.content).importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS // hidden behind this page
        main.findViewById<TextView>(R.id.setupStep).text = "Step ${step + 1} of 3"
        main.findViewById<TextView>(R.id.setupTitle).text = listOf("Which languages do you listen to?", "Who are your favourite singers and composers?", "Whose film songs do you like?")[step]
        main.findViewById<TextView>(R.id.setupAbout).text = listOf(
            "Your answers shape Home and the suggestions. You can change them later in Library, Settings.", "Choose as many as you want, or type a name that is missing.", "Choose your favourite actors, or type a name that is missing."
        )[step]
        field.visibility = if (step == 0) View.GONE else View.VISIBLE
        field.hint = if (step == 1) "Add a singer or composer" else "Add an actor"
        field.setText("")
        main.findViewById<View>(R.id.setupBack).visibility = if (step > 0 || Store.isSetUp) View.VISIBLE else View.INVISIBLE
        main.findViewById<View>(R.id.setupSkip).visibility = if (step == 0) View.GONE else View.VISIBLE
        main.findViewById<Button>(R.id.setupNext).text = if (step == 2) "Done" else "Next"
        main.findViewById<ScrollView>(R.id.setupScroll).scrollTo(0, 0)
        drawChips()
        main.updateBack()
    }

    private fun drawChips() {
        val chosen = listOf(languages, artists, actors)[step]
        // Names from the chosen languages take turns, so each language shows near the top.
        val lists = languages.filter { it in names.languages }.map { if (step == 1) names.artists(it) else names.actors(it) }
        val offered = if (step == 0) names.languages else (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
        chips.removeAllViews()
        for (name in (chosen.filter { one -> offered.none { it.equals(one, true) } } + offered).distinctBy { it.lowercase() }) {
            chips.addView(Chip(main, null, com.google.android.material.R.attr.chipStyle).apply {
                text = name
                textSize = 16f
                chipMinHeight = 44 * resources.displayMetrics.density
                isCheckable = true
                isChecked = name in chosen
                setOnClickListener {
                    Haptics.play(Haptics.Kind.TAP)
                    fun List<String>.with() = if (isChecked) this + name else this - name
                    when (step) { 0 -> languages = languages.with(); 1 -> artists = artists.with(); else -> actors = actors.with() }
                }
            })
        }
    }

    private companion object { // kept when Android redraws the screen for a new theme
        var step = -1
        var languages = listOf<String>()
        var artists = listOf<String>()
        var actors = listOf<String>()
    }
}

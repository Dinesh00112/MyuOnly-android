package local.musicplayer

import android.app.ActivityManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.view.Window
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the phone can do, and what the person wants of it: fewer effects on slower phones, and how often the screen is renewed. */
object Phone {
    private const val LITTLE = 3_300_000_000L // bytes of memory. A phone sold with 3 GB says a bit less than that
    private lateinit var prefs: SharedPreferences
    private var weak = false
    private var modest = false
    private var power: android.os.PowerManager? = null
    /** Keep the glass but leave out the liquid, which is the costliest part of it: on phones with less than 6 GB, and while the battery is being saved. */
    val spare get() = modest || power?.isPowerSaveMode == true

    fun open(context: Context) {
        prefs = context.getSharedPreferences("playlist", Context.MODE_PRIVATE)
        val manager = context.getSystemService(ActivityManager::class.java)
        val memory = ActivityManager.MemoryInfo().also(manager::getMemoryInfo).totalMem
        weak = manager.isLowRamDevice || memory < LITTLE
        modest = memory < 5_000_000_000L // a phone sold with 6 GB says about 5.5
        power = context.getSystemService(android.os.PowerManager::class.java)
    }

    /** Without blurs and lights, and with smaller pictures. Phones with little memory start this way. */
    var light: Boolean
        get() = prefs.getBoolean("light", weak)
        set(on) = prefs.edit().putBoolean("light", on).apply()

    /** How the glass looks: 0 mostly blur, 1 in between, 2 as real glass does, more shine and less blur. */
    var glass: Int
        get() = prefs.getInt("glass", 1).coerceIn(0, 2)
        set(how) = prefs.edit().putInt("glass", how).apply()

    /** How round the corners are: 0 nearly square, 1 gently, 2 fully. */
    var corners: Int
        get() = prefs.getInt("corners", 2).coerceIn(0, 2)
        set(how) = prefs.edit().putInt("corners", how).apply()

    /** How tall the small player and the tabs are: 0 low, 1 medium, 2 tall. */
    var bars: Int
        get() = prefs.getInt("bar size", 1).coerceIn(0, 2)
        set(how) = prefs.edit().putInt("bar size", how).apply()

    /** How large everything is drawn: 0 smaller, 1 as the phone has it, 2 larger. */
    var size: Int
        get() = prefs.getInt("ui size", 1).coerceIn(0, 2)
        set(how) = prefs.edit().putInt("ui size", how).apply()

    /** The same context, drawn at the chosen size. It reads the choice itself, as it is asked before [open]. */
    fun sized(context: Context): Context {
        val chosen = context.getSharedPreferences("playlist", Context.MODE_PRIVATE).getInt("ui size", 1).coerceIn(0, 2)
        if (chosen == 1) return context
        val config = android.content.res.Configuration(context.resources.configuration)
        config.densityDpi = (config.densityDpi * floatArrayOf(0.9f, 1f, 1.1f)[chosen]).roundToInt()
        return context.createConfigurationContext(config)
    }

    /** Times a second the screen is renewed, as the person chose. 0 follows the phone. */
    var rate: Int
        get() = prefs.getInt("screen rate", 0)
        set(now) = prefs.edit().putInt("screen rate", now).apply()

    /** What this screen offers, the fastest first. */
    fun rates(context: Context): List<Int> = runCatching {
        @Suppress("DEPRECATION") val display = (if (Build.VERSION.SDK_INT >= 30) context.display else null) ?: context.getSystemService(android.view.WindowManager::class.java).defaultDisplay
        val now = display.mode
        val same = display.supportedModes.filter { it.physicalWidth == now.physicalWidth && it.physicalHeight == now.physicalHeight }
        same.flatMap { mode -> listOf(mode.refreshRate) + if (Build.VERSION.SDK_INT >= 31) mode.alternativeRefreshRates.toList() else emptyList() }
            .map { it.roundToInt() }.filter { it >= 59 }.distinct().sortedDescending()
    }.getOrDefault(emptyList())

    /** Asks for the chosen rate, or leaves it to the phone. Android never goes above the phone's own setting. */
    fun renew(window: Window) {
        val wanted = rate.toFloat()
        if (abs(window.attributes.preferredRefreshRate - wanted) > 0.5f) window.attributes = window.attributes.apply { preferredRefreshRate = wanted }
    }
}

/** Answers that take a while to work out and are asked for again and again. */
internal class Memo<V : Any>(private val most: Int, private val find: (String) -> V) {
    private val all = object : LinkedHashMap<String, V>(64, 0.75f, true) { override fun removeEldestEntry(old: Map.Entry<String, V>) = size > most }
    operator fun get(words: String): V {
        synchronized(all) { all[words] }?.let { return it }
        return find(words).also { synchronized(all) { all[words] = it } }
    }
}

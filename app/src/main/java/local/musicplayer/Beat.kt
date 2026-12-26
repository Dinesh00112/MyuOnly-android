package local.musicplayer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.sqrt

/**
 * How hard the drums and bass hit, at each moment. The sound comes here a little before it is heard, so each strength is kept with its time.
 * Nothing is worked out unless the screen shows it.
 */
object Beat {
    private const val STEP = 20 // milliseconds
    private const val KEPT = 1024 // about 20 seconds
    private val times = LongArray(KEPT) { -1 }
    private val strengths = FloatArray(KEPT)
    private val touches = FloatArray(KEPT) // the same for the hand: lows and mids together
    private var felt = 0L // the last step that was asked about for the hand
    private var heard = 0L // the time in the sound that was heard at the moment [asked]
    private var asked = 0L
    @Volatile var watched = false

    // How the song feels: measured over its first 40 seconds only, for songs whose mood is not known.
    @Volatile private var steps = 0
    private var hits = 0
    private var punch = 0f
    private var loud = 0f
    private var above = false
    val measuring get() = steps < 2000

    @Synchronized fun newSong() { steps = 0; hits = 0; punch = 0f; loud = 0f; above = false }
    @Synchronized fun measure(hit: Float, strength: Float, all: Float) {
        if (!measuring || all < 0.005f) return
        steps++
        punch += max(hit, 0f)
        loud += all
        if (strength > 0.5f && !above) hits++
        above = strength > 0.35f
    }

    /** Strong drums in a loud song, or hardly any drums. Null in between. */
    @Synchronized fun feel(): Mood? {
        if (steps < 1000 || loud == 0f) return null
        val drums = punch / loud
        val level = loud / steps
        return if ((drums > STRONG || hits * 3000 / steps > 100) && level > 0.12f) Mood.ENERGETIC else if (drums < SOFT || level < 0.07f) Mood.CALM else null
    }
    private const val STRONG = 0.05f
    private const val SOFT = 0.02f

    @Synchronized fun put(millis: Long, strength: Float, touch: Float) {
        val step = millis / STEP
        touches[(step % KEPT).toInt()] = touch
        times[(step % KEPT).toInt()] = step
        strengths[(step % KEPT).toInt()] = strength
    }

    @Synchronized fun clear() { times.fill(-1); asked = 0 }
    @Synchronized fun heard(millis: Long) { heard = millis; asked = SystemClock.elapsedRealtime() }

    /** The hardest low or mid hit heard since this was last asked, so that none is missed between two looks. */
    @Synchronized fun touched(): Float {
        if (asked == 0L) return 0f
        val step = (heard + SystemClock.elapsedRealtime() - asked) / STEP
        var most = 0f
        for (one in maxOf(felt + 1, step - 9)..step) {
            val at = (one % KEPT).toInt()
            if (at >= 0 && times[at] == one) most = max(most, touches[at])
        }
        felt = step
        return most
    }

    /** What is heard now while the song plays, from 0, no drum, to 1, a hard hit. */
    @Synchronized fun now(): Float {
        if (asked == 0L) return 0f
        val step = (heard + SystemClock.elapsedRealtime() - asked) / STEP
        val at = (step % KEPT).toInt()
        return if (at >= 0 && times[at] == step) strengths[at] else 0f
    }
}

/** The phone's sound output, which also listens to the lowest notes. The sound itself is not changed. */
@UnstableApi
class BeatSink(output: AudioSink) : ForwardingAudioSink(output) {
    private var rate = 0
    private var channels = 2
    private var last = C.TIME_UNSET
    private var low1 = 0f
    private var low2 = 0f
    private var energy = 0f
    private var inStep = 0
    private var usual = 0f
    private var peak = 0f
    private var allEnergy = 0f
    private var part = ShortArray(0)
    private var mid1 = 0f
    private var mid2 = 0f
    private var midEnergy = 0f
    private var midUsual = 0f
    private var midPeak = 0f

    override fun configure(config: AudioSink.AudioSinkConfig) {
        super.configure(config)
        val format = config.format
        rate = if (format.pcmEncoding == C.ENCODING_PCM_16BIT) format.sampleRate else 0
        channels = format.channelCount.coerceAtLeast(1)
    }

    override fun handleBuffer(sound: ByteBuffer, time: Long, count: Int): Boolean {
        if ((Beat.watched || Beat.measuring) && rate > 0 && time != last) listen(sound.duplicate().order(ByteOrder.nativeOrder()), time) // a full output is offered the same sound again
        last = time
        return super.handleBuffer(sound, time, count)
    }

    override fun getCurrentPositionUs(ended: Boolean): Long = super.getCurrentPositionUs(ended).also { if (it != AudioSink.CURRENT_POSITION_NOT_SET && Beat.watched) Beat.heard(it / 1000) }

    override fun flush() { super.flush(); forget() }
    override fun reset() { super.reset(); forget() }
    private fun forget() { last = C.TIME_UNSET; low1 = 0f; low2 = 0f; energy = 0f; mid1 = 0f; mid2 = 0f; midEnergy = 0f; inStep = 0; Beat.clear() }

    private fun listen(sound: ByteBuffer, time: Long) {
        val keep = (2 * PI * 110 / rate).toFloat() // below about 110 Hz: kick drums and bass
        val voice = (2 * PI * 250 / rate).toFloat() // the mids, about 250 to 2000 Hz: snares, claps and voices
        val top = (2 * PI * 2000 / rate).toFloat().coerceAtMost(1f)
        val stepFrames = rate / 50
        var frames = 0L
        val shorts = sound.asShortBuffer()
        val size = shorts.remaining() / channels * channels
        if (part.size < size) part = ShortArray(size)
        shorts.get(part, 0, size)
        val scale = 1 / (32768f * channels)
        var at = 0
        while (at < size) {
            var sum = 0
            for (channel in 0 until channels) sum += part[at++]
            val one = sum * scale
            allEnergy += one * one
            low1 += keep * (one - low1)
            low2 += keep * (low1 - low2)
            energy += low2 * low2
            mid1 += top * (one - mid1)
            mid2 += voice * (one - mid2)
            midEnergy += (mid1 - mid2) * (mid1 - mid2)
            frames++
            if (++inStep < stepFrames) continue
            val loud = sqrt(energy / inStep)
            // A held bass note becomes the usual level, so only what rises above it counts as a hit.
            val hit = loud - usual * 1.15f
            usual += (loud - usual) * 0.06f
            peak = max(max(peak * 0.997f, hit), 0.01f)
            val strength = (hit / peak).coerceIn(0f, 1f)
            val mids = sqrt(midEnergy / inStep)
            val midHit = mids - midUsual * 1.15f
            midUsual += (mids - midUsual) * 0.06f
            midPeak = max(max(midPeak * 0.997f, midHit), 0.01f)
            // The hand gets the harder of the two; a bass hit counts for more than an equal one in the mids.
            val touch = max(strength, (midHit / midPeak).coerceIn(0f, 1f) * 0.75f)
            Beat.put(time / 1000 + frames * 1000 / rate, strength, touch)
            midEnergy = 0f
            Beat.measure(hit, strength, sqrt(allEnergy / inStep))
            energy = 0f
            allEnergy = 0f
            inStep = 0
        }
    }
}

/** A soft light behind the full player. Only its transparency changes with the beat, which costs the phone very little. */
class GlowView(context: Context, attributes: AttributeSet) : View(context, attributes) {
    private val paint = Paint()
    var color = 0xFF3CCFBD.toInt()
        set(value) { if (field != value) { field = value; shade(); invalidate() } }

    override fun onSizeChanged(width: Int, height: Int, oldWidth: Int, oldHeight: Int) = shade()

    private fun shade() {
        if (width == 0) return
        val clear = color and 0xFFFFFF
        paint.shader = RadialGradient(width / 2f, height * 0.38f, height * 0.62f, intArrayOf(clear or (0xD0 shl 24), clear or (0x60 shl 24), clear), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
    }

    init { setLayerType(LAYER_TYPE_HARDWARE, null) } // drawn once, then only its transparency changes
    override fun hasOverlappingRendering() = false
    override fun onDraw(canvas: Canvas) = canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
}

/** The light in the mini player. It comes out of the bar where the song is now and spreads over the whole mini player, whose edge cuts it off. */
class MiniGlow(context: Context, attributes: AttributeSet) : View(context, attributes) {
    private val paint = Paint()
    var color = 0
        set(value) {
            if (field == value) return
            field = value
            val clear = value and 0xFFFFFF
            paint.shader = RadialGradient(0f, 0f, 1f, intArrayOf(clear or (0xE0 shl 24), clear or (0x78 shl 24), clear or (0x28 shl 24)), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP)
            invalidate()
        }
    var at = 0f // the place in the song, from 0 to 1
        set(value) { if (Math.abs(field - value) * width > 4 || width == 0) { field = value; invalidate() } }

    init { setLayerType(LAYER_TYPE_HARDWARE, null) } // drawn when the place moves; the beat changes only its transparency
    override fun hasOverlappingRendering() = false

    /** Takes the size its parent gets from the other views, and never makes the parent larger. */
    override fun onMeasure(width: Int, height: Int) {
        fun size(spec: Int) = if (MeasureSpec.getMode(spec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(spec) else 0
        setMeasuredDimension(size(width), size(height))
    }

    override fun onDraw(canvas: Canvas) {
        if (color == 0) return
        val wide = width * 0.7f
        val high = height * 1.25f
        canvas.translate(width * at, height.toFloat())
        canvas.scale(wide, high)
        canvas.drawRect(-width / wide, -height / high, width / wide, 0f, paint)
    }
}

/** The mini player's bar. Its played part is a wave that gets brighter with the beat. */
class ShineBar(context: Context, attributes: AttributeSet) : View(context, attributes) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val accent = context.accent()
    private val dp = resources.displayMetrics.density
    val wave = Wave(this, 20 * dp, 1.75f * dp, 2.5f * dp)
    init { paint.color = accent and 0xFFFFFF or (50 shl 24) }

    var played = 0f
        set(value) { if (field != value) { field = value; invalidate() } }
    var shine = 0f
        set(value) { if (field != value) { field = value; invalidate() } }

    override fun onDraw(canvas: Canvas) {
        val end = width * played
        val middle = height - 4 * dp
        canvas.drawRect(end, middle - 1.25f * dp, width.toFloat(), middle + 1.25f * dp, paint)
        wave.paint.color = mix(accent, shine * 0.6f)
        wave.draw(canvas, 0f, end, middle)
    }

    private fun mix(color: Int, white: Float): Int {
        fun part(shift: Int) = ((color shr shift and 0xFF).let { it + (255 - it) * white }.toInt()) shl shift
        return (0xFF shl 24) or part(16) or part(8) or part(0)
    }
}

package local.musicplayer

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlin.concurrent.thread

/** A connection between two phones of a party that carries lines of text. */
interface Link {
    var patience: Int // milliseconds without a word until the other phone counts as gone
    fun say(words: String)
    /** Waits for the next line. Throws when the connection is over. */
    fun next(): String
    fun close()
    val closed: Boolean
}

/**
 * Where phones on mobile data meet: a phone company does not let one phone call another, so both call a server that passes the words on.
 * These are free public MQTT servers, meant for trying things out, with no promise that they stay. Any other MQTT server with TLS can be put here;
 * all phones need the same list. The server cannot read the words, as they are locked with a key made from the party's code.
 */
val RELAYS = listOf("broker.emqx.io" to 8883, "broker.hivemq.com" to 8883)

/** The name of a party on the servers, and the key to its words. Slow to work out, so that trying every code is a lot of work. */
class Room(code: String) {
    private val made = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(code.toCharArray(), "myuonly party 1".toByteArray(), 60_000, 384)).encoded
    private val key = SecretKeySpec(made, 0, 32, "AES")
    private val name = "myuonly/1/" + made.drop(32).joinToString("") { "%02x".format(it) }
    fun host() = "$name/host"
    fun guest(id: String) = "$name/$id"

    fun lock(words: String, topic: String): ByteArray {
        val start = ByteArray(12).also(random::nextBytes)
        return start + cipher(Cipher.ENCRYPT_MODE, start, topic).doFinal(words.toByteArray())
    }
    fun open(sent: ByteArray, topic: String): String? =
        if (sent.size < 28) null else runCatching { cipher(Cipher.DECRYPT_MODE, sent.copyOf(12), topic).doFinal(sent, 12, sent.size - 12).decodeToString() }.getOrNull()
    private fun cipher(mode: Int, start: ByteArray, topic: String) = Cipher.getInstance("AES/GCM/NoPadding").apply { init(mode, key, GCMParameterSpec(128, start)); updateAAD(topic.toByteArray()) }

    companion object {
        private val random = SecureRandom()
        fun newId() = ByteArray(8).also(random::nextBytes).joinToString("") { "%02x".format(it) }
    }
}

/** One connection to a server, speaking the little of MQTT 3.1.1 that a party needs. */
class Relay(server: Pair<String, Int>, private val topic: String, private val heard: (ByteArray) -> Unit) {
    private val socket = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket() as SSLSocket
    private val input: DataInputStream
    private val out: BufferedOutputStream
    private val ready = CountDownLatch(1)
    @Volatile var closed = false
        private set

    init {
        try {
            socket.connect(InetSocketAddress(server.first, server.second), 6000)
            socket.soTimeout = 6000
            socket.tcpNoDelay = true
            // A plain socket does not check whose certificate it is unless asked.
            socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS"; serverNames = listOf(javax.net.ssl.SNIHostName(server.first)) }
            socket.startHandshake()
            if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(server.first, socket.session)) throw IOException("wrong server")
            input = DataInputStream(BufferedInputStream(socket.inputStream))
            out = BufferedOutputStream(socket.outputStream)
            send(0x10, text("MQTT") + byteArrayOf(4, 2, 0, 60) + text("myu" + Room.newId()))
            val (kind, answer) = receive()
            if (kind != 0x20 || answer.size < 2 || answer[1].toInt() != 0) throw IOException("the server refused")
            send(0x82, byteArrayOf(0, 1) + text(topic) + byteArrayOf(0))
        } catch (e: Throwable) { closed = true; runCatching { socket.close() }; throw e }
        socket.soTimeout = 50_000
        thread(name = "party relay") {
            try {
                while (true) {
                    val (kind, body) = receive()
                    if (kind == 0x90) ready.countDown()
                    if (kind and 0xF0 != 0x30 || body.size < 2) continue
                    val length = (body[0].toInt() and 255 shl 8) + (body[1].toInt() and 255)
                    if (kind and 6 == 0 && body.size >= 2 + length) heard(body.copyOfRange(2 + length, body.size))
                }
            } catch (e: Exception) { android.util.Log.i("MusicPlayer", "Relay closed: $e") } finally { close() }
        }
        thread(name = "party relay pulse") { runCatching { while (!closed) { Thread.sleep(20_000); send(0xC0, ByteArray(0)) } } }
        if (!ready.await(6, TimeUnit.SECONDS)) { close(); throw IOException("the server does not answer") }
    }

    private fun text(words: String) = words.toByteArray().let { byteArrayOf((it.size shr 8).toByte(), it.size.toByte()) + it }

    private fun send(kind: Int, body: ByteArray) = synchronized(socket) {
        out.write(kind)
        var left = body.size
        do { out.write(left % 128 or if (left >= 128) 128 else 0); left /= 128 } while (left > 0)
        out.write(body)
        out.flush()
    }

    private fun receive(): Pair<Int, ByteArray> {
        val kind = input.readUnsignedByte()
        var size = 0
        var shift = 0
        do { val part = input.readUnsignedByte(); size += part and 127 shl shift; shift += 7 } while (part >= 128 && shift < 28)
        if (size > 100_000) throw IOException("too long")
        return kind to ByteArray(size).also(input::readFully)
    }

    fun publish(to: String, sent: ByteArray) = send(0x30, text(to) + sent)
    fun close() { closed = true; runCatching { socket.close() } }
}

/** A line to one phone through a server. Every message has a number, so that a repeated one is not taken twice. */
class RelayLine(private val room: Room, private val to: String, private val id: String, private val relay: () -> Relay, private val gone: () -> Unit = {}) : Link {
    private val arrived = LinkedBlockingQueue<String>(200)
    private val said = java.util.concurrent.atomic.AtomicLong()
    private var last = 0L
    @Volatile override var closed = false
        private set
    override var patience = 15_000

    override fun say(words: String) {
        if (closed || relay().closed) throw IOException("closed")
        synchronized(said) { relay().publish(to, room.lock(JSONObject().put("id", id).put("n", said.incrementAndGet()).put("w", words).toString(), to)) }
    }
    fun take(number: Long, words: String) { synchronized(arrived) { if (number > last) { last = number; arrived.offer(words) } } }
    override fun next(): String {
        val words = if (closed) null else arrived.poll(patience.toLong(), TimeUnit.MILLISECONDS)
        if (words.isNullOrEmpty()) throw IOException(if (closed) "closed" else "no answer")
        return words
    }
    override fun close() { if (!closed) { closed = true; arrived.offer(""); gone() } }
}

/** The main phone's place on one server. It connects again whenever the connection breaks. */
class RelayDoor(private val server: Pair<String, Int>, private val room: Room, private val changed: () -> Unit, private val entered: (Link) -> Unit) {
    @Volatile private var over = false
    @Volatile private var relay: Relay? = null
    private val lines = ConcurrentHashMap<String, RelayLine>()
    val open get() = relay?.closed == false

    init {
        thread(name = "party relay door") {
            var pause = 1000L
            while (!over) {
                runCatching { Relay(server, room.host(), ::hear) }.onSuccess { relay = it; pause = 1000; changed(); while (!over && !it.closed) Thread.sleep(500) }
                    .onFailure { android.util.Log.i("MusicPlayer", "No relay at ${server.first}: $it") }
                lines.values.forEach { it.close() }
                changed()
                if (!over) Thread.sleep(pause)
                pause = (pause * 2).coerceAtMost(30_000)
            }
            relay?.close()
        }
    }

    private fun hear(sent: ByteArray) {
        val words = room.open(sent, room.host())?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return
        val id = words.optString("id")
        val said = words.optString("w")
        if (!id.matches(Regex("[0-9a-f]{16}"))) return
        val line = lines[id] ?: run {
            if (lines.size >= 30 || runCatching { JSONObject(said).optString("t") }.getOrNull() != "join") return
            RelayLine(room, room.guest(id), "host", { relay ?: throw IOException("closed") }) { lines.remove(id) }.also { lines[id] = it; entered(it) }
        }
        line.take(words.optLong("n"), said)
    }

    /** The last words to the guests get a moment to leave. */
    fun close() { thread { Thread.sleep(1500); over = true } }
}

/** A guest's line to the main phone through a server. */
fun callThrough(server: Pair<String, Int>, room: Room): Pair<Relay, RelayLine> {
    val id = Room.newId()
    lateinit var relay: Relay
    val line = RelayLine(room, room.host(), id, { relay })
    relay = Relay(server, room.guest(id)) { sent -> room.open(sent, room.guest(id))?.let { runCatching { JSONObject(it) }.getOrNull() }?.let { line.take(it.optLong("n"), it.optString("w")) } }
    return relay to line
}

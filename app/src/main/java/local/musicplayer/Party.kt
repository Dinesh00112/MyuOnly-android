package local.musicplayer

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/**
 * Party mode: up to ten phones join one main phone and play the same songs at the same moment.
 *
 * Phones on the same Wi-Fi or hotspot talk directly, and others, such as those on mobile data, through a server (PartyRelay).
 * The main phone only says which song plays and where it is; every phone gets the sound itself. Messages are lines of JSON.
 * PartySync makes the player follow. Everything public here is used from the main thread, unless it says otherwise.
 */
object Party {
    enum class Role { NONE, HOST, JOINING, GUEST }

    const val MOST = 10
    private const val PORT = 47655
    private const val VERSION = 1
    private const val WRONG = "This code is not right"
    private const val ENDED = "The party has ended"

    var role = Role.NONE
        private set
    @Volatile var code = ""
        private set
    var hostName = ""
        private set
    /** The names of the phones that joined. */
    var people = listOf<String>()
        private set
    /** The guest lost the main phone for a moment, and is trying to reach it again. */
    var lost = false
        private set
    /** For any thread: whether this phone is in a party. */
    @Volatile var isOn = false
        private set
    val isHost get() = role == Role.HOST
    val isGuest get() = role == Role.GUEST

    var changed: (() -> Unit)? = null // the screen
    var problem: ((String) -> Unit)? = null // the screen, for a message to the person
    var roleChanged: (() -> Unit)? = null // the player
    var heard: ((JSONObject) -> Unit)? = null // the player: what the main phone plays

    /** What the party is doing, in a few words, or nothing. */
    fun words() = when (role) {
        Role.NONE -> ""
        Role.HOST -> if (people.isEmpty()) "Your party, code $code" else if (people.size == 1) "Your party, 1 phone joined" else "Your party, ${people.size} phones joined"
        Role.JOINING -> "Joining the party…"
        Role.GUEST -> if (lost) "Looking for $hostName…" else "At the party of $hostName"
    }

    private val screen = Handler(Looper.getMainLooper())
    private val me = UUID.randomUUID().toString()
    @Volatile private var turn = 0 // goes up when a party starts or ends, so that threads of an older one stop
    private lateinit var app: Context
    private var door: ServerSocket? = null
    private var bell: DatagramSocket? = null
    private val guests = CopyOnWriteArrayList<Guest>()
    private var relays = listOf<RelayDoor>()
    @Volatile private var line: Link? = null // from a guest to the main phone
    private var lastSaid: JSONObject? = null

    private fun become(next: Role) {
        role = next
        isOn = next != Role.NONE
        keepAwake(next != Role.NONE)
        roleChanged?.invoke()
        changed?.invoke()
    }

    /** Ends or leaves the party. [why] is shown to the person. */
    fun end(why: String? = null) {
        if (role == Role.NONE) return
        turn++
        for (guest in guests) guest.leave(JSONObject().put("t", "end"))
        guests.clear()
        val open = listOfNotNull(door, bell)
        val last = line
        door = null; bell = null; line = null
        relays.forEach { it.close() }
        relays = emptyList()
        thread { open.forEach { runCatching { it.close() } }; runCatching { last?.say("{\"t\":\"bye\"}") }; last?.close() }
        people = emptyList()
        lastSaid = null
        lost = false
        become(Role.NONE)
        if (why != null) problem?.invoke(why)
    }

    // The main phone

    private class Guest(val line: Link) {
        var list = -1 // which list of songs it was told
        @Volatile var name = ""
        @Volatile var id = ""
        private val writer = Executors.newSingleThreadExecutor() // one each, so a phone with a bad connection does not hold up the others
        fun say(words: () -> JSONObject) { runCatching { writer.execute { runCatching { line.say(words().toString()) }.onFailure { close() } } } }
        fun leave(words: JSONObject) { say { words }; runCatching { writer.execute { close() }; writer.shutdown() } }
        fun close() { line.close(); writer.shutdown() }
    }

    fun host(context: Context) {
        if (role != Role.NONE) return
        app = context.applicationContext
        val now = ++turn
        val opened = runCatching {
            // Another app may have the usual port. The QR code and the answer to a typed code both say which one it is.
            val door = try { listen(PORT) } catch (e: IOException) { listen(0) }
            door to runCatching { DatagramSocket(null).apply { reuseAddress = true; bind(InetSocketAddress(PORT)) } }.getOrNull()
        }.getOrElse { problem?.invoke("Could not start the party: ${it.message}"); return }
        door = opened.first
        bell = opened.second
        code = "%06d".format(java.util.Locale.ROOT, SecureRandom().nextInt(1_000_000))
        wrong.clear()
        become(Role.HOST)
        val room = code
        thread(name = "party relays") {
            val made = Room(room)
            screen.post { if (now == turn) relays = RELAYS.map { RelayDoor(it, made, { screen.post { if (now == turn) changed?.invoke() } }) { line -> receive(line, null, now) } } }
        }
        thread(name = "party door") { while (now == turn) { val socket = runCatching { opened.first.accept() }.getOrNull() ?: break; receive(socket, now) } }
        opened.second?.let { thread(name = "party bell") { answer(it, opened.first.localPort, now) } }
    }

    private fun listen(port: Int) = ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(port), 20) }

    /** Tells every guest what plays. */
    fun tell(words: JSONObject) {
        lastSaid = words
        val short by lazy { JSONObject(words.toString()).apply { remove("songs") } }
        for (guest in guests) tell(guest, words) { short }
    }

    /** The songs are most of the words, so they are said only when they change. */
    private fun tell(guest: Guest, words: JSONObject, short: () -> JSONObject) {
        val said = if (guest.list == words.getInt("list")) short() else words
        guest.list = words.getInt("list")
        guest.say { said }
    }

    private fun tellPeople() {
        people = guests.map { it.name }
        val words = JSONObject().put("t", "people").put("names", JSONArray(people))
        for (guest in guests) guest.say { words }
        changed?.invoke()
    }

    // A code has a million possibilities. A phone that gets five different ones wrong has to wait a minute, so it cannot try them all.
    private val wrong = HashMap<String, MutableMap<String, Long>>()
    private enum class Answer { YES, NO, WAIT }
    private fun check(from: InetAddress, tried: String): Answer = synchronized(wrong) {
        val now = SystemClock.elapsedRealtime()
        val before = wrong.getOrPut(from.hostAddress.orEmpty()) { HashMap() }
        before.values.removeAll { now - it > 60_000 }
        if (before.size >= 5) return Answer.WAIT
        if (tried == code) return Answer.YES
        before[tried.take(12)] = now
        return Answer.NO
    }

    private val arriving = java.util.concurrent.atomic.AtomicInteger()

    private fun receive(socket: Socket, now: Int) {
        // Only phones on the same network, and never many strangers at once.
        if (!isNear(socket.inetAddress)) { runCatching { socket.close() }; return }
        receive(runCatching { Wire(socket) }.getOrElse { return }, socket.inetAddress, now)
    }

    /** [from] is null for a phone that came through a server. It knew the code, or its words could not be read. */
    private fun receive(line: Link, from: InetAddress?, now: Int) {
        if (arriving.incrementAndGet() > 20) { arriving.decrementAndGet(); return line.close() }
        thread(name = "party guest") {
            val one = Guest(line)
            var waiting = true
            try {
                line.patience = 5_000
                val hello = JSONObject(line.next())
                fun refuse(why: String) = one.leave(JSONObject().put("t", "no").put("why", why))
                if (hello.optString("t") != "join") return@thread one.close()
                if (hello.optInt("v") != VERSION) return@thread refuse("version")
                if (from != null) when (check(from, hello.optString("code"))) { Answer.NO -> return@thread refuse("code"); Answer.WAIT -> return@thread refuse("wait"); Answer.YES -> {} }
                one.name = hello.optString("name").clean(40).ifEmpty { "A phone" }
                one.id = hello.optString("id").take(40)
                val entered = java.util.concurrent.FutureTask {
                    if (now != turn) return@FutureTask false
                    guests.filter { it.id == one.id }.forEach { it.close(); guests.remove(it) } // the same phone, back after losing the connection
                    if (guests.size >= MOST) return@FutureTask false
                    guests += one
                    one.say { JSONObject().put("t", "in").put("host", myName()) }
                    lastSaid?.let { words -> tell(one, words) { words } }
                    tellPeople()
                    roleChanged?.invoke()
                    true
                }
                screen.post(entered)
                if (!entered.get()) return@thread refuse("full")
                arriving.decrementAndGet()
                waiting = false
                line.patience = 15_000 // guests ask for the time every few seconds
                while (now == turn) {
                    val words = JSONObject(line.next())
                    val came = clock()
                    if (words.optString("t") == "time") one.say { JSONObject().put("t", "time").put("asked", words.getDouble("asked")).put("came", came).put("went", clock()) }
                    if (words.optString("t") == "songs") screen.post { one.list = -1 } // it missed them
                    if (words.optString("t") == "bye") break
                }
            } catch (e: Exception) {
                Log.i("MusicPlayer", "A guest left: $e")
            } finally {
                if (waiting) arriving.decrementAndGet()
                if (one in guests) { one.close(); screen.post { if (now == turn && guests.remove(one)) tellPeople() } }
            }
        }
    }

    /** Answers phones that look for the party with a typed code. */
    private fun answer(bell: DatagramSocket, port: Int, now: Int) {
        val packet = DatagramPacket(ByteArray(200), 200)
        while (now == turn) try {
            packet.length = 200
            bell.receive(packet)
            val tried = JSONObject(String(packet.data, 0, packet.length)).getString("myuonly")
            if (!isNear(packet.address) || check(packet.address, tried) != Answer.YES) continue
            val reply = JSONObject().put("myuonly port", port).toString().toByteArray()
            bell.send(DatagramPacket(reply, reply.size, packet.address, packet.port))
        } catch (e: org.json.JSONException) { // not a phone of ours
        } catch (e: IOException) { if (bell.isClosed) return }
    }

    /** Whether phones that are elsewhere, or on mobile data, can join now. */
    val isOnline get() = relays.any { it.open }

    /** What the QR code says, or null while nobody could reach this phone. */
    fun invitation(): String? {
        val places = places()
        if (places.isEmpty() && !isOnline) return null
        return "myuonly://join?c=$code&p=${door?.localPort ?: return null}&a=${places.joinToString(",")}"
    }

    private fun near() = runCatching { NetworkInterface.getNetworkInterfaces().toList() }.getOrDefault(emptyList())
        .filter { net -> runCatching { net.isUp && !net.isLoopback && !net.isPointToPoint }.getOrDefault(false) && MOBILE.none { net.name.contains(it) } }
        .flatMap { it.interfaceAddresses }.filter { it.address is Inet4Address && it.address.isSiteLocalAddress }
    private fun places() = near().map { it.address.hostAddress.orEmpty() }.distinct()
    private val MOBILE = listOf("rmnet", "ccmni", "pdp", "tun", "ppp", "dummy", "clat", "wwan")
    private fun isNear(address: InetAddress) = address.isSiteLocalAddress || address.isLinkLocalAddress || address.isLoopbackAddress

    // A guest

    class Invitation(val code: String, val port: Int, val places: List<String>)

    /** Reads a QR code. Only addresses on a home network or hotspot count (there are none when the main phone is on mobile data), so a stray code cannot send the phone elsewhere. */
    fun read(text: String?): Invitation? = runCatching {
        val link = Uri.parse(text!!.trim())
        if (link.scheme != "myuonly" || link.host != "join") return null
        val places = link.getQueryParameter("a").orEmpty().split(",").filter { it.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}")) && InetAddress.getByName(it).isSiteLocalAddress }.take(4)
        Invitation(link.getQueryParameter("c")!!.also { require(it.matches(Regex("\\d{6}"))) }, link.getQueryParameter("p")!!.toInt().also { require(it in 1..65535) }, places)
    }.getOrNull()

    /** Joins with a typed [code], or with a QR code, which also says where the main phone is. */
    fun join(context: Context, code: String, from: Invitation? = null) {
        if (role != Role.NONE) return
        app = context.applicationContext
        val now = ++turn
        this.code = code
        hostName = ""
        clocks.clear()
        become(Role.JOINING)
        thread(name = "party") {
            var known = from?.let { one -> one.places.map { it to one.port } }.orEmpty()
            var joined = false
            var since = SystemClock.elapsedRealtime()
            var why = "No party with this code was found. Check the code, and that both phones have internet or are on the same Wi-Fi."
            val room = lazy { Room(code) }
            while (now == turn) {
                // The same Wi-Fi first, which is quicker and more exact, then the servers.
                var entered = false
                for (call in calls(known, code, room, now)) {
                    if (now != turn) return@thread
                    val (line, hangUp) = call
                    val refused = try {
                        talk(line, code, now) { joined = true; entered = true }
                    } catch (e: Exception) { Log.i("MusicPlayer", "The party's connection broke: $e"); null } finally { line.close(); hangUp() }
                    if (refused != null) { screen.post { if (now == turn) end(if (joined && refused == WRONG) ENDED else refused) }; return@thread }
                    if (entered) { since = SystemClock.elapsedRealtime(); break }
                }
                if (now != turn) return@thread
                if (joined) screen.post { if (now == turn && !lost) { lost = true; changed?.invoke() } }
                if (joined) why = "The connection to the party was lost"
                if (!joined || SystemClock.elapsedRealtime() - since > 60_000) break
                Thread.sleep(1500)
                known = emptyList() // the main phone may have a new address
            }
            screen.post { if (now == turn) end(why) }
        }
    }

    /** The connections to try, one after the other, each made only when the one before did not work. With each comes how to end it. */
    private fun calls(known: List<Pair<String, Int>>, code: String, room: Lazy<Room>, now: Int): Sequence<Pair<Link, () -> Unit>> = sequence {
        val here = near()
        val places = if (here.isEmpty()) emptyList() else known.filter { (place, _) -> here.any { isOn(it, InetAddress.getByName(place)) } }.ifEmpty { find(code, now) }
        for ((place, port) in places) connect(place, port)?.let { socket -> runCatching { Wire(socket) }.getOrNull()?.let { yield(it to {}) } }
        for (server in RELAYS) {
            if (now != turn) return@sequence
            val (relay, line) = runCatching { callThrough(server, room.value) }.onFailure { Log.i("MusicPlayer", "No relay at ${server.first}: $it") }.getOrNull() ?: continue
            yield(line to { relay.close() })
        }
    }

    private fun isOn(net: java.net.InterfaceAddress, other: InetAddress): Boolean {
        val shift = 32 - net.networkPrefixLength
        fun number(address: InetAddress) = java.nio.ByteBuffer.wrap(address.address).int
        return shift >= 32 || number(net.address) shr shift == number(other) shr shift
    }

    /** Follows the party until the connection breaks. Returns why the main phone ended it, if it did. */
    private fun talk(line: Link, code: String, now: Int, entered: () -> Unit): String? {
        this.line = line
        if (now != turn) return null
        line.patience = 5_000
        var list = -1
        fun say(words: JSONObject) = line.say(words.toString())
        say(JSONObject().put("t", "join").put("v", VERSION).put("code", code).put("name", myName()).put("id", me))
        while (true) {
            val words = JSONObject(line.next())
            val now2 = clock()
            when (words.optString("t")) {
                "no" -> return when (words.optString("why")) {
                    "full" -> "This party is full. $MOST phones can join."
                    "version" -> "The two phones have different versions of μOnly. Update both."
                    "wait" -> "Too many wrong codes. Try again in a minute."
                    else -> WRONG
                }
                "end" -> return ENDED
                "in" -> {
                    entered()
                    line.patience = if (line is Wire) 8_000 else 15_000
                    val name = words.optString("host").clean(40).ifEmpty { "the main phone" }
                    screen.post { if (now == turn) { hostName = name; lost = false; if (role == Role.GUEST) changed?.invoke() else become(Role.GUEST) } }
                    // Asks for the main phone's time, quickly at first and then now and then.
                    thread(name = "party clock") {
                        var asked = 0
                        runCatching { while (now == turn && !line.closed) { say(JSONObject().put("t", "time").put("asked", clock())); Thread.sleep(if (asked++ < 12) 150 else if (line is Wire) 2000 else 4000) } }
                    }
                }
                "time" -> synchronized(clocks) {
                    val asked = words.getDouble("asked")
                    val came = words.getDouble("came")
                    val went = words.getDouble("went")
                    clocks.addLast(((now2 - asked) - (went - came)) to ((came - asked) + (went - now2)) / 2)
                    while (clocks.size > 20) clocks.removeFirst()
                }
                "people" -> words.getJSONArray("names").let { all -> (0 until minOf(all.length(), MOST)).map { all.getString(it).clean(40) } }.let { names -> screen.post { if (now == turn) { people = names; changed?.invoke() } } }
                "play" -> if (words.has("songs")) list = words.optInt("list") else if (words.optInt("list") != list) { say(JSONObject().put("t", "songs")); continue }
            }
            when (words.optString("t")) {
                "play" -> screen.post { if (now == turn) heard?.invoke(words) }
            }
        }
    }

    // How far the main phone's clock is ahead of this one's, with how long the question took. The quickest answer is the most exact.
    private val clocks = ArrayDeque<Pair<Double, Double>>()
    private fun clock() = SystemClock.elapsedRealtimeNanos() / 1e6
    val myNow get() = clock()
    /** The main phone's clock in milliseconds, or null while it is not known well enough. */
    val hostNow: Double? get() = synchronized(clocks) { if (clocks.size < 4) null else clock() + clocks.minBy { it.first }.second }

    /** The phone's Wi-Fi first, as Android sends everything over mobile data when a hotspot has no internet. Then whatever Android picks. */
    private fun ways(): List<Network?> {
        val networks = app.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION") val wifi = networks.allNetworks.filter { one -> networks.getNetworkCapabilities(one)?.let { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } == true }
        return wifi + null
    }

    private fun connect(place: String, port: Int): Socket? {
        for (way in ways()) {
            val socket = runCatching { way?.socketFactory?.createSocket() ?: Socket() }.getOrNull() ?: continue
            if (runCatching { socket.connect(InetSocketAddress(place, port), 2500) }.isSuccess) return socket
            runCatching { socket.close() }
        }
        return null
    }

    /** Calls out on the network for the main phone with this code. */
    private fun find(code: String, now: Int): List<Pair<String, Int>> {
        val words = JSONObject().put("myuonly", code).toString().toByteArray()
        val sockets = ways().mapNotNull { way -> runCatching { DatagramSocket().apply { broadcast = true; soTimeout = 150; way?.bindSocket(this) } }.getOrNull() }
        try {
            fun call(to: InetAddress) { for (socket in sockets) runCatching { socket.send(DatagramPacket(words, words.size, to, PORT)) } }
            for (round in 0 until 5) {
                if (now != turn) return emptyList()
                call(InetAddress.getByName("255.255.255.255"))
                for (net in near()) {
                    net.broadcast?.let(::call)
                    // Some routers do not pass on calls to everyone, so then each address is asked.
                    if (round == 1 || round == 3) net.address.address.let { mine -> for (last in 1..254) call(InetAddress.getByAddress(byteArrayOf(mine[0], mine[1], mine[2], last.toByte()))) }
                }
                val until = SystemClock.elapsedRealtime() + 1000
                while (SystemClock.elapsedRealtime() < until) for (socket in sockets) try {
                    val packet = DatagramPacket(ByteArray(200), 200)
                    socket.receive(packet)
                    val port = JSONObject(String(packet.data, 0, packet.length)).getInt("myuonly port")
                    if (isNear(packet.address) && port in 1..65535) return listOf(packet.address.hostAddress.orEmpty() to port)
                } catch (e: SocketTimeoutException) { // nobody answered yet
                } catch (e: IOException) { SystemClock.sleep(50)
                } catch (e: org.json.JSONException) { // not ours
                }
            }
            return emptyList()
        } finally { sockets.forEach { it.close() } }
    }

    private fun myName() = (Settings.Global.getString(app.contentResolver, "device_name") ?: Build.MODEL).clean(40)
    private fun String.clean(most: Int) = filter { !it.isISOControl() }.trim().take(most)

    // While the music is paused the player lets the phone sleep, and it would then miss that the music goes on.
    private var locks = listOf<Pair<() -> Unit, () -> Unit>>()
    @SuppressLint("WakelockTimeout") // PartySync ends a party that plays nothing
    private fun keepAwake(on: Boolean) {
        if (on == locks.isNotEmpty()) return
        if (!on) { locks.forEach { runCatching { it.second() } }; locks = emptyList(); return }
        val wake = app.getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "myuonly:party")
        val wifi = app.getSystemService(WifiManager::class.java)
        @Suppress("DEPRECATION") val fast = wifi.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "myuonly:party")
        val calls = wifi.createMulticastLock("myuonly:party") // to hear phones that call out for the party
        locks = listOf<Pair<() -> Unit, () -> Unit>>({ wake.acquire() } to { wake.release() }, { fast.acquire() } to { fast.release() }, { calls.acquire() } to { calls.release() })
        locks.forEach { runCatching { it.first() } }
    }

    /** A direct line. It reads lines of a sensible length, so that nobody can fill the memory. */
    private class Wire(private val socket: Socket) : Link {
        private val from = BufferedInputStream(socket.getInputStream())
        private val out = socket.getOutputStream()
        init { socket.tcpNoDelay = true }
        override var patience = 5_000
            set(value) { field = value; socket.soTimeout = value }
        override val closed get() = socket.isClosed
        override fun close() { runCatching { socket.close() } }
        override fun say(words: String) = synchronized(out) { out.write((words + "\n").toByteArray()); out.flush() }
        override fun next(): String {
            val line = ByteArrayOutputStream()
            while (true) {
                val one = from.read()
                if (one < 0) throw IOException("closed")
                if (one == '\n'.code) return line.toString("UTF-8")
                if (line.size() >= 64 * 1024) throw IOException("too long")
                line.write(one)
            }
        }
    }
}

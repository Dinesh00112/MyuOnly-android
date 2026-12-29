package local.musicplayer

import android.accounts.Account
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * The optional backup in the person's own Google Drive, in the hidden folder that Drive keeps for each app. The app can see nothing else there.
 * Google knows the app by its name and signing key, so there is no key or secret in the code. Everything works without signing in.
 * Used from the main thread. The network runs in its own thread.
 */
object DriveBackup {
    private const val FILE = "muonly-backup.json.gz"
    private const val API = "https://www.googleapis.com/drive/v3"
    private const val UPLOAD = "https://www.googleapis.com/upload/drive/v3/files"
    private const val EVERY = 3 * 3600_000L
    private val SCOPES = listOf(Scope("https://www.googleapis.com/auth/drive.appdata"))
    private val worker = Executors.newSingleThreadExecutor()
    private val screen = Handler(Looper.getMainLooper())

    private lateinit var app: Context
    // Apart from the other settings, so that a phone set up from Android's own backup does not believe it is signed in.
    private val prefs by lazy { app.getSharedPreferences("drive", Context.MODE_PRIVATE) }
    fun open(context: Context) { app = context.applicationContext }

    val isOn get() = prefs.getBoolean("on", false)
    val account get() = prefs.getString("account", null).orEmpty()
    val last get() = prefs.getLong("at", 0)
    var busy = false
        private set
    /** Why the last backup failed, or null. */
    var problem: String?
        get() = prefs.getString("problem", null)
        private set(words) = prefs.edit().putString("problem", words).apply()
    /** Called when any of the above changed. */
    var changed: () -> Unit = {}

    private class Refused(val code: Int, val about: String) : IOException("Google Drive answered $code: $about")

    /** Asks Google for access. [ask] shows Google's own screen, whose answer goes to [answered]. */
    fun signIn(context: Context, ask: (PendingIntent) -> Unit, done: (failure: String?) -> Unit) {
        if (busy) return
        start()
        val request = AuthorizationRequest.builder().setRequestedScopes(SCOPES).setPrompt(AuthorizationRequest.Prompt.SELECT_ACCOUNT).build()
        Identity.getAuthorizationClient(context).authorize(request)
            .addOnSuccessListener { if (it.hasResolution()) { finish(); ask(it.pendingIntent!!) } else accepted(it, done) }
            .addOnFailureListener { finish(); done(words(it)) }
    }

    /** The answer of Google's screen. */
    fun answered(context: Context, data: Intent?, done: (failure: String?) -> Unit) {
        val result = try { Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data) } catch (e: ApiException) {
            return done(if (e.statusCode == CommonStatusCodes.CANCELED) "" else words(e))
        }
        start()
        accepted(result, done)
    }

    private fun accepted(result: AuthorizationResult, done: (failure: String?) -> Unit) {
        val token = result.accessToken
        // Google's screen lets people sign in and still say no to the folder.
        if (token == null || SCOPES[0].scopeUri !in result.grantedScopes) { finish(); return done("The backup needs access to its own folder in Drive. Please allow it.") }
        run(token, first = true) { failure ->
            if (failure == null) prefs.edit().putBoolean("on", true).apply()
            changed()
            done(failure)
        }
    }

    /** Backs up when signed in and the last time is some hours ago, or at once with [now]. */
    fun sync(context: Context, now: Boolean = false, done: (failure: String?) -> Unit = {}) {
        if (!isOn || busy || !now && System.currentTimeMillis() - last < EVERY) return
        token(context, { problem = it; finish(); done(it) }) { token -> run(token, first = false, done = done) }
    }

    /** Signs out on this phone. With [delete] the backup in Drive goes too, and nothing changes here when that fails. */
    fun signOut(context: Context, delete: Boolean, done: (failure: String?) -> Unit) {
        if (busy) return
        fun leave() { prefs.edit().clear().putLong("later", System.currentTimeMillis()).apply(); finish(); done(null) }
        if (!delete) return leave()
        token(context, { finish(); done(it) }) { token ->
            work({ for (one in find(token)) ask(Request.Builder().url("$API/files/${one.getString("id")}").delete(), token) }) { failure -> if (failure == null) leave() else { finish(); done(words(failure)) } }
        }
    }

    /** Access without a screen, which Google gives once the person has agreed. */
    private fun token(context: Context, failed: (String) -> Unit, run: (String) -> Unit) {
        start()
        val request = AuthorizationRequest.builder().setRequestedScopes(SCOPES).apply { if (account.isNotEmpty()) setAccount(Account(account, "com.google")) }.build()
        Identity.getAuthorizationClient(context.applicationContext).authorize(request)
            .addOnSuccessListener { val token = it.accessToken; if (it.hasResolution() || token == null) failed("Google wants you to sign in again.") else run(token) }
            .addOnFailureListener { failed(words(it)) }
    }

    /** Fetches what another phone, or this one before a reset, left there, adds it to what is here, and saves everything. */
    private fun run(token: String, first: Boolean, done: (failure: String?) -> Unit) {
        val seen = if (first) null else prefs.getString("mark", null)
        var who = account
        var mark = ""
        work({
            if (first) who = JSONObject(ask(Request.Builder().url("$API/about?fields=user(emailAddress)"), token).decodeToString()).optJSONObject("user")?.optString("emailAddress").orEmpty()
            val there = find(token).firstOrNull()
            val markThere = there?.optString("md5Checksum")
            if (there != null && markThere != seen) {
                val text = GZIPInputStream(ask(Request.Builder().url("$API/files/${there.getString("id")}?alt=media"), token).inputStream()).use { it.readBytes().decodeToString() }
                onScreen { Store.restore(text) }
            }
            val text = onScreen { Store.backup() }
            val data = ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(text.toByteArray()) } }.toByteArray()
            mark = MessageDigest.getInstance("MD5").digest(data).joinToString("") { "%02x".format(it) }
            if (mark != markThere) {
                val body = data.toRequestBody("application/gzip".toMediaType())
                if (there != null) ask(Request.Builder().url("$UPLOAD/${there.getString("id")}?uploadType=media").patch(body), token)
                else {
                    val about = JSONObject().put("name", FILE).put("parents", JSONArray().put("appDataFolder")).toString().toRequestBody("application/json; charset=utf-8".toMediaType())
                    val both: RequestBody = MultipartBody.Builder().setType("multipart/related".toMediaType()).addPart(about).addPart(body).build()
                    ask(Request.Builder().url("$UPLOAD?uploadType=multipart").post(both), token)
                }
            }
        }) { failure ->
            // An access that Google no longer takes is forgotten, so the next try gets a new one.
            if (failure is Refused && failure.code == 401) Identity.getAuthorizationClient(app).clearToken(ClearTokenRequest.builder().setToken(token).build())
            if (failure == null) prefs.edit().putString("account", who).putString("mark", mark).putLong("at", System.currentTimeMillis()).remove("problem").apply()
            else { android.util.Log.w("MusicPlayer", "Drive backup failed", failure); if (!first) problem = words(failure) }
            finish()
            done(failure?.let(::words))
        }
    }

    private fun find(token: String): List<JSONObject> {
        val reply = JSONObject(ask(Request.Builder().url("$API/files?spaces=appDataFolder&orderBy=modifiedTime%20desc&fields=files(id,name,md5Checksum)"), token).decodeToString())
        val files = reply.optJSONArray("files") ?: return emptyList()
        return (0 until files.length()).map { files.getJSONObject(it) }.filter { it.optString("name") == FILE }
    }

    private fun ask(request: Request.Builder, token: String): ByteArray = YouTube.http.newCall(request.header("Authorization", "Bearer $token").build()).execute().use {
        val body = it.body?.bytes() ?: ByteArray(0)
        if (!it.isSuccessful) throw Refused(it.code, body.decodeToString().take(600))
        body
    }

    private fun <T> onScreen(run: () -> T): T = java.util.concurrent.FutureTask(run).also { screen.post(it) }.get()
    private fun work(run: () -> Unit, done: (Throwable?) -> Unit) = worker.execute { val failure = runCatching(run).exceptionOrNull(); screen.post { done(failure) } }
    private fun start() { busy = true; changed() }
    private fun finish() { busy = false; changed() }

    private fun words(e: Throwable): String = when {
        e is Refused && e.code == 401 -> "Google wants you to sign in again."
        e is Refused && "storageQuotaExceeded" in e.about -> "Your Google storage is full."
        e is Refused && e.code == 403 -> "Google Drive refused the backup. Please try again later."
        e is Refused -> "Google Drive has a problem. Please try again later."
        e is ApiException && e.statusCode == CommonStatusCodes.NETWORK_ERROR || e is IOException -> "Could not reach Google Drive. Check your internet."
        e is ApiException && e.statusCode in listOf(CommonStatusCodes.API_NOT_CONNECTED, 1, 2, 3, 9) -> "This phone has no working Google Play services, which sign-in needs."
        // Google Cloud has no Android client with this package name and signing key.
        e is ApiException && (e.statusCode == CommonStatusCodes.DEVELOPER_ERROR || "UNREGISTERED_ON_API_CONSOLE" in e.message.orEmpty()) -> "Google sign-in is not set up for this version of μOnly yet."
        e is ApiException -> "Google sign-in did not work (${e.statusCode}).".also { android.util.Log.w("MusicPlayer", "Sign-in failed", e) }
        else -> "The backup did not work. Please try again."
    }
}

/** What is only on this phone while there is no backup. Empty when there is nothing to lose yet. */
fun atRisk(liked: Int, playlists: Int, plays: Int): String {
    fun some(count: Int, one: String, many: String) = if (count == 0) null else if (count == 1) "1 $one" else "$count $many"
    val all = listOfNotNull(some(liked, "liked song", "liked songs"), some(playlists, "playlist", "playlists"), some(plays, "play", "plays"))
    return if (all.size < 2) all.joinToString() else all.dropLast(1).joinToString() + " and " + all.last()
}
fun atRisk() = atRisk(Store.liked.size, Store.playlists.size, Store.heard.values.sumOf { it.plays })

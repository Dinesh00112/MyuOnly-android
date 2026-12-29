package local.musicplayer

import android.app.DownloadManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * New versions of the app come from a folder in Google Drive that anyone with the link can read. Each release
 * adds the app and a file named version-<versionCode>.json:
 * {"versionCode": 14, "versionName": "1.13", "apk": "<the app's id in Drive>", "size": 0, "sha256": ""}
 * Android itself only accepts an update signed with the same key as the installed app.
 */
object Updates {
    private const val FOLDER = "https://drive.google.com/embeddedfolderview?id=1ZLRPat3V2oDbDC6TkWm8Ec2DvhNbr3dR"
    private const val BETWEEN = 30 * 60_000L
    const val NOTICE = 8 // Downloads uses 7

    class Release(val code: Long, val name: String, val apk: String, val size: Long, val sha256: String, val notes: String)

    var screen: MainActivity? = null // set while the app is in sight
    var working = false
        private set
    private var ready: Release? = null // downloaded and checked
    private var fetched = 0L // bytes of the download so far
    private var size = 0L // bytes it will be, or 0 while nothing is being fetched
    private var offered = false // "Later" holds until the app is opened afresh
    private var looked = 0L // kept only while the app runs, so every fresh start looks
    private val main = Handler(Looper.getMainLooper())

    fun installed(context: Context): Pair<Long, String> = context.packageManager.getPackageInfo(context.packageName, 0).let {
        @Suppress("DEPRECATION") val code = if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong()
        code to it.versionName.orEmpty()
    }

    /** The line under the version number. */
    fun words() = when {
        working && size > 0 -> "Downloading ${fetched * 100 / size}%"
        working -> "Checking for updates…"
        ready != null -> "Restart to update to ${ready!!.name}"
        else -> "Update μOnly"
    }

    private fun file(context: Context) = File(context.cacheDir, "update.apk")

    /** Looks by itself when the app is opened, and fetches what is new without saying anything until it is here. */
    fun look(context: Context) {
        val app = context.applicationContext
        ready?.let { if (!offered) offerRestart(it); return }
        if (working || looked != 0L && SystemClock.elapsedRealtime() - looked < BETWEEN) return
        work {
            val release = newest()
            looked = SystemClock.elapsedRealtime()
            if (release.code <= installed(app).first) { file(app).delete(); return@work {} }
            download(app, release)
            return@work { ready = release; offerRestart(release) }
        }
    }

    /** The person touched the version: looks now and says either way. It downloads only if they want it. */
    fun tap(context: MainActivity) {
        ready?.let { return offerRestart(it) }
        if (working) return context.say("Already on it…")
        val app = context.applicationContext
        work({ screen?.say("Could not check. Is the internet on?") }) {
            val release = newest()
            val now = installed(app)
            return@work {
                screen?.let { at ->
                    val dialog = MaterialAlertDialogBuilder(at)
                    if (release.code <= now.first) dialog.setMessage("μOnly is up to date.").setPositiveButton("Got it", null).show()
                    else dialog.setTitle("Update μOnly?")
                        .setMessage("Version ${release.name} is available. You have ${now.second}. It downloads while you keep listening." + if (release.notes.isEmpty()) "" else "\n\nWhat’s new:\n${release.notes}")
                        .setPositiveButton("Update") { _, _ -> fetch(app, release) }.setNegativeButton("Not now", null).show()
                }
                Unit
            }
        }
    }

    private fun fetch(app: Context, release: Release) {
        work({ screen?.say("The download failed. Please try again.") }) {
            download(app, release)
            return@work { ready = release; offerRestart(release) }
        }
    }

    private fun offerRestart(release: Release) {
        val at = screen ?: return
        offered = true
        MaterialAlertDialogBuilder(at).setTitle("Restart to apply version ${release.name}?")
            .setMessage("The new version is downloaded. μOnly closes to install it, and music stops. You can also do it later from Library, under About.")
            .setPositiveButton("Restart now") { _, _ -> install(at.applicationContext) }.setNegativeButton("Later", null).show()
    }

    /** Runs [job] away from the screen. What it returns is then run on the screen. */
    private fun work(failed: () -> Unit = {}, job: () -> (() -> Unit)) {
        working = true
        screen?.redraw()
        Thread {
            val after = runCatching(job).onFailure { Log.w("MusicPlayer", "Update", it) }.getOrNull()
            main.post { working = false; size = 0; if (after == null) failed() else after(); screen?.redraw() }
        }.start()
    }

    private fun open(address: String) = (URL(address).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15000
        readTimeout = 20000
        useCaches = false
        if (responseCode != 200) error("HTTP $responseCode")
    }

    private fun address(id: String): String {
        require(id.matches(Regex("[A-Za-z0-9_-]{10,}"))) { "Not a file in Drive" }
        return "https://drive.usercontent.google.com/download?id=$id&export=download&confirm=t"
    }

    private fun newest(): Release {
        // The folder's page names each file and its id. The version file with the highest number counts.
        val page = open(FOLDER).inputStream.bufferedReader().use { it.readText() }
        val newest = page.split("id=\"entry-").drop(1).mapNotNull { entry ->
            val number = Regex("flip-entry-title\">version-(\\d{1,9})\\.json<").find(entry)?.groupValues?.get(1)?.toInt() ?: return@mapNotNull null
            number to entry.substringBefore('"')
        }.maxByOrNull { it.first } ?: error("No version file in the folder")
        val json = JSONObject(open(address(newest.second)).inputStream.bufferedReader().use { it.readText() })
        return Release(json.getLong("versionCode"), json.getString("versionName").take(20), json.getString("apk"), json.getLong("size"), json.getString("sha256").lowercase(), json.optString("notes").take(600))
    }

    private fun download(app: Context, release: Release) {
        val to = file(app)
        fetched = 0
        size = release.size
        if (to.length() == release.size && sum(to) == release.sha256) return
        require(release.size in 1..200_000_000) { "The version file is wrong" }
        open(address(release.apk)).inputStream.use { from ->
            to.outputStream().use { out ->
                val part = ByteArray(65536)
                var all = 0L
                while (true) { val n = from.read(part); if (n < 0) break; all += n; require(all <= release.size) { "Larger than it should be" }; out.write(part, 0, n)
                    if (all * 100 / release.size != fetched * 100 / release.size) { fetched = all; main.post { screen?.redraw() } } }
            }
        }
        if (to.length() != release.size || sum(to) != release.sha256) { to.delete(); error("The file arrived damaged") }
    }

    private fun sum(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { from -> val part = ByteArray(65536); while (true) { val n = from.read(part); if (n < 0) break; digest.update(part, 0, n) } }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun install(app: Context) {
        runCatching {
            val installer = app.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            params.setAppPackageName(app.packageName)
            // Android 12 and later let an app update itself without asking again, once the person has let it install apps.
            if (Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            val id = installer.createSession(params)
            installer.openSession(id).use { session ->
                session.openWrite("app.apk", 0, file(app).length()).use { out -> file(app).inputStream().use { it.copyTo(out) }; session.fsync(out) }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
                app.getSharedPreferences("updates", 0).edit().putBoolean("installing", true).commit()
                session.commit(PendingIntent.getBroadcast(app, id, Intent(app, UpdateResult::class.java), flags).intentSender)
            }
        }.onFailure { Log.w("MusicPlayer", "Update", it); failed() }
    }

    /** The app is open again, so the notification about that has nothing left to say. */
    fun seen(context: Context) = context.getSystemService(NotificationManager::class.java).cancel(NOTICE)

    /** Installing did not work: the file is put among the downloads, for the person to install by hand. */
    fun failed() {
        val at = screen ?: return
        val app = at.applicationContext
        val name = "MyuOnly-${ready?.name ?: "update"}.apk"
        val saved = runCatching {
            if (Build.VERSION.SDK_INT >= 29) {
                val values = ContentValues().apply { put(MediaStore.Downloads.DISPLAY_NAME, name); put(MediaStore.Downloads.MIME_TYPE, "application/vnd.android.package-archive") }
                val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)!!
                app.contentResolver.openOutputStream(uri)!!.use { out -> file(app).inputStream().use { it.copyTo(out) } }
                uri to "Downloads"
            } else {
                val to = File(app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), name)
                file(app).copyTo(to, overwrite = true)
                null to to.parent!!
            }
        }.getOrNull() ?: return at.say("Installing failed, and the file could not be saved")
        val (uri, place) = saved
        val dialog = MaterialAlertDialogBuilder(at).setTitle("Installing failed")
            .setMessage("The new version is saved as $name in $place. Open it there and choose Install.")
            .setPositiveButton("Open Downloads") { _, _ -> runCatching { at.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)) }.onFailure { at.say("Open your file manager, then Downloads") } }
            .setNegativeButton("Close", null)
        if (uri != null) dialog.setNeutralButton("Open the file") { _, _ ->
            runCatching { at.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.onFailure { at.say("Open it from your file manager") }
        }
        dialog.show()
    }
}

/** What Android says about an installation this app asked for. */
class UpdateResult : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION") val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                runCatching { (Updates.screen ?: context).startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            PackageInstaller.STATUS_FAILURE_ABORTED -> {} // the person said no
            else -> { Log.w("MusicPlayer", "Update: ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}"); Updates.failed() }
        }
    }
}

/** Android closes an app to update it and does not let it open itself again, so a notification leads back. */
class Updated : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val prefs = context.getSharedPreferences("updates", 0)
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED || !prefs.getBoolean("installing", false)) return
        prefs.edit().remove("installing").apply()
        File(context.cacheDir, "update.apk").delete()
        val notices = context.getSystemService(NotificationManager::class.java)
        notices.createNotificationChannel(NotificationChannel("updates", "Updates", NotificationManager.IMPORTANCE_HIGH))
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName) ?: return
        // Android decides whether an app may open itself from here. Where it does not, the notification leads back.
        runCatching { context.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        runCatching {
            notices.notify(Updates.NOTICE, Notification.Builder(context, "updates").setSmallIcon(R.drawable.ic_logo).setContentTitle("μOnly was updated to ${Updates.installed(context).second}").setContentText("Touch to open it again")
                .setContentIntent(PendingIntent.getActivity(context, Updates.NOTICE, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).setAutoCancel(true).build())
        }
    }
}

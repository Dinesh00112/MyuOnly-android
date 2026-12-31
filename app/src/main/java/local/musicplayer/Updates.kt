package local.musicplayer

import android.app.DownloadManager
import androidx.appcompat.app.AlertDialog
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.time.LocalDate

/** Whether a saved copy such as "Oryth-2.0.apk", or "MyuOnly-1.23.apk" from before the app was renamed, is no newer than the [installed] version. */
internal fun isOld(file: String, installed: String): Boolean {
    val found = Regex("(?:Oryth|MyuOnly)-([0-9.]+)( \\(\\d+\\))?\\.apk").matchEntire(file)?.groupValues?.get(1) ?: return false
    fun parts(words: String) = words.split('.').map { it.toIntOrNull() ?: 0 }
    val a = parts(found)
    val b = parts(installed)
    for (i in 0 until maxOf(a.size, b.size)) { val difference = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }; if (difference != 0) return difference < 0 }
    return true
}

/**
 * New versions of the app come from the "releases" branch of its GitHub repository, which publish.sh writes:
 * version.json beside the app it names.
 * {"versionCode": 22, "versionName": "1.21", "minVersionCode": 0, "size": 0, "sha256": "", "notes": "",
 *  "changes": {"new": [], "changed": [], "fixed": []}, "shots": [{"file": "shot-1.21-1.jpg", "words": ""}]}
 * A version older than minVersionCode has to be updated before the app can be used.
 * A newer version is offered on Home once a day, with what it brings; "Later" is always there unless the version is required.
 * Android itself only accepts an update signed with the same key as the installed app.
 */
object Updates {
    private const val SOURCE = "https://raw.githubusercontent.com/Dinesh00112/Oryth-android/releases"
    private const val BETWEEN = 30 * 60_000L
    const val NOTICE = 8 // Downloads uses 7

    class Release(val code: Long, val name: String, val size: Long, val sha256: String, val notes: String, val minimum: Long,
                  val changes: List<Pair<String, List<String>>>, val shots: List<Pair<String, String>>) {
        var pictures: List<Pair<Bitmap, String>> = emptyList() // the example screens, once fetched
    }

    var screen: MainActivity? = null // set while the app is in sight
    var working = false
        private set
    private var ready: Release? = null // downloaded and checked
    private var fetched = 0L // bytes of the download so far
    private var size = 0L // bytes it will be, or 0 while nothing is being fetched
    private var card: AlertDialog? = null // the offer on screen
    private var looked = 0L // kept only while the app runs, so every fresh start looks
    private val main = Handler(Looper.getMainLooper())

    fun installed(context: Context): Pair<Long, String> = context.packageManager.getPackageInfo(context.packageName, 0).let {
        @Suppress("DEPRECATION") val code = if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong()
        code to it.versionName.orEmpty()
    }

    /** What an update is doing, or null when there is nothing to say. */
    fun words() = when {
        working && size > 0 -> "Downloading ${fetched * 100 / size}%"
        working -> "Checking for updates…"
        ready != null -> "Install version ${ready!!.name}"
        else -> null
    }

    private fun file(context: Context) = File(context.cacheDir, "update.apk")

    /** The file of a new version was cleared away, so it has to be downloaded again. */
    fun forget() { if (!working) { ready = null; screen?.redraw() } }

    /** Looks by itself when the app is opened. It says something only when there is a new version, and downloads it only if the person wants it. */
    fun look(context: MainActivity) {
        val app = context.applicationContext
        if (tooOld(app)) return insist(context)
        ready?.let { if (!resume(context, it) && dueToday(app)) offerInstall(it); return }
        if (working || looked != 0L && SystemClock.elapsedRealtime() - looked < BETWEEN) return
        work {
            val release = newest()
            looked = SystemClock.elapsedRealtime()
            remember(app, release)
            if (tooOld(app)) return@work { screen?.let(::insist); Unit }
            if (release.code <= installed(app).first) { file(app).delete(); return@work {} }
            val here = isHere(app, release)
            if (dueToday(app)) fetchPictures(release)
            if (here) return@work { ready = release; screen?.let { if (!resume(it, release) && dueToday(app)) offerInstall(release) }; Unit }
            return@work { if (dueToday(app)) screen?.let { ask(it, release) } }
        }
    }

    private fun today() = LocalDate.now().toEpochDay()

    /** Whether the offer has not been shown yet today. */
    private fun dueToday(app: Context) = app.getSharedPreferences("updates", 0).getLong("offeredDay", -1) != today()

    private fun ask(at: MainActivity, release: Release) {
        val app = at.applicationContext
        offer(at, release, "You have ${installed(app).second}. The update downloads while you keep listening, then Oryth closes once to install it.", "Update") { fetch(app, release) }
    }

    /** What the new version brings, with example screens, and the choice to take it or leave it. */
    private fun offer(at: MainActivity, release: Release, words: String, yes: String, run: () -> Unit) {
        if (card?.isShowing == true && card?.ownerActivity === at) return
        at.getSharedPreferences("updates", 0).edit().putLong("offeredDay", today()).apply()
        val dp = at.resources.displayMetrics.density
        fun px(value: Int) = (value * dp).toInt()
        val page = LinearLayout(at).apply { orientation = LinearLayout.VERTICAL; setPadding(px(24), px(8), px(24), 0) }
        fun line(text: String, size: Float, colour: Int, above: Int, bold: Boolean = false) = TextView(at).apply {
            this.text = text; textSize = size; setTextColor(at.getColor(colour)); setPadding(0, px(above), 0, 0)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }
        page.addView(line(words, 14f, R.color.dim, 0))
        val changes = release.changes.ifEmpty { if (release.notes.isEmpty()) emptyList() else listOf("What’s new" to listOf(release.notes)) }
        for ((heading, lines) in changes) {
            page.addView(line(heading, 16f, R.color.text, 16, true))
            for (one in lines) page.addView(line("•  $one", 14f, R.color.text, 6))
        }
        if (release.pictures.isNotEmpty()) {
            val row = LinearLayout(at)
            for ((picture, about) in release.pictures) row.addView(LinearLayout(at).apply {
                orientation = LinearLayout.VERTICAL
                val wide = px(300) * picture.width / picture.height
                addView(ImageView(at).apply {
                    setImageBitmap(picture); contentDescription = about.ifEmpty { "Example screen" }
                    background = at.getDrawable(R.drawable.cover); clipToOutline = true; scaleType = ImageView.ScaleType.CENTER_CROP
                }, LinearLayout.LayoutParams(wide, px(300)))
                if (about.isNotEmpty()) addView(line(about, 12f, R.color.dim, 6), LinearLayout.LayoutParams(wide, -2))
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(12) })
            page.addView(HorizontalScrollView(at).apply { isHorizontalScrollBarEnabled = false; setPadding(0, px(16), 0, 0); addView(row) })
        }
        card = question(at).setTitle("Oryth ${release.name} is here").setView(ScrollView(at).apply { addView(page) })
            .setPositiveButton(yes) { _, _ -> run() }.setNegativeButton("Later", null).create()
            .apply { setOwnerActivity(at); show() }
    }

    /** The example screens of a version. The offer is made without any that do not arrive. */
    private fun fetchPictures(release: Release) {
        if (release.pictures.isNotEmpty()) return
        release.pictures = release.shots.mapNotNull { (file, about) ->
            runCatching {
                val bytes = open("$SOURCE/$file").inputStream.use { from ->
                    val all = ByteArrayOutputStream()
                    val part = ByteArray(16384)
                    while (true) { val n = from.read(part); if (n < 0) break; all.write(part, 0, n); require(all.size() <= 600_000) { "Too large" } }
                    all.toByteArray()
                }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { it to about }
            }.getOrNull()
        }
    }

    /** The person touched "Check for updates": looks now and says either way. It downloads only if they want it. */
    fun tap(context: MainActivity) {
        ready?.let { return offerInstall(it) }
        if (working) return context.say("Already on it…")
        val app = context.applicationContext
        work({ screen?.say("Could not check. Is the internet on?") }) {
            val release = newest()
            remember(app, release)
            val now = installed(app)
            if (release.code > now.first) fetchPictures(release)
            return@work {
                screen?.let { at ->
                    if (tooOld(app)) { return@let insist(at) }
                    if (release.code <= now.first) question(at).setMessage("Oryth is up to date.").setPositiveButton("Got it", null).show()
                    else ask(at, release)
                }
                Unit
            }
        }
    }

    private fun fetch(app: Context, release: Release) {
        work({ screen?.say("The download failed. Please try again.") }) {
            download(app, release)
            // They already said yes, so it is not asked again.
            return@work { ready = release; screen?.let { start(it, release) }; Unit }
        }
    }

    /** Installs, after sending the person to allow it where Android has not been told yet. */
    private fun start(at: MainActivity, release: Release) {
        val app = at.applicationContext
        if (at.packageManager.canRequestPackageInstalls()) return install(app)
        question(at).setTitle("Allow Oryth to install updates")
            .setMessage("Android asks for this once. Switch it on for Oryth, then come back here and the update carries on.")
            .setPositiveButton("Open settings") { _, _ ->
                app.getSharedPreferences("updates", 0).edit().putLong("wanted", release.code).putLong("wantedAt", System.currentTimeMillis()).commit()
                runCatching { at.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${app.packageName}"))) }.onFailure { install(app) }
            }.setNegativeButton("Later", null).show()
    }

    /** Carries on an update that stopped for the settings above. Android may close the app there, so this is remembered. */
    private fun resume(at: MainActivity, release: Release): Boolean {
        val prefs = at.getSharedPreferences("updates", 0)
        if (prefs.getLong("wanted", 0) != release.code) return false
        val recent = System.currentTimeMillis() - prefs.getLong("wantedAt", 0) < 10 * 60_000L
        prefs.edit().remove("wanted").remove("wantedAt").apply()
        if (!recent || !at.packageManager.canRequestPackageInstalls()) return false
        install(at.applicationContext)
        return true
    }

    /** Removes update files that have nothing left to do, so they take no room on the phone. Called as the app starts. */
    fun tidy(context: Context) {
        val app = context.applicationContext
        Thread {
            if (File(app.dataDir, "shared_prefs/calm.xml").exists()) app.deleteSharedPreferences("calm") // only versions 1.13 and 1.14 used it
            runCatching {
                val (code, name) = installed(app)
                val waiting = file(app)
                if (waiting.exists()) {
                    val info = app.packageManager.getPackageArchiveInfo(waiting.path, 0)
                    @Suppress("DEPRECATION") val there = info?.let { if (Build.VERSION.SDK_INT >= 28) it.longVersionCode else it.versionCode.toLong() }
                    if (there == null || there <= code) waiting.delete()
                }
                // Copies left for installing by hand. Without a storage permission the app sees only the files it saved itself.
                if (Build.VERSION.SDK_INT >= 29) {
                    val place = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                    app.contentResolver.query(place, arrayOf(MediaStore.Downloads._ID, MediaStore.Downloads.DISPLAY_NAME), "${MediaStore.Downloads.DISPLAY_NAME} LIKE ? OR ${MediaStore.Downloads.DISPLAY_NAME} LIKE ?", arrayOf("Oryth-%.apk", "MyuOnly-%.apk"), null)?.use {
                        while (it.moveToNext()) if (isOld(it.getString(1), name)) app.contentResolver.delete(ContentUris.withAppendedId(place, it.getLong(0)), null, null)
                    }
                } else app.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS)?.listFiles()?.forEach { if (isOld(it.name, name)) it.delete() }
            }.onFailure { Log.w("MusicPlayer", "Update", it) }
        }.start()
    }

    private fun offerInstall(release: Release) {
        val at = screen ?: return
        offer(at, release, "It is already downloaded. Oryth closes once to install it, and music stops. You can also do it later from Library, under About.", "Install") { start(at, release) }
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

    private fun newest(): Release {
        val json = JSONObject(open("$SOURCE/version.json").inputStream.bufferedReader().use { it.readText() })
        val code = json.getLong("versionCode")
        val name = json.getString("versionName")
        require(name.matches(Regex("\\d{1,3}(\\.\\d{1,3}){1,3}"))) { "The version file is wrong" }
        val told = json.optJSONObject("changes")
        val changes = listOf("new" to "New", "changed" to "Changed", "fixed" to "Fixed").mapNotNull { (key, heading) ->
            val list = told?.optJSONArray(key) ?: return@mapNotNull null
            val lines = (0 until minOf(list.length(), 12)).map { list.getString(it).take(200) }
            if (lines.isEmpty()) null else heading to lines
        }
        val screens = json.optJSONArray("shots")
        val shots = (0 until minOf(screens?.length() ?: 0, 4)).mapNotNull { i ->
            val one = screens!!.getJSONObject(i)
            val file = one.getString("file")
            if (file.matches(Regex("shot-[0-9.]+-[0-9]\\.jpg"))) file to one.optString("words").take(80) else null
        }
        // The minimum can never be above the newest, or no update could satisfy it.
        return Release(code, name, json.getLong("size"), json.getString("sha256").lowercase(), json.optString("notes").take(600), minOf(json.optLong("minVersionCode"), code), changes, shots)
    }

    /** Kept, so that a version known to be too old stays so without the internet. */
    private fun remember(app: Context, release: Release) = app.getSharedPreferences("updates", 0).edit().putLong("minimum", release.minimum).apply()

    private fun tooOld(app: Context) = installed(app).first < app.getSharedPreferences("updates", 0).getLong("minimum", 0)

    private var gate: AlertDialog? = null

    /** This version no longer works with what the app talks to: it is updated, or closed. */
    private fun insist(at: MainActivity) {
        if (gate?.isShowing == true && gate?.ownerActivity === at) return
        val app = at.applicationContext
        val dialog = question(at).setTitle("Update required")
            .setMessage("This version of Oryth no longer works. Update to keep using it.")
            .setPositiveButton("Update now", null).setNegativeButton("Close") { _, _ -> at.finishAffinity() }.setCancelable(false).create()
        dialog.setOwnerActivity(at)
        dialog.show()
        // The box stays while the new version is fetched and installed.
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (working) return@setOnClickListener
            dialog.setMessage("Downloading…")
            work({ dialog.setMessage("The download failed. Check the internet and try again.") }) {
                val release = newest()
                download(app, release)
                return@work { ready = release; dialog.setMessage("Installing…"); install(app) }
            }
        }
        gate = dialog
    }

    private fun isHere(app: Context, release: Release) = file(app).let { it.length() == release.size && sum(it) == release.sha256 }

    private fun download(app: Context, release: Release) {
        val to = file(app)
        fetched = 0
        size = release.size
        if (isHere(app, release)) return
        require(release.size in 1..200_000_000) { "The version file is wrong" }
        open("$SOURCE/Oryth-${release.name}.apk").inputStream.use { from ->
            to.outputStream().use { out ->
                val part = ByteArray(65536)
                var all = 0L
                while (true) { val n = from.read(part); if (n < 0) break; all += n; require(all <= release.size) { "Larger than it should be" }; out.write(part, 0, n)
                    if (all * 100 / release.size != fetched * 100 / release.size) { fetched = all; main.post { screen?.redraw(); gate?.setMessage(words().orEmpty()) } } }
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
            // An earlier try that never finished still holds its own copy of the app.
            installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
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
        val name = "Oryth-${ready?.name ?: "update"}.apk"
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
        val dialog = question(at).setTitle("Installing failed")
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
        // The notification goes up first, so that the app takes it down again if it does open itself.
        runCatching {
            notices.notify(Updates.NOTICE, Notification.Builder(context, "updates").setSmallIcon(R.drawable.ic_logo).setContentTitle("Oryth was updated to ${Updates.installed(context).second}").setContentText("Touch to open it again")
                .setContentIntent(PendingIntent.getActivity(context, Updates.NOTICE, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).setAutoCancel(true).build())
        }
        // Android decides whether an app may open itself from here. Where it does not, the notification leads back.
        runCatching { context.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
}

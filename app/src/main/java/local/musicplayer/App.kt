package local.musicplayer

import android.app.Application
import android.content.Context
import androidx.appcompat.app.AppCompatDelegate

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        YouTube.keepPictures(java.io.File(cacheDir, "covers"))
        Lists.open(this) // first, as it moves what older versions kept elsewhere
        Phone.open(this)
        Store.open(this)
        Links.open(filesDir)
        DriveBackup.open(this)
        Updates.tidy(this)
        Downloads.open(this)
        Haptics.open(this)
        Quality.open(this)
        AppCompatDelegate.setDefaultNightMode(themeOf(this))
    }
}

/** Until the person picks a theme, the app matches the phone. */
fun themeOf(context: Context) =
    context.getSharedPreferences("playlist", Context.MODE_PRIVATE).getInt("theme", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)

package local.musicplayer

import android.content.res.Configuration
import android.view.View
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

/** A page that covers the whole app. Back closes it. */
class Screen(main: MainActivity, layout: Int) : ComponentDialog(main, R.style.Screen) {
    val page: View = layoutInflater.inflate(layout, null)

    init {
        setContentView(page)
        window?.let { window ->
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            WindowCompat.setDecorFitsSystemWindows(window, false)
            val light = main.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
            WindowCompat.getInsetsController(window, page).apply { isAppearanceLightStatusBars = light; isAppearanceLightNavigationBars = light }
        }
        ViewCompat.setOnApplyWindowInsetsListener(page) { _, insets ->
            val edges = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime())
            page.setPadding(edges.left, edges.top, edges.right, edges.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }
}

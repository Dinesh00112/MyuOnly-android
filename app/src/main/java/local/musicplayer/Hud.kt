package local.musicplayer

/** Opens the main player by itself while a phone with a song is on its side, without the phone's bars and with the screen on. */
class Hud(private val main: MainActivity) {
    private var closed = false // stays closed until the phone is upright again, or the player is opened by hand
    private var before = false // whether the player was open before
    var isOpen = false
        private set

    /** [busy] is true while something else needs the screen, such as the keyboard. */
    fun update(wanted: Boolean, sideways: Boolean, busy: Boolean, playerOpen: Boolean) {
        if (!sideways) closed = false else if (busy) closed = true
        val open = wanted && sideways && !closed && !main.isInMultiWindowMode && main.resources.configuration.smallestScreenWidthDp < 600
        if (open == isOpen) return
        isOpen = open
        if (open) before = playerOpen
        if (open != playerOpen && (open || !before)) main.openPlayer(open)
    }

    /** The person opened or closed the player. */
    fun moved(open: Boolean) { closed = !open }
}

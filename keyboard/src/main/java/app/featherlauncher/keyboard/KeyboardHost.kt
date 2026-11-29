package app.featherlauncher.keyboard

import android.content.Context

/**
 * What the app around the keyboard gives it. The keyboard doesn't know about the launcher; the
 * app sets [FeatherKeyboard.host] when it starts.
 */
interface KeyboardHost {
    /**
     * A key was held while typing in [app]. Returns true if the app did something with it (its
     * shortcut), so the keyboard doesn't do its own thing for the hold.
     */
    fun onKeyHeld(context: Context, keyCode: Int, app: String?): Boolean = false

    /** Whether holding [keyCode] in [app] does an app shortcut, so the bar knows what holding it does. */
    fun hasHeldShortcut(context: Context, keyCode: Int, app: String?): Boolean = false

    /** Goes back, as the Back key does, for holding Back while typing. Returns false if it can't. */
    fun goBack(context: Context): Boolean = false

    /** Opens the keyboard's settings. */
    fun openSettings(context: Context) {}

    /** Names to suggest as words, such as the person's contacts. Called off the main thread. */
    fun names(context: Context): List<String> = emptyList()

    /** The keyboard's colors, following the app's theme. */
    fun colors(context: Context): KeyboardColors? = null
}

/** The colors the keyboard is drawn in. */
data class KeyboardColors(
    val background: Int,
    val key: Int,
    /** Shift, Delete, the symbols key and the like. */
    val specialKey: Int,
    val pressed: Int,
    val text: Int,
    val textSecondary: Int,
    val accent: Int,
    val onAccent: Int,
    /** The selected word in the suggestion bar. */
    val selected: Int,
    val dark: Boolean,
) {
    companion object {
        fun default(dark: Boolean) = if (dark) KeyboardColors(
            background = 0xFF1B1C1F.toInt(), key = 0xFF35363B.toInt(), specialKey = 0xFF27282C.toInt(),
            pressed = 0xFF4A4B51.toInt(), text = 0xFFFFFFFF.toInt(), textSecondary = 0xB8FFFFFF.toInt(),
            accent = 0xFFA9CDF3.toInt(), onAccent = 0xFF10233A.toInt(), selected = 0xFF2C3E52.toInt(), dark = true,
        ) else KeyboardColors(
            background = 0xFFE8EAEE.toInt(), key = 0xFFFFFFFF.toInt(), specialKey = 0xFFD2D5DB.toInt(),
            pressed = 0xFFC4C8CF.toInt(), text = 0xFF1B1C1F.toInt(), textSecondary = 0xB31B1C1F.toInt(),
            accent = 0xFF2F6DB5.toInt(), onAccent = 0xFFFFFFFF.toInt(), selected = 0xFFD5E4F5.toInt(), dark = false,
        )
    }
}

package app.featherlauncher

import android.app.WallpaperManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.BitmapFactory
import java.io.File
import java.util.concurrent.Executors

/** The icon look chosen in settings; Automatic follows the launcher's own light or dark theme. */
enum class IconLookSetting(val label: String) { AUTO("Automatic"), LIGHT("Light"), DARK("Dark"), TINTED("Tinted") }

/**
 * What changes in the dark: icons (if set to Automatic, with the launcher's theme) and a dimmer wallpaper.
 */
object DarkMode {
    private val io = Executors.newSingleThreadExecutor()

    fun isNight(context: Context) =
        context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

    /** Whether the launcher is dark: its Theme setting, which can be set to match the phone. */
    fun isDarkTheme(context: Context, prefs: Prefs) = when (prefs.themeMode) {
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
        ThemeMode.SYSTEM -> isNight(context)
    }

    /** The icon look to draw right now. */
    fun iconLook(context: Context, prefs: Prefs): IconLook = when (prefs.iconLook) {
        IconLookSetting.AUTO -> if (isDarkTheme(context, prefs)) IconLook.DARK else IconLook.NORMAL
        IconLookSetting.LIGHT -> IconLook.NORMAL
        IconLookSetting.DARK -> IconLook.DARK
        IconLookSetting.TINTED -> IconLook.TINTED
    }

    /** Tinted icons are drawn in a light version of the accent color. */
    fun tint(context: Context, prefs: Prefs): Int = Palette.from(context, prefs.colorStyle, ThemeMode.DARK, prefs.accentColor).accent

    /** How much to darken the home screen's wallpaper (0 to 1): when Feather is dark, like everything else of Feather's own. */
    fun wallpaperDim(context: Context, prefs: Prefs): Float = if (prefs.dimWallpaper && isDarkTheme(context, prefs)) 0.3f else 0f

    /**
     * Feather 1.7 and earlier could switch between a light and a dark wallpaper with dark mode.
     * That's gone: a pair left from then is removed, and the light one stays on both screens.
     * Called whenever the home screen comes back; once the pair is gone, it only checks two files.
     */
    fun dropOldPair(context: Context) {
        val light = File(context.filesDir, "wallpaper_light.png")
        val dark = File(context.filesDir, "wallpaper_dark.png")
        if (!light.exists() && !dark.exists()) return
        io.execute {
            val sp = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
            val prefs = Prefs(context)
            // Weather and Photo Shuffle had replaced the pair already: only the files are left.
            val inUse = light.exists() && dark.exists() && !prefs.weatherWallpaper && !prefs.shuffleOn
            if (inUse) runCatching {
                // In dark mode the dark one is showing: the light one goes back on both screens.
                if (sp.getString("pair_applied", null) != "light") light.inputStream().use {
                    WallpaperManager.getInstance(context).setStream(it, null, true, WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK)
                }
                // So the Wallpaper page can show it.
                BitmapFactory.decodeFile(light.path, BitmapFactory.Options().apply { inSampleSize = 4 })?.let {
                    CurrentWallpaper.set(context, WallpaperManager.FLAG_SYSTEM or WallpaperManager.FLAG_LOCK, it, null)
                }
            }
            light.delete()
            dark.delete()
            sp.edit().remove("pair_applied").apply()
        }
    }
}

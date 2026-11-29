package app.featherlauncher

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File

/**
 * What the lock and home screens show now, for the top of the wallpaper page. Android doesn't
 * let an app read the phone's wallpaper, so this is worked out from what Feather itself set:
 * drawn or read from Weather, Photo Shuffle or the light and dark pair while one of them is on,
 * and otherwise from a small copy kept each time a wallpaper is set here ([set]). Android numbers
 * every wallpaper it's given; when the numbers aren't the ones from Feather's last wallpaper,
 * another app set it and there's no picture to show.
 */
object CurrentWallpaper {
    /** [title] is null when the wallpaper has no name; [lock] and [home] when Feather has no picture of that screen. */
    class State(val title: String?, val detail: String?, val lock: Bitmap?, val home: Bitmap?)

    private const val KEY_IDS = "current_wallpaper_ids"
    private const val KEY_LOCK = "current_wallpaper_lock"
    private const val KEY_HOME = "current_wallpaper_home"
    /** How wide the kept copies are, in pixels: enough for the small pictures on the page. */
    private const val COPY_WIDTH = 360

    private fun sp(context: Context) = context.getSharedPreferences("launcher", Context.MODE_PRIVATE)
    private fun file(context: Context, lock: Boolean) = File(context.filesDir, if (lock) "current_lock.jpg" else "current_home.jpg")

    /**
     * The wallpaper in use, with pictures about [width] pixels wide, or null when Feather hasn't
     * set one since it started keeping track, or another app set one after it. Reads files and may draw: not for the main thread.
     */
    fun read(context: Context, width: Int, height: Int): State? {
        automatic(context, width, height)?.let { return it }
        val sp = sp(context)
        val ids = sp.getString(KEY_IDS, null) ?: return null
        // Another app set it since: Feather has no picture of it.
        if (ids != ids(context)) return null
        val lock = sp.getString(KEY_LOCK, null)
        val home = sp.getString(KEY_HOME, null)
        return State(
            title = home ?: lock,
            detail = if (lock != null && home != null && lock != home) "Lock screen: $lock" else null,
            lock = small(file(context, true), width),
            home = small(file(context, false), width),
        )
    }

    /**
     * The wallpaper's name for the Wallpaper row in Settings, or null when it has none Feather
     * knows. Reads only settings, so it's quick enough for the main thread.
     */
    fun name(context: Context): String? {
        val prefs = Prefs(context)
        val sp = sp(context)
        return when {
            prefs.weatherWallpaper -> "Weather"
            prefs.shuffleOn -> "Photo Shuffle"
            DarkMode.hasPair(context) -> "Light & dark"
            sp.getString(KEY_IDS, null) != ids(context) -> null
            else -> sp.getString(KEY_HOME, null) ?: sp.getString(KEY_LOCK, null)
        }
    }

    /** Weather, Photo Shuffle or the pair, when one of them is on: their picture comes from them. */
    private fun automatic(context: Context, width: Int, height: Int): State? {
        val prefs = Prefs(context)
        return when {
            prefs.weatherWallpaper -> {
                val place = ClockInfo(context).place()
                val sky = place?.let { Weather.at(it) {} }?.sky ?: Sky.CLEAR
                val picture = WeatherScene.draw(width, height, sky, WeatherWallpaper.timeOfDay(place))
                State("Weather", "Follows the weather and the time of day", picture, picture)
            }
            prefs.shuffleOn -> {
                val picture = Shuffle.current(context)?.let { small(it, width) }
                State("Photo Shuffle", "${prefs.shuffleCollection ?: "Your photos"} · ${prefs.shuffleEvery.label}", picture, picture)
            }
            DarkMode.hasPair(context) -> {
                val picture = small(DarkMode.pairFile(context, DarkMode.isNight(context)), width)
                State("Light & dark", "Changes with dark mode", picture, picture)
            }
            else -> null
        }
    }

    /**
     * Called just before Weather, Photo Shuffle or the pair is turned off without a new wallpaper
     * replacing it on both screens: its picture stays on the phone, so a copy of it is kept.
     */
    fun keep(context: Context) {
        val screen = context.resources.displayMetrics
        val state = runCatching { automatic(context, COPY_WIDTH, COPY_WIDTH * screen.heightPixels / screen.widthPixels) }.getOrNull() ?: return
        val picture = state.home ?: return
        // The picture stays, but it's no longer Weather or Photo Shuffle: it has no name.
        write(context, lock = true, picture, null)
        write(context, lock = false, picture, null)
        sp(context).edit().putString(KEY_IDS, ids(context)).apply()
    }

    /**
     * Called right after Feather set [picture], named [label], on the screens in [which]
     * ([WallpaperManager.FLAG_LOCK], [WallpaperManager.FLAG_SYSTEM]); [home] is the home
     * screen's own picture when it differs (the blurred one).
     */
    fun set(context: Context, which: Int, picture: Bitmap, label: String, home: Bitmap? = null) {
        runCatching {
            if (which and WallpaperManager.FLAG_LOCK != 0) write(context, lock = true, picture, label)
            if (home != null || which and WallpaperManager.FLAG_SYSTEM != 0) write(context, lock = false, home ?: picture, label)
            sp(context).edit().putString(KEY_IDS, ids(context)).apply()
        }
    }

    private fun write(context: Context, lock: Boolean, picture: Bitmap, label: String?) {
        val copy = if (picture.width <= COPY_WIDTH) picture
            else Bitmap.createScaledBitmap(picture, COPY_WIDTH, maxOf(1, picture.height * COPY_WIDTH / picture.width), true)
        file(context, lock).outputStream().use { copy.compress(Bitmap.CompressFormat.JPEG, 85, it) }
        if (copy !== picture) copy.recycle()
        sp(context).edit().putString(if (lock) KEY_LOCK else KEY_HOME, label).apply()
    }

    /** The numbers Android gave the home and lock screen wallpapers; they change whenever either is set. */
    private fun ids(context: Context): String {
        val manager = WallpaperManager.getInstance(context)
        return "${manager.getWallpaperId(WallpaperManager.FLAG_SYSTEM)}/${manager.getWallpaperId(WallpaperManager.FLAG_LOCK)}"
    }

    /** [file]'s picture, read no bigger than needed to be [width] pixels wide. */
    private fun small(file: File, width: Int): Bitmap? {
        if (!file.exists()) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width) sample *= 2
        return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}

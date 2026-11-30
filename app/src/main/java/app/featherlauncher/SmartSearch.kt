package app.featherlauncher

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.MediaStore
import android.provider.Settings
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.Size
import java.util.concurrent.Executors

/** One thing Smart Search found that isn't an app or a contact. */
class Found(
    val title: String,
    val subtitle: String?,
    /** Stays the same from search to search, so Smart Search can learn what's picked. */
    val id: String,
    /** A line icon (settings, file types)... */
    val iconRes: Int = 0,
    /** ...or a picture (shortcut icons, photo thumbnails). */
    var drawable: Drawable? = null,
    var bitmap: Bitmap? = null,
    /** Gets [drawable] when its row is first shown, for pictures too slow to get for every result (shortcut icons). */
    val loadDrawable: (() -> Drawable?)? = null,
    val open: () -> Unit,
)

/**
 * The extra sources Smart Search looks through besides apps and contacts:
 * phone settings, app shortcuts and files on the phone.
 */
class SmartSearch(private val context: Context, private val start: (Intent) -> Unit) {
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val launcherApps = context.getSystemService(LauncherApps::class.java)

    // region Settings

    /**
     * One of the phone's settings pages. [actions] are tried in order: the exact page where
     * Android has one, then the page around it (Font size is its own page from Android 13; before
     * that it's under Display). Pages the phone can't open aren't offered.
     */
    private class Setting(val name: String, val extra: String, val icon: Int, vararg val actions: String) {
        val words = Search.words(name)
        val digitWords = words.map(Search::toDigits)
        val extraWords = Search.words(extra)
        val extraDigits = extraWords.map(Search::toDigits)
        /** Stays the same, so Smart Search keeps what it learned about picking it. */
        val id = "setting:${actions[0]}"
    }

    private val settings = listOf(
        Setting("Wi-Fi", "wifi wireless internet network", R.drawable.ic_set_wifi, Settings.ACTION_WIFI_SETTINGS),
        Setting("Bluetooth", "headphones earbuds speaker pair", R.drawable.ic_set_bluetooth, Settings.ACTION_BLUETOOTH_SETTINGS),
        Setting("Mobile network", "data sim cellular roaming carrier apn 4g 5g lte", R.drawable.ic_set_network, Settings.ACTION_NETWORK_OPERATOR_SETTINGS),
        Setting("Data usage", "mobile data limit warning", R.drawable.ic_set_network, Settings.ACTION_DATA_USAGE_SETTINGS),
        Setting("Data saver", "background data", R.drawable.ic_set_network, "android.settings.DATA_SAVER_SETTINGS"),
        Setting("Hotspot", "tethering share internet", R.drawable.ic_set_hotspot, "android.settings.TETHER_SETTINGS"),
        Setting("Airplane mode", "flight", R.drawable.ic_set_airplane, Settings.ACTION_AIRPLANE_MODE_SETTINGS),
        Setting("VPN", "private network", R.drawable.ic_set_security, Settings.ACTION_VPN_SETTINGS),
        Setting("Internet", "network wifi mobile", R.drawable.ic_set_wifi, Settings.ACTION_WIRELESS_SETTINGS),
        Setting("Wi-Fi calling", "calls over wifi", R.drawable.ic_set_wifi, "android.settings.WIFI_CALLING_SETTINGS"),
        Setting("Call settings", "voicemail call waiting forwarding caller id", R.drawable.ic_phone_call, android.telecom.TelecomManager.ACTION_SHOW_CALL_SETTINGS),
        Setting("Display", "screen brightness timeout sleep", R.drawable.ic_set_display, Settings.ACTION_DISPLAY_SETTINGS),
        Setting("Dark theme", "dark mode night black", R.drawable.ic_dark_mode, "android.settings.DARK_THEME_SETTINGS", Settings.ACTION_DISPLAY_SETTINGS),
        Setting("Night Light", "blue light warm eye comfort", R.drawable.ic_moon, "android.settings.NIGHT_DISPLAY_SETTINGS", Settings.ACTION_DISPLAY_SETTINGS),
        Setting("Font size", "text size display size bigger zoom", R.drawable.ic_text_fields, "android.settings.TEXT_READING_SETTINGS", Settings.ACTION_DISPLAY_SETTINGS),
        Setting("Screen timeout", "sleep screen off", R.drawable.ic_set_display, "android.settings.SCREEN_TIMEOUT_SETTINGS", Settings.ACTION_DISPLAY_SETTINGS),
        Setting("Auto-rotate", "rotate screen rotation", R.drawable.ic_set_display, "android.settings.AUTO_ROTATE_SETTINGS", Settings.ACTION_DISPLAY_SETTINGS),
        Setting("Screen saver", "dream", R.drawable.ic_set_display, Settings.ACTION_DREAM_SETTINGS),
        Setting("Sound", "volume ringtone vibrate vibration silent", R.drawable.ic_set_sound, Settings.ACTION_SOUND_SETTINGS),
        Setting("Notifications", "alerts", R.drawable.ic_set_notification, "android.settings.NOTIFICATION_SETTINGS"),
        Setting("App notifications", "notifications per app", R.drawable.ic_set_notification, "android.settings.ALL_APPS_NOTIFICATION_SETTINGS"),
        Setting("Do not disturb", "quiet silence focus modes", R.drawable.ic_set_dnd, "android.settings.ZEN_MODE_SETTINGS"),
        Setting("Battery", "power charging usage", R.drawable.ic_set_battery, Intent.ACTION_POWER_USAGE_SUMMARY),
        Setting("Battery Saver", "power saving low power", R.drawable.ic_set_battery, Settings.ACTION_BATTERY_SAVER_SETTINGS),
        Setting("Battery optimization", "background unrestricted", R.drawable.ic_set_battery, Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        Setting("Apps", "applications installed uninstall app info", R.drawable.ic_set_apps, Settings.ACTION_APPLICATION_SETTINGS),
        Setting("Default apps", "home browser phone sms launcher", R.drawable.ic_set_apps, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
        Setting("Notification access", "notification listener", R.drawable.ic_set_apps, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
        Setting("Usage access", "usage stats", R.drawable.ic_set_apps, Settings.ACTION_USAGE_ACCESS_SETTINGS),
        Setting("Display over other apps", "overlay draw", R.drawable.ic_set_apps, Settings.ACTION_MANAGE_OVERLAY_PERMISSION),
        Setting("Install unknown apps", "apk sideload unknown sources", R.drawable.ic_set_apps, Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES),
        Setting("Storage", "space memory files", R.drawable.ic_set_storage, Settings.ACTION_INTERNAL_STORAGE_SETTINGS),
        Setting("Location", "gps", R.drawable.ic_set_location, Settings.ACTION_LOCATION_SOURCE_SETTINGS),
        Setting("Security", "lock screen password pin pattern fingerprint face unlock", R.drawable.ic_set_security, Settings.ACTION_SECURITY_SETTINGS),
        Setting("Lock screen", "lockscreen notifications on lock screen", R.drawable.ic_set_security, "android.settings.LOCK_SCREEN_SETTINGS", Settings.ACTION_SECURITY_SETTINGS),
        Setting("Privacy", "permissions", R.drawable.ic_set_security, Settings.ACTION_PRIVACY_SETTINGS),
        Setting("Accessibility", "talkback magnification hearing vision", R.drawable.ic_set_accessibility, Settings.ACTION_ACCESSIBILITY_SETTINGS),
        Setting("Captions", "subtitles live caption", R.drawable.ic_set_accessibility, Settings.ACTION_CAPTIONING_SETTINGS),
        Setting("Text-to-speech", "tts voice read aloud speech", R.drawable.ic_set_accessibility, "com.android.settings.TTS_SETTINGS"),
        Setting("Languages", "language region", R.drawable.ic_set_language, Settings.ACTION_LOCALE_SETTINGS),
        Setting("On-screen keyboard", "keyboard input method gboard", R.drawable.ic_keyboard, Settings.ACTION_INPUT_METHOD_SETTINGS),
        Setting("Date and time", "clock timezone time zone", R.drawable.ic_set_time, Settings.ACTION_DATE_SETTINGS),
        Setting("Accounts", "google sync", R.drawable.ic_set_user, Settings.ACTION_SYNC_SETTINGS),
        Setting("Users", "multiple users guest", R.drawable.ic_set_user, "android.settings.USER_SETTINGS"),
        // Its own page went away in newer Android; Bluetooth opens Connected devices there.
        Setting("Connected devices", "nfc cast usb", R.drawable.ic_set_link, "android.settings.CONNECTED_DEVICES_SETTINGS", Settings.ACTION_BLUETOOTH_SETTINGS),
        Setting("NFC", "tap to pay contactless", R.drawable.ic_set_link, Settings.ACTION_NFC_SETTINGS),
        Setting("Cast", "screen mirror tv chromecast", R.drawable.ic_set_link, Settings.ACTION_CAST_SETTINGS),
        Setting("Printing", "printer print", R.drawable.ic_set_link, Settings.ACTION_PRINT_SETTINGS),
        Setting("System update", "software update android version upgrade", R.drawable.ic_set_about, "android.settings.SYSTEM_UPDATE_SETTINGS"),
        Setting("Developer options", "usb debugging", R.drawable.ic_set_code, Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
        Setting("About phone", "android version model phone number device name", R.drawable.ic_set_about, Settings.ACTION_DEVICE_INFO_SETTINGS),
    )

    /** Each setting's page this phone can open, found the first time Smart Search looks. */
    private val openable: Map<Setting, String> by lazy {
        settings.mapNotNull { s ->
            s.actions.firstOrNull { context.packageManager.resolveActivity(Intent(it), 0) != null }?.let { s to it }
        }.toMap()
    }

    init {
        // Found in the background, so the first letter typed doesn't wait for it.
        io.execute { openable }
    }

    /** The phone's settings and Feather's own that match [raw], best first. */
    fun settings(raw: String): List<Found> {
        val t9 = Search.isT9(raw)
        val query = if (t9) raw else Search.normalizeText(raw)
        if (query.isEmpty()) return emptyList()
        val phone = openable.mapNotNull { (s, action) ->
            SettingsIndex.score(query, if (t9) s.digitWords else s.words, if (t9) s.extraDigits else s.extraWords)?.let { score ->
                score to Found(s.name, "Phone settings", s.id, iconRes = s.icon) { start(Intent(action)) }
            }
        }
        val app = context.getString(R.string.app_name)
        val feather = SettingsIndex.entries.mapNotNull { e ->
            SettingsIndex.score(query, if (t9) e.titleDigits else e.titleWords, if (t9) e.extraDigits else e.extraWords)?.let { score ->
                score to Found(e.title, listOf(app, e.path).filter { it.isNotEmpty() }.joinToString(" › "), "feather:${e.id}", iconRes = e.icon) {
                    start(SettingsIndex.intent(context, e))
                }
            }
        }
        return (feather + phone).sortedBy { it.first }.map { it.second }
    }

    // endregion

    // region Shortcuts

    private class Shortcut(val info: android.content.pm.ShortcutInfo, val label: String, val app: String) {
        val words = Search.words(label)
        val digitWords = words.map(Search::toDigits)
    }

    private var shortcuts: List<Shortcut> = emptyList()
    /** Icons of shortcuts that have been shown, by id; a letter matches dozens, of which a few show. */
    private val shortcutIcons = HashMap<String, Drawable?>()
    /** Apps or their shortcuts changed since they were last read (or they never were). */
    @Volatile private var shortcutsStale = true
    private var watchingShortcuts = false
    private val appsChanged = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: android.os.UserHandle) { shortcutsStale = true }
        override fun onPackageAdded(packageName: String, user: android.os.UserHandle) { shortcutsStale = true }
        override fun onPackageChanged(packageName: String, user: android.os.UserHandle) { shortcutsStale = true }
        override fun onPackagesAvailable(packageNames: Array<out String>, user: android.os.UserHandle, replacing: Boolean) { shortcutsStale = true }
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: android.os.UserHandle, replacing: Boolean) { shortcutsStale = true }
        override fun onShortcutsChanged(packageName: String, shortcuts: MutableList<android.content.pm.ShortcutInfo>, user: android.os.UserHandle) {
            shortcutsStale = true
        }
    }

    /** The home screen is going away: stops watching. */
    fun close() {
        if (watchingShortcuts) launcherApps.unregisterCallback(appsChanged)
        mediaSearch?.let(main::removeCallbacks)
        io.shutdown()
    }

    /** Loads every app's shortcuts in the background (only the default home app may see them), when they've changed. */
    fun loadShortcuts(appName: (String) -> String?, done: () -> Unit) {
        if (!shortcutsStale || !launcherApps.hasShortcutHostPermission()) return
        shortcutsStale = false
        if (!watchingShortcuts) {
            watchingShortcuts = true
            launcherApps.registerCallback(appsChanged, main)
        }
        io.execute {
            val query = LauncherApps.ShortcutQuery().setQueryFlags(
                LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
                    LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED,
            )
            val found = runCatching { launcherApps.getShortcuts(query, Process.myUserHandle()) }.getOrNull().orEmpty()
                .filter { it.isEnabled }
                .mapNotNull { info ->
                    val label = (info.shortLabel ?: info.longLabel)?.toString() ?: return@mapNotNull null
                    Shortcut(info, label, appName(info.`package`) ?: info.`package`)
                }
            main.post {
                val changed = found.map { it.info.id } != shortcuts.map { it.info.id }
                shortcuts = found
                shortcutIcons.clear()
                if (changed) done()
            }
        }
    }

    /** Shortcuts matching [raw], leaving out those of apps in [excluded] (hidden apps). */
    fun shortcuts(raw: String, excluded: Set<String> = emptySet()): List<Found> {
        val t9 = Search.isT9(raw)
        val query = if (t9) raw else Search.normalizeText(raw)
        val density = context.resources.displayMetrics.densityDpi
        return shortcuts
            .filter { it.info.`package` !in excluded }
            .mapNotNull { s -> Search.score(query, if (t9) s.digitWords else s.words)?.let { s to it } }
            .sortedBy { it.second }
            .map { (s, _) ->
                val id = "shortcut:${s.info.`package`}/${s.info.id}"
                Found(s.label, s.app, id, loadDrawable = {
                    shortcutIcons.getOrPut(id) { runCatching { launcherApps.getShortcutIconDrawable(s.info, density) }.getOrNull() }
                }) {
                    runCatching { launcherApps.startShortcut(s.info, null, null) }
                }
            }
    }

    // endregion

    // region Media

    /** Android 13 split reading files into photos, videos and music; before that it was one permission. */
    val mediaPermissions = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) arrayOf(
        android.Manifest.permission.READ_MEDIA_IMAGES,
        android.Manifest.permission.READ_MEDIA_VIDEO,
        android.Manifest.permission.READ_MEDIA_AUDIO,
    ) else arrayOf(android.Manifest.permission.READ_EXTERNAL_STORAGE)

    val mediaAllowed get() = mediaPermissions.any { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    @Volatile private var mediaQuery = ""
    private var mediaSearch: Runnable? = null

    /**
     * Looks for photos, videos, music and files by name; results (and then thumbnails) arrive later.
     * Typing on, each search waits a moment ([MEDIA_WAIT]) first, so only the words typed in the end
     * go through every file on the phone.
     */
    fun media(raw: String, limit: Int, done: (List<Found>) -> Unit) {
        mediaQuery = raw
        mediaSearch?.let(main::removeCallbacks)
        if (!mediaAllowed || raw.length < 2) return done(emptyList())
        mediaSearch = Runnable { io.execute { findMedia(raw, limit, done) } }.also { main.postDelayed(it, MEDIA_WAIT) }
    }

    private fun findMedia(raw: String, limit: Int, done: (List<Found>) -> Unit) {
        if (raw != mediaQuery) return
        val results = ArrayList<Found>()
        val uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL)
        runCatching {
            context.contentResolver.query(
                uri,
                arrayOf(MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.DISPLAY_NAME,
                    MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.Files.FileColumns.MIME_TYPE),
                "${MediaStore.Files.FileColumns.DISPLAY_NAME} LIKE ?",
                arrayOf("%$raw%"),
                "${MediaStore.Files.FileColumns.DATE_MODIFIED} DESC",
            )?.use { c ->
                while (c.moveToNext() && results.size < limit && raw == mediaQuery) {
                    val id = c.getLong(0)
                    val name = c.getString(1) ?: continue
                    val type = c.getInt(2)
                    val mime = c.getString(3) ?: "*/*"
                    val (icon, kind, base) = when (type) {
                        MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE -> Triple(R.drawable.ic_media_pic, "Photo", MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
                        MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO -> Triple(R.drawable.ic_media_video, "Video", MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                        MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO -> Triple(R.drawable.ic_media_music, "Audio", MediaStore.Audio.Media.EXTERNAL_CONTENT_URI)
                        else -> Triple(R.drawable.ic_media_file, "File", uri)
                    }
                    val itemUri = ContentUris.withAppendedId(base, id)
                    val found = Found(name, kind, "file:$itemUri", iconRes = icon) {
                        start(Intent(Intent.ACTION_VIEW).setDataAndType(itemUri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    }
                    if (type == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE || type == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) {
                        found.bitmap = runCatching { context.contentResolver.loadThumbnail(itemUri, Size(128, 128), null) }.getOrNull()
                    }
                    results += found
                }
            }
        }
        main.post { if (raw == mediaQuery) done(results) }
    }

    // endregion

    companion object {
        /** How long file search waits for the next letter before looking. */
        private const val MEDIA_WAIT = 200L

        /**
         * [label] with the letters that matched [raw] picked out, the way the search found them:
         * at the start of a word, as word initials, or anywhere. T9 digits match by their letters.
         */
        fun highlight(label: String, raw: String, color: Int, dim: Int = (color and 0xFFFFFF) or 0x8C000000.toInt()): CharSequence {
            if (raw.isBlank()) return label
            val t9 = Search.isT9(raw)
            val query = if (t9) raw else Search.normalizeText(raw)
            if (query.isEmpty()) return label
            // Letters and digits of the label, each with its place in the label.
            val chars = label.withIndex().filter { it.value.isLetterOrDigit() }
            fun key(c: Char): Char {
                val plain = java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFD)[0].lowercaseChar()
                return if (t9) Search.toDigits(plain.toString())[0] else plain
            }
            val keys = chars.map { key(it.value) }.joinToString("")
            val wordStarts = chars.indices.filter { i ->
                val at = chars[i].index
                at == 0 || !label[at - 1].isLetterOrDigit() || (label[at].isUpperCase() && label[at - 1].isLowerCase())
            }
            val picked: List<Int> = run {
                // A word that starts with the query, else the query anywhere, else word initials.
                wordStarts.firstOrNull { keys.startsWith(query, it) }?.let { s -> return@run (s until s + query.length).toList() }
                keys.indexOf(query).takeIf { it >= 0 }?.let { s -> return@run (s until s + query.length).toList() }
                if (query.length <= wordStarts.size) {
                    for (first in 0..wordStarts.size - query.length) {
                        val run = wordStarts.subList(first, first + query.length)
                        if (run.withIndex().all { (i, s) -> keys[s] == query[i] }) return@run run
                    }
                }
                emptyList()
            }
            val span = SpannableString(label)
            // The rest of the name steps back so the matched letters stand out.
            if (picked.isNotEmpty()) span.setSpan(ForegroundColorSpan(dim), 0, label.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            picked.forEach { i ->
                val at = chars[i].index
                span.setSpan(ForegroundColorSpan(color), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                span.setSpan(StyleSpan(Typeface.BOLD), at, at + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            return span
        }
    }
}

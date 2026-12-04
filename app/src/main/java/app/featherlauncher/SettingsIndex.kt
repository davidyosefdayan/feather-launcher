package app.featherlauncher

import android.content.Context
import android.content.Intent
import app.featherlauncher.SettingsActivity.Page

/**
 * Every Feather setting, in one list that the search in Settings and Smart Search both use.
 * A new setting only needs adding here to be found in both.
 */
object SettingsIndex {
    class Entry(
        /** Stays the same from version to version: Smart Search learns which results are picked by it. */
        val id: String,
        /** As the row on its page shows it. */
        val title: String,
        /** The page it's on; [Page.MAIN] for the main Settings page. Null: the Wallpaper screen. */
        val page: Page?,
        /** The heading over it on its page, if any. */
        val section: String? = null,
        /** Other words people might type for it. */
        extra: String = "",
        /**
         * The text to look for on the page to show it, in order: a row's title, or a heading for a
         * whole group. The later ones stand in when the row is hidden (Show in Hebrew is only there
         * with the Hebrew calendar, so Second calendar is shown instead).
         */
        val anchors: List<String> = listOf(title),
        /** The whole page rather than one row on it. */
        val isPage: Boolean = false,
    ) {
        val titleWords = Search.words(title)
        val titleDigits = titleWords.map(Search::toDigits)
        val extraWords = Search.words(extra)
        val extraDigits = extraWords.map(Search::toDigits)

        /** Where it is, for the line under it in results: "Calendar and times › At a glance". */
        val path: String get() = if (isPage) "" else
            listOfNotNull(if (page == null) "Wallpaper" else page.title.takeIf { page != Page.MAIN }, section).joinToString(" › ")

        /** The icon of the main Settings row it's under. */
        val icon get() = iconOf(page, id)
    }

    /** The icon each area has on the main Settings page. */
    fun iconOf(page: Page?, id: String = "") = when (page) {
        null -> R.drawable.ic_wallpaper
        Page.APPEARANCE -> R.drawable.ic_palette
        Page.HOME, Page.GRID -> R.drawable.ic_home
        Page.APP_LIST -> R.drawable.ic_app_list
        Page.CALENDAR -> R.drawable.ic_calendar
        Page.KEYS, Page.SHORTCUT -> R.drawable.ic_keyboard
        Page.KEYBOARD, Page.WORDS -> R.drawable.ic_text_fields
        Page.SEARCH -> R.drawable.ic_search
        Page.LIMITS, Page.LIMIT -> R.drawable.ic_hourglass
        Page.NOTIFICATIONS, Page.FILTER, Page.NOTIFICATION_HISTORY -> R.drawable.ic_notification
        Page.HIDDEN -> R.drawable.ic_visibility_off
        Page.FEEDBACK -> R.drawable.ic_message
        Page.PERMISSIONS -> R.drawable.ic_lock
        Page.SHARE -> R.drawable.ic_share
        Page.MAIN, Page.FIND -> when (id) {
            "backup" -> R.drawable.ic_history
            "updates", "beta" -> R.drawable.ic_arrow_downward
            "phone_settings" -> R.drawable.ic_settings
            "setup" -> R.drawable.ic_refresh
            else -> R.drawable.ic_settings
        }
    }

    /**
     * Each row's icon color on the main Settings page, as Smart Launcher gives each of its settings
     * one. All the same strength, so none shouts; rows next to each other differ. A hue, or -1 for
     * gray (Phone settings, which is the phone's, not Feather's).
     */
    private fun hueOf(page: Page?, id: String = "") = when (page) {
        null -> 145f
        Page.APPEARANCE -> 28f
        Page.HOME, Page.GRID -> 212f
        Page.APP_LIST -> 265f
        Page.CALENDAR -> 212f
        Page.KEYS, Page.SHORTCUT -> 322f
        Page.KEYBOARD, Page.WORDS -> 172f
        Page.SEARCH -> 186f
        Page.LIMITS, Page.LIMIT -> 40f
        Page.NOTIFICATIONS, Page.FILTER, Page.NOTIFICATION_HISTORY -> 8f
        Page.HIDDEN -> 255f
        Page.FEEDBACK -> 172f
        Page.PERMISSIONS -> 40f
        Page.SHARE -> 280f
        Page.MAIN, Page.FIND -> when (id) {
            "backup" -> 190f
            "updates", "beta" -> 145f
            "setup" -> 212f
            else -> -1f
        }
    }

    fun colorOf(p: Palette, page: Page?, id: String = ""): Int {
        val hue = hueOf(page, id)
        if (hue < 0) return p.textSecondary
        return if (p.dark) Palette.hsl(hue, 0.72f, 0.68f) else Palette.hsl(hue, 0.66f, 0.46f)
    }

    private fun page(id: String, page: Page?, extra: String) = Entry(id, page?.title ?: "Wallpaper", page, extra = extra, isPage = true)

    val entries: List<Entry> = listOf(
        // The main page's own rows, and the pages it opens.
        page("appearance", Page.APPEARANCE, "look style colors colours"),
        page("wallpaper", null, "background picture photo image"),
        page("home", Page.HOME, "home page layout"),
        page("app_list", Page.APP_LIST, "app drawer all apps menu"),
        page("calendar", Page.CALENDAR, "date time clock jewish zmanim"),
        page("keys", Page.KEYS, "buttons keypad gestures shortcuts"),
        page("keyboard", Page.KEYBOARD, "typing input"),
        page("search", Page.SEARCH, "smart search find"),
        page("limits", Page.LIMITS, "screen time focus block lock restrict"),
        page("notifications", Page.NOTIFICATIONS, "alerts filters"),
        page("hidden", Page.HIDDEN, "hide private secret"),
        page("feedback", Page.FEEDBACK, "report problem bug suggestion contact help"),
        page("share", Page.SHARE, "send friend give bluetooth quick share qr code link invite download apk"),
        Entry("backup", "Backup and restore", Page.MAIN, extra = "save export import transfer new phone"),
        Entry("updates", "Updates", Page.MAIN, extra = "update new version check upgrade"),
        Entry("beta", "Get beta updates", Page.MAIN, extra = "test builds", anchors = listOf("Updates")),
        Entry("phone_settings", "Phone settings", Page.MAIN, extra = "android system"),
        Entry("setup", "Run setup again", Page.MAIN, extra = "welcome onboarding start first run tutorial"),

        // Permissions: what Feather is allowed to do, each row named as it shows.
        page("permissions", Page.PERMISSIONS, "access allow allowed permission privacy"),
        Entry("permission_home", "Default home app", Page.PERMISSIONS, extra = "launcher home screen set access permission",
            anchors = listOf("Default home app", "Set Feather Launcher as your home app")),
        Entry("permission_accessibility", "Accessibility", Page.PERMISSIONS, extra = "access allow permission accessibility service keys limits"),
        Entry("permission_notification_access", "Notification access", Page.PERMISSIONS, extra = "access allow permission notification listener badges"),
        Entry("permission_contacts", "Contacts", Page.PERMISSIONS, extra = "access allow permission people"),
        Entry("permission_call_history", "Call history", Page.PERMISSIONS, extra = "access allow permission calls log recent"),
        Entry("permission_phone_calls", "Phone calls", Page.PERMISSIONS, extra = "access allow permission call dial"),
        *listOfNotNull(
            // Android 13 and newer ask before an app shows notifications.
            Entry("permission_notifications", "Notifications", Page.PERMISSIONS, extra = "access allow permission alerts update notifications")
                .takeIf { android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU },
        ).toTypedArray(),
        Entry("permission_calendar", "Calendar", Page.PERMISSIONS, extra = "access allow permission events"),
        Entry("permission_location", "Location", Page.PERMISSIONS, extra = "access allow permission weather place gps"),
        Entry("permission_media", "Photos and media", Page.PERMISSIONS, extra = "access allow permission pictures videos music storage files"),
        Entry("permission_install", "Install updates", Page.PERMISSIONS, extra = "access allow permission unknown apps sources install"),

        // Appearance.
        Entry("theme", "Theme", Page.APPEARANCE, extra = "dark mode light night black white"),
        Entry("accent", "Accent color", Page.APPEARANCE, "Home screen colors", extra = "colour tint highlight material you"),
        Entry("home_color", "Home color", Page.APPEARANCE, "Home screen colors", extra = "colour dock widgets app list background tone panel"),
        Entry("see_through", "See-through", Page.APPEARANCE, "Home screen colors", extra = "transparency transparent opacity blur glass"),
        Entry("icon_shape", "Icon shape", Page.APPEARANCE, "Icons", "round square circle squircle"),
        Entry("icon_style", "Icon style", Page.APPEARANCE, "Icons", "themed dark light tinted monochrome"),
        Entry("badges", "Notification badges", Page.APPEARANCE, "Icons", "dots counts unread"),

        // Wallpaper.
        Entry("change_wallpaper", "Change wallpaper", null, extra = "background picture photo"),
        Entry("photo_shuffle", "Photo Shuffle", null, extra = "slideshow change photos automatically rotate"),
        Entry("dim_wallpaper", "Dim wallpaper when dark mode is on", null, extra = "darken night"),
        Entry("wallpaper_apps", "Other wallpaper apps", null, extra = "live wallpapers"),

        // Home screen.
        Entry("app_grid", "App grid", Page.HOME, extra = "columns rows size icons bigger smaller layout"),
        Entry("dock", "Dock", Page.HOME, extra = "bottom row favorites bar"),
        Entry("app_names", "App names", Page.HOME, extra = "labels text font under icons"),

        // App list.
        Entry("app_list_style", "App list style", Page.APP_LIST, extra = "categories all apps tabs", anchors = listOf("Style")),
        Entry("show_apps_as", "Show apps as", Page.APP_LIST, extra = "grid list"),

        // Calendar and times.
        Entry("location", "Location", Page.CALENDAR, extra = "city place where weather gps"),
        Entry("second_calendar", "Second calendar", Page.CALENDAR, "Date", "hebrew jewish date hijri islamic chinese"),
        Entry("hebrew_text", "Show in Hebrew", Page.CALENDAR, "Date", "hebrew letters", anchors = listOf("Show in Hebrew", "Second calendar")),
        Entry("daily_times", "Times", Page.CALENDAR, "Daily times", "zmanim sunrise sunset shkiah"),
        Entry("sof_zman", "Sof zman Shema and Tefila", Page.CALENDAR, "Daily times", "shma magen avraham gra",
            anchors = listOf("Sof zman Shema and Tefila", "Times")),
        Entry("candle_minutes", "Candle lighting", Page.CALENDAR, "Daily times", "shabbos shabbat candles minutes before shkiah",
            anchors = listOf("Candle lighting", "Times")),
        Entry("todays_times", "Today's zmanim", Page.CALENDAR, "Daily times", "today times sunrise sunset",
            anchors = listOf("Today's zmanim", "Today's times", "Times")),
        Entry("glance_weather", "Weather", Page.CALENDAR, "At a glance", "temperature forecast"),
        Entry("glance_holidays", "Holidays", Page.CALENDAR, "At a glance", "yom tov chag",
            anchors = listOf("Holidays", "Second calendar")),
        Entry("glance_parsha", "Parsha of the week", Page.CALENDAR, "At a glance", "parasha parshah sedra torah portion",
            anchors = listOf("Parsha of the week", "Second calendar")),
        Entry("glance_omer", "Omer", Page.CALENDAR, "At a glance", "sefirat haomer sefira count",
            anchors = listOf("Omer", "Second calendar")),
        Entry("glance_daf", "Daf Yomi", Page.CALENDAR, "At a glance", "gemara talmud",
            anchors = listOf("Daf Yomi", "Second calendar")),
        Entry("next_event", "Next event", Page.CALENDAR, "Up next", "calendar appointments meetings agenda"),
        Entry("next_alarm", "Next alarm", Page.CALENDAR, "Up next", "alarm clock wake"),
        Entry("next_candles", "Candle lighting", Page.CALENDAR, "Up next", "shabbos shabbat candles",
            anchors = listOf("Candle lighting", "Second calendar")),
        Entry("coming_holidays", "Coming holidays", Page.CALENDAR, "Up next", "upcoming yom tov chag",
            anchors = listOf("Coming holidays", "Second calendar")),
        Entry("next_zman", "Next zman", Page.CALENDAR, "Up next", "sunrise sunset",
            anchors = listOf("Next zman", "Next sunrise or sunset")),

        // Gestures and keys.
        Entry("swipe_down", "Swipe down", Page.KEYS, "Gestures", "gesture pull down notifications smart search"),
        Entry("key_shortcuts", "Key shortcuts", Page.KEYS, "Shortcuts", "buttons press hold double flashlight torch add shortcut",
            anchors = listOf("Shortcuts")),
        Entry("number_keys", "Number keys", Page.KEYS, extra = "speed dial quick dial hold digits numbers"),

        // Keyboard.
        Entry("feather_keyboard", "Feather Keyboard", Page.KEYBOARD, extra = "turn on use keyboard input",
            anchors = listOf("Keyboard", "Use Feather Keyboard", "Turn on Feather Keyboard")),
        Entry("keyboard_languages", "Keyboard languages", Page.KEYBOARD, extra = "english hebrew yiddish language", anchors = listOf("Languages")),
        Entry("vibrate_keys", "Vibrate on key press", Page.KEYBOARD, "Typing", "haptic vibration feedback"),
        Entry("swipe_typing", "Swipe to type", Page.KEYBOARD, "Typing", "glide gesture typing"),
        Entry("your_words", "Your words", Page.KEYBOARD, "Words", "dictionary personal added words"),
        Entry("forget_words", "Forget learned words", Page.KEYBOARD, "Words", "clear reset predictions suggestions"),
        Entry("t9_keypad", "T9 keypad", Page.KEYBOARD, "Number keys", "predictive multi tap typing"),

        // Search.
        Entry("search_results", "Show in results", Page.SEARCH, extra = "top match call contacts apps shortcuts files web sections"),
        Entry("search_history", "Clear search history", Page.SEARCH, extra = "forget delete learned"),

        // App limits.
        Entry("limit_changes", "Changes allowed", Page.LIMITS, "Changing limits", "lock pin wait strict protect"),
        Entry("limit_wait", "Wait before changing limits", Page.LIMITS, "Changing limits", "delay",
            anchors = listOf("Wait before changing limits", "Changes allowed")),

        // Notifications.
        Entry("notification_filters", "Notification filters", Page.NOTIFICATIONS, "Filters", "hide mute block words add filter",
            anchors = listOf("Filters")),
        Entry("hidden_notifications", "Hidden notifications", Page.NOTIFICATIONS, "History", "blocked history"),

        // Hidden apps.
        Entry("hidden_pin", "PIN for hidden apps", Page.HIDDEN, extra = "password lock code", anchors = listOf("PIN")),
    )

    fun find(id: String) = entries.firstOrNull { it.id == id }

    /**
     * Settings matching [raw], best first, the way Smart Search matches: from the start of the
     * title or one of its words, or its initials, or anywhere in it; then the other words people
     * might type for it. T9 digits match by their letters. A typed word a letter off still
     * matches, after everything else.
     */
    fun search(raw: String): List<Entry> {
        val t9 = Search.isT9(raw)
        val query = if (t9) raw else Search.normalizeText(raw)
        if (query.isEmpty()) return emptyList()
        return entries.mapIndexedNotNull { i, e ->
            score(query, if (t9) e.titleDigits else e.titleWords, if (t9) e.extraDigits else e.extraWords)?.let { Triple(e, it, i) }
        }.sortedWith(compareBy({ it.second }, { it.third })).map { it.first }
    }

    /**
     * Lower is better, null for no match. One of the other words typed in full comes just after
     * the start of the title ("dark" finds Theme before Dim wallpaper when dark mode is on).
     */
    fun score(query: String, title: List<String>, extra: List<String>): Int? {
        val inTitle = Search.score(query, title)
        if (inTitle == 0) return 0
        if (query in extra) return 1
        inTitle?.let { return 2 * it }
        // Other words count from their start only: a few letters inside one would match too much.
        when (Search.score(query, extra)) {
            0, 1 -> return 5
            2 -> return 7
        }
        // Not for number keys: with only eight keys to tell letters apart, one off matches too much.
        if (Search.isT9(query)) return null
        if (nearly(query, title)) return 8
        if (nearly(query, extra)) return 9
        return null
    }

    /** Whether [query] is one letter off (missing, extra, wrong or swapped) the start of one of [words]. */
    private fun nearly(query: String, words: List<String>): Boolean {
        if (query.length < 4) return false
        return words.any { w -> w.length >= query.length - 1 && oneOff(query, w) }
    }

    /** Whether [query] is within one change of [word] or of a start of it. */
    private fun oneOff(query: String, word: String): Boolean {
        // The start of the word as long as the query, give or take a letter.
        for (len in maxOf(1, query.length - 1)..minOf(word.length, query.length + 1)) {
            if (distance(query, word.substring(0, len)) <= 1) return true
        }
        return false
    }

    /** Edits between [a] and [b], a swap of two letters side by side counting as one. */
    private fun distance(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }

    /** Opens [entry] from outside Settings (Smart Search): its page, with the row shown. */
    fun intent(context: Context, entry: Entry): Intent =
        if (entry.page == null) Intent(context, WallpaperActivity::class.java)
        else Intent(context, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_SETTING, entry.id)
}

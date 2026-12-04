package app.featherlauncher

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/** The launcher's settings, as a full page. Quick, in-context options stay in sheets on the home screen. */
class SettingsActivity : Activity() {
    internal lateinit var prefs: Prefs
    internal lateinit var repo: AppRepository
    /** Apps the pickers on these pages offer: hidden apps stay out of sight here too. */
    internal val visibleApps get() = repo.apps.filter { it.key !in prefs.hidden }
    internal lateinit var palette: Palette
    internal lateinit var root: FrameLayout
    internal lateinit var overlays: Overlays
    internal lateinit var content: LinearLayout
    private lateinit var scroll: ScrollView
    private var insets = Rect()

    /** Each feature has its own page; the main page links to them. */
    enum class Page(val title: String) {
        MAIN("Settings"), APPEARANCE("Appearance"), HOME("Home screen"), GRID("App grid"), APP_LIST("App list"), CALENDAR("Calendar and times"), KEYS("Gestures and keys"), SEARCH("Search"),
        LIMITS("App limits"), LIMIT("App limit"), NOTIFICATIONS("Notifications"), HIDDEN("Hidden apps"), SHORTCUT("Shortcut"),
        FILTER("Filter"), NOTIFICATION_HISTORY("Hidden notifications"), KEYBOARD("Keyboard"), WORDS("Your words"), FEEDBACK("Send feedback"),
        FIND(SettingsSearch.HINT),
        PERMISSIONS("Permissions"),
        SHARE("Share Feather"),
    }

    /** What's typed in Search settings, kept while the page is drawn again. */
    internal var findQuery = ""
    /** Search settings was opened from the keypad: the keys type into it, with no on-screen keyboard. */
    internal var findFromKeypad = false
    /** The setting last opened from Search settings, which has the keypad's highlight on coming back. */
    internal var findPicked: String? = null
    /** The page a setting was opened on from Search settings: Back there goes back to the results. */
    private var findOpened: Page? = null
    /** Opened from Smart Search to a page behind the hidden apps PIN: asked once the page is up. */
    private var askPinFor: SettingsIndex.Entry? = null
    /** The setting to show once its page is drawn. */
    private var showing: SettingsIndex.Entry? = null
    internal val insetTop get() = insets.top

    /** The notification filter open in its editor, and whether it's a new one. */
    internal var filterDraft: NotificationFilter? = null
    internal var filterIsNew = false
    /** The filter as it was when its editor opened, to tell whether leaving would lose changes. */
    internal var filterOriginal: NotificationFilter? = null

    /** What's typed on Send feedback, kept while the page is drawn again and until it's sent or discarded. */
    internal var feedbackDraft = ""
    /** Puts the cursor in the message box when Send feedback opens, not each time it's drawn again. */
    internal var feedbackFocus = false
    internal val feedbackOpen get() = current == Page.FEEDBACK

    /** The app limit open on its page. */
    internal var limitId: Long? = null

    /** The key shortcut open in the editor. */
    internal var draft: ShortcutDraft? = null
    /** Set while a sheet waits for a key to be pressed; gets the key, or two pressed together. */
    internal var keyCapture: ((List<Int>) -> Unit)? = null
        set(value) {
            field = value
            LauncherService.captureKeys = if (value != null) ::captureKey else null
            // Android 16 and newer hand Back to back handlers, not as a key; while a key is being
            // chosen, this one takes it so Back can be chosen too (on a phone without a power
            // button, double pressing it can lock the screen). Older Android sends Back as a key,
            // caught below.
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
            if (value != null) onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_OVERLAY, captureBack)
            else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(captureBack)
        }
    private val captureBack by lazy { android.window.OnBackInvokedCallback { keyCapture?.invoke(listOf(KeyEvent.KEYCODE_BACK)) } }
    /** Keys down during a capture, in the order they were pressed. */
    private val captured = ArrayList<Int>()
    private var onContactPicked: ((number: String, name: String?) -> Unit)? = null

    /** Opens the phone's contact picker for a phone number. */
    internal fun pickContact(onPicked: (number: String, name: String?) -> Unit) {
        onContactPicked = onPicked
        @Suppress("DEPRECATION")
        startActivityForResult(Intent(Intent.ACTION_PICK, android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI), REQUEST_CONTACT)
    }

    @Deprecated("Platform Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        // Once onResume has redrawn the page: a sheet opened before that (Restore this backup?)
        // would be wiped away with it.
        root.post { onResult(requestCode, resultCode, data) }
    }

    private fun onResult(requestCode: Int, resultCode: Int, data: Intent?) {
        val uri = data?.data
        if (resultCode == RESULT_OK && uri != null) {
            if (requestCode == REQUEST_BACKUP) return saveBackup(uri)
            if (requestCode == REQUEST_RESTORE) return confirmRestore(uri)
        }
        if (requestCode != REQUEST_CONTACT || resultCode != RESULT_OK) return
        val (number, name) = KeySettings.readPicked(this, data) ?: return
        onContactPicked?.invoke(number, name)
        onContactPicked = null
    }

    private var current = Page.MAIN
    private var openedDirectly = false

    /** Scroll positions of the pages behind the open one. */
    private val scrolls = HashMap<Page, Int>()

    internal fun open(next: Page) {
        scrolls[current] = scroll.scrollY
        if (current == Page.FIND && next != Page.FIND) getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(root.windowToken, 0)
        if (next == Page.FIND) findOpened = null
        // Going back up returns to where that page was scrolled; a page opened afresh starts at the top.
        if (next == Page.MAIN) scrolls.keys.retainAll(setOf(Page.MAIN))
        if (next == Page.SHORTCUT || next == Page.FILTER || next == Page.NOTIFICATION_HISTORY) scrolls.remove(next)
        current = next
        build(scrolls[next] ?: 0)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.setDecorFitsSystemWindows(false)
        prefs = Prefs(this)
        repo = Launcher.repo(this)
        // Opened straight to one page (from the clock's menu, say); Back then closes Settings.
        intent.getStringExtra(EXTRA_PAGE)?.let { name -> Page.entries.firstOrNull { it.name == name }?.let { current = it; openedDirectly = true } }
        // Opened from Smart Search: the setting picked, on its page. Hidden apps ask for their PIN first.
        intent.getStringExtra(EXTRA_SETTING)?.let(SettingsIndex::find)?.let { entry ->
            openedDirectly = true
            val page = entry.page ?: Page.MAIN
            if (page == Page.HIDDEN && prefs.hiddenPin != null) askPinFor = entry
            else {
                current = page
                if (!entry.isPage) showing = entry
                if (page == Page.FEEDBACK) feedbackFocus = true
            }
        }
        // Holding a number with no shortcut opens a new one for it; leaving goes back home.
        intent.getIntExtra(EXTRA_HOLD_KEY, 0).takeIf { it != 0 }?.let { key ->
            draft = ShortcutDraft(key, press = Press.LONG)
            current = Page.SHORTCUT
            openedDirectly = true
        }
        root = FrameLayout(this)
        overlays = Overlays(root) { palette }
        setContentView(root)

        // Newer Android sends Back here instead of as a key press.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { onBack() }
        root.setOnApplyWindowInsetsListener { _, windowInsets ->
            val bars = windowInsets.getInsets(WindowInsets.Type.systemBars())
            val next = Rect(bars.left, bars.top, bars.right, bars.bottom)
            overlays.imeBottom = windowInsets.getInsets(WindowInsets.Type.ime()).bottom
            // Only a change in the system bars needs a redraw; the keyboard opening must not
            // rebuild the page, or it would close the sheet being typed into.
            if (next != insets) {
                insets = next
                overlays.insets = insets
                build()
            }
            windowInsets
        }
        // The page is first drawn once the system bars' insets arrive, just before the first frame;
        // building it here too would only be thrown away.
        root.post { if (!::content.isInitialized) build() }
        askPinFor?.let { entry -> root.post { openSetting(entry) } }
        if (intent.getBooleanExtra(EXTRA_UPDATE, false)) root.post { updatesSheet() }
    }

    override fun onStop() {
        super.onStop()
        // Unlocking changes to app limits lasts until Settings is left.
        AppLimits.get(this).lockAgain()
        // Left while waiting for a key (Home, or the screen turned off): stop waiting, or the
        // shortcuts would stay off in every app, since Home also closes this page.
        if (keyCapture != null) {
            captured.clear()
            overlays.dismiss()
            keyCapture = null
            LauncherService.capturing = false
        }
    }

    private var resumed = false

    override fun onResume() {
        super.onResume()
        // Default home app may have been changed in system settings. Not on opening, when it was just built.
        if (resumed && ::content.isInitialized) build()
        resumed = true
        if (Updates.get(this).takeInstallPermission()) root.post { updatesSheet(installNow = true) }
    }

    /** Draws the whole page from the current settings; called again after every change. */
    internal fun build(scrollTo: Int? = null) {
        palette = Palette.feather(this, prefs.themeMode)
        val p = palette
        val scrollY = scrollTo ?: if (::scroll.isInitialized) scroll.scrollY else 0
        root.removeAllViews()
        root.setBackgroundColor(p.surface)
        window.insetsController?.setSystemBarsAppearance(
            if (p.dark) 0 else WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
        )

        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = if (current == Page.FIND) SettingsSearch(this).header(p) else header(p)
        topBar = header
        page.addView(header)
        val tint = Ui.scrollTint(header, p.surface, p.surfaceScrolled)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, insets.bottom + dp(Ui.SPACE_XL))
        }
        scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
            setOnScrollChangeListener { _, _, y, _, _ -> tint(y > 0) }
        }
        page.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        when (current) {
            Page.MAIN -> main(p)
            Page.APPEARANCE -> appearance(p)
            Page.HOME -> HomeSettings(this).build(p)
            Page.GRID -> HomeSettings(this).buildGrid(p)
            Page.APP_LIST -> appList(p)
            Page.KEYS -> KeySettings(this).build(p)
            Page.SHORTCUT -> KeySettings(this).buildEditor(p)
            Page.NOTIFICATIONS -> NotificationSettings(this).build(p)
            Page.FILTER -> NotificationSettings(this).buildFilter(p)
            Page.NOTIFICATION_HISTORY -> NotificationSettings(this).buildHistory(p)
            Page.HIDDEN -> hidden(p)
            Page.SEARCH -> search(p)
            Page.CALENDAR -> CalendarSettings(this).build(p)
            Page.LIMITS -> LimitSettings(this).build(p)
            Page.LIMIT -> LimitSettings(this).buildLimit(p)
            Page.KEYBOARD -> KeyboardPage(this).build(p)
            Page.WORDS -> KeyboardPage(this).buildWords(p)
            Page.FEEDBACK -> FeedbackSettings(this).build(p)
            Page.FIND -> SettingsSearch(this).build(p)
            Page.PERMISSIONS -> permissions(p)
            Page.SHARE -> ShareFeather(this).build(p)
        }
        // Back where it was before the first frame shows, so the rebuilt page doesn't flash at the top.
        scroll.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                scroll.viewTreeObserver.removeOnPreDrawListener(this)
                if (scrollY > 0) header.setBackgroundColor(p.surfaceScrolled)
                scroll.scrollTo(0, scrollY)
                return true
            }
        })
        showing?.let {
            showing = null
            SettingsSearch(this).show(it, p)
        }
    }

    /** Opens Search settings with [typed] in it. */
    internal fun openFind(typed: String, fromKeypad: Boolean) {
        findQuery = typed
        findFromKeypad = fromKeypad
        findPicked = null
        open(Page.FIND)
    }

    /**
     * Opens the page [entry] is on and shows it there. Hidden apps ask for their PIN first.
     * [fromFind]: from Search settings, where Back comes back to.
     */
    internal fun openSetting(entry: SettingsIndex.Entry, fromFind: Boolean = false) {
        val page = entry.page ?: return startSafely(Intent(this, WallpaperActivity::class.java))
        val go = {
            findOpened = if (fromFind) page else null
            if (!entry.isPage) showing = entry
            if (page == Page.FEEDBACK) feedbackFocus = true
            open(page)
        }
        if (page == Page.HIDDEN && prefs.hiddenPin != null) PinPad.ask(this, palette, overlays, prefs.hiddenPin!!, "To change hidden apps") { go() }
        else go()
    }

    private lateinit var topBar: LinearLayout

    /** Puts the page's main action at the top right, as on every screen. */
    internal fun barAction(text: String, onClick: () -> Unit) =
        barAction(Components.actionButton(this, palette, text, onClick = onClick))

    internal fun barAction(button: View) {
        topBar.addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)))
    }

    /** The page's top bar: Back, the title, and on App grid the Apply button. */
    private fun header(p: Palette) = Components.topBar(this, p, insets.top,
        when (current) {
            Page.SHORTCUT -> if (draft?.original == null) "New shortcut" else "Edit shortcut"
            Page.FILTER -> if (filterIsNew) "New filter" else "Edit filter"
            Page.LIMIT -> limitId?.let { AppLimits.get(this).find(it) }?.name ?: current.title
            else -> current.title
        },
        // The app grid is tried out first, as on Pixel: it only changes when Apply is pressed.
        action = if (current != Page.GRID) null else Components.actionButton(this, p, "Apply") {
            gridPick?.let { prefs.homeSize = it }
            gridPick = null
            open(Page.HOME)
        },
        logo = current == Page.MAIN,
    ) { back() }

    /** The app grid size picked on its page, until Apply (null: the one in use). */
    internal var gridPick: HomeSize? = null

    /** Back: takes a digit off the PIN pad, or closes what's open, or goes back a page. */
    private fun onBack() {
        if (PinPad.active?.takeIf { overlays.isShowing }?.back() == true) return
        // On the search page from the keypad, Back takes off the last letter, as in Smart Search.
        if (!overlays.isShowing && current == Page.FIND && findFromKeypad && findQuery.isNotEmpty() &&
            SettingsSearch(this).type(null, delete = true)) return
        if (!overlays.dismiss()) back()
    }

    /** Leaves the shortcut editor, back to where it was opened from. */
    internal fun closeEditor() {
        draft = null
        if (openedDirectly) finish() else open(Page.KEYS)
    }

    internal fun back() {
        // Back from a setting opened from Search settings goes back to the results.
        val up = if (current == findOpened) Page.FIND else Page.MAIN
        if (openedDirectly && current != Page.SHORTCUT && current != Page.FILTER && current != Page.FIND && up != Page.FIND) return finish()
        when (current) {
            Page.MAIN -> if (up == Page.FIND) open(Page.FIND) else finish()
            Page.FIND -> {
                findQuery = ""
                open(Page.MAIN)
            }
            // Leaving the editor without saving drops the changes: asked first, if there are any.
            Page.SHORTCUT -> {
                val leave = ::closeEditor
                val d = draft
                if (d?.changed == true) confirm("Discard changes?", if (d.original == null) "This shortcut won't be added." else "Your changes to this shortcut won't be saved.",
                    "Discard", "Keep editing", leave)
                else leave()
            }
            Page.FILTER -> {
                val leave = {
                    filterDraft = null
                    open(Page.NOTIFICATIONS)
                }
                if (filterDraft != null && filterDraft != filterOriginal) {
                    confirm("Discard changes?", if (filterIsNew) "This filter won't be added." else "Your changes to this filter won't be saved.",
                        "Discard", "Keep editing", leave)
                } else leave()
            }
            Page.NOTIFICATION_HISTORY -> {
                filterDraft = null
                open(Page.NOTIFICATIONS)
            }
            Page.LIMIT -> open(Page.LIMITS)
            // Leaving with a message typed asks first, as editors do.
            Page.FEEDBACK -> {
                val leave = {
                    feedbackDraft = ""
                    open(up)
                }
                if (feedbackDraft.isNotBlank()) confirm("Discard feedback?", "Your message won't be sent.", "Discard", "Keep editing", leave)
                else leave()
            }
            Page.GRID -> {
                gridPick = null
                open(Page.HOME)
            }
            Page.WORDS -> open(Page.KEYBOARD)
            else -> open(up)
        }
    }

    /** Asks before something that can't be undone, like leaving an editor with changes in it. */
    internal fun confirm(title: String, message: String, action: String, keep: String, onConfirm: () -> Unit) {
        val p = palette
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Ui.SPACE_XL), 0, dp(Ui.SPACE_XL), dp(Ui.SPACE_L))
            addView(TextView(this@SettingsActivity).apply {
                text = message
                style(TextStyle.Body, p.textSecondary)
            })
            addView(Components.pillButton(this@SettingsActivity, action, p.danger, p.onAccent) {
                overlays.dismiss()
                onConfirm()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(Ui.SPACE_L) })
            addView(Components.pillButton(this@SettingsActivity, keep, p.surfaceHigh, p.text) { overlays.dismiss() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(Ui.SPACE_S) })
        }
        overlays.showSheet(title, column)
    }

    /** The main page: one row per area, each showing what it's set to, opening its own page. */
    private fun main(p: Palette) {
        content.addView(SettingsSearch(this).bar(p))
        // Only being the home screen is offered here; everything else is asked for on the page
        // of the feature that needs it, when it's turned on.
        if (!Setup.isHome(this)) {
            content.addView(spacer())
            content.addView(Components.group(this, p, listOf(Setup.row(this, p, Setup.HOME))))
        }
        Updates.get(this).available?.let { release ->
            content.addView(spacer())
            content.addView(updateCard(p, release))
        }
        val limitsOn = AppLimits.get(this).limits.filter { it.enabled }
        val hiddenCount = prefs.hidden.size
        val keyCount = KeyShortcuts.get(this).list.size
        // How everything looks; then the places Feather draws (home screen, app list, search);
        // then what Feather does; then Feather itself.
        content.addView(spacer())
        content.addView(Components.group(this, p, listOf(
            pageRow(p, Page.APPEARANCE,
                "${prefs.themeMode.label} · ${if (prefs.homeColor == 0 && prefs.accentColor == 0) "Colors from wallpaper" else "Your colors"}"),
            // A page of its own, next to Appearance, as on Pixel, Samsung and iPhone.
            Components.row(this, p, SettingsIndex.iconOf(null), "Wallpaper", subtitle = CurrentWallpaper.name(this),
                chevron = true, inset = Ui.SPACE_L, iconColor = SettingsIndex.colorOf(p, null)) {
                startActivity(Intent(this, WallpaperActivity::class.java))
            },
        )))
        content.addView(spacer())
        content.addView(Components.group(this, p, listOf(
            pageRow(p, Page.HOME, prefs.homeSize.label + if (prefs.showDock) "" else " · Dock off"),
            pageRow(p, Page.APP_LIST,
                "${if (prefs.drawerCategories) "Categories" else "All apps"} · ${if (prefs.drawerGrid) "Grid" else "List"}"),
            pageRow(p, Page.SEARCH, SearchSection.entries.filter { prefs.searchShows(it) }.let { on ->
                when (on.size) { SearchSection.entries.size -> "All results"; 0 -> "Off"; else -> on.joinToString(", ") { it.title } }
            }),
        )))
        content.addView(spacer())
        content.addView(Components.group(this, p, listOf(
            pageRow(p, Page.CALENDAR, listOfNotNull(
                prefs.chosenPlace?.name ?: "Current location",
                prefs.secondCalendar.takeIf { it != SecondCalendar.NONE }?.let { "${it.label} date" },
                if (prefs.dailyZmanim) "Zmanim" else "Sunrise and sunset",
            ).joinToString(" · ")),
            pageRow(p, Page.KEYS,
                "Swipe down for ${if (prefs.swipeDownSearch) "Smart Search" else "notifications"}" +
                    when (keyCount) { 0 -> ""; 1 -> " · 1 shortcut"; else -> " · $keyCount shortcuts" }),
            pageRow(p, Page.KEYBOARD, when {
                !app.featherlauncher.keyboard.KeyboardSettings.isEnabled(this) -> "Off"
                !app.featherlauncher.keyboard.KeyboardSettings.isSelected(this) -> "Not in use"
                else -> app.featherlauncher.keyboard.KeyboardSettings(this).languages.joinToString(", ") { it.englishName }
            }),
            pageRow(p, Page.NOTIFICATIONS, NotificationFilters.get(this).filters.count { it.enabled }.let {
                if (it == 0) "No filters" else if (it == 1) "1 filter" else "$it filters"
            }),
            pageRow(p, Page.LIMITS,
                if (limitsOn.isEmpty()) "Off" else limitsOn.joinToString(", ") { it.name }),
            pageRow(p, Page.HIDDEN,
                (if (hiddenCount == 0) "None" else "$hiddenCount apps") + if (prefs.hiddenPin != null) " · PIN on" else ""),
        )))
        system(p)
        content.addView(Components.logo(this, p, 30).apply {
            (layoutParams as LinearLayout.LayoutParams).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(Ui.SPACE_XL) }
        })
        content.addView(TextView(this).apply {
            text = "Version ${packageManager.getPackageInfo(packageName, 0).versionName}"
            style(TextStyle.Caption, p.textTertiary)
            gravity = Gravity.CENTER
            setPadding(0, dp(Ui.SPACE_S), 0, 0)
        })
    }

    /**
     * At the top of Settings while an update is waiting, like the phone's own "System update
     * available": the icon, the version, and Update, which starts it straight away.
     */
    private fun updateCard(p: Palette, release: Updates.Release): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.rounded(this@SettingsActivity, p.accentSurface, Components.GROUP_RADIUS)
        foreground = Ui.pressable(this@SettingsActivity, Components.GROUP_RADIUS)
        setPadding(dp(Ui.SPACE_L), dp(Ui.SPACE_L), dp(Ui.SPACE_L), dp(Ui.SPACE_L))
        isFocusable = true
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), 0)
        }
        addView(android.widget.ImageView(this@SettingsActivity).apply {
            setImageDrawable(getDrawable(R.mipmap.ic_launcher))
            clipToOutline = true
            background = Ui.rounded(this@SettingsActivity, 0, 12)
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        addView(LinearLayout(this@SettingsActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@SettingsActivity).apply {
                text = "Update available"
                style(TextStyle.Label, p.text)
            })
            addView(TextView(this@SettingsActivity).apply {
                text = "Feather Launcher ${release.version}"
                style(TextStyle.Secondary, p.textSecondary)
                setPadding(0, dp(2), 0, 0)
            })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(Ui.SPACE_M)
            marginEnd = dp(Ui.SPACE_S)
        })
        addView(Components.pillButton(this@SettingsActivity, "Update", p.accent, p.onAccent) { updatesSheet(installNow = true) }.apply {
            isFocusable = false
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)))
        setOnClickListener { updatesSheet() }
    }

    private fun pageRow(p: Palette, page: Page, summary: String) =
        Components.row(this, p, SettingsIndex.iconOf(page), page.title, subtitle = summary, chevron = true, inset = Ui.SPACE_L,
            iconColor = SettingsIndex.colorOf(p, page)) {
            if (page == Page.HIDDEN && prefs.hiddenPin != null) PinPad.ask(this, palette, overlays, prefs.hiddenPin!!, "To change hidden apps") { open(page) }
            else open(page)
        }

    internal fun heading(p: Palette, text: String) = TextView(this).apply {
        this.text = text
        tag = HEADING
        style(TextStyle.Title, p.text)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 17f)
        setPadding(dp(Ui.SPACE_XL), dp(Ui.SPACE_XL), dp(Ui.SPACE_XL), 0)
    }

    // Every setting is a row showing its current value; tapping it opens the choices.

    private fun appearance(p: Palette) {
        content.addView(AppearancePreview(this).build(Palette.feather(this, prefs.themeMode, prefs.colorStyle, prefs.accentColor)))
        content.addView(spacer())
        val shape = prefs.iconShape
        val look = prefs.iconLook
        content.addView(Components.group(this, p, listOf(
            Components.row(this, p, 0, "Theme", prefs.themeMode.label, chevron = true, inset = Ui.SPACE_L) {
                val pictures = listOf(OptionPicture.Kind.THEME_PHONE, OptionPicture.Kind.THEME_LIGHT, OptionPicture.Kind.THEME_DARK)
                Components.choiceSheet(this, p, overlays, "Theme", ThemeMode.entries.mapIndexed { i, mode -> mode.label to OptionPicture(this, pictures[i], p) },
                    prefs.themeMode.ordinal, previewSize = PICTURE) {
                    prefs.themeMode = ThemeMode.entries[it]
                    build()
                }
            },
        )))
        content.addView(heading(p, "Home screen colors"))
        content.addView(spacer())
        content.addView(Components.group(this, p, listOf(
            Components.row(this, p, 0, "Home color", colorName(prefs.homeColor), chevron = true, inset = Ui.SPACE_L,
                trailing = Components.dot(this, homeTone)) { homeColorSheet() },
            Components.row(this, p, 0, "Accent color", colorName(prefs.accentColor), chevron = true, inset = Ui.SPACE_L,
                trailing = Components.dot(this, userAccent)) { accentSheet() },
            Components.row(this, p, 0, "See-through", prefs.seeThrough.label, chevron = true, inset = Ui.SPACE_L) {
                Components.choiceSheet(this, p, overlays, "See-through", SeeThrough.entries.map { it.label to null }, prefs.seeThrough.ordinal) {
                    prefs.seeThrough = SeeThrough.entries[it]
                    build()
                }
            },
        )))
        content.addView(heading(p, "Icons"))
        content.addView(spacer())
        content.addView(Components.group(this, p, listOf(
            Components.row(this, p, 0, "Icon shape", shape.label, chevron = true, inset = Ui.SPACE_L,
                trailing = Components.shapeGlyph(this, shape, p.textSecondary)) {
                Components.choiceSheet(this, p, overlays, "Icon shape",
                    IconShape.entries.map { it.label to Components.shapeGlyph(this, it, p.textSecondary) }, shape.ordinal) {
                    prefs.iconShape = IconShape.entries[it]
                    repo.setShape(prefs.iconShape)
                    build()
                }
            },
            // Light, dark or tinted, or following the theme.
            Components.row(this, p, 0, "Icon style", look.label, chevron = true, inset = Ui.SPACE_L,
                trailing = lookSample(look)) {
                Components.choiceSheet(this, p, overlays, "Icon style",
                    IconLookSetting.entries.map { lookName(it) to lookSample(it) }, look.ordinal) {
                    prefs.iconLook = IconLookSetting.entries[it]
                    build()
                }
            },
            Components.toggleRow(this, p, 0, "Notification badges", prefs.notificationBadges) {
                prefs.notificationBadges = it
                // Badges come from notification access; turning them on is the moment to ask for it.
                if (it && !NotificationService.isEnabled(this)) Setup.NOTIFICATIONS.start(this)
            },
        )))
    }

    private fun lookName(look: IconLookSetting) = when (look) {
        IconLookSetting.AUTO -> "Automatic (dark with a dark theme)"
        IconLookSetting.LIGHT -> "Light"
        IconLookSetting.DARK -> "Dark"
        IconLookSetting.TINTED -> "Tinted"
    }

    /** One real app icon drawn in [look], to show what it does. */
    private fun lookSample(look: IconLookSetting): View = ImageView(this).apply {
        val sample = repo.apps.firstOrNull { it.packageName == "com.google.android.dialer" }
            ?: repo.apps.firstOrNull { it.packageName.startsWith("com.google") } ?: repo.apps.firstOrNull()
        val drawable = sample?.let { runCatching { packageManager.getApplicationIcon(it.packageName) }.getOrNull() } ?: return@apply
        val iconLook = when (look) {
            IconLookSetting.AUTO -> if (DarkMode.isDarkTheme(this@SettingsActivity, prefs)) IconLook.DARK else IconLook.NORMAL
            IconLookSetting.LIGHT -> IconLook.NORMAL
            IconLookSetting.DARK -> IconLook.DARK
            IconLookSetting.TINTED -> IconLook.TINTED
        }
        val mono = if (iconLook == IconLook.TINTED && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
            IconLooks.monochromeOf(this@SettingsActivity, sample.component) else null
        setImageBitmap(prefs.iconShape.render(drawable, dp(44), iconLook, DarkMode.tint(this@SettingsActivity, prefs), mono))
    }

    /** An app's icon as the home screen draws it now: its shape and style (for the preview on Appearance). */
    internal fun renderIcon(drawable: android.graphics.drawable.Drawable, size: Int, component: android.content.ComponentName): android.graphics.Bitmap {
        val iconLook = when (prefs.iconLook) {
            IconLookSetting.AUTO -> if (DarkMode.isDarkTheme(this, prefs)) IconLook.DARK else IconLook.NORMAL
            IconLookSetting.LIGHT -> IconLook.NORMAL
            IconLookSetting.DARK -> IconLook.DARK
            IconLookSetting.TINTED -> IconLook.TINTED
        }
        val mono = if (iconLook == IconLook.TINTED && Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
            IconLooks.monochromeOf(this, component) else null
        return prefs.iconShape.render(drawable, size, iconLook, DarkMode.tint(this, prefs), mono)
    }

    /** The accent the home screen uses, which the Accent color setting picks; Settings itself is in Feather blue. */
    private val userAccent get() = Palette.from(this, prefs.colorStyle, prefs.themeMode, prefs.accentColor).homeAccent

    /**
     * Accent color: round swatches, as Pixel shows its colors. Each shows the accent over the home
     * tone, as the clock's digits sit on a widget.
     */
    private fun accentSheet() = colorSheet("Accent color", prefs.accentColor, userAccent) { color ->
        val look = Palette.from(this, ColorStyle.WALLPAPER, prefs.themeMode, color)
        look.homeAccent to (look.piece or OPAQUE)
    }.let { show -> show { prefs.accentColor = it } }

    /**
     * Home color: the one tone of the dock, widgets, search bar, app list and search. Each swatch
     * shows that tone's two steps: the dock and widgets over the app list.
     */
    private fun homeColorSheet() = colorSheet("Home color", prefs.homeColor, homeTone, neutral = true) { color ->
        val look = Palette.from(this, prefs.colorStyle, prefs.themeMode, prefs.accentColor, homeColor = color)
        (look.piece or OPAQUE) to (look.drawer or OPAQUE)
    }.let { show -> show { prefs.homeColor = it } }

    /**
     * A sheet of colors in three groups: the wallpaper's (the first one follows the wallpaper when
     * it changes, the others keep that color), a few others, and any color on the slider.
     * [halves] gives the two colors a swatch is drawn in. Returns a function that opens it and
     * saves the picked color with the one it's given.
     */
    private fun colorSheet(title: String, chosen: Int, current: Int, neutral: Boolean = false,
                           halves: (Int) -> Pair<Int, Int>): ((Int) -> Unit) -> Unit = { save ->
        val p = palette
        fun swatch(color: Int, description: String) = Triple(color, description, halves(color))
        val pick: (Int) -> Unit = { color ->
            save(color)
            overlays.dismiss()
            build()
        }
        val wallpaper = listOf(swatch(0, "Match wallpaper")) +
            Palette.wallpaperColors(this).mapIndexed { i, c -> swatch(c, "Wallpaper color ${i + 1}") }
        val others = (if (neutral) listOf(swatch(NEUTRAL, "Neutral")) else emptyList()) +
            ACCENT_PRESETS.map { (name, hue) -> swatch(presetColor(hue), name) }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(Ui.SPACE_L))
            addView(Components.sectionLabel(this@SettingsActivity, p, "Wallpaper colors").apply { setPadding(paddingLeft, 0, paddingRight, paddingBottom) })
            swatchRows(p, wallpaper, chosen, pick).forEach(::addView)
            addView(Components.sectionLabel(this@SettingsActivity, p, "Other colors"))
            swatchRows(p, others, chosen, pick).forEach(::addView)
            addView(Components.sectionLabel(this@SettingsActivity, p, "Custom color"))
            addView(Components.hueSlider(this@SettingsActivity, if (chosen != 0 && chosen != NEUTRAL) chosen else current) { pick(it) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(32)).apply {
                    setMargins(dp(Ui.SPACE_XL), dp(Ui.SPACE_XS), dp(Ui.SPACE_XL), 0)
                })
        }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(column)
        }
        overlays.showSheet(title, scroll, scrollable = scroll)
        column.post { column.findFocus() ?: column.findViewWithTag<View>(SELECTED)?.requestFocus() }
    }

    /** The home tone in use, for the slider to start on. */
    private val homeTone get() = Palette.from(this, prefs.colorStyle, prefs.themeMode, prefs.accentColor).piece or OPAQUE

    /** [swatches] in rows of five, the same width on every row so the rows line up. */
    private fun swatchRows(p: Palette, swatches: List<Triple<Int, String, Pair<Int, Int>>>, chosen: Int, pick: (Int) -> Unit): List<View> =
        swatches.chunked(SWATCHES_PER_ROW).map { row ->
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), 0)
                repeat(SWATCHES_PER_ROW) { i ->
                    val cell = FrameLayout(this@SettingsActivity)
                    row.getOrNull(i)?.let { (color, description, halves) ->
                        cell.addView(swatchView(p, halves.first, halves.second, color == chosen, description, follows = color == 0) {
                            pick(color)
                        }, FrameLayout.LayoutParams(dp(SWATCH), dp(SWATCH), Gravity.CENTER))
                    }
                    addView(cell, LinearLayout.LayoutParams(0, dp(SWATCH + Ui.SPACE_M), 1f))
                }
            }
        }

    /**
     * One color: the accent on top, the lighter fill below, and a ring when it's the one in use.
     * The one that [follows] the wallpaper has the wallpaper icon on the line between the two
     * halves, each half of the icon in the other half's color.
     */
    private fun swatchView(p: Palette, top: Int, bottom: Int, selected: Boolean, description: String, follows: Boolean, onPick: () -> Unit): View =
        object : View(this) {
            private val icon = if (!follows) null else getDrawable(R.drawable.ic_wallpaper)?.mutate()
            private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
            private val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                style = android.graphics.Paint.Style.STROKE
                strokeWidth = dp(2).toFloat()
                color = p.text
            }
            private val oval = android.graphics.RectF()

            override fun onDraw(canvas: android.graphics.Canvas) {
                val inset = dp(if (selected) 6 else 3).toFloat()
                oval.set(inset, inset, width - inset, height - inset)
                paint.color = top
                canvas.drawArc(oval, 180f, 180f, true, paint)
                paint.color = bottom
                canvas.drawArc(oval, 0f, 180f, true, paint)
                if (selected) canvas.drawCircle(width / 2f, height / 2f, width / 2f - dp(1), ring)
                icon?.let {
                    val half = dp(10)
                    val cx = width / 2
                    val cy = height / 2
                    it.setBounds(cx - half, cy - half, cx + half, cy + half)
                    for (upper in listOf(true, false)) {
                        canvas.save()
                        if (upper) canvas.clipRect(0, 0, width, cy) else canvas.clipRect(0, cy, width, height)
                        // The other half's color, unless the two are too alike to see; then white or black.
                        val half = if (upper) top else bottom
                        val other = if (upper) bottom else top
                        it.setTint(if (contrast(half, other) > 1.6f) other else if (android.graphics.Color.luminance(half) > 0.4) 0xFF1B1C1F.toInt() else android.graphics.Color.WHITE)
                        it.draw(canvas)
                        canvas.restore()
                    }
                }
            }
        }.apply {
            foreground = Ui.pressable(this@SettingsActivity, Ui.RADIUS_PILL)
            isFocusable = true
            isSelected = selected
            if (selected) tag = SELECTED
            contentDescription = description
            setOnClickListener { onPick() }
        }

    private fun contrast(a: Int, b: Int): Float {
        val la = android.graphics.Color.luminance(a or OPAQUE)
        val lb = android.graphics.Color.luminance(b or OPAQUE)
        return ((maxOf(la, lb) + 0.05) / (minOf(la, lb) + 0.05)).toFloat()
    }

    /** A color from the [ACCENT_PRESETS] hue, made the way the custom color slider makes its colors. */
    private fun presetColor(hue: Float) = android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.6f, 0.9f))

    /** A color setting's name for its row in Appearance. */
    private fun colorName(c: Int): String {
        return when {
            c == NEUTRAL -> "Neutral"
            c == 0 -> "Match wallpaper"
            c in Palette.wallpaperColors(this) -> "Wallpaper color"
            else -> ACCENT_PRESETS.firstOrNull { presetColor(it.second) == c }?.first ?: "Custom"
        }
    }

    private fun appList(p: Palette) {
        content.addView(spacer())
        val styles = listOf("Categories", "All apps")
        val layouts = listOf("Grid", "List")
        content.addView(Components.group(this, p, listOf(
            Components.row(this, p, 0, "Style", styles[if (prefs.drawerCategories) 0 else 1],
                chevron = true, inset = Ui.SPACE_L) {
                val pictures = listOf(OptionPicture.Kind.CATEGORIES, OptionPicture.Kind.ALL_APPS)
                Components.choiceSheet(this, p, overlays, "App list style", styles.mapIndexed { i, it -> it to OptionPicture(this, pictures[i], p) },
                    if (prefs.drawerCategories) 0 else 1, previewSize = PICTURE) {
                    prefs.drawerCategories = it == 0
                    build()
                }
            },
            Components.row(this, p, 0, "Show apps as", layouts[if (prefs.drawerGrid) 0 else 1],
                chevron = true, inset = Ui.SPACE_L) {
                val pictures = listOf(OptionPicture.Kind.GRID, OptionPicture.Kind.LIST)
                Components.choiceSheet(this, p, overlays, "Show apps as", layouts.mapIndexed { i, it -> it to OptionPicture(this, pictures[i], p) },
                    if (prefs.drawerGrid) 0 else 1, previewSize = PICTURE) {
                    prefs.drawerGrid = it == 0
                    build()
                }
            },
        )))
        content.addView(Components.footnote(this, p, "Hold a category tab or app for options. Drag to reorder. On the keypad, choose Move and use the arrow keys."))
    }

    /** Which sections Smart Search shows. */
    private fun search(p: Palette) {
        content.addView(heading(p, "Show in results"))
        content.addView(spacer())
        content.addView(Components.group(this, p, SearchSection.entries.map { section ->
            Components.toggleRow(this, p, 0, section.title, prefs.searchShows(section)) {
                prefs.setSearchShows(section, it)
                build()
            }
        }))
        content.addView(Components.footnote(this, p, "Sections appear in this order. The Call key calls a typed number even with Call off."))
        if (prefs.searchShows(SearchSection.CONTACTS) && checkSelfPermission(android.Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            content.addView(spacer())
            content.addView(Components.group(this, p, listOf(Setup.row(this, p, Setup.items.first { it.title == "Call history" }))))
        }
        content.addView(spacer())
        val history = SearchHistory.get(this)
        content.addView(Components.group(this, p, listOf(
            Components.row(this, p, 0, "Clear search history", if (history.isEmpty) "Empty" else null, inset = Ui.SPACE_L) {
                if (!history.isEmpty) confirm("Clear search history?", "Search forgets which results you picked after typing. Top match starts learning again.",
                    "Clear", "Cancel") {
                    history.clear()
                    build()
                }
            },
        )))
        content.addView(Components.footnote(this, p,
            "Search learns which results you pick after typing, to show them first and as the Top match. This stays on your phone."))
    }

    /**
     * Everything Feather can ask for, in one place: being the home app, which it needs, then each
     * feature's permission, allowed or not, as the phone's own App permissions page splits them.
     */
    private fun permissions(p: Palette) {
        content.addView(spacer())
        content.addView(Components.group(this, p, listOf(
            if (Setup.HOME.done(this)) Setup.allowedRow(this, p, Setup.HOME) else Setup.row(this, p, Setup.HOME))))
        val (allowed, notAllowed) = (Setup.items - Setup.HOME).partition { it.done(this) }
        if (notAllowed.isNotEmpty()) {
            content.addView(heading(p, "Not allowed"))
            content.addView(spacer())
            content.addView(Components.group(this, p, notAllowed.map { Setup.row(this, p, it) }))
        }
        if (allowed.isNotEmpty()) {
            content.addView(heading(p, "Allowed"))
            content.addView(spacer())
            content.addView(Components.group(this, p, allowed.map { Setup.allowedRow(this, p, it) }))
        }
    }

    /** Hidden apps, listed here so they can be brought back, and the PIN that guards them. */
    private fun hidden(p: Palette) {
        content.addView(spacer())
        content.addView(Components.group(this, p, listOf(
            Components.row(this, p, 0, "PIN", if (prefs.hiddenPin == null) "Off" else "On",
                chevron = true, inset = Ui.SPACE_L) { pinOptions() },
        )))
        content.addView(Components.footnote(this, p, "Asks for a PIN before showing hidden apps or this page."))
        val apps = Categories(this).sorted(Categories.HIDDEN, repo.apps.filter { it.key in prefs.hidden })
        content.addView(heading(p, "Hidden apps"))
        content.addView(spacer())
        if (apps.isEmpty()) {
            content.addView(Components.footnote(this, p, "No hidden apps. Hold an app in the app list and choose Hide from app list."))
            return
        }
        content.addView(Components.group(this, p, apps.map { e ->
            Components.appRow(this, p, repo.icon(e), e.label, "Show") {
                prefs.setHidden(e.key, false)
                build()
            }.apply { setPadding(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), 0) }
        }))
        content.addView(Components.footnote(this, p, "Hidden apps stay out of the app list and search. Open them from the app list's menu."))
    }

    /**
     * The app itself: backup, updates, what it's allowed, and the phone's settings; then help.
     * Being the home app is on the Permissions page (and at the top of Settings while it isn't).
     */
    private fun system(p: Palette) {
        content.addView(spacer())
        content.addView(Components.group(this, p, listOf(
            Components.row(this, p, SettingsIndex.iconOf(Page.MAIN, "backup"), "Backup and restore", chevron = true, inset = Ui.SPACE_L, iconColor = SettingsIndex.colorOf(p, Page.MAIN, "backup")) { backupSheet() },
            Updates.get(this).available.let { release ->
                Components.row(this, p, SettingsIndex.iconOf(Page.MAIN, "updates"), "Updates",
                    // Where updates stand; the version itself is under the logo at the bottom.
                    when {
                        release != null -> "${release.version} available"
                        Updates.get(this).lastChecked > 0 -> "Up to date"
                        else -> null
                    },
                    chevron = true, inset = Ui.SPACE_L, iconColor = SettingsIndex.colorOf(p, Page.MAIN, "updates"), trailing = release?.let { Components.dot(this, p.accent) }) { updatesSheet() }
            },
            Components.row(this, p, SettingsIndex.iconOf(Page.PERMISSIONS), "Permissions", subtitle = Setup.summary(this),
                chevron = true, inset = Ui.SPACE_L, iconColor = SettingsIndex.colorOf(p, Page.PERMISSIONS)) { open(Page.PERMISSIONS) },
            Components.row(this, p, SettingsIndex.iconOf(Page.MAIN, "phone_settings"), "Phone settings", chevron = true, inset = Ui.SPACE_L, iconColor = SettingsIndex.colorOf(p, Page.MAIN, "phone_settings")) {
                startSafely(Intent(Settings.ACTION_SETTINGS))
            },
        )))
        content.addView(spacer())
        content.addView(Components.group(this, p, listOf(
            Components.row(this, p, SettingsIndex.iconOf(Page.MAIN, "setup"), "Run setup again", chevron = true, inset = Ui.SPACE_L, iconColor = SettingsIndex.colorOf(p, Page.MAIN, "setup")) {
                OnboardingActivity.start(this)
            },
            Components.row(this, p, SettingsIndex.iconOf(Page.FEEDBACK), "Send feedback", chevron = true, inset = Ui.SPACE_L, iconColor = SettingsIndex.colorOf(p, Page.FEEDBACK)) {
                feedbackFocus = true
                open(Page.FEEDBACK)
            },
            Components.row(this, p, SettingsIndex.iconOf(Page.SHARE), "Share Feather", chevron = true, inset = Ui.SPACE_L, iconColor = SettingsIndex.colorOf(p, Page.SHARE)) {
                open(Page.SHARE)
            },
        )))
    }

    /** Asked for notifications from the Updates sheet: it opens again once that's answered. */
    private var reopenUpdates = false

    /** Stops the open Updates sheet following the download, once it closes. */
    private var unwatchUpdate: (() -> Unit)? = null

    /**
     * The newest version and what's new in it, with a button to update; or, when this is the
     * newest one known, when it was last checked and a button to check again.
     */
    private fun updatesSheet(installNow: Boolean = false) {
        val p = palette
        val updates = Updates.get(this)
        val release = updates.available
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(Ui.SPACE_L))
        }
        if (updates.isDev) {
            column.addView(UpdateViews.header(this, p, "Feather Dev ${updates.currentVersion}", "A test build"))
            column.addView(TextView(this).apply {
                text = "Feather Dev doesn't update itself. To get a newer test build, install it over this one."
                style(TextStyle.Body, p.text)
                setPadding(dp(Ui.SPACE_XL), 0, dp(Ui.SPACE_XL), dp(Ui.SPACE_L))
            })
            overlays.showSheet(null, column)
            return
        }
        fun betaSwitch(after: () -> Unit) {
            column.addView(Components.toggleRow(this, p, 0, "Get beta updates", updates.betas) {
                updates.betas = it
                after()
            }.apply { setPadding(dp(Ui.SPACE_XL), 0, dp(Ui.SPACE_L), 0) })
            column.addView(Components.footnote(this, p, "Betas are test builds of what's coming next, made after every change. They can have bugs.").apply {
                setPadding(dp(Ui.SPACE_XL), 0, dp(Ui.SPACE_XL), dp(Ui.SPACE_S))
            })
        }
        if (release == null) {
            val header = UpdateViews.header(this, p, "Feather Launcher ${updates.currentVersion}", "You have the newest version")
            column.addView(header)
            val checked = TextView(this).apply {
                style(TextStyle.Secondary, p.textTertiary)
                setPadding(dp(Ui.SPACE_XL), 0, dp(Ui.SPACE_XL), dp(Ui.SPACE_M))
            }
            fun showChecked() {
                val at = updates.lastChecked
                checked.text = if (at == 0L) "Feather Launcher checks for updates once a day." else "Last checked " + whenChecked(at)
            }
            showChecked()
            column.addView(checked)
            // Android 13 and newer only show the update notification once it's allowed.
            Setup.UPDATE_NOTIFICATIONS?.takeIf { !it.done(this) }?.let { item ->
                column.addView(Components.group(this, p, listOf(Setup.row(this, p, item) { reopenUpdates = true })).apply {
                    (layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(Ui.SPACE_S)
                })
            }
            lateinit var check: () -> Unit
            betaSwitch { check() }
            val button = Components.pillButton(this, "Check for updates", p.accent, p.onAccent) { check() }.apply {
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 16f)
            }
            check = {
                UpdateViews.setSubtitle(header, "Checking…", p.textSecondary)
                updates.check { ok ->
                    when {
                        !ok -> UpdateViews.setSubtitle(header, "Couldn't check. Make sure you're online and try again.", p.danger)
                        updates.available == null -> {
                            UpdateViews.setSubtitle(header, "You have the newest version", p.textSecondary)
                            showChecked()
                        }
                        else -> {
                            overlays.dismiss()
                            build()
                            updatesSheet()
                        }
                    }
                }
            }
            column.addView(button, UpdateViews.buttonParams(this))
            overlays.showSheet(null, column)
            column.post { button.requestFocus() }
            return
        }

        val size = if (release.size > 0) " · " + UpdateViews.size(release.size) else ""
        column.addView(UpdateViews.header(this, p, "Feather Launcher ${release.version}", "Update available$size"))
        column.addView(UpdateViews.sectionTitle(this, p,
            if (release.history.size > 1) "What's new since ${updates.currentVersion}" else "What's new"))
        val notes = UpdateViews.scrollingNotes(this, p, release.history, resources.displayMetrics.heightPixels * 40 / 100)
        column.addView(notes)
        // Before the first update, what Android is about to ask; afterwards, why it stopped.
        val hint = UpdateViews.hint(this, p, R.drawable.ic_info,
            "Android will ask you to allow Feather Launcher to install apps. Turn on Allow from this source, then go back.")
        column.addView(hint)
        fun showHint(state: Updates.State) {
            val failed = state as? Updates.State.Failed
            hint.visibility = if (failed != null || !packageManager.canRequestPackageInstalls()) View.VISIBLE else View.GONE
            (hint as LinearLayout).getChildAt(0).let { (it as ImageView).imageTintList = android.content.res.ColorStateList.valueOf(if (failed != null) p.danger else p.textSecondary) }
            hint.findViewWithTag<TextView>(UpdateViews.HINT).apply {
                text = failed?.reason ?: "Android will ask you to allow Feather Launcher to install apps. Turn on Allow from this source, then go back."
                setTextColor(if (failed != null) p.danger else p.textSecondary)
            }
        }
        // A beta can be turned off from the sheet that offers it.
        if (release.code > 0) betaSwitch {
            overlays.dismiss()
            updates.check { build() }
        }
        fun install() {
            if (updates.busy) return
            // Android asks once whether Feather Launcher may install apps.
            if (!packageManager.canRequestPackageInstalls()) {
                updates.waitForInstallPermission()
                startSafely(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:$packageName")))
                return
            }
            // After a failed try, the release is looked up again first, in case its file changed.
            if (updates.state is Updates.State.Failed) updates.check { updates.install(updates.available ?: release) }
            else updates.install(release)
        }
        val button = UpdateViews.Button(this, p, "Update") { install() }
        column.addView(button, UpdateViews.buttonParams(this))
        showHint(updates.state)
        unwatchUpdate?.invoke()
        unwatchUpdate = updates.watch { state ->
            button.show(state)
            showHint(state)
        }
        overlays.showSheet(null, column, scrollable = notes) {
            unwatchUpdate?.invoke()
            unwatchUpdate = null
        }
        // The keypad starts on Update; Up goes to the notes to scroll them.
        column.post { button.requestFocus() }
        if (installNow) install()
    }

    /** "today at 7:05 PM", "yesterday at 7:05 PM", or the date. */
    private fun whenChecked(at: Long): String {
        val time = android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(at))
        val days = (java.time.LocalDate.now().toEpochDay() -
            java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay())
        return when (days) {
            0L -> "today at $time"
            1L -> "yesterday at $time"
            else -> "on " + android.text.format.DateFormat.getMediumDateFormat(this).format(java.util.Date(at))
        }
    }

    /** Save everything to a file, or bring it back from one (another phone, or after a reset). */
    private fun backupSheet() {
        val p = palette
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(Ui.SPACE_M))
            addView(Components.row(this@SettingsActivity, p, R.drawable.ic_arrow_downward, "Save a backup",
                subtitle = "Your home screen and settings") {
                overlays.dismiss()
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("application/json").putExtra(Intent.EXTRA_TITLE, Backup.fileName()), REQUEST_BACKUP)
            })
            addView(Components.row(this@SettingsActivity, p, R.drawable.ic_arrow_upward, "Restore from a backup",
                subtitle = "Replaces your current setup. You'll need to add widgets again.") {
                overlays.dismiss()
                @Suppress("DEPRECATION")
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*"), REQUEST_RESTORE)
            })
        }
        overlays.showSheet("Backup and restore", column)
    }

    // Saving and reading a backup happen in the background, away from the screen.
    private fun saveBackup(uri: android.net.Uri) = Thread {
        val ok = runCatching {
            contentResolver.openOutputStream(uri, "wt")!!.use { it.write(Backup.export(this).toByteArray()) }
        }.isSuccess
        runOnUiThread {
            android.widget.Toast.makeText(this, if (ok) "Backup saved" else "Couldn't save the backup", android.widget.Toast.LENGTH_SHORT).show()
        }
    }.start()

    private fun confirmRestore(uri: android.net.Uri) = Thread {
        val backup = runCatching { contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
        val saved = backup?.takeIf(Backup::isBackup)?.let { org.json.JSONObject(it).optLong("saved") }
        runOnUiThread { if (!isDestroyed) confirmRestore(backup, saved) }
    }.start()

    /** Asks before replacing everything, showing when the backup was made. */
    private fun confirmRestore(backup: String?, saved: Long?) {
        if (backup == null || saved == null) {
            android.widget.Toast.makeText(this, "That isn't a Feather Launcher backup", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val p = palette
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Ui.SPACE_XL), 0, dp(Ui.SPACE_XL), dp(Ui.SPACE_L))
            addView(TextView(this@SettingsActivity).apply {
                text = "Saved " + android.text.format.DateFormat.getMediumDateFormat(this@SettingsActivity).format(java.util.Date(saved)) +
                    ". Your current home screen, categories and settings will be replaced, and the launcher will restart."
                style(TextStyle.Body, p.textSecondary)
                setLineSpacing(0f, 1.2f)
            })
            addView(Components.pillButton(this@SettingsActivity, "Restore", p.accent, p.onAccent) {
                overlays.dismiss()
                Backup.restore(this@SettingsActivity, backup)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(Ui.SPACE_L) })
        }
        overlays.showSheet("Restore this backup?", column)
    }

    internal fun spacer() = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(Ui.SPACE_M))
    }

    /** Turning the PIN on, changing it or turning it off; changing and turning off need the old one. */
    private fun pinOptions() {
        val pin = prefs.hiddenPin
        val setNew = {
            PinPad.create(this, palette, overlays, "To open hidden apps") {
                prefs.hiddenPin = PinPad.hash(it)
                build()
                Toast.makeText(this, "PIN set for hidden apps", Toast.LENGTH_SHORT).show()
            }
        }
        if (pin == null) return setNew()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(Ui.SPACE_M))
            addView(Components.row(this@SettingsActivity, palette, R.drawable.ic_edit, "Change PIN") {
                overlays.dismiss()
                root.postDelayed({ PinPad.ask(this@SettingsActivity, palette, overlays, pin, "To change your PIN") { root.postDelayed(setNew, 160) } }, 160)
            })
            addView(Components.row(this@SettingsActivity, palette, R.drawable.ic_close, "Turn off PIN", color = palette.danger) {
                overlays.dismiss()
                root.postDelayed({
                    PinPad.ask(this@SettingsActivity, palette, overlays, pin, "To turn off the PIN") {
                        prefs.hiddenPin = null
                        build()
                    }
                }, 160)
            })
        }
        overlays.showSheet("PIN for hidden apps", column)
    }


    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        build()
        if (reopenUpdates) {
            reopenUpdates = false
            root.post { updatesSheet() }
        }
    }

    /**
     * A key while one is being chosen, from this page or from the key service, which gets keys
     * the phone keeps from apps. Back too: up to Android 15 it comes as a key (16 and newer give
     * it to captureBack instead). Decided when the first key comes back up, so a second key
     * pressed with it counts too. Returns false when no key is being chosen.
     */
    private fun captureKey(event: KeyEvent): Boolean {
        val capture = keyCapture?.takeIf { overlays.isShowing || captured.isNotEmpty() } ?: return false
        if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && event.keyCode !in captured && captured.size < 2) {
            captured += event.keyCode
        } else if (event.action == KeyEvent.ACTION_UP && event.keyCode in captured) {
            val keys = captured.toList()
            captured.clear()
            capture(keys)
        }
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        LastInput.key(event)
        if (captureKey(event)) return true
        PinPad.active?.takeIf { overlays.isShowing }?.let { pad ->
            val k = event.keyCode
            val digit = if (k in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9) k - KeyEvent.KEYCODE_0 else null
            if (digit != null || k == KeyEvent.KEYCODE_DEL) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (digit != null) { if (event.repeatCount == 0) pad.type('0' + digit) } else pad.delete()
                }
                return true
            }
        }
        if (!overlays.isShowing && (current == Page.MAIN || current == Page.FIND && findFromKeypad)) {
            val k = event.keyCode
            // Numbers (T9 on a keypad) and letters on a phone with a keyboard.
            val typed = when {
                k in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> ('0' + (k - KeyEvent.KEYCODE_0)).toString()
                event.unicodeChar.toChar().isLetter() -> event.unicodeChar.toChar().toString()
                else -> null
            }
            val delete = k == KeyEvent.KEYCODE_DEL
            if (typed != null || delete) {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    if (current == Page.MAIN) {
                        if (typed != null) {
                            openFind(typed, fromKeypad = true)
                            return true
                        }
                    } else if (SettingsSearch(this).type(typed, delete)) return true
                } else if (current == Page.FIND) return true
            }
        }
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) onBack()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    internal fun startSafely(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Nothing on this phone can open that", Toast.LENGTH_SHORT).show()
        }
    }

    internal fun dp(value: Int) = Ui.dp(this, value)

    companion object {
        /** The other accent colors: names and hues, around the color wheel. */
        private val ACCENT_PRESETS = listOf("Red" to 355f, "Orange" to 22f, "Yellow" to 45f, "Lime" to 95f, "Green" to 140f,
            "Teal" to 180f, "Blue" to 212f, "Indigo" to 240f, "Purple" to 275f, "Pink" to 330f)
        private const val SWATCHES_PER_ROW = 5
        /** The Neutral home color: a gray, so the tone has no color at all. */
        private const val NEUTRAL = 0xFF808080.toInt()
        private const val OPAQUE = 0xFF000000.toInt()
        /** A swatch's size, in dp. */
        private const val SWATCH = 48
        /** The drawings in choice sheets: Theme, App list style. */
        private const val PICTURE = 72
        /** Marks the swatch in use, so the keypad starts on it. */
        private const val SELECTED = "selected"
        private const val REQUEST_CONTACT = 31
        private const val REQUEST_BACKUP = 32
        private const val REQUEST_RESTORE = 33
        const val EXTRA_PAGE = "page"
        /** A setting's id in [SettingsIndex]: opened straight to it, from Smart Search. */
        const val EXTRA_SETTING = "setting"
        /** Marks a page's headings, so Search settings can find the rows under them. */
        const val HEADING = "heading"
        /** A key code: opened straight to a new shortcut for holding that key. */
        const val EXTRA_HOLD_KEY = "hold_key"
        /** Opened from the update notification: shows the update. */
        const val EXTRA_UPDATE = "update"
    }
}

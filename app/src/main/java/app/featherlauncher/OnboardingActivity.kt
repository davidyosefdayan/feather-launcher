package app.featherlauncher

import android.app.Activity
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The first run: setting the phone up. A welcome, where the logo draws itself in and Feather
 * asks to be the home screen; then the app list's layout, Feather Keyboard and the permissions
 * most of Feather uses, each changing the real setting; then done.
 * Everything else is asked for later, when the feature that needs it is first used. It's in
 * Feather's own blue, whatever colors the phone is set to.
 */
class OnboardingActivity : Activity() {
    private lateinit var prefs: Prefs
    private lateinit var brand: Brand
    /** The launcher's own colors in Feather's blue, for the settings rows on the setup pages. */
    private lateinit var palette: Palette
    private lateinit var root: FrameLayout
    private var insets = Rect()
    private var step = 0
    /** The Feather Keyboard page is showing, which changes once the keyboard is chosen. */
    private var onKeyboardPage = false
    /** The app list page is showing; its preview is made again as the apps and their icons load. */
    private var onAppListPage = false
    private var appsChanged: (() -> Unit)? = null
    private var homeListener: (() -> Unit)? = null
    /** The welcome logo drawing itself in (kept so a page rebuilt meanwhile carries on), and whether it's done. */
    private var intro: FeatherLogoView? = null
    private var introDone = false
    /** A short screen, like a keypad phone's, where the pictures are made smaller. */
    private val small by lazy { resources.configuration.screenHeightDp < 640 }

    private val steps: List<() -> View> by lazy {
        listOf(::welcome, ::appListPage, ::keyboardPage, ::permissionsPage, ::done)
    }

    /**
     * Where it's up to, kept on disk: becoming the home app makes Android start the home screen
     * afresh, which closes this and opens it again, and it carries on from the same step.
     */
    private val saved by lazy { getSharedPreferences("onboarding", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.setDecorFitsSystemWindows(false)
        prefs = Prefs(this)
        introDone = savedInstanceState?.getBoolean(INTRO_DONE) ?: false
        val dark = when (prefs.themeMode) {
            ThemeMode.LIGHT -> false
            ThemeMode.DARK -> true
            ThemeMode.SYSTEM -> resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        }
        brand = Brand(dark)
        palette = Palette.from(this, prefs.colorStyle, if (dark) ThemeMode.DARK else ThemeMode.LIGHT, brand.accent)
        root = FrameLayout(this).apply { setBackgroundColor(brand.surface) }
        setContentView(root)
        darkBars = dark
        applyBars()
        root.setOnApplyWindowInsetsListener { _, w ->
            val bars = w.getInsets(WindowInsets.Type.systemBars())
            val next = Rect(bars.left, bars.top, bars.right, bars.bottom)
            if (next != insets) {
                insets = next
                show(step, animate = false)
            }
            w
        }
        // The apps load on their own, and the home screen hears of it; the app list preview does too.
        val repo = Launcher.repo(this)
        repo.start(prefs.dock.filterNotNull())
        val before = repo.onChanged
        homeListener = before
        appsChanged = {
            before?.invoke()
            if (onAppListPage) show(step, animate = false)
        }.also { repo.onChanged = it }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        show(saved.getInt("step", 0).coerceIn(0, steps.size - 1), animate = false)
    }

    /** Whether the page is dark, so the status and navigation bars' icons are light. */
    private var darkBars = false

    /**
     * Dark icons on the light page. Set again once the window is showing: Android 11 forgets what
     * was set before then when the activity is started afresh (as it is on becoming the home app).
     */
    private fun applyBars() {
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (darkBars) 0 else light, light)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyBars()
    }

    override fun onEnterAnimationComplete() {
        super.onEnterAnimationComplete()
        intro?.start()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(INTRO_DONE, introDone || intro?.isDrawingIn == true)
    }

    override fun onResume() {
        super.onResume()
        // Back from choosing the home app: move on once it's done.
        if (step == 0 && saved.getBoolean("asked_home", false) && isHome()) next()
        // Back from Android's keyboard settings: show what changed.
        else if (step > 0) show(step, animate = false)
    }

    override fun onDestroy() {
        val repo = Launcher.repo(this)
        // Handed back to the home screen, unless it has set its own since.
        if (repo.onChanged === appsChanged) repo.onChanged = homeListener
        super.onDestroy()
    }

    // Choosing a keyboard is a dialog over this page, so the page only hears it closed.
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyBars()
        // Android saves the choice just after the dialog closes, so it's looked at again a moment later.
        if (hasFocus && onKeyboardPage) root.postDelayed({ if (onKeyboardPage) show(step, animate = false) }, 400)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        show(step, animate = false)
    }

    private fun back() {
        if (step > 0) show(step - 1, animate = true, forward = false)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        LastInput.key(event)
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) back()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun next() {
        val to = step + 1
        if (to >= steps.size) return finishOnboarding()
        show(to, animate = true)
    }

    private fun finishOnboarding() {
        prefs.onboarded = true
        saved.edit().clear().apply()
        finish()
        overridePendingTransition(0, android.R.anim.fade_out)
    }

    private fun show(index: Int, animate: Boolean, forward: Boolean = true) {
        step = index
        saved.edit().putInt("step", index).apply()
        onKeyboardPage = false
        onAppListPage = false
        val page = steps[index]()
        val old = (0 until root.childCount).map(root::getChildAt)
        root.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (!animate) {
            old.forEach(root::removeView)
        } else {
            val shift = dp(40f) * if (forward) 1 else -1
            page.alpha = 0f
            page.translationX = shift
            page.animate().alpha(1f).translationX(0f).setDuration(280).setInterpolator(DecelerateInterpolator(2f)).start()
            old.forEach { v ->
                v.animate().alpha(0f).translationX(-shift).setDuration(180).withEndAction { root.removeView(v) }.start()
            }
        }
        page.post { page.findViewWithTag<View>(PRIMARY)?.requestFocus() }
    }

    // region Pages

    /**
     * The logo draws itself in, and the line and the buttons fade in as the quill settles. Only the
     * first time: going back to this page shows it still. The main button (or OK on a keypad)
     * before then skips to the end. Being the home screen is asked for right here unless it
     * already is.
     */
    private fun welcome(): View {
        val logo = FeatherLogoView(this, brand.dark, 58)
        val home = isHome()
        fun ready(action: () -> Unit): () -> Unit = { if (introDone) action() else logo.finish() }
        val page = page(
            art = logo,
            title = "",
            body = "A light, fast home screen that keeps your phone calm and simple.",
            // Continue when Feather is already the home screen (setup run again from Settings).
            primary = if (home) "Continue" to ready(::next) else "Set as home screen" to ready(::askForHome),
            secondary = if (home) null else "Not now" to ready(::next),
        ) as ViewGroup
        if (!introDone) {
            // the quill comes in from beyond the logo's edges
            val middle = logo.parent as ViewGroup
            val scroller = middle.parent as ViewGroup
            listOf(page, scroller, middle).forEach { it.clipChildren = false }
            val rest = (0 until middle.childCount).map(middle::getChildAt).filter { it !== logo } +
                (0 until page.childCount).map(page::getChildAt).filter { it !== scroller }
            rest.forEach { it.alpha = 0f }
            logo.drawIn(intro?.startedAt ?: -1L) {
                introDone = true
                // the line of text first, then the buttons just after
                rest.filter { it.visibility == View.VISIBLE }.forEachIndexed { i, v ->
                    v.translationY = dp(10f)
                    v.animate().alpha(1f).translationY(0f).setStartDelay(60L * i).setDuration(700).setInterpolator(DecelerateInterpolator(1.6f)).start()
                }
            }
            intro = logo
        }
        return page
    }

    private fun askForHome() {
        saved.edit().putBoolean("asked_home", true).apply()
        runCatching {
            @Suppress("DEPRECATION")
            startActivityForResult(getSystemService(RoleManager::class.java).createRequestRoleIntent(RoleManager.ROLE_HOME), 0)
        }.onFailure { next() }
    }

    /**
     * The app list: grouped into categories with tabs, or every app at once. The preview on top is
     * made of the phone's own apps, drawn the way the app list draws them, and changes as the
     * choice under it does.
     */
    private fun appListPage(): View {
        onAppListPage = true
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        column.addView(appListPreview(prefs.drawerCategories),
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(if (small) 240 else 340)))
        column.addView(segmented(listOf("Categories", "All apps"), if (prefs.drawerCategories) 0 else 1) {
            prefs.drawerCategories = it == 0
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(if (small) Ui.SPACE_M else Ui.SPACE_L)
        })
        return setupPage("Your app list", "Choose a layout for your app list.", column)
    }

    /** The app list as it will look: its title, a few rows of apps, and the tabs or the chips. */
    private fun appListPreview(categories: Boolean): View {
        val sorter = Categories(this)
        val apps = Launcher.repo(this).apps.filter { it.key !in prefs.hidden }
        val used = apps.map { sorter.of(it) }.toSet()
        val shown = sorter.list.filter { it.custom || it.id in used }
        val first = shown.maxByOrNull { c -> apps.count { sorter.of(it) == c.id } }
        val listed = if (categories && first != null) sorter.sorted(first.id, apps.filter { sorter.of(it) == first.id }) else apps
        val wall = palette.drawer or 0xFF000000.toInt()
        val adapter = DrawerAdapter(this, icon = { Launcher.repo(this).icon(it) }, digitFor = { null },
            isLocked = { false }, isNew = { false }, onClick = { _, _ -> }, onLongClick = { _, _ -> }).apply {
            palette = this@OnboardingActivity.palette
            set(listed.chunked(DrawerAdapter.COLS).take(if (small) 2 else 3).map { DrawerAdapter.Row.Tiles(it) }, null)
        }
        val inside = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipToPadding = false
            // All apps runs on past the box's bottom edge, as the real list runs off the screen.
            setPadding(dp(Ui.SPACE_M), dp(Ui.SPACE_L), dp(Ui.SPACE_M), if (categories) dp(Ui.SPACE_M) else 0)
            addView(TextView(context).apply {
                text = if (categories) first?.name ?: "Apps" else "All apps"
                style(TextStyle.Title, palette.onWall)
                setPadding(dp(Ui.SPACE_S), 0, 0, 0)
            })
            if (!categories) addView(android.widget.HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
            }.also { chipsScroll -> chipsScroll.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                (listOf<Categories.Item?>(null) + shown).forEachIndexed { i, c ->
                    val on = i == 0
                    val fg = if (on) wall else palette.onWall
                    addView(LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(if (c == null) 14 else 10), 0, dp(14), 0)
                        background = Ui.rounded(context, if (on) palette.onWall else palette.glass, Ui.RADIUS_PILL)
                        if (c != null) addView(ImageView(context).apply {
                            setImageResource(c.iconRes)
                            imageTintList = ColorStateList.valueOf(fg)
                        }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(6) })
                        addView(TextView(context).apply {
                            text = c?.name ?: "All"
                            style(TextStyle.Label, fg)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                            maxLines = 1
                        })
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)).apply { marginEnd = dp(Ui.SPACE_S) })
                }
            }) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(Ui.SPACE_M)
                // Out to the box's edge, as the real chips run to the screen's.
                marginEnd = -dp(Ui.SPACE_M)
            })
            val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            for (i in 0 until adapter.count) rows.addView(adapter.getView(i, null, rows))
            addView(rows, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(Ui.SPACE_M) })
            if (categories) addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                background = Ui.rounded(context, palette.glass, 20, palette.hairline)
                shown.take(6).forEach { c ->
                    val on = c.id == first?.id
                    addView(FrameLayout(context).apply {
                        addView(ImageView(context).apply {
                            setImageResource(if (on) c.filledIconRes else c.iconRes)
                            imageTintList = ColorStateList.valueOf(if (on) palette.onWall else palette.onWallSecondary)
                        }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
                    }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(52)))
        }
        // A picture, not the list itself: nothing in it is tapped or stopped on with the keypad.
        return object : FrameLayout(this) {
            override fun onInterceptTouchEvent(ev: android.view.MotionEvent) = true
        }.apply {
            background = Ui.rounded(context, wall, Components.GROUP_RADIUS, palette.hairline)
            clipToOutline = true
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(inside, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }

    /** Feather Keyboard: what it does, and turning it on and choosing it, which happen in Android's settings. */
    private fun keyboardPage(): View {
        onKeyboardPage = true
        val enabled = app.featherlauncher.keyboard.KeyboardSettings.isEnabled(this)
        val selected = app.featherlauncher.keyboard.KeyboardSettings.isSelected(this)
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // Both ways it types, as screenshots of the real keyboard: on the screen, and with the number keys.
        // T9 first, being the shorter one; on a short screen the touch keyboard is cut to its
        // suggestions and top row, so both fit.
        list.addView(keyboardPicture(R.drawable.onboarding_t9, "T9 keyboard"))
        list.addView(keyboardPicture(if (small) R.drawable.onboarding_keyboard_short else R.drawable.onboarding_keyboard, "Touch keyboard").apply {
            (layoutParams as LinearLayout.LayoutParams).bottomMargin = 0
        })
        return setupPage("Feather Keyboard", "One keyboard for the keypad and the screen.", list,
            primary = when {
                !enabled -> "Turn on Feather Keyboard" to {
                    runCatching { startActivity(Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS)) }
                    Unit
                }
                !selected -> "Use Feather Keyboard" to {
                    val imm = getSystemService(android.view.inputmethod.InputMethodManager::class.java)
                    val id = imm.enabledInputMethodList.firstOrNull { it.packageName == packageName }?.id
                    val switched = id != null && LauncherService.running?.softKeyboardController?.switchToInputMethod(id) == true
                    if (switched) show(step, animate = false) else imm.showInputMethodPicker()
                }
                else -> "Continue" to ::next
            },
            secondary = if (selected) null else "Not now" to ::next,
            note = when {
                selected -> "Feather Keyboard is on."
                // On a short screen there's no room for it under the pictures.
                !enabled && !small -> "Turn it on in your phone's keyboard settings, then come back here."
                else -> null
            },
            // Only pictures: nothing for the keypad to stop on.
            keypadScrolls = false,
        )
    }

    /**
     * Every permission at once, so everything works from the start. Allow all asks Android's
     * questions one after another; the ones that are a page in the phone's settings (Accessibility,
     * Notification access, Install updates) each have their own Turn on. Anything skipped is asked
     * for again on the page of the feature that needs it.
     */
    private fun permissionsPage(): View {
        val items = Setup.items - Setup.HOME
        val rows = items.map { if (it.done(this)) Setup.allowedRow(this, palette, it) else Setup.row(this, palette, it) }
        val askable = Setup.askable(this, items).isNotEmpty()
        return setupPage("Permissions", "To get the most out of Feather Launcher, allow these permissions.", group(rows),
            primary = if (askable) "Allow all" to { Setup.askAll(this, items) } else "Continue" to ::next,
            secondary = if (askable) "Not now" to ::next else null,
        )
    }

    /** What it is, then a screenshot of the keyboard in a rounded frame. */
    private fun keyboardPicture(res: Int, label: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(if (small) Ui.SPACE_M else Ui.SPACE_L)
        }
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(TextView(context).apply {
            text = label
            style(TextStyle.Secondary, brand.inkSecondary)
            setPadding(dp(Ui.SPACE_XS), 0, 0, 0)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(if (small) Ui.SPACE_XS else Ui.SPACE_S)
        })
        addView(ImageView(context).apply {
            setImageResource(res)
            adjustViewBounds = true
            background = Ui.rounded(context, palette.surfaceHigh, Components.GROUP_RADIUS)
            clipToOutline = true
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /** The end. */
    private fun done(): View = page(
        art = FeatherLogoView(this, brand.dark, 44),
        title = "You're all set",
        body = null,
        primary = "Start" to ::finishOnboarding,
    )

    // endregion

    // region Pieces

    /** Feather's blue button, the one main thing to do on the page. */
    private fun brandButton(text: String, onClick: () -> Unit) = Components.pillButton(this, text, brand.accent, brand.onAccent, onClick).apply {
        tag = PRIMARY
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
    }

    /**
     * One step's words and picture centered, with the button (and an optional quieter second
     * choice) at the bottom: for the welcome and the end.
     */
    private fun page(
        art: View,
        title: String,
        body: String?,
        primary: Pair<String, () -> Unit>,
        secondary: Pair<String, () -> Unit>? = null,
        note: String? = null,
        artFirst: Boolean = true,
        dots: Boolean = false,
    ): View {
        // The words and picture sit in the middle, and scroll on a small screen; the buttons stay at the bottom.
        val middle = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val scroller = android.widget.ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            addView(middle, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            // The keypad only stops here when there's more to scroll to, with the highlight around it.
            isFocusable = false
            foreground = Ui.focusRing(context, Components.GROUP_RADIUS)
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                v.isFocusable = middle.height > v.height && (0 until middle.childCount).none { middle.getChildAt(it).hasFocusable() }
            }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Ui.SPACE_XL), insets.top + dp(Ui.SPACE_XL), dp(Ui.SPACE_XL), insets.bottom + dp(Ui.SPACE_L))
            addView(scroller, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { bottomMargin = dp(Ui.SPACE_M) })
            val heading = TextView(context).apply {
                text = title
                style(TextStyle.Title, brand.ink)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
                gravity = Gravity.CENTER
                if (title.isEmpty()) visibility = View.GONE
            }
            val text = body?.let {
                TextView(context).apply {
                    this.text = it
                    style(TextStyle.Body, brand.inkSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    gravity = Gravity.CENTER
                    setLineSpacing(0f, 1.25f)
                    // short lines read better than ones running the width of a wide screen
                    maxWidth = dp(300)
                    breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
                }
            }
            if (artFirst) {
                middle.addView(art, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(Ui.SPACE_XL + Ui.SPACE_S)
                })
                middle.addView(heading)
                text?.let { middle.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = dp(if (title.isEmpty()) Ui.SPACE_S else Ui.SPACE_M)
                }) }
            } else {
                middle.addView(heading)
                text?.let { middle.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(Ui.SPACE_M) }) }
                middle.addView(art, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(Ui.SPACE_XL)
                })
            }
            if (dots) addView(stepDots().apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(24)).apply { bottomMargin = dp(Ui.SPACE_M) })
            note?.let {
                addView(TextView(context).apply {
                    this.text = it
                    style(TextStyle.Caption, brand.inkTertiary)
                    gravity = Gravity.CENTER
                    breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(Ui.SPACE_M) })
            }
            addView(brandButton(primary.first, primary.second), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))
            if (secondary != null) {
                addView(TextView(context).apply {
                    this.text = secondary.first
                    gravity = Gravity.CENTER
                    style(TextStyle.Label, brand.accent)
                    background = Ui.pressable(context, Ui.RADIUS_PILL)
                    isFocusable = true
                    setOnClickListener { secondary.second() }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(Ui.SPACE_XS) })
            }
        }
    }

    /**
     * A setup step: where it is in the steps, its title and what it's for, the settings it
     * changes, and the button that goes on (with an optional quieter second choice).
     */
    private fun setupPage(
        title: String,
        body: String,
        content: View,
        primary: Pair<String, () -> Unit> = "Continue" to ::next,
        secondary: Pair<String, () -> Unit>? = null,
        note: String? = null,
        /** Whether the keypad stops on the page to scroll it when it's taller than the screen. */
        keypadScrolls: Boolean = true,
    ): View {
        val middle = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                text = title
                style(TextStyle.Title, brand.ink)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (small) 24f else 28f)
                gravity = Gravity.CENTER
            })
            addView(TextView(context).apply {
                text = body
                style(TextStyle.Body, brand.inkSecondary)
                gravity = Gravity.CENTER
                setLineSpacing(0f, 1.2f)
                breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(Ui.SPACE_S) })
            addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(if (small) Ui.SPACE_L else Ui.SPACE_XL)
            })
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Ui.SPACE_XL), insets.top + dp(Ui.SPACE_M), dp(Ui.SPACE_XL), insets.bottom + dp(Ui.SPACE_L))
            addView(stepDots().apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(24)).apply {
                bottomMargin = dp(if (small) Ui.SPACE_M else Ui.SPACE_XL)
            })
            addView(scroller(middle, keypadScrolls), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f).apply { bottomMargin = dp(Ui.SPACE_M) })
            note?.let {
                addView(TextView(context).apply {
                    this.text = it
                    style(TextStyle.Caption, brand.inkTertiary)
                    gravity = Gravity.CENTER
                    breakStrategy = android.text.Layout.BREAK_STRATEGY_BALANCED
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(Ui.SPACE_M) })
            }
            addView(brandButton(primary.first, primary.second), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)))
            secondary?.let { (label, action) ->
                addView(textButton(label, action), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(Ui.SPACE_XS) })
            }
        }
    }

    /** What a page holds, scrolling when the screen is short; the keypad stops on it only when there's more to see. */
    private fun scroller(middle: LinearLayout, keypadScrolls: Boolean = true) = android.widget.ScrollView(this).apply {
        isFillViewport = true
        isVerticalScrollBarEnabled = false
        addView(middle, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        isFocusable = false
        foreground = Ui.focusRing(context, Components.GROUP_RADIUS)
        addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            v.isFocusable = keypadScrolls && middle.height > v.height && (0 until middle.childCount).none { middle.getChildAt(it).hasFocusable() }
        }
    }

    /** A quieter choice in Feather's blue: a word, no button around it. */
    private fun textButton(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        gravity = Gravity.CENTER
        style(TextStyle.Label, brand.accent)
        background = Ui.pressable(context, Ui.RADIUS_PILL)
        isFocusable = true
        setOnClickListener { onClick() }
    }

    /** Settings rows in a rounded group, as in Settings, the width of the page. */
    private fun group(rows: List<View>) = Components.group(this, palette, rows).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    /** A few short options side by side, the chosen one in blue; picking one shows the page again. */
    private fun segmented(options: List<String>, chosen: Int, onPick: (Int) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        options.forEachIndexed { i, option ->
            val on = i == chosen
            addView(TextView(context).apply {
                text = option
                gravity = Gravity.CENTER
                style(TextStyle.Label, if (on) brand.onAccent else brand.ink)
                background = Ui.rounded(context, if (on) brand.accent else palette.surfaceHigh, Ui.RADIUS_PILL)
                foreground = Ui.focusRing(context, Ui.RADIUS_PILL)
                isFocusable = true
                isSelected = on
                tag = "option$i"
                setOnClickListener {
                    onPick(i)
                    show(step, animate = false)
                    // With the keypad, the highlight stays on the option just picked.
                    root.post { root.findViewWithTag<View>("option$i")?.requestFocus() }
                }
            }, LinearLayout.LayoutParams(0, dp(44), 1f).apply { if (i > 0) marginStart = dp(Ui.SPACE_S) })
        }
    }

    /** Where in the steps after the welcome this is. */
    private fun stepDots() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        for (i in 1 until steps.size) {
            val current = i == step
            addView(View(context).apply {
                background = Ui.rounded(context, if (current) brand.accent else brand.faint, Ui.RADIUS_PILL)
            }, LinearLayout.LayoutParams(dp(if (current) 22 else 8), dp(8)).apply { setMargins(dp(3), 0, dp(3), 0) })
        }
    }

    /**
     * An icon in a soft circle, what and what it does. With [onClick] it's a row to tap, with a
     * chevron when it opens a page or a small [action] button when it does something here.
     */
    private fun tipRow(icon: Int, what: String, does: String, chevron: Boolean = false, action: String? = null,
                       onClick: (() -> Unit)? = null) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        if (onClick != null) {
            background = android.graphics.drawable.InsetDrawable(Ui.pressable(context, Components.GROUP_RADIUS - 4), dp(4))
            isFocusable = true
            setOnClickListener { onClick() }
        }
        // After the background, which would otherwise replace it.
        setPadding(dp(Ui.SPACE_L), dp(Ui.SPACE_M), dp(Ui.SPACE_L), dp(Ui.SPACE_M))
        addView(FrameLayout(context).apply {
            background = Ui.rounded(context, brand.soft, Ui.RADIUS_PILL)
            addView(ImageView(context).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(brand.accent)
            }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(40), dp(40)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                text = what
                style(TextStyle.Label, brand.ink)
            })
            addView(TextView(context).apply {
                text = does
                style(TextStyle.Secondary, brand.inkSecondary)
                setPadding(0, dp(2), 0, 0)
            })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(Ui.SPACE_L) })
        if (chevron) addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_chevron_right)
            imageTintList = ColorStateList.valueOf(brand.inkTertiary)
        }, LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginStart = dp(Ui.SPACE_S) })
        if (action != null) addView(Components.pillButton(context, action, brand.accent, brand.onAccent) { onClick?.invoke() }.apply {
            isFocusable = false
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(34)).apply { marginStart = dp(Ui.SPACE_S) })
    }

    private fun isHome() = getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_HOME)

    private fun dp(value: Int) = Ui.dp(this, value)
    private fun dp(value: Float) = value * resources.displayMetrics.density

    // endregion

    companion object {
        private const val PRIMARY = "primary"
        private const val INTRO_DONE = "introDone"

        /** Opens setup again from the start, from Settings. */
        fun start(context: Context) {
            context.getSharedPreferences("onboarding", MODE_PRIVATE).edit().clear().apply()
            context.startActivity(Intent(context, OnboardingActivity::class.java))
        }

        /** Opens the welcome the first time the launcher runs. */
        fun showIfNeeded(context: Context): Boolean {
            if (Prefs(context).onboarded) return false
            context.startActivity(Intent(context, OnboardingActivity::class.java))
            return true
        }
    }
}

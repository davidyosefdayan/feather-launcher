package app.featherlauncher

import android.app.Activity
import android.app.WallpaperManager
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.ext.SdkExtensions
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * Choosing a wallpaper without leaving the launcher, laid out like iOS's gallery: Weather,
 * your own photo and a light and dark pair on top; then collections of photos picked for
 * Feather (from Unsplash, through Picsum: nature and abstract, no people and nothing
 * religious); then colors. Whatever is picked opens full screen under a mock clock and dock,
 * can be dragged into place, and is set for the home screen, the lock screen or both.
 */
class WallpaperActivity : Activity() {
    private lateinit var palette: Palette
    private lateinit var root: FrameLayout
    private lateinit var overlays: Overlays
    private val io = Executors.newFixedThreadPool(3)
    /**
     * Thumbnails load on their own, many at once, so the first rows fill in quickly and nothing
     * waits behind them; behind what's on screen, so scrolling stays smooth while they do.
     */
    private val thumbIo = Executors.newFixedThreadPool(8) { work ->
        Thread { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); work.run() }
    }
    private val main = Handler(Looper.getMainLooper())
    /** Thumbnails already loaded, up to 16 MB of them. */
    private val thumbs = object : LruCache<String, Bitmap>(16 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private var insets = Rect()
    /** Tiles waiting for their pictures, by address; each is read once, however many tiles want it. */
    private val waiting = HashMap<String, MutableList<ImageView>>()
    /** Tiles not near the screen yet; their pictures are read as they come near ([loadNearby]). */
    private val unloaded = ArrayList<Pair<ImageView, String>>()
    private val spot = IntArray(2)

    private var scroll: android.widget.ScrollView? = null
    /** The preview on top of the page, if one is open. */
    private var preview: Preview? = null
    /** Which half of the light and dark pair is being chosen (null: setting a wallpaper normally). */
    private var pairTarget: Boolean? = null
    /** The current wallpaper's pictures and words at the top of the page ([current]). */
    private var currentBlock: LinearLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.setDecorFitsSystemWindows(false)
        val prefs = Prefs(this)
        palette = Palette.from(this, prefs.colorStyle, prefs.themeMode, prefs.accentColor)
        root = FrameLayout(this).apply { setBackgroundColor(palette.surface) }
        overlays = Overlays(root) { palette }
        setContentView(root)
        window.insetsController?.setSystemBarsAppearance(
            if (palette.dark) 0 else WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
        )
        root.setOnApplyWindowInsetsListener { _, windowInsets ->
            val bars = windowInsets.getInsets(WindowInsets.Type.systemBars())
            val next = Rect(bars.left, bars.top, bars.right, bars.bottom)
            if (next != insets) {
                insets = next
                overlays.insets = insets
                build()
            }
            windowInsets
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT) { back() }
        root.viewTreeObserver.addOnScrollChangedListener { loadNearby() }
        root.viewTreeObserver.addOnGlobalLayoutListener { loadNearby() }
        // The insets usually come first and build the page; built here only if they didn't, so it's built once.
        root.post { if (scroll == null) build() }
    }

    // Back from another wallpaper app, the current wallpaper may have changed.
    override fun onResume() {
        super.onResume()
        fillCurrent()
    }

    override fun onDestroy() {
        io.shutdownNow()
        thumbIo.shutdownNow()
        super.onDestroy()
    }

    private fun back() {
        when {
            overlays.dismiss() -> Unit
            preview != null -> closePreview()
            pairTarget != null -> stopChoosingHalf()
            else -> finish()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) back()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // region Page

    private fun build() {
        val p = palette
        val scrollY = scroll?.scrollY ?: 0
        root.removeAllViews()
        unloaded.clear()
        currentBlock = null
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = header(p)
        page.addView(header)
        val tint = Ui.scrollTint(header, p.surface, p.surfaceScrolled)
        pairTarget?.let { page.addView(pairBanner(p, it)) }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(Ui.SPACE_S), 0, insets.bottom + dp(Ui.SPACE_XL))
            // Choosing one half of the pair: only pictures, not Weather or another pair.
            if (pairTarget == null) {
                addView(current())
                addView(sectionTitle("Choose a wallpaper", null))
                addView(featured())
            } else {
                addView(Components.group(this@WallpaperActivity, p, listOf(
                    Components.row(this@WallpaperActivity, p, R.drawable.ic_photo, "Your photo",
                        subtitle = "Choose a photo from the phone", chevron = true, inset = Ui.SPACE_L) { pickPhoto() },
                )))
            }
            addView(sectionTitle("Collections", "Photos from Unsplash, chosen for Feather"))
            COLLECTIONS.forEach { (name, ids) -> addView(collection(name, ids)) }
            addView(sectionTitle("Colors", null))
            addView(colors())
            if (pairTarget == null) addView(Components.group(this@WallpaperActivity, p, listOf(
                Components.row(this@WallpaperActivity, p, R.drawable.ic_open_external, "Other wallpaper apps",
                    subtitle = "Live wallpapers and other pickers", chevron = true, inset = Ui.SPACE_L) {
                    runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Wallpaper")) }
                },
            )).apply { (layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = dp(Ui.SPACE_XL) })
        }
        scroll = android.widget.ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
            setOnScrollChangeListener { _, _, y, _, _ -> tint(y > 0) }
            post { scrollTo(0, scrollY) }
        }
        page.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        preview?.let { root.addView(it.view) }
    }

    /** The back arrow and the title. It reaches up behind the status bar, so its tint does too. */
    private fun header(p: Palette) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(64) + insets.top
        setPadding(dp(Ui.SPACE_S), insets.top, dp(Ui.SPACE_L), 0)
        addView(ImageView(this@WallpaperActivity).apply {
            setImageResource(R.drawable.ic_arrow_back)
            imageTintList = ColorStateList.valueOf(p.text)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = Ui.pressable(this@WallpaperActivity, Ui.RADIUS_PILL)
            isFocusable = true
            contentDescription = "Back"
            setOnClickListener { back() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        addView(TextView(this@WallpaperActivity).apply {
            text = "Wallpaper"
            style(TextStyle.Title, p.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(Ui.SPACE_S)
        })
    }

    /**
     * The lock and home screens as they are now, and which kind of wallpaper that is. Empty
     * until [fillCurrent] has read them, and left out when Feather doesn't know ([CurrentWallpaper]).
     */
    private fun current(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = View.GONE
        // A card of its own, so it reads as what's set now and not as one more picture to choose.
        background = Ui.rounded(this@WallpaperActivity, palette.surfaceHigh, Ui.RADIUS_XL)
        setPadding(dp(Ui.SPACE_M), dp(Ui.SPACE_M), dp(Ui.SPACE_L), dp(Ui.SPACE_M))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(Ui.SPACE_L), dp(Ui.SPACE_XS), dp(Ui.SPACE_L), 0)
        }
        currentBlock = this
        fillCurrent()
    }

    private fun fillCurrent() {
        val block = currentBlock ?: return
        val p = palette
        val (screenWidth, screenHeight) = targetSize()
        val w = dp(CURRENT_WIDTH)
        val h = w * screenHeight / screenWidth
        if (io.isShutdown) return
        io.execute {
            val state = runCatching { CurrentWallpaper.read(this, w, h) }.getOrNull()
            main.post {
                if (currentBlock !== block) return@post
                block.removeAllViews()
                block.visibility = if (state == null) View.GONE else View.VISIBLE
                if (state == null) return@post
                val pictures = state.lock != null || state.home != null
                if (pictures) {
                    block.addView(screenPicture(state.lock, lock = true, h), LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT))
                    block.addView(screenPicture(state.home, lock = false, h), LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(Ui.SPACE_S)
                    })
                }
                block.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(this@WallpaperActivity).apply {
                        text = "Current wallpaper"
                        style(TextStyle.Caption, p.textSecondary)
                    })
                    addView(TextView(this@WallpaperActivity).apply {
                        text = state.title
                        style(TextStyle.Title, p.text)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                        setPadding(0, dp(Ui.SPACE_XS), 0, 0)
                    })
                    if (state.detail != null) addView(TextView(this@WallpaperActivity).apply {
                        text = state.detail
                        style(TextStyle.Secondary, p.textSecondary)
                        setPadding(0, dp(Ui.SPACE_XS), 0, 0)
                    })
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(if (pictures) Ui.SPACE_L else Ui.SPACE_S)
                })
            }
        }
    }

    /** One screen of [current]: its wallpaper under a small clock (lock) or dock (home), and its name. */
    private fun screenPicture(picture: Bitmap?, lock: Boolean, height: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(FrameLayout(this@WallpaperActivity).apply {
            background = Ui.rounded(this@WallpaperActivity, palette.surface, Ui.RADIUS_M)
            clipToOutline = true
            if (picture != null) addView(ImageView(this@WallpaperActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(picture)
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (picture != null && lock) addView(TextClock(this@WallpaperActivity).apply {
                format12Hour = "h:mm"
                format24Hour = "H:mm"
                setTextColor(0xFFFFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                setShadowLayer(dp(4).toFloat(), 0f, 0f, 0x66000000)
                includeFontPadding = false
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = height / 7
            })
            if (picture != null && !lock) addView(View(this@WallpaperActivity).apply {
                background = Ui.rounded(this@WallpaperActivity, 0x33000000, 8, 0x26FFFFFF)
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(16), Gravity.BOTTOM).apply {
                setMargins(dp(6), 0, dp(6), dp(6))
            })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        addView(TextView(this@WallpaperActivity).apply {
            text = if (lock) "Lock screen" else "Home screen"
            style(TextStyle.Caption, palette.textSecondary)
            typeface = android.graphics.Typeface.DEFAULT
            gravity = Gravity.CENTER
            setPadding(0, dp(Ui.SPACE_XS + 2), 0, 0)
        })
    }

    /** A tall rounded card, as the gallery's pictures are; its content fills it. */
    private fun card(description: String, onClick: () -> Unit) = FrameLayout(this).apply {
        background = Ui.rounded(this@WallpaperActivity, palette.surfaceHigh, Ui.RADIUS_L)
        clipToOutline = true
        foreground = Ui.pressable(this@WallpaperActivity, Ui.RADIUS_L)
        isFocusable = true
        contentDescription = description
        setOnClickListener { onClick() }
    }

    /** A card's name under it, with a quieter line under that. */
    private fun captioned(card: View, title: String, subtitle: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(FEATURED_HEIGHT)))
        addView(TextView(this@WallpaperActivity).apply {
            text = title
            style(TextStyle.Label, palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(2), dp(Ui.SPACE_S), 0, 0)
        })
        addView(TextView(this@WallpaperActivity).apply {
            text = subtitle
            style(TextStyle.Caption, palette.textSecondary)
            typeface = android.graphics.Typeface.DEFAULT
            setPadding(dp(2), dp(2), 0, 0)
        })
    }

    private fun centeredIcon(icon: Int) = ImageView(this).apply {
        setImageResource(icon)
        imageTintList = ColorStateList.valueOf(palette.textSecondary)
        scaleType = ImageView.ScaleType.CENTER
    }

    /** Weather, your own photo, and the light and dark pair, side by side on top. */
    private fun featured(): View = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        setPadding(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), 0)
        addView(featuredRow())
    }

    /** The top cards at full size, a row that scrolls sideways rather than squeezing them. */
    private fun featuredRow(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        val on = Prefs(this@WallpaperActivity).weatherWallpaper
        listOf(
            captioned(weatherCard(), "Weather", if (on) "In use" else "Updates both screens"),
            captioned(card("Your photo") { pickPhoto() }.apply {
                addView(centeredIcon(R.drawable.ic_photo), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }, "Your photo", "From the phone"),
            captioned(shuffleCard(), "Photo Shuffle", if (Prefs(this@WallpaperActivity).shuffleOn) "In use" else "Rotates photos automatically"),
            captioned(pairPreview(), "Light & dark", if (DarkMode.hasPair(this@WallpaperActivity)) "In use" else "Switches with dark mode"),
        ).forEachIndexed { i, v ->
            addView(v, LinearLayout.LayoutParams(dp(FEATURED_WIDTH), ViewGroup.LayoutParams.WRAP_CONTENT).apply { if (i > 0) marginStart = dp(Ui.SPACE_M) })
        }
    }

    /**
     * The Weather wallpaper, showing the sky as it is now. It's set for the home and lock
     * screens, and Feather keeps it up to date ([WeatherWallpaper]).
     */
    private fun weatherCard(): View {
        val picture = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        Thread {
            val place = ClockInfo(this).place()
            val sky = place?.let { Weather.at(it) {} }?.sky ?: Sky.PARTLY
            val bitmap = WeatherScene.draw(dp(FEATURED_WIDTH), dp(FEATURED_HEIGHT), sky, WeatherWallpaper.timeOfDay(place))
            main.post { picture.setImageBitmap(bitmap) }
        }.start()
        return card("Weather wallpaper") {
            WeatherWallpaper.start(this) { ok ->
                if (ok) {
                    startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    finish()
                } else {
                    Toast.makeText(this, "Couldn't set the wallpaper", Toast.LENGTH_SHORT).show()
                }
            }
        }.apply { addView(picture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) }
    }

    /** Photo Shuffle: a fan of the photos it would use. Opens its sheet. */
    private fun shuffleCard(): View = card("Photo Shuffle") { shuffleSheet() }.apply {
        addView(centeredIcon(R.drawable.ic_shuffle), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** What Photo Shuffle goes through, and how often it changes. */
    private fun shuffleSheet() {
        val p = palette
        val prefs = Prefs(this)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(Ui.SPACE_L))
            addView(TextView(this@WallpaperActivity).apply {
                text = "Rotate your chosen photos or a collection on both the home and lock screens. Scheduled changes apply when the screen turns on or you return home. This replaces Weather wallpaper and removes any saved light and dark wallpaper pair."
                style(TextStyle.Secondary, p.textSecondary)
                setPadding(dp(Ui.SPACE_XL), 0, dp(Ui.SPACE_XL), dp(Ui.SPACE_L))
            })
            val sources = listOf(Components.row(this@WallpaperActivity, p, R.drawable.ic_photo, "Your photos",
                subtitle = "Choose photos for Photo Shuffle", chevron = true, inset = Ui.SPACE_L) {
                overlays.dismiss()
                @Suppress("DEPRECATION")
                startActivityForResult(photoPicker(many = true), REQUEST_SHUFFLE)
            }) + COLLECTIONS.map { (name, ids) ->
                Components.row(this@WallpaperActivity, p, R.drawable.ic_shuffle, name, subtitle = "${ids.size} photos · Internet required",
                    color = if (prefs.shuffleOn && prefs.shuffleCollection == name) p.accent else p.text, inset = Ui.SPACE_L) {
                    overlays.dismiss()
                    Shuffle.start(this@WallpaperActivity, name) { ok -> shuffleStarted(ok) }
                }
            }
            addView(Components.group(this@WallpaperActivity, p, sources))
            addView(Components.group(this@WallpaperActivity, p, listOfNotNull(
                Components.row(this@WallpaperActivity, p, R.drawable.ic_time, "Change frequency", subtitle = prefs.shuffleEvery.label,
                    chevron = true, inset = Ui.SPACE_L) {
                    val options = Shuffle.Every.entries
                    Components.choiceSheet(this@WallpaperActivity, p, overlays, "Change frequency", options.map { it.label to null },
                        options.indexOf(prefs.shuffleEvery)) { prefs.shuffleEvery = options[it] }
                },
                if (prefs.shuffleOn) Components.row(this@WallpaperActivity, p, R.drawable.ic_close, "Turn off Photo Shuffle",
                    color = p.danger, inset = Ui.SPACE_L) {
                    CurrentWallpaper.keep(this@WallpaperActivity)
                    Shuffle.stop(this@WallpaperActivity)
                    overlays.dismiss()
                    build()
                } else null,
            )).apply { (layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = dp(Ui.SPACE_M) })
        }
        // Taller than a small screen: it scrolls.
        val scroll = android.widget.ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(column)
        }
        overlays.showSheet("Photo Shuffle", scroll, scrollable = scroll)
    }

    private fun shuffleStarted(ok: Boolean) {
        if (ok) {
            startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        } else {
            Toast.makeText(this, "Couldn't start Photo Shuffle. Try again.", Toast.LENGTH_SHORT).show()
        }
    }

    /** The pair's two pictures, half and half, or an invitation to choose them. Opens the pair's sheet. */
    private fun pairPreview(): View = card("Light and dark wallpapers") { pairSheet() }.apply {
        val halves = listOf(false, true).map { DarkMode.pairFile(this@WallpaperActivity, it) }
        if (halves.none { it.exists() }) {
            addView(centeredIcon(R.drawable.ic_moon), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            return@apply
        }
        addView(LinearLayout(this@WallpaperActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            halves.forEach { file ->
                addView(ImageView(this@WallpaperActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    if (file.exists()) io.execute {
                        val b = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 8 })
                        main.post { setImageBitmap(b) }
                    }
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            }
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /**
     * Where the pair is put together: both halves, each chosen from here. It comes back after
     * each half is chosen, until both are, and says which one is still missing.
     */
    private fun pairSheet() {
        val light = DarkMode.pairFile(this, false).exists()
        val dark = DarkMode.pairFile(this, true).exists()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(Ui.SPACE_L))
            addView(TextView(this@WallpaperActivity).apply {
                text = "One for light mode and one for dark mode. The wallpaper changes when dark mode turns on or off."
                style(TextStyle.Secondary, palette.textSecondary)
                setPadding(dp(Ui.SPACE_XL), 0, dp(Ui.SPACE_XL), dp(Ui.SPACE_L))
            })
            if (light != dark) addView(TextView(this@WallpaperActivity).apply {
                text = "Choose the ${if (light) "dark" else "light"} mode wallpaper to finish."
                style(TextStyle.Label, palette.text)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(dp(Ui.SPACE_XL), 0, dp(Ui.SPACE_XL), dp(Ui.SPACE_L))
            })
            addView(pairCard())
        }
        overlays.showSheet("Light and dark", column)
    }

    /** Back from choosing one half, without one: the pair's sheet again. */
    private fun stopChoosingHalf() {
        pairTarget = null
        build()
        pairSheet()
    }

    /** The two halves of the pair, side by side: each shows its picture, or asks to choose one. */
    private fun pairCard(): View {
        val p = palette
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), 0)
            listOf(false, true).forEach { dark ->
                addView(LinearLayout(this@WallpaperActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    val file = DarkMode.pairFile(this@WallpaperActivity, dark)
                    addView(FrameLayout(this@WallpaperActivity).apply {
                        background = Ui.rounded(this@WallpaperActivity, p.surfaceHigh, Ui.RADIUS_M)
                        clipToOutline = true
                        foreground = Ui.pressable(this@WallpaperActivity, Ui.RADIUS_M)
                        isFocusable = true
                        contentDescription = if (dark) "Dark mode wallpaper" else "Light mode wallpaper"
                        if (file.exists()) {
                            addView(ImageView(this@WallpaperActivity).apply {
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                io.execute {
                                    val b = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 4 })
                                    main.post { setImageBitmap(b) }
                                }
                            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                        } else {
                            addView(LinearLayout(this@WallpaperActivity).apply {
                                orientation = LinearLayout.VERTICAL
                                gravity = Gravity.CENTER
                                addView(ImageView(this@WallpaperActivity).apply {
                                    setImageResource(R.drawable.ic_add)
                                    imageTintList = ColorStateList.valueOf(p.textSecondary)
                                }, LinearLayout.LayoutParams(dp(24), dp(24)))
                                addView(TextView(this@WallpaperActivity).apply {
                                    text = "Choose"
                                    style(TextStyle.Secondary, p.textSecondary)
                                    gravity = Gravity.CENTER
                                    setPadding(0, dp(Ui.SPACE_XS), 0, 0)
                                })
                            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                        }
                        setOnClickListener {
                            overlays.dismiss()
                            pairTarget = dark
                            build()
                        }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(150)))
                    addView(LinearLayout(this@WallpaperActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        setPadding(0, dp(Ui.SPACE_S), 0, 0)
                        addView(ImageView(this@WallpaperActivity).apply {
                            setImageResource(if (dark) R.drawable.ic_moon else R.drawable.ic_sunrise)
                            imageTintList = ColorStateList.valueOf(p.textSecondary)
                        }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(Ui.SPACE_XS + 2) })
                        addView(TextView(this@WallpaperActivity).apply {
                            text = if (dark) "Dark mode" else "Light mode"
                            style(TextStyle.Secondary, p.textSecondary)
                        })
                    })
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (!dark) marginEnd = dp(Ui.SPACE_S)
                })
            }
        }.let { card ->
            if (!DarkMode.hasPair(this) && !DarkMode.pairFile(this, false).exists() && !DarkMode.pairFile(this, true).exists()) return card
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(card)
                addView(TextView(this@WallpaperActivity).apply {
                    text = if (DarkMode.hasPair(this@WallpaperActivity)) "Remove wallpaper pair" else "Clear selected wallpaper"
                    style(TextStyle.Label, p.accent)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setPadding(dp(Ui.SPACE_XL), dp(Ui.SPACE_M), dp(Ui.SPACE_XL), 0)
                    background = Ui.pressable(this@WallpaperActivity, Ui.RADIUS_PILL)
                    isFocusable = true
                    setOnClickListener {
                        CurrentWallpaper.keep(this@WallpaperActivity)
                        DarkMode.clearPair(this@WallpaperActivity)
                        overlays.dismiss()
                        build()
                    }
                })
            }
        }
    }

    /** While choosing one half of the pair: which one, and a way to stop. */
    private fun pairBanner(p: Palette, dark: Boolean) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_XS), 0)
        background = Ui.rounded(this@WallpaperActivity, p.accentSurface, Ui.RADIUS_M)
        addView(ImageView(this@WallpaperActivity).apply {
            setImageResource(if (dark) R.drawable.ic_moon else R.drawable.ic_sunrise)
            imageTintList = ColorStateList.valueOf(p.text)
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        addView(TextView(this@WallpaperActivity).apply {
            text = "Choose the ${if (dark) "dark" else "light"} mode wallpaper"
            style(TextStyle.Label, p.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(Ui.SPACE_M) })
        addView(ImageView(this@WallpaperActivity).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = ColorStateList.valueOf(p.textSecondary)
            scaleType = ImageView.ScaleType.CENTER
            background = Ui.pressable(this@WallpaperActivity, Ui.RADIUS_PILL)
            isFocusable = true
            contentDescription = "Stop choosing"
            setOnClickListener { stopChoosingHalf() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
            setMargins(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), dp(Ui.SPACE_S))
        }
    }

    private fun sectionTitle(title: String, subtitle: String?) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(Ui.SPACE_XL), dp(Ui.SPACE_XL), dp(Ui.SPACE_XL), dp(Ui.SPACE_M))
        addView(TextView(this@WallpaperActivity).apply {
            text = title
            style(TextStyle.Title, palette.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        })
        if (subtitle != null) addView(TextView(this@WallpaperActivity).apply {
            text = subtitle
            style(TextStyle.Secondary, palette.textSecondary)
            setPadding(0, dp(Ui.SPACE_XS), 0, 0)
        })
    }

    /** One collection: its name, then its photos in a row that scrolls sideways. */
    private fun collection(name: String, ids: List<Int>): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(this@WallpaperActivity).apply {
            text = name
            style(TextStyle.Label, palette.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(Ui.SPACE_XL), dp(Ui.SPACE_M), dp(Ui.SPACE_XL), dp(Ui.SPACE_S))
        })
        addView(sideways(ids.map { id ->
            ImageView(this@WallpaperActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = Ui.rounded(this@WallpaperActivity, palette.surfaceHigh, Ui.RADIUS_M)
                clipToOutline = true
                foreground = Ui.pressable(this@WallpaperActivity, Ui.RADIUS_M)
                isFocusable = true
                contentDescription = name
                // Just big enough for the tile, so each is a few kilobytes.
                val url = "https://picsum.photos/id/$id/${dp(TILE_WIDTH)}/${dp(TILE_HEIGHT)}"
                setTag(R.id.wallpaper_thumb, id)
                thumbs.get(url)?.let(::setImageBitmap) ?: unloaded.add(this to url)
                setOnClickListener { openPhoto(id, name) }
            }
        }))
    }

    /** Tiles in a row that scrolls sideways, inset to line up with the page. */
    private fun sideways(tiles: List<View>) = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        setPadding(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), 0)
        addView(LinearLayout(this@WallpaperActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            tiles.forEachIndexed { i, tile ->
                addView(tile, LinearLayout.LayoutParams(dp(TILE_WIDTH), dp(TILE_HEIGHT)).apply { if (i > 0) marginStart = dp(Ui.SPACE_S) })
            }
        })
    }

    private fun colors(): View = sideways(COLORS.map { (name, stops) ->
        ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_XY
            background = Ui.rounded(this@WallpaperActivity, palette.surfaceHigh, Ui.RADIUS_M)
            clipToOutline = true
            foreground = Ui.pressable(this@WallpaperActivity, Ui.RADIUS_M)
            isFocusable = true
            contentDescription = name
            setImageBitmap(colorPicture(dp(TILE_WIDTH), dp(TILE_HEIGHT), stops))
            setOnClickListener {
                val (w, h) = targetSize()
                openPreview(colorPicture(w, h, stops), name, null)
            }
        }
    })

    // endregion

    // region Picking a photo from the phone

    private fun pickPhoto() {
        @Suppress("DEPRECATION")
        startActivityForResult(photoPicker(many = false), REQUEST_PHOTO)
    }

    /**
     * The system's photo picker, which needs no permission and shows only what's chosen to the
     * app. Android 11 and 12 get it from a system update; phones without it choose photos with
     * the phone's file picker, which works the same way.
     */
    private fun photoPicker(many: Boolean): Intent =
        if (SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 2) {
            Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*").apply {
                if (many) putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, MediaStore.getPickImagesMaxLimit())
            }
        } else {
            Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, many)
        }

    @Deprecated("Platform Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST_SHUFFLE && resultCode == RESULT_OK && data != null) {
            val uris = data.clipData?.let { clip -> (0 until clip.itemCount).map { clip.getItemAt(it).uri } } ?: listOfNotNull(data.data)
            if (uris.isEmpty()) return
            Toast.makeText(this, "Setting up Photo Shuffle…", Toast.LENGTH_SHORT).show()
            Shuffle.startWithPhotos(this, uris) { ok -> shuffleStarted(ok) }
            return
        }
        val uri = data?.data?.takeIf { requestCode == REQUEST_PHOTO && resultCode == RESULT_OK } ?: return
        loadInto("Your photo", null) { decode(uri) }
    }

    private fun decode(uri: Uri): Bitmap? = runCatching {
        val (w, h) = targetSize()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        // Big enough to cover the screen (and a bit for moving it around), no bigger.
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= w && bounds.outHeight / (sample * 2) >= h) sample *= 2
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
    }.getOrNull()

    // endregion

    // region Preview

    private fun openPhoto(id: Int, collection: String) {
        val (w, h) = targetSize()
        // Picsum resizes and crops on its side; a little wider than the screen leaves room to move it.
        val width = (w * 1.3f).toInt()
        loadInto(collection, "Unsplash") { download("https://picsum.photos/id/$id/$width/$h") }
    }

    /** Shows the preview right away with a loading note, then the picture once [load] returns it. */
    private fun loadInto(title: String, source: String?, load: () -> Bitmap?) {
        val p = Preview(title, source)
        preview = p
        root.addView(p.view)
        io.execute {
            val bitmap = load()
            main.post {
                if (preview !== p) return@post
                if (bitmap == null) {
                    closePreview()
                    Toast.makeText(this, "Couldn't open that picture", Toast.LENGTH_SHORT).show()
                } else {
                    p.show(bitmap)
                }
            }
        }
    }

    private fun openPreview(bitmap: Bitmap, title: String, source: String?) {
        val p = Preview(title, source)
        preview = p
        root.addView(p.view)
        p.show(bitmap)
    }

    private fun closePreview() {
        val p = preview ?: return
        preview = null
        p.view.animate().alpha(0f).setDuration(150).withEndAction { root.removeView(p.view) }.start()
    }

    /**
     * Full screen: the picture (dragged to reposition), a mock clock and dock so it's clear how
     * the home screen will look, and the button to set it.
     */
    private inner class Preview(private val title: String, source: String?) {
        private val image = PanImage()
        private val loadingNote = TextView(this@WallpaperActivity).apply {
            text = "Loading…"
            style(TextStyle.Secondary, 0xCCFFFFFF.toInt())
            gravity = Gravity.CENTER
        }
        private val hint = TextView(this@WallpaperActivity).apply {
            text = "Pinch to zoom, drag to move"
            style(TextStyle.Label, 0xFFFFFFFF.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            setPadding(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), 0)
            background = Ui.rounded(this@WallpaperActivity, 0x66000000, Ui.RADIUS_PILL)
            visibility = View.GONE
        }
        /** Set while choosing one half of the light and dark pair. */
        private val forPair = pairTarget
        private val setButton = Components.pillButton(this@WallpaperActivity,
            when (forPair) {
                true -> "Use for dark mode"
                false -> "Use for light mode"
                null -> "Set wallpaper"
            }, 0xFFFFFFFF.toInt(), 0xFF1B1C1F.toInt()) { if (forPair != null) usePair(forPair) else chooseWhere() }

        val view: View = FrameLayout(this@WallpaperActivity).apply {
            setBackgroundColor(0xFF000000.toInt())
            isClickable = true
            alpha = 0f
            animate().alpha(1f).setDuration(180).start()
            addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(loadingNote, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
            // How to place it, in the open middle of the screen; it fades once the picture is moved.
            addView(hint, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36), Gravity.CENTER))
            // A sample of the home screen on top, so the picture is judged in place.
            addView(LinearLayout(this@WallpaperActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, insets.top + dp(48), 0, 0)
                addView(TextClock(this@WallpaperActivity).apply {
                    format12Hour = "h:mm"
                    format24Hour = "H:mm"
                    setTextColor(0xFFFFFFFF.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 72f)
                    typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                    setShadowLayer(dp(8).toFloat(), 0f, 0f, 0x66000000)
                    includeFontPadding = false
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                })
                addView(TextClock(this@WallpaperActivity).apply {
                    format12Hour = "EEE, MMMM d"
                    format24Hour = "EEE, MMMM d"
                    setTextColor(0xFFFFFFFF.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                    setShadowLayer(dp(6).toFloat(), 0f, 0f, 0x66000000)
                    setPadding(0, dp(6), 0, 0)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                })
                isClickable = false
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
            // Back, the title and who took it, at the top.
            addView(LinearLayout(this@WallpaperActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(Ui.SPACE_S), insets.top, dp(Ui.SPACE_L), 0)
                addView(ImageView(this@WallpaperActivity).apply {
                    setImageResource(R.drawable.ic_arrow_back)
                    imageTintList = ColorStateList.valueOf(0xFFFFFFFF.toInt())
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    background = Ui.pressable(this@WallpaperActivity, Ui.RADIUS_PILL, focusColor = 0xFFFFFFFF.toInt())
                    isFocusable = true
                    contentDescription = "Back"
                    setOnClickListener { closePreview() }
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
                addView(TextView(this@WallpaperActivity).apply {
                    text = if (source != null) "$title · $source" else title
                    style(TextStyle.Secondary, 0xE6FFFFFF.toInt())
                    setShadowLayer(dp(4).toFloat(), 0f, 0f, 0x88000000.toInt())
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(Ui.SPACE_S) })
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP))
            // The dock, the hint and the button at the bottom.
            addView(LinearLayout(this@WallpaperActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), 0, dp(16), insets.bottom + dp(Ui.SPACE_M))
                addView(View(this@WallpaperActivity).apply {
                    background = Ui.rounded(this@WallpaperActivity, 0x33000000, Ui.RADIUS_BAR, 0x26FFFFFF)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(Ui.DOCK_HEIGHT)))
                addView(setButton, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
                    topMargin = dp(Ui.SPACE_M)
                })
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }

        init {
            setButton.isEnabled = false
            setButton.alpha = 0.5f
        }

        fun show(bitmap: Bitmap) {
            loadingNote.visibility = View.GONE
            image.setPicture(bitmap)
            hint.visibility = View.VISIBLE
            image.onMoved = { hint.animate().alpha(0f).setDuration(200).start() }
            setButton.isEnabled = true
            setButton.alpha = 1f
            setButton.requestFocus()
        }

        /**
         * Which screens get the picture: the lock and home screens side by side, each with a
         * tick (both to begin with), and a switch that blurs it on the home screen. Setting one
         * screen at a time gives each its own picture.
         */
        private fun chooseWhere() {
            val p = palette
            val ctx = this@WallpaperActivity
            val (screenWidth, screenHeight) = targetSize()
            val w = dp(WHERE_WIDTH)
            val h = w * screenHeight / screenWidth
            val sharp = image.visibleArea(w to h) ?: return
            val soft by lazy { blurred(sharp) }
            var lock = true
            var home = true
            var blur = false
            val pictures = ArrayList<ImageView>()
            val ticks = ArrayList<ImageView>()
            fun screen(isLock: Boolean, onToggle: () -> Unit) = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(dp(Ui.SPACE_S), dp(Ui.SPACE_S), dp(Ui.SPACE_S), dp(Ui.SPACE_S))
                foreground = Ui.pressable(ctx, Ui.RADIUS_M)
                isFocusable = true
                contentDescription = if (isLock) "Lock screen" else "Home screen"
                addView(ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = Ui.rounded(ctx, p.surfaceHigh, Ui.RADIUS_M)
                    clipToOutline = true
                    setImageBitmap(sharp)
                    pictures += this
                }, LinearLayout.LayoutParams(w, h))
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(Ui.SPACE_S), 0, 0)
                    addView(Components.checkBox(ctx, p, true).also { ticks += it }, LinearLayout.LayoutParams(dp(22), dp(22)))
                    addView(TextView(ctx).apply {
                        text = if (isLock) "Lock screen" else "Home screen"
                        style(TextStyle.Secondary, p.text)
                        maxLines = 1
                        setPadding(dp(Ui.SPACE_S), 0, 0, 0)
                    })
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                setOnClickListener { onToggle() }
            }
            lateinit var blurRow: View
            lateinit var button: View
            fun show() {
                pictures[0].alpha = if (lock) 1f else 0.35f
                pictures[1].alpha = if (home) 1f else 0.35f
                pictures[1].setImageBitmap(if (blur && home) soft else sharp)
                ticks[0].isSelected = lock
                ticks[1].isSelected = home
                blurRow.isEnabled = home
                blurRow.isFocusable = home
                blurRow.alpha = if (home) 1f else 0.4f
                button.isEnabled = lock || home
                button.isFocusable = lock || home
                button.alpha = if (lock || home) 1f else 0.4f
            }
            blurRow = Components.toggleRow(ctx, p, R.drawable.ic_drop, "Blur the home screen", false) {
                blur = it
                show()
            }
            button = Components.pillButton(ctx, "Set wallpaper", p.accent, p.onAccent) {
                overlays.dismiss()
                apply(lock, home, blur)
            }
            val column = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, 0, dp(Ui.SPACE_L))
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(screen(true) { lock = !lock; show() })
                    addView(screen(false) { home = !home; show() }, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = dp(Ui.SPACE_S) })
                })
                addView(Components.group(ctx, p, listOf(blurRow)).apply {
                    (layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = dp(Ui.SPACE_M)
                })
                addView(button, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply {
                    setMargins(dp(Ui.SPACE_L), dp(Ui.SPACE_L), dp(Ui.SPACE_L), 0)
                })
            }
            show()
            overlays.showSheet("Set wallpaper", column)
            button.requestFocus()
        }

        /** Keeps the picture as one half of the pair: home once both are chosen, otherwise back to the pair's sheet for the other. */
        private fun usePair(dark: Boolean) {
            val cropped = image.visibleArea(targetSize()) ?: return
            setButton.isEnabled = false
            // Weather and Photo Shuffle stay on until there's a whole pair to take their place.
            if (DarkMode.pairFile(this@WallpaperActivity, !dark).exists()) {
                WeatherWallpaper.stop(this@WallpaperActivity)
                Shuffle.stop(this@WallpaperActivity)
            }
            DarkMode.saveToPair(this@WallpaperActivity, cropped, dark) {
                if (DarkMode.hasPair(this@WallpaperActivity)) {
                    startActivity(Intent(this@WallpaperActivity, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    finish()
                } else {
                    pairTarget = null
                    preview = null
                    build()
                    pairSheet()
                }
            }
        }

        /**
         * Crops what's on screen to the wallpaper's size and sets it on the [lock] and [home]
         * screens, then goes home to show it. With [blur], the home screen gets a soft blur of it.
         */
        private fun apply(lock: Boolean, home: Boolean, blur: Boolean) {
            // The screens that get the picture as it is.
            val which = (if (lock) WallpaperManager.FLAG_LOCK else 0) or (if (home && !blur) WallpaperManager.FLAG_SYSTEM else 0)
            // A wallpaper set on its own replaces the pair (otherwise the next mode switch would
            // undo it) and the Weather wallpaper (which would replace it when the sky changes).
            // A screen that isn't set here keeps their picture, so a copy of it is kept first.
            CurrentWallpaper.keep(this@WallpaperActivity)
            if (home) DarkMode.clearPair(this@WallpaperActivity)
            WeatherWallpaper.stop(this@WallpaperActivity)
            Shuffle.stop(this@WallpaperActivity)
            val cropped = image.visibleArea(targetSize()) ?: return
            setButton.isEnabled = false
            (setButton as TextView).text = "Setting…"
            io.execute {
                val ok = runCatching {
                    val manager = WallpaperManager.getInstance(this@WallpaperActivity)
                    if (which != 0) manager.setBitmap(cropped, null, true, which)
                    val soft = if (home && blur) blurred(cropped) else null
                    if (soft != null) manager.setBitmap(soft, null, true, WallpaperManager.FLAG_SYSTEM)
                    CurrentWallpaper.set(this@WallpaperActivity, which, cropped, title, soft)
                }.isSuccess
                main.post {
                    if (ok) {
                        startActivity(Intent(this@WallpaperActivity, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        finish()
                    } else {
                        (setButton as TextView).text = "Set wallpaper"
                        setButton.isEnabled = true
                        Toast.makeText(this@WallpaperActivity, "Couldn't set the wallpaper", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }

    /** A picture that fills the screen; it can be pinched bigger and dragged to choose which part shows. */
    private inner class PanImage : View(this@WallpaperActivity), OwnsDrag {
        private var bitmap: Bitmap? = null
        private val matrix = Matrix()
        /** The smallest the picture goes: just covering the screen. */
        private var cover = 1f
        private var scale = 1f
        /** A second finger came or went: the next move only notes where the finger is, so the picture doesn't jump. */
        private var regrab = false
        /** How far apart two fingers were at the last move, 0 when that's to be measured afresh. */
        private var span = 0f
        private var dx = 0f
        private var dy = 0f
        private var lastX = 0f
        private var lastY = 0f
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        var onMoved: (() -> Unit)? = null

        init {
            isFocusable = false
        }

        fun setPicture(b: Bitmap) {
            bitmap = b
            fit()
            invalidate()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = fit()

        /** Covers the view, centered. */
        private fun fit() {
            val b = bitmap ?: return
            if (width == 0) return
            cover = max(width / b.width.toFloat(), height / b.height.toFloat())
            scale = cover
            dx = (width - b.width * scale) / 2
            dy = (height - b.height * scale) / 2
        }

        /** Moves only as far as the picture still covers the whole screen. */
        private fun keepCovering(b: Bitmap) {
            dx = dx.coerceIn(width - b.width * scale, 0f)
            dy = dy.coerceIn(height - b.height * scale, 0f)
        }

        override fun onDraw(canvas: Canvas) {
            val b = bitmap ?: return
            matrix.setScale(scale, scale)
            matrix.postTranslate(dx, dy)
            canvas.drawBitmap(b, matrix, paint)
        }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val b = bitmap ?: return false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = event.x
                    lastY = event.y
                    regrab = false
                    span = 0f
                }
                MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                    regrab = true
                    span = 0f
                }
                MotionEvent.ACTION_MOVE -> if (event.pointerCount >= 2) {
                    // Two fingers: bigger or smaller as they spread or close, and along with the point between them.
                    val midX = (event.getX(0) + event.getX(1)) / 2
                    val midY = (event.getY(0) + event.getY(1)) / 2
                    val now = kotlin.math.hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
                    if (span > 0f && now > 0f) {
                        val next = (scale * now / span).coerceIn(cover, cover * MAX_ZOOM)
                        val change = next / scale
                        dx = midX - (lastX - dx) * change
                        dy = midY - (lastY - dy) * change
                        scale = next
                        keepCovering(b)
                        invalidate()
                        onMoved?.invoke()
                    }
                    span = now
                    lastX = midX
                    lastY = midY
                } else {
                    if (!regrab) {
                        dx += event.x - lastX
                        dy += event.y - lastY
                        keepCovering(b)
                        invalidate()
                        onMoved?.invoke()
                    }
                    regrab = false
                    lastX = event.x
                    lastY = event.y
                }
            }
            return true
        }

        /** What's on screen, at [size]. */
        fun visibleArea(size: Pair<Int, Int>): Bitmap? {
            val b = bitmap ?: return null
            val (w, h) = size
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val k = w / width.toFloat()
            Canvas(out).drawBitmap(b, Matrix().apply {
                setScale(scale * k, scale * k)
                postTranslate(dx * k, dy * k)
            }, paint)
            return out
        }
    }

    // endregion

    // region Pictures

    /** The size the wallpaper is set at: the screen's, in pixels. */
    private fun targetSize(): Pair<Int, Int> {
        val m = resources.displayMetrics
        val bounds = windowManager.currentWindowMetrics.bounds
        return max(bounds.width(), m.widthPixels) to max(bounds.height(), m.heightPixels)
    }

    /**
     * [bitmap] softly blurred and a little darker, for the home screen under a sharp lock screen.
     * Shrinking a picture a lot and growing it back with smoothing blurs it evenly; doing it in
     * steps keeps the blur free of blocks.
     */
    private fun blurred(bitmap: Bitmap): Bitmap {
        var small = bitmap
        repeat(4) { small = Bitmap.createScaledBitmap(small, maxOf(1, small.width / 2), maxOf(1, small.height / 2), true) }
        var big = small
        repeat(4) { big = Bitmap.createScaledBitmap(big, big.width * 2, big.height * 2, true) }
        return Bitmap.createScaledBitmap(big, bitmap.width, bitmap.height, true).also {
            Canvas(it).drawColor(0x26000000)
        }
    }

    /**
     * A color wallpaper: [stops] blended corner to corner, with a soft glow of the lightest
     * near the top so it has depth rather than looking flat.
     */
    private fun colorPicture(w: Int, h: Int, stops: IntArray): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            val canvas = Canvas(it)
            canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
                shader = LinearGradient(0f, 0f, w * 0.6f, h.toFloat(), stops, null, Shader.TileMode.CLAMP)
            })
            if (stops.distinct().size > 1) canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply {
                shader = android.graphics.RadialGradient(w * 0.8f, h * 0.15f, h * 0.55f,
                    (stops.last() and 0xFFFFFF) or 0x66000000, stops.last() and 0xFFFFFF, Shader.TileMode.CLAMP)
            })
        }

    /** Reads the pictures of tiles within a screen of what's showing, across and down. */
    private fun loadNearby() {
        val w = root.width
        val h = root.height
        if (w == 0) return
        val each = unloaded.iterator()
        while (each.hasNext()) {
            val (tile, url) = each.next()
            if (!tile.isAttachedToWindow || tile.width == 0) continue
            tile.getLocationInWindow(spot)
            if (spot[0] + tile.width < -w || spot[0] > 2 * w || spot[1] + tile.height < -h || spot[1] > 2 * h) continue
            each.remove()
            load(tile, url)
        }
    }

    private fun load(tile: ImageView, url: String) {
        thumbs.get(url)?.let { return tile.setImageBitmap(it) }
        waiting[url]?.let { it += tile; return }
        waiting[url] = mutableListOf(tile)
        val id = tile.getTag(R.id.wallpaper_thumb) as Int
        thumbIo.execute {
            val bitmap = thumbnail(id, url)
            main.post {
                if (bitmap != null) thumbs.put(url, bitmap)
                waiting.remove(url)?.forEach { it.setImageBitmap(bitmap) }
            }
        }
    }

    /** A tile's picture, kept on the phone after the first time so the page opens with them already there. */
    private fun thumbnail(id: Int, url: String): Bitmap? {
        val file = java.io.File(cacheDir, "wallpaper-thumbs/$id-${dp(TILE_WIDTH)}.jpg")
        if (file.exists()) BitmapFactory.decodeFile(file.path)?.let { return it }
        val bytes = runCatching { open(url).inputStream.use { it.readBytes() } }.getOrNull() ?: return null
        runCatching {
            file.parentFile?.mkdirs()
            file.writeBytes(bytes)
        }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }

    private fun download(url: String): Bitmap? = runCatching { open(url).inputStream.use(BitmapFactory::decodeStream) }.getOrNull()

    private fun open(url: String): HttpURLConnection = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 15_000
        instanceFollowRedirects = true
    }

    private fun dp(value: Int) = Ui.dp(this, value)

    // endregion

    companion object {
        private const val REQUEST_PHOTO = 41
        private const val REQUEST_SHUFFLE = 42

        /** The photo ids in the collection called [name], for [Shuffle]. */
        fun collection(name: String) = COLLECTIONS.firstOrNull { it.first == name }?.second

        /** How wide each screen of the current wallpaper is drawn, in dp. */
        private const val CURRENT_WIDTH = 72
        /** How wide each screen is drawn when choosing where a wallpaper goes, in dp. */
        private const val WHERE_WIDTH = 104
        /** How far a wallpaper can be pinched in, times the size that just covers the screen. */
        private const val MAX_ZOOM = 3f
        private const val FEATURED_WIDTH = 120
        private const val FEATURED_HEIGHT = 210
        private const val TILE_WIDTH = 112
        private const val TILE_HEIGHT = 200

        /**
         * Photos picked by hand from Picsum's Unsplash photos, by their Picsum id: nature,
         * sky and abstract, with no people in them and nothing religious.
         */
        private val COLLECTIONS = listOf(
            "Mountains" to listOf(29, 1043, 906, 908, 905, 961, 676, 664, 558, 599, 806, 873, 872, 235),
            "Sea and coast" to listOf(1041, 913, 909, 907, 1050, 871, 851, 853, 912, 973, 1053, 614, 716, 865, 1052),
            "Forest and green" to listOf(1039, 502, 498, 704, 666, 919, 634, 932, 924, 571, 958, 940, 915, 955),
            "Sky and night" to listOf(1022, 901, 724, 981, 825, 681, 683, 769, 794, 896, 715, 733, 583, 994),
            "Desert" to listOf(564, 829, 247, 261, 902, 184),
            "Abstract" to listOf(893, 1031, 948, 942, 677, 846, 1002),
        )

        /** Rich color blends: name and the colors from corner to corner. */
        private val COLORS = listOf(
            "Dusk" to intArrayOf(0xFF2E1A47.toInt(), 0xFF7B2F6B.toInt(), 0xFFF28A5B.toInt()),
            "Lagoon" to intArrayOf(0xFF0B3D4F.toInt(), 0xFF0F7C8C.toInt(), 0xFF7FD8C6.toInt()),
            "Midnight" to intArrayOf(0xFF050A1F.toInt(), 0xFF1B2A6B.toInt(), 0xFF4A63C9.toInt()),
            "Ember" to intArrayOf(0xFF2A0A0A.toInt(), 0xFF8C1D1D.toInt(), 0xFFF2703A.toInt()),
            "Meadow" to intArrayOf(0xFF0E2A1B.toInt(), 0xFF2F6B3A.toInt(), 0xFFA8C66C.toInt()),
            "Blossom" to intArrayOf(0xFF9C7BC2.toInt(), 0xFFE6A3B5.toInt(), 0xFFF6D5D0.toInt()),
            "Sky" to intArrayOf(0xFF3557C9.toInt(), 0xFF6FA8F5.toInt(), 0xFFBFE3FF.toInt()),
            "Sand" to intArrayOf(0xFF9E7650.toInt(), 0xFFD9B382.toInt(), 0xFFF3E3C3.toInt()),
            "Slate" to intArrayOf(0xFF1C1F26.toInt(), 0xFF3A4250.toInt(), 0xFF6B7A8F.toInt()),
            "Black" to intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt()),
        )
    }
}

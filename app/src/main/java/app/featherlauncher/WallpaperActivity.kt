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
 * Choosing a wallpaper without leaving the launcher, laid out like iOS's gallery: the current
 * wallpaper; Weather, your own photo and Photo Shuffle; then collections of photos picked for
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
    /** Showing the wallpapers to choose from, not the Wallpaper page. */
    private var choosing = false
    /** The current wallpaper's pictures and name at the top of the Wallpaper page ([current]). */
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
            choosing -> showGallery(false)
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
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(Ui.SPACE_S), 0, insets.bottom + dp(Ui.SPACE_XL))
            if (choosing) gallery(this) else wallpaperPage(this)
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
            text = if (choosing) "Wallpapers" else "Wallpaper"
            style(TextStyle.Title, p.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(Ui.SPACE_S)
        })
    }

    /**
     * The Wallpaper page, for the wallpaper in use: the lock and home screens as they are now, a
     * way to the wallpapers to choose from, and the wallpaper's settings. Choosing is a page of
     * its own ([gallery]), as on Pixel and Samsung phones.
     */
    private fun wallpaperPage(content: LinearLayout) {
        val p = palette
        val prefs = Prefs(this)
        fun spaced(view: View, top: Int = Ui.SPACE_M) = view.apply {
            (layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = dp(top)
        }
        content.addView(current())
        content.addView(spaced(Components.group(this, p, listOf(
            Components.row(this, p, R.drawable.ic_wallpaper, "Change wallpaper", chevron = true, inset = Ui.SPACE_L) { showGallery(true) },
        )), Ui.SPACE_L))
        if (prefs.shuffleOn) {
            content.addView(sectionTitle("Photo Shuffle", null))
            content.addView(Components.group(this, p, listOf(
                Components.row(this, p, R.drawable.ic_photo, "Photos", subtitle = prefs.shuffleCollection ?: "Your photos",
                    chevron = true, inset = Ui.SPACE_L) { shuffleSheet() },
                Components.row(this, p, R.drawable.ic_time, "Shuffle frequency", subtitle = prefs.shuffleEvery.label,
                    chevron = true, inset = Ui.SPACE_L) {
                    val options = Shuffle.Every.entries
                    Components.choiceSheet(this, p, overlays, "Shuffle frequency", options.map { it.label to null },
                        options.indexOf(prefs.shuffleEvery)) {
                        prefs.shuffleEvery = options[it]
                        build()
                    }
                },
                Components.row(this, p, R.drawable.ic_close, "Turn off Photo Shuffle", color = p.danger, inset = Ui.SPACE_L) {
                    CurrentWallpaper.keep(this)
                    Shuffle.stop(this)
                    build()
                },
            )))
        }
        content.addView(spaced(Components.group(this, p, listOf(
            Components.toggleRow(this, p, R.drawable.ic_moon, "Dim wallpaper when dark mode is on", prefs.dimWallpaper) {
                prefs.dimWallpaper = it
            },
        )), if (prefs.shuffleOn) Ui.SPACE_XL else Ui.SPACE_M))
    }

    /** The wallpapers to choose from: Weather, your photo, Photo Shuffle, collections and colors. */
    private fun gallery(content: LinearLayout) {
        val p = palette
        content.addView(featured())
        content.addView(sectionTitle("Collections", "Photos from Unsplash, chosen for Feather"))
        COLLECTIONS.forEach { (name, ids) -> content.addView(collection(name, ids)) }
        content.addView(sectionTitle("Colors", null))
        content.addView(colors())
        content.addView(Components.group(this, p, listOf(
            Components.row(this, p, R.drawable.ic_open_external, "Other wallpaper apps",
                subtitle = "Includes live wallpapers", chevron = true, inset = Ui.SPACE_L) {
                runCatching { startActivity(Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), "Wallpaper")) }
            },
        )).apply { (layoutParams as? ViewGroup.MarginLayoutParams)?.topMargin = dp(Ui.SPACE_XL) })
    }

    /** Opens the wallpapers to choose from, or goes back to the Wallpaper page; each starts at its top. */
    private fun showGallery(show: Boolean) {
        choosing = show
        scroll?.scrollTo(0, 0)
        build()
    }

    /**
     * The lock and home screens as they are now, side by side, with the wallpaper's name. Empty
     * until [fillCurrent] has read them, and left out when Feather doesn't know ([CurrentWallpaper]).
     */
    private fun current(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        visibility = View.GONE
        setPadding(0, dp(Ui.SPACE_S), 0, 0)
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
                val pictures = state != null && (state.lock != null || state.home != null)
                block.visibility = if (pictures) View.VISIBLE else View.GONE
                if (state == null || !pictures) return@post
                block.addView(LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(screenPicture(state.lock, lock = true, h), LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT))
                    addView(screenPicture(state.home, lock = false, h), LinearLayout.LayoutParams(w, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        marginStart = dp(Ui.SPACE_L)
                    })
                })
                if (state.title != null) block.addView(TextView(this).apply {
                    text = state.title
                    style(TextStyle.Body, p.text)
                    gravity = Gravity.CENTER
                    setPadding(dp(Ui.SPACE_XL), dp(Ui.SPACE_M), dp(Ui.SPACE_XL), 0)
                })
            }
        }
    }

    /** One screen of [current]: its wallpaper under a clock (lock) or dock (home), and its name. */
    private fun screenPicture(picture: Bitmap?, lock: Boolean, height: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        // The clock and dock are drawn to the picture's size, as on the phone's own screens.
        val k = CURRENT_WIDTH / 72f
        addView(FrameLayout(this@WallpaperActivity).apply {
            background = Ui.rounded(this@WallpaperActivity, palette.surfaceHigh, Ui.RADIUS_L)
            clipToOutline = true
            if (picture != null) addView(ImageView(this@WallpaperActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setImageBitmap(picture)
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (picture != null && lock) addView(TextClock(this@WallpaperActivity).apply {
                format12Hour = "h:mm"
                format24Hour = "H:mm"
                setTextColor(0xFFFFFFFF.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f * k)
                typeface = android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                setShadowLayer(dp(4) * k, 0f, 0f, 0x66000000)
                includeFontPadding = false
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
                topMargin = height / 7
            })
            if (picture != null && !lock) addView(View(this@WallpaperActivity).apply {
                background = Ui.rounded(this@WallpaperActivity, 0x33000000, (8 * k).toInt(), 0x26FFFFFF)
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (dp(16) * k).toInt(), Gravity.BOTTOM).apply {
                val m = (dp(6) * k).toInt()
                setMargins(m, 0, m, m)
            })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height))
        addView(TextView(this@WallpaperActivity).apply {
            text = if (lock) "Lock screen" else "Home screen"
            style(TextStyle.Secondary, palette.textSecondary)
            gravity = Gravity.CENTER
            setPadding(0, dp(Ui.SPACE_S), 0, 0)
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
        addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, tall(FEATURED_WIDTH)))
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

    /** Weather, your own photo and Photo Shuffle, side by side on top. */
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
            captioned(weatherCard(), "Weather", if (on) "In use" else "Home and lock screens"),
            captioned(card("Your photo") { pickPhoto() }.apply {
                addView(centeredIcon(R.drawable.ic_photo), FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            }, "Your photo", "From the phone"),
            captioned(shuffleCard(), "Photo Shuffle", if (Prefs(this@WallpaperActivity).shuffleOn) "In use" else "Changes photos automatically"),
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
            val bitmap = WeatherScene.draw(dp(FEATURED_WIDTH), tall(FEATURED_WIDTH), sky, WeatherWallpaper.timeOfDay(place))
            main.post { picture.setImageBitmap(bitmap) }
        }.start()
        return card("Weather wallpaper") { weatherPreview() }.apply { addView(picture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) }
    }

    /**
     * Weather full screen, as it looks now, before it's set, like every other wallpaper. It
     * can't be moved or zoomed: Feather draws it to fit, and it goes on both screens.
     */
    private fun weatherPreview() {
        val (w, h) = targetSize()
        loadInto("Weather", null, onSet = { done ->
            WeatherWallpaper.start(this) { ok ->
                if (ok) {
                    startActivity(Intent(this, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    finish()
                } else {
                    done()
                    Toast.makeText(this, "Couldn't set the wallpaper", Toast.LENGTH_SHORT).show()
                }
            }
        }) {
            val place = ClockInfo(this).place()
            val sky = place?.let { Weather.at(it) {} }?.sky ?: Sky.PARTLY
            WeatherScene.draw(w, h, sky, WeatherWallpaper.timeOfDay(place))
        }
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
                text = "Rotate your chosen photos or a collection on both the home and lock screens. Scheduled changes apply when the screen turns on or you return home. This replaces Weather wallpaper."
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
                Components.row(this@WallpaperActivity, p, R.drawable.ic_time, "Shuffle frequency", subtitle = prefs.shuffleEvery.label,
                    chevron = true, inset = Ui.SPACE_L) {
                    val options = Shuffle.Every.entries
                    Components.choiceSheet(this@WallpaperActivity, p, overlays, "Shuffle frequency", options.map { it.label to null },
                        options.indexOf(prefs.shuffleEvery)) { prefs.shuffleEvery = options[it] }
                },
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
                val url = "https://picsum.photos/id/$id/${dp(TILE_WIDTH)}/${tall(TILE_WIDTH)}"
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
                addView(tile, LinearLayout.LayoutParams(dp(TILE_WIDTH), tall(TILE_WIDTH)).apply { if (i > 0) marginStart = dp(Ui.SPACE_S) })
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
            setImageBitmap(colorPicture(dp(TILE_WIDTH), tall(TILE_WIDTH), stops))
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
    /** [onSet] replaces choosing the screens, for a wallpaper that always goes on both; it's given a way to undo the "Setting…". */
    private fun loadInto(title: String, source: String?, onSet: ((done: () -> Unit) -> Unit)? = null, load: () -> Bitmap?) {
        val p = Preview(title, source, onSet)
        preview = p
        root.addView(p.view)
        io.execute {
            val bitmap = load()
            main.post {
                if (preview !== p) return@post
                if (bitmap == null) {
                    closePreview()
                    Toast.makeText(this, "Couldn't load the photo", Toast.LENGTH_SHORT).show()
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
    private inner class Preview(private val title: String, source: String?, private val onSet: ((done: () -> Unit) -> Unit)? = null) {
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
        private val setButton: TextView = Components.pillButton(this@WallpaperActivity, "Set wallpaper", 0xFFFFFFFF.toInt(), 0xFF1B1C1F.toInt()) {
            val set = onSet ?: return@pillButton chooseWhere()
            setButton.isEnabled = false
            setButton.text = "Setting…"
            set {
                setButton.text = "Set wallpaper"
                setButton.isEnabled = true
            }
        }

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
            // A picture drawn to fit the screen has nothing to move or zoom.
            image.fixed = onSet != null
            hint.visibility = if (onSet != null) View.GONE else View.VISIBLE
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

        /**
         * Crops what's on screen to the wallpaper's size and sets it on the [lock] and [home]
         * screens, then goes home to show it. With [blur], the home screen gets a soft blur of it.
         */
        private fun apply(lock: Boolean, home: Boolean, blur: Boolean) {
            // The screens that get the picture as it is.
            val which = (if (lock) WallpaperManager.FLAG_LOCK else 0) or (if (home && !blur) WallpaperManager.FLAG_SYSTEM else 0)
            // A wallpaper set here replaces Weather (which would replace it when the sky changes)
            // and Photo Shuffle. A screen that isn't set here keeps their picture, so a copy of
            // it is kept first.
            CurrentWallpaper.keep(this@WallpaperActivity)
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
        /** Shown as it is, not moved or zoomed. */
        var fixed = false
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
            if (fixed) return false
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
    /**
     * The height, in pixels, of a picture [width] dp wide with the screen's shape, so every
     * picture in the gallery looks as it will on this phone: short on a 4:3 keypad phone, tall
     * on a 20:9 one.
     */
    private fun tall(width: Int): Int {
        val (w, h) = targetSize()
        return dp(width) * h / w
    }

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
        val file = java.io.File(cacheDir, "wallpaper-thumbs/$id-${dp(TILE_WIDTH)}x${tall(TILE_WIDTH)}.jpg")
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

        /** How wide each screen of the current wallpaper is drawn on the Wallpaper page, in dp. */
        private const val CURRENT_WIDTH = 132
        /** How wide each screen is drawn when choosing where a wallpaper goes, in dp. */
        private const val WHERE_WIDTH = 104
        /** How far a wallpaper can be pinched in, times the size that just covers the screen. */
        private const val MAX_ZOOM = 3f
        /** How wide the gallery's cards and pictures are, in dp; they're as tall as the screen's shape makes them ([tall]). */
        private const val FEATURED_WIDTH = 120
        private const val TILE_WIDTH = 112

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

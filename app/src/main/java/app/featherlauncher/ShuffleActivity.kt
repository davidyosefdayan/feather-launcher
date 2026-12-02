package app.featherlauncher

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ext.SdkExtensions
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.net.URL
import java.util.concurrent.Executors

/**
 * Photo Shuffle's own page: the phone's albums as pictures across the top, with the photos
 * chosen one by one as the first; the photos of the one picked under them; how often it changes;
 * and turning it on (Set wallpaper, top right) or off. While it's on, changes take effect
 * straight away. Photos are chosen in Feather's own picker, by album, with ticks.
 */
class ShuffleActivity : Activity() {
    private lateinit var palette: Palette
    private lateinit var prefs: Prefs
    private lateinit var root: FrameLayout
    private lateinit var overlays: Overlays
    private var insets = Rect()
    private var scroll: ScrollView? = null

    private val io = Executors.newFixedThreadPool(4) { work ->
        Thread { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); work.run() }
    }
    private val main = Handler(Looper.getMainLooper())
    /** Thumbnails already read, up to 24 MB of them. */
    private val thumbs = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    /** Tiles not near the screen yet, with how to read their pictures; read as they come near. */
    private val unloaded = ArrayList<Pair<ImageView, () -> Bitmap?>>()

    /** How many photo tiles show before the one with how many more there are. */
    private var tileLimit = MAX_TILES
    private val spot = IntArray(2)

    private var firstRead = true
    /** Photo Shuffle itself, the albums to choose from, or the selected photos. */
    private enum class Page { MAIN, ALBUMS, SELECTED }
    private var page = Page.MAIN
    /** The page just left, so the keypad's focus goes back to the row that opened it. */
    private var cameFrom: Page? = null
    /** Takes the keypad's focus once the page is built (with a finger, nothing is focused). */
    private var focusNext: View? = null

    /** The view about to get the focus, in case the page is redrawn again before it does. */
    private var focusPending: View? = null

    /** The phone's albums, read in the background. */
    private var albums: List<Shuffle.Album>? = null
    /** The photos of the album in use, read in the background. */
    private var album: List<Uri>? = null
    /** The chosen photos ticked to remove, while selecting. */
    private var selecting = false
    private val selected = LinkedHashSet<File>()

    /** Feather's photo picker is open, showing the album [pickFrom] (null: all photos). */
    private var picking = false
    private var pickFrom: String? = null
    private var pickPhotos: List<Uri>? = null
    private val picked = LinkedHashSet<Uri>()
    /** Chosen photos become the ones in use once some are added (it was on, with none yet). */
    private var useAfterAdding = false
    private var adding = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        window.setDecorFitsSystemWindows(false)
        prefs = Prefs(this)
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
        root.post { if (scroll == null && !picking) build() }
        readAlbums()
    }

    // Photos may have been allowed, or taken, in the meantime.
    override fun onRestart() {
        super.onRestart()
        readAlbums()
        if (picking) readPickPhotos()
    }

    override fun onDestroy() {
        io.shutdownNow()
        super.onDestroy()
    }

    private fun back() {
        when {
            overlays.dismiss() -> Unit
            picking -> {
                picking = false
                picked.clear()
                useAfterAdding = false
                build()
            }
            selecting -> {
                selecting = false
                selected.clear()
                build()
            }
            page != Page.MAIN -> {
                cameFrom = page
                page = Page.MAIN
                scroll = null
                build()
            }
            else -> finish()
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        LastInput.key(event)
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) back()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Reads the albums and the photos of the one in use in the background, then shows them. */
    private fun readAlbums() {
        io.execute {
            val found = Shuffle.albums(this)
            main.post {
                if (isDestroyed) return@post
                albums = found
                // On opening, with no photos chosen yet, it starts on the first album (Camera).
                if (firstRead && !prefs.shuffleOn && Shuffle.source(prefs) == Shuffle.Source.PHOTOS && Shuffle.photos(this).isEmpty()) {
                    found.firstOrNull()?.let { Shuffle.useAlbum(this, it.id, it.name) }
                }
                firstRead = false
                readAlbum()
            }
        }
    }

    private fun readAlbum() {
        val id = prefs.shuffleAlbum ?: return rebuild()
        io.execute {
            val uris = Shuffle.albumPhotos(this, id)
            main.post {
                album = uris
                rebuild()
            }
        }
    }

    /** Shows what changed, unless the picker or a sheet is open over the page. */
    private fun rebuild() {
        // Not under an open sheet: rebuilding the page would close it.
        if (!isDestroyed && !picking && !overlays.isShowing) build()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    // region Page

    private fun build() {
        if (picking) return buildPicker()
        val p = palette
        val scrollY = scroll?.scrollY ?: 0
        // The keypad stays on the same item when the page is redrawn (say, once photos load).
        val focusKey = (root.findFocus() ?: focusPending)?.tag as? String
        root.removeAllViews()
        unloaded.clear()
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val header = header(p)
        page.addView(header)
        val tint = Ui.scrollTint(header, p.surface, p.surfaceScrolled)
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(Ui.SPACE_S), 0, insets.bottom + dp(Ui.SPACE_XL))
        }
        fill(content)
        scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(content)
            setOnScrollChangeListener { _, _, y, _, _ -> tint(y > 0) }
            post { scrollTo(0, scrollY) }
        }
        page.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val focus = focusNext ?: focusKey?.let { root.findViewWithTag<View>(it) }
        focusPending = focus
        focus?.post {
            if (focusPending !== focus) return@post
            focus.requestFocus()
            focusPending = null
        }
        focusNext = null
    }

    /** How many photos it would go through (null: not read yet). */
    private fun count(): Int? = when (Shuffle.source(prefs)) {
        Shuffle.Source.ALBUM -> album?.size
        Shuffle.Source.PHOTOS -> Shuffle.photos(this).size
        Shuffle.Source.COLLECTION -> WallpaperActivity.collection(prefs.shuffleCollection!!)?.size ?: 0
    }

    /** The photos it goes through, with how to read each one's thumbnail. */
    private fun sourcePhotos(): List<Pair<String, () -> Bitmap?>> = when (Shuffle.source(prefs)) {
        Shuffle.Source.ALBUM -> album.orEmpty().map { uri -> uri.toString() to { albumThumb(uri) } }
        Shuffle.Source.PHOTOS -> Shuffle.photos(this).map { file -> file.path to { fileThumb(file) } }
        Shuffle.Source.COLLECTION -> WallpaperActivity.collection(prefs.shuffleCollection!!).orEmpty().map { id ->
            val url = "https://picsum.photos/id/$id/${dp(TILE)}/${dp(TILE)}"
            url to { urlThumb(url) }
        }
    }

    /**
     * The top bar. Photo Shuffle has Set wallpaper at the top right while it's off. Selecting
     * photos, it's the selection bar: Close, how many, and Remove.
     */
    private fun header(p: Palette): View {
        if (selecting) return Components.topBar(this, p, insets.top,
            if (selected.isEmpty()) "Select photos" else "${selected.size} selected", close = true,
            action = Components.actionButton(this, p, "Remove", danger = true) {
                if (selected.isEmpty()) return@actionButton toast("Select photos first")
                Shuffle.remove(this, selected.toList())
                selected.clear()
                selecting = false
                build()
            },
        ) { back() }
        return when (page) {
            Page.ALBUMS -> Components.topBar(this, p, insets.top, "Albums") { back() }
            Page.SELECTED -> Components.topBar(this, p, insets.top, "Selected photos") { back() }
            Page.MAIN -> Components.topBar(this, p, insets.top, "Photo Shuffle",
                action = if (prefs.shuffleOn) null else Components.actionButton(this, p, "Set wallpaper") {
                    when {
                        (count() ?: 0) > 0 -> start()
                        Shuffle.source(prefs) == Shuffle.Source.PHOTOS -> toast("Choose an album or select photos first")
                        album == null -> Unit
                        else -> toast("This album has no photos")
                    }
                },
            ) { back() }
        }
    }

    private fun fill(content: LinearLayout) = when (page) {
        Page.MAIN -> fillMain(content)
        Page.ALBUMS -> fillAlbums(content)
        Page.SELECTED -> fillSelected(content)
    }

    /**
     * Photo Shuffle: a fan of the photos it uses, then where they come from (an album, or photos
     * you select, or the collection in use), then how often they change. While it's on, Turn off.
     */
    private fun fillMain(content: LinearLayout) {
        val p = palette
        val source = Shuffle.source(prefs)
        content.addView(fan(sourcePhotos().take(5)), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(FAN_HEIGHT)).apply {
            setMargins(0, dp(Ui.SPACE_S), 0, dp(Ui.SPACE_XL))
        })

        val chosen = Shuffle.photos(this)
        val albumName = prefs.shuffleAlbumName
        val rows = listOfNotNull(
            choiceRow("Album", source == Shuffle.Source.ALBUM,
                when {
                    source == Shuffle.Source.ALBUM && album != null -> "$albumName · ${countText(album!!.size)}"
                    source == Shuffle.Source.ALBUM -> albumName ?: ""
                    else -> "Choose an album"
                },
                if (source == Shuffle.Source.ALBUM) sourcePhotos().take(1) else emptyList(),
            ) { openAlbums() }.apply { tag = "album" },
            // With none yet, it isn't in use, whatever the setting says.
            choiceRow("Selected photos", source == Shuffle.Source.PHOTOS && chosen.isNotEmpty(),
                if (chosen.isEmpty()) "Pick the photos yourself" else countText(chosen.size),
                chosen.take(2).map { f -> f.path to { fileThumb(f) } },
            ) {
                if (chosen.isEmpty()) {
                    // None yet: straight to choosing some, which then become the ones in use.
                    useAfterAdding = true
                    addPhotos()
                } else {
                    if (source != Shuffle.Source.PHOTOS) Shuffle.usePhotos(this)
                    page = Page.SELECTED
                    scroll = null
                    build()
                }
            }.apply { tag = "selected" },
            // A collection is chosen in the wallpaper gallery; it shows here while it's in use.
            if (source != Shuffle.Source.COLLECTION) null else choiceRow("Collection", true,
                "${prefs.shuffleCollection} · ${countText(count() ?: 0)}", sourcePhotos().take(1)) {},
        )
        content.addView(Components.group(this, p, rows))
        when (cameFrom) {
            Page.ALBUMS -> focusNext = rows[0]
            Page.SELECTED -> focusNext = rows[1]
            else -> Unit
        }
        cameFrom = null

        content.addView(View(this), LinearLayout.LayoutParams(1, dp(Ui.SPACE_L)))
        content.addView(Components.group(this, p, listOfNotNull(
            Components.row(this, p, R.drawable.ic_time, "Shuffle frequency", subtitle = prefs.shuffleEvery.label,
                chevron = true, inset = Ui.SPACE_L) {
                val options = Shuffle.Every.entries
                Components.choiceSheet(this, p, overlays, "Shuffle frequency", options.map { it.label to null },
                    options.indexOf(prefs.shuffleEvery)) {
                    prefs.shuffleEvery = options[it]
                    build()
                }
            }.apply { tag = "frequency" },
            if (!prefs.shuffleOn) null else Components.row(this, p, R.drawable.ic_close, "Turn off Photo Shuffle", color = p.danger, inset = Ui.SPACE_L) {
                CurrentWallpaper.keep(this)
                Shuffle.stop(this)
                build()
            },
        )))
    }

    /** Opens the albums, once Feather may read the phone's photos; asked first. */
    private fun openAlbums() {
        if (!Shuffle.canReadPhotos(this)) {
            albumsAfterAsking = true
            askForPhotos()
            return
        }
        page = Page.ALBUMS
        scroll = null
        build()
        // Access may have been turned on in the phone's settings since they were read.
        if (albums.isNullOrEmpty()) readAlbums()
    }

    private var albumsAfterAsking = false

    /** The phone's albums as pictures, two across, the one in use ticked. Tapping one uses it. */
    private fun fillAlbums(content: LinearLayout) {
        val p = palette
        if (Shuffle.onlySomePhotos(this)) {
            content.addView(Components.group(this, p, listOf(
                Components.row(this, p, R.drawable.ic_photo, "Allow access to more photos", chevron = true, inset = Ui.SPACE_L) { askForPhotos() },
            )))
            content.addView(View(this), LinearLayout.LayoutParams(1, dp(Ui.SPACE_L)))
        }
        val list = albums ?: return
        if (list.isEmpty()) {
            content.addView(Components.footnote(this, p, "No photos on this phone."))
            return
        }
        val inUse = prefs.shuffleAlbum.takeIf { Shuffle.source(prefs) == Shuffle.Source.ALBUM }
        val gap = dp(Ui.SPACE_M)
        content.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), 0)
            list.chunked(2).forEachIndexed { r, pair ->
                addView(LinearLayout(this@ShuffleActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    for (c in 0 until 2) {
                        val a = pair.getOrNull(c)
                        val cell = if (a == null) View(this@ShuffleActivity) else albumCard(a, a.id == inUse) {
                            if (a.id != prefs.shuffleAlbum || Shuffle.source(prefs) != Shuffle.Source.ALBUM) {
                                album = null
                                Shuffle.useAlbum(this@ShuffleActivity, a.id, a.name)
                                readAlbum()
                            }
                            cameFrom = Page.ALBUMS
                            page = Page.MAIN
                            scroll = null
                            build()
                        }
                        // The keypad starts on the album in use, or the first one.
                        if (a != null && (a.id == inUse || (r == 0 && c == 0))) focusNext = cell
                        addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (c > 0) marginStart = gap })
                    }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (r > 0) topMargin = dp(Ui.SPACE_L)
                })
            }
        })
    }

    /** One album: its newest photo, square, then its name and how many photos it has. */
    private fun albumCard(a: Shuffle.Album, on: Boolean, onClick: () -> Unit): View = LinearLayout(this).apply {
        val p = palette
        orientation = LinearLayout.VERTICAL
        // Room under the name and count, so the keypad's focus ring doesn't touch them.
        setPadding(0, 0, 0, dp(Ui.SPACE_S))
        foreground = Ui.pressable(this@ShuffleActivity, Ui.RADIUS_M)
        isFocusable = true
        tag = "album:${a.id}"
        contentDescription = if (on) "${a.name}, ${countText(a.count)}, in use" else "${a.name}, ${countText(a.count)}"
        addView(SquareFrame(this@ShuffleActivity).apply {
            val picture = ImageView(this@ShuffleActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = Ui.rounded(this@ShuffleActivity, p.surfaceHigh, Ui.RADIUS_M)
                clipToOutline = true
            }
            val key = a.cover.toString() + "@album"
            thumbs.get(key)?.let(picture::setImageBitmap) ?: unloaded.add(picture to {
                runCatching { contentResolver.loadThumbnail(a.cover, Size(dp(ALBUM), dp(ALBUM)), null) }.getOrNull()?.also { thumbs.put(key, it) }
            })
            addView(picture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (on) addView(tick(true), FrameLayout.LayoutParams(dp(28), dp(28), Gravity.BOTTOM or Gravity.END).apply { setMargins(dp(8), dp(8), dp(8), dp(8)) })
        })
        addView(TextView(this@ShuffleActivity).apply {
            text = a.name
            style(TextStyle.Label, p.text)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(Ui.SPACE_S), dp(Ui.SPACE_S), dp(Ui.SPACE_S), 0)
        })
        addView(TextView(this@ShuffleActivity).apply {
            text = countText(a.count)
            style(TextStyle.Secondary, p.textSecondary)
            setPadding(dp(Ui.SPACE_S), dp(2), dp(Ui.SPACE_S), 0)
        })
        setOnClickListener { onClick() }
    }

    /** The selected photos: how many, Select to take some out, + to add more. */
    private fun fillSelected(content: LinearLayout) {
        val p = palette
        val tiles = Shuffle.photos(this).map { file -> file.path to { fileThumb(file) } }
        if (!selecting && tiles.isNotEmpty()) content.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(40)
            setPadding(dp(Ui.SPACE_XL), 0, dp(Ui.SPACE_L), dp(Ui.SPACE_M))
            addView(TextView(this@ShuffleActivity).apply {
                text = countText(tiles.size)
                style(TextStyle.Title, p.text)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Components.pillButton(this@ShuffleActivity, "Select", p.surfaceHigh, p.text) {
                selecting = true
                build()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)))
        })
        content.addView(grid(tiles, Shuffle.Source.PHOTOS))
    }

    private fun countText(n: Int) = if (n == 1) "1 photo" else "$n photos"

    /**
     * A choice among where the photos come from: a round radio button, the name, what it holds,
     * and a photo or two from it.
     */
    private fun choiceRow(label: String, on: Boolean, subtitle: String, photos: List<Pair<String, () -> Bitmap?>>, onClick: () -> Unit): View =
        LinearLayout(this).apply {
            val p = palette
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            setPadding(dp(Ui.SPACE_L), dp(Ui.SPACE_S), dp(Ui.SPACE_M), dp(Ui.SPACE_S))
            background = Ui.pressable(this@ShuffleActivity, 0)
            isFocusable = true
            contentDescription = "$label, $subtitle" + if (on) ", in use" else ""
            addView(View(this@ShuffleActivity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setStroke(dp(if (on) 6 else 2), if (on) p.accent else p.textSecondary)
                }
            }, LinearLayout.LayoutParams(dp(20), dp(20)))
            addView(LinearLayout(this@ShuffleActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(this@ShuffleActivity).apply {
                    text = label
                    style(TextStyle.Body, p.text)
                })
                if (subtitle.isNotEmpty()) addView(TextView(this@ShuffleActivity).apply {
                    text = subtitle
                    style(TextStyle.Secondary, p.textSecondary)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, dp(Ui.SPACE_XS), 0, 0)
                })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(Ui.SPACE_L) })
            photos.forEach { (key, load) ->
                addView(ImageView(this@ShuffleActivity).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    background = Ui.rounded(this@ShuffleActivity, p.surfaceHigh, Ui.RADIUS_S - 4)
                    clipToOutline = true
                    thumbs.get(key)?.let(::setImageBitmap) ?: unloaded.add(this to { load()?.also { thumbs.put(key, it) } })
                }, LinearLayout.LayoutParams(dp(if (photos.size > 1) 20 else 40), dp(40)).apply { marginStart = dp(Ui.SPACE_XS) })
            }
            addView(ImageView(this@ShuffleActivity).apply {
                setImageResource(R.drawable.ic_chevron_right)
                imageTintList = ColorStateList.valueOf(p.textTertiary)
            }, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginStart = dp(Ui.SPACE_S) })
            setOnClickListener { onClick() }
        }

    /** Up to five of the photos, fanned out like cards, the first in front. */
    private fun fan(photos: List<Pair<String, () -> Bitmap?>>): View = FrameLayout(this).apply {
        val p = palette
        clipChildren = false
        val h = dp(FAN_HEIGHT - 16)
        val w = h * 9 / 19
        // Back to front: the outer pair, the inner pair, then the middle one.
        val spots = listOf(-2 to 0.82f, 2 to 0.82f, -1 to 0.91f, 1 to 0.91f, 0 to 1f)
        val order = listOf(4, 3, 2, 1, 0)
        spots.forEachIndexed { i, (slot, scale) ->
            // Fewer than five: the same ones again, so the fan is never half empty.
            val photo = if (photos.isEmpty()) null else photos[order[i] % photos.size]
            addView(ImageView(this@ShuffleActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = Ui.rounded(this@ShuffleActivity, p.surfaceHigh, Ui.RADIUS_M)
                clipToOutline = true
                elevation = dp(2 + i).toFloat()
                if (photo != null) {
                    val (key, load) = photo
                    thumbs.get(key)?.let(::setImageBitmap) ?: unloaded.add(this to { thumbs.get(key) ?: load()?.also { thumbs.put(key, it) } })
                } else if (slot == 0) {
                    // No photos yet: the shuffle sign on the front card.
                    scaleType = ImageView.ScaleType.CENTER
                    setImageResource(R.drawable.ic_shuffle)
                    imageTintList = ColorStateList.valueOf(p.textTertiary)
                }
                scaleX = scale
                scaleY = scale
                rotation = slot * 5f
                translationX = slot * w * 0.55f
            }, FrameLayout.LayoutParams(w, h, Gravity.CENTER))
        }
    }

    /**
     * The photos as square tiles, four across. Chosen photos start with a tile to add more, and
     * can be selected to take out: hold one, or press Select. Many photos show [MAX_TILES] at a
     * time, the last with how many more there are; pressing it shows the next ones.
     */
    private fun grid(tiles: List<Pair<String, () -> Bitmap?>>, source: Shuffle.Source): View {
        val chosen = source == Shuffle.Source.PHOTOS
        val files = if (chosen) Shuffle.photos(this) else emptyList()
        val cells = ArrayList<View>()
        if (chosen && !selecting) cells += addTile()
        val shown = if (tiles.size > tileLimit) tiles.take(tileLimit - 1) else tiles
        shown.forEachIndexed { i, (key, load) ->
            val file = files.getOrNull(i)
            cells += photoTile(key, load, file)
        }
        if (tiles.size > tileLimit) cells += moreTile(tiles.size - shown.size)
        val gap = dp(GAP)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), 0)
            cells.chunked(COLUMNS).forEachIndexed { r, row ->
                addView(LinearLayout(this@ShuffleActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    for (c in 0 until COLUMNS) {
                        val cell = row.getOrNull(c) ?: View(this@ShuffleActivity)
                        addView(SquareFrame(this@ShuffleActivity).apply { addView(cell) },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (c > 0) marginStart = gap })
                    }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    if (r > 0) topMargin = gap
                })
            }
        }
    }

    private fun photoTile(key: String, load: () -> Bitmap?, file: File?): View {
        val p = palette
        val image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(p.surfaceHigh)
            thumbs.get(key)?.let(::setImageBitmap) ?: unloaded.add(this to {
                load()?.also { thumbs.put(key, it) }
            })
        }
        return FrameLayout(this).apply {
            background = Ui.rounded(this@ShuffleActivity, p.surfaceHigh, TILE_RADIUS)
            clipToOutline = true
            addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (file == null) return@apply
            isFocusable = true
            contentDescription = "Photo"
            foreground = Ui.pressable(this@ShuffleActivity, TILE_RADIUS)
            val ticked = file in selected
            if (selecting) {
                if (ticked) image.alpha = 0.6f
                addView(tick(ticked), FrameLayout.LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.END).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
                contentDescription = if (ticked) "Photo, selected" else "Photo"
            }
            setOnClickListener {
                if (!selecting) return@setOnClickListener
                if (!selected.remove(file)) selected += file
                build()
            }
            setOnLongClickListener {
                if (!selecting) {
                    selecting = true
                    selected += file
                    build()
                }
                true
            }
        }
    }

    /** The round tick in a photo's corner: filled when it's ticked. */
    private fun tick(ticked: Boolean) = ImageView(this).apply {
        val p = palette
        setImageResource(R.drawable.ic_check)
        imageTintList = ColorStateList.valueOf(if (ticked) p.onAccent else 0x00000000)
        background = Ui.rounded(this@ShuffleActivity, if (ticked) p.accent else 0x55000000, Ui.RADIUS_PILL, 0xFFFFFFFF.toInt())
        setPadding(dp(3), dp(3), dp(3), dp(3))
    }

    /** The first tile among chosen photos: adds more. */
    private fun addTile(): View = FrameLayout(this).apply {
        val p = palette
        background = Ui.rounded(this@ShuffleActivity, p.surfaceHigh, TILE_RADIUS)
        foreground = Ui.pressable(this@ShuffleActivity, TILE_RADIUS)
        isFocusable = true
        contentDescription = "Add photos"
        addView(ImageView(this@ShuffleActivity).apply {
            setImageResource(R.drawable.ic_add)
            imageTintList = ColorStateList.valueOf(p.accent)
        }, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        setOnClickListener { addPhotos() }
    }

    /** The last tile of a big album: how many more photos it has. */
    private fun moreTile(more: Int): View = FrameLayout(this).apply {
        val p = palette
        background = Ui.rounded(this@ShuffleActivity, p.surfaceHigh, TILE_RADIUS)
        foreground = Ui.pressable(this@ShuffleActivity, TILE_RADIUS)
        isFocusable = true
        tag = "more"
        contentDescription = "Show $more more"
        setOnClickListener {
            tileLimit += MAX_TILES
            build()
        }
        addView(TextView(this@ShuffleActivity).apply {
            text = "+$more"
            gravity = Gravity.CENTER
            style(TextStyle.Label, p.textSecondary)
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    // endregion

    // region Feather's photo picker

    /** Adding photos: Feather's own picker, once it may read the phone's photos; asked first. */
    private fun addPhotos() {
        if (Shuffle.canReadPhotos(this)) openPicker() else {
            addAfterAsking = true
            askForPhotos()
        }
    }

    private var addAfterAsking = false

    private fun askForPhotos() = requestPermissions(Shuffle.permissions(), REQUEST_PHOTOS_ACCESS)

    @Deprecated("Platform Activity API")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (requestCode != REQUEST_PHOTOS_ACCESS) return
        val add = addAfterAsking
        val albumsNext = albumsAfterAsking
        addAfterAsking = false
        albumsAfterAsking = false
        when {
            picking -> readPickPhotos()
            albumsNext && Shuffle.canReadPhotos(this) -> {
                page = Page.ALBUMS
                build()
            }
            // Refused for good: Android won't ask again, so say where to turn it on.
            albumsNext && !shouldShowRequestPermissionRationale(Shuffle.permissions().first()) -> accessSheet()
            add && Shuffle.canReadPhotos(this) -> openPicker()
            // Not allowed: the system's picker, which needs no access.
            add -> @Suppress("DEPRECATION") runCatching { startActivityForResult(systemPicker(), REQUEST_ADD) }
                .onFailure { toast(WallpaperActivity.NO_PICKER) }
        }
        readAlbums()
    }

    /** Photo access is off and Android won't ask again: it's turned on in Feather's app info. */
    private fun accessSheet() {
        val p = palette
        overlays.showSheet("Allow photo access", LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Ui.SPACE_XL), 0, dp(Ui.SPACE_XL), dp(Ui.SPACE_L))
            addView(TextView(this@ShuffleActivity).apply {
                text = "To use an album, allow Feather to access your photos in its app info, under Permissions."
                style(TextStyle.Body, p.textSecondary)
            })
            addView(Components.pillButton(this@ShuffleActivity, "Open app info", p.accent, p.onAccent) {
                overlays.dismiss()
                runCatching {
                    startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(Ui.SPACE_L) })
        })
    }

    private fun openPicker() {
        picking = true
        picked.clear()
        pickFrom = null
        pickPhotos = null
        build()
        readPickPhotos()
    }

    private fun readPickPhotos() {
        val from = pickFrom
        io.execute {
            val uris = Shuffle.albumPhotos(this, from)
            main.post {
                if (isDestroyed || !picking || pickFrom != from) return@post
                pickPhotos = uris
                pickAdapter?.notifyDataSetChanged()
                pickEmpty?.visibility = if (uris.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private var pickAdapter: BaseAdapter? = null
    private var pickEmpty: View? = null
    private var pickAction: TextView? = null

    /**
     * All the phone's photos, newest first, four across, with the albums as chips above them.
     * Tapping ticks a photo; Add, top right, copies the ticked ones in.
     */
    private fun buildPicker() {
        val p = palette
        root.removeAllViews()
        unloaded.clear()
        scroll = null
        val action = Components.actionButton(this, p, addLabel()) {
            if (adding) return@actionButton
            if (picked.isEmpty()) return@actionButton toast("Select photos first")
            adding = true
            pickAction?.text = "Adding…"
            Shuffle.addPhotos(this, picked.toList()) { added ->
                adding = false
                if (isDestroyed) return@addPhotos
                if (added == 0) toast("Couldn't add the photos. Try again.")
                else if (useAfterAdding) {
                    Shuffle.usePhotos(this)
                    page = Page.SELECTED
                    scroll = null
                }
                useAfterAdding = false
                picking = false
                picked.clear()
                build()
            }
        }
        pickAction = action
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(Components.topBar(this, p, insets.top, "Add photos", close = true, action = action) { back() })

        // The albums, as chips.
        val sources = listOf<Pair<String?, String>>(null to "All photos") + albums.orEmpty().map { it.id to it.name }
        page.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(this@ShuffleActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), dp(Ui.SPACE_M))
                sources.forEach { (id, name) ->
                    val on = id == pickFrom
                    addView(TextView(this@ShuffleActivity).apply {
                        text = name
                        gravity = Gravity.CENTER
                        style(TextStyle.Label, if (on) p.onAccent else p.text)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                        setPadding(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), 0)
                        background = Ui.rounded(this@ShuffleActivity, if (on) p.accent else p.surfaceHigh, Ui.RADIUS_PILL)
                        foreground = Ui.pressable(this@ShuffleActivity, Ui.RADIUS_PILL)
                        isFocusable = true
                        setOnClickListener {
                            if (pickFrom == id) return@setOnClickListener
                            pickFrom = id
                            pickPhotos = null
                            buildPicker()
                            readPickPhotos()
                        }
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36)).apply { marginEnd = dp(Ui.SPACE_S) })
                }
            })
        })
        if (Shuffle.onlySomePhotos(this)) page.addView(Components.group(this, p, listOf(
            Components.row(this, p, R.drawable.ic_photo, "Allow access to more photos", chevron = true, inset = Ui.SPACE_L) { askForPhotos() },
        )).apply { (layoutParams as? ViewGroup.MarginLayoutParams)?.bottomMargin = dp(Ui.SPACE_M) })

        val body = FrameLayout(this)
        val adapter = object : BaseAdapter() {
            override fun getCount() = pickPhotos?.size ?: 0
            override fun getItem(position: Int) = pickPhotos!![position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val cell = convertView as? PickCell ?: PickCell()
                cell.show(getItem(position))
                return cell
            }
        }
        pickAdapter = adapter
        val gap = dp(GAP)
        body.addView(GridView(this).apply {
            numColumns = COLUMNS
            horizontalSpacing = gap
            verticalSpacing = gap
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            setPadding(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), insets.bottom + dp(Ui.SPACE_L))
            clipToPadding = false
            isVerticalScrollBarEnabled = false
            selector = Ui.focusRing(this@ShuffleActivity, TILE_RADIUS)
            setDrawSelectorOnTop(true)
            this.adapter = adapter
            setOnItemClickListener { _, view, position, _ ->
                val uri = adapter.getItem(position)
                if (!picked.remove(uri)) picked += uri
                (view as? PickCell)?.show(uri)
                pickAction?.text = addLabel()
            }
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        pickEmpty = TextView(this).apply {
            text = "No photos"
            style(TextStyle.Secondary, p.textSecondary)
            gravity = Gravity.CENTER
            visibility = if (pickPhotos?.isEmpty() == true) View.VISIBLE else View.GONE
        }
        body.addView(pickEmpty, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(120)))
        page.addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(page, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    private fun addLabel() = if (picked.isEmpty()) "Add" else "Add ${picked.size}"

    /** A photo in the picker, with its tick. Reused as the grid scrolls. */
    private inner class PickCell : SquareFrame(this@ShuffleActivity) {
        private val image = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = Ui.rounded(context, palette.surfaceHigh, TILE_RADIUS)
            clipToOutline = true
        }
        private var mark: View? = null
        private var uri: Uri? = null

        init {
            addView(image, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }

        fun show(next: Uri) {
            val ticked = next in picked
            if (next != uri) {
                uri = next
                val key = next.toString()
                val known = thumbs.get(key)
                image.setImageBitmap(known)
                if (known == null) io.execute {
                    if (uri != next) return@execute
                    val bitmap = albumThumb(next)?.also { thumbs.put(key, it) }
                    main.post { if (uri == next && bitmap != null) image.setImageBitmap(bitmap) }
                }
            }
            image.alpha = if (ticked) 0.6f else 1f
            mark?.let(::removeView)
            mark = tick(ticked).also {
                addView(it, LayoutParams(dp(24), dp(24), Gravity.TOP or Gravity.END).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) })
            }
            contentDescription = if (ticked) "Photo, selected" else "Photo"
        }
    }

    // endregion

    // region Starting

    /**
     * The system's photo picker, for when Feather may not read the phone's photos: it needs no
     * access. Android 11 and 12 get it from a system update; phones without it use the file picker.
     */
    private fun systemPicker(): Intent =
        if (SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 2) {
            Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*").putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, MediaStore.getPickImagesMaxLimit())
        } else {
            Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }

    @Deprecated("Platform Activity API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_ADD || resultCode != RESULT_OK || data == null) {
            useAfterAdding = false
            return
        }
        val uris = data.clipData?.let { clip -> (0 until clip.itemCount).map { clip.getItemAt(it).uri } } ?: listOfNotNull(data.data)
        if (uris.isEmpty()) return
        Shuffle.addPhotos(this, uris) { added ->
            if (isDestroyed) return@addPhotos
            if (added == 0) toast("Couldn't add the photos. Try again.")
            else if (useAfterAdding) {
                    Shuffle.usePhotos(this)
                    page = Page.SELECTED
                    scroll = null
                }
            useAfterAdding = false
            build()
        }
    }

    private fun start() {
        Shuffle.start(this) { ok ->
            if (ok) {
                setResult(RESULT_OK)
                finish()
            } else {
                toast("Couldn't start Photo Shuffle. Try again.")
                build()
            }
        }
    }

    // endregion

    // region Thumbnails

    private fun albumThumb(uri: Uri): Bitmap? = runCatching {
        contentResolver.loadThumbnail(uri, Size(dp(TILE), dp(TILE)), null)
    }.getOrNull()

    private fun fileThumb(file: File): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= dp(TILE) && bounds.outHeight / (sample * 2) >= dp(TILE)) sample *= 2
        BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }.getOrNull()

    private fun urlThumb(url: String): Bitmap? = runCatching {
        URL(url).openStream().use { BitmapFactory.decodeStream(it) }
    }.getOrNull()

    /** Reads the pictures of tiles on or near the screen. */
    private fun loadNearby() {
        if (unloaded.isEmpty()) return
        val height = root.height
        val near = unloaded.filter { (tile, _) ->
            tile.isAttachedToWindow && tile.getLocationOnScreen(spot).let { spot[1] < height * 2 && spot[1] > -height }
        }
        if (near.isEmpty()) return
        unloaded.removeAll(near.toSet())
        for ((tile, load) in near) io.execute {
            val bitmap = load()
            main.post { if (bitmap != null) tile.setImageBitmap(bitmap) }
        }
    }

    // endregion

    private fun dp(value: Int) = Ui.dp(this, value)

    /** A frame as tall as it is wide. */
    private open class SquareFrame(context: android.content.Context) : FrameLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) = super.onMeasure(widthMeasureSpec, widthMeasureSpec)
    }

    companion object {
        private const val REQUEST_ADD = 51
        private const val REQUEST_PHOTOS_ACCESS = 52
        private const val COLUMNS = 4
        private const val GAP = 4
        private const val TILE = 96
        private const val TILE_RADIUS = 8
        /** The albums' pictures, read at this size. */
        private const val ALBUM = 180
        private const val FAN_HEIGHT = 200
        /** A big album shows this many tiles, the last saying how many more there are. */
        private const val MAX_TILES = 120
    }
}

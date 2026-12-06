package app.featherlauncher

import android.annotation.SuppressLint
import android.app.WallpaperManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Home screen: a preview of the first page, the app grid (its own page, tried out with a big
 * preview and applied, as on Pixel), the dock, and the names under the icons.
 */
class HomeSettings(private val s: SettingsActivity) {
    private val prefs = s.prefs

    fun build(p: Palette) {
        val content = s.content
        val preview = HomePreview(s, p, maxShare = 0.42f)
        content.addView(centered(preview, Ui.SPACE_L))
        loadWallpaper(preview)
        content.addView(s.spacer())
        val size = prefs.homeSize
        content.addView(Components.group(s, p, listOf(
            Components.row(s, p, 0, "App grid", size.label, chevron = true, inset = Ui.SPACE_L) {
                s.open(SettingsActivity.Page.GRID)
            },
            Components.toggleRow(s, p, 0, "Dock", prefs.showDock) {
                prefs.showDock = it
                show(preview, size)
            },
            Components.toggleRow(s, p, 0, "App names", prefs.showLabels) {
                prefs.showLabels = it
                show(preview, size)
            },
        )))
        show(preview, size)
    }

    /** The app grid: the home screen in the size picked, and the sizes to pick from under it. */
    fun buildGrid(p: Palette) {
        val content = s.content
        val picked = s.gridPick ?: prefs.homeSize
        // The preview takes the room the sizes leave.
        val preview = HomePreview(s, p, maxShare = 0f, below = 220).apply { emptyCells = true }
        content.addView(centered(preview, Ui.SPACE_S))
        loadWallpaper(preview)
        lateinit var tiles: List<View>
        tiles = HomeSize.entries.map { size ->
            sizeTile(p, size, size == picked) {
                s.gridPick = size
                tiles.forEachIndexed { i, tile -> (tile.tag as (Boolean) -> Unit)(i == size.ordinal) }
                show(preview, size)
            }
        }
        content.addView(LinearLayout(s).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Ui.rounded(s, p.surfaceHigh, Ui.RADIUS_L)
            setPadding(s.dp(Ui.SPACE_M), s.dp(Ui.SPACE_L), s.dp(Ui.SPACE_M), s.dp(Ui.SPACE_L))
            tiles.forEach { addView(it, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)) }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(s.dp(Ui.SPACE_L), s.dp(Ui.SPACE_XL), s.dp(Ui.SPACE_L), 0)
        })
        show(preview, picked)
    }

    /** [view] in the middle of the page, [top] dp below what's above it. */
    private fun centered(view: View, top: Int) = LinearLayout(s).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, s.dp(top), 0, 0)
        addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    /**
     * A size to pick: a round button with a grid of dots in it, as many across as the size has
     * columns, and its name under it. Its tag sets whether it's the one picked.
     */
    private fun sizeTile(p: Palette, size: HomeSize, selected: Boolean, onPick: () -> Unit): View {
        val dots = DotGrid(s, size.cols)
        val circle = android.widget.FrameLayout(s).apply {
            addView(dots, android.widget.FrameLayout.LayoutParams(s.dp(40), s.dp(40), Gravity.CENTER))
        }
        val label = TextView(s).apply {
            text = size.label
            gravity = Gravity.CENTER
            setPadding(0, s.dp(Ui.SPACE_S), 0, 0)
        }
        // Its columns and rows on this phone, with the dock as it's set.
        val grid = Workspace.gridFor(s, size, prefs.showDock)
        val dims = TextView(s).apply {
            text = "${grid.cols} × ${grid.rows}"
            gravity = Gravity.CENTER
            style(TextStyle.Caption, p.textSecondary)
        }
        val mark = { on: Boolean ->
            circle.background = Ui.rounded(s, if (on) p.accent else p.surface, Ui.RADIUS_PILL)
            dots.color = if (on) p.onAccent else p.textSecondary
            label.style(TextStyle.Label, if (on) p.text else p.textSecondary)
        }
        mark(selected)
        return LinearLayout(s).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            isFocusable = true
            tag = mark
            addView(circle, LinearLayout.LayoutParams(s.dp(72), s.dp(72)))
            addView(label)
            addView(dims)
            contentDescription = "${size.label}, ${grid.cols} by ${grid.rows}"
            setPadding(0, s.dp(Ui.SPACE_S), 0, s.dp(Ui.SPACE_S))
            background = Ui.pressable(s, Ui.RADIUS_L)
            setOnClickListener { onPick() }
        }
    }

    /** Shows the home screen in [size], with the dock and names as they're set now. */
    private fun show(preview: HomePreview, size: HomeSize) {
        val grid = Workspace.gridFor(s, size, prefs.showDock)
        val layout = Workspace(s).apply { fitTo(grid.cols, grid.rows) }
        preview.show(grid, layout.on(0), layout.on(Workspace.DOCK).sortedBy { it.x }, prefs.showLabels)
    }

    /** The home screen's wallpaper behind the preview, when Feather knows it; read in the background. */
    private fun loadWallpaper(preview: HomePreview) {
        val width = s.dp(HomePreview.MAX_WIDTH)
        Thread {
            val picture = runCatching { CurrentWallpaper.read(s, width, width * 2)?.home }.getOrNull()
            s.runOnUiThread { if (picture != null) preview.wallpaper = picture }
        }.start()
    }
}

/** A square of [count] by [count] dots, for picking a size of app grid. */
@SuppressLint("ViewConstructor")
private class DotGrid(context: Context, private val count: Int) : View(context) {
    var color = 0
        set(value) { field = value; paint.color = value; invalidate() }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val cell = width / count.toFloat()
        // Fewer, bigger dots for bigger sizes, with the same share of room between them.
        val radius = cell * 0.36f
        for (y in 0 until count) for (x in 0 until count) {
            canvas.drawCircle((x + 0.5f) * cell, (y + 0.5f) * cell, radius, paint)
        }
    }
}

/**
 * The first home screen page and the dock, drawn small to the screen's shape: the wallpaper (or
 * its colors, when Feather doesn't have a picture of it), the icons with their names, widgets
 * as cards and folders as their first apps. Laid out as [CellLayout] lays out the real ones.
 */
@SuppressLint("ViewConstructor")
class HomePreview(private val activity: SettingsActivity, private val p: Palette, private val maxShare: Float, private val below: Int = 0) : View(activity) {
    private val window = activity.windowManager.currentWindowMetrics
    private val bars = window.windowInsets.getInsets(android.view.WindowInsets.Type.systemBars())
    private val density = activity.resources.displayMetrics.density
    /** The screen (dp) and its system bars. */
    private val screenW = window.bounds.width() / density
    private val screenH = window.bounds.height() / density
    private val barTop = bars.top / density
    private val barBottom = bars.bottom / density

    /** How many px of the preview each dp on the screen is. */
    private var k = 1f

    private var grid: HomeGrid? = null
    private var page: List<HomeItem> = emptyList()
    private var dock: List<HomeItem> = emptyList()
    private var names = true

    /** Marks the empty cells too, so the columns and rows show on an emptier page. */
    var emptyCells = false

    var wallpaper: Bitmap? = null
        set(value) { field = value; invalidate() }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    /** For pictures: always opaque, whatever [paint] was last filled with. */
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val namePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()

    init {
        val radius = Ui.dp(activity, Ui.RADIUS_L).toFloat()
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) = outline.setRoundRect(0, 0, view.width, view.height, radius)
        }
        clipToOutline = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun show(grid: HomeGrid, page: List<HomeItem>, dock: List<HomeItem>, names: Boolean) {
        this.grid = grid
        this.page = page
        this.dock = dock
        this.names = names
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        // As wide as [MAX_WIDTH], or narrower so it takes no more than [maxShare] of the
        // screen's height, leaving room for what's under it.
        // With [below], as tall as the screen leaves past its bars, the page's header and that much under it.
        val room = if (below > 0) screenH - barTop - barBottom - 64 - below else screenH * maxShare
        val height = Ui.dp(activity, room.toInt())
        val width = minOf(Ui.dp(activity, MAX_WIDTH).toFloat(), height * screenW / screenH)
        k = width / screenW
        setMeasuredDimension(width.toInt(), (screenH * k).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        drawWallpaper(canvas)
        val g = grid ?: return
        val icon = g.icon(names).toFloat()
        val labelH = g.labelHeight.toFloat()
        namePaint.textSize = AppIconView.NAME_SP * g.nameScale * activity.resources.configuration.fontScale * k
        namePaint.setShadowLayer(3 * k, 0f, k, 0x99000000.toInt())

        // The page, as in activity_home.xml and CellLayout: below the status bar and the pages'
        // top margin, above the dots and the dock (or the dots' margin).
        val dockSpace = if (g.dock) g.dockHeight + 16f else 16f
        val pageTop = barTop + 8
        val pageH = screenH - barBottom - dockSpace - 20 - pageTop
        val column = (screenW - 2 * Ui.BAR_MARGIN) / g.cols
        val content = icon + if (names) AppIconView.INSET + labelH else 0f
        val rowGap = (pageH + 8 + 20 - g.rows * content) / (g.rows + 1)
        val originY = pageTop + rowGap / 2 - 8
        fun pictureTop(row: Int) = originY + row * (content + rowGap) + rowGap / 2

        if (emptyCells) {
            val taken = Array(g.rows) { BooleanArray(g.cols) }
            for (item in page) for (y in item.y until minOf(g.rows, item.y + item.h)) for (x in item.x until minOf(g.cols, item.x + item.w)) taken[y][x] = true
            paint.shader = null
            paint.color = 0x24FFFFFF
            val radius = AppIconView.corner(icon.toInt()) * k
            for (y in 0 until g.rows) for (x in 0 until g.cols) if (!taken[y][x]) {
                val cx = Ui.BAR_MARGIN + (x + 0.5f) * column
                val top = pictureTop(y)
                rect.set(cx - icon / 2, top, cx + icon / 2, top + icon)
                scaled(rect)
                canvas.drawRoundRect(rect, radius, radius, paint)
            }
        }
        for (item in page) {
            val left = Ui.BAR_MARGIN + item.x * column
            if (item.isWidget) {
                val half = (column - icon) / 2
                rect.set(left + half, pictureTop(item.y), Ui.BAR_MARGIN + (item.x + item.w) * column - half, pictureTop(item.y + item.h - 1) + icon)
                drawCard(canvas, rect)
            } else {
                val top = pictureTop(item.y)
                val cx = left + column / 2
                drawItem(canvas, item, cx, top + icon / 2, icon)
                if (names) drawName(canvas, item, cx, top + icon + AppIconView.INSET, labelH, column)
            }
        }

        if (!g.dock) return
        val barW = screenW - 2 * Ui.BAR_MARGIN
        val barBottomY = screenH - barBottom - 16
        rect.set(Ui.BAR_MARGIN.toFloat(), barBottomY - g.dockHeight, screenW - Ui.BAR_MARGIN, barBottomY)
        scaled(rect)
        paint.shader = null
        paint.color = p.dock
        // The dock's apps sit together in the middle, as far apart as when it's full (see CellLayout.edgeGap).
        val edge = (g.dockHeight - icon) / 2
        // Its corners follow the icons' shape, as on the home screen (see Workspace.dockRadius).
        val dockRadius = (activity.prefs.iconShape.corner * icon + edge) * k
        canvas.drawRoundRect(rect, dockRadius, dockRadius, paint)
        val step = if (g.cols > 1) (barW - 2 * edge - icon) / (g.cols - 1) else barW
        // With the empty cells marked, the dock's free places show too, after its apps, where
        // the next app would go: it's drawn as it would be full.
        val places = if (emptyCells) maxOf(g.cols, dock.size) else dock.size
        val origin = Ui.BAR_MARGIN + (barW - places * step) / 2
        val cy = barBottomY - g.dockHeight / 2f
        dock.forEachIndexed { i, item -> drawItem(canvas, item, origin + (i + 0.5f) * step, cy, icon) }
        paint.color = 0x24FFFFFF
        val radius = AppIconView.corner(icon.toInt()) * k
        for (i in dock.size until places) {
            val cx = origin + (i + 0.5f) * step
            rect.set(cx - icon / 2, cy - icon / 2, cx + icon / 2, cy + icon / 2)
            scaled(rect)
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
    }

    private fun drawWallpaper(canvas: Canvas) {
        val picture = wallpaper
        if (picture != null) {
            // Cropped to fill, from the middle, as a wallpaper is.
            val scale = maxOf(width / picture.width.toFloat(), height / picture.height.toFloat())
            val w = picture.width * scale
            val h = picture.height * scale
            rect.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
            paint.shader = null
            canvas.drawBitmap(picture, null, rect, bitmapPaint)
            return
        }
        val colors = runCatching { WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM) }.getOrNull()
        val top = colors?.primaryColor?.toArgb() ?: p.surfaceHigh
        val bottom = colors?.secondaryColor?.toArgb() ?: top
        paint.shader = LinearGradient(0f, 0f, 0f, height.toFloat(), top, bottom, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
    }

    /** An app or folder's picture, [size] dp, centered on ([cx], [cy]) in dp. */
    private fun drawItem(canvas: Canvas, item: HomeItem, cx: Float, cy: Float, size: Float) {
        rect.set(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2)
        scaled(rect)
        if (item.type == HomeItem.Type.FOLDER) {
            val radius = AppIconView.corner(size.toInt()) * k
            paint.color = 0x40FFFFFF
            canvas.drawRoundRect(rect, radius, radius, paint)
            // Its first four apps, two by two.
            val inner = rect.width() * 0.36f
            val pad = (rect.width() - 2 * inner) / 3
            item.apps.take(4).forEachIndexed { i, key ->
                val bitmap = activity.repo.find(key)?.let(activity.repo::icon) ?: return@forEachIndexed
                val l = rect.left + pad + (i % 2) * (inner + pad)
                val t = rect.top + pad + (i / 2) * (inner + pad)
                canvas.drawBitmap(bitmap, null, RectF(l, t, l + inner, t + inner), bitmapPaint)
            }
            return
        }
        val bitmap = activity.repo.find(item.ref)?.let(activity.repo::icon)
        if (bitmap != null) canvas.drawBitmap(bitmap, null, rect, bitmapPaint)
        else {
            paint.color = 0x40FFFFFF
            val radius = AppIconView.corner(size.toInt()) * k
            canvas.drawRoundRect(rect, radius, radius, paint)
        }
    }

    private fun drawName(canvas: Canvas, item: HomeItem, cx: Float, top: Float, height: Float, column: Float) {
        val name = item.label ?: if (item.type == HomeItem.Type.FOLDER) HomeScreen.FOLDER_NAME else activity.repo.find(item.ref)?.label ?: return
        val room = (column - 2 * AppIconView.NAME_PADDING) * k
        val text = TextUtils.ellipsize(name, namePaint, room, TextUtils.TruncateAt.END).toString()
        val m = namePaint.fontMetrics
        val baseline = top * k + (height * k - (m.descent - m.ascent)) / 2 - m.ascent
        canvas.drawText(text, cx * k, baseline, namePaint)
    }

    /** A widget, as a soft card where it goes. */
    private fun drawCard(canvas: Canvas, r: RectF) {
        scaled(r)
        val radius = WidgetStyle.radius * k
        paint.color = 0x40FFFFFF
        canvas.drawRoundRect(r, radius, radius, paint)
    }

    /** From dp on the screen to px in the preview. */
    private fun scaled(r: RectF) = r.set(r.left * k, r.top * k, r.right * k, r.bottom * k)

    companion object {
        const val MAX_WIDTH = 240
    }
}

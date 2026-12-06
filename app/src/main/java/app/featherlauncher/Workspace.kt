package app.featherlauncher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs

/** The home screen's size setting: how many columns there are, with everything sized from their width. */
enum class HomeSize(val label: String, val cols: Int) { SMALL("Small", 5), MEDIUM("Medium", 4), LARGE("Large", 3) }

/**
 * A home screen grid ([Workspace.gridFor]): its columns and rows, how big things are next to
 * Medium on a 412 dp wide phone, and whether the dock is shown.
 */
data class HomeGrid(val cols: Int, val rows: Int, val scale: Float, val dock: Boolean) {
    /** The icons (dp), on pages and in the dock: [AppIconView.ICON], or [AppIconView.LARGE_ICON] with no names. */
    fun icon(names: Boolean) = kotlin.math.round((if (names) AppIconView.ICON else AppIconView.LARGE_ICON) * scale).toInt()
    val dockHeight get() = kotlin.math.round(Ui.DOCK_HEIGHT * scale).toInt()
    /** Names grow with the icons, but never get smaller than [AppIconView.NAME_SP], to stay easy to read. */
    val nameScale get() = maxOf(1f, scale)
    val labelHeight get() = kotlin.math.round(AppIconView.LABEL_HEIGHT * nameScale).toInt()
}

/** Something placed on the home screen or in the dock. Positions and sizes are in grid cells. */
class HomeItem(
    val id: Long,
    var page: Int,
    var x: Int,
    var y: Int,
    var w: Int,
    var h: Int,
    val type: Type,
    /** App component key, app widget id, or empty for built-ins. */
    val ref: String,
    /** A name the user gave it, shown instead of the app's own. */
    var label: String? = null,
    /** For folders: the app keys inside, in order. */
    val apps: MutableList<String> = mutableListOf(),
) {
    enum class Type { APP, WIDGET, CLOCK, FOLDER }

    val inDock get() = page == Workspace.DOCK
    val isWidget get() = type == Type.WIDGET || type == Type.CLOCK
}

/**
 * A page taken off the home screen, kept with everything on it to show again. It sits after
 * the first [after] pages that are shown; hidden pages with the same [after] keep their order.
 */
class HiddenPage(var after: Int, val items: MutableList<HomeItem>)

/**
 * The home screen layout: pages of cells plus the dock row, saved as JSON. [items] and
 * [pageCount] are only the pages that are shown, so everything else works with those alone;
 * [hidden] pages are kept apart.
 */
class Workspace(context: Context) {
    private val file = File(context.filesDir, "workspace.json")

    val items = mutableListOf<HomeItem>()
    var pageCount = 1
        private set
    val hidden = mutableListOf<HiddenPage>()
    /** True when no layout was saved yet, so the caller should set up defaults. */
    var isNew = false
        private set

    /**
     * The highest id handed out so far. Ids are never used twice: the home screen keeps a view
     * per id, and a folder turned back into an app must not get the folder's view.
     */
    private var lastId = 0L

    init {
        load()
    }

    private fun load() {
        if (!file.exists()) {
            isNew = true
            return
        }
        runCatching {
            val json = JSONObject(file.readText())
            pageCount = json.optInt("pages", 1).coerceAtLeast(1)
            lastId = json.optLong("lastId")
            items += read(json.getJSONArray("items"))
            readHidden(json)
            // Saved before there were sizes: always 4 columns, and the rows as they are now.
            gridCols = json.optInt("cols", 4)
            gridRows = json.optInt("rows", ROWS)
            before = json.optJSONObject("before")
            fitted = json.optString("fitted").ifEmpty { null }
        }.onFailure { isNew = true }
        hidden.removeAll { it.items.isEmpty() }
        fitTo(COLS, ROWS)
    }

    private fun readHidden(json: JSONObject) {
        json.optJSONArray("hidden")?.let { pages ->
            for (i in 0 until pages.length()) {
                val o = pages.getJSONObject(i)
                hidden += HiddenPage(o.getInt("after").coerceIn(0, pageCount), read(o.getJSONArray("items")).toMutableList())
            }
        }
    }

    private fun read(array: JSONArray) = (0 until array.length()).map { i ->
        val o = array.getJSONObject(i)
        HomeItem(
            o.getLong("id"), o.getInt("page"), o.getInt("x"), o.getInt("y"), o.getInt("w"), o.getInt("h"),
            HomeItem.Type.valueOf(o.getString("type")), o.optString("ref"),
            o.optString("label").ifEmpty { null },
            o.optJSONArray("apps")?.let { a -> MutableList(a.length()) { a.getString(it) } } ?: mutableListOf(),
        )
    }

    private fun write(items: List<HomeItem>) = JSONArray().apply {
        items.forEach {
            put(JSONObject().apply {
                put("id", it.id); put("page", it.page); put("x", it.x); put("y", it.y)
                put("w", it.w); put("h", it.h); put("type", it.type.name); put("ref", it.ref)
                it.label?.let { label -> put("label", label) }
                if (it.apps.isNotEmpty()) put("apps", JSONArray(it.apps))
            })
        }
    }

    /** The columns and rows the layout was last laid out for. */
    private var gridCols = COLS
    private var gridRows = ROWS

    /**
     * The layout as it was before it was last fitted to another grid, kept while nothing else
     * has changed since ([fitted] is the layout just after fitting). Trying sizes, or turning the
     * dock off and on, then always starts from it, and going back to its grid brings it back
     * just as it was.
     */
    private var before: JSONObject? = null
    private var fitted: String? = null

    /**
     * Fits the layout to [cols] by [rows], after the size setting, the dock or the screen
     * changed. What no longer fits moves to the first free place from its page on, or onto a
     * new page; a widget wider or taller than the grid gets narrower or shorter. Nothing is lost.
     */
    fun fitTo(cols: Int, rows: Int) {
        if (cols == gridCols && rows == gridRows) {
            // Only something saved out of place, by an older version, moves.
            reflow(cols, rows)
            return
        }
        val untouched = before?.takeIf { fitted == layout().toString() }
        val original = untouched ?: layout().put("cols", gridCols).put("rows", gridRows)
        if (untouched != null) restore(untouched)
        if (cols == gridCols && rows == gridRows) {
            before = null
            fitted = null
            return
        }
        before = original
        reflow(cols, rows)
        gridCols = cols
        gridRows = rows
        fitted = layout().toString()
    }

    /** Puts back a layout kept in [before]. */
    private fun restore(json: JSONObject) {
        items.clear()
        hidden.clear()
        pageCount = json.optInt("pages", 1).coerceAtLeast(1)
        items += read(json.getJSONArray("items"))
        readHidden(json)
        gridCols = json.getInt("cols")
        gridRows = json.getInt("rows")
    }

    private fun reflow(cols: Int, rows: Int) {
        // A widget across the whole page stays across it with more columns, rather than leaving
        // empty places beside it.
        if (cols > gridCols) (items + hidden.flatMap { it.items }).forEach {
            if (it.isWidget && !it.inDock && it.x == 0 && it.w == gridCols) it.w = cols
        }
        val out = mutableListOf<HomeItem>()
        for (item in items.filter { !it.inDock }.sortedWith(compareBy({ it.page }, { it.y }, { it.x }))) {
            item.w = item.w.coerceAtMost(cols)
            item.h = item.h.coerceAtMost(rows)
            if (item.x + item.w > cols || item.y + item.h > rows) out += item
        }
        // The dock's apps in their order; past its places, they go onto the pages after the rest.
        on(DOCK).sortedBy { it.x }.forEachIndexed { i, item ->
            item.x = i
            if (i >= cols) {
                item.page = 0
                out += item
            }
        }
        items -= out.toSet()
        for (item in out) {
            val (page, spot) = (item.page until pageCount).firstNotNullOfOrNull { p ->
                spotAmong(on(p), cols, rows, item.w, item.h, null)?.let { p to it }
            } ?: (addPage() to (0 to 0))
            item.page = page
            item.x = spot.first
            item.y = spot.second
            items += item
        }
        // On a hidden page, to a free place on the same page, or on another hidden page after it.
        for (page in hidden.toList()) {
            val moved = page.items.filter { it.x + it.w.coerceAtMost(cols) > cols || it.y + it.h.coerceAtMost(rows) > rows }
            page.items.forEach { it.w = it.w.coerceAtMost(cols); it.h = it.h.coerceAtMost(rows) }
            page.items -= moved.toSet()
            var into = page
            for (item in moved) {
                var spot = spotAmong(into.items, cols, rows, item.w, item.h, null)
                if (spot == null) {
                    into = HiddenPage(page.after, mutableListOf())
                    hidden.add(hidden.indexOf(page) + 1, into)
                    spot = 0 to 0
                }
                item.x = spot.first
                item.y = spot.second
                into.items += item
            }
        }
    }

    /** The pages and what's on them, as saved. */
    private fun layout(): JSONObject {
        val json = JSONObject().put("pages", pageCount).put("items", write(items))
        if (hidden.isNotEmpty()) json.put("hidden", JSONArray().apply {
            hidden.forEach { put(JSONObject().put("after", it.after).put("items", write(it.items))) }
        })
        return json
    }

    fun save() {
        val json = layout()
        // Changed since it was fitted: this is the layout now, and the one from before goes.
        if (before != null && fitted != json.toString()) {
            before = null
            fitted = null
        }
        json.put("lastId", lastId).put("cols", gridCols).put("rows", gridRows)
        before?.let { json.put("before", it).put("fitted", fitted) }
        val text = json.toString()
        isNew = false
        // Written in the background (in order, so the last save wins), and only when something changed.
        if (text == saved) return
        saved = text
        writer.execute {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(text)
            tmp.renameTo(file)
        }
    }

    /** What's in the file, as last saved here. */
    private var saved: String? = null

    fun nextId(): Long {
        lastId = maxOf(lastId, items.maxOfOrNull { it.id } ?: 0L, hidden.maxOfOrNull { p -> p.items.maxOf { it.id } } ?: 0L) + 1
        return lastId
    }

    fun add(page: Int, x: Int, y: Int, w: Int, h: Int, type: HomeItem.Type, ref: String): HomeItem =
        HomeItem(nextId(), page, x, y, w.coerceAtMost(cols(page)), h.coerceAtMost(rows(page)), type, ref).also { items += it }

    fun on(page: Int) = items.filter { it.page == page }

    fun cols(page: Int) = if (page == DOCK) DOCK_COLS else COLS
    fun rows(page: Int) = if (page == DOCK) 1 else ROWS

    fun isFree(page: Int, x: Int, y: Int, w: Int, h: Int, ignore: HomeItem? = null): Boolean =
        isFreeAmong(on(page), cols(page), rows(page), x, y, w, h, ignore)

    private fun isFreeAmong(others: List<HomeItem>, cols: Int, rows: Int, x: Int, y: Int, w: Int, h: Int, ignore: HomeItem?): Boolean {
        if (x < 0 || y < 0 || x + w > cols || y + h > rows) return false
        return others.none { it !== ignore && x < it.x + it.w && it.x < x + w && y < it.y + it.h && it.y < y + h }
    }

    private fun spotAmong(others: List<HomeItem>, cols: Int, rows: Int, w: Int, h: Int, ignore: HomeItem?): Pair<Int, Int>? {
        for (y in 0..rows - h) for (x in 0..cols - w) if (isFreeAmong(others, cols, rows, x, y, w, h, ignore)) return x to y
        return null
    }

    /** First free spot, reading order. */
    fun findSpot(page: Int, w: Int, h: Int): Pair<Int, Int>? {
        for (y in 0..rows(page) - h) for (x in 0..cols(page) - w) if (isFree(page, x, y, w, h)) return x to y
        return null
    }

    /** The free spot closest to where the item is being held. */
    fun nearestSpot(page: Int, x: Int, y: Int, w: Int, h: Int, ignore: HomeItem?): Pair<Int, Int>? {
        var best: Pair<Int, Int>? = null
        var bestDistance = Int.MAX_VALUE
        for (cy in 0..rows(page) - h) for (cx in 0..cols(page) - w) {
            if (!isFree(page, cx, cy, w, h, ignore)) continue
            val d = abs(cx - x) + abs(cy - y)
            if (d < bestDistance) {
                bestDistance = d
                best = cx to cy
            }
        }
        return best
    }

    fun addPage(): Int = pageCount++

    /**
     * Drops empty pages after the first, moving later pages back, and hidden pages with nothing
     * left on them. Returns true if any shown pages were removed.
     */
    fun removeEmptyPages(): Boolean {
        hidden.removeAll { it.items.isEmpty() }
        var removed = false
        var page = pageCount - 1
        while (page > 0) {
            if (on(page).isEmpty()) {
                items.filter { it.page > page }.forEach { it.page-- }
                hidden.filter { it.after > page }.forEach { it.after-- }
                pageCount--
                removed = true
            }
            page--
        }
        return removed
    }

    /** One page in the order of all of them, shown or hidden, with what's on it. */
    class Page(val items: List<HomeItem>, val hidden: Boolean)

    /** Every page in order, the hidden ones in their places. */
    fun allPages(): List<Page> {
        val out = ArrayList<Page>()
        for (shown in 0..pageCount) {
            hidden.filter { it.after == shown }.forEach { out += Page(it.items, true) }
            if (shown < pageCount) out += Page(on(shown), false)
        }
        return out
    }

    /**
     * Lays the pages out again as [pages] has them: the shown ones numbered in order, the
     * hidden ones put away in their places. The items themselves are the same objects.
     */
    fun arrange(pages: List<Page>) {
        val dock = on(DOCK)
        items.clear()
        items += dock
        hidden.clear()
        var shown = 0
        for (page in pages) {
            if (page.hidden) {
                hidden += HiddenPage(shown, page.items.toMutableList())
            } else {
                page.items.forEach { it.page = shown }
                items += page.items
                shown++
            }
        }
        pageCount = shown
    }

    companion object {
        /** Saves the home screen's layout off the main thread. */
        private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()

        const val DOCK = -1

        /** The grid in use, from the size setting, the dock and the screen; set by [fitGrid]. */
        var grid = HomeGrid(4, 5, 1f, true)
            private set
        val COLS get() = grid.cols
        /** The dock has a place for each column, so its icons sit under the pages' columns. */
        val DOCK_COLS get() = grid.cols
        val ROWS get() = grid.rows

        /** Space above the first row; the page's outline while dragging starts here. */
        const val PAGE_TOP = 6
        /** A column's width (dp) on a 412 dp wide phone in Medium (4 columns): what the icons' sizes are for. */
        private const val BASE_COLUMN = 95f
        /** Fewer rows than this and the size gets smaller to fit them. */
        private const val MIN_ROWS = 3

        /** The home screen's icons (dp), on pages and in the dock: [AppIconView.ICON], or [AppIconView.LARGE_ICON] with no names. */
        fun icon(names: Boolean) = grid.icon(names)

        /** The dock's height (dp): [Ui.DOCK_HEIGHT] to the size of the icons. */
        fun dockHeight() = grid.dockHeight

        /**
         * The dock's corners (dp): the icons' corners plus the room around them, so the dock's
         * curves run parallel to its icons' in every icon shape (a pill around round icons).
         */
        fun dockRadius(names: Boolean): Int {
            val icon = icon(names)
            return AppIconView.corner(icon) + (dockHeight() - icon) / 2
        }

        /**
         * Works out the grid for this screen, the size setting and the dock. Returns true when
         * it's not the one in use before.
         */
        fun fitGrid(activity: android.app.Activity, prefs: Prefs): Boolean {
            val next = gridFor(activity, prefs.homeSize, prefs.showDock)
            if (next == grid) return false
            grid = next
            return true
        }

        /**
         * The grid for [size] and the dock on this screen. The size sets the columns; the icons,
         * their names and the dock are sized from a column's width, as on a 412 dp wide phone in
         * Medium; and there are as many rows as keep the cells about square, as long as an icon
         * and its name fit in each. Where that leaves fewer than [MIN_ROWS] rows (Large on a
         * short screen), everything gets a little smaller until they fit.
         */
        fun gridFor(activity: android.app.Activity, size: HomeSize, dock: Boolean): HomeGrid {
            val window = activity.windowManager.currentWindowMetrics
            val bars = window.windowInsets.getInsets(android.view.WindowInsets.Type.systemBars())
            val density = activity.resources.displayMetrics.density
            val widthDp = window.bounds.width() / density
            val heightDp = (window.bounds.height() - bars.top - bars.bottom) / density
            val column = (widthDp - 2 * Ui.BAR_MARGIN) / size.cols
            // The page's share of the screen (see activity_home.xml): all but the page's top margin
            // and [PAGE_TOP], the page dots, and the dock with its bottom margin (or the margin alone).
            fun rows(g: HomeGrid, dock: Boolean): Int {
                val page = heightDp - 8 - PAGE_TOP - 20 - (if (dock) g.dockHeight else 0) - 16
                // The least height of a cell: an icon with its highlight, its name, and a little room.
                val minCell = g.icon(true) + 2 * AppIconView.INSET + g.labelHeight + 4
                return minOf(kotlin.math.round(page / column).toInt(), (page / minCell).toInt())
            }
            // Sized with the dock, so turning it off adds room for rows without changing the icons.
            var scale = column / BASE_COLUMN
            while (scale > 0.5f && rows(HomeGrid(size.cols, 0, scale, true), true) < MIN_ROWS) scale -= 0.02f
            val g = HomeGrid(size.cols, 0, scale, dock)
            return HomeGrid(size.cols, rows(g, dock).coerceAtLeast(MIN_ROWS), scale, dock)
        }
    }
}

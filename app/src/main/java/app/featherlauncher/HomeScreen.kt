package app.featherlauncher

import android.annotation.SuppressLint
import android.app.Activity
import android.content.ContentUris
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.MediaStore
import android.provider.Telephony
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The home screen: pages of apps and widgets plus the dock, all on grids,
 * with long-press-and-drag to rearrange and handles to resize widgets.
 */
class HomeScreen(
    private val activity: Activity,
    private val root: FrameLayout,
    val pages: PagedView,
    private val dots: PageDots,
    private val dock: CellLayout,
    private val repo: AppRepository,
    private val prefs: Prefs,
    private val widgets: Widgets,
    private val overlays: Overlays,
    private val palette: () -> Palette,
    private val host: Host,
) {
    /** What the home screen needs from the activity around it. */
    interface Host {
        fun launch(entry: AppEntry, from: View?)
        fun startSafely(intent: Intent)
        fun showAppInfo(entry: AppEntry)
        fun closeDrawer(animate: Boolean)
        /** An app dragged from the app list is taken back there, still being dragged. */
        fun returnToDrawer(entry: AppEntry, x: Float, y: Float)
        /** Cancels the touch gesture currently going to the views, once a drag takes it over. */
        fun cancelViewTouches()
        /** The home screen's own options (Add widget, Pages, Wallpaper, Settings). */
        fun homeMenuItems(): List<MenuItem>
    }

    val workspace = Workspace(activity)
    private val shortcuts = Shortcuts(activity)
    private val views = HashMap<Long, View>()
    /**
     * Each folder's picture and what it was drawn from; drawn again only when that changes, not at
     * every return home. Up here, before init draws the first ones.
     */
    private val folderIcons = HashMap<Long, Pair<List<Any?>, Bitmap>>()
    private val drag = Drag()
    private var resize: ResizeFrame? = null

    /**
     * The page itself, for the keypad: up from the top row highlights the whole page, where OK
     * (or holding it) opens the home screen's menu, as holding empty space does by touch. It's
     * only focusable while it has the highlight, so Android's own arrow moves never land on it.
     */
    private val pageTarget by lazy { View(activity).apply {
        contentDescription = "Home screen"
        setOnFocusChangeListener { v, has -> if (!has) v.isFocusable = false }
        setOnKeyListener { v, code, event ->
            val ok = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
            val held = event.action == KeyEvent.ACTION_DOWN && event.isLongPress
            val tapped = event.action == KeyEvent.ACTION_UP && !event.isCanceled
            if (ok && (held || tapped)) {
                if (held) {
                    v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    heldOk = true
                }
                val r = rectInRoot(this)
                overlays.showMenu(null, host.homeMenuItems(), Rect(r.centerX(), r.centerY(), r.centerX(), r.centerY()))
            }
            ok
        }
    } }

    /** OK was held on the page and opened its menu: letting go of it mustn't also pick an option. */
    var heldOk = false

    /** What's drawn around the page and the pages beside it: gone while the pages slide, back once they've stopped. */
    private val pageRings = mutableListOf<View>()

    init {
        dock.cols = Workspace.DOCK_COLS
        dock.rows = 1
        pages.onPageChanged = {
            dots.current = it
            // The widget being resized stays on its page; the frame around it goes too.
            finishResize()
            inside = null
        }
        if (workspace.isNew) setUpDefaults()
        bindAll()
        root.addView(pageTarget, FrameLayout.LayoutParams(0, 0, Gravity.TOP or Gravity.START))
        pageRings += pageTarget
        pages.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            // Not while the Pages screen has the pages (see lendPages).
            if (pages.pageCount == 0) return@addOnLayoutChangeListener
            placePageTarget()
            // The dots sit midway between the last row and the dock.
            dots.aboveDock = pages.page(0).rowGap / 2
        }
        pages.onSlide = ::fadeRings
        // A touch ends the keypad's highlight on the page, as it does everywhere else.
        root.viewTreeObserver.addOnTouchModeChangeListener { touch -> if (touch && pageTarget.isFocused) pageTarget.clearFocus() }
    }

    /**
     * The page's outline, for the keypad here and while dragging: around its grid, where each
     * widget's own highlight is drawn too, so it sits as far outside the cards as theirs does.
     */
    private fun pageBounds(): Rect {
        // Where the page rests, from the layout: the home screen slides away as the app list
        // opens, and the outline mustn't be left where it was mid-slide.
        var x = 0
        var y = 0
        var v: View = pages
        while (v !== root) {
            x += v.left
            y += v.top
            v = v.parent as View
        }
        // Around what's on it, as far out as a widget's highlight is from its card: from the
        // first row's icons to the last row's names, and from the first column's to the last's.
        val cells = pages.page(0)
        val gap = dp(CardWidget.GAP)
        val r = cells.pictureRect(Rect(0, 0, cells.cols, cells.rows))
        x += cells.left
        y += cells.top
        return Rect(x + r.left.roundToInt() - gap, y + r.top.roundToInt() - gap,
            x + r.right.roundToInt() + gap, y + cells.namesBottom(cells.rows - 1).roundToInt() + gap)
    }

    private fun placePageTarget() {
        val r = pageBounds()
        val lp = pageTarget.layoutParams as FrameLayout.LayoutParams
        if (lp.width == r.width() && lp.height == r.height() && lp.topMargin == r.top && lp.leftMargin == r.left) return
        lp.width = r.width()
        lp.height = r.height()
        lp.topMargin = r.top
        lp.leftMargin = r.left
        pageTarget.layoutParams = lp
    }

    private fun fadeRings(progress: Float) {
        for (ring in pageRings) {
            ring.animate().cancel()
            if (progress < 1f) ring.alpha = (1 - progress / RING_GONE_BY).coerceAtLeast(0f)
            else ring.animate().alpha(1f).setDuration(160).start()
        }
    }

    private fun focusPage() {
        pageTarget.isFocusable = true
        pageTarget.requestFocusFromTouch()
    }

    // region Layout

    private fun setUpDefaults() {
        workspace.add(0, 0, 0, Workspace.COLS, 2, HomeItem.Type.CLOCK, "")
        // Carry over the dock and widgets from before the home screen had a grid.
        prefs.dock.forEachIndexed { slot, key ->
            if (key != null) workspace.add(Workspace.DOCK, slot, 0, 1, 1, HomeItem.Type.APP, key)
        }
        prefs.widgets.forEach { spec ->
            val (x, y) = workspace.findSpot(0, Workspace.COLS, 2) ?: return@forEach
            workspace.add(0, x, y, Workspace.COLS, 2, HomeItem.Type.WIDGET, spec.id.toString())
        }
        workspace.save()
    }

    /** On a fresh install the dock starts with phone, messages, email and camera. */
    private fun fillDefaultDock() {
        if (workspace.on(Workspace.DOCK).isNotEmpty() || repo.apps.isEmpty()) return
        val pm = activity.packageManager
        fun packageFor(intent: Intent) =
            pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
        listOf(
            packageFor(Intent(Intent.ACTION_DIAL)),
            Telephony.Sms.getDefaultSmsPackage(activity),
            packageFor(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_EMAIL)),
            packageFor(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)),
        ).forEachIndexed { slot, pkg ->
            val entry = repo.apps.firstOrNull { it.packageName == pkg } ?: return@forEachIndexed
            workspace.add(Workspace.DOCK, slot, 0, 1, 1, HomeItem.Type.APP, entry.key)
        }
        workspace.save()
    }

    fun onAppsChanged() {
        fillDefaultDock()
        // Drop apps that were uninstalled (only once the app list is known), and hidden apps,
        // which are never on the home screen. Hidden pages too, so an app is never brought back
        // with its page after it's gone.
        if (repo.apps.isNotEmpty()) {
            fun gone(key: String) = repo.find(key) == null || key in prefs.hidden
            var changed = false
            for (list in listOf(workspace.items) + workspace.hidden.map { it.items }) {
                val inFolders = list.filter { it.type == HomeItem.Type.FOLDER }.flatMap { folder ->
                    folder.apps.filter(::gone).map { folder to it }
                }
                inFolders.forEach { (folder, key) -> removeFromFolder(folder, key, list) }
                val gone = list.filter { it.type == HomeItem.Type.APP && gone(it.ref) }
                list.removeAll(gone)
                gone.forEach { views.remove(it.id)?.let { v -> (v.parent as? ViewGroup)?.removeView(v) } }
                if (gone.isNotEmpty() || inFolders.isNotEmpty()) changed = true
            }
            if (changed) {
                workspace.removeEmptyPages()
                workspace.save()
            }
        }
        bindAll()
    }

    /**
     * The grid changed (the size setting, the dock, or the screen): everything is fitted to it
     * and laid out again, the pages made anew with its columns and rows.
     */
    fun regrid() {
        if (lent) return
        finishResize()
        workspace.fitTo(Workspace.COLS, Workspace.ROWS)
        workspace.removeEmptyPages()
        workspace.save()
        views.values.forEach { (it.parent as? ViewGroup)?.removeView(it) }
        views.clear()
        while (pages.pageCount > 0) pages.removeViewAt(pages.pageCount - 1)
        dock.cols = Workspace.DOCK_COLS
        bindAll()
    }

    /** Puts every item's view in its cell, creating views as needed and reusing the rest. */
    fun bindAll() {
        if (lent) return
        while (pages.pageCount < workspace.pageCount) pages.addView(newPage())
        while (pages.pageCount > workspace.pageCount) pages.removeViewAt(pages.pageCount - 1)
        dots.count = workspace.pageCount
        if (pages.currentPage >= workspace.pageCount) pages.snapTo(workspace.pageCount - 1, animate = false)
        dots.current = pages.currentPage

        val alive = workspace.items.map { it.id }.toSet()
        views.keys.filter { it !in alive }.forEach { id -> views.remove(id)?.let { (it.parent as? ViewGroup)?.removeView(it) } }
        // New corners (names turned on or off, another icon shape): Feather's widgets are made
        // again with them, and other apps' are rounded again.
        if (applyCorners()) {
            views.entries.filter { it.value is CardWidget || it.value is ClockWidget || it.value is AnalogClockWidget }.map { it.key }.forEach { id ->
                views.remove(id)?.let { (it.parent as? ViewGroup)?.removeView(it) }
            }
            views.values.filterIsInstance<WidgetView>().forEach { it.requestLayout() }
        }

        // The dock's apps sit together in the middle, as on iOS: their places are just their order.
        var compacted = false
        workspace.on(Workspace.DOCK).sortedBy { it.x }.forEachIndexed { i, item ->
            if (item.x != i) { item.x = i; compacted = true }
        }
        if (compacted) workspace.save()
        dock.slots = workspace.on(Workspace.DOCK).size

        val limits = AppLimits.get(activity)
        val newApps = NewApps.get(activity)
        val now = System.currentTimeMillis()
        for (item in workspace.items) {
            val view = views[item.id] ?: createView(item)?.also { views[item.id] = it } ?: continue
            bindItem(item, view, limits, newApps, now)
            val target = containerFor(item.page)
            val lp = view.layoutParams as? CellLayout.LayoutParams
            if (view.parent !== target || lp == null || lp.x != item.x || lp.y != item.y || lp.w != item.w || lp.h != item.h) {
                target.place(view, item.x, item.y, item.w, item.h)
            }
        }
        for (i in 0 until pages.pageCount) pages.page(i).apply {
            names = prefs.showLabels
            iconDp = homeIcon()
            nameScale = Workspace.grid.nameScale
        }
        sizeDock()
        pages.updateFocusability()
    }

    /**
     * Other apps' widgets are drawn once, in the light or dark mode the phone was in; they're made
     * again ([applyTheme] then puts them back) so they take on the new one, as they would if the
     * launcher had started in it.
     */
    fun remakeOtherWidgets() {
        views.entries.filter { it.value is WidgetView }.map { it.key }.forEach { id ->
            views.remove(id)?.let { (it.parent as? ViewGroup)?.removeView(it) }
        }
    }

    /**
     * Feather's widgets look again at what they show, coming home (a setting may have changed);
     * each changes only if something on it did. New ones do as they're added.
     */
    fun refreshWidgets() {
        for (view in views.values) {
            (view as? ClockWidget)?.refresh()
            (view as? CardWidget)?.refresh()
        }
    }

    private fun bindItem(item: HomeItem, view: View, limits: AppLimits, newApps: NewApps, now: Long) {
        if (view !is AppIconView) return
        val showLabel = !item.inDock && prefs.showLabels
        if (item.type == HomeItem.Type.FOLDER) {
            // As on iOS, a folder's badge adds up its apps' (locked ones don't count).
            val badge = item.apps.mapNotNull(repo::find).distinctBy { it.packageName }
                .filter { !limits.isLocked(it.packageName, now) }.sumOf { prefs.badgeCount(it.packageName) }
            view.bind(folderIcon(item), item.label ?: FOLDER_NAME, showLabel, badge = badge,
                iconDp = homeIcon(), nameScale = Workspace.grid.nameScale)
        } else {
            val entry = repo.find(item.ref)
            view.bind(entry?.let(repo::icon), item.label ?: entry?.label.orEmpty(), showLabel,
                locked = entry != null && limits.isLocked(entry.packageName, now),
                isNew = entry != null && newApps.isNew(entry),
                badge = entry?.let { prefs.badgeCount(it.packageName) } ?: 0,
                iconDp = homeIcon(), nameScale = Workspace.grid.nameScale)
        }
    }

    /** The home screen's icons, the same on pages and in the dock; bigger with no names under them, smaller on a narrow screen. */
    private fun homeIcon() = Workspace.icon(prefs.showLabels)

    /**
     * The dock is [Workspace.dockHeight] tall whatever the icons, as on iOS: bigger icons have
     * less room around them. The room from its edges to the icons is the same on every side.
     * Turned off, it's gone and its apps wait in it; the page dots keep its bottom margin.
     */
    private fun sizeDock() {
        dock.visibility = if (Workspace.grid.dock) View.VISIBLE else View.GONE
        (dots.layoutParams as ViewGroup.MarginLayoutParams).let { lp ->
            val margin = if (Workspace.grid.dock) 0 else dp(16)
            if (lp.bottomMargin != margin) {
                lp.bottomMargin = margin
                dots.layoutParams = lp
            }
        }
        val icon = homeIcon()
        val gap = (Workspace.dockHeight() - icon) / 2
        dock.edgeGap = dp(gap)
        dock.iconSize = dp(icon)
        dock.boxDp = icon + 2 * AppIconView.INSET
        val vertical = dp(gap - AppIconView.INSET)
        dock.setPadding(0, vertical, 0, vertical)
    }

    /** A widget's name under it: Feather's own by what they are, others' by their app's name. */
    private fun widgetName(item: HomeItem): String? = when (item.type) {
        HomeItem.Type.CLOCK -> FeatherKind.of(item).label
        HomeItem.Type.WIDGET -> widgets.info(item.ref.toInt())?.provider?.packageName?.let { pkg ->
            repo.apps.firstOrNull { it.packageName == pkg }?.label
                ?: runCatching { activity.packageManager.run { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrNull()
        }
        else -> null
    }

    private fun newPage() = CellLayout(activity).apply {
        cols = Workspace.COLS
        rows = Workspace.ROWS
        isPage = true
        // In line with the dock at the sides. Above and below, the gaps to the status bar (past
        // the pages' top margin) and to the dock (past the page dots) are as wide as those between rows.
        setPadding(dp(Ui.BAR_MARGIN), 0, dp(Ui.BAR_MARGIN), 0)
        roomAbove = (pages.layoutParams as ViewGroup.MarginLayoutParams).topMargin
        roomBelow = dots.layoutParams.height
    }

    private fun containerFor(page: Int): CellLayout = if (page == Workspace.DOCK) dock else pages.page(page)

    private fun createView(item: HomeItem): View? = when (item.type) {
        HomeItem.Type.APP -> AppIconView(activity, item).apply {
            setOnClickListener { v -> repo.find(item.ref)?.let { host.launch(it, (v as AppIconView).iconView) } }
            setOnLongClickListener { onItemLongPress(item, it); true }
        }
        HomeItem.Type.FOLDER -> AppIconView(activity, item).apply {
            setOnClickListener { v -> openFolder(item, (v as AppIconView).iconView) }
            setOnLongClickListener { onItemLongPress(item, it); true }
        }
        // Feather's widgets on cards; the clock and At a glance below.
        HomeItem.Type.CLOCK -> CardWidget.create(activity, item)?.apply {
            when (this) {
                is CalendarWidget -> {
                    onEvent = { e -> host.startSafely(Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id))) }
                    onCalendar = {
                        val uri = CalendarContract.CONTENT_URI.buildUpon().appendPath("time")
                        ContentUris.appendId(uri, System.currentTimeMillis())
                        host.startSafely(Intent(Intent.ACTION_VIEW, uri.build()))
                    }
                }
                is ZmanimWidget -> onOpen = { place -> ZmanimSheet.show(activity, palette(), overlays, place) }
                is UpNextWidget -> {
                    solid = prefs.widgetSolid(item.id)
                    onTap = ::openGlance
                    onLocation = {
                        activity.startActivity(Intent(activity, SettingsActivity::class.java)
                            .putExtra(SettingsActivity.EXTRA_PAGE, SettingsActivity.Page.CALENDAR.name))
                    }
                }
                is NotificationsWidget -> {
                    onMore = { NotificationsSheet.show(activity, palette(), overlays) }
                    // Opening one up brings new buttons; the keypad reaches them as it did the rows.
                    onRebuilt = { if (inside === this) pressablesIn(this).forEach { keyTarget(it, this) } }
                }
            }
            setOnLongClickListener { onItemLongPress(item, it); true }
        } ?: if (FeatherKind.of(item) == FeatherKind.ANALOG) AnalogClockWidget(activity, item).apply {
            setSolid(prefs.widgetSolid(item.id))
            foreground = Ui.focusHighlight(activity, WidgetStyle.radius + CardWidget.GAP)
            setOnClickListener { host.startSafely(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
            setOnLongClickListener { onItemLongPress(item, it); true }
        } else ClockWidget(activity, item).apply {
            setSolid(prefs.widgetSolid(item.id))
            // The keypad highlight follows the card's corner, as it does around the other widgets.
            foreground = Ui.focusHighlight(activity, WidgetStyle.radius + CardWidget.GAP)
            setOnClickListener { host.startSafely(Intent(AlarmClock.ACTION_SHOW_ALARMS)) }
            dateView.setOnClickListener {
                val uri = CalendarContract.CONTENT_URI.buildUpon().appendPath("time")
                ContentUris.appendId(uri, System.currentTimeMillis())
                host.startSafely(Intent(Intent.ACTION_VIEW, uri.build()))
            }
            onTap = ::openGlance
            setOnLongClickListener { onItemLongPress(item, it); true }
            dateView.setOnLongClickListener { onItemLongPress(item, this); true }
        }
        HomeItem.Type.WIDGET -> widgets.createView(item.ref.toInt())?.apply {
            // Reachable with the keypad like everything else, with the same ring when it is.
            isFocusable = true
            foreground = Ui.focusRing(activity, Ui.RADIUS_L, 0xFFFFFFFF.toInt())
            onLongPress = { onItemLongPress(item, this) }
            onBareChanged = { name(item, this) }
            // Holding OK on it with the keypad (a touch hold is caught above).
            setOnLongClickListener { if (it.isInTouchMode) false else { onItemLongPress(item, it); true } }
            // OK on it with the keypad opens its app: a widget's own buttons can't be reached with
            // the keypad. (A tap goes to the widget's own buttons as usual.)
            setOnClickListener {
                if (it.isInTouchMode) return@setOnClickListener
                val pkg = widgets.info(item.ref.toInt())?.provider?.packageName ?: return@setOnClickListener
                repo.apps.firstOrNull { app -> app.packageName == pkg }?.let { app -> host.launch(app, it) }
                    ?: activity.packageManager.getLaunchIntentForPackage(pkg)?.let(host::startSafely)
            }
        }
    }?.also { name(item, it) }

    /**
     * A widget's name under it, as an app's. One straight on the wallpaper (Transparent, or
     * another app's with nothing around its edges) has none: with no card, there's nothing for
     * it to name, and the widget takes its room.
     */
    private fun name(item: HomeItem, view: View) {
        val bare = (view as? ClockWidget)?.solid == false || (view as? AnalogClockWidget)?.solid == false ||
            (view as? UpNextWidget)?.solid == false || (view as? WidgetView)?.bare == true
        view.setTag(R.id.home_name, if (bare) null else widgetName(item))
        view.setTag(R.id.home_bare, bare)
        (view.parent as? View)?.apply { requestLayout(); invalidate() }
    }

    /** Tapping something coming up, on the clock or Up next: the day's zmanim, the event, the alarms. */
    private fun openGlance(item: Glance.Item, place: ClockInfo.Place?) {
        when (item.tap) {
            Glance.Tap.ZMANIM -> place?.let { ZmanimSheet.show(activity, palette(), overlays, it) }
            Glance.Tap.EVENT -> item.event?.let { e ->
                host.startSafely(Intent(Intent.ACTION_VIEW, ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, e.id)))
            }
            Glance.Tap.ALARMS -> host.startSafely(Intent(AlarmClock.ACTION_SHOW_ALARMS))
        }
    }

    /** The page's outline curves around its corners as a widget's highlight does around its card. */
    private fun pageRadius() = WidgetStyle.radius + CardWidget.GAP

    /**
     * Every corner on the home screen follows the icons' shape and size: widgets' cards, the
     * keypad highlights, and the page's outline, the same distance out from each other.
     * True if they changed.
     */
    private fun applyCorners(): Boolean {
        AppIconView.shape = prefs.iconShape
        val radius = AppIconView.corner(homeIcon())
        val changed = radius != WidgetStyle.radius
        WidgetStyle.radius = radius
        pageTarget.background = Ui.focusHighlight(activity, pageRadius())
        return changed
    }

    fun applyTheme() {
        applyCorners()
        val p = palette()
        // Dock corner = highlight corner + the space around it, so the curves run parallel.
        // The same room from the edges to the icons, left, right, top and bottom (see sizeDock).
        // Icons sit in boxes INSET larger than themselves (room for the keypad highlight).
        sizeDock()
        // Like Smart Launcher: on the wallpaper the dock is the app list's deep tone; the lighter
        // tone is for bars that sit on that deep background (the app list's tab bar).
        dock.background = Ui.rounded(activity, p.dock, Workspace.dockRadius(prefs.showLabels), p.hairline)
        // Feather's widgets take the wallpaper's colors too, so they're made again in the new ones.
        WidgetStyle.palette = palette
        WidgetStyle.context = activity.applicationContext
        views.entries.filter { it.value is CardWidget || it.value is ClockWidget || it.value is AnalogClockWidget }.map { it.key }.forEach { id ->
            views.remove(id)?.let { (it.parent as? ViewGroup)?.removeView(it) }
        }
        bindAll()
    }

    /** Size of one page cell in dp, for sizing new widgets. */
    fun cellSizeDp(): Pair<Float, Float> {
        val density = activity.resources.displayMetrics.density
        val grid = grid()
        return grid.cellWidth / density to grid.cellHeight / density
    }

    /** The page's grid, for sizing widgets; before it's laid out, about what it will be. */
    fun grid(): CellLayout.Grid = CellLayout.grid
        ?: CellLayout.Grid(dp(100).toFloat(), dp(100).toFloat(), dp(AppIconView.ICON).toFloat(), dp(CardWidget.GAP))

    // endregion

    // region Adding and removing

    /** Puts an app on the first free spot, starting at the visible page, adding a page if all are full. */
    fun addApp(entry: AppEntry) = addItem(1, 1, HomeItem.Type.APP, entry.key)

    /** Another app's widget, where it was dropped ([at]) if that's still free, else the first place with room. */
    fun addWidget(appWidgetId: Int, spanX: Int, spanY: Int, at: Triple<Int, Int, Int>?) {
        if (at == null || at.first !in 0 until workspace.pageCount || !workspace.isFree(at.first, at.second, at.third, spanX, spanY))
            return addItem(spanX, spanY, HomeItem.Type.WIDGET, appWidgetId.toString())
        workspace.add(at.first, at.second, at.third, spanX, spanY, HomeItem.Type.WIDGET, appWidgetId.toString())
        workspace.save()
        bindAll()
        pages.snapTo(at.first)
    }

    /** The clock, or At a glance: the same lines without the time, in a shorter space. */
    fun addFeather(kind: FeatherKind) = addItem(kind.w, kind.height(cellSizeDp().second), HomeItem.Type.CLOCK, kind.ref)

    private fun addItem(w: Int, h: Int, type: HomeItem.Type, ref: String) {
        val order = listOf(pages.currentPage) + (0 until workspace.pageCount).filter { it != pages.currentPage }
        var placed: HomeItem? = null
        for (page in order) {
            val spot = workspace.findSpot(page, w, h) ?: continue
            placed = workspace.add(page, spot.first, spot.second, w, h, type, ref)
            break
        }
        if (placed == null) {
            val page = workspace.addPage()
            placed = workspace.add(page, 0, 0, w, h, type, ref)
        }
        workspace.save()
        bindAll()
        pages.snapTo(placed.page)
        views[placed.id]?.apply {
            alpha = 0f
            scaleX = 0.85f
            scaleY = 0.85f
            // Its name is drawn by the page, so the page draws again as it fades in.
            animate().alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(120).setDuration(260)
                .setInterpolator(DecelerateInterpolator(2f)).setUpdateListener { (parent as? View)?.invalidate() }.start()
        }
    }

    fun remove(item: HomeItem) {
        workspace.items.remove(item)
        if (item.type == HomeItem.Type.WIDGET) widgets.delete(item.ref.toInt())
        views.remove(item.id)?.let { v ->
            v.animate().alpha(0f).scaleX(0.8f).scaleY(0.8f).setDuration(160).withEndAction {
                (v.parent as? ViewGroup)?.removeView(v)
            }.start()
        }
        workspace.removeEmptyPages()
        workspace.save()
        bindAll()
    }

    // endregion

    // region Pages

    /** The Pages screen has the pages' grids: nothing is put on them until they're back. */
    private var lent = false

    /** The shown pages' grids, in order. */
    fun shownPages(): List<CellLayout> = (0 until pages.pageCount).map { pages.page(it) }

    /**
     * Gives the shown pages' grids to [PagesScreen], which puts them in its own pictures. The grids
     * themselves move, so nothing on them is made again or moved however the pages change; the
     * home screen has none until [returnPages].
     */
    fun lendPages() {
        pages.removeAllViews()
        lent = true
    }

    /** Takes back the grids of the pages that are shown now, in their order. */
    fun returnPages(shown: List<CellLayout>) {
        lent = false
        for (page in shown) {
            (page.parent as? ViewGroup)?.removeView(page)
            page.scaleX = 1f
            page.scaleY = 1f
            page.translationY = 0f
            pages.addView(page)
        }
        pages.snapTo(pages.currentPage, animate = false)
        bindAll()
    }

    /** A hidden page laid out as it would be on the home screen, for [PagesScreen]. */
    fun buildPage(items: List<HomeItem>): CellLayout {
        val page = newPage()
        page.names = prefs.showLabels
        page.iconDp = homeIcon()
        page.nameScale = Workspace.grid.nameScale
        val limits = AppLimits.get(activity)
        val newApps = NewApps.get(activity)
        val now = System.currentTimeMillis()
        for (item in items) {
            // Kept, so a page shown again has them ready (they go if it stays hidden).
            val view = views[item.id] ?: createView(item)?.also { views[item.id] = it } ?: continue
            bindItem(item, view, limits, newApps, now)
            page.place(view, item.x, item.y, item.w, item.h)
        }
        return page
    }

    /** Hides or shows the page at [position] among all of them. */
    fun setPageHidden(position: Int, hide: Boolean) = changePages { it[position] = Workspace.Page(it[position].items, hide) }

    fun movePage(from: Int, to: Int) = changePages { it.add(to, it.removeAt(from)) }

    /**
     * Deletes the hidden page at [position]. Its apps stay in the app list; other apps' widgets on
     * it are let go, and Feather's own simply go with it.
     */
    fun deletePage(position: Int) = changePages { pages ->
        pages.removeAt(position).items.filter { it.type == HomeItem.Type.WIDGET }.forEach { widgets.delete(it.ref.toInt()) }
    }

    private fun changePages(change: (MutableList<Workspace.Page>) -> Unit) {
        val pages = workspace.allPages().toMutableList()
        change(pages)
        workspace.arrange(pages)
        workspace.save()
        bindAll()
    }

    // endregion

    // region Menus

    private fun onItemLongPress(item: HomeItem, view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        // Held with the keypad: its menu, where Move and Resize work with the arrows.
        if (!view.isInTouchMode) return showItemMenu(item, view)
        drag.arm(DragSource(item, null, view))
        // Widgets go straight to resizing (with their actions next to the frame).
        if (item.isWidget) return startResize(item)
        // Apps and folders lift, as on iPhone. Their menu comes if the finger stays still a moment
        // longer, or lets go; moving first drags them without it.
        lift(view, true)
        val menu = Runnable {
            pendingMenu = null
            lift(view, false)
            showItemMenu(item, view)
        }
        pendingMenu = menu
        root.postDelayed(menu, MENU_AFTER_LIFT_MS)
    }

    /** The menu waiting to open after a lift, until the finger moves (a drag) or lets go. */
    private var pendingMenu: Runnable? = null

    /** Called when a lifted item is let go of without moving: its menu now. Or when it's dragged: none. */
    private fun settlePendingMenu(open: Boolean) {
        val menu = pendingMenu ?: return
        root.removeCallbacks(menu)
        pendingMenu = null
        if (open) menu.run()
    }

    /** An icon held up (a little bigger) or put back. */
    private fun lift(view: View, up: Boolean) {
        val target = (view as? AppIconView)?.iconView ?: return
        val scale = if (up) LIFT_SCALE else 1f
        target.animate().scaleX(scale).scaleY(scale).setDuration(if (up) 140 else 120).start()
    }

    /**
     * Opens the item's menu (also used by the keypad Menu key). Move, which moves it with the
     * arrow keys, is only there when it's opened from the keypad: a finger drags instead.
     */
    fun showItemMenu(item: HomeItem, view: View) {
        val anchor = rectInRoot(view)
        val move = MenuItem("Move", R.drawable.ic_move) { startKeyMove(item) }.takeIf { !view.isInTouchMode }
        when (item.type) {
            HomeItem.Type.APP -> {
                val entry = repo.find(item.ref) ?: return
                overlays.showMenu(
                    item.label ?: entry.label,
                    listOf(
                        shortcuts.menuItems(entry),
                        listOfNotNull(
                            move,
                            MenuItem("Put in folder", R.drawable.ic_folder) { putInFolder(item, entry) },
                            MenuItem("Rename", R.drawable.ic_edit) { rename(item, entry.label) },
                            MenuItem("Remove", R.drawable.ic_close, danger = true) { remove(item) },
                        ),
                    ),
                    anchor, repo.icon(entry),
                ) { host.showAppInfo(entry) }
            }
            HomeItem.Type.FOLDER -> overlays.showMenu(item.label ?: FOLDER_NAME, listOfNotNull(
                move,
                MenuItem("Rename", R.drawable.ic_edit) { rename(item, FOLDER_NAME) },
                MenuItem("Remove", R.drawable.ic_close, danger = true) { remove(item) },
            ), anchor, folderIcon(item))
            HomeItem.Type.CLOCK -> overlays.showMenu(clockName(item), listOfNotNull(
                widgetSettings(item),
                move,
                MenuItem("Resize", R.drawable.ic_height) { startResize(item) },
                MenuItem("Remove", R.drawable.ic_close, danger = true) { remove(item) },
            ), anchor)
            HomeItem.Type.WIDGET -> {
                val info = widgets.info(item.ref.toInt())
                val label = info?.loadLabel(activity.packageManager) ?: "Widget"
                val items = listOfNotNull(widgetSettings(item), move).toMutableList()
                if (info != null && info.resizeMode != 0) items += MenuItem("Resize", R.drawable.ic_height) { startResize(item) }
                items += MenuItem("Remove", R.drawable.ic_close, danger = true) { remove(item) }
                overlays.showMenu(label, items, anchor, info?.provider?.packageName?.let { pkg ->
                    repo.apps.firstOrNull { it.packageName == pkg }?.let(repo::icon)
                })
            }
        }
    }

    /** Finds the home item behind a focused view, for the keypad Menu key. */
    fun itemFor(view: View?): Pair<HomeItem, View>? {
        var v = view
        while (v != null && v !== root) {
            val entry = views.entries.firstOrNull { it.value === v }
            if (entry != null) return workspace.items.first { it.id == entry.key } to v
            v = v.parent as? View
        }
        return null
    }

    /** A sheet with the name in a field; saving an empty name goes back to the app's own. */
    private fun rename(item: HomeItem, defaultName: String) {
        val p = palette()
        val field = android.widget.EditText(activity).apply {
            setText(item.label ?: defaultName)
            selectAll()
            setSingleLine()
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            style(TextStyle.Body, p.text)
            setHintTextColor(p.textTertiary)
            hint = defaultName
            Ui.cursor(this, p.text)
            background = Ui.rounded(activity, p.surfaceHigh, Ui.RADIUS_M)
            setPadding(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), 0)
        }
        fun save() {
            val name = field.text.toString().trim()
            item.label = name.takeIf { it.isNotEmpty() && it != defaultName }
            workspace.save()
            bindAll()
            overlays.dismiss()
        }
        field.setOnEditorActionListener { _, _, _ -> save(); true }
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Ui.SPACE_XL), 0, dp(Ui.SPACE_XL), dp(Ui.SPACE_L))
            addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)))
            addView(LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
                if (item.type == HomeItem.Type.APP) {
                    addView(pillButton("Use app's name", p.surfaceHigh, p.text) {
                        field.setText(defaultName)
                        save()
                    }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)).apply { marginEnd = dp(Ui.SPACE_S) })
                }
                addView(pillButton("Save", p.accent, p.onAccent) { save() },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(Ui.SPACE_M)
            })
        }
        overlays.showSheet("Rename", column)
        field.requestFocus()
        field.post { Ui.showKeyboard(field) }
    }

    // region Folders

    /**
     * The folder's icon: a tile in the icon shape with up to four of its apps inside. In the
     * dock, a tile the dock's own color would vanish, so it takes an open folder's lighter tone.
     */
    private fun folderIcon(item: HomeItem): Bitmap {
        val icons = item.apps.take(4).map { key -> repo.find(key)?.let(repo::icon) }
        val fill = if (item.inDock) palette().folderPanel else palette().folderFill
        val from = listOf(prefs.iconShape, fill, dp(64)) + icons.map { it?.let(System::identityHashCode) }
        folderIcons[item.id]?.let { (drawnFrom, bitmap) -> if (drawnFrom == from) return bitmap }
        return drawFolderIcon(icons, fill).also { folderIcons[item.id] = from to it }
    }

    private fun drawFolderIcon(icons: List<Bitmap?>, fill: Int): Bitmap {
        val size = dp(64)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawPath(prefs.iconShape.path(size.toFloat()), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = fill })
        val pad = size * 0.17f
        val gap = size * 0.07f
        val mini = (size - 2 * pad - gap) / 2
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        icons.forEachIndexed { i, icon ->
            if (icon == null) return@forEachIndexed
            val x = pad + (i % 2) * (mini + gap)
            val y = pad + (i / 2) * (mini + gap)
            canvas.drawBitmap(icon, null, RectF(x, y, x + mini, y + mini), paint)
        }
        return bitmap
    }

    /** Puts [key] into [target]: into it if it's a folder, or makes a new folder from two apps. */
    private fun addToFolder(target: HomeItem, key: String): HomeItem {
        if (target.type == HomeItem.Type.FOLDER) {
            if (key !in target.apps) target.apps += key
            return target
        }
        workspace.items.remove(target)
        return workspace.add(target.page, target.x, target.y, 1, 1, HomeItem.Type.FOLDER, "").also {
            it.apps += listOf(target.ref, key)
        }
    }

    /**
     * Puts the app [item] in one of the home screen's folders, or in a new folder of its own in
     * its place (named straight away; more apps go in the same way). With the keypad this is how
     * folders are made: moving onto an app makes room.
     */
    private fun putInFolder(item: HomeItem, entry: AppEntry) {
        val folders = workspace.items.filter { it.type == HomeItem.Type.FOLDER }
        val options = folders.map { (it.label ?: FOLDER_NAME) to ImageView(activity).apply { setImageBitmap(folderIcon(it)) } } +
            ("New folder" to ImageView(activity).apply {
                setImageResource(R.drawable.ic_add)
                imageTintList = android.content.res.ColorStateList.valueOf(palette().text)
            })
        Components.choiceSheet(activity, palette(), overlays, "Put ${item.label ?: entry.label} in", options, -1) { i ->
            workspace.items.remove(item)
            views.remove(item.id)?.let { (it.parent as? ViewGroup)?.removeView(it) }
            val folder = folders.getOrNull(i)
            if (folder != null) {
                if (item.ref !in folder.apps) folder.apps += item.ref
            } else {
                val made = workspace.add(item.page, item.x, item.y, 1, 1, HomeItem.Type.FOLDER, "").also { it.apps += item.ref }
                rename(made, FOLDER_NAME)
            }
            workspace.removeEmptyPages()
            workspace.save()
            bindAll()
        }
    }

    /** Takes [key] out; a folder left with one app becomes that app, an empty one disappears. */
    private fun removeFromFolder(folder: HomeItem, key: String, list: MutableList<HomeItem> = workspace.items) {
        folder.apps.remove(key)
        when (folder.apps.size) {
            0 -> list.remove(folder)
            1 -> {
                list.remove(folder)
                list += HomeItem(workspace.nextId(), folder.page, folder.x, folder.y, 1, 1, HomeItem.Type.APP, folder.apps.first())
            }
        }
    }

    /**
     * The folder open over the home screen, as on iPhone: a square card that grows out of the
     * folder's icon ([icon]) and goes back into it, its name above it at the top left. While it's
     * open the folder stays where it is, empty, so its apps aren't in two places.
     */
    private fun openFolder(item: HomeItem, icon: ImageView) {
        val p = palette()
        val apps = item.apps.mapNotNull(repo::find)
        val fill = if (item.inDock) p.folderPanel else p.folderFill
        val side = activity.resources.displayMetrics.widthPixels - 2 * dp(FOLDER_MARGIN)
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            // The folder's own color. Its corners follow the icon shape, kept to what suits a
            // card this big (the shape itself, this size, would be a blob or a circle).
            background = Ui.rounded(activity, fill, kotlin.math.round(prefs.iconShape.corner * FOLDER_CORNER_BASE).toInt().coerceAtMost(FOLDER_MAX_CORNER))
            val pad = dp(Ui.SPACE_L)
            setPadding(pad, pad, pad, pad)
        }
        // The apps in a grid from the top left, as on iPhone.
        val column = (side - 2 * dp(Ui.SPACE_L)) / FOLDER_COLS
        apps.chunked(FOLDER_COLS).forEach { rowApps ->
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            rowApps.forEach { entry -> row.addView(folderTile(item, entry, p), LinearLayout.LayoutParams(column, ViewGroup.LayoutParams.WRAP_CONTENT)) }
            card.addView(row)
        }
        val stack = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            // Growing out of the folder, the card starts outside this column; it's drawn whole.
            clipChildren = false
            // The name above the card at its top left, on the dimmed home screen; tap to rename.
            addView(TextView(activity).apply {
                text = item.label ?: FOLDER_NAME
                style(TextStyle.Title, WidgetStyle.WHITE)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 28f)
                setPadding(dp(Ui.SPACE_XS), dp(Ui.SPACE_XS), dp(Ui.SPACE_XS), dp(Ui.SPACE_XS))
                background = Ui.pressable(activity, Ui.RADIUS_M)
                isFocusable = true
                setOnClickListener { rename(item, FOLDER_NAME) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(Ui.SPACE_M)
            })
            addView(card, LinearLayout.LayoutParams(side, side))
            // As much room under the card as its name takes above it, so the card itself is in the
            // middle of the screen, with its name hanging above.
            val name = getChildAt(0)
            name.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            addView(android.widget.Space(activity), LinearLayout.LayoutParams(1, name.measuredHeight + dp(Ui.SPACE_M)))
        }
        val panel = FrameLayout(activity).apply {
            clipChildren = false
            addView(stack, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        icon.setImageBitmap(drawFolderIcon(emptyList(), fill))
        // Out of the folder as drawn, inside the room around it for the press highlight.
        val from = rectInRoot(icon).apply { inset(icon.paddingLeft, icon.paddingTop) }
        overlays.showPanel(panel, p.searchScrim, from = from, fromCorner = prefs.iconShape.corner * from.width(), grow = card) {
            icon.setImageBitmap(folderIcon(item))
        }
        // The panel covers the whole screen: a tap anywhere off the card closes the folder; on the
        // card, between its apps, does nothing.
        panel.setOnClickListener { overlays.dismiss() }
        card.isClickable = true
    }

    private fun folderTile(folder: HomeItem, entry: AppEntry, p: Palette): View {
        val icon = ImageView(activity).apply {
            setImageBitmap(repo.icon(entry))
            IconBadges.apply(this, AppLimits.get(activity).isLocked(entry.packageName), NewApps.get(activity).isNew(entry), 54,
                prefs.badgeCount(entry.packageName))
        }
        return LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(4), dp(Ui.SPACE_S), dp(4), dp(Ui.SPACE_S))
            // The notification badge hangs off the icon's corner.
            clipChildren = false
            clipToPadding = false
            background = Ui.pressable(activity, Ui.RADIUS_M)
            isFocusable = true
            addView(icon, LinearLayout.LayoutParams(dp(54), dp(54)))
            addView(TextView(activity).apply {
                text = entry.label
                style(TextStyle.Caption, p.onWall)
                typeface = android.graphics.Typeface.DEFAULT
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, 0)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            setOnClickListener {
                overlays.dismiss()
                host.launch(entry, icon)
            }
            setOnLongClickListener {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                drag.arm(DragSource(null, entry, icon, folder, from = rectInRoot(icon)))
                overlays.showMenu(entry.label, listOf(
                    MenuItem("Move out of folder", R.drawable.ic_home) {
                        removeFromFolder(folder, entry.key)
                        workspace.save()
                        addApp(entry)
                    },
                ), rectInRoot(icon), repo.icon(entry)) { host.showAppInfo(entry) }
                true
            }
        }
    }

    // endregion

    private fun pillButton(text: String, fill: Int, color: Int, onClick: () -> Unit) = TextView(activity).apply {
        this.text = text
        gravity = Gravity.CENTER
        style(TextStyle.Label, color)
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
        setPadding(dp(Ui.SPACE_L + 4), 0, dp(Ui.SPACE_L + 4), 0)
        background = Ui.rounded(activity, fill, Ui.RADIUS_PILL)
        foreground = Ui.pressable(activity, Ui.RADIUS_PILL)
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun clockName(item: HomeItem) = FeatherKind.of(item).label

    /**
     * Widget settings, the same for every widget that has any: another app's own settings screen
     * (if it can be opened again after adding), or a Feather widget's settings sheet.
     */
    private fun widgetSettings(item: HomeItem): MenuItem? {
        val open: () -> Unit = when (item.type) {
            HomeItem.Type.WIDGET -> if (widgets.canReconfigure(item.ref.toInt())) ({ widgets.reconfigure(item.ref.toInt()) }) else return null
            HomeItem.Type.CLOCK -> when (FeatherKind.of(item)) {
                FeatherKind.CLOCK, FeatherKind.ANALOG, FeatherKind.UP_NEXT -> ({ featherSettings(item) })
                else -> return null
            }
            else -> return null
        }
        return MenuItem("Widget settings", R.drawable.ic_settings) { open() }
    }

    /** A Feather widget's settings: for now its style, Solid on a card or Transparent on the wallpaper, as Android's own Clock offers. */
    private fun featherSettings(item: HomeItem) {
        val p = palette()
        val column = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(Ui.SPACE_L))
        }
        fun build() {
            column.removeAllViews()
            val solid = prefs.widgetSolid(item.id)
            column.addView(Components.sectionLabel(activity, p, "Style"))
            column.addView(Components.segmented(activity, p, listOf("Solid", "Transparent"), if (solid) 0 else 1) {
                prefs.setWidgetSolid(item.id, it == 0)
                (views[item.id] as? ClockWidget)?.setSolid(it == 0)
                (views[item.id] as? AnalogClockWidget)?.setSolid(it == 0)
                (views[item.id] as? UpNextWidget)?.solid = it == 0
                views[item.id]?.let { view -> name(item, view) }
                build()
            })
        }
        build()
        overlays.showSheet("${clockName(item)} settings", column)
    }

    // endregion

    // region Drag

    /** An item is being moved with the keypad (see [startKeyMove]). */
    val isKeyMoving get() = drag.isKeyMoving

    /** The keys are for moving or resizing on the home screen right now, not their usual jobs. */
    val takesKeys get() = drag.isKeyMoving || resize != null

    /**
     * Picks [item] up to move it with the keypad: the arrows step it a cell at a time, with what's
     * in the way moving aside as it does for a drag; past the side of the page it goes on to the
     * next one, and below the page into the dock. OK puts it down, Back puts it back.
     */
    fun startKeyMove(item: HomeItem) {
        val view = views[item.id] ?: return
        drag.startKeys(item, view)
    }

    /** Puts the item being moved with the keypad back where it was. */
    fun cancelKeyMove() = drag.keyCancel()

    /** A key while moving with the keypad. Returns true: every key is the move's while it lasts. */
    fun keyMove(event: KeyEvent): Boolean {
        val down = event.action == KeyEvent.ACTION_DOWN
        resize?.let { frame ->
            when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> if (down) frame.step(-1, 0)
                KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) frame.step(1, 0)
                KeyEvent.KEYCODE_DPAD_UP -> if (down) frame.step(0, -1)
                KeyEvent.KEYCODE_DPAD_DOWN -> if (down) frame.step(0, 1)
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_BACK ->
                    if (!down && !event.isCanceled) finishResize()
            }
            return true
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) drag.keyStep(-1, 0)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) drag.keyStep(1, 0)
            KeyEvent.KEYCODE_DPAD_UP -> if (down) drag.keyStep(0, -1)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (down) drag.keyStep(0, 1)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MENU ->
                if (!down && !event.isCanceled) drag.keyDrop()
            KeyEvent.KEYCODE_BACK -> if (!down && !event.isCanceled) drag.keyCancel()
        }
        return true
    }

    /** The rest of a touch that ended a keypad move. */
    private var touchEndedMove = false

    /** Called from the activity for every touch event; returns true when a drag consumed it. */
    fun dispatchTouch(ev: MotionEvent): Boolean {
        // Moving with the keypad: a touch puts the item down where it is, and does nothing else.
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && drag.isKeyMoving) {
            drag.keyDrop()
            touchEndedMove = true
        }
        if (touchEndedMove) {
            if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) touchEndedMove = false
            return true
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            drag.downX = ev.x
            drag.downY = ev.y
        }
        // The gesture that long-pressed an item can still turn into a drag.
        if (drag.isArmed || drag.active) return drag.handle(ev)
        resize?.let { return it.handle(ev) }
        return false
    }

    /** Lets a widget held in the widget list be dragged onto a page; [preview] is how it looks there. */
    fun armWidget(kind: FeatherKind, preview: View) = drag.arm(DragSource(null, null, preview, kind = kind))

    /** Lets another app's widget held in the widget list be dragged onto a page; it's added where it's dropped. */
    fun armOtherWidget(info: android.appwidget.AppWidgetProviderInfo, preview: View, w: Int, h: Int) =
        drag.arm(DragSource(null, null, preview, other = OtherWidget(info, w, h)))

    /** Lets a long-pressed app in the app list be dragged onto the home screen. */
    fun armFromDrawer(entry: AppEntry, row: View) = drag.arm(DragSource(null, entry, row))

    /** Takes over a drag that started in the app list; it continues from the finger's next move. */
    fun continueDragFromDrawer(entry: AppEntry, row: View) {
        drag.arm(DragSource(null, entry, row))
        drag.downX = -10_000f
        drag.downY = -10_000f
    }

    /** An icon is being (or about to be) dragged, or a widget resized: swipes must leave it alone. */
    val isBusy get() = drag.active || drag.isArmed || resize != null

    /**
     * What is being dragged: an item already on the home screen, an app from the app list, or one
     * of Feather's widgets from the widget list ([kind]), made where it's dropped.
     */
    private class DragSource(val item: HomeItem?, val entry: AppEntry?, val view: View, val folder: HomeItem? = null, val kind: FeatherKind? = null,
        /** Where [view] was when it was picked up, for one that's gone by the time the drag starts (an app in a folder: its menu closes the folder). */
        val from: Rect? = null,
        /** Another app's widget from the widget list, bound and set up once it's dropped. */
        val other: OtherWidget? = null)

    private class OtherWidget(val info: android.appwidget.AppWidgetProviderInfo, val w: Int, val h: Int)

    private inner class Drag {
        var downX = 0f
        var downY = 0f
        var active = false
        private var source: DragSource? = null
        private var dragView: ImageView? = null
        private var grabX = 0f
        private var grabY = 0f
        private var target: Triple<Int, Int, Int>? = null
        /** The place in the dock opened up for the app being dragged, if any. */
        private var dockGap: Int? = null
        /** The dock was arranged during this drag (see [leaveDock]). */
        private var dockArranged = false
        private var lastX = 0f
        private var lastY = 0f
        private val slop = ViewConfiguration.get(activity).scaledTouchSlop * 1.5f

        val isArmed get() = source != null

        fun arm(source: DragSource) {
            this.source = source
        }

        /** Where the keypad has moved the item to (page, column, row); null when not moving by keypad. */
        private var keyCell: Triple<Int, Int, Int>? = null
        val isKeyMoving get() = keyCell != null

        fun startKeys(item: HomeItem, view: View) {
            val r = rectInRoot((view as? AppIconView)?.iconView ?: view)
            downX = r.exactCenterX()
            downY = r.exactCenterY()
            val src = DragSource(item, null, view)
            source = src
            val now = android.os.SystemClock.uptimeMillis()
            val ev = MotionEvent.obtain(now, now, MotionEvent.ACTION_MOVE, downX, downY, 0)
            start(src, ev)
            ev.recycle()
            keyCell = Triple(item.page, item.x, item.y)
            showKeyCell()
            android.widget.Toast.makeText(activity, "Use arrows to move. OK to place, Back to cancel.", android.widget.Toast.LENGTH_SHORT).show()
        }

        fun keyStep(dx: Int, dy: Int) {
            val before = target
            // A step that would land the item where it already is (it can't go over a widget,
            // so it settles in the nearest free spot) keeps going, so it never gets stuck.
            repeat(Workspace.COLS + Workspace.ROWS) {
                val from = keyCell ?: return
                val next = nextKeyCell(from, dx, dy) ?: return
                keyCell = next
                if (next.first != from.first && from.first != Workspace.DOCK && next.first != Workspace.DOCK) {
                    // A new page: wait for it to slide into place.
                    root.postDelayed({ showKeyCell() }, 300)
                    return
                }
                showKeyCell()
                val now = target
                if (now != null && now != before) {
                    keyCell = now
                    return
                }
            }
        }

        /** The spot one step from [from], or null where it can't go. */
        private fun nextKeyCell(from: Triple<Int, Int, Int>, dx: Int, dy: Int): Triple<Int, Int, Int>? {
            val (page, x, y) = from
            if (page == Workspace.DOCK) return when {
                // Up out of the dock, onto the bottom row of the page.
                dy < 0 -> pages.currentPage.let { Triple(it, x.coerceAtMost(workspace.cols(it) - w), workspace.rows(it) - h) }
                dx != 0 && x + dx in 0..dockLast() -> Triple(page, x + dx, 0)
                else -> null
            }
            val cols = workspace.cols(page)
            val rows = workspace.rows(page)
            return when {
                x + dx < 0 || x + dx > cols - w -> {
                    // Past the side: on to the page beyond, at the near edge.
                    flipPage(dx)
                    val now = pages.currentPage
                    if (now == page) null
                    else Triple(now, if (dx > 0) 0 else workspace.cols(now) - w, y.coerceAtMost(workspace.rows(now) - h))
                }
                y + dy < 0 -> null
                // Below the page: into the dock, for an app or folder.
                y + dy > rows - h -> if (w == 1 && h == 1 && dock.isShown) Triple(Workspace.DOCK, x.coerceAtMost(dockLast()), 0) else null
                else -> Triple(page, x + dx, y + dy)
            }
        }

        /** Makes room at the keypad's spot and glides the item's picture there (or to the nearest free spot). */
        private fun showKeyCell() {
            val cell = keyCell ?: return
            val view = dragView ?: return
            root.removeCallbacks(reorder)
            hoverCell = cell
            applyReorder()
            val (page, x, y) = target ?: cell
            val cells = containerFor(page)
            val origin = rectInRoot(cells)
            val r = cells.cellRect(Rect(x, y, x + w, y + h))
            // An icon, or a widget's card, sits above its name in the cells.
            val lift = cells.iconOffset
            // Just picked up, the picture isn't laid out yet: its size is still only in its layout params.
            val vw = view.width.takeIf { it > 0 } ?: view.layoutParams.width
            val vh = view.height.takeIf { it > 0 } ?: view.layoutParams.height
            view.animate().x(origin.left + r.exactCenterX() - vw / 2f).y(origin.top + r.exactCenterY() - lift - vh / 2f)
                .setDuration(150).setInterpolator(DecelerateInterpolator(2f)).start()
        }

        fun keyDrop() {
            if (keyCell == null) return
            keyCell = null
            drop()
            source = null
        }

        fun keyCancel() {
            if (keyCell == null) return
            keyCell = null
            cancel()
            source = null
        }

        /**
         * Puts [item] back where it came from. From another page, the pages slide back to its
         * own first, so it's clear where it went.
         */
        private fun goBack(item: HomeItem) {
            if (item.page == Workspace.DOCK || item.page == pages.currentPage) return settleOn(item)
            pages.snapTo(item.page)
            updateLeftZone()
            root.postDelayed({ settleOn(item) }, 320)
        }

        fun handle(ev: MotionEvent): Boolean {
            val src = source ?: return false
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    if (!active && hypot(ev.x - downX, ev.y - downY) > slop) {
                        settlePendingMenu(open = false)
                        src.item?.let { _ -> lift(src.view, false) }
                        start(src, ev)
                    }
                    if (active) move(ev.x, ev.y)
                }
                MotionEvent.ACTION_UP -> {
                    val wasActive = active
                    if (active) drop() else settlePendingMenu(open = true)
                    source = null
                    return wasActive
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (active) cancel()
                    settlePendingMenu(open = false)
                    lift(src.view, false)
                    source = null
                }
            }
            return active
        }

        private val w get() = source?.item?.w ?: source?.kind?.w ?: source?.other?.w ?: 1
        private val h get() = source?.item?.h ?: source?.kind?.height(cellSizeDp().second) ?: source?.other?.h ?: 1

        private fun start(src: DragSource, ev: MotionEvent) {
            active = true
            // A widget's picture is taken from the widget list before it closes, and where an
            // app in a folder is before the folder closes: once it's closing, it's gone or moving.
            val listShot = if (src.kind != null || src.other != null) snapshot(src.view) to rectInRoot(src.view) else null
            val inFolder = src.from ?: src.folder?.let { rectInRoot(src.view) }
            overlays.dismiss()
            finishResize()
            host.cancelViewTouches()

            val bitmap: Bitmap
            val origin: Rect
            if (src.item != null) {
                val shot = (src.view as? AppIconView)?.iconView ?: src.view
                bitmap = snapshot(shot)
                origin = rectInRoot(shot)
                src.view.visibility = View.INVISIBLE
            } else if (listShot != null) {
                bitmap = listShot.first
                origin = listShot.second
            } else {
                bitmap = repo.icon(src.entry!!) ?: return cancel()
                if (inFolder != null) {
                    origin = inFolder
                } else {
                    val size = dp(AppIconView.ICON)
                    origin = Rect(ev.x.toInt() - size / 2, ev.y.toInt() - size / 2, ev.x.toInt() + size / 2, ev.y.toInt() + size / 2)
                    host.closeDrawer(false)
                }
            }
            // Hold the icon where the finger first pressed it, so it stays under the finger.
            val fromPress = src.item != null || src.folder != null || src.kind != null || src.other != null
            grabX = (if (fromPress) downX else ev.x) - origin.left
            grabY = (if (fromPress) downY else ev.y) - origin.top
            dragView = ImageView(activity).apply {
                setImageBitmap(bitmap)
                elevation = dp(12).toFloat()
                x = ev.x - grabX
                y = ev.y - grabY
                root.addView(this, FrameLayout.LayoutParams(origin.width(), origin.height()))
                animate().scaleX(1.08f).scaleY(1.08f).alpha(0.95f).setDuration(150).start()
            }
            showEdgeZones(fromDrawer = src.entry != null && src.folder == null)
        }

        private fun move(x: Float, y: Float) {
            lastX = x
            lastY = y
            val view = dragView ?: return
            view.x = x - grabX
            view.y = y - grabY

            // Edge targets: hold over one to change page or go back to the app list.
            var onZone = false
            for ((zone, end) in listOf(leftZone to false, rightZone to true)) {
                val over = overSide(zone, x, y, end)
                zone?.hover(over)
                onZone = onZone || over
            }
            bottomZone?.let { zone ->
                val over = overBottom(y)
                zone.hover(over)
                onZone = onZone || over
            }
            if (onZone) {
                clearReorder(commit = false)
                setFolderTarget(null)
                setTarget(null)
                return
            }

            // Turned off, the dock is no place to drop; the page reaches down to its margin.
            val dockRect = if (dock.isShown) rectInRoot(dock) else Rect(0, root.height, root.width, root.height)
            val inDock = dockRect.contains(x.toInt(), y.toInt())
            // The dock lights up with an outline while the item is over it.
            // Only when it changes: a new fade on every move kept one running all through the drag.
            val outline = if (inDock && w == 1 && h == 1) 1f else 0f
            if (outline != dockOutlineTarget) {
                dockOutlineTarget = outline
                dockOutline?.animate()?.alpha(outline)?.setDuration(120)?.start()
            }
            val page = when {
                inDock && w == 1 && h == 1 -> Workspace.DOCK
                inDock -> null
                // Beside or below the dock is neither the dock nor the page.
                y >= dockRect.top -> null
                else -> pages.currentPage
            }
            if (page != Workspace.DOCK) leaveDock()
            if (page == null) {
                clearReorder(commit = false)
                setTarget(null)
                return
            }
            if (page == Workspace.DOCK) return moveOverDock(view)
            val cells = containerFor(page)
            val origin = rectInRoot(cells)
            val centerX = view.x + view.width / 2f - origin.left - cells.originX
            // The picture sits above its name: its cells are centered half the name lower.
            val centerY = view.y + view.height / 2f + cells.iconOffset - origin.top - cells.originY
            val cx = ((centerX - w * cells.cellWidth / 2) / cells.cellWidth).roundToInt()
            val cy = ((centerY - h * cells.cellHeight / 2) / cells.cellHeight).roundToInt()
            val col = cx.coerceIn(0, workspace.cols(page) - w)
            val row = cy.coerceIn(0, workspace.rows(page) - h)
            val near = if (w == 1 && h == 1) iconNear(page, col, row, view) else null
            val onto = folderOnto(near)
            if (onto != null) {
                clearReorder(commit = false)
                setTarget(null)
                setFolderTarget(onto)
            } else {
                setFolderTarget(null)
                // After a short hover, what's in the way slides aside: icons for an app, anything for a widget.
                // Over a free spot there's nothing to wait for: the highlight follows at once. Close
                // to an icon it waits longer, so it doesn't slide away while it's being moved onto.
                val cell = Triple(page, col, row)
                val close = near != null && near.second < nearRadius
                if (cell != hoverCell || close != hoverClose) {
                    hoverCell = cell
                    hoverClose = close
                    root.removeCallbacks(reorder)
                    if (workspace.isFree(page, col, row, w, h, source?.item)) applyReorder()
                    else root.postDelayed(reorder, if (close) NEAR_DELAY else REORDER_DELAY)
                }
            }
        }

        private var leftZone: DropZone? = null
        private var rightZone: DropZone? = null
        private var bottomZone: DropZone? = null
        private var pageOutline: DropZone? = null
        private var dockOutline: View? = null
        /** The alpha [dockOutline] is fading to. */
        private var dockOutlineTarget = -1f

        /**
         * While dragging, outlines appear and nothing else moves: one around the page, slivers of
         * the pages beside it at the screen edges, and a sliver of the app list below the dock.
         * The slivers are the targets for changing page or going back to the app list.
         */
        private fun showEdgeZones(fromDrawer: Boolean) {
            val outline = 0xFFFFFFFF.toInt()
            val box = rectInRoot(pages)
            val dockBox = rectInRoot(dock)
            val gap = dp(EDGE_GAP)
            // Just the page: the dots under it aren't part of it. The same outline as the keypad's.
            val page = pageBounds()
            val top = page.top
            val height = page.height()
            fun zone(lp: FrameLayout.LayoutParams, radius: Int = Ui.RADIUS_BAR) = DropZone(activity, 0, outline, radius).also { root.addView(it, lp) }

            pageOutline = zone(FrameLayout.LayoutParams(page.width(), height, Gravity.TOP or Gravity.START).apply {
                topMargin = top
                leftMargin = page.left
            }, pageRadius())
            // Slivers: the neighbouring page starts just past the edge of this one.
            val sliver = dp(Ui.BAR_MARGIN) - gap
            fun side(gravity: Int) = zone(FrameLayout.LayoutParams(dp(80), height, gravity or Gravity.TOP).apply {
                topMargin = top
                if (gravity == Gravity.END) rightMargin = sliver - dp(80) else leftMargin = sliver - dp(80)
            })
            val dockBox0 = rectInRoot(dock)
            dockOutlineTarget = 0f
            dockOutline = View(activity).apply {
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(Ui.RADIUS_BAR).toFloat()
                    setStroke(dp(2), 0xB3FFFFFF.toInt())
                }
                alpha = 0f
                root.addView(this, FrameLayout.LayoutParams(dockBox0.width(), dockBox0.height(), Gravity.TOP or Gravity.START).apply {
                    leftMargin = dockBox0.left
                    topMargin = dockBox0.top
                })
            }
            leftZone = side(Gravity.START).apply { onTrigger = { flipPage(-1) } }
            rightZone = side(Gravity.END).apply { onTrigger = { flipPage(1) } }
            pageRings += listOfNotNull(pageOutline, leftZone, rightZone)
            updateLeftZone()
            if (fromDrawer) {
                bottomZone = zone(FrameLayout.LayoutParams(root.width - 2 * dp(Ui.BAR_MARGIN), dp(80), Gravity.TOP or Gravity.START).apply {
                    topMargin = dockBox.bottom + gap
                    leftMargin = dp(Ui.BAR_MARGIN)
                }).apply { onTrigger = ::backToDrawer }
            }
        }

        /** Over a side sliver: the strip at that screen edge. Over the app list's: below the dock. */
        private fun overSide(zone: DropZone?, x: Float, y: Float, end: Boolean): Boolean {
            if (zone == null || zone.visibility != View.VISIBLE) return false
            val edge = dp(EDGE_HIT)
            val box = rectInRoot(pages)
            return y > box.top && y < rectInRoot(dock).top && if (end) x > root.width - edge else x < edge
        }

        private fun overBottom(y: Float) = bottomZone != null && y >= rectInRoot(dock).bottom - dp(2)

        /** There's no page to the left of the first. */
        private fun updateLeftZone() {
            leftZone?.visibility = if (pages.currentPage > 0) View.VISIBLE else View.INVISIBLE
        }

        private fun hideEdgeZones() {
            pageRings -= listOfNotNull(pageOutline, leftZone, rightZone).toSet()
            listOfNotNull(leftZone, rightZone, bottomZone, pageOutline).forEach { it.dismiss() }
            dockOutline?.let { v -> v.animate().alpha(0f).setDuration(120).withEndAction { root.removeView(v) }.start() }
            dockOutline = null
            leftZone = null
            rightZone = null
            bottomZone = null
            pageOutline = null
        }

        private fun backToDrawer() {
            val entry = source?.entry ?: return
            clearReorder(commit = false)
            setFolderTarget(null)
            setTarget(null)
            hideEdgeZones()
            dragView?.let(root::removeView)
            dragView = null
            active = false
            source = null
            host.returnToDrawer(entry, lastX, lastY)
        }

        private var folderTarget: HomeItem? = null

        /** How close to an icon's middle a drop makes or fills a folder. */
        private val folderRadius get() = dp(AppIconView.ICON) * 0.45f
        /** How far off its middle a folder about to be made stays lit. */
        private val litRadius get() = dp(AppIconView.ICON) * 0.65f
        /** How close to an icon it waits longer before sliding aside ([NEAR_DELAY]). */
        private val nearRadius get() = dp(AppIconView.ICON) * 0.8f
        /** Whether the hover being timed is close to an icon. */
        private var hoverClose = false

        /**
         * The icon a drop would make or fill a folder with, from the nearest one and how far its
         * middle is: once one is lit, it stays until the dragged icon is clearly off it.
         */
        private fun folderOnto(near: Pair<HomeItem, Float>?): HomeItem? {
            val (item, distance) = near ?: return null
            return item.takeIf { distance < folderRadius || it === folderTarget && distance < litRadius }
        }

        /**
         * The app or folder at ([col], [row]) that could take the dragged icon, and how far the
         * dragged icon is from its middle. Folders can't go inside folders.
         */
        private fun iconNear(page: Int, col: Int, row: Int, view: View): Pair<HomeItem, Float>? {
            if (source?.item?.type == HomeItem.Type.FOLDER || source?.kind != null || source?.other != null) return null
            val occupant = workspace.on(page).firstOrNull {
                it.x == col && it.y == row && it !== source?.item && it !== source?.folder && it !in shifted.keys && it !== bumped?.first &&
                    (it.type == HomeItem.Type.APP || it.type == HomeItem.Type.FOLDER)
            } ?: return null
            val cells = containerFor(page)
            val origin = rectInRoot(cells)
            val r = cells.cellRect(Rect(col, row, col + 1, row + 1))
            val cx = origin.left + r.exactCenterX()
            val cy = origin.top + r.exactCenterY() - cells.iconOffset
            return occupant to hypot(view.x + view.width / 2f - cx, view.y + view.height / 2f - cy)
        }

        /** Lights up [next] as the folder a drop would make or fill: a plate behind it, and it grows a little. */
        private fun setFolderTarget(next: HomeItem?) {
            if (next === folderTarget) return
            folderTarget?.let { old ->
                val cells = containerFor(old.page)
                cells.dropPreviewGrow = false
                cells.dropPreview = null
                (views[old.id] as? AppIconView)?.iconView?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(150)?.start()
            }
            folderTarget = next
            next?.let {
                (views[it.id] as? AppIconView)?.iconView?.animate()?.scaleX(1.12f)?.scaleY(1.12f)?.setDuration(150)
                    ?.setInterpolator(DecelerateInterpolator(2f))?.start()
                val cells = containerFor(it.page)
                cells.dropPreviewIsIcon = true
                cells.dropPreviewGrow = true
                // Where its icon is now: in the dock, the others may have slid aside.
                val at = views[it.id]?.layoutParams as? CellLayout.LayoutParams
                val x = at?.x ?: it.x
                val y = at?.y ?: it.y
                cells.dropPreview = Rect(x, y, x + 1, y + 1)
            }
        }

        private fun dropIntoFolder(src: DragSource, target: HomeItem) {
            setFolderTarget(null)
            clearReorder(commit = false)
            val key = src.item?.ref ?: src.entry!!.key
            src.item?.let { moved ->
                workspace.items.remove(moved)
                views.remove(moved.id)?.let { (it.parent as? ViewGroup)?.removeView(it) }
            }
            src.folder?.let { removeFromFolder(it, key) }
            val folder = addToFolder(target, key)
            workspace.removeEmptyPages()
            workspace.save()
            bindAll()
            val view = dragView ?: return finish()
            // A new folder's icon is only laid out on the next frame; before that it's at the top left.
            root.post {
                val icon = (views[folder.id] as? AppIconView)?.iconView
                if (icon == null || icon.width == 0) return@post fadeOut()
                val rect = rectInRoot(icon)
                val w = view.width.takeIf { it > 0 } ?: view.layoutParams.width
                val h = view.height.takeIf { it > 0 } ?: view.layoutParams.height
                view.animate().x(rect.exactCenterX() - w / 2f).y(rect.exactCenterY() - h / 2f).scaleX(0.45f).scaleY(0.45f).alpha(0f)
                    .setDuration(200).withEndAction { finish() }.start()
            }
        }

        /** Items slid aside to make room, with the cell each was moved to. */
        private var shifted: Map<HomeItem, Pair<Int, Int>> = emptyMap()
        private var hoverCell: Triple<Int, Int, Int>? = null
        private val reorder = Runnable { applyReorder() }

        private fun applyReorder() {
            val (page, x, y) = hoverCell ?: return
            if (page == Workspace.DOCK && w == 1 && h == 1) {
                setShifted(emptyMap())
                return overDock(x)
            }
            leaveDock()
            val plan = if (w == 1 && h == 1) planReorder(page, x, y) else planWidgetReorder(page, x, y)
            when (plan) {
                null -> {
                    // A full page: everything slides along and the last app goes on to the next page.
                    val overflow = if (w == 1 && h == 1) planOverflow(page, x, y) else null
                    if (overflow != null) {
                        setShifted(overflow.first, overflow.second)
                        setTarget(Triple(page, x, y))
                        return
                    }
                    // No way to make room here (a widget in the way): use the closest free spot.
                    setShifted(emptyMap())
                    val spot = workspace.nearestSpot(page, x, y, w, h, source?.item)
                    setTarget(spot?.let { Triple(page, it.first, it.second) })
                }
                else -> {
                    setShifted(plan)
                    setTarget(Triple(page, x, y))
                }
            }
        }

        /**
         * On a full page, as on iOS: the app at ([cx], [cy]) and every app after it in reading
         * order slide along one place (past widgets), and the last one goes on to the next page
         * with room, or a new one after the last. The slides, and the app leaving with where it
         * goes. Null when a widget is in the way.
         */
        private fun planOverflow(page: Int, cx: Int, cy: Int): Pair<Map<HomeItem, Pair<Int, Int>>, Pair<HomeItem, Triple<Int, Int, Int>>>? {
            val dragged = source?.item
            val others = workspace.on(page).filter { it !== dragged }
            fun at(x: Int, y: Int) = others.firstOrNull { x >= it.x && x < it.x + it.w && y >= it.y && y < it.y + it.h }
            var moving = at(cx, cy)?.takeIf { it.w == 1 && it.h == 1 } ?: return null
            val cols = workspace.cols(page)
            val plan = LinkedHashMap<HomeItem, Pair<Int, Int>>()
            for (i in cy * cols + cx + 1 until workspace.rows(page) * cols) {
                val next = at(i % cols, i / cols)?.takeIf { it.w == 1 && it.h == 1 } ?: continue
                plan[moving] = next.x to next.y
                moving = next
            }
            // Where the dragged app came from counts as room: it's leaving.
            val to = (page + 1 until workspace.pageCount).firstNotNullOfOrNull { p ->
                workspace.nearestSpot(p, 0, 0, 1, 1, dragged)?.let { Triple(p, it.first, it.second) }
            } ?: Triple(workspace.pageCount, 0, 0)
            return plan to (moving to to)
        }

        /** The app going on to another page, with where it goes there. Nothing is saved until drop. */
        private var bumped: Pair<HomeItem, Triple<Int, Int, Int>>? = null

        /**
         * Which icons move where so a dragged app fits at ([cx], [cy]). The icon in the way
         * moves to the next cell in reading order, pushing the next one along, until a free
         * cell is reached; if the page fills up first, the push goes backwards instead.
         * Cells covered by widgets are skipped. Empty map: the cell is free. Null: no room.
         */
        private fun planReorder(page: Int, cx: Int, cy: Int): Map<HomeItem, Pair<Int, Int>>? {
            val dragged = source?.item
            val others = workspace.on(page).filter { it !== dragged }
            fun at(x: Int, y: Int) = others.firstOrNull { x >= it.x && x < it.x + it.w && y >= it.y && y < it.y + it.h }
            val first = at(cx, cy) ?: return emptyMap()
            if (first.w != 1 || first.h != 1) return null
            val cols = workspace.cols(page)
            val cells = (0 until workspace.rows(page)).flatMap { y -> (0 until cols).map { x -> x to y } }
            val start = cy * cols + cx
            for (direction in listOf(1, -1)) {
                val plan = LinkedHashMap<HomeItem, Pair<Int, Int>>()
                var moving = first
                var i = start + direction
                while (i in cells.indices) {
                    val (x, y) = cells[i]
                    val occupant = at(x, y)
                    if (occupant == null) {
                        plan[moving] = x to y
                        return plan
                    }
                    if (occupant.w == 1 && occupant.h == 1) {
                        plan[moving] = x to y
                        moving = occupant
                    }
                    i += direction
                }
            }
            return null
        }

        /**
         * What moves where so a dragged widget fits at ([cx], [cy]). Each thing in the way goes where
         * the dragged widget came from if it fits there (so two widgets swap), else to the nearest
         * free spot. Empty map: the space is free. Null: there isn't room on the page.
         */
        private fun planWidgetReorder(page: Int, cx: Int, cy: Int): Map<HomeItem, Pair<Int, Int>>? {
            val dragged = source?.item
            val cols = workspace.cols(page)
            val rows = workspace.rows(page)
            val others = workspace.on(page).filter { it !== dragged }
            fun overlaps(a: HomeItem, x: Int, y: Int, w: Int, h: Int) = a.x < x + w && x < a.x + a.w && a.y < y + h && y < a.y + a.h
            val inWay = others.filter { overlaps(it, cx, cy, w, h) }
            if (inWay.isEmpty()) return emptyMap()
            // Taken cells: everything staying put, and where the widget is going.
            val taken = Array(rows) { BooleanArray(cols) }
            fun take(x: Int, y: Int, w: Int, h: Int) {
                for (yy in y until y + h) for (xx in x until x + w) if (yy in 0 until rows && xx in 0 until cols) taken[yy][xx] = true
            }
            fun free(x: Int, y: Int, w: Int, h: Int) =
                x >= 0 && y >= 0 && x + w <= cols && y + h <= rows && (y until y + h).all { yy -> (x until x + w).none { xx -> taken[yy][xx] } }
            others.filter { it !in inWay }.forEach { take(it.x, it.y, it.w, it.h) }
            take(cx, cy, w, h)
            val plan = LinkedHashMap<HomeItem, Pair<Int, Int>>()
            for (item in inWay.sortedBy { it.y * cols + it.x }) {
                val swap = dragged?.takeIf { it.page == page }?.let { d ->
                    (d.x + item.x - cx).coerceIn(0, cols - item.w) to (d.y + item.y - cy).coerceIn(0, rows - item.h)
                }
                val spot = swap?.takeIf { free(it.first, it.second, item.w, item.h) }
                    ?: (0..rows - item.h).flatMap { y -> (0..cols - item.w).map { x -> x to y } }
                        .filter { (x, y) -> free(x, y, item.w, item.h) }
                        .minByOrNull { (x, y) -> abs(x - item.x) + abs(y - item.y) * 2 }
                    ?: return null
                plan[item] = spot
                take(spot.first, spot.second, item.w, item.h)
            }
            return plan
        }

        /**
         * Slides icons to their temporary cells, [leaving] off the page's edge toward the page it's
         * going to, and others back home. Nothing is saved until drop.
         */
        private fun setShifted(next: Map<HomeItem, Pair<Int, Int>>, leaving: Pair<HomeItem, Triple<Int, Int, Int>>? = null) {
            val gone = leaving?.first
            (shifted.keys + listOfNotNull(bumped?.first) - next.keys - setOfNotNull(gone)).forEach { item ->
                views[item.id]?.animate()?.translationX(0f)?.translationY(0f)?.alpha(1f)?.setDuration(180)?.start()
            }
            next.forEach { (item, cell) ->
                val view = views[item.id] ?: return@forEach
                val cells = containerFor(item.page)
                val from = cells.cellRect(Rect(item.x, item.y, item.x + 1, item.y + 1))
                val to = cells.cellRect(Rect(cell.first, cell.second, cell.first + 1, cell.second + 1))
                view.animate().translationX((to.left - from.left).toFloat()).translationY((to.top - from.top).toFloat()).alpha(1f)
                    .setDuration(180).setInterpolator(DecelerateInterpolator(2f)).start()
            }
            if (gone != null && gone !== bumped?.first) views[gone.id]?.let { view ->
                // Out past the page's edge, as if into the next page.
                val past = (view.parent as View).width - view.left
                view.animate().translationX(past.toFloat()).translationY(0f).alpha(0f).setDuration(240)
                    .setInterpolator(DecelerateInterpolator(2f)).start()
            }
            shifted = next
            bumped = leaving
        }

        private fun clearReorder(commit: Boolean) {
            root.removeCallbacks(reorder)
            hoverCell = null
            if (commit) {
                shifted.forEach { (item, cell) ->
                    item.x = cell.first
                    item.y = cell.second
                    views[item.id]?.apply { animate().cancel(); translationX = 0f; translationY = 0f }
                }
                shifted = emptyMap()
                bumped?.let { (item, place) ->
                    // Every page was full: it starts a new one.
                    if (place.first >= workspace.pageCount) {
                        workspace.addPage()
                        pages.addView(newPage())
                        dots.count = workspace.pageCount
                    }
                    item.page = place.first
                    item.x = place.second
                    item.y = place.third
                    views[item.id]?.apply { animate().cancel(); translationX = 0f; translationY = 0f; alpha = 1f }
                }
                bumped = null
            } else {
                setShifted(emptyMap())
            }
        }

        private fun setTarget(next: Triple<Int, Int, Int>?) {
            if (next == target) return
            target?.let { containerFor(it.first).dropPreview = null }
            target = next
            next?.let {
                val cells = containerFor(it.first)
                cells.dropPreviewIsIcon = source?.item?.isWidget != true && source?.kind == null && source?.other == null
                cells.dropPreviewBare = source?.item?.let { views[it.id]?.getTag(R.id.home_bare) } == true
                cells.dropPreview = Rect(it.second, it.third, it.second + w, it.third + h)
            }
        }

        private fun flipPage(direction: Int) {
            leftZone?.restart()
            rightZone?.restart()
            val next = pages.currentPage + direction
            if (next < 0) return
            if (next >= workspace.pageCount) {
                // Past the last page: make a new one, unless this page only holds the dragged item.
                val others = workspace.on(pages.currentPage).filter { it !== source?.item }
                if (others.isEmpty()) return
                workspace.addPage()
                pages.addView(newPage())
                dots.count = workspace.pageCount
            }
            clearReorder(commit = false)
            setTarget(null)
            // The page outline goes with the old page as the pages slide, and comes back around
            // the new one (see fadeRings).
            pages.snapTo(next)
            updateLeftZone()
            root.postDelayed({ if (active && keyCell == null) move(lastX, lastY) }, 300)
        }

        private fun drop() {
            hideEdgeZones()
            // Released before the hover delay ran: work out the spot now.
            if (hoverCell != null && target?.let { Triple(it.first, it.second, it.third) } != hoverCell) applyReorder()
            dockWait?.let { root.removeCallbacks(dockMove); dockMove.run() }
            val src = source ?: return finish()
            val t = target
            val intoFolder = folderTarget
            if (intoFolder != null) return dropIntoFolder(src, intoFolder)
            if (t == null) {
                clearReorder(commit = false)
                // No room here: put it back where it was.
                if (src.item != null) goBack(src.item) else fadeOut()
                return
            }
            clearReorder(commit = true)
            // Another app's widget is only made once it's bound and set up; then it's placed here.
            src.other?.let { other ->
                setTarget(null)
                workspace.save()
                bindAll()
                fadeOut()
                widgets.add(other.info, t)
                return
            }
            val item = src.item
                ?: src.kind?.let { workspace.add(t.first, t.second, t.third, it.w, h, HomeItem.Type.CLOCK, it.ref) }
                ?: workspace.add(t.first, t.second, t.third, 1, 1, HomeItem.Type.APP, src.entry!!.key)
            src.folder?.let { removeFromFolder(it, src.entry!!.key) }
            // Into the dock: the apps from its place on move along one, as they slid while it was held there.
            if (t.first == Workspace.DOCK) workspace.on(Workspace.DOCK).filter { it !== item }.sortedBy { it.x }
                .forEachIndexed { i, other -> other.x = if (i >= t.second) i + 1 else i }
            item.page = t.first
            item.x = t.second
            item.y = t.third
            setTarget(null)
            val emptied = workspace.removeEmptyPages()
            workspace.save()
            bindAll()
            if (emptied) pages.snapTo(item.page.coerceAtLeast(0).coerceAtMost(workspace.pageCount - 1), animate = false)
            views[item.id]?.visibility = View.INVISIBLE
            // From the app list or a folder, the picture is the bare icon, without the room around it.
            val bare = src.item == null && src.kind == null
            root.post { settleOn(item, bare) }
        }

        /** Animates the dragged image into the item's cell, then shows the real view. */
        private fun settleOn(item: HomeItem, bare: Boolean = false) {
            val real = views[item.id]
            val view = dragView ?: return finish()
            if (real == null || real.width == 0) return finish()
            val targetView = (real as? AppIconView)?.iconView ?: real
            val rect = rectInRoot(targetView)
            // Lands exactly over the icon it becomes, at its size, so nothing jumps when it's swapped in.
            if (bare) rect.set(rect.left + targetView.paddingLeft, rect.top + targetView.paddingTop,
                rect.right - targetView.paddingRight, rect.bottom - targetView.paddingBottom)
            val w = view.width.takeIf { it > 0 } ?: view.layoutParams.width
            val h = view.height.takeIf { it > 0 } ?: view.layoutParams.height
            view.animate().x(rect.exactCenterX() - w / 2f).y(rect.exactCenterY() - h / 2f)
                .scaleX(rect.width() / w.toFloat()).scaleY(rect.height() / h.toFloat()).alpha(1f)
                .setDuration(200).setInterpolator(DecelerateInterpolator(2f))
                .withEndAction { finish() }.start()
        }

        private fun fadeOut() {
            dragView?.animate()?.alpha(0f)?.setDuration(150)?.withEndAction { finish() }?.start() ?: finish()
        }

        private fun cancel() {
            hideEdgeZones()
            clearReorder(commit = false)
            setTarget(null)
            // Back into the dock: its place opens up again.
            if (dockArranged) {
                dockGap = null
                arrangeDock(null, null)
            }
            source?.item?.let { goBack(it) } ?: fadeOut()
        }

        /** How many apps are in the dock, besides the one being dragged. */
        private fun dockCount() = workspace.on(Workspace.DOCK).count { it !== source?.item }

        /** The last place in the dock the dragged app can go: after the others, while there's room. */
        private fun dockLast() = minOf(dockCount(), workspace.cols(Workspace.DOCK) - 1)

        /**
         * Over the dock with an app: onto an app's icon makes a folder; between two, they make
         * room. Both go by where the others are now, so the room opens beside an icon and never
         * slides it out from under the app.
         */
        private fun moveOverDock(view: View) {
            clearReorder(commit = false)
            val x = view.x + view.width / 2f
            val y = view.y + view.height / 2f
            val others = workspace.on(Workspace.DOCK).filter { it !== source?.item }.mapNotNull { other ->
                (views[other.id] as? AppIconView)?.let { other to rectInRoot(it.iconView) }
            }
            val near = if (source?.item?.type == HomeItem.Type.FOLDER) null else others.filter { it.first !== source?.folder }
                .map { (other, r) -> other to hypot(x - r.exactCenterX(), y - r.exactCenterY()) }.minByOrNull { it.second }
            stopDockWait()
            val onto = folderOnto(near)
            if (onto != null) {
                setTarget(null)
                return setFolderTarget(onto)
            }
            setFolderTarget(null)
            // Close to an icon, the others wait before making room, so it doesn't slide away while
            // it's being moved onto; elsewhere they move at once.
            val slot = others.count { (_, r) -> r.exactCenterX() < x }
            if (near == null || near.second >= nearRadius || slot == dockGap) return overDock(slot)
            dockWait = slot
            root.postDelayed(dockMove, NEAR_DELAY)
        }

        /** The place in the dock being waited on, close to an icon, if any. */
        private var dockWait: Int? = null
        private val dockMove = Runnable { dockWait?.let { dockWait = null; overDock(it) } }

        private fun stopDockWait() {
            root.removeCallbacks(dockMove)
            dockWait = null
        }

        /** Opens up place [slot] in the dock for the dragged app, sliding the others aside; none when it's full. */
        private fun overDock(slot: Int) {
            val count = dockCount()
            if (count >= workspace.cols(Workspace.DOCK)) {
                leaveDock()
                return setTarget(null)
            }
            val place = slot.coerceIn(0, count)
            if (dockGap != place) {
                dockGap = place
                dockArranged = true
                arrangeDock(place, source?.item)
            }
            setTarget(Triple(Workspace.DOCK, place, 0))
        }

        /** Away from the dock: the others close up, over the dragged app's place too if it came from there. */
        private fun leaveDock() {
            stopDockWait()
            if (dockGap == null && (dockArranged || source?.item?.inDock != true)) return
            dockGap = null
            dockArranged = true
            arrangeDock(null, source?.item)
        }

        /**
         * Lays the dock's apps out in order, leaving out [skip] and leaving place [gap] free,
         * together in the middle. They slide to their new places.
         */
        private fun arrangeDock(gap: Int?, skip: HomeItem?) {
            val apps = workspace.on(Workspace.DOCK).filter { it !== skip }.sortedBy { it.x }
            val was = apps.associateWith { item -> views[item.id]?.let { it.left + it.translationX } }
            apps.forEachIndexed { i, item ->
                (views[item.id]?.layoutParams as? CellLayout.LayoutParams)?.x = if (gap != null && i >= gap) i + 1 else i
            }
            dock.slots = apps.size + if (gap != null) 1 else 0
            // Laid out at once, so where they go is known straight away (for an app dropped back in).
            dock.forceLayout()
            dock.measure(View.MeasureSpec.makeMeasureSpec(dock.width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(dock.height, View.MeasureSpec.EXACTLY))
            dock.layout(dock.left, dock.top, dock.right, dock.bottom)
            for ((item, from) in was) {
                val view = views[item.id] ?: continue
                if (from == null) continue
                view.animate().cancel()
                view.translationX = from - view.left
                view.animate().translationX(0f).setDuration(180).setInterpolator(DecelerateInterpolator(2f)).start()
            }
        }

        private fun finish() {
            stopDockWait()
            setFolderTarget(null)
            dragView?.let(root::removeView)
            dragView = null
            setTarget(null)
            source?.item?.let { views[it.id]?.visibility = View.VISIBLE }
            workspace.items.forEach { views[it.id]?.visibility = View.VISIBLE }
            dockGap = null
            dockArranged = false
            active = false
        }

    }

    // endregion

    // region Resize

    fun startResize(item: HomeItem) {
        finishResize()
        val view = views[item.id] ?: return
        val min = if (item.type == HomeItem.Type.WIDGET) widgets.minSpan(item.ref.toInt()) else FeatherKind.of(item).let { it.minW to it.minH }
        val maxRows = if (item.type == HomeItem.Type.WIDGET) Workspace.ROWS else FeatherKind.of(item).maxH
        val frame = ResizeFrame(item, view, min, maxRows)
        root.addView(frame, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        frame.toolbar = widgetToolbar(item).also {
            root.addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        resize = frame
        containerFor(item.page).nameless = view
        view.post { frame.placeToolbar() }
        if (!view.isInTouchMode) {
            android.widget.Toast.makeText(activity, "Resize it with the arrows, then press OK", android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    fun finishResize(): Boolean {
        val frame = resize ?: return false
        resize = null
        containerFor(frame.item.page).nameless = null
        root.removeView(frame)
        frame.toolbar?.let(root::removeView)
        workspace.save()
        return true
    }

    /** The widget's actions, in a small bar beside the resize frame. */
    private fun widgetToolbar(item: HomeItem): View {
        val p = palette()
        val actions = mutableListOf<MenuItem>()
        when (item.type) {
            HomeItem.Type.CLOCK, HomeItem.Type.WIDGET -> widgetSettings(item)?.let { actions += it }
            HomeItem.Type.APP, HomeItem.Type.FOLDER -> Unit
        }
        actions += MenuItem("Remove", R.drawable.ic_close, danger = true) { remove(item) }
        return LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            // A pill, as are the buttons inside it.
            background = Ui.rounded(activity, p.surface, Ui.RADIUS_PILL)
            elevation = dp(8).toFloat()
            val pad = dp(TOOLBAR_PADDING)
            setPadding(pad, pad, pad, pad)
            actions.forEachIndexed { i, action ->
                val color = if (action.danger) p.danger else p.text
                addView(TextView(activity).apply {
                    text = action.label
                    gravity = Gravity.CENTER_VERTICAL
                    style(TextStyle.Label, color)
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
                    setCompoundDrawablesRelativeWithIntrinsicBounds(action.icon, 0, 0, 0)
                    compoundDrawablePadding = dp(8)
                    compoundDrawableTintList = android.content.res.ColorStateList.valueOf(color)
                    setPadding(dp(14), 0, dp(16), 0)
                    background = Ui.rounded(activity, if (action.danger) p.dangerSurface else p.surfaceHigh, Ui.RADIUS_PILL)
                    foreground = Ui.pressable(activity, Ui.RADIUS_PILL)
                    isFocusable = true
                    setOnClickListener {
                        finishResize()
                        action.action()
                    }
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)).apply {
                    if (i > 0) marginStart = dp(TOOLBAR_PADDING)
                })
            }
            alpha = 0f
        }
    }

    /** A frame with a handle on each side; drag a handle to change the widget's size in whole cells. */
    @SuppressLint("ViewConstructor")
    private inner class ResizeFrame(
        val item: HomeItem,
        val view: View,
        val min: Pair<Int, Int>,
        /** The most rows it can take. */
        val maxRows: Int,
    ) : View(activity) {
        var toolbar: View? = null
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = dp(2).toFloat()
            color = 0xFFFFFFFF.toInt()
        }
        private val knob = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
        private var handle = -1 // 0 left, 1 top, 2 right, 3 bottom
        /** This gesture belongs to the widget or the toolbar, not the frame. */
        private var passThrough = false

        /** Around the widget's cells, worked out from them, so the frame moves in the same frame as the widget. */
        private fun bounds(): RectF {
            val cells = containerFor(item.page)
            val origin = rectInRoot(cells)
            val r = cells.widgetRect(Rect(item.x, item.y, item.x + item.w, item.y + item.h), view.getTag(R.id.home_bare) == true)
            r.offset(origin.left, origin.top)
            val inset = dp(2).toFloat()
            return RectF(r).apply { inset(inset, inset) }
        }

        override fun onDraw(canvas: Canvas) {
            val b = bounds()
            // Around a card, its curve runs parallel to the card's, the frame's distance out.
            val radius = when (view) {
                is CardWidget, is ClockWidget, is AnalogClockWidget -> dp(WidgetStyle.radius + CardWidget.GAP - 2).toFloat()
                is WidgetView -> (view.corner + view.cornerInset - dp(2)).coerceAtLeast(dp(18).toFloat())
                else -> dp(18).toFloat()
            }
            canvas.drawRoundRect(b, radius, radius, stroke)
            val r = dp(7).toFloat()
            handles(b).forEachIndexed { i, (x, y) -> if (i % 2 == 0 || tall) canvas.drawCircle(x, y, r, knob) }
        }

        /** It can be made taller or shorter: the top and bottom handles show. */
        private val tall get() = min.second < maxRows

        private fun handles(b: RectF) = listOf(
            b.left to b.centerY(), b.centerX() to b.top, b.right to b.centerY(), b.centerX() to b.bottom,
        )

        /**
         * Above the widget if there's room on the page, otherwise below, centered on it. A widget
         * that fills the page has it inside along its bottom, so it never covers the dock.
         */
        fun placeToolbar() {
            val bar = toolbar ?: return
            bar.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED)
            val b = bounds()
            val gap = dp(12)
            val above = b.top - gap - bar.measuredHeight
            val below = b.bottom + gap
            val y = when {
                above > rectInRoot(pages).top -> above
                below + bar.measuredHeight < rectInRoot(dock).top - gap -> below
                else -> b.bottom - gap - bar.measuredHeight
            }
            val x = (b.centerX() - bar.measuredWidth / 2f).coerceIn(dp(12).toFloat(), (root.width - bar.measuredWidth - dp(12)).toFloat())
            bar.x = x
            bar.y = y
            bar.animate().alpha(1f).setDuration(140).start()
        }

        fun handle(ev: MotionEvent): Boolean {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    passThrough = false
                    val hit = handles(bounds()).withIndex().indexOfFirst { (i, at) -> (i % 2 == 0 || tall) && hypot(ev.x - at.first, ev.y - at.second) < dp(32) }
                    if (hit >= 0) {
                        handle = hit
                        return true
                    }
                    val onToolbar = toolbar?.let { rectInRoot(it).contains(ev.x.toInt(), ev.y.toInt()) } == true
                    if (onToolbar || bounds().contains(ev.x, ev.y)) {
                        // Toolbar buttons and the widget itself (long-press again to drag) work as usual.
                        passThrough = true
                        return false
                    }
                    // A tap anywhere else finishes resizing.
                    finishResize()
                    return true
                }
                MotionEvent.ACTION_MOVE -> if (handle >= 0) resizeTo(ev.x, ev.y)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> handle = -1
            }
            return !passThrough
        }

        /** With the keypad: right and down make it bigger by a cell, left and up smaller. */
        fun step(dw: Int, dh: Int) {
            val w = (item.w + dw).coerceIn(min.first, Workspace.COLS - item.x)
            val h = (item.h + dh).coerceIn(min.second, minOf(maxRows, Workspace.ROWS - item.y))
            setSpan(item.x, item.y, w, h)
        }

        private fun resizeTo(px: Float, py: Float) {
            val cells = containerFor(item.page)
            val origin = rectInRoot(cells)
            val gx = ((px - origin.left - cells.originX) / cells.cellWidth).roundToInt()
            val gy = ((py - origin.top - cells.originY) / cells.cellHeight).roundToInt()
            var x = item.x
            var y = item.y
            var w = item.w
            var h = item.h
            when (handle) {
                0 -> { val right = x + w; x = gx.coerceIn(0, right - min.first); w = right - x }
                1 -> { val bottom = y + h; y = gy.coerceIn(maxOf(0, bottom - maxRows), bottom - min.second); h = bottom - y }
                2 -> w = (gx - x).coerceIn(min.first, Workspace.COLS - x)
                3 -> h = (gy - y).coerceIn(min.second, minOf(maxRows, Workspace.ROWS - y))
            }
            setSpan(x, y, w, h)
        }

        private fun setSpan(x: Int, y: Int, w: Int, h: Int) {
            if (x == item.x && y == item.y && w == item.w && h == item.h) return
            if (!workspace.isFree(item.page, x, y, w, h, item)) return
            item.x = x; item.y = y; item.w = w; item.h = h
            containerFor(item.page).place(view, x, y, w, h)
            invalidate()
            placeToolbar()
        }
    }

    // endregion

    private fun snapshot(view: View): Bitmap {
        val bitmap = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        // Draw without the keypad highlight or press scale.
        // A Feather widget's background is its card; others' is just the keypad highlight.
        if (view is CardWidget || view is ClockWidget || view is AnalogClockWidget) {
            view.draw(Canvas(bitmap))
            return bitmap
        }
        val background = view.background
        // Putting a background back resets the padding to the background's own; the view's stays.
        val padding = intArrayOf(view.paddingLeft, view.paddingTop, view.paddingRight, view.paddingBottom)
        view.background = null
        val canvas = Canvas(bitmap)
        // Drawn off screen, the widget isn't cut to its rounded corners; cut it here instead.
        if (view is WidgetView && view.corner > 0) {
            canvas.clipPath(android.graphics.Path().apply {
                addRoundRect(RectF(view.cornerBox), view.corner, view.corner, android.graphics.Path.Direction.CW)
            })
        }
        view.draw(canvas)
        view.background = background
        view.setPadding(padding[0], padding[1], padding[2], padding[3])
        return bitmap
    }

    /**
     * Moves the keypad highlight on the home screen in [direction] (a View.FOCUS_ constant).
     * It goes where Android goes ([nearest]): what's in the same row or column first. With
     * nothing further on the right or left, it moves to the next or previous page. Returns false
     * if there's nothing to focus.
     */
    fun moveFocus(direction: Int): Boolean {
        // Inside a widget the arrows stay in it, among what can be pressed; Back comes out.
        inside?.let { widget ->
            val parts = pressablesIn(widget)
            val from = activity.currentFocus?.takeIf { it in parts }
            if (from == null) {
                inside = null
            } else {
                // Text that scrolls (an opened notification's) scrolls first; at its end, the highlight moves on.
                // A notification's line takes left and right, to clear it.
                if ((from as? SwipesAway)?.swipeAway(direction) == true) return true
                if (!scrollIn(from, direction)) nearest(from, parts - from, direction)?.requestFocusFromTouch()
                return true
            }
        }
        // On the page itself: down to its first item, sideways to the page beside it.
        if (activity.currentFocus === pageTarget && pageTarget.isFocused) {
            when (direction) {
                View.FOCUS_DOWN -> (itemsOn(pages.currentPage).ifEmpty { itemsOn(Workspace.DOCK) })
                    .minByOrNull { rectInRoot(it).let { r -> r.top * 10_000 + r.left } }?.requestFocusFromTouch()
                View.FOCUS_LEFT, View.FOCUS_RIGHT -> flipPage(if (direction == View.FOCUS_RIGHT) 1 else -1)
            }
            return true
        }
        val here = itemsOn(pages.currentPage) + itemsOn(Workspace.DOCK)
        if (here.isEmpty()) {
            focusPage()
            return true
        }
        // Resting on the invisible spot (or nowhere) counts as no highlight yet: start at the top.
        val from = activity.currentFocus?.takeIf { it in here && !it.isInTouchMode && it.isFocused }
        if (from == null) {
            here.minByOrNull { rectInRoot(it).let { r -> r.top * 10_000 + r.left } }?.requestFocusFromTouch()
            return true
        }
        val r = rectInRoot(from)
        val vertical = direction == View.FOCUS_UP || direction == View.FOCUS_DOWN
        val best = nearest(from, here - from, direction)
        if (best != null) {
            // From touch: the arrows often arrive through the key service while the screen is
            // still in touch mode, where a plain request is refused and nothing would move.
            best.requestFocusFromTouch()
            return true
        }
        // Up from the top row: the page itself.
        if (direction == View.FOCUS_UP) focusPage()
        if (vertical) return true
        // Off the edge sideways: the next page, landing on its item nearest in height.
        val next = pages.currentPage + if (direction == View.FOCUS_RIGHT) 1 else -1
        if (next !in 0 until workspace.pageCount || from.parent === dock) return true
        pages.snapTo(next)
        itemsOn(next).minByOrNull { v ->
            val y = abs(rectInRoot(v).centerY() - r.centerY())
            val x = if (direction == View.FOCUS_RIGHT) v.left else -v.right
            y * 4 + x
        }?.requestFocusFromTouch()
        return true
    }

    /**
     * What's next from [from] in [direction] among [others], chosen the way Android itself
     * (and so every Android TV) chooses: something directly in line wins; otherwise the
     * closest, with distance along the direction counting far more than distance to the side.
     */
    private fun nearest(from: View, others: List<View>, direction: Int): View? {
        val src = rectInRoot(from)
        var best: Rect? = null
        var bestView: View? = null
        for (view in others) {
            val r = rectInRoot(view)
            if (!isCandidate(src, r, direction)) continue
            if (best == null || isBetter(direction, src, r, best)) {
                best = r
                bestView = view
            }
        }
        return bestView
    }

    // The rules below follow Android's FocusFinder.

    /** Whether [dest] lies in [direction] from [src] at all. */
    private fun isCandidate(src: Rect, dest: Rect, direction: Int) = when (direction) {
        View.FOCUS_LEFT -> (src.right > dest.right || src.left >= dest.right) && src.left > dest.left
        View.FOCUS_RIGHT -> (src.left < dest.left || src.right <= dest.left) && src.right < dest.right
        View.FOCUS_UP -> (src.bottom > dest.bottom || src.top >= dest.bottom) && src.top > dest.top
        else -> (src.top < dest.top || src.bottom <= dest.top) && src.bottom < dest.bottom
    }

    /** Whether [a] is a better next stop from [src] than [b]. */
    private fun isBetter(direction: Int, src: Rect, a: Rect, b: Rect): Boolean {
        if (beamBeats(direction, src, a, b)) return true
        if (beamBeats(direction, src, b, a)) return false
        return weighted(direction, src, a) < weighted(direction, src, b)
    }

    /** Whether the two overlap across [direction]: in the same row for left and right, the same column for up and down. */
    private fun inBeam(direction: Int, a: Rect, b: Rect) =
        if (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT) b.bottom > a.top && b.top < a.bottom
        else b.right > a.left && b.left < a.right

    /** In line beats out of line, unless the one out of line is much nearer (up and down only). */
    private fun beamBeats(direction: Int, src: Rect, a: Rect, b: Rect): Boolean {
        if (inBeam(direction, src, b) || !inBeam(direction, src, a)) return false
        val bFullyPast = when (direction) {
            View.FOCUS_LEFT -> src.left >= b.right
            View.FOCUS_RIGHT -> src.right <= b.left
            View.FOCUS_UP -> src.top >= b.bottom
            else -> src.bottom <= b.top
        }
        if (!bFullyPast) return true
        if (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT) return true
        val toNear = maxOf(0, if (direction == View.FOCUS_UP) src.top - a.bottom else a.top - src.bottom)
        val toFar = maxOf(1, if (direction == View.FOCUS_UP) src.top - b.top else b.bottom - src.bottom)
        return toNear < toFar
    }

    private fun weighted(direction: Int, src: Rect, dest: Rect): Long {
        val major = maxOf(0, when (direction) {
            View.FOCUS_LEFT -> src.left - dest.right
            View.FOCUS_RIGHT -> dest.left - src.right
            View.FOCUS_UP -> src.top - dest.bottom
            else -> dest.top - src.bottom
        }).toLong()
        val minor = (if (direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT) src.centerY() - dest.centerY()
            else src.centerX() - dest.centerX()).toLong()
        return 13 * major * major + minor * minor
    }

    /** The widget the keypad is inside, moving among what can be pressed in it. */
    private var inside: View? = null

    /**
     * OK on a widget with things to press inside goes into it, highlighting the first; OK on
     * one with nothing inside presses it as usual. Returns true when it went in.
     */
    fun enterWidget(view: View?): Boolean {
        if (view == null || inside != null || view.isInTouchMode) return false
        val item = itemFor(view)?.takeIf { it.second === view }?.first ?: return false
        if (!item.isWidget) return false
        val parts = pressablesIn(view).ifEmpty { return false }
        parts.forEach { keyTarget(it, view) }
        view.isPressed = false
        inside = view
        parts.minByOrNull { rectInRoot(it).let { r -> r.top * 10_000 + r.left } }?.requestFocusFromTouch()
        return true
    }

    /** Back inside a widget: out to the widget itself. Returns false when not inside one. */
    fun leaveWidget(): Boolean {
        // By touch too, Back closes a notification opened up in its widget.
        val widget = inside ?: return views.values.any { (it as? NotificationsWidget)?.collapse() == true }
        // A notification opened up to show its buttons closes first.
        if ((widget as? NotificationsWidget)?.collapse() == true && activity.currentFocus?.isInTouchMode == false) return true
        inside = null
        // Gone from it already (a touch, say): Back does its usual thing.
        if (activity.currentFocus?.let { it.isInTouchMode || it !in pressablesIn(widget) } != false) return false
        widget.requestFocusFromTouch()
        return true
    }

    /**
     * Puts the keypad highlight on the leftmost item in the dock (the page's top left item when
     * the dock is empty), so it's there as soon as the home screen opens, always in the same
     * place. Returns false when there's nothing, or the screen is in touch mode (where nothing
     * shows a highlight until a key is pressed).
     */
    fun focusDockStart(): Boolean {
        val order = workspace.items.filter { it.inDock }.sortedBy { it.x } +
            workspace.items.filter { it.page == pages.currentPage }.sortedWith(compareBy({ it.y }, { it.x }))
        val first = order.firstNotNullOfOrNull { item -> views[item.id]?.takeIf { it.isFocusable && it.isShown } }
        return first?.requestFocus() == true
    }

    /** Flips to the next or previous page, if there is one (holding right or left on the keypad). */
    fun flipPage(delta: Int) {
        val next = pages.currentPage + delta
        if (next in 0 until workspace.pageCount) pages.snapTo(next)
    }

    private fun itemsOn(page: Int): List<View> = workspace.items.filter { it.page == page }
        .mapNotNull { views[it.id] }.filter { it.isFocusable && it.visibility == View.VISIBLE && (page != Workspace.DOCK || dock.isShown) }

    /** Scrolls what can scroll inside [view] up or down by most of its height. Returns false when nothing can go further. */
    private fun scrollIn(view: View, direction: Int): Boolean {
        if (direction != View.FOCUS_UP && direction != View.FOCUS_DOWN) return false
        val way = if (direction == View.FOCUS_DOWN) 1 else -1
        fun find(v: View): View? = if (v.canScrollVertically(way)) v
            else (v as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
        val scroller = find(view) ?: return false
        // Text moves by whole lines, keeping one of the last in sight, so a line is never left cut in half.
        val line = ((scroller as? ViewGroup)?.getChildAt(0) as? TextView)?.lineHeight
        val step = if (line != null && line > 0) {
            val lines = (scroller.height / line - 1).coerceAtLeast(1)
            val top = scroller.scrollY / line + if (way < 0 && scroller.scrollY % line > 0) 1 else 0
            (top + way * lines).coerceAtLeast(0) * line - scroller.scrollY
        } else way * scroller.height * 2 / 3
        if (scroller is android.widget.ScrollView) scroller.smoothScrollBy(0, step) else scroller.scrollBy(0, step)
        return true
    }

    /** What can be pressed inside [widget], each only once (not what's inside a button too). */
    private fun pressablesIn(widget: View): List<View> {
        val found = mutableListOf<View>()
        fun walk(v: View) {
            if (v.visibility != View.VISIBLE) return
            if (v !== widget && v.isEnabled && v.hasOnClickListeners()) {
                found += v
                return
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(widget)
        return found
    }

    /** Readies something inside [widget] for the keypad: it can take the highlight, shows it, and holding OK or Menu on it is holding the widget. */
    private fun keyTarget(view: View, widget: View) {
        if (view.getTag(R.id.key_target) != null) return
        view.setTag(R.id.key_target, true)
        view.isFocusable = true
        // Feather's own have their highlight (Ui.pressable, a layered drawable, or one of their
        // own); another app's widget's need one.
        if (view.foreground == null && view.background !is android.graphics.drawable.LayerDrawable) {
            view.foreground = Ui.focusRing(activity, Ui.RADIUS_M, 0xFFFFFFFF.toInt())
        }
        if (!view.isLongClickable) view.setOnLongClickListener { if (it.isInTouchMode) false else widget.performLongClick() }
    }

    fun rectInRoot(view: View): Rect {
        val location = IntArray(2)
        view.getLocationInWindow(location)
        return Rect(location[0], location[1], location[0] + view.width, location[1] + view.height)
    }

    private fun dp(value: Int) = Ui.dp(activity, value)

    companion object {
        /** Thickness of the targets along the edges while dragging. */
        /** Space between the page outline and the dock (and around the slivers). */
        private const val EDGE_GAP = Workspace.PAGE_TOP
        /** The page outline's corners: a widget's own highlight's, as the outline is as far outside the cards. */
        /** How far into a slide the page outlines have faded out. */
        private const val RING_GONE_BY = 0.3f
        /** How close to a side edge (dp) the finger counts as over that side's sliver. */
        private const val EDGE_HIT = 28
        const val FOLDER_NAME = "Folder"
        /** An open folder's apps across, as on iPhone, and the room beside its square card (dp). */
        private const val FOLDER_COLS = 3
        /** A held icon's size while it's lifted, and how long it's held still before its menu opens (ms). */
        private const val LIFT_SCALE = 1.12f
        private const val MENU_AFTER_LIFT_MS = 350L
        private const val FOLDER_MARGIN = 44
        /** An open folder's corners (dp): the icon shape's share of this, at most [FOLDER_MAX_CORNER]. */
        private const val FOLDER_CORNER_BASE = 120
        private const val FOLDER_MAX_CORNER = 40
        private const val TOOLBAR_PADDING = 6
        /** How long a dragged app hovers over a spot before icons there make room. */
        private const val REORDER_DELAY = 180L
        /** How long a dragged icon waits close to another before that one slides aside. */
        private const val NEAR_DELAY = 500L
    }
}

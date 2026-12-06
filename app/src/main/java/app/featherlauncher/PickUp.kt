package app.featherlauncher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView

/**
 * Picking something up, the same everywhere a thing can be held and moved: icons and widgets on
 * the home screen, apps in the app list, category tabs. As on iPhone:
 * - held, it lifts, a little bigger;
 * - held still a moment longer, or let go, its menu opens, with it still lifted above the dim;
 * - moved first, it's dragged instead, still lifted, and no menu opens.
 *
 * One [PickUp] follows one hold at a time; each screen that has things to pick up has one.
 */
class PickUp(private val root: View) {
    private var held: View? = null
    private var menu: Runnable? = null

    /** Something is held, its menu not open yet. */
    val isHolding get() = menu != null

    /**
     * Lifts [view] (what's seen of it, [shown]) and opens [openMenu] if it's held still or let go.
     * [menuShowsIt]: the menu shows it lifted ([Overlays.showMenu]'s lifted).
     */
    fun hold(view: View, shown: View = lifted(view), menuShowsIt: Boolean = true, openMenu: () -> Unit) {
        cancel()
        lift(shown, true)
        held = shown
        val run = Runnable {
            menu = null
            held = null
            openMenu()
            // A menu shows a lifted copy above its dim, and the thing itself goes back down beneath
            // it, unseen. Anything else (a widget's resizing) settles back down.
            putDown(shown, animate = !menuShowsIt)
        }
        menu = run
        root.postDelayed(run, MENU_AFTER_MS)
    }

    /** Let go without moving: its menu, now. */
    fun letGo() {
        val run = menu ?: return
        root.removeCallbacks(run)
        run.run()
    }

    /** It's being dragged (its picture takes over) or the touch was taken away: no menu. */
    fun cancel(animate: Boolean = false) {
        menu?.let(root::removeCallbacks)
        menu = null
        held?.let { putDown(it, animate) }
        held = null
    }

    companion object {
        /** How long something is held still after it lifts before its menu opens (ms). */
        const val MENU_AFTER_MS = 350L
        /** How much an icon grows when it's lifted. */
        private const val ICON_LIFT = 1.12f
        /** How far a lifted widget's edges move out (dp), the same as an icon's, about. */
        private const val WIDGET_LIFT_DP = 8

        /** What's seen of [view] when it's lifted: an icon's picture, without its name. */
        fun lifted(view: View): View = when (view) {
            is AppIconView -> view.iconView
            // An app in the app list: its icon, above its name.
            is ViewGroup -> (0 until view.childCount).map(view::getChildAt).firstOrNull { it is ImageView } ?: view
            else -> view
        }

        /** How big [view] is lifted: an icon by a share of its size, anything bigger by about as much as an icon's edges move. */
        fun scale(view: View) = scale(view.context, view.width, view.height)

        /** The same for something [width] by [height] px. */
        fun scale(context: android.content.Context, width: Int, height: Int): Float {
            val size = maxOf(width, height).takeIf { it > 0 } ?: return ICON_LIFT
            val widget = 1f + 2 * Ui.dp(context, WIDGET_LIFT_DP) / size.toFloat()
            return minOf(ICON_LIFT, widget)
        }

        /** Lifts [view] (the part that's seen, [lifted]) or puts it back. */
        fun lift(view: View, up: Boolean) {
            (view as? AppIcon)?.lifted = up
            val s = if (up) scale(view) else 1f
            view.animate().scaleX(s).scaleY(s).setDuration(if (up) 140 else 120).start()
        }

        private fun putDown(view: View, animate: Boolean) {
            if (animate) return lift(view, false)
            (view as? AppIcon)?.lifted = false
            view.animate().cancel()
            view.scaleX = 1f
            view.scaleY = 1f
        }

        /** [view] as a picture, as drawn at its own size. */
        fun picture(view: View): Bitmap {
            val bitmap = Bitmap.createBitmap(view.width.coerceAtLeast(1), view.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            return bitmap
        }

        /**
         * What's dragged: [bitmap] over everything in [root], where [origin] (root coordinates)
         * is, lifted as it was held.
         */
        fun floating(root: ViewGroup, bitmap: Bitmap, origin: Rect, scale: Float): ImageView =
            ImageView(root.context).apply {
                setImageBitmap(bitmap)
                elevation = Ui.dp(root.context, 12).toFloat()
                x = origin.left.toFloat()
                y = origin.top.toFloat()
                scaleX = scale
                scaleY = scale
                root.addView(this, android.widget.FrameLayout.LayoutParams(origin.width(), origin.height()))
            }
    }
}

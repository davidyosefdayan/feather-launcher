package app.featherlauncher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The top of Appearance: a card with your wallpaper in it, showing everything set below it with
 * Feather's own pieces, so each change shows here as it's made:
 * - Feather's clock widget itself, its card in the background color and its time in the accent;
 * - under it, the search bar in the background color with its transparency, then one of your
 *   apps and a folder, in your icon shape and style, the folder in the background color.
 * One gap everywhere, around the card's edge and between everything in it. Not a copy of your
 * home screen. Drawn again with every change.
 *
 * Android doesn't let an app read the wallpaper, so the picture is the one Feather set (or Weather
 * or Photo Shuffle's), read off the main thread; when another app set it, the wallpaper's own
 * colors stand in for it as a gradient.
 */
class AppearancePreview(private val s: SettingsActivity) {
    private fun dp(v: Int) = Ui.dp(s, v)

    /** [home]: the home screen's colors, from the wallpaper and the color settings. */
    fun build(home: Palette): View {
        val card = FrameLayout(s).apply {
            clipToOutline = true
            background = fallback(home)
            contentDescription = "Preview of your home screen"
        }
        val picture = ImageView(s).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        card.addView(picture, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        loadWallpaper(picture)
        // Dark mode's dimming, over the picture as it is on the home screen.
        card.addView(View(s).apply { setBackgroundColor(android.graphics.Color.BLACK); alpha = home.dim },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        val column = LinearLayout(s).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(PAD), dp(PAD), dp(PAD), dp(PAD))
            clipChildren = false
            // The widget leaves room around its card for its highlight; that room hangs over the padding.
            val room = dp(CardWidget.GAP)
            addView(clockCard(home), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(CLOCK) + 2 * room).apply {
                setMargins(-room, -room, -room, -room)
            })
            addView(LinearLayout(s).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(searchBar(home), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                val size = dp(ICON)
                val apps = apps()
                listOfNotNull(apps.firstOrNull()?.let { render(it, size) }, folder(home, apps.drop(1).take(4), size)).forEach { icon ->
                    addView(ImageView(s).apply { setImageBitmap(icon) }, LinearLayout.LayoutParams(size, size).apply { marginStart = dp(GAP) })
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ICON)).apply { topMargin = dp(GAP) })
        }
        card.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return card.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(PAD * 2 + CLOCK + GAP + ICON)).apply {
                setMargins(dp(Ui.SPACE_L), dp(Ui.SPACE_S), dp(Ui.SPACE_L), dp(Ui.SPACE_S))
            }
        }
    }

    /** The card's background before the picture is read, or when there's none: the wallpaper's colors. */
    private fun fallback(home: Palette): GradientDrawable {
        val colors = Palette.wallpaperColors(s).ifEmpty { listOf(home.drawer, home.widgetCard) }
        return GradientDrawable(GradientDrawable.Orientation.TL_BR, (if (colors.size == 1) colors + colors else colors).toIntArray()).apply {
            cornerRadius = dp(RADIUS).toFloat()
        }
    }

    private fun loadWallpaper(into: ImageView) {
        s.previewPicture?.let { into.setImageBitmap(it); return }
        val width = s.resources.displayMetrics.widthPixels
        val height = s.resources.displayMetrics.heightPixels
        Thread {
            val bitmap = runCatching { CurrentWallpaper.read(s, width / 2, height / 2)?.home }.getOrNull() ?: return@Thread
            into.post {
                s.previewPicture = bitmap
                into.setImageBitmap(bitmap)
            }
        }.start()
    }

    /**
     * Feather's own clock widget, the same one the home screen shows, on its card: the colors and
     * the corners (which follow the icon shape) come from the same settings. The widget reads them
     * from [WidgetStyle], so they're set to this preview's first; the home screen sets its own
     * again whenever its colors or icons change.
     */
    private fun clockCard(home: Palette): View {
        WidgetStyle.palette = { home }
        AppIconView.shape = s.prefs.iconShape
        WidgetStyle.radius = AppIconView.corner(Workspace.icon(s.prefs.showLabels))
        return ClockWidget(s, HomeItem(PREVIEW_ID, 0, 0, 0, 2, 2, HomeItem.Type.CLOCK, "")).apply {
            setSolid(true)
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
    }

    /** A folder as the home screen draws it: the background color in the icon shape, its apps small inside. */
    private fun folder(home: Palette, apps: List<AppEntry>, size: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawPath(s.prefs.iconShape.path(size.toFloat()), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = home.folderFill })
        val pad = size * 0.17f
        val gap = size * 0.07f
        val mini = (size - 2 * pad - gap) / 2
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        apps.forEachIndexed { i, app ->
            val icon = render(app, mini.toInt()) ?: return@forEachIndexed
            val x = pad + (i % 2) * (mini + gap)
            val y = pad + (i / 2) * (mini + gap)
            canvas.drawBitmap(icon, null, RectF(x, y, x + mini, y + mini), paint)
        }
        return bitmap
    }

    /** Five apps: the dock's first, then common ones, then any. Only these are drawn. */
    private fun apps(): List<AppEntry> {
        val all = s.repo.apps
        val docked = runCatching {
            Workspace(s).items.filter { it.inDock && it.type == HomeItem.Type.APP }.sortedBy { it.x }
                .mapNotNull { item -> all.firstOrNull { it.key == item.ref } }
        }.getOrDefault(emptyList())
        val common = listOf("dialer", "messag", "camera", "chrome", "maps", "photos", "gmail")
            .mapNotNull { part -> all.firstOrNull { it.packageName.contains(part) } }
        return (docked + common + all).distinctBy { it.packageName }.take(5)
    }

    private fun render(app: AppEntry, size: Int) =
        runCatching { s.renderIcon(s.packageManager.getApplicationIcon(app.packageName), size, app.component) }.getOrNull()

    /** The search bar, as it sits at the top of the app list: the background color with its transparency. */
    private fun searchBar(home: Palette) = LinearLayout(s).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.rounded(s, home.glass, Ui.RADIUS_PILL)
        setPadding(dp(TEXT_START), 0, dp(TEXT_START), 0)
        addView(ImageView(s).apply {
            setImageResource(R.drawable.ic_search)
            imageTintList = android.content.res.ColorStateList.valueOf(home.onWallSecondary)
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        addView(TextView(s).apply {
            text = "Search apps, contacts and more"
            maxLines = 1
            setTextColor(home.onWallSecondary)
            typeface = WidgetStyle.body
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(10), 0, 0, 0)
        })
    }

    companion object {
        /** The card's corners, the room inside it, and the one gap between everything (dp). */
        const val RADIUS = 28
        const val PAD = 16
        const val GAP = 12
        /** The clock's card, and an app icon, which the search bar beside it matches (dp). */
        const val CLOCK = 128
        const val ICON = 56
        /** The clock in the preview isn't one on the home screen. */
        const val PREVIEW_ID = -1L
        /** Where the search bar's icon starts. */
        const val TEXT_START = 16
    }
}

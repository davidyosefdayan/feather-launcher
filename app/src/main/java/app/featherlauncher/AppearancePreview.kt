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
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The top of Appearance: a card with your wallpaper in it, showing everything set below it with
 * Feather's own pieces, so each change shows here as it's made:
 * - the clock widget, its card in the background color and its time in the accent;
 * - three of your apps and a folder, in your icon shape and style, the folder in the background color;
 * - the search bar, in the background color with its transparency.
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

        val block = ICON * 2 + GAP
        val column = LinearLayout(s).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(PAD), dp(PAD), dp(PAD), dp(PAD))
            addView(LinearLayout(s).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(clockCard(home), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
                addView(appBlock(home), LinearLayout.LayoutParams(dp(block), dp(block)).apply { marginStart = dp(GAP) })
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(block)))
            addView(searchBar(home), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(SEARCH)).apply { topMargin = dp(GAP) })
        }
        card.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return card.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(PAD * 2 + block + GAP + SEARCH)).apply {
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

    /** Feather's clock widget, small: the date over the time, the time in the accent, as on the home screen. */
    private fun clockCard(home: Palette) = LinearLayout(s).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        background = Ui.rounded(s, home.widgetCard, CARD_RADIUS)
        val now = java.util.Date()
        addView(TextView(s).apply {
            text = android.text.format.DateFormat.format("EEE, MMM d", now)
            setTextColor(home.onWidgetQuiet)
            typeface = WidgetStyle.label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            maxLines = 1
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER_HORIZONTAL })
        addView(TextView(s).apply {
            text = android.text.format.DateFormat.format(if (android.text.format.DateFormat.is24HourFormat(s)) "H:mm" else "h:mm", now)
            setTextColor(home.widgetAccent)
            typeface = WidgetStyle.display
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 46f)
            includeFontPadding = false
            maxLines = 1
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(2)
        })
    }

    /** Three of your apps and a folder of three more, two by two, each the size of a home screen icon. */
    private fun appBlock(home: Palette) = GridLayout(s).apply {
        columnCount = 2
        val size = dp(ICON)
        val apps = apps()
        val icons = apps.take(3).map { render(it, size) } + folder(home, apps.drop(3), size)
        icons.forEachIndexed { i, icon ->
            addView(ImageView(s).apply { setImageBitmap(icon) }, GridLayout.LayoutParams().apply {
                width = size
                height = size
                if (i % 2 == 1) leftMargin = dp(GAP)
                if (i >= 2) topMargin = dp(GAP)
            })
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

    /** Seven apps: the dock's first, then common ones, then any. Only these are drawn. */
    private fun apps(): List<AppEntry> {
        val all = s.repo.apps
        val docked = runCatching {
            Workspace(s).items.filter { it.inDock && it.type == HomeItem.Type.APP }.sortedBy { it.x }
                .mapNotNull { item -> all.firstOrNull { it.key == item.ref } }
        }.getOrDefault(emptyList())
        val common = listOf("dialer", "messag", "camera", "chrome", "maps", "photos", "gmail")
            .mapNotNull { part -> all.firstOrNull { it.packageName.contains(part) } }
        return (docked + common + all).distinctBy { it.packageName }.take(7)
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
        /** An app icon, and the search bar's height (dp). The clock card is as tall as two icons. */
        const val ICON = 56
        const val SEARCH = 48
        /** The clock card's corners, as the home screen's widgets have them. */
        const val CARD_RADIUS = 20
        /** Where the search bar's icon starts. */
        const val TEXT_START = 16
    }
}

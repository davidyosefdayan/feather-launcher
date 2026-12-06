package app.featherlauncher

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
 * The top of Appearance: a card with your wallpaper in it, showing off everything set below it
 * with Feather's own pieces, in two rows on one grid. The calendar card with its weather tile
 * (the background color and the accent), then the search bar with two of your apps beside it
 * (the icon shape and style). One gap everywhere: around the rows and between everything in
 * them. Not a copy of your home screen. Drawn again with every change.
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
        }
        column.addView(calendarCard(home), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(CARD)))
        column.addView(LinearLayout(s).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(searchBar(home), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            apps().forEach { app ->
                addView(ImageView(s).apply { setImageBitmap(render(app, dp(ROW))) },
                    LinearLayout.LayoutParams(dp(ROW), dp(ROW)).apply { marginStart = dp(GAP) })
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ROW)).apply { topMargin = dp(GAP) })
        card.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        return card.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(PAD * 2 + CARD + GAP + ROW)).apply {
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

    /** Feather's calendar card: today in the card's colors, and the weather tile in the accent. */
    private fun calendarCard(home: Palette) = LinearLayout(s).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.rounded(s, home.widgetCard, CARD_RADIUS)
        setPadding(dp(TEXT_START), dp(INSET), dp(INSET), dp(INSET))
        val now = java.util.Date()
        addView(LinearLayout(s).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(s).apply {
                text = android.text.format.DateFormat.format("EEEE", now)
                setTextColor(home.onWidget)
                typeface = WidgetStyle.title
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                maxLines = 1
            })
            addView(TextView(s).apply {
                text = android.text.format.DateFormat.format("MMMM d", now)
                setTextColor(home.onWidgetQuiet)
                typeface = WidgetStyle.body
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = 1
            })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // The tile's corners follow the card's, one inset in.
        addView(ImageView(s).apply {
            background = Ui.rounded(s, home.widgetAccent, CARD_RADIUS - INSET)
            setImageDrawable(WeatherIcon(Sky.PARTLY, false, home.onWidgetAccent))
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = dp(12)
            setPadding(pad, pad, pad, pad)
        }, LinearLayout.LayoutParams(dp(CARD - INSET * 2), dp(CARD - INSET * 2)))
    }

    /** Two apps to show: the dock's first, then common ones, then any. Only these two are drawn. */
    private fun apps(): List<AppEntry> {
        val all = s.repo.apps
        val docked = runCatching {
            Workspace(s).items.filter { it.inDock && it.type == HomeItem.Type.APP }.sortedBy { it.x }
                .mapNotNull { item -> all.firstOrNull { it.key == item.ref } }
        }.getOrDefault(emptyList())
        val common = listOf("dialer", "messag", "camera", "chrome")
            .mapNotNull { part -> all.firstOrNull { it.packageName.contains(part) } }
        return (docked + common + all).distinctBy { it.packageName }.take(2)
    }

    private fun render(app: AppEntry, size: Int) =
        runCatching { s.renderIcon(s.packageManager.getApplicationIcon(app.packageName), size, app.component) }.getOrNull()

    /** The search bar, as it sits at the top of the app list: the home color with its transparency. */
    private fun searchBar(home: Palette) = LinearLayout(s).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.rounded(s, home.glass, Ui.RADIUS_PILL)
        // The icon starts where the calendar card's text does, so the two line up.
        setPadding(dp(TEXT_START), 0, dp(TEXT_START), 0)
        addView(ImageView(s).apply {
            setImageResource(R.drawable.ic_search)
            imageTintList = android.content.res.ColorStateList.valueOf(home.onWallSecondary)
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        addView(TextView(s).apply {
            text = "Search"
            maxLines = 1
            setTextColor(home.onWallSecondary)
            typeface = WidgetStyle.body
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(10), 0, 0, 0)
        })
    }

    companion object {
        /** The card's corners, the room inside it, and the gap between rows (dp). */
        const val RADIUS = 28
        const val PAD = 16
        const val GAP = 12
        /** The rows' heights (dp): the calendar card, then the search bar and the apps, which are square. */
        const val CARD = 64
        const val ROW = 52
        /** The calendar card's corners, and how far its weather tile sits in from them. */
        const val CARD_RADIUS = 20
        const val INSET = 6
        /** Where text starts inside the calendar card and the search bar. */
        const val TEXT_START = 16
    }
}

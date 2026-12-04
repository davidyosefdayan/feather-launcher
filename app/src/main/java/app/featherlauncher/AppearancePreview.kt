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
 * with Feather's own pieces. The calendar card with its weather tile (the home color and the
 * accent) next to a folder, a row of your apps in your icon shape and style, and the search bar.
 * Not a copy of your home screen: a few things, big enough to see. Drawn again with every change.
 *
 * Android doesn't let an app read the wallpaper, so the picture is the one Feather set (or Weather
 * or Photo Shuffle's), read off the main thread; when another app set it, the wallpaper's own
 * colors stand in for it as a gradient.
 */
class AppearancePreview(private val s: SettingsActivity) {
    private fun dp(v: Int) = Ui.dp(s, v)

    /** [home]: the home screen's colors, from the wallpaper and the accent setting. */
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
            setPadding(dp(PAD + 4), dp(PAD), dp(PAD + 4), dp(PAD))
        }
        val apps = apps()
        column.addView(LinearLayout(s).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(calendarCard(home), LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(folder(home, apps.drop(APPS).take(4)), LinearLayout.LayoutParams(dp(ROW), dp(ROW)).apply { marginStart = dp(GAP) })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ROW)))
        column.addView(View(s), LinearLayout.LayoutParams(1, 0, 1f))
        column.addView(appRow(apps.take(APPS)), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        column.addView(View(s), LinearLayout.LayoutParams(1, 0, 1f))
        column.addView(searchBar(home), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(SEARCH)))
        card.addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        return card.apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(HEIGHT)).apply {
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
        setPadding(dp(Ui.SPACE_L), dp(6), dp(6), dp(6))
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
                val icon = s.getDrawable(R.drawable.ic_calendar)?.mutate()?.apply {
                    setTint(home.onWidgetQuiet)
                    setBounds(0, 0, dp(14), dp(14))
                }
                setCompoundDrawablesRelative(icon, null, null, null)
                compoundDrawablePadding = dp(6)
            })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(ImageView(s).apply {
            background = Ui.rounded(s, home.widgetAccent, CARD_RADIUS - 6)
            setImageDrawable(WeatherIcon(Sky.PARTLY, false, home.onWidgetAccent))
            scaleType = ImageView.ScaleType.FIT_CENTER
            val pad = dp(11)
            setPadding(pad, pad, pad, pad)
        }, LinearLayout.LayoutParams(dp(ROW - 12), dp(ROW - 12)))
    }

    /** A folder on the home screen: the home color with four of your apps in it, small. */
    private fun folder(home: Palette, apps: List<AppEntry>) = android.widget.GridLayout(s).apply {
        columnCount = 2
        background = Ui.rounded(s, home.folderFill, CARD_RADIUS - 4)
        val icon = dp(MINI)
        val pad = (dp(ROW) - 2 * icon - dp(4)) / 2
        setPadding(pad, pad, pad, pad)
        apps.forEachIndexed { i, app ->
            addView(ImageView(s).apply { setImageBitmap(render(app, icon)) }, android.widget.GridLayout.LayoutParams().apply {
                width = icon
                height = icon
                if (i % 2 == 1) leftMargin = dp(4)
                if (i >= 2) topMargin = dp(4)
            })
        }
    }

    /** Four of your apps straight on the wallpaper, as the home screen shows them, with their names if those are on. */
    private fun appRow(apps: List<AppEntry>) = LinearLayout(s).apply {
        orientation = LinearLayout.HORIZONTAL
        val names = s.prefs.showLabels
        apps.forEach { app ->
            addView(LinearLayout(s).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(ImageView(s).apply { setImageBitmap(render(app, dp(ICON))) }, LinearLayout.LayoutParams(dp(ICON), dp(ICON)))
                if (names) addView(WidgetStyle.text(s, 11f, WidgetStyle.label).apply {
                    text = app.label
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    gravity = Gravity.CENTER
                    setPadding(dp(2), dp(4), dp(2), 0)
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    /** Apps to show: the dock's first, then common ones, then any. Only the eight shown are drawn. */
    private fun apps(): List<AppEntry> {
        val all = s.repo.apps
        val docked = runCatching {
            Workspace(s).items.filter { it.inDock && it.type == HomeItem.Type.APP }.sortedBy { it.x }
                .mapNotNull { item -> all.firstOrNull { it.key == item.ref } }
        }.getOrDefault(emptyList())
        val common = listOf("dialer", "messag", "camera", "chrome", "maps", "photos", "gmail", "calendar")
            .mapNotNull { part -> all.firstOrNull { it.packageName.contains(part) } }
        return (docked + common + all).distinctBy { it.packageName }.take(APPS + 4)
    }

    private fun render(app: AppEntry, size: Int) =
        runCatching { s.renderIcon(s.packageManager.getApplicationIcon(app.packageName), size, app.component) }.getOrNull()

    /** The search bar, as it sits at the top of the app list: the home color with its transparency. */
    private fun searchBar(home: Palette) = LinearLayout(s).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.rounded(s, home.glass, Ui.RADIUS_PILL)
        setPadding(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), 0)
        addView(ImageView(s).apply {
            setImageResource(R.drawable.ic_search)
            imageTintList = android.content.res.ColorStateList.valueOf(home.onWallSecondary)
        }, LinearLayout.LayoutParams(dp(20), dp(20)))
        addView(TextView(s).apply {
            text = "Search apps, contacts and more"
            maxLines = 1
            setTextColor(home.onWallSecondary)
            typeface = WidgetStyle.body
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(Ui.SPACE_M), 0, 0, 0)
        })
    }

    companion object {
        /** The card's height and corners, and the room inside it (dp). */
        const val HEIGHT = 240
        const val RADIUS = 24
        const val PAD = 18
        const val ROW = 58
        const val SEARCH = 44
        const val GAP = 10
        const val ICON = 44
        const val MINI = 20
        /** How many apps are in the row; four more go in the folder. */
        const val APPS = 4
        const val CARD_RADIUS = 20
    }
}

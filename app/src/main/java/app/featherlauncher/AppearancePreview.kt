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
 * The top of Appearance: a card with your wallpaper in it, showing off the colors set below it
 * with Feather's own pieces. The clock on the wallpaper, a calendar card with its weather tile
 * (the home color and the accent), and the search bar. Not a copy of your home screen: a few
 * things, big enough to see. Drawn again with every change.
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
        column.addView(clockRow(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        column.addView(View(s), LinearLayout.LayoutParams(1, 0, 1f))
        column.addView(calendarCard(home), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ROW)))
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

    /** The time and date straight on the wallpaper, in white, as the clock shows them without a card. */
    private fun clockRow() = LinearLayout(s).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.BOTTOM
        val now = java.util.Date()
        addView(WidgetStyle.text(s, 34f, WidgetStyle.display).apply {
            text = android.text.format.DateFormat.format(if (android.text.format.DateFormat.is24HourFormat(s)) "H:mm" else "h:mm", now)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(WidgetStyle.text(s, 14f, WidgetStyle.label).apply {
            text = android.text.format.DateFormat.format("EEE, MMM d", now)
            setPadding(0, 0, 0, dp(4))
        })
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
        const val HEIGHT = 212
        const val RADIUS = 24
        const val PAD = 18
        const val ROW = 58
        const val SEARCH = 48
        const val CARD_RADIUS = 20
    }
}

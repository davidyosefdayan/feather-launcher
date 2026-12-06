package app.featherlauncher

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Color
import kotlin.math.abs

/** The color choices offered in settings. [WALLPAPER] follows the current wallpaper. */
enum class ColorStyle(val label: String, val hue: Float, val saturation: Float) {
    WALLPAPER("Wallpaper", 0f, 0f),
    MIDNIGHT("Midnight", 220f, 0.06f),
    OCEAN("Ocean", 212f, 0.55f),
    FOREST("Forest", 150f, 0.40f),
    PLUM("Plum", 280f, 0.40f),
    EMBER("Ember", 18f, 0.60f),
    ROSE("Rose", 340f, 0.45f),
}

enum class ThemeMode(val label: String) { SYSTEM("Match phone"), LIGHT("Light"), DARK("Dark") }

/**
 * Every color the UI uses, from one hue (the wallpaper's, or a preset). Surfaces
 * are solid and lightly tinted with that hue, in light or dark mode.
 * Text drawn straight on the wallpaper (clock, labels) stays white either way.
 */
class Palette(
    val hue: Float,
    val saturation: Float,
    val dark: Boolean,
    val wallpaperIsLight: Boolean = false,
    /** The wallpaper's own color, for things drawn on the wallpaper; the accent preset doesn't change it. */
    val wallHue: Float = hue,
    val wallSaturation: Float = saturation,
    /** How light the wallpaper is overall. */
    val wallLightness: Float = 0.3f,
    /** Feather's own screens: Feather blue for buttons, switches and ticks, whatever the accent setting is. */
    brand: Brand? = null,
    /** The accent chosen for the home screen (Appearance, Accent color), for Feather's widgets. */
    homeHue: Float = hue,
    homeSaturation: Float = saturation,
    /** How much dark mode dims the wallpaper (0 to 1). The home screen's colors sit on it, so they dim with it. */
    val dim: Float = 0f,
    /** Transparency of the home screen's colors, 0 to 100 (Appearance, Transparency). */
    val transparency: Int = DEFAULT_TRANSPARENCY,
    /** Home color set by hand (0: from the wallpaper). Used as it is, and decides light or dark. */
    val toneColor: Int = 0,
    /** Accent color set by hand (0: from the wallpaper). Used as it is on the home screen. */
    val accentColor: Int = 0,
) {
    /** Everything it's made from: two made from the same are the same colors. */
    private val madeFrom = listOf(hue, saturation, dark, wallpaperIsLight, wallHue, wallSaturation, wallLightness, brand != null, homeHue, homeSaturation, dim, transparency, toneColor, accentColor)

    /** A home screen color under the wallpaper's dimming, as if the dimming lay over both. */
    private fun dimmed(c: Int) = if (dim <= 0f) c else Color.argb(Color.alpha(c),
        (Color.red(c) * (1 - dim)).toInt(), (Color.green(c) * (1 - dim)).toInt(), (Color.blue(c) * (1 - dim)).toInt())

    fun sameAs(other: Palette) = madeFrom == other.madeFrom

    /**
     * The home tone's strength and depth. A quiet wallpaper (most photos) gives a gentle tint of
     * its color, deep and dark, as Smart Launcher does; a light one gives a light tone. The more
     * colorful the wallpaper, the more of its color the tone keeps and the lighter it gets, up to
     * a rich mid tone, so a strong red stays red instead of turning near black.
     */
    private val tone = if (toneColor != 0) rgbToHsl(toneColor) else null
    private val lightWall = tone?.let { it[2] > 0.6f } ?: wallpaperIsLight
    private val colorful = if (lightWall) 0f else ((wallSaturation - 0.3f) / 0.3f).coerceIn(0f, 1f)
    private val wallSat = lerp((wallSaturation * 1.5f).coerceAtMost(0.28f), (wallSaturation * 0.9f).coerceAtMost(0.6f), colorful)
    /** How light the deep surfaces (app list, search, folders) are when the wallpaper isn't light. */
    private val deep = lerp(0.13f, (wallLightness * 0.75f).coerceIn(0.2f, 0.32f), colorful)
    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

    val accent = brand?.accent ?: if (dark) hsl(hue, saturation.coerceIn(0.35f, 0.75f), 0.74f) else hsl(hue, saturation.coerceIn(0.40f, 0.80f), 0.42f)
    val onAccent = brand?.onAccent ?: if (dark) hsl(hue, 0.45f, 0.14f) else Color.WHITE
    /** A soft fill in the accent hue, for selected items. */
    val accentSurface = brand?.soft ?: if (dark) hsl(hue, minOf(saturation, 0.35f), 0.26f) else hsl(hue, minOf(saturation, 0.60f), 0.90f)

    /** Popups, sheets and the app drawer. */
    // Pop-ups sit over apps of every color, so they stay nearly neutral: just a hint of the hue.
    private val tint = saturation.coerceIn(0.03f, 0.08f)
    val surface = if (dark) hsl(hue, tint, 0.15f) else hsl(hue, tint + 0.05f, 0.96f)
    /** A page header with content scrolled under it: a step deeper than the page, as Android's own top bars do. */
    val surfaceScrolled = if (dark) hsl(hue, tint, 0.185f) else hsl(hue, tint + 0.03f, 0.93f)
    /** Buttons, rows and fields inside a surface. */
    val surfaceHigh = if (dark) hsl(hue, tint * 0.9f, 0.22f) else hsl(hue, tint, 0.905f)
    /*
     * The home screen's colors. Two inputs: the home tone (the wallpaper's color) and the accent
     * (homeHue). Everything else is made from them, light or dark by the wallpaper, not by dark
     * mode: dark mode only dims the wallpaper, and these dim with it.
     *
     * - Panel: full screens over the home screen (app list, search, Pages). Deep, nearly solid.
     * - Piece: things on the wallpaper or a panel (dock, tab bar, search bar, widget cards, folder
     *   tiles). One step lighter (darker on a light wallpaper), a little see-through.
     * - Piece high: a step more, for what sits on a piece (a folder in the dock, the filled part
     *   of a widget, a button in a card).
     * - Text and quiet text on all of them; the accent, and text on the accent.
     */
    /** Pieces take the transparency as set; panels half of it, so the app list stays easy to read. */
    private val pieceAlpha = (255 * (1 - transparency.coerceAtMost(MAX_TRANSPARENCY) / 100f)).toInt().coerceIn(0, 255)
    private val panelAlpha = (255 * (1 - transparency.coerceAtMost(MAX_TRANSPARENCY) / 200f)).toInt().coerceIn(0, 255)
    /** The app list's background: the wallpaper's hue, deep and nearly solid, so little shows through. */
    val drawer = dimmed(when {
        tone != null -> hsl(tone[0], tone[1], (tone[2] + if (lightWall) 0.06f else -0.06f).coerceIn(0f, 1f), panelAlpha)
        lightWall -> hsl(wallHue, wallSat * 1.25f, 0.86f, panelAlpha)
        else -> hsl(wallHue, wallSat, deep, panelAlpha)
    })
    val piece = dimmed(when {
        tone != null -> (toneColor and 0xFFFFFF) or (pieceAlpha shl 24)
        lightWall -> hsl(wallHue, wallSat * 1.1f, 0.93f, pieceAlpha)
        else -> hsl(wallHue, wallSat, deep + 0.09f, pieceAlpha)
    })
    val pieceHigh = dimmed(when {
        tone != null -> hsl(tone[0], tone[1], (tone[2] + if (lightWall) -0.09f else 0.09f).coerceIn(0f, 1f), pieceAlpha)
        lightWall -> hsl(wallHue, wallSat * 1.2f, 0.84f, pieceAlpha)
        else -> hsl(wallHue, wallSat * 0.9f, deep + 0.18f, pieceAlpha)
    })
    /** The dock, tab bar and search bar. */
    val glass = piece
    val dock = piece
    /**
     * Folder tiles: a step up from the dock, so they show on it, and the same on a page, so a
     * folder doesn't change color when it's moved into or out of the dock.
     */
    val folderFill = pieceHigh
    val folderPanel = pieceHigh
    /** No line around the dock and tab bar: like the widgets, they're set apart by their color alone. */
    val hairline = 0
    /** Behind Smart Search: the same as the app list. */
    val searchScrim = drawer
    /** Text on the home screen's colors: near white (or near black) with a touch of the hue. */
    val onWall = if (lightWall) hsl(wallHue, 0.20f, 0.12f) else hsl(wallHue, 0.15f, 0.92f)
    val onWallSecondary = (onWall and 0xFFFFFF) or 0xA6000000.toInt()
    /** Background of the app drawer. */
    val scrim = surface
    val stroke = 0

    /* Feather's widgets: the same piece, its text, and the accent for what matters most. */
    private val homeSat = if (homeSaturation < 0.08f) 0f else homeSaturation.coerceIn(0.45f, 0.85f)
    val widgetCard = piece
    val onWidget = onWall
    val onWidgetQuiet = if (lightWall) hsl(wallHue, 0.15f, 0.36f) else hsl(wallHue, 0.12f, 0.74f)
    val widgetAccent = if (accentColor != 0) accentColor or 0xFF000000.toInt()
        else if (lightWall) hsl(homeHue, homeSat, 0.38f) else hsl(homeHue, homeSat, 0.78f)
    val widgetTertiary = if (lightWall) hsl((homeHue + 60f) % 360f, homeSat, 0.40f) else hsl((homeHue + 60f) % 360f, homeSat, 0.76f)
    val widgetAccentFill = pieceHigh
    val onWidgetAccentFill = onWall
    val onWidgetAccent = if (accentColor != 0) { if (Color.luminance(widgetAccent) > 0.4f) 0xFF1B1C1F.toInt() else Color.WHITE }
        else if (lightWall) Color.WHITE else hsl(homeHue, 0.60f, 0.15f)
    /** The home screen's accent, for what stands out on the app list and search (a selected tab, a button). */
    val homeAccent = widgetAccent
    val onHomeAccent = onWidgetAccent

    val text = if (dark) Color.WHITE else 0xFF1B1C1F.toInt()
    val textSecondary = if (dark) 0xB8FFFFFF.toInt() else 0xB31B1C1F.toInt()
    val textTertiary = if (dark) 0x80FFFFFF.toInt() else 0x801B1C1F.toInt()
    val danger = if (dark) 0xFFFF8A80.toInt() else 0xFFC62828.toInt()
    val dangerSurface = if (dark) hsl(4f, 0.40f, 0.22f) else hsl(4f, 0.80f, 0.94f)

    companion object {
        /** The wallpaper's main colors, for offering as accent choices. */
        fun wallpaperColors(context: Context): List<Int> {
            val c = WallpaperManager.getInstance(context).getWallpaperColors(WallpaperManager.FLAG_SYSTEM) ?: return emptyList()
            return listOfNotNull(c.primaryColor, c.secondaryColor, c.tertiaryColor).map { it.toArgb() }
                .filter { rgbToHsl(it)[1] > 0.08f }
        }

        /** [homeColor]: the home tone to use instead of the one set in Appearance (0 follows the wallpaper). */
        fun from(context: Context, style: ColorStyle, mode: ThemeMode, accentColor: Int = 0, homeColor: Int? = null): Palette {
            val dark = when (mode) {
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
                ThemeMode.SYSTEM -> context.resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
            }
            val (seed, wallpaperIsLight) = wallpaper(context)
            val custom = if (accentColor != 0) rgbToHsl(accentColor) else null
            val hue = custom?.get(0) ?: if (style == ColorStyle.WALLPAPER) seed[0] else style.hue
            val saturation = custom?.get(1)?.coerceAtLeast(0.35f) ?: if (style == ColorStyle.WALLPAPER) seed[1] else style.saturation
            val prefs = Prefs(context)
            val tone = (homeColor ?: prefs.homeColor).takeIf { it != 0 }?.let(::rgbToHsl)
            return Palette(hue, saturation, dark, wallpaperIsLight, tone?.get(0) ?: seed[0], tone?.get(1) ?: seed[1], seed[2],
                dim = DarkMode.wallpaperDim(context, prefs), transparency = prefs.transparency,
                toneColor = homeColor ?: prefs.homeColor, accentColor = accentColor)
        }

        /**
         * Feather's own screens (Settings, Wallpaper, Photo Shuffle, App limits): once you're in them
         * you're inside Feather, so they're in Feather's colors, as Smart Launcher's settings are in
         * its own. Light or dark still follows the Theme setting; the accent is Feather blue, from the
         * logo, and the surfaces are a cool gray with a hint of it. Things on the wallpaper keep the
         * wallpaper's colors.
         */
        fun feather(context: Context, mode: ThemeMode, style: ColorStyle = ColorStyle.WALLPAPER, accentColor: Int = 0): Palette {
            val home = from(context, style, mode, accentColor)
            return Palette(BRAND_HUE, 0.06f, home.dark, home.wallpaperIsLight, home.wallHue, home.wallSaturation, home.wallLightness,
                Brand(home.dark), home.hue, home.saturation, home.dim, home.transparency, home.toneColor, home.accentColor)
        }

        const val DEFAULT_TRANSPARENCY = 10
        /** The most the Transparency slider goes to: past it, the dock and widgets get hard to read on a busy wallpaper. */
        const val MAX_TRANSPARENCY = 50

        /** The hue of Feather blue, which Feather's own surfaces are faintly tinted with. */
        private const val BRAND_HUE = 210f

        /**
         * The wallpaper's average color (hue, saturation, lightness) and whether it's light. Asked of
         * Android once, then again only after it says the wallpaper changed: every screen and every
         * return home wants it, and each time Android sends over all of the wallpaper's colors.
         */
        private fun wallpaper(context: Context): Pair<FloatArray, Boolean> {
            known?.let { return it }
            val manager = WallpaperManager.getInstance(context)
            if (!watching) {
                watching = true
                manager.addOnColorsChangedListener({ _, which ->
                    if (which and WallpaperManager.FLAG_SYSTEM != 0) {
                        known = null
                        wallpaperChanged.toList().forEach { it() }
                    }
                }, android.os.Handler(android.os.Looper.getMainLooper()))
            }
            val colors = manager.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
            val seed = colors?.let(::averageColor)?.let(::rgbToHsl)
                ?: floatArrayOf(ColorStyle.OCEAN.hue, ColorStyle.OCEAN.saturation, 0.3f)
            // Android's hint isn't always set (a pale pastel can come without it), so the
            // wallpaper's own average brightness counts too.
            val wallpaperIsLight = colors != null && (hints(colors) and HINT_SUPPORTS_DARK_TEXT != 0 || seed[2] > 0.7f)
            return (seed to wallpaperIsLight).also { known = it }
        }

        @Volatile private var known: Pair<FloatArray, Boolean>? = null
        @Volatile private var watching = false

        /** Run on the main thread when the wallpaper's colors change; [from] gives the new ones by then. */
        val wallpaperChanged = mutableListOf<() -> Unit>()

        /** Same as WallpaperColors.HINT_SUPPORTS_DARK_TEXT, which Android 11 has but keeps private. */
        private const val HINT_SUPPORTS_DARK_TEXT = 1

        /** What Android worked out about the wallpaper; Android 11 only shares it privately. */
        private fun hints(colors: android.app.WallpaperColors): Int =
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) colors.colorHints
            else runCatching { colors.javaClass.getMethod("getColorHints").invoke(colors) as Int }.getOrDefault(0)

        /**
         * The wallpaper's average color. Android works out every color in the wallpaper with how
         * much of it there is, but only shares that list privately; if it can't be read, the
         * three main colors are averaged instead.
         */
        private fun averageColor(colors: android.app.WallpaperColors): Int {
            val all = runCatching {
                @Suppress("UNCHECKED_CAST")
                colors.javaClass.getMethod("getAllColors").invoke(colors) as Map<Int, Int>
            }.getOrNull()?.takeIf { it.isNotEmpty() }
            val weighted = all?.entries?.map { it.key to it.value.toFloat() }
                ?: listOfNotNull(colors.primaryColor, colors.secondaryColor, colors.tertiaryColor)
                    .mapIndexed { i, c -> c.toArgb() to (3 - i).toFloat() }
            var r = 0f; var g = 0f; var b = 0f; var total = 0f
            weighted.forEach { (c, w) ->
                r += Color.red(c) * w; g += Color.green(c) * w; b += Color.blue(c) * w; total += w
            }
            return Color.rgb((r / total).toInt(), (g / total).toInt(), (b / total).toInt())
        }

        fun hsl(h: Float, s: Float, l: Float, alpha: Int = 0xFF): Int {
            val c = (1 - abs(2 * l - 1)) * s
            val x = c * (1 - abs((h / 60f) % 2 - 1))
            val m = l - c / 2
            val (r, g, b) = when {
                h < 60 -> Triple(c, x, 0f)
                h < 120 -> Triple(x, c, 0f)
                h < 180 -> Triple(0f, c, x)
                h < 240 -> Triple(0f, x, c)
                h < 300 -> Triple(x, 0f, c)
                else -> Triple(c, 0f, x)
            }
            return Color.argb(alpha, ((r + m) * 255).toInt(), ((g + m) * 255).toInt(), ((b + m) * 255).toInt())
        }

        fun rgbToHsl(color: Int): FloatArray {
            val r = Color.red(color) / 255f
            val g = Color.green(color) / 255f
            val b = Color.blue(color) / 255f
            val max = maxOf(r, g, b)
            val min = minOf(r, g, b)
            val l = (max + min) / 2
            if (max == min) return floatArrayOf(0f, 0f, l)
            val d = max - min
            val s = if (l > 0.5f) d / (2 - max - min) else d / (max + min)
            val h = when (max) {
                r -> ((g - b) / d + (if (g < b) 6 else 0)) * 60
                g -> ((b - r) / d + 2) * 60
                else -> ((r - g) / d + 4) * 60
            }
            return floatArrayOf(h, s, l)
        }
    }
}

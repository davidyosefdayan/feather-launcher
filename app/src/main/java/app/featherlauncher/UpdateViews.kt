package app.featherlauncher

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * The pieces of the update screens, shared by Settings (an update to install) and the home screen
 * (what's new, once it's installed): the app's icon with a title, the release notes laid out as on
 * GitHub, and the button that turns into the download's progress.
 */
object UpdateViews {
    /** Feather's icon, with a title and a line under it. */
    fun header(a: Activity, p: Palette, title: String, subtitle: CharSequence, subtitleColor: Int = p.textSecondary): View =
        LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(Ui.SPACE_XL), a.dp(Ui.SPACE_L), a.dp(Ui.SPACE_XL), a.dp(Ui.SPACE_L))
            addView(ImageView(a).apply {
                setImageDrawable(a.getDrawable(R.mipmap.ic_launcher))
                clipToOutline = true
                background = Ui.rounded(a, 0, 16)
            }, LinearLayout.LayoutParams(a.dp(56), a.dp(56)))
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(a).apply {
                    text = title
                    style(TextStyle.Title, p.text)
                })
                addView(TextView(a).apply {
                    tag = SUBTITLE
                    text = subtitle
                    style(TextStyle.Secondary, subtitleColor)
                    setPadding(0, a.dp(2), 0, 0)
                })
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = a.dp(Ui.SPACE_L) })
        }

    /** Changes the line under a [header]'s title. */
    fun setSubtitle(header: View, text: CharSequence, color: Int) {
        header.findViewWithTag<TextView>(SUBTITLE)?.apply {
            this.text = text
            setTextColor(color)
        }
    }

    /**
     * Release notes, newest version first: the opening sentence, then New, Changed and Fixed as
     * small labels with their items under them. The compare link at the end is left out: it's for
     * GitHub, not for reading on a phone. With more than one version, each starts with its number.
     */
    fun notes(a: Activity, p: Palette, history: List<Updates.Notes>): View = LinearLayout(a).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(a.dp(Ui.SPACE_XL), 0, a.dp(Ui.SPACE_XL), a.dp(Ui.SPACE_S))
        val several = history.size > 1
        history.forEachIndexed { i, version ->
            if (several) addView(TextView(a).apply {
                text = "Version ${version.version}"
                style(TextStyle.Label, p.text)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setPadding(0, a.dp(if (i == 0) 0 else Ui.SPACE_XL), 0, a.dp(Ui.SPACE_XS))
            })
            val lines = parse(version.text)
            if (lines.isEmpty()) addView(paragraph(a, p, "Fixes and improvements."))
            lines.forEach { line ->
                when (line) {
                    is Line.Heading -> addView(label(a, p, line.text), LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = a.dp(Ui.SPACE_L)
                        bottomMargin = a.dp(Ui.SPACE_XS)
                    })
                    is Line.Item -> addView(item(a, p, line.text))
                    is Line.Text -> addView(paragraph(a, p, line.text))
                }
            }
        }
    }

    /** [notes] in a space of their own that scrolls, at most [maxHeight] tall, fading at the edges. */
    fun scrollingNotes(a: Activity, p: Palette, history: List<Updates.Notes>, maxHeight: Int): ScrollView =
        object : ScrollView(a) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) =
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST))
        }.apply {
            isVerticalScrollBarEnabled = false
            isVerticalFadingEdgeEnabled = true
            setFadingEdgeLength(a.dp(Ui.SPACE_XL))
            // With the keypad, the notes take the highlight only when there's more to scroll to.
            isFocusable = false
            foreground = android.graphics.drawable.InsetDrawable(Ui.focusRing(a, Ui.RADIUS_M), a.dp(Ui.SPACE_S), 0, a.dp(Ui.SPACE_S), 0)
            addView(notes(a, p, history))
            addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
                (v as ScrollView).isFocusable = v.getChildAt(0).height > v.height
            }
        }

    private sealed class Line(val text: String) {
        class Heading(text: String) : Line(text)
        class Item(text: String) : Line(text)
        class Text(text: String) : Line(text)
    }

    private val SECTIONS = setOf("New", "Changed", "Fixed", "Improved", "Removed")

    /** Markdown as written on GitHub, or the plain text versions before 1.8 saved. */
    private fun parse(markdown: String): List<Line> = markdown.lines().mapNotNull { raw ->
        val line = raw.trim()
        val clean = line.replace("**", "").replace("__", "").replace("`", "")
            .replace(Regex("""\[([^\]]+)]\([^)]+\)"""), "$1")
        when {
            clean.isEmpty() -> null
            // The compare link (and the beta's "Changes since" link).
            "/compare/" in clean || clean.startsWith("Full changelog", ignoreCase = true) -> null
            clean.startsWith("#") -> Line.Heading(clean.trimStart('#').trim())
            clean in SECTIONS || clean.removeSuffix(":") in SECTIONS -> Line.Heading(clean.removeSuffix(":"))
            Regex("""^[-*•]\s+""").containsMatchIn(clean) -> Line.Item(clean.replaceFirst(Regex("""^[-*•]\s+"""), ""))
            else -> Line.Text(clean)
        }
    }

    private fun paragraph(a: Activity, p: Palette, text: String) = TextView(a).apply {
        this.text = text
        style(TextStyle.Body, p.text)
        setLineSpacing(0f, 1.2f)
        setPadding(0, 0, 0, a.dp(Ui.SPACE_S))
    }

    /** "New", "Changed", "Fixed": a small label in the accent color. */
    private fun label(a: Activity, p: Palette, text: String) = TextView(a).apply {
        this.text = text
        style(TextStyle.Label, p.accent)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        background = Ui.rounded(a, p.accentSurface, Ui.RADIUS_PILL)
        setPadding(a.dp(10), a.dp(3), a.dp(10), a.dp(4))
    }

    /** One change: a dot, and the text beside it, wrapping under itself rather than under the dot. */
    private fun item(a: Activity, p: Palette, text: String) = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, a.dp(Ui.SPACE_XS), 0, a.dp(Ui.SPACE_XS))
        addView(View(a).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(p.textTertiary)
            }
        }, LinearLayout.LayoutParams(a.dp(6), a.dp(6)).apply {
            topMargin = a.dp(9)
            marginStart = a.dp(2)
            marginEnd = a.dp(Ui.SPACE_M)
        })
        addView(TextView(a).apply {
            this.text = text
            style(TextStyle.Body, p.text)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setLineSpacing(0f, 1.2f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
    }

    /**
     * The sheet's button: a filled Update button, which turns into the download's progress (a bar
     * filling up behind "Downloading… 45%") and then "Installing…", following [Updates.state].
     */
    class Button(private val a: Activity, private val p: Palette, private val label: String, onClick: () -> Unit) :
        FrameLayout(a) {
        private val text = word(p.onAccent)
        /** The part done, in the accent color, with the same words in white over it (cut off where it ends). */
        private val fill = FrameLayout(a).apply {
            setBackgroundColor(p.accent)
            clipChildren = true
        }
        private val fillText = word(p.onAccent)
        private var fraction = 0f

        private fun word(color: Int) = TextView(a).apply {
            gravity = Gravity.CENTER
            style(TextStyle.Label, color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        }

        init {
            clipToOutline = true
            background = Ui.rounded(a, p.accent, Ui.RADIUS_PILL)
            foreground = Ui.pressable(a, Ui.RADIUS_PILL)
            isFocusable = true
            addView(text, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            fill.addView(fillText, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(fill, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
            setOnClickListener { if (!Updates.get(a).busy) onClick() }
            show(Updates.get(a).state)
        }

        fun show(state: Updates.State) {
            when (state) {
                is Updates.State.Downloading -> progress("Downloading… ${state.percent}%", state.percent / 100f)
                Updates.State.Installing -> progress("Installing…", 1f)
                is Updates.State.Failed -> idle("Try again")
                Updates.State.Idle -> idle(label)
            }
            contentDescription = text.text
        }

        private fun idle(label: String) {
            background = Ui.rounded(a, p.accent, Ui.RADIUS_PILL)
            fill.visibility = View.GONE
            fraction = 0f
            text.text = label
            text.setTextColor(p.onAccent)
        }

        /** The bar fills a soft track from the left. */
        private fun progress(label: String, of: Float) {
            background = Ui.rounded(a, p.accentSurface, Ui.RADIUS_PILL)
            fill.visibility = View.VISIBLE
            text.text = label
            text.setTextColor(p.accent)
            fillText.text = label
            val from = fraction
            fraction = of
            if (width == 0) post { layoutFill(of) } else animateFill(from, of)
        }

        private fun animateFill(from: Float, to: Float) {
            android.animation.ValueAnimator.ofFloat(from, to).apply {
                duration = 200
                addUpdateListener { layoutFill(it.animatedValue as Float) }
            }.start()
        }

        private fun layoutFill(of: Float) {
            fill.layoutParams = fill.layoutParams.apply { width = (this@Button.width * of.coerceIn(0f, 1f)).toInt() }
            fillText.layoutParams = fillText.layoutParams.apply { width = this@Button.width }
        }
    }

    /** A line with a small icon: a hint before a step, or why something didn't work. */
    fun hint(a: Activity, p: Palette, icon: Int, text: CharSequence, color: Int = p.textSecondary): View = LinearLayout(a).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(a.dp(Ui.SPACE_XL), a.dp(Ui.SPACE_S), a.dp(Ui.SPACE_XL), a.dp(Ui.SPACE_S))
        addView(ImageView(a).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(color)
        }, LinearLayout.LayoutParams(a.dp(18), a.dp(18)).apply { topMargin = a.dp(1) })
        addView(TextView(a).apply {
            tag = HINT
            this.text = text
            style(TextStyle.Secondary, color)
            setLineSpacing(0f, 1.15f)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = a.dp(Ui.SPACE_M) })
    }

    /** Megabytes, as phones show download sizes: "0.8 MB", "12 MB". */
    fun size(bytes: Long): String {
        val mb = bytes / 1_000_000.0
        return if (mb < 10) "%.1f MB".format(mb) else "%.0f MB".format(mb)
    }

    /**
     * The home screen's sheet, once, the first time a new version opens: it worked, and what's
     * new in it.
     */
    fun showWhatsNew(a: Activity, p: Palette, overlays: Overlays, release: Updates.Release) {
        val column = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, a.dp(Ui.SPACE_L))
        }
        column.addView(header(a, p, "Feather Launcher updated", "You now have version ${release.version}"))
        column.addView(sectionTitle(a, p, "What's new"))
        val notes = scrollingNotes(a, p, release.history, a.resources.displayMetrics.heightPixels * 50 / 100)
        column.addView(notes)
        val close = Components.pillButton(a, "Close", p.accent, p.onAccent) { overlays.dismiss() }.apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        }
        column.addView(close, buttonParams(a))
        overlays.showSheet(null, column, scrollable = notes)
        column.post { close.requestFocus() }
    }

    fun sectionTitle(a: Activity, p: Palette, text: String) = TextView(a).apply {
        this.text = text
        style(TextStyle.Section, p.textSecondary)
        setPadding(a.dp(Ui.SPACE_XL), 0, a.dp(Ui.SPACE_XL), a.dp(Ui.SPACE_M))
    }

    fun buttonParams(a: Activity) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, a.dp(52)).apply {
        setMargins(a.dp(Ui.SPACE_XL), a.dp(Ui.SPACE_M), a.dp(Ui.SPACE_XL), 0)
    }

    private const val SUBTITLE = "subtitle"
    const val HINT = "hint"
}

private fun Activity.dp(value: Number) = Ui.dp(this, value)

package app.featherlauncher

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** The shared pieces sheets and the settings page are built from, so they all look the same. */
object Components {
    /** Heading over a group of controls, in line with the controls' outer edge. */
    fun sectionLabel(ctx: Context, p: Palette, text: String) = TextView(ctx).apply {
        this.text = text
        style(TextStyle.Section, p.textSecondary)
        setPadding(dp(ctx, Ui.SPACE_XL), dp(ctx, Ui.SPACE_L + 4), dp(ctx, Ui.SPACE_XL), dp(ctx, Ui.SPACE_S))
    }

    /** A row of pill buttons, one selected. */
    fun segmented(ctx: Context, p: Palette, options: List<String>, selected: Int, onPick: (Int) -> Unit): View =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            // Buttons have 4dp side margins; this puts their outer edges in line with the headings.
            setPadding(dp(ctx, Ui.SPACE_XL - 4), 0, dp(ctx, Ui.SPACE_XL - 4), 0)
            options.forEachIndexed { i, label ->
                addView(TextView(ctx).apply {
                    text = label
                    gravity = Gravity.CENTER
                    style(TextStyle.Label, if (i == selected) p.onAccent else p.text)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    background = Ui.rounded(ctx, if (i == selected) p.accent else p.surfaceHigh, Ui.RADIUS_PILL)
                    foreground = Ui.pressable(ctx, Ui.RADIUS_PILL)
                    isFocusable = true
                    setOnClickListener { onPick(i) }
                }, LinearLayout.LayoutParams(0, dp(ctx, 42), 1f).apply { setMargins(dp(ctx, 4), 0, dp(ctx, 4), 0) })
            }
        }

    /** A sideways-scrolling row of [tiles]; tile edges line up with the headings. */
    fun tileRow(ctx: Context, tiles: List<View>): View = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        clipToPadding = false
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(ctx, Ui.SPACE_XL), 0, dp(ctx, Ui.SPACE_XL), 0)
            tiles.forEach(::addView)
        })
    }

    /** A selectable tile with a picture on top and a caption under it. */
    fun tile(ctx: Context, p: Palette, label: String, selected: Boolean, picture: View, onClick: () -> Unit): View =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(ctx, Ui.SPACE_S), dp(ctx, Ui.SPACE_S), dp(ctx, Ui.SPACE_S), dp(ctx, Ui.SPACE_S))
            background = if (selected) Ui.rounded(ctx, p.accentSurface, Ui.RADIUS_M) else null
            foreground = Ui.pressable(ctx, Ui.RADIUS_M)
            isFocusable = true
            addView(picture, LinearLayout.LayoutParams(dp(ctx, 44), dp(ctx, 44)))
            addView(TextView(ctx).apply {
                text = label
                style(TextStyle.Caption, if (selected) p.text else p.textSecondary)
                setPadding(0, dp(ctx, Ui.SPACE_S), 0, 0)
            })
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 76), ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(ctx, 4) }
            setOnClickListener { onClick() }
        }

    fun swatch(ctx: Context, color: Int): View = View(ctx).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
    }

    /** Rows grouped in one rounded block, like the menus. */
    fun group(ctx: Context, p: Palette, rows: List<View>): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.rounded(ctx, p.surfaceHigh, GROUP_RADIUS)
        clipToOutline = true
        rows.forEach { row ->
            // A row's highlight (touch and keypad) sits inside the group with its own rounded
            // corners, the group's minus the gap, instead of being cut square by the group's edge.
            if (row.background is android.graphics.drawable.LayerDrawable) {
                // A background with insets would replace the row's padding, so it's kept.
                val (l, t, r, b) = listOf(row.paddingLeft, row.paddingTop, row.paddingRight, row.paddingBottom)
                row.background = android.graphics.drawable.InsetDrawable(
                    Ui.pressable(ctx, GROUP_RADIUS - ROW_INSET), dp(ctx, ROW_INSET))
                row.setPadding(l, t, r, b)
            }
            addView(row)
        }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            setMargins(dp(ctx, Ui.SPACE_L), 0, dp(ctx, Ui.SPACE_L), 0)
        }
    }

    /**
     * A tappable row: icon, label, and optionally a [value] and a chevron on the right.
     * [inset] is the side padding: smaller inside a [group], whose own margin adds the rest.
     */
    fun row(
        ctx: Context,
        p: Palette,
        icon: Int,
        label: String,
        value: String? = null,
        color: Int = p.text,
        chevron: Boolean = false,
        inset: Int = Ui.SPACE_XL,
        /** Shown before the value: a color dot or a shape. */
        trailing: View? = null,
        /** A second line under the label, for values too long to sit on the right. */
        subtitle: String? = null,
        /** The icon's own color, as on Settings' main page, where each row's icon has one. */
        iconColor: Int? = null,
        onClick: () -> Unit,
    ): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(ctx, ROW_HEIGHT)
        setPadding(dp(ctx, inset), 0, dp(ctx, inset - if (chevron) 4 else 0), 0)
        background = Ui.pressable(ctx, 0)
        isFocusable = true
        // 0: no icon, for rows on a page about one thing, where icons would all look alike.
        if (icon != 0) addView(ImageView(ctx).apply {
            setImageResource(icon)
            imageTintList = ColorStateList.valueOf(iconColor ?: if (color == p.text) p.textSecondary else color)
        }, LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22)))
        addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(ctx, Ui.SPACE_M), 0, dp(ctx, Ui.SPACE_M))
            addView(TextView(ctx).apply {
                text = label
                style(TextStyle.Body, color)
            })
            if (subtitle != null) addView(TextView(ctx).apply {
                text = subtitle
                style(TextStyle.Secondary, p.textSecondary)
                maxLines = 2
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, dp(ctx, Ui.SPACE_XS), 0, 0)
            })
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (icon != 0) marginStart = dp(ctx, Ui.SPACE_L) })
        if (trailing != null) {
            addView(trailing, LinearLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18)).apply { marginEnd = dp(ctx, Ui.SPACE_S) })
        }
        if (value != null) {
            addView(TextView(ctx).apply {
                text = value
                style(TextStyle.Secondary, p.textSecondary)
                maxLines = 1
                setPadding(dp(ctx, Ui.SPACE_S), 0, 0, 0)
            })
        }
        if (chevron) {
            addView(ImageView(ctx).apply {
                setImageResource(R.drawable.ic_chevron_right)
                imageTintList = ColorStateList.valueOf(p.textTertiary)
            }, LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22)).apply { marginStart = dp(ctx, 4) })
        }
        setOnClickListener { onClick() }
    }

    /** A row with an on/off switch; tapping anywhere on the row flips it. */
    fun toggleRow(ctx: Context, p: Palette, icon: Int, label: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val switch = FeatherSwitch(ctx, p, checked)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, ROW_HEIGHT)
            setPadding(dp(ctx, Ui.SPACE_L), 0, dp(ctx, Ui.SPACE_M), 0)
            background = Ui.pressable(ctx, 0)
            isFocusable = true
            if (icon != 0) addView(ImageView(ctx).apply {
                setImageResource(icon)
                imageTintList = ColorStateList.valueOf(p.textSecondary)
            }, LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22)))
            addView(TextView(ctx).apply {
                text = label
                style(TextStyle.Body, p.text)
                setPadding(0, dp(ctx, Ui.SPACE_M), 0, dp(ctx, Ui.SPACE_M))
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (icon != 0) marginStart = dp(ctx, Ui.SPACE_L) })
            addView(switch, LinearLayout.LayoutParams(dp(ctx, FeatherSwitch.WIDTH), dp(ctx, FeatherSwitch.HEIGHT)).apply { marginStart = dp(ctx, Ui.SPACE_M) })
            setOnClickListener {
                switch.checked = !switch.checked
                onChange(switch.checked)
            }
        }
    }

    /** An app with an action on the right, for lists like hidden apps. */
    fun appRow(ctx: Context, p: Palette, icon: Bitmap?, label: String, action: String, onClick: () -> Unit): View =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(ctx, ROW_HEIGHT + 4)
            setPadding(dp(ctx, Ui.SPACE_XL), 0, dp(ctx, Ui.SPACE_XL), 0)
            background = Ui.pressable(ctx, 0)
            isFocusable = true
            addView(ImageView(ctx).apply { setImageBitmap(icon) }, LinearLayout.LayoutParams(dp(ctx, 36), dp(ctx, 36)))
            addView(TextView(ctx).apply {
                text = label
                style(TextStyle.Body, p.text)
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = dp(ctx, Ui.SPACE_L) })
            addView(TextView(ctx).apply {
                text = action
                style(TextStyle.Label, p.accent)
            })
            setOnClickListener { onClick() }
        }

    /**
     * The top bar of every full screen, so they all work the same way (see CONTRIBUTING.md):
     * Back, or Close for a screen that's dismissed, at the top left, then the title, then the
     * screen's one main action at the top right, made with [actionButton]. It reaches up behind
     * the status bar by [top].
     */
    fun topBar(
        ctx: Context,
        p: Palette,
        top: Int,
        title: String,
        close: Boolean = false,
        color: Int = p.text,
        action: View? = null,
        /**
         * A first page, like the main Settings page: Feather's quill in place of Back, as Smart
         * Launcher shows its logo there. Android's own Back still leaves.
         */
        logo: Boolean = false,
        onNav: () -> Unit,
    ) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(ctx, 64) + top
        setPadding(dp(ctx, Ui.SPACE_S), top, dp(ctx, Ui.SPACE_L), 0)
        if (logo) addView(ImageView(ctx).apply {
            setImageResource(R.drawable.ic_quill)
            imageTintList = ColorStateList.valueOf(p.accent)
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(ctx, 10), dp(ctx, 10), dp(ctx, 10), dp(ctx, 10))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, LinearLayout.LayoutParams(dp(ctx, 48), dp(ctx, 48)))
        else addView(ImageView(ctx).apply {
            setImageResource(if (close) R.drawable.ic_close else R.drawable.ic_arrow_back)
            imageTintList = ColorStateList.valueOf(color)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = if (color == p.text) Ui.pressable(ctx, Ui.RADIUS_PILL) else Ui.pressable(ctx, Ui.RADIUS_PILL, focusColor = color)
            isFocusable = true
            contentDescription = if (close) "Close" else "Back"
            setOnClickListener { onNav() }
        }, LinearLayout.LayoutParams(dp(ctx, 48), dp(ctx, 48)))
        addView(TextView(ctx).apply {
            text = title
            style(TextStyle.Title, color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            if (color != p.text) setShadowLayer(dp(ctx, 4).toFloat(), 0f, 0f, 0x88000000.toInt())
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(ctx, Ui.SPACE_S)
            marginEnd = dp(ctx, Ui.SPACE_S)
        })
        if (action != null) addView(action, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(ctx, 44)))
    }

    /** The main action at the top right of a [topBar]: filled, named after what it does. */
    fun actionButton(ctx: Context, p: Palette, text: String, danger: Boolean = false, onClick: () -> Unit) =
        pillButton(ctx, text, if (danger) p.danger else p.accent, p.onAccent, onClick).apply {
            // Room to spare: at some screen densities the text draws a little wider than it measures.
            minWidth = dp(ctx, 80)
            setPadding(dp(ctx, Ui.SPACE_L + 4), 0, dp(ctx, Ui.SPACE_L + 6), 0)
        }

    fun pillButton(ctx: Context, text: String, fill: Int, color: Int, onClick: () -> Unit) = TextView(ctx).apply {
        this.text = text
        gravity = Gravity.CENTER
        style(TextStyle.Label, color)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setPadding(dp(ctx, Ui.SPACE_L + 4), 0, dp(ctx, Ui.SPACE_L + 4), 0)
        background = Ui.rounded(ctx, fill, Ui.RADIUS_PILL)
        foreground = Ui.pressable(ctx, Ui.RADIUS_PILL)
        isFocusable = true
        setOnClickListener { onClick() }
    }

    /**
     * A sheet listing [options] with a check next to the current one; picking one closes it.
     * Each option can have a small preview on the left (a color dot, a shape).
     */
    fun choiceSheet(
        ctx: Context,
        p: Palette,
        overlays: Overlays,
        title: String,
        options: List<Pair<String, View?>>,
        selected: Int,
        footer: View? = null,
        /** How big each option's picture is (dp): small for a dot or a shape, bigger for a drawing. */
        previewSize: Int = 22,
        onPick: (Int) -> Unit,
    ) {
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(ctx, Ui.SPACE_M))
        }
        options.forEachIndexed { i, (label, preview) ->
            column.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(ctx, maxOf(ROW_HEIGHT, previewSize + Ui.SPACE_M * 2))
                setPadding(dp(ctx, Ui.SPACE_XL), 0, dp(ctx, Ui.SPACE_XL), 0)
                background = Ui.pressable(ctx, 0)
                isFocusable = true
                if (preview != null) {
                    // A drawing of the screen is as wide as the phone's shape makes it.
                    val width = if (preview is OptionPicture) ViewGroup.LayoutParams.WRAP_CONTENT else dp(ctx, previewSize)
                    addView(preview, LinearLayout.LayoutParams(width, dp(ctx, previewSize)).apply { marginEnd = dp(ctx, Ui.SPACE_L) })
                }
                addView(TextView(ctx).apply {
                    text = label
                    style(TextStyle.Body, p.text)
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(ImageView(ctx).apply {
                    setImageResource(R.drawable.ic_check)
                    imageTintList = ColorStateList.valueOf(p.accent)
                    visibility = if (i == selected) View.VISIBLE else View.INVISIBLE
                }, LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22)))
                setOnClickListener {
                    overlays.dismiss()
                    onPick(i)
                }
            })
        }
        footer?.let(column::addView)
        val scroll = android.widget.ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(column)
        }
        overlays.showSheet(title, scroll, scrollable = scroll)
        // Long lists (times of day) open at the current choice, a little below the top.
        if (selected > 0) scroll.post {
            column.getChildAt(selected)?.let { scroll.scrollTo(0, (it.top - 2 * it.height).coerceAtLeast(0)) }
        }
    }

    /**
     * A sheet of [options] that can each be checked or not; changes apply as they're tapped,
     * and [onClosed] runs when the sheet goes away.
     */
    fun multiChoiceSheet(
        ctx: Context,
        p: Palette,
        overlays: Overlays,
        title: String,
        options: List<Pair<String, View?>>,
        selected: Set<Int>,
        fill: Boolean = false,
        onToggle: (index: Int, checked: Boolean) -> Unit,
        onClosed: () -> Unit,
    ) {
        val checked = selected.toMutableSet()
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(ctx, Ui.SPACE_M))
        }
        fun addRow(i: Int) {
            val (label, preview) = options[i]
            val box = checkBox(ctx, p, i in checked)
            column.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(ctx, ROW_HEIGHT)
                setPadding(dp(ctx, Ui.SPACE_XL), 0, dp(ctx, Ui.SPACE_XL), 0)
                background = Ui.pressable(ctx, 0)
                isFocusable = true
                if (preview != null) {
                    addView(preview, LinearLayout.LayoutParams(dp(ctx, 30), dp(ctx, 30)).apply { marginEnd = dp(ctx, Ui.SPACE_L) })
                }
                addView(TextView(ctx).apply {
                    text = label
                    style(TextStyle.Body, p.text)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(box, LinearLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22)))
                setOnClickListener {
                    val now = i !in checked
                    if (now) checked += i else checked -= i
                    box.isSelected = now
                    onToggle(i, now)
                }
            })
        }
        // A long list (every app) opens with the rows that show, and the rest follow a few at a
        // time just after, rather than all being made before the sheet can open.
        options.indices.take(ROWS_FIRST).forEach(::addRow)
        fun addMore(from: Int) {
            if (from >= options.size) return
            column.post {
                (from until minOf(from + ROWS_FIRST, options.size)).forEach(::addRow)
                addMore(from + ROWS_FIRST)
            }
        }
        addMore(ROWS_FIRST)
        val scroll = android.widget.ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(column)
        }
        overlays.showSheet(title, scroll, scrollable = scroll, fill = fill, onClosed = onClosed)
    }

    /** A rounded check box: an outline when off, filled with the accent and a check when on. */
    fun checkBox(ctx: Context, p: Palette, on: Boolean) = ImageView(ctx).apply {
        val off = Ui.rounded(ctx, 0, 6).apply { setStroke(dp(ctx, 2), p.textTertiary) }
        val onBg = Ui.rounded(ctx, p.accent, 6)
        background = android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected), onBg)
            addState(intArrayOf(), off)
        }
        setImageDrawable(android.graphics.drawable.StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_selected), ctx.getDrawable(R.drawable.ic_check)!!.mutate().apply { setTint(p.onAccent) })
            addState(intArrayOf(), android.graphics.drawable.ColorDrawable(0))
        })
        val inset = dp(ctx, 3)
        setPadding(inset, inset, inset, inset)
        isSelected = on
        isDuplicateParentStateEnabled = false
    }

    /**
     * A sheet with hour and minute wheels (and AM/PM on a 12 hour phone) and a Done button.
     * [minutes] and the result are minutes after midnight.
     */
    fun timeSheet(ctx: Context, p: Palette, overlays: Overlays, title: String, minutes: Int, onDone: (Int) -> Unit) {
        val h24 = android.text.format.DateFormat.is24HourFormat(ctx)
        val hour = minutes / 60
        val hours = if (h24) WheelPicker(ctx, (0..23).map { "%02d".format(it) }, hour, true, p.text, p.accent)
            else WheelPicker(ctx, (1..12).map { it.toString() }, (hour + 11) % 12, true, p.text, p.accent)
        val mins = WheelPicker(ctx, (0..59).map { "%02d".format(it) }, minutes % 60, true, p.text, p.accent)
        val half = if (h24) null else WheelPicker(ctx, listOf("AM", "PM"), hour / 12, false, p.text, p.accent)
        val wheels = android.widget.FrameLayout(ctx).apply {
            // The band behind the middle row marks what's picked.
            addView(View(ctx).apply { background = Ui.rounded(ctx, p.surfaceHigh, Ui.RADIUS_M) },
                android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, WheelPicker.ROW_HEIGHT), Gravity.CENTER_VERTICAL))
            addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                addView(hours, LinearLayout.LayoutParams(dp(ctx, 72), ViewGroup.LayoutParams.WRAP_CONTENT))
                addView(TextView(ctx).apply {
                    text = ":"
                    style(TextStyle.Title, p.text)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                })
                addView(mins, LinearLayout.LayoutParams(dp(ctx, 72), ViewGroup.LayoutParams.WRAP_CONTENT))
                if (half != null) addView(half, LinearLayout.LayoutParams(dp(ctx, 72), ViewGroup.LayoutParams.WRAP_CONTENT))
            }, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(ctx, Ui.SPACE_XL), 0, dp(ctx, Ui.SPACE_XL), dp(ctx, Ui.SPACE_L))
            addView(wheels)
            addView(pillButton(ctx, "Done", p.accent, p.onAccent) {
                // On a 12 hour wheel, row 0 is "1" and row 11 is "12".
                val hourOfDay = if (half == null) hours.value else (hours.value + 1) % 12 + 12 * half.value
                overlays.dismiss()
                onDone(hourOfDay * 60 + mins.value)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 48)).apply { topMargin = dp(ctx, Ui.SPACE_L) })
        }
        overlays.showSheet(title, column)
        hours.requestFocus()
    }

    /**
     * The days of the week as a row of round buttons, filled when chosen; tapping flips one.
     * [days] uses [java.util.Calendar] day numbers.
     */
    fun dayPicker(ctx: Context, p: Palette, days: Set<Int>, onChange: (Set<Int>) -> Unit): View {
        val chosen = days.toMutableSet()
        val letters = java.text.DateFormatSymbols.getInstance().weekdays
        val first = java.util.Calendar.getInstance().firstDayOfWeek
        val order = (0 until 7).map { (first - 1 + it) % 7 + 1 }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(ctx, Ui.SPACE_M), dp(ctx, Ui.SPACE_M), dp(ctx, Ui.SPACE_M), dp(ctx, Ui.SPACE_M))
            order.forEach { day ->
                val cell = android.widget.FrameLayout(ctx)
                addView(cell, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                cell.addView(TextView(ctx).apply {
                    text = letters[day].take(1)
                    gravity = Gravity.CENTER
                    contentDescription = letters[day]
                    isFocusable = true
                    fun paint() {
                        val on = day in chosen
                        style(TextStyle.Label, if (on) p.onAccent else p.textSecondary)
                        background = Ui.rounded(ctx, if (on) p.accent else p.surface, Ui.RADIUS_PILL)
                        foreground = Ui.pressable(ctx, Ui.RADIUS_PILL)
                    }
                    paint()
                    setOnClickListener {
                        if (day in chosen) chosen -= day else chosen += day
                        paint()
                        onChange(chosen.toSet())
                    }
                }, android.widget.FrameLayout.LayoutParams(dp(ctx, 38), dp(ctx, 38), Gravity.CENTER))
            }
        }
    }

    /** Small explanatory text under a group, in line with the group's rows. */
    fun footnote(ctx: Context, p: Palette, text: CharSequence) = TextView(ctx).apply {
        this.text = text
        style(TextStyle.Secondary, p.textTertiary)
        setLineSpacing(0f, 1.2f)
        // Group margin plus row inset, so the text starts where the row icons do.
        setPadding(dp(ctx, 2 * Ui.SPACE_L), dp(ctx, Ui.SPACE_S), dp(ctx, 2 * Ui.SPACE_L), 0)
    }

    /** Feather Launcher's logo (the quill writing the name), heightDp tall, in the colors for light or dark. */
    fun logo(ctx: Context, p: Palette, heightDp: Int) = FeatherLogoView(ctx, p.dark, heightDp).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    fun dot(ctx: Context, color: Int): View = View(ctx).apply {
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(color)
        }
    }

    /** The outline of an icon shape, as a plain filled glyph (no app icon inside). */
    fun shapeGlyph(ctx: Context, shape: IconShape, color: Int): View = object : View(ctx) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
        override fun onDraw(canvas: android.graphics.Canvas) {
            val size = minOf(width, height).toFloat()
            canvas.save()
            canvas.translate((width - size) / 2, (height - size) / 2)
            canvas.drawPath(shape.path(size), paint)
            canvas.restore()
        }
    }

    /** A bar of every hue; dragging along it picks a color, shown in [preview]. */
    fun hueSlider(ctx: Context, initial: Int, onChange: (Int) -> Unit): View = object : View(ctx) {
        private val hsv = FloatArray(3).also { android.graphics.Color.colorToHSV(initial, it) }
        private var hue = hsv[0]
        private val bar = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val knob = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        private val ring = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = dp(ctx, 3).toFloat()
            color = android.graphics.Color.WHITE
        }
        private fun colorAt(h: Float) = android.graphics.Color.HSVToColor(floatArrayOf(h, 0.6f, 0.9f))

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            bar.shader = android.graphics.LinearGradient(0f, 0f, w.toFloat(), 0f,
                IntArray(13) { colorAt(it * 30f) }, null, android.graphics.Shader.TileMode.CLAMP)
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            val r = height / 2f
            val track = dp(ctx, 12).toFloat()
            canvas.drawRoundRect(r, r - track / 2, width - r, r + track / 2, track / 2, track / 2, bar)
            val x = r + (width - 2 * r) * hue / 360f
            knob.color = colorAt(hue)
            canvas.drawCircle(x, r, r - dp(ctx, 3), knob)
            canvas.drawCircle(x, r, r - dp(ctx, 3), ring)
        }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
            parent.requestDisallowInterceptTouchEvent(true)
            val r = height / 2f
            hue = ((event.x - r) / (width - 2 * r) * 360f).coerceIn(0f, 359f)
            invalidate()
            if (event.actionMasked == android.view.MotionEvent.ACTION_UP) onChange(colorAt(hue))
            return true
        }
    }

    private fun dp(ctx: Context, value: Int) = Ui.dp(ctx, value)

    const val GROUP_RADIUS = 18
    /** Gap between a group's edge and a row's highlight. */
    private const val ROW_INSET = 4
    const val ROW_HEIGHT = 54
    /** How many rows of a long checklist are made before it opens, and how many at a time after. */
    private const val ROWS_FIRST = 20
}

/**
 * A small drawing of a choice, for options a word can't show: a phone in light or dark, the app
 * list with categories or all apps, apps in a grid or a list. Drawn in the phone's own shape,
 * on one set of measurements (an edge margin, an icon size and the gap between icons) so every
 * line and icon lines up.
 */
@android.annotation.SuppressLint("ViewConstructor")
class OptionPicture(context: Context, private val kind: Kind, private val p: Palette) : View(context) {
    enum class Kind { THEME_PHONE, THEME_LIGHT, THEME_DARK, CATEGORIES, ALL_APPS, GRID, LIST }

    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    private val r = android.graphics.RectF()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    /** The phone's width over its height. */
    private val shape = resources.displayMetrics.let { minOf(it.widthPixels, it.heightPixels).toFloat() / maxOf(it.widthPixels, it.heightPixels) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(widthMeasureSpec) else Math.round(h * shape)
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: android.graphics.Canvas) {
        // The phone, in its own shape, as tall as the picture.
        val h = height.toFloat()
        val w = minOf(width.toFloat(), h * shape)
        val x0 = (width - w) / 2
        val corner = w * 0.2f

        // One grid for everything inside: the edge margin, three icons across and their gap.
        val margin = w * 0.13f
        val inner = w - 2 * margin
        val icon = inner / (3 + 2 * GAP)
        val gap = icon * GAP
        val left = x0 + margin

        val dark = kind == Kind.THEME_DARK
        val screen = when (kind) {
            Kind.THEME_LIGHT, Kind.THEME_PHONE -> LIGHT
            Kind.THEME_DARK -> DARK
            else -> p.surface
        }
        val textColor = if (dark) 0xFFFFFFFF.toInt() else if (kind == Kind.THEME_LIGHT || kind == Kind.THEME_PHONE) 0xFF1B1C1F.toInt() else p.text
        val ink = (textColor and 0xFFFFFF) or 0x47000000
        val strong = (textColor and 0xFFFFFF) or 0xD9000000.toInt()

        r.set(x0, 0f, x0 + w, h)
        paint.style = android.graphics.Paint.Style.FILL
        paint.color = screen
        canvas.drawRoundRect(r, corner, corner, paint)
        if (kind == Kind.THEME_PHONE) {
            // Light on the left, dark on the right: it follows the phone.
            canvas.save()
            canvas.clipRect(x0 + w / 2, 0f, x0 + w, h)
            paint.color = DARK
            canvas.drawRoundRect(r, corner, corner, paint)
            canvas.restore()
        }

        // The page's title, then what's under it, all from the same left edge.
        val titleH = icon * 0.42f
        var y = margin * 1.3f
        fun bar(x: Float, top: Float, width: Float, height: Float, color: Int) {
            paint.color = color
            r.set(x, top, x + width, top + height)
            canvas.drawRoundRect(r, height / 2, height / 2, paint)
        }
        fun icons(top: Float, rows: Int, count: Int = rows * 3): Float {
            for (i in 0 until count) {
                val col = i % 3
                val row = i / 3
                paint.color = ink
                r.set(left + col * (icon + gap), top + row * (icon + gap), left + col * (icon + gap) + icon, top + row * (icon + gap) + icon)
                canvas.drawRoundRect(r, icon * 0.3f, icon * 0.3f, paint)
            }
            return top + rows * (icon + gap) - gap
        }

        when (kind) {
            Kind.THEME_PHONE, Kind.THEME_LIGHT, Kind.THEME_DARK -> {
                // A settings page: its title, then rows in two rounded groups. Match phone is
                // the light page with its right half dark.
                fun page(darkPage: Boolean) {
                    val text = if (darkPage) 0xFFFFFFFF.toInt() else 0xFF1B1C1F.toInt()
                    val lines = (text and 0xFFFFFF) or 0x47000000
                    val group = if (darkPage) 0xFF3A3B3F.toInt() else 0xFFE4E2DF.toInt()
                    paint.color = if (darkPage) DARK else LIGHT
                    r.set(x0, 0f, x0 + w, h)
                    canvas.drawRoundRect(r, corner, corner, paint)
                    var top = margin * 1.3f
                    bar(left, top, inner * 0.6f, titleH, lines)
                    top += titleH + gap * 1.4f
                    val lineH = icon * 0.26f
                    val rowH = icon * 0.78f
                    for (rows in listOf(3, 2)) {
                        paint.color = group
                        r.set(left - margin * 0.35f, top, left + inner + margin * 0.35f, top + rows * rowH + gap)
                        canvas.drawRoundRect(r, icon * 0.35f, icon * 0.35f, paint)
                        for (i in 0 until rows) {
                            val cy = top + gap / 2 + i * rowH + rowH / 2
                            bar(left, cy - lineH / 2, inner * if (i == rows - 1) 0.5f else 0.78f, lineH, lines)
                        }
                        top += rows * rowH + gap + gap * 1.2f
                    }
                }
                page(dark)
                if (kind == Kind.THEME_PHONE) {
                    canvas.save()
                    canvas.clipRect(x0 + w / 2, 0f, x0 + w, h)
                    page(true)
                    canvas.restore()
                }
            }
            Kind.CATEGORIES -> {
                bar(left, y, inner * 0.6f, titleH, ink)
                y += titleH + gap * 1.4f
                icons(y, rows = 2, count = 5)
                // The categories as round tabs in a bar along the bottom, the open one filled.
                val barH = icon * 0.95f
                val barTop = h - margin - barH
                bar(left - margin * 0.35f, barTop, inner + margin * 0.7f, barH, (textColor and 0xFFFFFF) or 0x1A000000)
                val dot = barH * 0.22f
                val firstX = left - margin * 0.35f + barH / 2
                val step = (inner + margin * 0.7f - barH) / 3
                for (i in 0 until 4) {
                    paint.color = if (i == 0) strong else ink
                    canvas.drawCircle(firstX + i * step, barTop + barH / 2, dot, paint)
                }
            }
            Kind.ALL_APPS -> {
                bar(left, y, inner * 0.6f, titleH, ink)
                y += titleH + gap * 1.4f
                // Filter chips, All picked.
                val chipH = icon * 0.5f
                bar(left, y, icon, chipH, strong)
                bar(left + icon + gap, y, inner - icon - gap, chipH, ink)
                y += chipH + gap * 1.4f
                icons(y, rows = 4)
            }
            Kind.GRID -> {
                bar(left, y, inner * 0.6f, titleH, ink)
                y += titleH + gap * 1.4f
                icons(y, rows = 4)
            }
            Kind.LIST -> {
                bar(left, y, inner * 0.6f, titleH, ink)
                y += titleH + gap * 1.4f
                val small = icon * 0.62f
                for (i in 0 until 5) {
                    paint.color = ink
                    r.set(left, y, left + small, y + small)
                    canvas.drawRoundRect(r, small * 0.3f, small * 0.3f, paint)
                    val lineH = small * 0.4f
                    bar(left + small + gap, y + (small - lineH) / 2, inner * if (i % 2 == 0) 0.6f else 0.45f, lineH, ink)
                    y += small + gap
                }
            }
        }

        // The phone's edge.
        paint.style = android.graphics.Paint.Style.STROKE
        paint.strokeWidth = resources.displayMetrics.density
        paint.color = (p.text and 0xFFFFFF) or 0x2E000000
        val half = paint.strokeWidth / 2
        r.set(x0 + half, half, x0 + w - half, h - half)
        canvas.drawRoundRect(r, corner, corner, paint)
        paint.style = android.graphics.Paint.Style.FILL
    }

    companion object {
        /** The gap between icons, as a share of an icon. */
        private const val GAP = 0.32f
        private const val LIGHT = 0xFFF4F3F1.toInt()
        private const val DARK = 0xFF2A2B2E.toInt()
    }
}

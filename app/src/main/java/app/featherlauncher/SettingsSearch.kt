package app.featherlauncher

import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.featherlauncher.SettingsActivity.Page

/**
 * Search settings: the search bar at the top of the main Settings page, its own page of results,
 * and showing the setting picked on its page.
 */
class SettingsSearch(private val s: SettingsActivity) {

    /** The search bar on the main page; on a keypad, typing on the page starts the search too. */
    fun bar(p: Palette): View = LinearLayout(s).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(s.dp(Ui.SPACE_L), 0, s.dp(Ui.SPACE_L), 0)
        background = Ui.rounded(s, p.surfaceHigh, Ui.RADIUS_PILL)
        foreground = Ui.pressable(s, Ui.RADIUS_PILL)
        isFocusable = true
        addView(ImageView(s).apply {
            setImageResource(R.drawable.ic_search)
            imageTintList = ColorStateList.valueOf(p.textSecondary)
        }, LinearLayout.LayoutParams(s.dp(22), s.dp(22)))
        addView(TextView(s).apply {
            text = HINT
            style(TextStyle.Body, p.textSecondary)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = s.dp(Ui.SPACE_M) })
        setOnClickListener { s.openFind("", fromKeypad = !isInTouchMode) }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, s.dp(52)).apply {
            setMargins(s.dp(Ui.SPACE_L), s.dp(Ui.SPACE_S), s.dp(Ui.SPACE_L), 0)
        }
    }

    /**
     * The search page's top bar: Back, then the search box in place of the title. From the
     * keypad, the box's bar has the highlight and the keys type into it (T9 for numbers), with no
     * on-screen keyboard, as in Smart Search; a tap on the box brings the keyboard.
     */
    fun header(p: Palette): LinearLayout {
        val header = Components.topBar(s, p, s.insetTop, "") { s.back() }
        header.removeViewAt(1)
        val field = EditText(s).apply {
            hint = HINT
            setText(s.findQuery)
            setSelection(s.findQuery.length)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            isSingleLine = true
            style(TextStyle.Body, p.text)
            setHintTextColor(p.textSecondary)
            Ui.cursor(this, p.text)
            background = null
            setPadding(0, 0, 0, 0)
            // From the keypad the box only takes a tap, so the keys don't go to the on-screen keyboard.
            if (s.findFromKeypad) isFocusable = false
            setOnTouchListener { v, e ->
                if (e.action == android.view.MotionEvent.ACTION_UP && !v.isFocusable) {
                    s.findFromKeypad = false
                    v.isFocusableInTouchMode = true
                    v.requestFocus()
                    showKeyboard(v)
                }
                false
            }
            setOnEditorActionListener { _, _, _ ->
                openFirst()
                true
            }
        }
        val clear = ImageView(s).apply {
            setImageResource(R.drawable.ic_close)
            imageTintList = ColorStateList.valueOf(p.textSecondary)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            background = Ui.pressable(s, Ui.RADIUS_PILL)
            contentDescription = "Clear"
            visibility = if (s.findQuery.isEmpty()) View.GONE else View.VISIBLE
            setOnClickListener { field.setText("") }
        }
        val box = LinearLayout(s).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(s.dp(Ui.SPACE_L), 0, s.dp(Ui.SPACE_XS), 0)
            background = Ui.rounded(s, p.surfaceHigh, Ui.RADIUS_PILL)
            foreground = Ui.focusRing(s, Ui.RADIUS_PILL)
            isFocusable = true
            tag = BAR
            // OK opens the first result, as in Smart Search.
            setOnClickListener { openFirst() }
            addView(field, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(clear, LinearLayout.LayoutParams(s.dp(40), s.dp(40)))
        }
        field.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(t: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(t: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(t: Editable?) {
                s.findQuery = t?.toString().orEmpty()
                clear.visibility = if (s.findQuery.isEmpty()) View.GONE else View.VISIBLE
                showResults(p)
            }
        })
        header.addView(box, 1, LinearLayout.LayoutParams(0, s.dp(48), 1f).apply {
            marginStart = s.dp(Ui.SPACE_S)
        })
        return header
    }

    private val field get() = s.root.findViewWithTag<View>(BAR)?.let { (it as ViewGroup).getChildAt(0) as EditText }

    /** The search page: what's typed, and the settings it finds. */
    fun build(p: Palette) {
        showResults(p)
        val field = field ?: return
        if (s.findFromKeypad) {
            // Back on the setting picked last, or else on the box.
            val picked = s.findPicked?.let { s.content.findViewWithTag<View>(ROW + it) }
            s.root.post { (picked ?: s.root.findViewWithTag(BAR))?.requestFocus() }
        } else {
            field.requestFocus()
            s.root.post { showKeyboard(field) }
        }
    }

    private fun showResults(p: Palette) {
        val content = s.content
        content.removeAllViews()
        val query = s.findQuery.trim()
        if (query.isEmpty()) return
        val found = SettingsIndex.search(query)
        content.addView(s.spacer())
        if (found.isEmpty()) {
            content.addView(Components.footnote(s, p, "No results"))
            return
        }
        content.addView(Components.group(s, p, found.map { e ->
            Components.row(s, p, e.icon, e.title, subtitle = e.path.ifEmpty { null }, chevron = true, inset = Ui.SPACE_L) {
                s.findPicked = e.id
                s.openSetting(e, fromFind = true)
            }.apply {
                tag = ROW + e.id
                // The letters typed stand out, as in Smart Search.
                labelOf(this)?.text = SmartSearch.highlight(e.title, query, p.text)
            }
        }))
    }

    private fun labelOf(row: View): TextView? {
        val group = row as? ViewGroup ?: return null
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child is LinearLayout) return child.getChildAt(0) as? TextView
        }
        return null
    }

    private fun openFirst() {
        SettingsIndex.search(s.findQuery.trim()).firstOrNull()?.let {
            s.findPicked = it.id
            s.openSetting(it, fromFind = true)
        }
    }

    /** A key typed while the search page has the keypad: true if it went into the search. */
    fun type(text: String?, delete: Boolean): Boolean {
        val field = field ?: return false
        if (field.hasFocus()) return false
        val now = field.text
        when {
            text != null -> now.append(text)
            delete && now.isNotEmpty() -> now.delete(now.length - 1, now.length)
            else -> return false
        }
        // Typing goes on from the box, wherever the highlight was.
        if (s.root.findFocus()?.tag != BAR) s.root.findViewWithTag<View>(BAR)?.requestFocus()
        return true
    }

    private fun showKeyboard(v: View) =
        s.getSystemService(InputMethodManager::class.java).showSoftInput(v, InputMethodManager.SHOW_IMPLICIT)

    /**
     * Shows [entry] on the page just drawn: scrolls to its row, puts the keypad's highlight on
     * it, and lights it up for a moment, as Pixel and iPhone do. A heading (Number keys) lights
     * up its whole group.
     */
    fun show(entry: SettingsIndex.Entry, p: Palette) {
        val (light, focus, isGroup) = target(entry) ?: return
        val scroll = s.content.parent as View
        scroll.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                scroll.viewTreeObserver.removeOnPreDrawListener(this)
                var top = 0
                var v: View = light
                while (v !== s.content) {
                    top += v.top
                    v = v.parent as? View ?: break
                }
                // A third of the way down, so what's around it shows too.
                val y = (top - (scroll.height - light.height) / 3).coerceIn(0, maxOf(0, s.content.height - scroll.height))
                scroll.scrollTo(0, y)
                focus?.requestFocus()
                flash(light, p, isGroup)
                return true
            }
        })
    }

    /** What to light up for [entry], what gets the highlight, and whether it's a whole group. */
    private fun target(entry: SettingsIndex.Entry): Triple<View, View?, Boolean>? {
        val content = s.content
        val children = (0 until content.childCount).map(content::getChildAt)
        for (anchor in entry.anchors) {
            var inSection = entry.section == null
            for ((i, child) in children.withIndex()) {
                if (child.tag == SettingsActivity.HEADING) {
                    val text = (child as TextView).text.toString()
                    if (text == anchor) {
                        val group = children.drop(i + 1).takeWhile { it.tag != SettingsActivity.HEADING }
                            .firstOrNull { it is ViewGroup && focusables(it).isNotEmpty() } ?: continue
                        return Triple(group, focusables(group).first(), true)
                    }
                    inSection = entry.section == null || text == entry.section
                    continue
                }
                if (inSection) row(child, anchor)?.let { return Triple(it, it, false) }
            }
        }
        return null
    }

    private fun focusables(v: View) = ArrayList<View>().also { v.addFocusables(it, View.FOCUS_DOWN) }

    /** The row in [v] titled [title]: the focusable view around the text. */
    private fun row(v: View, title: String): View? {
        if (v is TextView && v.text.toString() == title) {
            var at: View? = v
            while (at != null && at !== s.content) {
                if (at.isFocusable) return at
                at = at.parent as? View
            }
            return null
        }
        if (v is ViewGroup) for (i in 0 until v.childCount) row(v.getChildAt(i), title)?.let { return it }
        return null
    }

    /** Lights [view] up in the accent color, twice, then fades. */
    private fun flash(view: View, p: Palette, isGroup: Boolean) {
        val inset = if (isGroup) 0 else s.dp(4)
        val glow = Ui.rounded(s, (p.accent and 0xFFFFFF) or (if (p.dark) 0x4D000000 else 0x38000000),
            if (isGroup) Components.GROUP_RADIUS else Components.GROUP_RADIUS - 4)
        glow.setBounds(inset, inset, view.width - inset, view.height - inset)
        glow.alpha = 0
        view.overlay.add(glow)
        ValueAnimator.ofInt(0, 255, 255, 110, 255, 255, 0).apply {
            duration = 2200
            startDelay = 250
            addUpdateListener { glow.alpha = it.animatedValue as Int }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) { view.overlay.remove(glow) }
            })
            start()
        }
    }

    companion object {
        const val HINT = "Search settings"
        private const val BAR = "settings_search_bar"
        private const val ROW = "settings_search_row:"
    }
}

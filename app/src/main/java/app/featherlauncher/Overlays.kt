package app.featherlauncher

import android.graphics.Bitmap
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** One option in a menu. [drawable] is used for app shortcuts, which bring their own colored icon. */
class MenuItem(
    val label: String,
    val icon: Int,
    val danger: Boolean = false,
    val drawable: android.graphics.drawable.Drawable? = null,
    /** A dot after the label: something new inside (an update, on Settings). */
    val badge: Boolean = false,
    val action: () -> Unit,
)

/**
 * The launcher's two kinds of pop-up UI, drawn inside the activity's own window:
 * a menu that opens next to what was long-pressed, and a bottom sheet for
 * anything bigger. Both dim the screen, close on Back or a tap outside, and
 * keep keypad focus inside themselves.
 */
class Overlays(private val root: FrameLayout, private val palette: () -> Palette) {
    private var current: View? = null
    private var onClosed: (() -> Unit)? = null
    /** For a folder: run once its card is back on its icon. */
    private var closedInto: (() -> Unit)? = null
    /** The corner (px) of the icon a growing card comes out of. */
    private var growCorner = 0f
    /** What had the keypad highlight before the overlay opened; it gets it back on closing. */
    private var focusBefore: View? = null
    var insets = Rect()

    /** Keyboard height; an open sheet rises above the keyboard. */
    var imeBottom = 0
        set(value) {
            if (field == value) return
            field = value
            val card = current?.findViewWithTag<View>(CARD) ?: return
            if (card.getTag(R.id.sheet) != true) return
            (card.layoutParams as FrameLayout.LayoutParams).bottomMargin = maxOf(insets.bottom, value) + dp(Ui.SPACE_S)
            card.requestLayout()
        }

    /** A whole screen over the home screen ([PagesScreen]), under any menu or sheet opened from it. */
    private var screen: View? = null
    private var onScreenClosed: ((remove: () -> Unit) -> Unit)? = null
    private var focusBeforeScreen: View? = null

    val isShowing get() = current != null || screen != null
    /** A menu or sheet is open, not just a screen. */
    val hasPopup get() = current != null

    /**
     * Shows [view] over everything but menus and sheets, until [dismissScreen]. It animates in and
     * out itself: on closing, [onClosing] is given what takes it away once it's done.
     */
    fun showScreen(view: View, onClosing: (remove: () -> Unit) -> Unit) {
        dismiss()
        focusBeforeScreen = root.findFocus()
        screen = view
        onScreenClosed = onClosing
        root.addView(view, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setUnderlyingFocusable(true)
    }

    /** Closes the screen (and anything open over it). False if there was none. */
    fun dismissScreen(): Boolean {
        val view = screen ?: return false
        dismiss()
        screen = null
        setUnderlyingFocusable(true)
        focusBeforeScreen?.takeIf { it.isAttachedToWindow && it.isShown && !it.isInTouchMode }?.requestFocus()
        focusBeforeScreen = null
        val closing = onScreenClosed
        onScreenClosed = null
        if (closing != null) closing { root.removeView(view) } else root.removeView(view)
        return true
    }

    init {
        // A sheet rides up with the keyboard frame by frame, instead of jumping once it's open.
        root.setWindowInsetsAnimationCallback(object : android.view.WindowInsetsAnimation.Callback(DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
            override fun onProgress(
                insets: android.view.WindowInsets,
                running: MutableList<android.view.WindowInsetsAnimation>,
            ): android.view.WindowInsets {
                imeBottom = insets.getInsets(android.view.WindowInsets.Type.ime()).bottom
                return insets
            }
        })
    }

    fun dismiss(): Boolean {
        val overlay = current ?: return false
        current = null
        // The keyboard goes with the sheet that was typed into.
        root.context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(root.windowToken, 0)
        setUnderlyingFocusable(true)
        // With the keypad, the highlight goes back where it was, instead of vanishing or landing
        // on whatever Android finds first. (An option that moves it, like Move, does so after this.)
        focusBefore?.takeIf { it.isAttachedToWindow && it.isShown && !it.isInTouchMode }?.requestFocus()
        focusBefore = null
        val card = overlay.findViewWithTag<View>(CARD)
        // A folder goes back into its icon, seen to the end: its name and the dim behind it fade
        // as it goes. Anything else fades out whole.
        val grow = growing(card)
        // What was held for a menu goes back down as it closes.
        overlay.findViewWithTag<View>(LIFTED)?.animate()?.scaleX(1f)?.scaleY(1f)?.setDuration(120)?.start()
        if (grow == null) overlay.animate().alpha(0f).setDuration(120).withEndAction { root.removeView(overlay) }.start()
        else {
            val (dx, dy, scale) = onto(grow, grow.getTag(R.id.grows_from) as Rect)
            grow.animate().cancel()
            grow.pivotX = grow.width / 2f
            grow.pivotY = grow.height / 2f
            val corners = Corners(grow)
            grow.animate().translationX(dx).translationY(dy).scaleX(scale).scaleY(scale)
                .setUpdateListener { corners.update() }
                .setDuration(SHRINK_MS).setInterpolator(DecelerateInterpolator(1.5f)).start()
            siblings(grow).forEach { it.animate().cancel(); it.animate().alpha(0f).setDuration(SHRINK_MS / 3).start() }
            // Gone only once it's back on the folder, which then shows its apps again (onClosed).
            fadeBackdrop(overlay, 255, 0, SHRINK_MS) {
                root.removeView(overlay)
                closedInto?.invoke()
                closedInto = null
            }
        }
        if (card.tag == CARD && card.getTag(R.id.sheet) == true) {
            card.animate().translationY(card.height.toFloat() / 3).setDuration(120).start()
        }
        onClosed?.invoke()
        onClosed = null
        return true
    }

    /** A menu with a single group of options. */
    @JvmName("showSingleGroupMenu")
    fun showMenu(title: String?, items: List<MenuItem>, anchor: Rect, icon: Bitmap? = null, iconRes: Int = 0, lifted: View? = null, info: (() -> Unit)? = null) =
        showMenu(title, listOf(items), anchor, icon, iconRes, lifted, info)

    /**
     * A menu that opens next to [anchor] (root coordinates), preferring above it.
     * Options come in [groups], each drawn as one rounded block. With a [title] the
     * menu gets a header (with [icon] if given) and, if [info] is set, a round info button.
     */
    fun showMenu(
        title: String?,
        groups: List<List<MenuItem>>,
        anchor: Rect,
        icon: Bitmap? = null,
        /** A line icon for the header instead of an app icon (a category's icon, say). */
        iconRes: Int = 0,
        /** What was held to open it ([PickUp]): it stays lifted above the dim, the menu beside it. */
        lifted: View? = null,
        info: (() -> Unit)? = null,
    ) {
        val p = palette()
        val liftScale = lifted?.let(PickUp::scale) ?: 1f
        val liftedAt = lifted?.let { rectIn(it, root) }
        // Placed beside the lifted thing as it's seen, a little bigger.
        val anchor = liftedAt?.let { r ->
            val dx = Math.round(r.width() * (liftScale - 1) / 2)
            val dy = Math.round(r.height() * (liftScale - 1) / 2)
            Rect(r.left - dx, r.top - dy, r.right + dx, r.bottom + dy)
        } ?: anchor
        val ctx = root.context
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(MENU_PADDING), dp(MENU_PADDING), dp(MENU_PADDING), dp(MENU_PADDING))
        }
        // A menu taller than the screen (a small one, with many options) scrolls instead of
        // losing its last options off the edge; the keypad scrolls it as the highlight moves.
        val card = android.widget.ScrollView(ctx).apply {
            // Outer corner = group corner + padding, so the curves run parallel.
            background = Ui.rounded(ctx, p.surface, MENU_ROW_RADIUS + MENU_PADDING)
            elevation = dp(8).toFloat()
            clipToOutline = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(column)
        }
        if (title != null) column.addView(menuHeader(title, icon, iconRes, info, p))
        // Options sit straight on the menu; a thin line separates groups (and the header).
        groups.filter { it.isNotEmpty() }.forEachIndexed { i, group ->
            if (i > 0 || title != null) column.addView(divider(p))
            group.forEach { column.addView(menuRow(it, p)) }
        }

        val margin = dp(Ui.SPACE_M)
        val gap = dp(Ui.SPACE_S)
        // Narrower on a screen too small for the usual width (a keypad phone at a large display size).
        val width = minOf(dp(244), root.width - 2 * margin)
        card.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(root.height - insets.top - insets.bottom - 2 * margin, View.MeasureSpec.AT_MOST),
        )
        val x = (anchor.centerX() - width / 2).coerceIn(margin, root.width - width - margin)
        // Above what it's for if it fits, else below; never over it. On a short screen where it
        // fits neither way, it takes the bigger side and scrolls.
        val roomAbove = anchor.top - gap - (insets.top + margin)
        val roomBelow = root.height - insets.bottom - margin - (anchor.bottom + gap)
        val goesAbove = card.measuredHeight <= roomAbove || (card.measuredHeight > roomBelow && roomAbove >= roomBelow)
        val room = if (goesAbove) roomAbove else roomBelow
        // With hardly any room either side, it's kept to a usable size, over what it's for.
        val height = minOf(card.measuredHeight, maxOf(room, dp(MENU_ROW_HEIGHT * 3)))
        val y = if (goesAbove) maxOf(anchor.top - gap - height, insets.top + margin)
        else minOf(anchor.bottom + gap, root.height - insets.bottom - margin - height)
        card.layoutParams = FrameLayout.LayoutParams(width, height).apply {
            leftMargin = x
            topMargin = y
        }
        card.pivotX = (anchor.centerX() - x).toFloat().coerceIn(0f, width.toFloat())
        card.pivotY = if (goesAbove) height.toFloat() else 0f
        card.scaleX = 0.9f
        card.scaleY = 0.9f
        card.animate().scaleX(1f).scaleY(1f).setDuration(170).setInterpolator(DecelerateInterpolator(2f)).start()

        // With something lifted, it's seen whole from the first frame (it's what was being held):
        // only the dim and the menu fade in.
        show(card, scrimAlpha = 0x66, fadeCard = lifted == null)
        if (lifted != null) {
            card.alpha = 0f
            card.animate().alpha(1f).setDuration(140).start()
        }
        val overlay = current as? ViewGroup
        // Exactly over it, measured from the overlay itself (which can sit below the status bar).
        if (lifted != null && overlay != null) PickUp.floating(overlay, PickUp.picture(lifted), rectIn(lifted, overlay), liftScale).apply {
            tag = LIFTED
            elevation = 0f
        }
    }

    /** Where [view] is laid out in [parent], at its own size, whatever it's scaled to. */
    private fun rectIn(view: View, parent: View): Rect {
        // Android gives its corner as scaled; its middle stays put as it's scaled.
        val at = IntArray(2).also(view::getLocationInWindow)
        val origin = IntArray(2).also(parent::getLocationInWindow)
        val cx = at[0] - origin[0] + view.width * view.scaleX / 2f
        val cy = at[1] - origin[1] + view.height * view.scaleY / 2f
        val x = Math.round(cx - view.width / 2f)
        val y = Math.round(cy - view.height / 2f)
        return Rect(x, y, x + view.width, y + view.height)
    }

    /** Icon and name, lined up with the options below; optional info button on the right. */
    private fun menuHeader(title: String, icon: Bitmap?, iconRes: Int, info: (() -> Unit)?, p: Palette): View {
        val ctx = root.context
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(MENU_ROW_HEIGHT)
            // The info button's right edge lines up with the option blocks below.
            setPadding(dp(MENU_ROW_INSET), 0, if (info != null) 0 else dp(MENU_ROW_INSET), 0)
            if (icon != null || iconRes != 0) {
                addView(ImageView(ctx).apply {
                    if (icon != null) {
                        setImageBitmap(icon)
                    } else {
                        setImageResource(iconRes)
                        imageTintList = android.content.res.ColorStateList.valueOf(p.text)
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        val inset = dp((MENU_ICON_BOX - 22) / 2)
                        setPadding(inset, inset, inset, inset)
                    }
                }, LinearLayout.LayoutParams(dp(MENU_ICON_BOX), dp(MENU_ICON_BOX)).apply { marginEnd = dp(Ui.SPACE_M) })
            }
            addView(TextView(ctx).apply {
                text = title
                style(TextStyle.Label, p.text)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (info != null) {
                addView(ImageView(ctx).apply {
                    setImageResource(R.drawable.ic_info)
                    imageTintList = android.content.res.ColorStateList.valueOf(p.textSecondary)
                    scaleType = ImageView.ScaleType.CENTER_INSIDE
                    val inset = dp(9)
                    setPadding(inset, inset, inset, inset)
                    background = Ui.rounded(ctx, p.surfaceHigh, Ui.RADIUS_PILL)
                    foreground = Ui.pressable(ctx, Ui.RADIUS_PILL)
                    isFocusable = true
                    contentDescription = "App info"
                    setOnClickListener {
                        dismiss()
                        info()
                    }
                }, LinearLayout.LayoutParams(dp(38), dp(38)))
            }
        }
    }

    private fun divider(p: Palette) = View(root.context).apply {
        setBackgroundColor(if (p.dark) 0x1AFFFFFF else 0x14000000)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
            setMargins(dp(MENU_ROW_INSET), dp(MENU_GAP), dp(MENU_ROW_INSET), dp(MENU_GAP))
        }
    }

    private fun menuRow(item: MenuItem, p: Palette): View {
        val ctx = root.context
        val color = if (item.danger) p.danger else p.text
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(MENU_ROW_HEIGHT)
            setPadding(dp(MENU_ROW_INSET), 0, dp(MENU_ROW_INSET), 0)
            // Rounded highlight, inset from the menu edge by the menu's padding.
            background = Ui.pressable(ctx, MENU_ROW_RADIUS)
            isFocusable = true
            addView(ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                if (item.drawable != null) {
                    // App shortcut icons keep their own colors.
                    setImageDrawable(item.drawable)
                    val inset = dp((MENU_ICON_BOX - 24) / 2)
                    setPadding(inset, inset, inset, inset)
                } else {
                    setImageResource(item.icon)
                    imageTintList = android.content.res.ColorStateList.valueOf(color)
                    val inset = dp((MENU_ICON_BOX - 20) / 2)
                    setPadding(inset, inset, inset, inset)
                }
                layoutParams = LinearLayout.LayoutParams(dp(MENU_ICON_BOX), dp(MENU_ICON_BOX))
            })
            addView(TextView(ctx).apply {
                text = item.label
                style(TextStyle.Body, color)
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(Ui.SPACE_M)
                }
            })
            if (item.badge) addView(Components.dot(ctx, p.accent), LinearLayout.LayoutParams(dp(8), dp(8)).apply {
                marginStart = dp(Ui.SPACE_S)
                marginEnd = dp(Ui.SPACE_XS)
            })
            setOnClickListener {
                dismiss()
                item.action()
            }
        }
    }

    /**
     * Shows [content] in a sheet rising from the bottom. [scrollable] is the view that
     * scrolls inside it, so a downward swipe only closes the sheet once it's at the top.
     */
    fun showSheet(
        title: String?,
        content: View,
        scrollable: View? = null,
        fill: Boolean = false,
        onClosed: (() -> Unit)? = null,
    ) {
        val p = palette()
        val ctx = root.context
        val card = GestureLayout(ctx, null).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(ctx, p.surface, Ui.RADIUS_XL)
            elevation = dp(16).toFloat()
            clipToOutline = true
            setTag(R.id.sheet, true)
            canDrag = { dy -> dy > 0 && scrollable?.canScrollVertically(-1) != true }
            onSwipeDown = { dismiss() }
        }
        card.addView(View(ctx).apply {
            background = Ui.rounded(ctx, p.textTertiary, Ui.RADIUS_PILL)
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(4)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(10)
            }
        })
        if (title != null) {
            card.addView(TextView(ctx).apply {
                text = title
                style(TextStyle.Title, p.text)
                setPadding(dp(Ui.SPACE_XL), dp(14), dp(Ui.SPACE_XL), dp(Ui.SPACE_M))
            })
        }
        val margin = dp(Ui.SPACE_S)
        val maxHeight = root.height - insets.top - insets.bottom - dp(48)
        // Lists fill the available height; anything else is measured at its real size.
        val height = if (fill) {
            maxHeight
        } else {
            card.addView(content, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            card.measure(
                View.MeasureSpec.makeMeasureSpec(root.width - 2 * margin, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(maxHeight, View.MeasureSpec.AT_MOST),
            )
            card.removeView(content)
            card.measuredHeight
        }
        // Content that fits keeps its own height, so a line added later (a status, say) makes the
        // sheet taller instead of pushing what's below out of sight. Taller content scrolls in a fixed height.
        val fits = !fill && height < maxHeight
        card.addView(content, if (fits) LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            else LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        card.layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, if (fits) ViewGroup.LayoutParams.WRAP_CONTENT else height).apply {
            gravity = Gravity.BOTTOM
            setMargins(margin, 0, margin, insets.bottom + margin)
        }
        card.translationY = maxHeight.toFloat() / 2
        card.alpha = 0f
        card.animate().translationY(0f).alpha(1f).setDuration(220).setInterpolator(DecelerateInterpolator(2f)).start()

        this.onClosed = onClosed
        show(card, scrimAlpha = 0x80)
    }

    /** A sheet with one text field and a Save button (or [action]), for naming things or searching. */
    /** Like [showInput], but saving an empty field is allowed (it clears the value). */
    /** With [saveOnClose], what's typed is kept however the sheet closes, not only with the button. */
    fun showInputAllowingEmpty(title: String, value: String, hint: String, saveOnClose: Boolean = false, onSave: (String) -> Unit) =
        showInput(title, value, hint, allowEmpty = true, saveOnClose = saveOnClose, onSave = onSave)

    fun showInput(title: String, value: String, hint: String, allowEmpty: Boolean = false, action: String = "Save",
                  saveOnClose: Boolean = false, onSave: (String) -> Unit) {
        val p = palette()
        val ctx = root.context
        val field = android.widget.EditText(ctx).apply {
            setText(value)
            selectAll()
            setSingleLine()
            this.hint = hint
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_DONE
            style(TextStyle.Body, p.text)
            setHintTextColor(p.textTertiary)
            Ui.cursor(this, p.text)
            background = Ui.rounded(ctx, p.surfaceHigh, Ui.RADIUS_M)
            setPadding(dp(Ui.SPACE_L), 0, dp(Ui.SPACE_L), 0)
        }
        var saved = false
        fun save() {
            val text = field.text.toString().trim()
            if (text.isEmpty() && !allowEmpty) return
            saved = true
            dismiss()
            onSave(text)
        }
        field.setOnEditorActionListener { _, _, _ -> save(); true }
        val column = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(Ui.SPACE_XL), 0, dp(Ui.SPACE_XL), dp(Ui.SPACE_L))
            addView(field, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(50)))
            addView(LinearLayout(ctx).apply {
                gravity = Gravity.END
                addView(Components.pillButton(ctx, action, p.accent, p.onAccent) { save() },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)))
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(Ui.SPACE_M)
            })
        }
        showSheet(title, column, onClosed = if (saveOnClose) ({
            // Closed another way: what's there now counts. Posted, as saving rebuilds the page.
            if (!saved) {
                saved = true
                val text = field.text.toString().trim()
                if (text != value.trim()) root.post { onSave(text) }
            }
        }) else null)
        field.requestFocus()
        field.post { Ui.showKeyboard(field) }
    }

    /**
     * A card in the middle of the screen, for folders. [backdrop] is the color behind it (a dim by
     * default). With [from] (root coordinates), [grow] opens out of that spot and goes back into it
     * when closed, as a folder opens out of its icon; the rest of [card] (its title) fades in.
     * [onClosed] runs once it's closing.
     */
    fun showPanel(card: View, backdrop: Int = 0x80000000.toInt(), from: Rect? = null, fromCorner: Float = 0f, grow: View = card, onClosed: (() -> Unit)? = null) {
        closedInto = if (from != null) onClosed else null
        growCorner = fromCorner
        val margin = dp(Ui.SPACE_L)
        // A folder is in the middle of the whole screen, as the home screen's own middle.
        card.layoutParams = if (from != null) FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        else FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            setMargins(margin, insets.top + margin, margin, insets.bottom + margin)
        }
        // A see-through card's shadow shows through its own corners, so a growing one has none.
        if (from == null) card.elevation = dp(12).toFloat()
        if (from == null) {
            card.scaleX = 0.9f
            card.scaleY = 0.9f
            card.alpha = 0f
            card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(200).setInterpolator(DecelerateInterpolator(2f)).start()
        } else {
            // Drawn only once it's measured, already shrunk onto the folder.
            card.alpha = 0f
            card.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    card.viewTreeObserver.removeOnPreDrawListener(this)
                    card.alpha = 1f
                    shrinkOnto(grow, from)
                    val corners = Corners(grow)
                    grow.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f)
                        .setUpdateListener { corners.update() }
                        .setDuration(GROW_MS).setInterpolator(DecelerateInterpolator(2f)).start()
                    corners.update()
                    siblings(grow).forEach { rest ->
                        rest.alpha = 0f
                        rest.animate().alpha(1f).setStartDelay(GROW_MS / 2).setDuration(GROW_MS / 2).start()
                    }
                    return true
                }
            })
            grow.setTag(R.id.grows_from, from)
        }
        // Growing out of the folder, the card is seen from the first frame: only the dim fades in.
        show(card, scrimColor = backdrop, fadeCard = from == null)
        if (from == null) this.onClosed = onClosed
    }

    /** Fades [overlay]'s dim (its background) from [from] to [to] (0 to 255), then runs [then]. */
    private fun fadeBackdrop(overlay: View, from: Int, to: Int, duration: Long, then: () -> Unit = {}) {
        val dim = overlay.background ?: return then()
        android.animation.ValueAnimator.ofInt(from, to).apply {
            this.duration = duration
            addUpdateListener { dim.alpha = it.animatedValue as Int }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) = then()
            })
            start()
        }
    }

    /** Puts [view] (already laid out) over [target], scaled to its width, faded out. */
    private fun shrinkOnto(view: View, target: Rect) {
        val (dx, dy, scale) = onto(view, target)
        view.pivotX = view.width / 2f
        view.pivotY = view.height / 2f
        view.translationX = dx
        view.translationY = dy
        view.scaleX = scale
        view.scaleY = scale
    }

    /**
     * Keeps a growing card's corners looking like the icon's while it's small and its own once
     * full size: drawn shrunk, its own corners would come out a sliver of the icon's.
     */
    private inner class Corners(private val view: View) {
        private val drawable = view.background as? android.graphics.drawable.GradientDrawable
        private val full = (view.getTag(R.id.grows_corner) as? Float) ?: drawable?.cornerRadius?.also { view.setTag(R.id.grows_corner, it) } ?: 0f
        private val small = growCorner
        private val start = (view.getTag(R.id.grows_from) as? Rect)?.let { it.width().toFloat() / view.width.coerceAtLeast(1) } ?: 1f

        fun update() {
            val d = drawable ?: return
            if (small <= 0f || start >= 1f) return
            val scale = view.scaleX.coerceAtLeast(0.01f)
            val t = ((scale - start) / (1f - start)).coerceIn(0f, 1f)
            // What the corner looks like on screen, from the icon's to the card's own.
            val seen = small + (full - small) * t
            d.cornerRadius = seen / scale
        }
    }

    /** The views beside [view] in its parent (a folder's name beside its card). */
    private fun siblings(view: View): List<View> {
        val parent = view.parent as? ViewGroup ?: return emptyList()
        return (0 until parent.childCount).map(parent::getChildAt).filter { it !== view }
    }

    /** The view in [root] that grows out of a spot ([R.id.grows_from]), if there is one. */
    private fun growing(root: View): View? {
        if (root.getTag(R.id.grows_from) is Rect) return root
        val group = root as? ViewGroup ?: return null
        for (i in 0 until group.childCount) growing(group.getChildAt(i))?.let { return it }
        return null
    }

    /** The move and scale that put [view]'s laid-out middle on [target]'s, as wide as it. */
    private fun onto(view: View, target: Rect): Triple<Float, Float, Float> {
        val parent = IntArray(2).also { (view.parent as View).getLocationInWindow(it) }
        val cx = parent[0] + view.left + view.width / 2f
        val cy = parent[1] + view.top + view.height / 2f
        return Triple(target.exactCenterX() - cx, target.exactCenterY() - cy, target.width().toFloat() / view.width.coerceAtLeast(1))
    }

    private fun show(card: View, scrimAlpha: Int = 0, scrimColor: Int = scrimAlpha shl 24, fadeCard: Boolean = true) {
        // One overlay replacing another keeps what had the highlight before the first.
        if (current == null) focusBefore = root.findFocus()
        if (current != null) {
            root.removeView(current)
            current = null
        }
        card.tag = CARD
        card.isClickable = true
        // Clickable views become focusable by default; only the options should take keypad focus.
        card.isFocusable = false
        val overlay = FrameLayout(root.context).apply {
            setBackgroundColor(scrimColor)
            alpha = 0f
            isClickable = true
            isFocusable = false
            setOnClickListener { dismiss() }
            addView(card)
        }
        root.addView(overlay, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (fadeCard) overlay.animate().alpha(1f).setDuration(140).start()
        else {
            overlay.alpha = 1f
            fadeBackdrop(overlay, 0, 255, 140)
        }
        current = overlay
        setUnderlyingFocusable(false)
        // With the keypad, start on the first option.
        // (Not the round button beside a title, like app info: the options are wider than they're tall.)
        if (!card.isInTouchMode) card.post {
            val options = ArrayList<View>().also { card.addFocusables(it, View.FOCUS_DOWN) }
            (options.firstOrNull { it.width > it.height * 3 / 2 } ?: options.firstOrNull())?.requestFocus()
        }
    }

    private fun setUnderlyingFocusable(focusable: Boolean) {
        for (i in 0 until root.childCount) {
            val child = root.getChildAt(i)
            if (child === current) continue
            // With a screen open, only it can take focus (and not while a menu is over it).
            val open = focusable && (screen == null || child === screen)
            (child as? ViewGroup)?.descendantFocusability =
                if (open) ViewGroup.FOCUS_AFTER_DESCENDANTS else ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
    }

    private fun dp(value: Number) = Ui.dp(root.context, value)

    companion object {
        /** How long a folder takes to open out of its icon (ms). */
        private const val GROW_MS = 260L
        /** And how long it takes to go back in (ms). */
        private const val SHRINK_MS = 220L

        private const val CARD = "overlay_card"
        private const val LIFTED = "overlay_lifted"

        // Menu geometry, kept together so the pieces stay in proportion.
        private const val MENU_PADDING = 8
        private const val MENU_GAP = 4
        private const val MENU_ROW_RADIUS = 14
        private const val MENU_ROW_HEIGHT = 48
        private const val MENU_ROW_INSET = 12
        private const val MENU_ICON_BOX = 28
    }
}

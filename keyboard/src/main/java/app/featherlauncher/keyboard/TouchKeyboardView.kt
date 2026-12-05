package app.featherlauncher.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import app.featherlauncher.typing.KeyPositions
import app.featherlauncher.typing.Language
import app.featherlauncher.typing.Letters
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The keyboard on the screen, drawn by hand so it's quick on small phones. It sends what was
 * touched to its [listener]; a touched letter comes with the letters next to it, so a slightly
 * missed key can still find the word. A finger sliding across the letters swipes a word.
 */
class TouchKeyboardView(context: Context) : View(context) {
    interface Listener {
        /** A letter was touched; [near] are the letters next to the touch, with how far they are (2 to 4). */
        fun onLetter(c: Char, near: List<Pair<Char, Int>>)
        fun onText(text: String)
        fun onKey(kind: Key.Kind)
        /** The language key or the space bar was held. */
        fun onLanguageHeld()
        /** A word was swiped: the finger's path ([x], [y]) over the letter keys at [keys]. */
        fun onSwipe(x: FloatArray, y: FloatArray, keys: KeyPositions)
        /** A finger sliding on the space bar moves the cursor [by] characters, + to the right. */
        fun onMoveCursor(by: Int)
    }

    enum class Shift { OFF, ONCE, LOCK }

    var listener: Listener? = null
    var colors = KeyboardColors.default(false)
        set(value) { field = value; invalidate() }
    var shift = Shift.OFF
        set(value) { if (field != value) { field = value; invalidate() } }
    /** The text box's Enter action (EditorInfo.IME_ACTION_*), which sets the Enter key's look. */
    var enterAction = EditorInfo.IME_ACTION_NONE
        set(value) { if (field != value) { field = value; invalidate() } }

    private var language = Language.ENGLISH
    private var languageKey = false
    private var page = Layouts.Page.LETTERS
    private var rows: List<List<Key>> = emptyList()
    /** Each key and where it is, worked out when the size or layout changes. */
    private val placed = ArrayList<Pair<Key, RectF>>()

    /**
     * How likely each letter (folded) is to be typed next, from the words that fit what's typed
     * so far; empty when nothing says. Decides touches on the edge between two keys.
     */
    var likely: Map<Char, Float> = emptyMap()

    private val density = resources.displayMetrics.density
    private val gap = 4 * density
    private val radius = 6 * density
    var rowHeight = (44 * density).roundToInt()
        set(value) { if (field != value) { field = value; requestLayout() } }

    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.8f * density; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    /** Keys being touched, by pointer id. */
    private val down = HashMap<Int, Pair<Key, RectF>>()
    /** Where each pointer first touched, which decides the key and its near letters. */
    private val downAt = HashMap<Int, Pair<Float, Float>>()
    private val handler = Handler(Looper.getMainLooper())
    private var repeating: Runnable? = null
    private var held: Runnable? = null
    /** The key held long enough to do its held action; its release does nothing more. */
    private var heldDone = false

    /** How far above the keys the pop-up over a pressed key may go (the suggestion bar). */
    var roomAbove = 0
    /** The key showing its pop-up, and what the pop-up says: the letter, or the digit once held. */
    private var preview: Pair<Key, RectF>? = null
    private var previewText = ""
    private var previewHeld = false

    /** The space bar is moving the cursor: where the finger last moved it from. */
    private var cursorFrom = Float.NaN

    /** Whether sliding across the letters swipes a word (not in password boxes). */
    var swipeEnabled = true
    /** A light buzz with each key touched. */
    var vibrate = true
    /** The finger swiping, or -1, and its path so far. */
    private var swiping = -1
    private val swipeX = ArrayList<Float>()
    private val swipeY = ArrayList<Float>()
    private val trail = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 7 * density; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }

    fun show(language: Language, page: Layouts.Page, languageKey: Boolean) {
        if (this.language == language && this.page == page && this.languageKey == languageKey && rows.isNotEmpty()) return
        this.language = language
        this.page = page
        this.languageKey = languageKey
        rows = Layouts.rows(page, language, languageKey)
        placeKeys()
        requestLayout()
        invalidate()
    }

    val currentPage get() = page

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), rowHeight * rows.size + gap.roundToInt())
    }

    /** How tall the letter keys are (four rows), so the emoji can take exactly their place. */
    val lettersHeight get() = rowHeight * 4 + gap.roundToInt()

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = placeKeys()

    private fun placeKeys() {
        placed.clear()
        if (width == 0) return
        val unit = (width - gap) / 10f
        rows.forEachIndexed { r, row ->
            var x = gap / 2 + (10f - row.sumOf { it.width.toDouble() }.toFloat()) * unit / 2
            val top = gap / 2 + r * rowHeight
            for (key in row) {
                val w = key.width * unit
                if (key.kind != Key.Kind.GAP) placed += key to RectF(x + gap / 2, top + gap / 2, x + w - gap / 2, top + rowHeight - gap / 2)
                x += w
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        // Only its own area: the canvas reaches over the suggestion bar, for key pop-ups.
        keyPaint.color = colors.background
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), keyPaint)
        val pressed = down.values.map { it.first }.toSet()
        for ((key, rect) in placed) {
            val special = key.kind !in setOf(Key.Kind.LETTER, Key.Kind.TEXT, Key.Kind.SPACE)
            val action = key.kind == Key.Kind.ENTER && enterAction != EditorInfo.IME_ACTION_NONE
            keyPaint.color = when {
                key in pressed -> colors.pressed
                action -> colors.accent
                special -> colors.specialKey
                else -> colors.key
            }
            canvas.drawRoundRect(rect, radius, radius, keyPaint)
            val ink = if (action) colors.onAccent else colors.text
            when (key.kind) {
                Key.Kind.LETTER -> {
                    label(canvas, rect, if (shift != Shift.OFF && language.cased) key.label.uppercase() else key.label, ink, 0.46f)
                    key.hold?.let { corner(canvas, rect, it) }
                }
                Key.Kind.TEXT -> label(canvas, rect, key.label, ink, 0.42f)
                Key.Kind.SYMBOLS, Key.Kind.MORE_SYMBOLS, Key.Kind.LETTERS -> label(canvas, rect, key.label, ink, 0.32f, bold = true)
                Key.Kind.SPACE -> label(canvas, rect, language.name, colors.textSecondary, 0.30f)
                Key.Kind.SHIFT -> shiftIcon(canvas, rect, ink)
                Key.Kind.DELETE -> deleteIcon(canvas, rect, ink)
                Key.Kind.LANGUAGE -> globeIcon(canvas, rect, ink)
                Key.Kind.ENTER -> enterIcon(canvas, rect, ink)
                Key.Kind.GAP -> Unit
            }
        }
        if (swiping >= 0 && swipeX.size > 1) {
            path.reset()
            path.moveTo(swipeX[0], swipeY[0])
            for (i in 1 until swipeX.size) path.lineTo(swipeX[i], swipeY[i])
            trail.color = colors.accent
            trail.alpha = 170
            canvas.drawPath(path, trail)
        }
        preview?.let { (_, rect) -> bubble(canvas, rect) }
    }

    /**
     * The pop-up over a pressed key, as on Gboard: the key's letter, bigger, above the finger.
     * Held, it shows the digit the key types instead, in the accent color.
     */
    private fun bubble(canvas: Canvas, rect: RectF) {
        val w = maxOf(rect.width() * 1.25f, rowHeight * 0.9f)
        val h = rowHeight * 1.15f
        val top = maxOf(rect.top - h + rect.height() * 0.15f, -roomAbove.toFloat())
        var left = rect.centerX() - w / 2
        left = left.coerceIn(0f, width - w)
        val r = RectF(left, top, left + w, top + h)
        keyPaint.color = if (previewHeld) colors.accent else colors.key
        keyPaint.setShadowLayer(4 * density, 0f, 1 * density, 0x40000000)
        canvas.drawRoundRect(r, radius * 1.5f, radius * 1.5f, keyPaint)
        keyPaint.clearShadowLayer()
        label(canvas, RectF(r.left, r.top, r.right, r.top + h * 0.8f), previewText, if (previewHeld) colors.onAccent else colors.text, 0.62f)
    }

    private fun showPreview(hit: Pair<Key, RectF>?, text: String = "", held: Boolean = false) {
        preview = hit
        previewText = text
        previewHeld = held
        invalidate()
        // The pop-up can reach over the suggestion bar, which is the parent's to redraw.
        (parent as? View)?.invalidate()
    }

    private fun label(canvas: Canvas, rect: RectF, text: String, color: Int, size: Float, bold: Boolean = false) {
        textPaint.color = color
        textPaint.textSize = rowHeight * size
        textPaint.typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        val y = rect.centerY() - (textPaint.descent() + textPaint.ascent()) / 2
        canvas.drawText(text, rect.centerX(), y, textPaint)
    }

    /** The small digit in a key's corner, typed by holding it. */
    private fun corner(canvas: Canvas, rect: RectF, text: String) {
        textPaint.color = colors.textSecondary
        textPaint.textSize = rowHeight * 0.22f
        textPaint.typeface = Typeface.DEFAULT
        canvas.drawText(text, rect.right - rowHeight * 0.14f, rect.top + rowHeight * 0.24f, textPaint)
    }

    private fun iconScale() = rowHeight * 0.18f

    private fun shiftIcon(canvas: Canvas, rect: RectF, color: Int) {
        val s = iconScale()
        val cx = rect.centerX()
        val cy = rect.centerY()
        path.reset()
        path.moveTo(cx, cy - s * 1.3f)
        path.lineTo(cx + s * 1.2f, cy)
        path.lineTo(cx + s * 0.5f, cy)
        path.lineTo(cx + s * 0.5f, cy + s * 1.1f)
        path.lineTo(cx - s * 0.5f, cy + s * 1.1f)
        path.lineTo(cx - s * 0.5f, cy)
        path.lineTo(cx - s * 1.2f, cy)
        path.close()
        iconPaint.color = if (shift != Shift.OFF) colors.accent else color
        iconPaint.style = if (shift != Shift.OFF) Paint.Style.FILL_AND_STROKE else Paint.Style.STROKE
        canvas.drawPath(path, iconPaint)
        iconPaint.style = Paint.Style.STROKE
        if (shift == Shift.LOCK) canvas.drawLine(cx - s * 0.6f, cy + s * 1.6f, cx + s * 0.6f, cy + s * 1.6f, iconPaint)
    }

    private fun deleteIcon(canvas: Canvas, rect: RectF, color: Int) =
        Icons.draw(context, canvas, R.drawable.kb_delete, rect.centerX(), rect.centerY(), rowHeight * 0.5f, color)

    private fun globeIcon(canvas: Canvas, rect: RectF, color: Int) =
        Icons.draw(context, canvas, R.drawable.kb_language, rect.centerX(), rect.centerY(), rowHeight * 0.5f, color)

    private fun enterIcon(canvas: Canvas, rect: RectF, color: Int) {
        val s = iconScale()
        val cx = rect.centerX()
        val cy = rect.centerY()
        iconPaint.color = color
        path.reset()
        when (enterAction) {
            EditorInfo.IME_ACTION_SEARCH -> {
                canvas.drawCircle(cx - s * 0.3f, cy - s * 0.3f, s * 0.8f, iconPaint)
                canvas.drawLine(cx + s * 0.3f, cy + s * 0.3f, cx + s * 1.1f, cy + s * 1.1f, iconPaint)
                return
            }
            EditorInfo.IME_ACTION_DONE -> {
                path.moveTo(cx - s * 1.1f, cy)
                path.lineTo(cx - s * 0.3f, cy + s * 0.8f)
                path.lineTo(cx + s * 1.2f, cy - s * 0.8f)
            }
            EditorInfo.IME_ACTION_NONE -> {
                // Return: down, then back to the left with an arrowhead.
                path.moveTo(cx + s * 1.2f, cy - s)
                path.lineTo(cx + s * 1.2f, cy + s * 0.4f)
                path.lineTo(cx - s * 1.2f, cy + s * 0.4f)
                path.moveTo(cx - s * 0.5f, cy - s * 0.3f)
                path.lineTo(cx - s * 1.2f, cy + s * 0.4f)
                path.lineTo(cx - s * 0.5f, cy + s * 1.1f)
            }
            else -> {
                // Go, Send, Next: an arrow forward.
                path.moveTo(cx - s * 1.2f, cy)
                path.lineTo(cx + s * 1.2f, cy)
                path.moveTo(cx + s * 0.4f, cy - s * 0.8f)
                path.lineTo(cx + s * 1.2f, cy)
                path.lineTo(cx + s * 0.4f, cy + s * 0.8f)
            }
        }
        canvas.drawPath(path, iconPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val i = event.actionIndex
        val id = event.getPointerId(i)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                if (swiping >= 0) return true
                // Another finger down finishes the key under the first one, as typing with two thumbs does.
                if (event.actionMasked == MotionEvent.ACTION_POINTER_DOWN) for (other in down.keys.toList()) release(other)
                val x = event.getX(i)
                val y = event.getY(i)
                val hit = keyAt(x, y) ?: return true
                down[id] = hit
                downAt[id] = x to y
                heldDone = false
                cursorFrom = Float.NaN
                if (vibrate) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                startHold(hit.first)
                when (hit.first.kind) {
                    Key.Kind.LETTER -> showPreview(hit, if (shift != Shift.OFF && language.cased) hit.first.label.uppercase() else hit.first.label)
                    Key.Kind.TEXT -> showPreview(hit, hit.first.label)
                    else -> showPreview(null)
                }
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> {
                if (swiping >= 0) {
                    val p = event.findPointerIndex(swiping)
                    if (p >= 0) {
                        for (h in 0 until event.historySize) addSwipePoint(event.getHistoricalX(p, h), event.getHistoricalY(p, h))
                        addSwipePoint(event.getX(p), event.getY(p))
                        invalidate()
                    }
                } else if (down.size == 1 && down.values.first().first.kind == Key.Kind.SPACE) {
                    slideOnSpace(event)
                } else if (swipeEnabled && down.size == 1) {
                    startSwipeIfMoved(event)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                showPreview(null)
                // A quick slide on the space bar may end before a move is reported.
                if (down.size == 1 && down[id]?.first?.kind == Key.Kind.SPACE) slideOnSpace(event)
                if (id == swiping) finishSwipe() else if (swiping < 0) release(id)
                invalidate()
            }
            MotionEvent.ACTION_CANCEL -> {
                showPreview(null)
                down.clear()
                downAt.clear()
                swiping = -1
                cursorFrom = Float.NaN
                stopHold()
                invalidate()
            }
        }
        return true
    }

    /**
     * A finger on a letter that has slid most of a key away starts a swipe, as on Gboard; a
     * small slide is still a tap.
     */
    private fun startSwipeIfMoved(event: MotionEvent) {
        val (id, hit) = down.entries.first().let { it.key to it.value }
        if (hit.first.kind != Key.Kind.LETTER || heldDone || page != Layouts.Page.LETTERS) return
        val p = event.findPointerIndex(id)
        if (p < 0) return
        val (x0, y0) = downAt[id] ?: return
        val unit = (width - gap) / 10f
        if (hypot(event.getX(p) - x0, event.getY(p) - y0) < unit * 0.8f) return
        stopHold()
        showPreview(null)
        swiping = id
        down.clear()
        downAt.remove(id)
        swipeX.clear()
        swipeY.clear()
        addSwipePoint(x0, y0)
        for (h in 0 until event.historySize) addSwipePoint(event.getHistoricalX(p, h), event.getHistoricalY(p, h))
        addSwipePoint(event.getX(p), event.getY(p))
        invalidate()
    }

    /**
     * Sliding a finger along the space bar moves the cursor, a character for every half key, as
     * on Gboard. A small slide is still a press.
     */
    private fun slideOnSpace(event: MotionEvent) {
        val id = down.keys.first()
        val p = event.findPointerIndex(id)
        if (p < 0) return
        val x = event.getX(p)
        val step = (width - gap) / 20f
        if (cursorFrom.isNaN()) {
            val (x0, _) = downAt[id] ?: return
            // Sliding at all isn't holding: the keyboard list doesn't open.
            if (kotlin.math.abs(x - x0) > step * 0.5f) stopHold()
            if (kotlin.math.abs(x - x0) < step * 1.5f) return
            stopHold()
            heldDone = true
            cursorFrom = x0
        }
        val by = ((x - cursorFrom) / step).toInt()
        if (by != 0) {
            cursorFrom += by * step
            listener?.onMoveCursor(by)
        }
    }

    private fun addSwipePoint(x: Float, y: Float) {
        swipeX += x
        swipeY += y
    }

    private fun finishSwipe() {
        swiping = -1
        val x = swipeX.toFloatArray()
        val y = swipeY.toFloatArray()
        swipeX.clear()
        swipeY.clear()
        listener?.onSwipe(x, y, keyPositions())
    }

    /** Where the letter keys are, for reading a swipe. */
    private fun keyPositions(): KeyPositions {
        val keys = KeyPositions((width - gap) / 10f)
        for ((key, r) in placed) if (key.kind == Key.Kind.LETTER) keys.put(key.char, r.centerX(), r.centerY())
        return keys
    }

    /** Delete repeats while held; the language key and space bar have something held. */
    private fun startHold(key: Key) {
        stopHold()
        when (key.kind) {
            Key.Kind.DELETE -> {
                listener?.onKey(Key.Kind.DELETE)
                val repeat = object : Runnable {
                    override fun run() {
                        listener?.onKey(Key.Kind.DELETE)
                        handler.postDelayed(this, 60)
                    }
                }
                repeating = repeat
                handler.postDelayed(repeat, 400)
            }
            Key.Kind.LETTER -> key.hold?.let { digit ->
                val hold = Runnable {
                    heldDone = true
                    if (vibrate) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    preview?.let { showPreview(it, digit, held = true) }
                    listener?.onText(digit)
                }
                held = hold
                handler.postDelayed(hold, 400)
            }
            Key.Kind.LANGUAGE, Key.Kind.SPACE -> {
                val hold = Runnable {
                    heldDone = true
                    listener?.onLanguageHeld()
                }
                held = hold
                handler.postDelayed(hold, 500)
            }
            else -> Unit
        }
    }

    private fun stopHold() {
        repeating?.let(handler::removeCallbacks)
        held?.let(handler::removeCallbacks)
        repeating = null
        held = null
    }

    private fun release(id: Int) {
        val (key, rect) = down.remove(id) ?: return
        val (x, y) = downAt.remove(id) ?: (rect.centerX() to rect.centerY())
        stopHold()
        if (heldDone) return
        val l = listener ?: return
        when (key.kind) {
            Key.Kind.LETTER -> {
                val meant = meant(key, x, y)
                val c = if (shift != Shift.OFF && language.cased) meant.char.uppercaseChar() else meant.char
                l.onLetter(c, near(meant, x, y))
            }
            Key.Kind.TEXT -> l.onText(key.label)
            Key.Kind.DELETE, Key.Kind.GAP -> Unit
            else -> l.onKey(key.kind)
        }
    }

    private fun keyAt(x: Float, y: Float): Pair<Key, RectF>? {
        // The key whose area (with the gaps around it) has the touch, or else the nearest.
        return placed.firstOrNull { (_, r) -> x >= r.left - gap / 2 && x <= r.right + gap / 2 && y >= r.top - gap / 2 && y <= r.bottom + gap / 2 }
            ?: placed.minByOrNull { (_, r) -> hypot(x - r.centerX(), y - r.centerY()) }
    }

    /**
     * The key a touch on [key] at [x], [y] was most likely meant for: [key], or a letter next to it
     * when the touch is near their edge, the word being typed needs that letter, and it hardly
     * ever has this one. Fingers are wide; keys for likely letters are a little bigger, as on
     * the iPhone.
     */
    private fun meant(key: Key, x: Float, y: Float): Key {
        if (likely.isEmpty()) return key
        val here = likely[Letters.fold(key.char)] ?: 0f
        if (here >= 0.1f) return key
        val unit = (width - gap) / 10f
        var best = key
        var bestOdds = 0f
        for ((other, r) in placed) {
            if (other === key || other.kind != Key.Kind.LETTER) continue
            val d = hypot((x - r.centerX()) / unit, (y - r.centerY()) / rowHeight * 1.2f)
            if (d > EDGE) continue
            val odds = likely[Letters.fold(other.char)] ?: continue
            if (odds > bestOdds && odds > 4 * (here + 0.02f)) { best = other; bestOdds = odds }
        }
        return best
    }

    /** The letters near a touch at [x], [y] on [key], each with how far it is: 2 close by, up to 4. */
    private fun near(key: Key, x: Float, y: Float): List<Pair<Char, Int>> {
        val unit = (width - gap) / 10f
        val out = ArrayList<Pair<Char, Int>>()
        for ((other, r) in placed) {
            if (other === key || other.kind != Key.Kind.LETTER) continue
            // Distance in key widths, with rows counting a bit more than columns.
            val d = hypot((x - r.centerX()) / unit, (y - r.centerY()) / rowHeight * 1.2f)
            if (d < 1.7f) out += other.char to (1 + (d * 1.6f).roundToInt()).coerceIn(2, 4)
        }
        return out
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        stopHold()
    }
}

/** How near another key's center (in key widths) a touch can be read as that key, when it's far likelier. A touch on a key is at least half a key from its neighbors. */
private const val EDGE = 0.72f

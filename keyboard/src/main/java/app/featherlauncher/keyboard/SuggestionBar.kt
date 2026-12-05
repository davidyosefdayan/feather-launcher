package app.featherlauncher.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/**
 * The strip above the keys, laid out as on Gboard.
 *
 * With the keys on the screen: emoji on the left (and settings, while nothing's typed), the mic
 * on the right, and between them three words at a time with lines between them. With nothing
 * typed, it shows what was just copied, to paste.
 *
 * Typing with the number keys: what they type on the left (T9 · English), then the words, or a
 * hint. The words go in reading order (right to left in Hebrew), so Left and Right move the way
 * they point.
 *
 * Either way, small arrows show there are more words: Left and Right bring them in on the keypad,
 * and on the screen the words scroll sideways, or an arrow is touched.
 *
 * With the emoji showing: a box to search them. While searching: what's typed, and beside it the
 * emoji found, to touch.
 *
 * During voice typing: a mic and what's happening.
 */
class SuggestionBar(context: Context) : View(context) {
    enum class Tool { EMOJI, VOICE, SETTINGS, SEARCH, BACK }

    interface Listener {
        fun onChoice(index: Int)
        /** A word was held: to stop suggesting it. */
        fun onChoiceHeld(index: Int) {}
        /** The label on the left (what the number keys type) was touched. */
        fun onStatus()
        fun onTool(tool: Tool)
        /** The message (voice typing) was touched. */
        fun onMessage()
        /** The copied text was touched, to paste it. */
        fun onClip()
    }

    /** What the bar shows. */
    data class Content(
        val choices: List<String> = emptyList(),
        /** The choice that goes in on Space: bold. */
        val picked: Int = -1,
        /** The choice that's the letters as typed, shown in quotes, or -1. */
        val typed: Int = -1,
        /** Typing with the number keys: the label on the left and a box around [picked]. */
        val status: String? = null,
        /** Said in the middle when there are no choices (number keys). */
        val hint: String? = null,
        /** The keys are on the screen: the emoji and settings buttons, and the mic. */
        val keys: Boolean = false,
        /** Voice typing can be used. */
        val voice: Boolean = false,
        /** Text copied a moment ago, offered to paste when nothing's typed. */
        val clip: String? = null,
        /** Replaces everything: voice typing. */
        val message: String? = null,
        /** The emoji are showing in place of the keys: a box to search them. */
        val emojiOpen: Boolean = false,
        /** Searching emoji: what's typed, and the emoji found. */
        val search: String? = null,
        val found: List<String> = emptyList(),
        val rightToLeft: Boolean = false,
    )

    var listener: Listener? = null
    var colors = KeyboardColors.default(false)
        set(value) { field = value; invalidate() }

    private var content = Content()

    private val density = resources.displayMetrics.density
    private val pad = 10 * density
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.8f * density; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    /** What can be touched, and where. */
    private val targets = ArrayList<Pair<RectF, () -> Unit>>()

    /** How far the words are scrolled, in words. */
    private var offset = 0f
    private var maxOffset = 0f
    /** The width of a word's place, and where the words are, for scrolling them with a finger. */
    private var share = 0f
    private val wordsArea = RectF()

    var barHeight = (38 * density).roundToInt()
        set(value) { if (field != value) { field = value; requestLayout() } }

    fun show(content: Content) {
        if (this.content == content) return
        if (content.choices != this.content.choices) offset = 0f
        this.content = content
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), barHeight)
    }

    private fun centerY(paint: Paint) = barHeight / 2f - (paint.descent() + paint.ascent()) / 2

    private fun target(r: RectF, action: () -> Unit) { targets += r to action }

    override fun onDraw(canvas: Canvas) {
        fill.color = colors.background
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        textPaint.textSize = barHeight * 0.42f
        statusPaint.textSize = barHeight * 0.32f
        targets.clear()
        holdTargets.clear()
        val c = content
        val l = listener
        val h = barHeight.toFloat()

        c.message?.let {
            // Voice typing: the mic stays where it's touched, on the right, lit up in a filled
            // circle of the accent color so it's clear it's on, with what's happening beside it.
            val m = RectF(width - h * 1.2f, 0f, width.toFloat(), h)
            fill.color = colors.accent
            canvas.drawCircle(m.centerX(), m.centerY(), h * 0.42f, fill)
            mic(canvas, m.centerX(), m.centerY(), colors.onAccent)
            textPaint.color = colors.text
            textPaint.typeface = Typeface.DEFAULT
            canvas.drawText(ellipsize(it, m.left - pad * 2), m.left / 2f, centerY(textPaint), textPaint)
            target(RectF(0f, 0f, width.toFloat(), h)) { l?.onMessage() }
            return
        }

        if (c.search != null) return drawSearch(canvas, c.search, c.found)

        var left = 0f
        var right = width.toFloat()
        if (c.keys) {
            // Emoji on the left (marked while they're showing), the mic on the right.
            val r = RectF(0f, 0f, h * 1.2f, h)
            if (c.emojiOpen) {
                fill.color = colors.selected
                canvas.drawCircle(r.centerX(), r.centerY(), h * 0.4f, fill)
            }
            smiley(canvas, r.centerX(), r.centerY(), colors.textSecondary)
            target(r) { l?.onTool(Tool.EMOJI) }
            left = r.right
            // Settings beside it while there's nothing else to show.
            if (!c.emojiOpen && c.choices.isEmpty()) {
                val g = RectF(left, 0f, left + h * 1.2f, h)
                gear(canvas, g.centerX(), g.centerY(), colors.textSecondary)
                target(g) { l?.onTool(Tool.SETTINGS) }
            }
            if (c.voice) {
                val m = RectF(width - h * 1.2f, 0f, width.toFloat(), h)
                mic(canvas, m.centerX(), m.centerY(), colors.textSecondary)
                target(m) { l?.onTool(Tool.VOICE) }
                right = m.left
            }
        }
        c.status?.let { s ->
            val w = statusPaint.measureText(s) + pad * 1.5f
            val r = RectF(left, 0f, left + w, h)
            statusPaint.color = colors.accent
            canvas.drawText(s, r.centerX(), centerY(statusPaint), statusPaint)
            target(r) { l?.onStatus() }
            left += w
        }

        when {
            c.emojiOpen -> drawSearchBox(canvas, left, right, null)
            c.choices.isNotEmpty() -> drawChoices(canvas, left, right)
            c.clip != null -> drawClip(canvas, left, right, c.clip)
            c.hint != null -> {
                textPaint.color = colors.textSecondary
                textPaint.typeface = Typeface.DEFAULT
                textPaint.textSize = barHeight * 0.32f
                canvas.drawText(ellipsize(c.hint, right - left - pad), (left + right) / 2, centerY(textPaint), textPaint)
            }
        }
    }

    /**
     * Three choices at a time (fewer when they're long), in reading order with lines between. The
     * picked one, what Space puts in, is bold in a box, the same on the keys and the keypad; Left
     * and Right move it, and the words scroll to keep it in view. Arrows show there are more.
     */
    private fun drawChoices(canvas: Canvas, left: Float, right: Float) {
        val c = content
        val h = barHeight.toFloat()
        val n = c.choices.size
        textPaint.textSize = barHeight * 0.42f
        // Room for the arrows when there are more words than are shown.
        val arrow = h * 0.5f
        fun room(count: Int) = right - left - if (n > count) arrow * 2 else 0f
        var count = minOf(3, n)
        while (count > 1 && c.choices.any { measure(label(it)) + pad * 2 > room(count) / count }) count--
        val inset = if (n > count) arrow else 0f
        val start = left + inset
        val end = right - inset
        share = (end - start) / count
        wordsArea.set(start, 0f, end, h)
        maxOffset = (n - count).toFloat().coerceAtLeast(0f)
        val box = c.picked >= 0
        if (box && !dragging) {
            if (c.picked < offset) offset = c.picked.toFloat()
            if (c.picked > offset + count - 1) offset = (c.picked - count + 1).toFloat()
        }
        offset = offset.coerceIn(0f, maxOffset)

        canvas.save()
        canvas.clipRect(start, 0f, end, h)
        val from = offset.toInt()
        val to = minOf(n - 1, kotlin.math.ceil(offset + count).toInt())
        for (i in from..to) {
            val at = i - offset
            val x = if (c.rightToLeft) end - (at + 1) * share else start + at * share
            val r = RectF(x, 0f, x + share, h)
            if (i == c.picked && box) {
                fill.color = colors.selected
                val gap = 4 * density
                canvas.drawRoundRect(r.left + gap, r.top + gap, r.right - gap, r.bottom - gap, 8 * density, 8 * density, fill)
            }
            textPaint.color = colors.text
            textPaint.typeface = if (i == c.picked) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            canvas.drawText(ellipsize(label(c.choices[i], i == c.typed), share - pad), r.centerX(), centerY(textPaint), textPaint)
            // Only a word mostly in view can be touched.
            if (at > -0.5f && at < count - 0.5f) {
                val shown = RectF(maxOf(r.left, start), 0f, minOf(r.right, end), h)
                target(shown) { listener?.onChoice(i) }
                holdTargets += shown to i
            }
            // A line between words.
            if (i > 0) {
                fill.color = colors.textSecondary
                fill.alpha = 60
                val lx = if (c.rightToLeft) r.right else r.left
                canvas.drawRect(lx - density / 2, h * 0.28f, lx + density / 2, h * 0.72f, fill)
                fill.alpha = 255
            }
        }
        canvas.restore()

        if (inset == 0f) return
        textPaint.color = colors.textSecondary
        textPaint.typeface = Typeface.DEFAULT
        textPaint.textSize = barHeight * 0.4f
        val back = RectF(left, 0f, start, h)
        val forward = RectF(end, 0f, right, h)
        // In Hebrew the words go right to left, so the later ones are to the left.
        val earlier = if (c.rightToLeft) forward else back
        val later = if (c.rightToLeft) back else forward
        if (offset > 0.01f) {
            canvas.drawText(if (c.rightToLeft) "›" else "‹", earlier.centerX(), centerY(textPaint), textPaint)
            target(earlier) { scrollWords(-count) }
        }
        if (offset < maxOffset - 0.01f) {
            canvas.drawText(if (c.rightToLeft) "‹" else "›", later.centerX(), centerY(textPaint), textPaint)
            target(later) { scrollWords(count) }
        }
    }

    private fun scrollWords(by: Int) {
        offset = (kotlin.math.round(offset) + by).coerceIn(0f, maxOffset)
        invalidate()
    }

    /** A word, in quotes if it's the letters as typed. Curly quotes turn around in Hebrew, so it gets straight ones. */
    private fun label(word: String, typed: Boolean = false) = when {
        !typed -> word
        content.rightToLeft -> "\"$word\""
        else -> "“$word”"
    }

    private fun measure(text: String) = textPaint.measureText(text)

    /**
     * The search box: a magnifier and what's typed, or "Search emoji" before anything is. Touched,
     * it starts the search.
     */
    private fun drawSearchBox(canvas: Canvas, left: Float, right: Float, query: String?) {
        val h = barHeight.toFloat()
        val r = RectF(left + pad * 0.5f, h * 0.14f, right - pad * 0.5f, h * 0.86f)
        fill.color = colors.key
        canvas.drawRoundRect(r, r.height() / 2, r.height() / 2, fill)
        magnifier(canvas, r.left + h * 0.45f, r.centerY(), colors.textSecondary)
        textPaint.textSize = barHeight * 0.36f
        textPaint.typeface = Typeface.DEFAULT
        textPaint.textAlign = Paint.Align.LEFT
        val x = r.left + h * 0.85f
        if (query.isNullOrEmpty()) {
            textPaint.color = colors.textSecondary
            canvas.drawText("Search emoji", x, centerY(textPaint), textPaint)
        } else {
            textPaint.color = colors.text
            val shown = ellipsizeStart(query, r.right - x - pad)
            canvas.drawText(shown, x, centerY(textPaint), textPaint)
            // The cursor after what's typed.
            val cx = x + textPaint.measureText(shown) + density * 2
            fill.color = colors.accent
            canvas.drawRect(cx, h * 0.3f, cx + density * 1.5f, h * 0.7f, fill)
        }
        textPaint.textAlign = Paint.Align.CENTER
        if (query == null) target(r) { listener?.onTool(Tool.SEARCH) }
    }

    /** Searching, in one row: a way back, the search box, and the emoji found beside it. */
    private fun drawSearch(canvas: Canvas, query: String, found: List<String>) {
        val h = barHeight.toFloat()
        val back = RectF(0f, 0f, h * 1.1f, h)
        arrowBack(canvas, back.centerX(), back.centerY(), colors.textSecondary)
        target(back) { listener?.onTool(Tool.BACK) }
        val boxEnd = back.right + width * 0.36f
        drawSearchBox(canvas, back.right, boxEnd, query)
        val cell = h * 0.95f
        val left = boxEnd + pad * 0.3f
        if (found.isEmpty() && query.isNotBlank()) {
            textPaint.textSize = barHeight * 0.32f
            textPaint.typeface = Typeface.DEFAULT
            textPaint.color = colors.textSecondary
            canvas.drawText(ellipsize("No emoji found", width - left - pad), (left + width) / 2, centerY(textPaint), textPaint)
            return
        }
        textPaint.textSize = barHeight * 0.55f
        textPaint.typeface = Typeface.DEFAULT
        textPaint.color = colors.text
        val count = minOf(found.size, ((width - left) / cell).toInt())
        for (i in 0 until count) {
            val r = RectF(left + i * cell, 0f, left + (i + 1) * cell, h)
            canvas.drawText(found[i], r.centerX(), centerY(textPaint), textPaint)
            target(r) { listener?.onChoice(i) }
        }
    }

    private fun ellipsizeStart(text: String, room: Float): String {
        if (textPaint.measureText(text) <= room) return text
        var start = 0
        while (start < text.length - 1 && textPaint.measureText("…" + text.substring(start)) > room) start++
        return "…" + text.substring(start)
    }

    private fun magnifier(canvas: Canvas, cx: Float, cy: Float, color: Int) =
        Icons.draw(context, canvas, R.drawable.kb_search, cx, cy, s * 2.8f, color)

    private fun arrowBack(canvas: Canvas, cx: Float, cy: Float, color: Int) =
        Icons.draw(context, canvas, R.drawable.kb_back, cx, cy, s * 2.8f, color)

    /** What was just copied, in a rounded chip with a clipboard, to paste. */
    private fun drawClip(canvas: Canvas, left: Float, right: Float, clip: String) {
        val h = barHeight.toFloat()
        textPaint.textSize = barHeight * 0.36f
        textPaint.typeface = Typeface.DEFAULT
        val text = ellipsize(clip.replace('\n', ' '), minOf(right - left - h * 2, width * 0.5f))
        val w = textPaint.measureText(text) + h * 1.3f
        val cx = (left + right) / 2
        val r = RectF(cx - w / 2, h * 0.14f, cx + w / 2, h * 0.86f)
        fill.color = colors.key
        canvas.drawRoundRect(r, r.height() / 2, r.height() / 2, fill)
        clipboard(canvas, r.left + h * 0.42f, r.centerY(), colors.text)
        textPaint.color = colors.text
        canvas.drawText(text, r.left + h * 0.7f + textPaint.measureText(text) / 2, centerY(textPaint), textPaint)
        target(r) { listener?.onClip() }
    }

    private val s get() = barHeight * 0.22f

    private fun clipboard(canvas: Canvas, cx: Float, cy: Float, color: Int) =
        Icons.draw(context, canvas, R.drawable.kb_clipboard, cx, cy, s * 2.8f, color)

    private fun smiley(canvas: Canvas, cx: Float, cy: Float, color: Int) =
        Icons.draw(context, canvas, R.drawable.kb_emoji, cx, cy, s * 2.8f, color)

    private fun mic(canvas: Canvas, cx: Float, cy: Float, color: Int) =
        Icons.draw(context, canvas, R.drawable.kb_mic, cx, cy, s * 2.8f, color)

    private fun gear(canvas: Canvas, cx: Float, cy: Float, color: Int) =
        Icons.draw(context, canvas, R.drawable.kb_settings, cx, cy, s * 2.8f, color)

    private fun ellipsize(text: String, room: Float): String {
        if (textPaint.measureText(text) <= room) return text
        var end = text.length
        while (end > 1 && textPaint.measureText(text, 0, end) + textPaint.measureText("…") > room) end--
        return text.substring(0, end) + "…"
    }

    private val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    /** The words on the bar that can be held, with which choice each is. */
    private val holdTargets = ArrayList<Pair<RectF, Int>>()
    private var heldDone = false
    private var holdAt = -1
    private val hold = Runnable {
        if (holdAt >= 0 && !dragging) {
            heldDone = true
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            listener?.onChoiceHeld(holdAt)
        }
    }
    private var downX = 0f
    private var dragFrom = 0f
    private var dragging = false
    private var canDrag = false

    /** A touch picks what's under it; sliding along the words scrolls them. */
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                dragFrom = offset
                dragging = false
                heldDone = false
                holdAt = holdTargets.firstOrNull { it.first.contains(event.x, event.y.coerceIn(0f, height - 1f)) }?.second ?: -1
                removeCallbacks(hold)
                if (holdAt >= 0) postDelayed(hold, android.view.ViewConfiguration.getLongPressTimeout().toLong())
                canDrag = maxOffset > 0f && share > 0f && content.choices.isNotEmpty() && wordsArea.contains(event.x, event.y.coerceIn(0f, height - 1f))
            }
            MotionEvent.ACTION_MOVE -> if (canDrag) {
                val dx = event.x - downX
                if (!dragging && kotlin.math.abs(dx) > slop) {
                    dragging = true
                    removeCallbacks(hold)
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) {
                    // Words come in from the end they're read toward.
                    val way = if (content.rightToLeft) 1 else -1
                    offset = (dragFrom + way * dx / share).coerceIn(0f, maxOffset)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> if (heldDone || run { removeCallbacks(hold); false }) {
                heldDone = false
            } else if (dragging) {
                dragging = false
                offset = kotlin.math.round(offset)
                invalidate()
            } else {
                targets.firstOrNull { it.first.contains(event.x, event.y.coerceIn(0f, height - 1f)) }?.second?.invoke()
            }
            MotionEvent.ACTION_CANCEL -> if (run { removeCallbacks(hold); dragging }) {
                dragging = false
                offset = kotlin.math.round(offset)
                invalidate()
            }
        }
        return true
    }
}

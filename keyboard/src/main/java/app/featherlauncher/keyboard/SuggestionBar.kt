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
 * With the keys on the screen: a button for the tools on the left, the mic on the right, and
 * between them up to three words with lines between them. With nothing typed, it shows what was
 * just copied, to paste. With the tools open: emoji and settings.
 *
 * Typing with the number keys: what they type on the left (T9 · English), then the words, or a
 * hint. The words go in reading order (right to left in Hebrew), so Left and Right move the way
 * they point; arrows show there are more.
 *
 * With the emoji showing: a box to search them. While searching, the bar is two rows: what's
 * typed, and the emoji found, to touch.
 *
 * During voice typing: a mic and what's happening.
 */
class SuggestionBar(context: Context) : View(context) {
    enum class Tool { MENU, EMOJI, VOICE, SETTINGS, SEARCH, BACK }

    interface Listener {
        fun onChoice(index: Int)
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
        /** The keys are on the screen: the tools button and the mic. */
        val keys: Boolean = false,
        /** The tools are open in the bar. */
        val toolsOpen: Boolean = false,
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

    var barHeight = (38 * density).roundToInt()
        set(value) { if (field != value) { field = value; requestLayout() } }

    fun show(content: Content) {
        if (this.content == content) return
        val rows = (content.search != null) != (this.content.search != null)
        this.content = content
        if (rows) requestLayout()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), barHeight * (if (content.search != null) 2 else 1))
    }

    private fun centerY(paint: Paint) = barHeight / 2f - (paint.descent() + paint.ascent()) / 2

    private fun target(r: RectF, action: () -> Unit) { targets += r to action }

    override fun onDraw(canvas: Canvas) {
        fill.color = colors.background
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fill)
        textPaint.textSize = barHeight * 0.42f
        statusPaint.textSize = barHeight * 0.32f
        targets.clear()
        val c = content
        val l = listener
        val h = barHeight.toFloat()

        c.message?.let {
            // Voice typing: a mic in the accent color and what's happening.
            mic(canvas, pad + barHeight * 0.25f, h / 2, colors.accent)
            textPaint.color = colors.text
            textPaint.typeface = Typeface.DEFAULT
            canvas.drawText(ellipsize(it, width - pad * 4 - barHeight), width / 2f, centerY(textPaint), textPaint)
            target(RectF(0f, 0f, width.toFloat(), h)) { l?.onMessage() }
            return
        }

        if (c.search != null) return drawSearch(canvas, c.search, c.found)

        var left = 0f
        var right = width.toFloat()
        if (c.keys) {
            // The tools button on the left, the mic on the right.
            val r = RectF(0f, 0f, h * 1.2f, h)
            if (c.toolsOpen) {
                fill.color = colors.selected
                canvas.drawCircle(r.centerX(), r.centerY(), h * 0.4f, fill)
            }
            grid(canvas, r.centerX(), r.centerY(), colors.textSecondary)
            target(r) { l?.onTool(Tool.MENU) }
            left = r.right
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
            c.toolsOpen -> drawTools(canvas, left, right)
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
     * Up to three choices, as many as fit, in reading order with lines between. The picked one is
     * bold; with the number keys it also gets a box, since Left and Right move it. Further
     * choices come into view as the picked one moves to them.
     */
    private fun drawChoices(canvas: Canvas, left: Float, right: Float) {
        val c = content
        val h = barHeight.toFloat()
        textPaint.textSize = barHeight * 0.42f
        val room = right - left
        // As many as fit, up to three, each in an equal share.
        var count = minOf(3, c.choices.size)
        while (count > 1 && c.choices.take(count).any { measure(label(it)) + pad * 2 > room / count }) count--
        // The first one shown: from the start, until the picked one is past the end.
        val first = if (c.picked < count) 0 else minOf(c.picked - count + 1, c.choices.size - count)
        val share = room / count
        val box = c.status != null
        for (slot in 0 until count) {
            val i = first + slot
            if (i >= c.choices.size) break
            val x = if (c.rightToLeft) right - (slot + 1) * share else left + slot * share
            val r = RectF(x, 0f, x + share, h)
            if (i == c.picked && box) {
                fill.color = colors.selected
                val inset = 4 * density
                canvas.drawRoundRect(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset, 8 * density, 8 * density, fill)
            }
            textPaint.color = colors.text
            textPaint.typeface = if (i == c.picked) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            canvas.drawText(ellipsize(label(c.choices[i], i == c.typed), share - pad), r.centerX(), centerY(textPaint), textPaint)
            target(r) { listener?.onChoice(i) }
            // A line between words.
            if (slot > 0) {
                fill.color = colors.textSecondary
                fill.alpha = 60
                val lx = if (c.rightToLeft) r.right else r.left
                canvas.drawRect(lx - density / 2, h * 0.28f, lx + density / 2, h * 0.72f, fill)
                fill.alpha = 255
            }
        }
        // Arrows when there are more choices to either side, for the number keys.
        if (box) {
            textPaint.color = colors.textSecondary
            textPaint.typeface = Typeface.DEFAULT
            textPaint.textSize = barHeight * 0.36f
            val before = first > 0
            val after = first + count < c.choices.size
            val startX = if (c.rightToLeft) right - pad * 0.4f else left + pad * 0.4f
            val endX = if (c.rightToLeft) left + pad * 0.4f else right - pad * 0.4f
            if (before) canvas.drawText(if (c.rightToLeft) "›" else "‹", startX, centerY(textPaint), textPaint)
            if (after) canvas.drawText(if (c.rightToLeft) "‹" else "›", endX, centerY(textPaint), textPaint)
        }
    }

    private fun label(word: String, typed: Boolean = false) = if (typed) "“$word”" else word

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

    /** Searching: a way back and the search box on top, the emoji found below. */
    private fun drawSearch(canvas: Canvas, query: String, found: List<String>) {
        val h = barHeight.toFloat()
        val back = RectF(0f, 0f, h * 1.2f, h)
        arrowBack(canvas, back.centerX(), back.centerY(), colors.textSecondary)
        target(back) { listener?.onTool(Tool.BACK) }
        drawSearchBox(canvas, back.right, width.toFloat(), query)
        val cell = h * 1.1f
        textPaint.textSize = barHeight * 0.6f
        textPaint.typeface = Typeface.DEFAULT
        textPaint.color = colors.text
        if (found.isEmpty() && query.isNotBlank()) {
            textPaint.textSize = barHeight * 0.34f
            textPaint.color = colors.textSecondary
            canvas.drawText("No emoji found", width / 2f, h + centerY(textPaint), textPaint)
            return
        }
        val count = minOf(found.size, (width / cell).toInt())
        for (i in 0 until count) {
            val r = RectF(i * cell, h, (i + 1) * cell, h * 2)
            canvas.drawText(found[i], r.centerX(), h + centerY(textPaint), textPaint)
            target(r) { listener?.onChoice(i) }
        }
    }

    private fun ellipsizeStart(text: String, room: Float): String {
        if (textPaint.measureText(text) <= room) return text
        var start = 0
        while (start < text.length - 1 && textPaint.measureText("…" + text.substring(start)) > room) start++
        return "…" + text.substring(start)
    }

    private fun magnifier(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        iconPaint.color = color
        canvas.drawCircle(cx - s * 0.2f, cy - s * 0.2f, s * 0.55f, iconPaint)
        canvas.drawLine(cx + s * 0.2f, cy + s * 0.2f, cx + s * 0.7f, cy + s * 0.7f, iconPaint)
    }

    private fun arrowBack(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        iconPaint.color = color
        canvas.drawLine(cx - s * 0.8f, cy, cx + s * 0.8f, cy, iconPaint)
        canvas.drawLine(cx - s * 0.8f, cy, cx - s * 0.2f, cy - s * 0.6f, iconPaint)
        canvas.drawLine(cx - s * 0.8f, cy, cx - s * 0.2f, cy + s * 0.6f, iconPaint)
    }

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

    /** Emoji and settings, spread across the bar. */
    private fun drawTools(canvas: Canvas, left: Float, right: Float) {
        val list = listOf(Tool.EMOJI, Tool.SETTINGS)
        val w = (right - left) / list.size
        list.forEachIndexed { i, tool ->
            val r = RectF(left + i * w, 0f, left + (i + 1) * w, barHeight.toFloat())
            when (tool) {
                Tool.EMOJI -> smiley(canvas, r.centerX(), r.centerY(), colors.textSecondary)
                else -> gear(canvas, r.centerX(), r.centerY(), colors.textSecondary)
            }
            target(r) { listener?.onTool(tool) }
        }
    }

    private val s get() = barHeight * 0.22f

    private fun grid(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        fill.color = color
        val d = s * 0.55f
        val r = s * 0.42f
        for (dx in listOf(-d, d)) for (dy in listOf(-d, d)) {
            canvas.drawRoundRect(cx + dx - r, cy + dy - r, cx + dx + r, cy + dy + r, r * 0.4f, r * 0.4f, fill)
        }
    }

    private fun clipboard(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        iconPaint.color = color
        val w = s * 0.7f
        val h = s * 0.9f
        canvas.drawRoundRect(cx - w, cy - h, cx + w, cy + h, s * 0.15f, s * 0.15f, iconPaint)
        canvas.drawLine(cx - w * 0.45f, cy - h * 0.15f, cx + w * 0.45f, cy - h * 0.15f, iconPaint)
        canvas.drawLine(cx - w * 0.45f, cy + h * 0.35f, cx + w * 0.2f, cy + h * 0.35f, iconPaint)
        canvas.drawLine(cx - w * 0.35f, cy - h, cx + w * 0.35f, cy - h, iconPaint)
    }

    private fun smiley(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        iconPaint.color = color
        canvas.drawCircle(cx, cy, s, iconPaint)
        fill.color = color
        canvas.drawCircle(cx - s * 0.35f, cy - s * 0.25f, s * 0.11f, fill)
        canvas.drawCircle(cx + s * 0.35f, cy - s * 0.25f, s * 0.11f, fill)
        canvas.drawArc(cx - s * 0.5f, cy - s * 0.3f, cx + s * 0.5f, cy + s * 0.55f, 20f, 140f, false, iconPaint)
    }

    private fun mic(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        iconPaint.color = color
        canvas.drawRoundRect(cx - s * 0.4f, cy - s * 1.05f, cx + s * 0.4f, cy + s * 0.3f, s * 0.4f, s * 0.4f, iconPaint)
        canvas.drawArc(cx - s * 0.75f, cy - s * 0.6f, cx + s * 0.75f, cy + s * 0.65f, 0f, 180f, false, iconPaint)
        canvas.drawLine(cx, cy + s * 0.65f, cx, cy + s * 1.05f, iconPaint)
    }

    private fun gear(canvas: Canvas, cx: Float, cy: Float, color: Int) {
        iconPaint.color = color
        canvas.drawCircle(cx, cy, s * 0.38f, iconPaint)
        canvas.drawCircle(cx, cy, s * 0.8f, iconPaint)
        for (i in 0 until 8) {
            val a = Math.toRadians(i * 45.0)
            val c = Math.cos(a).toFloat()
            val n = Math.sin(a).toFloat()
            canvas.drawLine(cx + c * s * 0.8f, cy + n * s * 0.8f, cx + c * s * 1.1f, cy + n * s * 1.1f, iconPaint)
        }
    }

    private fun ellipsize(text: String, room: Float): String {
        if (textPaint.measureText(text) <= room) return text
        var end = text.length
        while (end > 1 && textPaint.measureText(text, 0, end) + textPaint.measureText("…") > room) end--
        return text.substring(0, end) + "…"
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_UP) return true
        targets.firstOrNull { it.first.contains(event.x, event.y.coerceIn(0f, height - 1f)) }?.second?.invoke()
        return true
    }
}

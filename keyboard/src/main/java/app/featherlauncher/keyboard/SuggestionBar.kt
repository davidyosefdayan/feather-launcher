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
 * The strip above the keys. While a word is typed: the words to choose from, with the picked
 * one marked. Otherwise, with the number keys: what they type (T9 · English) and a hint; with
 * the keys on the screen: buttons for emoji, voice typing and settings. During voice typing:
 * what's being heard.
 */
class SuggestionBar(context: Context) : View(context) {
    enum class Tool { EMOJI, VOICE, SETTINGS }

    interface Listener {
        fun onChoice(index: Int)
        /** The label on the left (what the number keys type) was touched. */
        fun onStatus()
        fun onTool(tool: Tool)
        /** The message (voice typing) was touched. */
        fun onMessage()
    }

    var listener: Listener? = null
    var colors = KeyboardColors.default(false)
        set(value) { field = value; invalidate() }

    private var choices: List<String> = emptyList()
    private var picked = -1
    private var status: String? = null
    private var hint: String? = null
    private var tools: List<Tool> = emptyList()
    private var message: String? = null

    private val density = resources.displayMetrics.density
    private val pad = 12 * density
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.8f * density; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val cells = ArrayList<RectF>()
    private val toolCells = ArrayList<Pair<Tool, RectF>>()
    private var statusCell: RectF? = null
    var barHeight = (38 * density).roundToInt()
        set(value) { if (field != value) { field = value; requestLayout() } }

    /**
     * Shows [choices] (with [picked] marked), or when there are none, [hint] or the [tools].
     * [status] is the label on the left; [message] replaces everything (voice typing).
     */
    fun show(choices: List<String>, picked: Int, status: String?, hint: String?, tools: List<Tool>, message: String? = null) {
        if (this.choices == choices && this.picked == picked && this.status == status && this.hint == hint &&
            this.tools == tools && this.message == message) return
        this.choices = choices
        this.picked = picked
        this.status = status
        this.hint = hint
        this.tools = tools
        this.message = message
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), barHeight)
    }

    private fun centerY(paint: Paint) = barHeight / 2f - (paint.descent() + paint.ascent()) / 2

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(colors.background)
        textPaint.textSize = barHeight * 0.42f
        statusPaint.textSize = barHeight * 0.32f
        cells.clear()
        toolCells.clear()
        statusCell = null

        message?.let {
            // Voice typing: a microphone in the accent color and what's heard.
            mic(canvas, pad + barHeight * 0.25f, barHeight / 2f, colors.accent)
            textPaint.color = colors.text
            textPaint.typeface = Typeface.DEFAULT
            canvas.drawText(ellipsize(it, width - pad * 4 - barHeight), width / 2f, centerY(textPaint), textPaint)
            return
        }

        var left = 0f
        status?.let { s ->
            val w = statusPaint.measureText(s) + pad * 1.5f
            val r = RectF(left, 0f, left + w, barHeight.toFloat())
            statusCell = r
            statusPaint.color = colors.accent
            canvas.drawText(s, r.centerX(), centerY(statusPaint), statusPaint)
            left += w
        }

        if (choices.isEmpty()) {
            when {
                tools.isNotEmpty() -> drawTools(canvas, left)
                hint != null -> {
                    textPaint.color = colors.textSecondary
                    textPaint.typeface = Typeface.DEFAULT
                    val size = textPaint.textSize
                    textPaint.textSize = barHeight * 0.32f
                    val room = width - left - pad
                    canvas.drawText(ellipsize(hint!!, room), left + (width - left) / 2f, centerY(textPaint), textPaint)
                    textPaint.textSize = size
                }
            }
            return
        }

        // Each word gets an equal share if they fit, as Gboard's three; longer lists are cut
        // to what fits, keeping the picked one in view.
        val widths = choices.map { textPaint.measureText(it) + pad * 2 }
        val room = width - left
        val share = room / minOf(choices.size, 3)
        var first = 0
        while (first < picked && (first..picked).sumOf { maxOf(widths[it], share).toDouble() } > room) first++
        var x = left
        for (i in choices.indices) {
            if (i < first) { cells += RectF(); continue }
            val w = maxOf(widths[i], share)
            if (x + w > width + 0.5f && i > first) break
            val r = RectF(x, 0f, minOf(x + w, width.toFloat()), barHeight.toFloat())
            cells += r
            if (i == picked) {
                fill.color = colors.selected
                val inset = 4 * density
                canvas.drawRoundRect(r.left + inset, r.top + inset, r.right - inset, r.bottom - inset, 8 * density, 8 * density, fill)
            }
            textPaint.color = colors.text
            textPaint.typeface = if (i == picked) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            canvas.drawText(ellipsize(choices[i], r.width() - pad), r.centerX(), centerY(textPaint), textPaint)
            x += w
        }
    }

    /** Emoji, voice typing and settings, spread across the bar. */
    private fun drawTools(canvas: Canvas, left: Float) {
        val list = tools
        val w = (width - left) / list.size
        list.forEachIndexed { i, tool ->
            val r = RectF(left + i * w, 0f, left + (i + 1) * w, barHeight.toFloat())
            toolCells += tool to r
            val cx = r.centerX()
            val cy = r.centerY()
            when (tool) {
                Tool.EMOJI -> smiley(canvas, cx, cy, colors.textSecondary)
                Tool.VOICE -> mic(canvas, cx, cy, colors.textSecondary)
                Tool.SETTINGS -> gear(canvas, cx, cy, colors.textSecondary)
            }
        }
    }

    private val s get() = barHeight * 0.22f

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
        val x = event.x
        val l = listener ?: return true
        if (message != null) return true.also { l.onMessage() }
        if (statusCell?.let { x >= it.left && x <= it.right } == true) return true.also { l.onStatus() }
        toolCells.firstOrNull { x >= it.second.left && x <= it.second.right }?.let { return true.also { _ -> l.onTool(it.first) } }
        val i = cells.indexOfFirst { !it.isEmpty && x >= it.left && x <= it.right }
        if (i >= 0) l.onChoice(i)
        return true
    }
}

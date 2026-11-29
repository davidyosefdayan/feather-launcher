package app.featherlauncher.keyboard

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.roundToInt

/**
 * The strip above the keys: the words to choose from, with the picked one marked, and on the
 * left what the number keys type (T9 EN, abc, 123).
 */
class SuggestionBar(context: Context) : View(context) {
    interface Listener {
        fun onChoice(index: Int)
        /** The label on the left was touched. */
        fun onStatus()
    }

    var listener: Listener? = null
    var colors = KeyboardColors.default(false)
        set(value) { field = value; invalidate() }

    private var choices: List<String> = emptyList()
    private var picked = -1
    private var status: String? = null

    private val density = resources.displayMetrics.density
    private val pad = 12 * density
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val statusPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cells = ArrayList<RectF>()
    private var statusCell: RectF? = null
    var barHeight = (38 * density).roundToInt()
        set(value) { if (field != value) { field = value; requestLayout() } }

    fun show(choices: List<String>, picked: Int, status: String?) {
        if (this.choices == choices && this.picked == picked && this.status == status) return
        this.choices = choices
        this.picked = picked
        this.status = status
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), barHeight)
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(colors.background)
        textPaint.textSize = barHeight * 0.42f
        statusPaint.textSize = barHeight * 0.32f
        var left = 0f
        statusCell = null
        status?.let { s ->
            val w = statusPaint.measureText(s) + pad * 1.5f
            val r = RectF(left, 0f, left + w, barHeight.toFloat())
            statusCell = r
            statusPaint.color = colors.accent
            canvas.drawText(s, r.centerX(), r.centerY() - (statusPaint.descent() + statusPaint.ascent()) / 2, statusPaint)
            left += w
        }
        cells.clear()
        if (choices.isEmpty()) return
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
            val text = ellipsize(choices[i], r.width() - pad)
            canvas.drawText(text, r.centerX(), r.centerY() - (textPaint.descent() + textPaint.ascent()) / 2, textPaint)
            x += w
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
        if (statusCell?.let { x >= it.left && x <= it.right } == true) {
            listener?.onStatus()
            return true
        }
        val i = cells.indexOfFirst { !it.isEmpty && x >= it.left && x <= it.right }
        if (i >= 0) listener?.onChoice(i)
        return true
    }
}

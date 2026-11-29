package app.featherlauncher.keyboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import kotlin.math.ceil

/**
 * Emoji in place of the keys, as on the iPhone: one long strip that scrolls sideways, category
 * after category, each with its name above it, and a row at the bottom with the way back to
 * letters, a button for each category (Feather's icons) that jumps to it and is marked while it's
 * in view, and Delete. Recently used emoji come first. Searching is in the suggestion bar above.
 */
class EmojiPanel(context: Context) : LinearLayout(context) {
    interface Listener {
        fun onEmoji(emoji: String)
        fun onDelete()
        fun onLetters()
    }

    var listener: Listener? = null
    /** A light buzz with each emoji or Delete touched. */
    var vibrate = true
    private val density = resources.displayMetrics.density
    private val scroller = object : HorizontalScrollView(context) {
        override fun onScrollChanged(l: Int, t: Int, oldl: Int, oldt: Int) {
            super.onScrollChanged(l, t, oldl, oldt)
            grid.invalidate()
            tabs.mark(grid.categoryAt(l + width / 3))
        }
    }
    private val grid = Grid()
    private val tabs = Tabs()
    private var colors = KeyboardColors.default(false)
    private var rowHeight = (44 * density).toInt()
    private val handler = Handler(Looper.getMainLooper())

    private var categories: List<Emojis.Category> = Emojis.categories

    /** Whether this phone can draw an emoji, so ones too new for it aren't shown as boxes. */
    private val canDraw = Paint()
    private val drawable = HashMap<String, Boolean>()
    private fun drawable(e: String) = drawable.getOrPut(e) { canDraw.hasGlyph(e) }

    init {
        orientation = VERTICAL
        scroller.isHorizontalScrollBarEnabled = false
        scroller.overScrollMode = OVER_SCROLL_NEVER
        scroller.addView(grid, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(scroller)
        addView(tabs)
    }

    /** The categories with Recent first when there's anything in it. */
    private fun categories(): List<Emojis.Category> {
        val r = RecentEmoji.list(context)
        val all = if (r.isEmpty()) Emojis.categories else listOf(Emojis.Category("Recent", R.drawable.kb_recent, r)) + Emojis.categories
        return all.map { Emojis.Category(it.name, it.icon, it.emoji.filter(::drawable)) }
    }

    /** Shows the emoji in [height], the height of the keys they take the place of, so nothing moves. */
    fun show(colors: KeyboardColors, rowHeight: Int, height: Int) {
        this.colors = colors
        this.rowHeight = rowHeight
        setBackgroundColor(colors.background)
        categories = categories()
        scroller.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height - rowHeight)
        tabs.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight)
        grid.build(height - rowHeight)
        tabs.invalidate()
        scroller.scrollTo(0, 0)
        tabs.mark(0)
    }

    /** The emoji, in columns of three, category after category, drawn as far as they're seen. */
    private inner class Grid : View(context) {
        private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
        private var cell = 0f
        private var titleHeight = 0f
        /** Where each category starts, left to right. */
        private var starts = FloatArray(0)
        private var total = 0
        private val rows = 3

        fun build(height: Int) {
            titleHeight = rowHeight * 0.5f
            title.textSize = rowHeight * 0.28f
            cell = (height - titleHeight) / rows
            starts = FloatArray(categories.size)
            var x = margin()
            categories.forEachIndexed { i, c ->
                starts[i] = x
                val columns = ceil(c.emoji.size / rows.toDouble()).toInt().coerceAtLeast(1)
                // As wide as its emoji or its name, whichever is wider, then the same gap for all.
                x += maxOf(columns * cell, title.measureText(c.name) + cell * 0.1f) + cell * 0.4f
            }
            total = x.toInt()
            requestLayout()
            invalidate()
        }

        /** The space before the first category, kept when a category is jumped to. */
        private fun margin() = cell * 0.25f

        /** Where to scroll to show [category]: with the same space before it as the first one has. */
        fun start(category: Int) = (starts.getOrElse(category) { 0f } - margin()).coerceAtLeast(0f)

        /** The category at [x] along the strip. */
        fun categoryAt(x: Int): Int = starts.indexOfLast { it <= x }.coerceAtLeast(0)

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            setMeasuredDimension(total, MeasureSpec.getSize(heightMeasureSpec))
        }

        override fun onDraw(canvas: Canvas) {
            // Only what's in view: the strip is many screens wide.
            val from = scroller.scrollX - cell
            val to = scroller.scrollX + scroller.width + cell
            title.textSize = rowHeight * 0.28f
            title.color = colors.textSecondary
            paint.textSize = cell * 0.62f
            categories.forEachIndexed { i, c ->
                val x0 = starts[i]
                if (x0 > to) return@forEachIndexed
                canvas.drawText(c.name, x0 + cell * 0.1f, titleHeight * 0.72f, title)
                c.emoji.forEachIndexed { n, e ->
                    val x = x0 + (n / rows) * cell
                    if (x + cell < from || x > to) return@forEachIndexed
                    val y = titleHeight + (n % rows) * cell
                    canvas.drawText(e, x + cell / 2, y + cell / 2 - (paint.descent() + paint.ascent()) / 2, paint)
                }
            }
        }

        private var downX = 0f
        private var downY = 0f

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y }
                MotionEvent.ACTION_UP -> if (kotlin.math.abs(event.x - downX) < cell / 3 && kotlin.math.abs(event.y - downY) < cell / 3) {
                    emojiAt(event.x, event.y)?.let(::pick)
                }
            }
            return true
        }

        private fun emojiAt(x: Float, y: Float): String? {
            if (y < titleHeight) return null
            val i = categoryAt(x.toInt())
            val c = categories.getOrNull(i) ?: return null
            val column = ((x - starts[i]) / cell).toInt()
            val row = ((y - titleHeight) / cell).toInt().coerceIn(0, rows - 1)
            return c.emoji.getOrNull(column * rows + row)
        }
    }

    /** The bottom row: ABC, the categories' icons, Delete. */
    private inner class Tabs : View(context) {
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private var marked = 0
        private val cells = ArrayList<RectF>()

        fun mark(category: Int) {
            if (category == marked) return
            marked = category
            invalidate()
        }

        /** Widths: ABC and Delete 1.5, each category 1. */
        private fun layout() {
            cells.clear()
            val units = 3f + categories.size
            val unit = width / units
            var x = 0f
            cells += RectF(x, 0f, x + unit * 1.5f, height.toFloat()).also { x = it.right }
            repeat(categories.size) { cells += RectF(x, 0f, x + unit, height.toFloat()).also { x = it.right } }
            cells += RectF(x, 0f, x + unit * 1.5f, height.toFloat())
        }

        override fun onDraw(canvas: Canvas) {
            canvas.drawColor(colors.background)
            layout()
            val inset = 2 * density
            val radius = 6 * density
            val icon = rowHeight * 0.46f
            cells.forEachIndexed { i, r ->
                val inner = RectF(r.left + inset, r.top + inset * 2, r.right - inset, r.bottom - inset * 2)
                when (i) {
                    0 -> {
                        fill.color = colors.specialKey
                        canvas.drawRoundRect(inner, radius, radius, fill)
                        label.color = colors.text
                        label.textSize = rowHeight * 0.30f
                        canvas.drawText("ABC", inner.centerX(), inner.centerY() - (label.descent() + label.ascent()) / 2, label)
                    }
                    cells.lastIndex -> {
                        fill.color = colors.specialKey
                        canvas.drawRoundRect(inner, radius, radius, fill)
                        Icons.draw(context, canvas, R.drawable.kb_delete, inner.centerX(), inner.centerY(), icon, colors.text)
                    }
                    else -> {
                        val category = i - 1
                        if (category == marked) {
                            fill.color = colors.selected
                            canvas.drawRoundRect(inner, radius, radius, fill)
                        }
                        Icons.draw(context, canvas, categories[category].icon, inner.centerX(), inner.centerY(), icon,
                            if (category == marked) colors.text else colors.textSecondary)
                    }
                }
            }
        }

        private val repeat = object : Runnable {
            override fun run() {
                listener?.onDelete()
                handler.postDelayed(this, 60)
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val i = cells.indexOfFirst { it.contains(event.x, event.y.coerceIn(0f, height - 1f)) }
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> if (i == cells.lastIndex) {
                    // Delete repeats while held, as on the keys.
                    if (vibrate) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    listener?.onDelete()
                    handler.postDelayed(repeat, 400)
                }
                MotionEvent.ACTION_UP -> {
                    handler.removeCallbacks(repeat)
                    when (i) {
                        0 -> listener?.onLetters()
                        cells.lastIndex, -1 -> Unit
                        else -> {
                            scroller.smoothScrollTo(grid.start(i - 1).toInt(), 0)
                            mark(i - 1)
                        }
                    }
                }
                MotionEvent.ACTION_CANCEL -> handler.removeCallbacks(repeat)
            }
            return true
        }
    }

    private fun pick(emoji: String) {
        if (vibrate) performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        RecentEmoji.remember(context, emoji)
        listener?.onEmoji(emoji)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacksAndMessages(null)
    }
}

/** The emoji used last, newest first, kept for the Recent row and search. */
object RecentEmoji {
    private const val MAX = 32

    fun list(context: Context): List<String> =
        context.getSharedPreferences("keyboard", Context.MODE_PRIVATE).getString("recentEmoji", null)
            ?.split(' ')?.filter { it in Emojis.all }.orEmpty()

    fun remember(context: Context, emoji: String) {
        val next = (listOf(emoji) + list(context).filter { it != emoji }).take(MAX)
        context.getSharedPreferences("keyboard", Context.MODE_PRIVATE).edit().putString("recentEmoji", next.joinToString(" ")).apply()
    }
}

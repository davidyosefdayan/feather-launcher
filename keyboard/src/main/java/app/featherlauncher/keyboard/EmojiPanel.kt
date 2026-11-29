package app.featherlauncher.keyboard

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.AbsListView
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/**
 * Emoji in place of the keys, as on Gboard: one list to scroll through, category by category
 * under their names, and a row at the bottom with the way back to letters, a button for each
 * category that jumps to it (marked while it's in view), and Delete. Recently used emoji come
 * first. Searching is in the suggestion bar above.
 */
class EmojiPanel(context: Context) : LinearLayout(context) {
    interface Listener {
        fun onEmoji(emoji: String)
        fun onDelete()
        fun onLetters()
    }

    var listener: Listener? = null
    private val density = resources.displayMetrics.density
    private val list = ListView(context)
    private val tabs = LinearLayout(context)
    private var colors = KeyboardColors.default(false)
    private var rowHeight = (44 * density).toInt()
    private val handler = Handler(Looper.getMainLooper())

    /** A row of the list: a category's name, or a row of its emoji. */
    private class Row(val category: Int, val title: String?, val emoji: List<String>)

    private var categories: List<Emojis.Category> = Emojis.categories
    private var rows: List<Row> = emptyList()
    /** The row each category starts at. */
    private var starts = IntArray(0)
    private var columns = 8
    private var current = -1

    /** Whether this phone can draw an emoji, so ones too new for it aren't shown as boxes. */
    private val canDraw = Paint()
    private val drawable = HashMap<String, Boolean>()
    private fun drawable(e: String) = drawable.getOrPut(e) { canDraw.hasGlyph(e) }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(position: Int) = rows[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getViewTypeCount() = 2
        override fun getItemViewType(position: Int) = if (rows[position].title != null) 0 else 1
        override fun isEnabled(position: Int) = false

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val row = rows[position]
            row.title?.let { title ->
                val v = (convertView as? TextView) ?: TextView(context).apply {
                    setPadding((12 * density).toInt(), (6 * density).toInt(), 0, (2 * density).toInt())
                    setTypeface(typeface, Typeface.BOLD)
                }
                v.text = title
                v.setTextColor(colors.textSecondary)
                v.setTextSize(TypedValue.COMPLEX_UNIT_PX, rowHeight * 0.30f)
                return v
            }
            val v = (convertView as? LinearLayout) ?: LinearLayout(context).apply {
                orientation = HORIZONTAL
                repeat(columns) {
                    addView(TextView(context).apply {
                        gravity = Gravity.CENTER
                        setOnClickListener { view -> (view.tag as? String)?.let(::pick) }
                    }, LayoutParams(0, (rowHeight * 0.95f).toInt(), 1f))
                }
            }
            for (i in 0 until v.childCount) {
                val cell = v.getChildAt(i) as TextView
                val emoji = row.emoji.getOrNull(i)
                cell.text = emoji.orEmpty()
                cell.tag = emoji
                cell.isClickable = emoji != null
                cell.setTextSize(TypedValue.COMPLEX_UNIT_PX, rowHeight * 0.55f)
            }
            return v
        }
    }

    init {
        orientation = VERTICAL
        list.divider = null
        list.isVerticalScrollBarEnabled = false
        list.selector = GradientDrawable()
        list.adapter = adapter
        list.setOnScrollListener(object : AbsListView.OnScrollListener {
            override fun onScrollStateChanged(view: AbsListView?, scrollState: Int) {}
            override fun onScroll(view: AbsListView?, first: Int, visible: Int, total: Int) {
                rows.getOrNull(first)?.let { mark(it.category) }
            }
        })
        addView(list)
        tabs.orientation = HORIZONTAL
        tabs.gravity = Gravity.CENTER_VERTICAL
        addView(tabs)
    }

    private fun pick(emoji: String) {
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        RecentEmoji.remember(context, emoji)
        listener?.onEmoji(emoji)
    }

    /** The categories with Recent first when there's anything in it. */
    private fun categories(): List<Emojis.Category> {
        val r = RecentEmoji.list(context)
        return if (r.isEmpty()) Emojis.categories else listOf(Emojis.Category("Recent", "🕘", r)) + Emojis.categories
    }

    /** Shows the emoji in [height], the height of the keys they take the place of, so nothing moves. */
    fun show(colors: KeyboardColors, rowHeight: Int, height: Int) {
        this.colors = colors
        this.rowHeight = rowHeight
        setBackgroundColor(colors.background)
        list.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, height - rowHeight)
        tabs.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight)
        // As many emoji in a row as fit at about the size of a key.
        val width = resources.displayMetrics.widthPixels
        val newColumns = (width / (rowHeight * 0.95f)).toInt().coerceIn(6, 12)
        if (newColumns != columns) {
            columns = newColumns
            list.adapter = adapter
        }
        categories = categories()
        val built = ArrayList<Row>()
        starts = IntArray(categories.size)
        categories.forEachIndexed { c, category ->
            starts[c] = built.size
            built += Row(c, category.name, emptyList())
            category.emoji.filter(::drawable).chunked(columns).forEach { built += Row(c, null, it) }
        }
        rows = built
        adapter.notifyDataSetChanged()
        current = -1
        buildTabs()
        list.setSelection(0)
        mark(0)
    }

    /** Marks [category]'s button, as it's the one in view. */
    private fun mark(category: Int) {
        if (category == current) return
        current = category
        for (i in 0 until tabs.childCount) {
            val tab = tabs.getChildAt(i)
            (tab.tag as? Int)?.let { tab.background = if (it == category) rounded(colors.selected) else null }
        }
    }

    private fun buildTabs() {
        tabs.removeAllViews()
        tabs.addView(text("ABC", 0.30f, bold = true).apply {
            background = rounded(colors.specialKey)
            setOnClickListener { listener?.onLetters() }
        }, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.5f).apply { setMargins(m, m, m, m) })
        categories.forEachIndexed { i, c ->
            tabs.addView(text(c.icon, 0.42f).apply {
                tag = i
                contentDescription = c.name
                setOnClickListener {
                    list.setSelection(starts[i])
                    mark(i)
                }
            }, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { setMargins(m, m, m, m) })
        }
        tabs.addView(text("⌫", 0.40f).apply {
            background = rounded(colors.specialKey)
            contentDescription = "Delete"
            setOnTouchListener(deleteRepeat)
        }, LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.5f).apply { setMargins(m, m, m, m) })
    }

    private val m get() = (2 * density).toInt()

    /** Delete repeats while held, as on the keys. */
    private val deleteRepeat = object : OnTouchListener {
        private val repeat = object : Runnable {
            override fun run() {
                listener?.onDelete()
                handler.postDelayed(this, 60)
            }
        }

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    listener?.onDelete()
                    handler.postDelayed(repeat, 400)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> handler.removeCallbacks(repeat)
            }
            return true
        }
    }

    private fun rounded(color: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = 6 * density
    }

    private fun text(value: String, size: Float, bold: Boolean = false) = TextView(context).apply {
        text = value
        gravity = Gravity.CENTER
        setTextColor(colors.text)
        setTextSize(TypedValue.COMPLEX_UNIT_PX, rowHeight * size)
        if (bold) setTypeface(typeface, Typeface.BOLD)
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

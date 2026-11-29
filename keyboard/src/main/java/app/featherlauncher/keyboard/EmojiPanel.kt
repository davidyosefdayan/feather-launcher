package app.featherlauncher.keyboard

import android.content.Context
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.GridView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Emoji in place of the keys: a grid of one category, and a row with the way back to letters,
 * the categories and Delete. Recently used emoji come first.
 */
class EmojiPanel(context: Context) : LinearLayout(context) {
    interface Listener {
        fun onEmoji(emoji: String)
        fun onDelete()
        fun onLetters()
    }

    var listener: Listener? = null
    private val sp = context.getSharedPreferences("keyboard", Context.MODE_PRIVATE)
    private val density = resources.displayMetrics.density
    private val grid = GridView(context)
    private val tabs = LinearLayout(context)
    private var colors = KeyboardColors.default(false)
    private var rowHeight = (44 * density).toInt()
    private var category = 0
    /** The categories while the panel is open; Recent is updated the next time it opens. */
    private var categories: List<Emojis.Category> = Emojis.categories
    private var shown: List<String> = emptyList()
    private val handler = Handler(Looper.getMainLooper())

    /** Whether this phone can draw an emoji, so ones too new for it aren't shown as boxes. */
    private val canDraw = Paint()
    private val drawable = HashMap<String, Boolean>()
    private fun drawable(e: String) = drawable.getOrPut(e) { canDraw.hasGlyph(e) }

    private val adapter = object : BaseAdapter() {
        override fun getCount() = shown.size
        override fun getItem(position: Int) = shown[position]
        override fun getItemId(position: Int) = position.toLong()
        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = (convertView as? TextView) ?: TextView(context).apply {
                gravity = Gravity.CENTER
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (rowHeight * 0.95f).toInt())
            }
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, rowHeight * 0.55f)
            view.text = shown[position]
            return view
        }
    }

    init {
        orientation = VERTICAL
        grid.numColumns = GridView.AUTO_FIT
        grid.stretchMode = GridView.STRETCH_COLUMN_WIDTH
        grid.isVerticalScrollBarEnabled = false
        grid.selector = GradientDrawable()
        grid.adapter = adapter
        grid.setOnItemClickListener { _, view, position, _ ->
            val emoji = shown.getOrNull(position) ?: return@setOnItemClickListener
            view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            remember(emoji)
            listener?.onEmoji(emoji)
        }
        addView(grid)
        tabs.orientation = HORIZONTAL
        tabs.gravity = Gravity.CENTER_VERTICAL
        addView(tabs)
    }

    private val recent: List<String>
        get() = sp.getString("recentEmoji", null)?.split(' ')?.filter { it in Emojis.all }.orEmpty()

    private fun remember(emoji: String) {
        val next = (listOf(emoji) + recent.filter { it != emoji }).take(MAX_RECENT)
        sp.edit().putString("recentEmoji", next.joinToString(" ")).apply()
    }

    /** The categories with Recent first when there's anything in it. */
    private fun categories(): List<Emojis.Category> {
        val r = recent
        return if (r.isEmpty()) Emojis.categories else listOf(Emojis.Category("Recent", "🕘", r)) + Emojis.categories
    }

    fun show(colors: KeyboardColors, rowHeight: Int) {
        this.colors = colors
        this.rowHeight = rowHeight
        setBackgroundColor(colors.background)
        grid.columnWidth = (rowHeight * 0.95f).toInt()
        grid.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight * 3)
        tabs.layoutParams = LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, rowHeight)
        category = 0
        categories = categories()
        buildTabs()
        select(0)
    }

    private fun select(index: Int) {
        category = index.coerceIn(0, categories.lastIndex)
        shown = categories[category].emoji.filter(::drawable)
        adapter.notifyDataSetChanged()
        grid.setSelection(0)
        for (i in 0 until tabs.childCount) (tabs.getChildAt(i).tag as? Int)?.let { tab ->
            tabs.getChildAt(i).background = if (tab == category) rounded(colors.selected) else null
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
                setOnClickListener { select(i) }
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
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        handler.removeCallbacksAndMessages(null)
    }

    companion object {
        private const val MAX_RECENT = 32
    }
}

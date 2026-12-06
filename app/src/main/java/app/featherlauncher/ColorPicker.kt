package app.featherlauncher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View

/**
 * Any color: a square for how strong and how light it is, and a bar under it for its hue, as
 * Android's and Smart Launcher's pickers work. [onChange] gets the color as it's dragged, with
 * [done] true when the finger lifts.
 */
@SuppressLint("ViewConstructor")
class ColorPicker(context: Context, initial: Int, private val onChange: (color: Int, done: Boolean) -> Unit) : View(context) {
    private val hsv = FloatArray(3).also { Color.colorToHSV(initial, it) }
    private val square = RectF()
    private val bar = RectF()
    private val squarePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val knob = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = Ui.dp(context, 3).toFloat()
        color = Color.WHITE
    }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = Ui.dp(context, 1).toFloat()
        color = 0x40000000
    }
    private var dragging: RectF? = null

    val color get() = Color.HSVToColor(hsv)

    /** Shows [c] without telling [onChange], when a color is picked another way. */
    fun show(c: Int) {
        Color.colorToHSV(c, hsv)
        updateSquare()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, Ui.dp(context, SQUARE + GAP + BAR))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val r = Ui.dp(context, BAR) / 2f
        square.set(r, 0f, w - r, Ui.dp(context, SQUARE).toFloat())
        bar.set(r, (h - Ui.dp(context, BAR)).toFloat(), w - r, h.toFloat())
        barPaint.shader = LinearGradient(bar.left, 0f, bar.right, 0f,
            IntArray(13) { Color.HSVToColor(floatArrayOf(it * 30f % 360f, 1f, 1f)) }, null, Shader.TileMode.CLAMP)
        updateSquare()
    }

    private fun updateSquare() {
        if (square.isEmpty) return
        val hue = Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f))
        squarePaint.shader = ComposeShader(
            LinearGradient(square.left, 0f, square.right, 0f, Color.WHITE, hue, Shader.TileMode.CLAMP),
            LinearGradient(0f, square.top, 0f, square.bottom, Color.WHITE, Color.BLACK, Shader.TileMode.CLAMP),
            PorterDuff.Mode.MULTIPLY,
        )
    }

    override fun onDraw(canvas: Canvas) {
        val corner = Ui.dp(context, 16).toFloat()
        canvas.drawRoundRect(square, corner, corner, squarePaint)
        val track = Ui.dp(context, 12).toFloat()
        val cy = bar.centerY()
        canvas.drawRoundRect(bar.left, cy - track / 2, bar.right, cy + track / 2, track / 2, track / 2, barPaint)

        val r = Ui.dp(context, 11).toFloat()
        knob.color = color
        drawKnob(canvas, square.left + hsv[1] * square.width(), square.top + (1 - hsv[2]) * square.height(), r)
        knob.color = Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f))
        drawKnob(canvas, bar.left + hsv[0] / 360f * bar.width(), cy, r)
    }

    private fun drawKnob(canvas: Canvas, x: Float, y: Float, r: Float) {
        canvas.drawCircle(x, y, r, knob)
        canvas.drawCircle(x, y, r, ring)
        canvas.drawCircle(x, y, r + ring.strokeWidth / 2, shadow)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            dragging = if (event.y <= square.bottom + Ui.dp(context, GAP) / 2) square else bar
            parent.requestDisallowInterceptTouchEvent(true)
        }
        val area = dragging ?: return false
        val fx = ((event.x - area.left) / area.width()).coerceIn(0f, 1f)
        if (area === square) {
            hsv[1] = fx
            hsv[2] = 1 - ((event.y - square.top) / square.height()).coerceIn(0f, 1f)
        } else {
            hsv[0] = (fx * 360f).coerceAtMost(359.9f)
            updateSquare()
        }
        invalidate()
        val done = event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL
        if (done) dragging = null
        onChange(color, done)
        return true
    }

    private companion object {
        const val SQUARE = 168
        const val GAP = 20
        const val BAR = 28
    }
}

/** A slider from 0 to [max] in [p]'s accent. [onChange] gets the value as it's dragged, [done] on lift. */
@SuppressLint("ViewConstructor")
class Slider(context: Context, private val p: Palette, initial: Int, private val max: Int, private val step: Int = 1,
             private val onChange: (value: Int, done: Boolean) -> Unit) : View(context) {
    var value = initial.coerceIn(0, max)
        private set
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        isFocusable = true
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), Ui.dp(context, 36))
    }

    override fun onDraw(canvas: Canvas) {
        val r = Ui.dp(context, 10).toFloat()
        val cy = height / 2f
        val track = Ui.dp(context, 4).toFloat()
        val x = r + (width - 2 * r) * value / max
        paint.color = (p.text and 0xFFFFFF) or 0x26000000
        canvas.drawRoundRect(r, cy - track / 2, width - r, cy + track / 2, track / 2, track / 2, paint)
        paint.color = p.accent
        canvas.drawRoundRect(r, cy - track / 2, x, cy + track / 2, track / 2, track / 2, paint)
        canvas.drawCircle(x, cy, r, paint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        parent.requestDisallowInterceptTouchEvent(true)
        val r = Ui.dp(context, 10).toFloat()
        value = Math.round(((event.x - r) / (width - 2 * r)).coerceIn(0f, 1f) * max / step) * step
        invalidate()
        onChange(value, event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL)
        return true
    }

    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent): Boolean {
        val step = when (keyCode) {
            android.view.KeyEvent.KEYCODE_DPAD_LEFT -> -step
            android.view.KeyEvent.KEYCODE_DPAD_RIGHT -> step
            else -> return super.onKeyDown(keyCode, event)
        }
        value = (value + step).coerceIn(0, max)
        invalidate()
        onChange(value, true)
        return true
    }
}

package app.featherlauncher

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.ComposeShader
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PorterDuff
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Feather Launcher's logo: the quill, "Feather", and the handwritten "launcher" whose line runs back
 * under both words into the quill's nib. Still, or (on the welcome screen) drawn in: "Feather" rises
 * letter by letter while the quill comes in, writes "launcher" at a hand's pace, carries the line
 * back and settles where it started. [heightDp] is the logo's height; it's as wide as that allows.
 */
class FeatherLogoView(context: Context, dark: Boolean, private val heightDp: Int) : View(context) {
    private val mark = if (dark) 0xFF5CC3E4.toInt() else 0xFF0A7EA4.toInt()
    private val ink = if (dark) 0xFFFFFFFF.toInt() else 0xFF0B2530.toInt()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    /**
     * The pen's track so far, wide enough to cover the line's ink there. It's drawn into [mask], and
     * the line shows only where the mask is.
     */
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 6.5f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    /** The finished line drawn once, and the track so far: each frame shows the one through the other, in one draw. */
    private var line: Bitmap? = null
    private var mask: Bitmap? = null
    private val lineInMask = Paint(Paint.FILTER_BITMAP_FLAG)
    private val maskCanvas = Canvas()
    private var scale = 1f
    private val written = Path()
    private val pos = FloatArray(2)
    private val nib = FloatArray(2)
    private val lagged = FloatArray(2)

    /** When the drawing in started (uptime), or -1 before it has; kept by the screen so a rebuilt page carries on. */
    var startedAt = -1L
        private set
    private var firstFrameAt = -1L
    private var animating = false
    private var onReveal: (() -> Unit)? = null
    /** How far along the line the mask has the track; it only grows, so each frame adds just the new bit. */
    private var maskedTo = 0f

    init {
        contentDescription = context.getString(R.string.app_name)
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    /**
     * Draws the logo in, from [startedAt] if it already started (or from [start]), and calls [reveal]
     * as the quill comes to rest, so what's around the logo can fade in while it settles. With
     * animations off in the phone's settings, it's there at once.
     */
    fun drawIn(startedAt: Long, reveal: () -> Unit) {
        // work out the pen's timing now, not on the first frame
        val end = Writing.end
        if (!ValueAnimator.areAnimatorsEnabled() || (startedAt >= 0 && SystemClock.uptimeMillis() - startedAt >= end)) {
            reveal()
            return
        }
        this.startedAt = startedAt
        onReveal = reveal
        animating = true
        invalidate()
    }

    /** Starts the drawing in, once the screen has finished opening (if it hasn't started already). */
    fun start() {
        if (animating && startedAt < 0) {
            startedAt = SystemClock.uptimeMillis()
            invalidate()
        }
    }

    /** Shows the whole logo now, as if the drawing in had ended. */
    fun finish() {
        if (!animating) return
        animating = false
        mask = null
        line = null
        lineInMask.shader = null
        maskCanvas.setBitmap(null)
        invalidate()
        revealNow()
    }

    private fun revealNow() {
        onReveal?.invoke()
        onReveal = null
    }

    val isDrawingIn get() = animating

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val h = (heightDp * resources.displayMetrics.density).roundToInt()
        val w = (h * LogoArt.W / LogoArt.H).roundToInt()
        setMeasuredDimension(resolveSize(w + paddingLeft + paddingRight, widthMeasureSpec), resolveSize(h + paddingTop + paddingBottom, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val availW = (width - paddingLeft - paddingRight).toFloat()
        val availH = (height - paddingTop - paddingBottom).toFloat()
        scale = min(availW / LogoArt.W, availH / LogoArt.H)
        canvas.save()
        canvas.translate(paddingLeft + (availW - LogoArt.W * scale) / 2, paddingTop + (availH - LogoArt.H * scale) / 2)
        canvas.scale(scale, scale)
        if (animating) {
            // wait for [start] (the screen done opening), but not for ever
            val now = SystemClock.uptimeMillis()
            if (firstFrameAt < 0) firstFrameAt = now
            if (startedAt < 0 && now - firstFrameAt > 800) startedAt = now
            val t = if (startedAt < 0) 0f else (now - startedAt).toFloat()
            if (t >= Writing.end) {
                // the last frame is the still logo, so nothing blinks as it hands over
                drawStill(canvas)
                canvas.restore()
                finish()
                return
            }
            if (t >= Writing.revealAt) revealNow()
            drawFrame(canvas, t)
            postInvalidateOnAnimation()
        } else {
            drawStill(canvas)
        }
        canvas.restore()
    }

    private fun drawStill(canvas: Canvas) {
        fill.color = ink
        for (letter in Shapes.letters) canvas.drawPath(letter, fill)
        fill.color = mark
        canvas.drawPath(Shapes.ink, fill)
        canvas.drawPath(Shapes.quill, fill)
    }

    private fun drawFrame(canvas: Canvas, t: Float) {
        val w = Writing
        // "Feather" rises letter by letter out of its baseline
        fill.color = ink
        canvas.save()
        canvas.clipRect(-50f, -400f, LogoArt.W + 50f, LogoArt.BASELINE + 0.5f)
        Shapes.letters.forEachIndexed { i, letter ->
            val u = seg(t, STAGGER * i, RISE)
            if (u > 0f) {
                canvas.save()
                canvas.translate(0f, LogoArt.CAP * 1.12f * (1f - outBack(u, 1.25f)))
                canvas.drawPath(letter, fill)
                canvas.restore()
            }
        }
        canvas.restore()
        // the line so far
        val s = w.penAt(t - WRITE_AT)
        if (s > 0.5f) {
            val m = maskFor(scale)
            if (s > maskedTo) {
                written.reset()
                Shapes.measure.getSegment(max(0f, maskedTo - 1f), s, written, true)
                maskCanvas.setBitmap(m)
                maskCanvas.save()
                maskCanvas.scale(scale, scale)
                maskCanvas.translate(MARGIN, MARGIN)
                maskCanvas.drawPath(written, track)
                maskCanvas.restore()
                maskedTo = s
            }
            canvas.save()
            canvas.translate(-MARGIN, -MARGIN)
            canvas.scale(1f / scale, 1f / scale)
            canvas.drawRect(0f, 0f, m.width.toFloat(), m.height.toFloat(), lineInMask)
            canvas.restore()
        }
        // the quill: on its way in, then on the line, leaning a little behind the hand's movement
        nibAt(t, nib)
        var lean = 0f
        for (j in 0 until 8) {
            nibAt(t - 15f * j, pos)
            nibAt(t - 15f * j - 40f, lagged)
            lean += ((pos[0] - lagged[0]) * 0.55f - (pos[1] - lagged[1]) * 0.9f) / 8f
        }
        lean = lean.coerceIn(-8f, 8f)
        val done = seg(t, WRITE_AT + w.duration - 60f, 520f)
        val settle = -3.5f * sin(PI.toFloat() * 1.5f * done) * (1f - done).pow(2)
        val rotation = 18f * (1f - smooth(seg(t, 0f, ENTER))) + lean * (1f - smooth(done)) + settle
        fill.color = mark
        fill.alpha = (255 * seg(t, 0f, 160f)).roundToInt()
        canvas.save()
        canvas.translate(nib[0], nib[1])
        canvas.rotate(rotation)
        canvas.translate(-LogoArt.NIB_X, -LogoArt.NIB_Y)
        canvas.drawPath(Shapes.quill, fill)
        canvas.restore()
        fill.alpha = 255
    }

    private fun maskFor(scale: Float): Bitmap {
        val w = ceil((LogoArt.W + 2 * MARGIN) * scale).toInt()
        val h = ceil((LogoArt.H + 2 * MARGIN) * scale).toInt()
        mask?.let { if (it.width == w && it.height == h) return it }
        maskedTo = 0f
        val m = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
        val l = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(l).apply {
            scale(scale, scale)
            translate(MARGIN, MARGIN)
            drawPath(Shapes.ink, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = mark })
        }
        lineInMask.shader = ComposeShader(
            BitmapShader(l, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP),
            BitmapShader(m, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP),
            PorterDuff.Mode.DST_IN,
        )
        line = l
        mask = m
        return m
    }

    /** Where the nib is at time [t]: an arc in from the upper right onto the start of the line, then on the line. */
    private fun nibAt(t: Float, out: FloatArray) {
        if (t >= WRITE_AT) {
            Shapes.measure.getPosTan(Writing.penAt(t - WRITE_AT), out, null)
            return
        }
        Shapes.measure.getPosTan(0f, out, null)
        val u = inOutCubic(seg(t, 0f, ENTER))
        val sx = LogoArt.W + 110f
        val sy = out[1] - 95f
        out[0] = sx + (out[0] - sx) * u
        out[1] = sy + (out[1] - sy) * u - 26f * sin(PI.toFloat() * u) * (1f - u)
    }

    /** The logo's shapes, parsed once. */
    private object Shapes {
        val quill = parsePath(LogoArt.QUILL).apply { fillType = Path.FillType.EVEN_ODD }
        val letters = LogoArt.LETTERS.map(::parsePath)
        val ink = parsePath(LogoArt.INK)
        val measure: PathMeasure
        init {
            val n = LogoArt.CENTER.split(' ')
            val line = Path()
            n.forEachIndexed { i, pair ->
                val (x, y) = pair.split(',').map(String::toFloat)
                if (i == 0) line.moveTo(x, y) else line.lineTo(x, y)
            }
            measure = PathMeasure(line, false)
        }
    }

    /**
     * How far along the line the pen is, over time. Like a real hand, it's slower in tight curves and
     * quicker in open ones (speed follows the curve to the power of minus one third), dips into each
     * sharp turn instead of stopping, eases in at the start and into the nib at the end, and the
     * speed is smoothed so it never jumps. "launcher" takes [SCRIPT_MS]; the line back, [TAIL_MS].
     */
    private object Writing {
        val times: FloatArray
        val duration: Float
        val end: Float
        /** As the quill sweeps in for the last stretch of the line, half a second before it touches down. */
        val revealAt: Float

        init {
            val m = Shapes.measure
            val n = m.length.toInt()
            val xs = FloatArray(n + 1)
            val ys = FloatArray(n + 1)
            val p = FloatArray(2)
            for (i in 0..n) {
                m.getPosTan(i.toFloat(), p, null)
                xs[i] = p[0]; ys[i] = p[1]
            }
            val heading = FloatArray(n + 1) { i ->
                val a = max(i - 2, 0)
                val b = min(i + 2, n)
                atan2(ys[b] - ys[a], xs[b] - xs[a])
            }
            val turn = FloatArray(n + 1) { i ->
                if (i == 0) 0f else {
                    var d = heading[i] - heading[i - 1]
                    while (d > PI) d -= (2 * PI).toFloat()
                    while (d < -PI) d += (2 * PI).toFloat()
                    abs(d)
                }
            }
            val curve = average(turn, 6)
            val scriptEnd = LogoArt.SCRIPT_END.roundToInt().coerceAtMost(n)
            var speed = FloatArray(n + 1) { i ->
                val s = i.toFloat()
                var v = max(curve[i], 0.012f).pow(-1f / 3f)
                for (c in LogoArt.CUSPS) {
                    val d = abs(s - c)
                    if (d < 14f) v *= 0.3f + 0.7f * smooth(d / 14f)
                }
                // a slowly changing rhythm, so no two letters go at quite the same pace
                if (i <= scriptEnd) v *= 1f + 0.07f * sin(s / 37f) + 0.05f * sin(s / 13f + 1.7f)
                v
            }
            speed = average(average(speed, 8), 8)
            val total = n.toFloat()
            for (i in 0..n) {
                val s = i.toFloat()
                speed[i] *= (0.08f + 0.92f * smooth(clamp(s / 45f))) * (0.15f + 0.85f * smooth(clamp((total - s) / 150f)))
            }
            val raw = FloatArray(n + 1)
            for (i in 1..n) raw[i] = raw[i - 1] + 1f / speed[i]
            val a = SCRIPT_MS / raw[scriptEnd]
            val b = TAIL_MS / (raw[n] - raw[scriptEnd])
            times = FloatArray(n + 1)
            for (i in 1..n) {
                // the pace changes from the writing to the sweep back over the r's tail, not in one step
                val k = smooth(clamp((i - LogoArt.SCRIPT_END + 10f) / 140f))
                times[i] = times[i - 1] + (raw[i] - raw[i - 1]) * (a * (1 - k) + b * k)
            }
            duration = times[n]
            end = WRITE_AT + duration + 460f
            revealAt = WRITE_AT + duration - 500f
        }

        fun penAt(t: Float): Float {
            if (t <= 0f) return 0f
            if (t >= duration) return (times.size - 1).toFloat()
            var lo = 0
            var hi = times.size - 1
            while (hi - lo > 1) {
                val mid = (lo + hi) ushr 1
                if (times[mid] <= t) lo = mid else hi = mid
            }
            return lo + (t - times[lo]) / max(times[hi] - times[lo], 1e-6f)
        }

        private fun average(a: FloatArray, w: Int) = FloatArray(a.size) { i ->
            var sum = 0f
            var weight = 0f
            for (j in -w..w) {
                val k = i + j
                if (k < 0 || k >= a.size) continue
                val wt = 1f - abs(j).toFloat() / (w + 1)
                sum += a[k] * wt
                weight += wt
            }
            sum / weight
        }
    }

    private companion object {
        const val STAGGER = 60f
        const val RISE = 560f
        /** The quill comes in over this long, and starts writing as the r of "Feather" is halfway up. */
        const val ENTER = 620f
        const val WRITE_AT = ENTER
        const val SCRIPT_MS = 2300f
        const val TAIL_MS = 850f
        /** Room around the logo, in logo units, for the pen line's mask. */
        const val MARGIN = 20f

        fun clamp(x: Float) = x.coerceIn(0f, 1f)
        fun seg(t: Float, start: Float, length: Float) = clamp((t - start) / length)
        fun smooth(x: Float) = x * x * (3 - 2 * x)
        fun inOutCubic(x: Float) = if (x < 0.5f) 4 * x * x * x else 1 - (-2 * x + 2).pow(3) / 2
        fun outBack(x: Float, s: Float) = 1 + (s + 1) * (x - 1).pow(3) + s * (x - 1).pow(2)

        /** Absolute M, L, H, V, C, Q and Z commands, which is all the logo's paths use. */
        fun parsePath(d: String): Path {
            val path = Path()
            val tokens = Regex("[MLHVCQZ]|-?\\d*\\.?\\d+").findAll(d).map { it.value }.toList()
            var i = 0
            var cmd = 'M'
            var x = 0f
            var y = 0f
            fun num() = tokens[i++].toFloat()
            while (i < tokens.size) {
                val tok = tokens[i]
                if (tok[0].isLetter()) {
                    cmd = tok[0]; i++
                    if (cmd == 'Z') { path.close(); continue }
                }
                when (cmd) {
                    'M' -> { x = num(); y = num(); path.moveTo(x, y); cmd = 'L' }
                    'L' -> { x = num(); y = num(); path.lineTo(x, y) }
                    'H' -> { x = num(); path.lineTo(x, y) }
                    'V' -> { y = num(); path.lineTo(x, y) }
                    'C' -> { val x1 = num(); val y1 = num(); val x2 = num(); val y2 = num(); x = num(); y = num(); path.cubicTo(x1, y1, x2, y2, x, y) }
                    'Q' -> { val x1 = num(); val y1 = num(); x = num(); y = num(); path.quadTo(x1, y1, x, y) }
                    else -> i++
                }
            }
            return path
        }
    }
}

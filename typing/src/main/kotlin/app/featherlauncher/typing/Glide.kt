package app.featherlauncher.typing

import kotlin.math.sqrt

/** Where each letter's key is on the touch keyboard, for swiping: key centers, and how wide a key is. */
class KeyPositions(val keyWidth: Float) {
    private val index = HashMap<Char, Int>()
    internal var x = FloatArray(0)
        private set
    internal var y = FloatArray(0)
        private set

    fun put(c: Char, centerX: Float, centerY: Float) {
        val i = index.getOrPut(c) {
            x = x.copyOf(x.size + 1)
            y = y.copyOf(y.size + 1)
            x.size - 1
        }
        x[i] = centerX
        y[i] = centerY
    }

    /** The key that types [c]: itself, its small letter, or its plain form. -1 if none does. */
    internal fun of(c: Char): Int = index[c] ?: index[c.lowercaseChar()] ?: index[Letters.fold(c)] ?: -1
}

/**
 * A word swiped across the keys, read the way people swipe: the finger starts on the first
 * letter, ends on the last, and passes near every letter between in order. A finger cuts
 * corners, so up to [MAX_MISSES] letters can be only passed loosely, at a cost. Words that can be
 * followed along the path that way are scored by how close the path is to the straight lines
 * between their letters.
 */
internal class Glide(private val keys: KeyPositions, rawX: FloatArray, rawY: FloatArray) {
    /** The path with a point every quarter key, so passing a key can't be missed between points. */
    private val px: FloatArray
    private val py: FloatArray
    private val radius2: Float
    private val looseRadius2: Float
    /** The path as [SAMPLES] evenly spaced points, for comparing with a word's path. */
    private val sx: FloatArray
    private val sy: FloatArray

    init {
        val step = keys.keyWidth / 4
        val (x, y) = resample(rawX, rawY, step)
        px = x
        py = y
        val r = keys.keyWidth * RADIUS
        radius2 = r * r
        val loose = keys.keyWidth * LOOSE_RADIUS
        looseRadius2 = loose * loose
        val (a, b) = resampleCount(rawX, rawY, SAMPLES)
        sx = a
        sy = b
    }

    private fun near(point: Int, key: Int, r2: Float = radius2): Boolean {
        val dx = px[point] - keys.x[key]
        val dy = py[point] - keys.y[key]
        return dx * dx + dy * dy <= r2
    }

    /**
     * Where the path passes [key] at or after [from] (the same point for the same key twice, as in
     * "ll"), or -1. With [loose], how near counts is wider: a key the finger cut past.
     */
    private fun pass(key: Int, from: Int, last: Int, loose: Boolean = false): Int {
        if (key == last) return from
        val r2 = if (loose) looseRadius2 else radius2
        var j = from
        while (j < px.size && !near(j, key, r2)) j++
        return if (j < px.size) j else -1
    }

    /**
     * Where the next letter, on [key], is read on the path after point [at]: the point, and
     * whether it was only passed loosely (a miss). -1 if not at all.
     */
    private fun step(key: Int, at: Int, last: Int, first: Boolean, misses: Int): Long {
        if (first) return when {
            near(0, key) -> 0L
            near(0, key, looseRadius2) -> 1L
            else -> -1L
        }
        val j = pass(key, at, last)
        if (j >= 0) return j.toLong() shl 1
        if (misses >= MAX_MISSES) return -1
        val loose = pass(key, at, last, loose = true)
        return if (loose >= 0) (loose.toLong() shl 1) or 1L else -1
    }

    /** How many letters of [word] the path only passed loosely, if it can be followed along the path at all; -1 if not. */
    fun fits(word: String): Int {
        var at = 0
        var last = -1
        var first = true
        var misses = 0
        for (c in word) {
            if (Letters.isJoiner(c) && !first) continue
            val k = keys.of(c)
            if (k < 0) return -1
            val s = step(k, at, last, first, misses)
            if (s < 0) return -1
            at = (s ushr 1).toInt()
            misses += (s and 1L).toInt()
            last = k
            first = false
        }
        if (first || word.length <= 1) return -1
        return when {
            near(px.size - 1, last) -> misses
            misses < MAX_MISSES && near(px.size - 1, last, looseRadius2) -> misses + 1
            else -> -1
        }
    }

    /**
     * Calls [visit] for each word in [dictionary] that can be followed along the path, with how
     * common it is and how many of its letters the path only passed loosely.
     */
    fun search(dictionary: Dictionary, visit: (String, Int, Int) -> Unit) {
        val path = CharArray(MAX_LENGTH)
        var visits = 0
        fun walk(group: Int, at: Int, length: Int, last: Int, misses: Int) {
            if (++visits > MAX_VISITS) return
            dictionary.forEachLetter(group) { letter, frequency, _, next ->
                if (Letters.isJoiner(letter)) {
                    if (length > 0 && next >= 0 && length + 1 < MAX_LENGTH) {
                        path[length] = letter
                        walk(next, at, length + 1, last, misses)
                    }
                    return@forEachLetter
                }
                val k = keys.of(letter)
                if (k < 0) return@forEachLetter
                val s = step(k, at, last, length == 0, misses)
                if (s < 0) return@forEachLetter
                val j = (s ushr 1).toInt()
                val m = misses + (s and 1L).toInt()
                path[length] = letter
                if (frequency > 0 && length >= 1) {
                    if (near(px.size - 1, k)) visit(String(path, 0, length + 1), frequency, m)
                    else if (m < MAX_MISSES && near(px.size - 1, k, looseRadius2)) visit(String(path, 0, length + 1), frequency, m + 1)
                }
                if (next >= 0 && length + 1 < MAX_LENGTH) walk(next, j, length + 1, k, m)
            }
        }
        walk(dictionary.root(), 0, 0, -1, 0)
    }

    /**
     * How far the path is from [word]'s path (straight lines from key to key), on average, in
     * key widths.
     */
    fun distance(word: String): Float {
        val wx = ArrayList<Float>()
        val wy = ArrayList<Float>()
        var last = -1
        for (c in word) {
            if (Letters.isJoiner(c)) continue
            val k = keys.of(c)
            if (k < 0 || k == last) continue
            wx += keys.x[k]
            wy += keys.y[k]
            last = k
        }
        if (wx.isEmpty()) return Float.MAX_VALUE
        val (ix, iy) = resampleCount(wx.toFloatArray(), wy.toFloatArray(), SAMPLES)
        var sum = 0f
        for (i in 0 until SAMPLES) {
            val dx = ix[i] - sx[i]
            val dy = iy[i] - sy[i]
            sum += sqrt(dx * dx + dy * dy)
        }
        return sum / SAMPLES / keys.keyWidth
    }

    companion object {
        /** How near a key the path has to pass, in key widths. */
        private const val RADIUS = 1.0f
        /** How near a key the path has to pass to count at all, as a miss. */
        private const val LOOSE_RADIUS = 1.6f
        /** Letters a word can have that the path only passed loosely. */
        private const val MAX_MISSES = 2
        private const val SAMPLES = 32
        private const val MAX_LENGTH = 32
        private const val MAX_VISITS = 250_000

        private fun hypot(dx: Float, dy: Float) = sqrt(dx * dx + dy * dy)

        /** [count] points evenly spaced along the path, the first and last included. */
        fun resampleCount(x: FloatArray, y: FloatArray, count: Int): Pair<FloatArray, FloatArray> {
            var total = 0f
            for (i in 1 until x.size) total += hypot(x[i] - x[i - 1], y[i] - y[i - 1])
            return pointsEvery(x, y, total / (count - 1), count)
        }

        /** A point every [step] along the path (up to [max] points), the first and last included. */
        fun resample(x: FloatArray, y: FloatArray, step: Float, max: Int = 1000): Pair<FloatArray, FloatArray> {
            val (ox, oy) = pointsEvery(x, y, step, max)
            return ox to oy
        }

        /**
         * Points at 0, [step], 2 × [step]… along the path, at most [max]; the last one is always
         * the path's end. With [step] 0 (a path that doesn't move), [max] copies of the start.
         */
        private fun pointsEvery(x: FloatArray, y: FloatArray, step: Float, max: Int): Pair<FloatArray, FloatArray> {
            val ox = ArrayList<Float>()
            val oy = ArrayList<Float>()
            ox += x[0]; oy += y[0]
            if (step > 0f) {
                var next = step
                var walked = 0f
                for (i in 1 until x.size) {
                    val seg = hypot(x[i] - x[i - 1], y[i] - y[i - 1])
                    while (seg > 0f && walked + seg >= next && ox.size < max - 1) {
                        val t = (next - walked) / seg
                        ox += x[i - 1] + (x[i] - x[i - 1]) * t
                        oy += y[i - 1] + (y[i] - y[i - 1]) * t
                        next += step
                    }
                    walked += seg
                }
            }
            // The end, and for a fixed count, filled out to it (rounding can leave one short).
            val fixed = max < 1000
            if (fixed) while (ox.size < max) { ox += x.last(); oy += y.last() }
            else if (ox.size < max) { ox += x.last(); oy += y.last() }
            ox[ox.lastIndex] = x.last(); oy[oy.lastIndex] = y.last()
            return ox.toFloatArray() to oy.toFloatArray()
        }
    }
}

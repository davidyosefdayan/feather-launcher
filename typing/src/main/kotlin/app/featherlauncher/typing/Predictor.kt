package app.featherlauncher.typing

import java.util.PriorityQueue

/**
 * Suggests words for what's been typed, the same way for T9 and touch typing: each typed
 * position is a [Slot] of letters it could be, and words are looked for in the language's word
 * list, the person's own words, and names (their contacts, well-known brands).
 */
class Predictor(
    val language: Language,
    private val dictionary: Dictionary?,
    val user: UserWords,
    /** Words never suggested or learned. The word list is already without them. */
    private val blocked: Blocklist = Blocklist.EMPTY,
) {
    /** Names to suggest as words: contacts, and the like. Each is a single word. */
    @Volatile var names: List<String> = emptyList()
    /** Emoji to offer beside the words they name. */
    @Volatile var emoji: EmojiNames? = null

    private var ownCache: List<Pair<String, Int>>? = null

    /** Whether [word] is never suggested (curses and the like). */
    fun isBlocked(word: String) = blocked.isBlocked(word)

    /** [word] was typed after [previous] (null at the start of a sentence): learned, unless it's blocked. */
    fun learn(word: String, previous: String?) {
        if (blocked.isBlocked(word)) return
        user.learn(word, previous)
        ownCache = null
    }

    /** The person's own words changed: look at them again on the next suggestion. */
    fun ownWordsChanged() { ownCache = null }

    fun isKnown(word: String): Boolean = (dictionary?.frequency(word) ?: 0) > 0 ||
        (word.isNotEmpty() && dictionary != null && dictionary.frequency(word.lowercase()) > 0)

    /**
     * Words for [slots], best first. Whole words come before longer ones that start the same
     * way; [previous] (the word before, if any) puts what usually follows it first.
     */
    fun suggest(slots: List<Slot>, previous: String?, limit: Int = 8): List<String> {
        if (slots.isEmpty()) return emptyList()
        val found = HashMap<String, Int>()
        fun offer(word: String, score: Int) {
            val old = found[word]
            if (old == null || score > old) found[word] = score
        }
        val maxCost = if (slots.all { it.digit >= 0 }) 0 else MAX_TOUCH_COST

        dictionary?.let { search(it, slots, maxCost, previous, ::offer) }

        val exact = BooleanArray(1)
        val own = ownCache ?: user.own(::isKnown).filter { !blocked.isBlocked(it.first) }.also { ownCache = it }
        for ((word, count) in own) {
            val cost = Fit.cost(word, slots, exact)
            if (cost == Fit.NONE || cost > maxCost) continue
            offer(word, score(OWN_FREQUENCY + minOf(count, 20), exact[0], cost, word.length - slots.size, previous, word))
        }
        for (word in names) {
            val cost = Fit.cost(word, slots, exact)
            if (cost == Fit.NONE || cost > maxCost) continue
            offer(word, score(NAME_FREQUENCY, exact[0], cost, word.length - slots.size, previous, word))
        }
        return found.entries.sortedByDescending { it.value }.take(limit).map { it.key }
    }

    /**
     * Words for a swipe across the keys, best first: the path's points ([x], [y]) over keys at
     * [keys]. [previous] puts what usually follows it first.
     */
    fun glide(x: FloatArray, y: FloatArray, keys: KeyPositions, previous: String?, limit: Int = 6): List<String> {
        if (x.size < 2) return emptyList()
        val glide = Glide(keys, x, y)
        val found = HashMap<String, Int>()
        fun offer(word: String, frequency: Int) {
            if (word in found) return
            val distance = glide.distance(word)
            if (distance > MAX_GLIDE_DISTANCE) return
            found[word] = frequency * 10 - (distance * GLIDE_PENALTY).toInt() + bonus(word, previous)
        }
        dictionary?.let { glide.search(it, ::offer) }
        val own = ownCache ?: user.own(::isKnown).filter { !blocked.isBlocked(it.first) }.also { ownCache = it }
        for ((word, count) in own) if (glide.fits(word)) offer(word, OWN_FREQUENCY + minOf(count, 20))
        for (word in names) if (glide.fits(word)) offer(word, NAME_FREQUENCY)
        return found.entries.sortedByDescending { it.value }.take(limit).map { it.key }
    }

    /** Words likely to come next after [previous], from what the person has written before. */
    fun next(previous: String, limit: Int = 8): List<String> = user.after(previous, limit + 4).filter { !blocked.isBlocked(it) }.take(limit)

    /** [frequency] is 1 to 255; the rest is how well it fits. */
    private fun score(frequency: Int, exact: Boolean, cost: Int, extra: Int, previous: String?, word: String): Int {
        var s = frequency * 10
        if (exact) s += EXACT_BONUS else s -= extra * 120
        s -= cost * COST_PENALTY
        return s + bonus(word, previous)
    }

    /** More for words the person uses, and most for what they usually write after [previous]. */
    private fun bonus(word: String, previous: String?): Int {
        var s = minOf(user.count(word), 30) * 60
        if (previous != null) s += minOf(user.pairCount(previous, word), 10) * 400
        return s
    }

    /** Looks for words in [dictionary] that fit [slots]: whole words, then the most common longer ones. */
    private fun search(dictionary: Dictionary, slots: List<Slot>, maxCost: Int, previous: String?, offer: (String, Int) -> Unit) {
        val n = slots.size
        val path = CharArray(MAX_LENGTH)
        // The best of the longer words, first: a group's best number says how good anything below
        // it can be, so the queue opens the most promising first and stops once enough are found.
        class Open(val prefix: String, val group: Int, val cost: Int, val bound: Int, val matched: Int)
        val queue = PriorityQueue<Open>(compareByDescending { it.bound })
        fun bound(best: Int, cost: Int) = best * 10 - cost * COST_PENALTY
        var visited = 0

        fun walk(group: Int, depth: Int, length: Int, cost: Int) {
            if (length >= MAX_LENGTH || ++visited > MAX_VISITS) return
            dictionary.forEachLetter(group) { letter, frequency, best, next ->
                if (Letters.isJoiner(letter)) {
                    // Skipped over: "dont" finds "don't". Not at the start of a word.
                    if (depth > 0 && next >= 0) {
                        path[length] = letter
                        walk(next, depth, length + 1, cost)
                    }
                } else {
                    val k = slots[depth].cost(Letters.fold(letter))
                    if (k >= 0 && cost + k <= maxCost) {
                        path[length] = letter
                        if (depth + 1 == n) {
                            if (frequency > 0) offer(String(path, 0, length + 1), score(frequency, true, cost + k, 0, previous, String(path, 0, length + 1)))
                            if (next >= 0 && best > 0) queue += Open(String(path, 0, length + 1), next, cost + k, bound(best, cost + k), length + 1)
                        } else if (next >= 0) {
                            walk(next, depth + 1, length + 1, cost + k)
                        }
                    }
                }
            }
        }
        walk(dictionary.root(), 0, 0, 0)

        var found = 0
        var opened = 0
        while (queue.isNotEmpty() && found < COMPLETIONS && opened++ < MAX_OPENED) {
            val open = queue.poll()
            dictionary.forEachLetter(open.group) { letter, frequency, best, next ->
                val word = open.prefix + letter
                if (frequency > 0) {
                    offer(word, score(frequency, false, open.cost, word.length - open.matched, previous, word))
                    found++
                }
                if (next >= 0 && word.length < MAX_LENGTH) queue += Open(word, next, open.cost, bound(best, open.cost), open.matched)
            }
        }
    }

    companion object {
        /** How common the person's own words count as, out of 255. */
        private const val OWN_FREQUENCY = 200
        private const val NAME_FREQUENCY = 190
        /** A whole word over a longer one that starts the same way. */
        private const val EXACT_BONUS = 3000
        /** Each step of cost from a touch near the key, not on it. */
        private const val COST_PENALTY = 700
        /** Touches can be read as up to this much cost away from what was touched. */
        const val MAX_TOUCH_COST = 4
        private const val MAX_LENGTH = 48
        private const val MAX_VISITS = 20_000
        private const val COMPLETIONS = 12
        private const val MAX_OPENED = 400
        /** Each key width a swipe is from a word's path, on average. */
        private const val GLIDE_PENALTY = 4000
        /** Words further from the swipe than this (in key widths, on average) aren't offered. */
        private const val MAX_GLIDE_DISTANCE = 1.2f
    }
}

package app.featherlauncher.typing

import java.util.PriorityQueue
import kotlin.math.exp
import kotlin.math.ln

/**
 * Suggests words for what's been typed, the same way for T9 and touch typing: each typed
 * position is a [Slot] of letters it could be, and words are looked for in the language's word
 * list, the person's own words, and names (their contacts, their apps, well-known brands).
 *
 * The words before the one being typed ([before]: up to two, the last one last, [Ngrams.START]
 * at the start of a sentence) put what usually comes next first, from [ngrams] and from what the
 * person has written before.
 *
 * Typed on the screen, a word can also be a few mistakes away from what was typed: a key next to
 * the one meant, a letter left out or typed twice, two letters swapped, or a letter that sounds
 * the same ("definately", "recieve"). Each mistake costs, and longer words can have more. T9
 * words are exactly what the keys spell.
 */
class Predictor(
    val language: Language,
    private val dictionary: Dictionary?,
    val user: UserWords,
    /** Words never suggested or learned. The word list is already without them. */
    private val blocked: Blocklist = Blocklist.EMPTY,
) {
    /** Names to suggest as words: contacts, apps, and the like. Each is a single word. */
    @Volatile var names: List<String> = emptyList()
    /** For a first name (folded, as [Ngrams.key] makes it), the rest of the names it starts: "David" → "Cohen". */
    @Volatile var nameFollows: Map<String, List<String>> = emptyMap()
    /** Email addresses to offer when what's typed starts one: the person's own and their contacts'. */
    @Volatile var emails: List<String> = emptyList()
        /** Emoji to offer beside the words they name. */
    @Volatile var emoji: EmojiNames? = null
    /** Which words usually come after which, in this language. */
    @Volatile var ngrams: Ngrams? = null

    private var ownCache: List<Pair<String, Int>>? = null

    /** A suggested word, with how well it fits and how many mistakes it took to get there. */
    class Suggestion(
        val word: String,
        val score: Int,
        /** How far it is from what was typed: 0 is exactly what was typed (or its start). */
        val cost: Int,
        /** Whether it ends where the typing ends, rather than going on past it. */
        val whole: Boolean,
        /** How common it is, 1 to 255 (the person's own words and names count as common). */
        val frequency: Int,
    )

    /** Whether [word] is never suggested (curses and the like). */
    fun isBlocked(word: String) = blocked.isBlocked(word)

    /**
     * [word] was typed after [previous] (null at the start of a sentence): learned, unless it's
     * blocked. [sure] if it's surely meant, so a word that isn't in the word list becomes one of
     * their own words to suggest.
     */
    fun learn(word: String, previous: String?, sure: Boolean = false) {
        if (blocked.isBlocked(word)) return
        user.learn(word, previous, sure)
        ownCache = null
    }

    /** Forgets [word] as one of their own words and as something they write next. */
    fun forget(word: String) {
        user.remove(word)
        ownCache = null
    }

    /** Whether [word] can be suggested: in the word list (in some capitals), or one of their own words. */
    fun isWord(word: String): Boolean =
        isKnown(word) || frequency(word.replaceFirstChar { it.uppercaseChar() }) > 0 || user.isOwn(word)

    /** The person's own words changed: look at them again on the next suggestion. */
    fun ownWordsChanged() { ownCache = null }

    fun isKnown(word: String): Boolean = frequency(word) > 0

    /** How common [word] is in the word list (1 to 255), as spelled or in small letters; 0 if it isn't there. */
    fun frequency(word: String): Int {
        val d = dictionary ?: return 0
        if (word.isEmpty()) return 0
        return maxOf(d.frequency(word), d.frequency(word.lowercase()))
    }

    /** Their own words, without ones that are in the word list with a capital ("i" for "I"). */
    private fun own(): List<Pair<String, Int>> = ownCache ?: user.own(::isKnown)
        .filter { !blocked.isBlocked(it.first) && frequency(it.first.replaceFirstChar { c -> c.uppercaseChar() }) == 0 }
        .also { ownCache = it }

    /** Words for [slots] after [previous] (null at the start of a sentence), best first. */
    fun suggest(slots: List<Slot>, previous: String?, limit: Int = 8): List<String> =
        suggestions(slots, listOfNotNull(previous ?: Ngrams.START), limit).map { it.word }

    /**
     * Words for [slots], best first. Whole words come before longer ones that start the same
     * way; the words [before] put what usually follows them first.
     */
    fun suggestions(slots: List<Slot>, before: List<String>, limit: Int = 8): List<Suggestion> {
        if (slots.isEmpty()) return emptyList()
        val odds = Odds(before)
        val found = HashMap<String, Suggestion>()
        fun offer(word: String, score: Int, cost: Int, whole: Boolean, frequency: Int) {
            val old = found[word]
            if (old == null || score > old.score) found[word] = Suggestion(word, score, cost, whole, frequency)
        }
        val keys = slots.any { it.digit >= 0 }
        val budget = if (keys) 0 else budget(slots.size)

        dictionary?.let { search(it, slots, budget, !keys, odds, ::offer) }

        val exact = BooleanArray(1)
        for ((word, count) in own()) {
            val cost = Fit.cost(word, slots, exact)
            if (cost == Fit.NONE || cost > budget) continue
            val f = OWN_FREQUENCY + minOf(count, 20)
            offer(word, score(f, exact[0], cost, word.length - slots.size, odds, word), cost, exact[0], f)
        }
        for (word in names) {
            val cost = Fit.cost(word, slots, exact)
            if (cost == Fit.NONE || cost > budget) continue
            offer(word, score(NAME_FREQUENCY, exact[0], cost, word.length - slots.size, odds, word), cost, exact[0], NAME_FREQUENCY)
        }
        // What the sentence calls for, even if it's not among the most common words that fit: "New Yo" is York.
        for (word in odds.words()) {
            val cost = Fit.cost(word, slots, exact)
            if (cost == Fit.NONE || cost > budget || blocked.isBlocked(word)) continue
            val f = frequency(word).takeIf { it > 0 } ?: continue
            offer(word, score(f, exact[0], cost, word.length - slots.size, odds, word), cost, exact[0], f)
        }
        return found.values.sortedByDescending { it.score }.take(limit)
    }

    /**
     * Words for a swipe across the keys, best first: the path's points ([x], [y]) over keys at
     * [keys]. The words [before] put what usually follows them first.
     */
    fun glide(x: FloatArray, y: FloatArray, keys: KeyPositions, before: List<String>, limit: Int = 6): List<String> {
        if (x.size < 2) return emptyList()
        val glide = Glide(keys, x, y)
        val odds = Odds(before)
        val found = HashMap<String, Int>()
        fun offer(word: String, frequency: Int, missed: Int) {
            if (word in found) return
            val distance = glide.distance(word)
            if (distance > MAX_GLIDE_DISTANCE) return
            found[word] = frequency * 10 - (distance * GLIDE_PENALTY).toInt() - missed * GLIDE_MISS +
                bonus(word, odds.previous) + odds.bonus(word, frequency)
        }
        dictionary?.let { glide.search(it, ::offer) }
        for ((word, count) in own()) glide.fits(word).let { if (it >= 0) offer(word, OWN_FREQUENCY + minOf(count, 20), it) }
        for (word in names) glide.fits(word).let { if (it >= 0) offer(word, NAME_FREQUENCY, it) }
        return found.entries.sortedByDescending { it.value }.take(limit).map { it.key }
    }

    /**
     * Words likely to come next after the words [before]: what the person usually writes after
     * them (unless not [personal]), what usually follows them in the language, and the rest of
     * a contact's name.
     */
    fun next(before: List<String>, limit: Int = 8, personal: Boolean = true): List<String> {
        val previous = before.lastOrNull()?.takeIf { it != Ngrams.START }
        val scores = HashMap<String, Double>()
        val forms = HashMap<String, String>()
        fun add(word: String, score: Double) {
            if (blocked.isBlocked(word)) return
            val key = Ngrams.key(word)
            scores[key] = (scores[key] ?: 0.0) + score
            // The word list's spelling wins: "I", not "i".
            val form = forms[key]
            if (form == null || frequency(word) > 0 && frequency(form) == 0) forms[key] = word
        }
        // Their own habits count most: twice is a habit, once still counts for something.
        // Only words: a typo they wrote after it once isn't offered again.
        if (personal && previous != null) for (w in user.after(previous, limit + 8)) {
            if (isWord(w)) add(w, 0.12 * minOf(user.pairCount(previous, w), 10) + 0.05)
        }
        for ((w, p) in Odds(before).ranked()) add(w, p)
        if (previous != null) nameFollows[Ngrams.key(previous)]?.forEach { add(it, 0.6) }
        return scores.entries.sortedByDescending { it.value }.take(limit).mapNotNull { forms[it.key] }
    }

    /** Words likely to come next after [previous]: see the other [next]. */
    fun next(previous: String, limit: Int = 8): List<String> = next(listOf(previous), limit)

    /** How much more likely the words before make each word, from [ngrams]. */
    private inner class Odds(before: List<String>) {
        val previous: String? = before.lastOrNull()?.takeIf { it != Ngrams.START }
        private val two: Map<String, Double>
        private val one: Map<String, Double>
        private val forms = HashMap<String, String>()

        init {
            val n = ngrams
            val context = before.takeLast(2)
            one = n?.after(context.takeLast(1)).orEmpty().also { remember(it) }.associate { Ngrams.key(it.first) to it.second }
            two = if (context.size == 2) n?.after(context).orEmpty().also { remember(it) }.associate { Ngrams.key(it.first) to it.second } else emptyMap()
        }

        private fun remember(list: List<Pair<String, Double>>) { for ((w, _) in list) forms.putIfAbsent(Ngrams.key(w), w) }

        /** The chance of [key] coming next, from the words before, or 0 if they don't say. */
        fun chance(key: String): Double {
            val p1 = one[key] ?: 0.0
            if (two.isEmpty()) return p1
            return 0.7 * (two[key] ?: 0.0) + 0.3 * p1
        }

        /** Points for [word] (how common it is: [frequency], 1 to 255) coming after the words before. */
        fun bonus(word: String, frequency: Int): Int {
            if (one.isEmpty() && two.isEmpty()) return 0
            val p = chance(Ngrams.key(word))
            if (p <= 0.0) return 0
            val alone = exp((frequency - 255) / FREQUENCY_PER_NAT) * TOP_CHANCE
            return minOf((POINTS_PER_NAT * ln(1 + p / (UNIGRAM_SHARE * alone))).toInt(), MAX_CONTEXT_BONUS)
        }

        /** Every word the context suggests. */
        fun words(): Collection<String> = forms.values

        /** Every word the context suggests, most likely first, with its chance. */
        fun ranked(): List<Pair<String, Double>> =
            (one.keys + two.keys).map { (forms[it] ?: it) to chance(it) }.sortedByDescending { it.second }
    }

    /** [frequency] is 1 to 255; the rest is how well it fits. */
    private fun score(frequency: Int, exact: Boolean, cost: Int, extra: Int, odds: Odds, word: String): Int {
        var s = frequency * 10
        // A whole word typed right counts most; a whole word with a mistake in it, less, so a
        // word the sentence calls for can still come before it.
        if (exact) s += if (cost == 0) EXACT_BONUS else EXACT_BONUS / 2 else s -= extra * 120
        s -= cost * COST_PENALTY
        return s + bonus(word, odds.previous) + odds.bonus(word, frequency)
    }

    /** More for words the person uses, and most for what they usually write after [previous]. */
    private fun bonus(word: String, previous: String?): Int {
        var s = minOf(user.count(word), 30) * 60
        if (previous != null) s += minOf(user.pairCount(previous, word), 10) * 400
        return s
    }

    /** How many mistakes a word of [typed] letters can have, in cost (a near key is 2 to 4). */
    private fun budget(typed: Int) = when {
        typed <= 2 -> MAX_TOUCH_COST
        typed == 3 -> 5
        typed == 4 -> 6
        typed <= 6 -> 8
        else -> 10
    }

    private fun soundsAlike(a: Char, b: Char): Boolean = SOUNDS.any { a in it && b in it }

    /**
     * Looks for words in [dictionary] that fit [slots] within [budget]: whole words, then the most
     * common longer ones. With [edits], letters can be left out, typed extra, swapped or wrong.
     */
    private fun search(
        dictionary: Dictionary, slots: List<Slot>, budget: Int, edits: Boolean, odds: Odds,
        offer: (String, Int, Int, Boolean, Int) -> Unit,
    ) {
        val n = slots.size
        val path = CharArray(MAX_LENGTH)
        // The best of the longer words, first: a group's best number says how good anything below
        // it can be, so the queue opens the most promising first and stops once enough are found.
        class Open(val prefix: String, val group: Int, val cost: Int, val bound: Int, val matched: Int)
        val queue = PriorityQueue<Open>(compareByDescending { it.bound })
        fun bound(best: Int, cost: Int) = best * 10 - cost * COST_PENALTY
        var visited = 0
        // The lowest cost each point of the tree was reached with, for each number of letters typed.
        val reached = HashMap<Long, Int>()

        /** What typing an extra letter at slot [d] costs: less when it's a key next to its neighbors, or typed twice. */
        fun extraCost(d: Int): Int {
            val s = slots[d]
            val near = (d > 0 && s.cost(slots[d - 1].letter) >= 0) || (d + 1 < n && s.cost(slots[d + 1].letter) >= 0)
            return (if (near) EXTRA_NEAR else EXTRA) + (if (d == 0) FIRST else 0)
        }

        /** What reading slot [d] as [letter] costs, or -1 if it can't be. */
        fun letterCost(d: Int, letter: Char): Int {
            val k = slots[d].cost(letter)
            if (k >= 0 || !edits) return k
            return (if (soundsAlike(letter, slots[d].letter)) SOUND else SUB) + (if (d == 0) FIRST else 0)
        }

        lateinit var walk: (Int, Int, Int, Int) -> Unit

        /** Slots up to [depth] are read, the last as the letter at path[length - 1]. */
        fun arrive(frequency: Int, best: Int, next: Int, depth: Int, length: Int, cost: Int) {
            if (depth == n) {
                val word = String(path, 0, length)
                if (frequency > 0) offer(word, score(frequency, true, cost, 0, odds, word), cost, true, frequency)
                if (next >= 0 && best > 0) queue += Open(word, next, cost, bound(best, cost), length)
                return
            }
            // One letter left over at the end, typed by mistake: "thee" for "the".
            if (edits && frequency > 0 && depth == n - 1) {
                val c = cost + extraCost(depth)
                if (c <= budget) {
                    val word = String(path, 0, length)
                    offer(word, score(frequency, true, c, 0, odds, word), c, true, frequency)
                }
            }
            if (next >= 0) walk(next, depth, length, cost)
        }

        walk = fun(group: Int, depth: Int, length: Int, cost: Int) {
            if (length >= MAX_LENGTH - 1 || ++visited > MAX_VISITS) return
            val key = (group.toLong() shl 6) or depth.toLong()
            val seen = reached[key]
            if (seen != null && seen <= cost) return
            reached[key] = cost
            // A letter typed by mistake: skipped, staying at the same point of the word.
            if (edits && depth + 1 < n) {
                val c = cost + extraCost(depth)
                if (c <= budget) walk(group, depth + 1, length, c)
            }
            dictionary.forEachLetter(group) { letter, frequency, best, next ->
                if (Letters.isJoiner(letter)) {
                    // Skipped over: "dont" finds "don't". Not at the start of a word.
                    if (depth > 0 && next >= 0) {
                        path[length] = letter
                        walk(next, depth, length + 1, cost)
                    }
                    return@forEachLetter
                }
                val folded = Letters.fold(letter)
                path[length] = letter
                val k = letterCost(depth, folded)
                if (k >= 0 && cost + k <= budget) arrive(frequency, best, next, depth + 1, length + 1, cost + k)
                if (!edits || next < 0) return@forEachLetter
                // A letter left out: the word has it, nothing typed for it. Less for a doubled
                // letter ("hapy" for "happy").
                val double = length > 0 && Letters.fold(path[length - 1]) == folded
                val omit = cost + (if (double) OMIT_DOUBLE else if (folded in VOWELS) OMIT_VOWEL else OMIT) + (if (length == 0) FIRST else 0)
                if (omit <= budget) walk(next, depth, length + 1, omit)
                // Two letters swapped: "teh" for "the".
                if (depth + 1 < n && slots[depth + 1].cost(folded) == 0) {
                    dictionary.forEachLetter(next) { second, f2, b2, n2 ->
                        val s = Letters.fold(second)
                        if (s != folded && slots[depth].cost(s) == 0) {
                            // Two vowels swapped is a spelling mistake ("wierd"), more likely than a slip.
                            val c = cost + if (s in VOWELS && folded in VOWELS) TRANSPOSE_VOWELS else TRANSPOSE
                            if (c <= budget) {
                                path[length] = letter
                                path[length + 1] = second
                                arrive(f2, b2, n2, depth + 2, length + 2, c)
                            }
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
                    offer(word, score(frequency, false, open.cost, word.length - open.matched, odds, word), open.cost, false, frequency)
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
        /** Each step of cost from a touch near the key, not on it, or a mistake. */
        private const val COST_PENALTY = 700
        /** Touches can be read as up to this much cost away from what was touched (short words). */
        const val MAX_TOUCH_COST = 4

        // What each kind of mistake costs, beside a near key's 2 to 4.
        /** A letter the word has, left out. */
        private const val OMIT = 5
        /** A vowel left out, as in quick typing: "thnks". */
        private const val OMIT_VOWEL = 4
        private const val VOWELS = "aeiouאהוי"
        /** A doubled letter typed once. */
        private const val OMIT_DOUBLE = 2
        /** A letter typed that the word doesn't have. */
        private const val EXTRA = 6
        /** An extra letter next to the one before or after it, or typed twice. */
        private const val EXTRA_NEAR = 3
        /** Two letters next to each other swapped. */
        private const val TRANSPOSE = 3
        private const val TRANSPOSE_VOWELS = 2
        /** A wrong letter that sounds like the right one: vowels for each other, c for k. */
        private const val SOUND = 4
        /** Any other wrong letter. */
        private const val SUB = 6
        /** More for a mistake in the first letter, which people rarely get wrong. */
        private const val FIRST = 2

        /** Letters that stand for the same sounds, for spelling mistakes. Folded letters. */
        private val SOUNDS = listOf("aeiouy", "ck", "cs", "sz", "gj", "fv", "אהע", "כק", "תט", "סש", "כח", "בו", "וי")

        private const val MAX_LENGTH = 48
        private const val MAX_VISITS = 60_000
        private const val COMPLETIONS = 12
        private const val MAX_OPENED = 400
        /** Each key width a swipe is from a word's path, on average. */
        private const val GLIDE_PENALTY = 4000
        /** Each letter a swipe didn't pass near. */
        private const val GLIDE_MISS = 900
        /** Words further from the swipe than this (in key widths, on average) aren't offered. */
        private const val MAX_GLIDE_DISTANCE = 1.4f

        // How the word list's numbers (1 to 255) compare with chances: each step is a little
        // less likely, by about this many steps a factor of e, from the most common word's chance.
        private const val FREQUENCY_PER_NAT = 11.0
        private const val TOP_CHANCE = 0.04
        /** Points for a factor of e more likely, as the word list's numbers count (10 a step). */
        private const val POINTS_PER_NAT = 110.0
        /** How much of a word's chance after the words before is its chance anywhere. */
        private const val UNIGRAM_SHARE = 0.3
        private const val MAX_CONTEXT_BONUS = 3000
    }
}

package app.featherlauncher.typing

/**
 * What the keyboard learns from one person's typing in one language: how often they use each
 * word, words of their own that aren't in the word list, and which word they write after which.
 * Saved as plain text ([write], [read]) so it's easy to back up and look at.
 */
class UserWords {
    /**
     * A word they've typed, how many times, whether they added it in Settings themselves, and
     * whether it's surely meant ([sure]): kept when it was corrected, or chosen as typed.
     */
    class Entry(var count: Int, var added: Boolean, var sure: Boolean = false)

    private val words = HashMap<String, Entry>()
    /** For each word (folded), the words written after it, with how many times. */
    private val pairs = HashMap<String, HashMap<String, Int>>()
    private var pairCount = 0

    /** Set whenever something changes, until it's saved. */
    var changed = false
        private set

    /** What [write] gave couldn't be saved: it's still to be saved. */
    fun notSaved() { changed = true }

    /** Words added in Settings, A to Z. */
    fun added(): List<String> = words.filterValues { it.added }.keys.sortedWith(String.CASE_INSENSITIVE_ORDER)

    /** How many times [word] was chosen or typed. */
    fun count(word: String): Int = words[word]?.count ?: 0

    /**
     * Words of their own to suggest: ones they added, and ones not in the word list they surely
     * meant (typing a word twice isn't enough: a typo can be typed twice).
     */
    fun own(isKnown: (String) -> Boolean): List<Pair<String, Int>> =
        words.entries.filter { (w, e) -> e.added || (e.sure && !isKnown(w)) }.map { it.key to it.value.count }

    /** Whether [word] is one of their own words: added, or surely meant. */
    fun isOwn(word: String): Boolean = words[word]?.let { it.added || it.sure } == true

    /** [word] was typed after [previous] (null at the start of a sentence); [sure] if it's surely meant. */
    fun learn(word: String, previous: String?, sure: Boolean = false) {
        if (word.isBlank() || word.length > MAX_WORD) return
        val entry = words.getOrPut(word) { Entry(0, false) }
        entry.count++
        if (sure) entry.sure = true
        if (previous != null) {
            val after = pairs.getOrPut(key(previous)) { HashMap() }
            if (after.put(word, (after[word] ?: 0) + 1) == null) pairCount++
            if (pairCount > MAX_PAIRS) trimPairs()
        }
        if (words.size > MAX_WORDS) trimWords()
        changed = true
    }

    /** Adds [word] as one of their own words. */
    fun add(word: String) {
        val w = word.trim()
        if (w.isEmpty() || w.length > MAX_WORD) return
        words.getOrPut(w) { Entry(0, true) }.added = true
        changed = true
    }

    /** Forgets [word]: it's no longer suggested unless it's in the word list. */
    fun remove(word: String) {
        words.remove(word)
        for (after in pairs.values) if (after.remove(word) != null) pairCount--
        changed = true
    }

    /** Forgets everything learned, keeping the words they added. */
    fun forgetLearned() {
        words.entries.removeAll { !it.value.added }
        words.values.forEach { it.count = 0 }
        pairs.clear()
        pairCount = 0
        changed = true
    }

    /** How many times [word] was written after [previous]. */
    fun pairCount(previous: String, word: String): Int = pairs[key(previous)]?.get(word) ?: 0

    /** The words most often written after [previous], most often first. */
    fun after(previous: String, limit: Int): List<String> =
        pairs[key(previous)]?.entries?.sortedByDescending { it.value }?.take(limit)?.map { it.key }.orEmpty()

    private fun key(word: String) = buildString(word.length) { for (c in word) if (!Letters.isJoiner(c)) append(Letters.fold(c)) }

    /** Keeps the most used words when there are too many. */
    private fun trimWords() {
        val keep = words.entries.sortedByDescending { if (it.value.added) Int.MAX_VALUE else it.value.count }.take(MAX_WORDS * 3 / 4)
        val kept = keep.associate { it.key to it.value }
        words.clear()
        words.putAll(kept)
    }

    /** Drops pairs used once when there are too many. */
    private fun trimPairs() {
        for (after in pairs.values) after.values.removeAll { it <= 1 }
        pairs.values.removeAll { it.isEmpty() }
        pairCount = pairs.values.sumOf { it.size }
        // Still too many: halve every count, which drops the rarest.
        if (pairCount > MAX_PAIRS * 3 / 4) {
            for (after in pairs.values) {
                after.replaceAll { _, n -> n / 2 }
                after.values.removeAll { it == 0 }
            }
            pairs.values.removeAll { it.isEmpty() }
            pairCount = pairs.values.sumOf { it.size }
        }
    }

    /**
     * The saved form: a line per word ("w", the word, its count, and "+" if added or "!" if
     * surely meant), then a line
     * per pair ("p", the first word folded, the next word, the count), tab separated.
     */
    fun write(): String = buildString {
        for ((w, e) in words) append("w\t").append(w).append('\t').append(e.count).append(if (e.added) "\t+" else if (e.sure) "\t!" else "").append('\n')
        for ((first, after) in pairs) for ((w, n) in after) append("p\t").append(first).append('\t').append(w).append('\t').append(n).append('\n')
        changed = false
    }

    companion object {
        private const val MAX_WORD = 48
        private const val MAX_WORDS = 20_000
        private const val MAX_PAIRS = 30_000

        fun read(text: String): UserWords = UserWords().apply {
            for (line in text.lineSequence()) {
                val p = line.split('\t')
                when {
                    p.size >= 3 && p[0] == "w" -> words[p[1]] = Entry(p[2].toIntOrNull() ?: 0, p.getOrNull(3) == "+", p.getOrNull(3) == "!")
                    p.size >= 4 && p[0] == "p" -> {
                        pairs.getOrPut(p[1]) { HashMap() }[p[2]] = p[3].toIntOrNull() ?: 1
                        pairCount++
                    }
                }
            }
        }
    }
}

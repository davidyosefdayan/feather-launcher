package app.featherlauncher.typing

/**
 * One letter of the word being typed, as the letters it could be. A number key pressed in T9
 * could be any of its letters, all equally. A touch on the screen is most likely the key that
 * was touched, and less likely a key next to it: [costs] says how much less (0 is what was
 * touched). Letters are kept [folded][Letters.fold].
 */
class Slot private constructor(
    private val letters: CharArray,
    private val costs: IntArray,
    /** What's shown for it when no word fits: the letter touched, or the key's first letter. */
    val shown: Char,
    /** The number key pressed, or -1 for a touch or a letter typed in abc. */
    val digit: Int,
    /** A touch on the screen, which can be read as a nearby key. */
    val touched: Boolean = false,
) {
    /** The letter typed or touched, folded; a number key's first letter. */
    val letter: Char get() = letters.firstOrNull() ?: shown

    /** The cost of reading this slot as [folded], or -1 if it can't be that letter. */
    fun cost(folded: Char): Int {
        for (i in letters.indices) if (letters[i] == folded) return costs[i]
        return -1
    }

    companion object {
        /** A number key pressed in T9: any of its letters in [language]. */
        fun key(language: Language, digit: Int): Slot {
            val letters = language.letters(digit)
            return Slot(letters.copyOf(), IntArray(letters.size), letters.firstOrNull() ?: ('0' + digit), digit)
        }

        /** Exactly the letter [c]: typed in abc, or touched with no other key near. */
        fun letter(c: Char): Slot = Slot(charArrayOf(Letters.fold(c)), intArrayOf(0), c, -1)

        /**
         * A touch on [c], which may have been meant for one of [near], each with its cost (more
         * for keys further from the touch).
         */
        fun touch(c: Char, near: List<Pair<Char, Int>>): Slot {
            val letters = CharArray(near.size + 1)
            val costs = IntArray(near.size + 1)
            letters[0] = Letters.fold(c)
            near.forEachIndexed { i, (n, cost) ->
                letters[i + 1] = Letters.fold(n)
                costs[i + 1] = cost
            }
            return Slot(letters, costs, c, -1, touched = true)
        }
    }
}

/** How a word fits the slots typed so far. */
internal object Fit {
    /** No fit. */
    const val NONE = -1

    /**
     * The cost of reading [slots] as the start of [word] (skipping [joiners][Letters.isJoiner]),
     * or [NONE]. [exact] is set to whether the word ends there.
     */
    fun cost(word: String, slots: List<Slot>, exact: BooleanArray): Int {
        var cost = 0
        var s = 0
        var i = 0
        while (s < slots.size) {
            if (i >= word.length) return NONE
            val c = word[i++]
            if (Letters.isJoiner(c) && s > 0) continue
            val k = slots[s].cost(Letters.fold(c))
            if (k < 0) return NONE
            cost += k
            s++
        }
        while (i < word.length && Letters.isJoiner(word[i])) i++
        exact[0] = i == word.length
        return cost
    }
}

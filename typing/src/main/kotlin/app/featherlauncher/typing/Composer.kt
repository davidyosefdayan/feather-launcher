package app.featherlauncher.typing

/**
 * The word being typed, however it's typed: number keys in T9, letters in abc, touches on the
 * screen, or a mix of them in one word. It keeps the [choices] for the suggestion bar and which
 * one is picked, and knows what goes in the text box.
 */
class Composer(var predictor: Predictor) {
    /** How the word's letters are capitalized. */
    enum class Caps { NONE, FIRST, ALL }

    private val slots = ArrayList<Slot>()
    /** The letters as typed (with their case), one per slot. */
    private val typed = StringBuilder()
    /** Each choice as it's learned: as in the word lists, before capitals are added. */
    private var learnForms: List<String> = emptyList()

    /**
     * The words before this one, for what usually follows them: up to two, the last one last,
     * [Ngrams.START] at the start of a sentence.
     */
    var before: List<String> = emptyList()
    /** The word just before this one, or null at the start of a sentence. */
    val previous: String? get() = before.lastOrNull()?.takeIf { it != Ngrams.START }
    /**
     * Capitals for T9 words, set when the word starts (start of a sentence, Shift). Changed
     * during a T9 word, the word being typed changes with it.
     */
    var caps = Caps.NONE
        set(value) {
            if (field == value) return
            field = value
            if (!usesKeys || isSwiped || isSymbols) return
            // The same word stays picked, in its new capitals.
            val was = picked
            val byHand = pickedByHand
            update()
            if (was in choices.indices) { picked = was; pickedByHand = byHand }
        }

    /** How likely each letter (folded) is to be typed next, from the words that fit so far. */
    var nextLetters: Map<Char, Float> = emptyMap()
        private set

    /** What the suggestion bar shows. */
    var choices: List<String> = emptyList()
        private set
    /** The choice that goes in when the word is finished. */
    var picked = 0
        private set
    /** Whether a choice was picked by hand, so it's what the text box shows. */
    private var pickedByHand = false
    /** The word was swiped: it's the choices as a whole, and Delete takes all of it. */
    var isSwiped = false
        private set
    /** Not a word but a mark from the 1 key: punctuation, symbols, emoji; taken whole too. */
    var isSymbols = false
        private set

    val isEmpty get() = slots.isEmpty()
    /** Which choice is the letters as typed (touch and abc), or -1 (T9, a swipe). */
    val typedChoice get() = if (!isEmpty && !usesKeys && !isSwiped && !isSymbols) 0 else -1
    val size get() = slots.size
    /** Whether any letter was typed with a number key in T9. */
    val usesKeys get() = slots.any { it.digit >= 0 }

    /** The letters as typed, with Hebrew final letters in place. */
    val literal: String get() = Letters.withFinals(typed.toString())

    fun add(slot: Slot) {
        if (isSwiped) clear()
        slots += slot
        typed.append(slot.shown)
        update()
    }

    /** Looks for the words again, as after one is forgotten; the word typed stays. */
    fun refresh() {
        if (!isEmpty && !isSwiped && !isSymbols) update()
    }

    /** Takes up [word], already in the text, again as the word being typed, letter by letter. */
    fun resume(word: String) {
        clear()
        for (c in word) {
            slots += Slot.letter(c)
            typed.append(c)
        }
        if (slots.isNotEmpty()) update()
    }

    fun removeLast() {
        if (slots.isEmpty()) return
        if (isSwiped || isSymbols) return clear()
        slots.removeAt(slots.lastIndex)
        typed.setLength(typed.length - 1)
        update()
    }

    fun clear() {
        nextLetters = emptyMap()
        hasFix = false
        slots.clear()
        typed.setLength(0)
        learnForms = emptyList()
        choices = emptyList()
        picked = 0
        pickedByHand = false
        isSwiped = false
        isSymbols = false
    }

    /**
     * A mark from the 1 key: [marks] in order, the first picked. They're the choices, gone
     * through with the 1 key or Left and Right; none of them is learned.
     */
    fun symbols(marks: List<String>) {
        clear()
        if (marks.isEmpty()) return
        choices = marks
        learnForms = marks.map { "" }
        slots += Slot.letter(marks[0][0])
        typed.append(marks[0][0])
        isSymbols = true
    }

    /** A swiped word: [words] are what it could be, best first. Nothing if there are none. */
    fun swipe(words: List<String>) {
        clear()
        val list = words.map { applyCaps(it, caps) to it }.distinctBy { it.first }
        if (list.isEmpty()) return
        choices = list.map { it.first }
        learnForms = list.map { it.second }
        for (c in choices[0]) {
            slots += Slot.letter(c)
            typed.append(c)
        }
        isSwiped = true
        addEmoji()
    }

    /**
     * An emoji for the word, as Gboard offers one ("pizza" 🍕), third in the choices so the
     * words stay first. Choosing it puts it in place of the word; it isn't learned.
     */
    private fun addEmoji() {
        val names = predictor.emoji ?: return
        val emoji = listOfNotNull(choices.getOrNull(picked), literal.takeIf { !usesKeys }, choices.getOrNull(0))
            .firstNotNullOfOrNull { names.forWord(it) } ?: return
        if (emoji in choices) return
        val at = minOf(2, choices.size)
        choices = choices.toMutableList().apply { add(at, emoji) }
        learnForms = learnForms.toMutableList().apply { add(at, "") }
        // The word Space puts in stays the same word, wherever the emoji went.
        if (picked >= at) picked++
    }

    /**
     * Email addresses that start with what's typed ("dav" → david@…), after the words, so an
     * address can be put in anywhere, not only in email boxes. Not learned.
     */
    private fun addEmails() {
        val typed = literal
        if (typed.length < 2) return
        val found = predictor.emails.filter { it.startsWith(typed, ignoreCase = true) }.take(2)
        if (found.isEmpty()) return
        choices = choices + found
        learnForms = learnForms + found.map { "" }
    }

    /** Whether a word other than the letters as typed was a fix for them, at the last letter. */
    var hasFix = false
        private set

    /** Whether the letters as typed were picked by hand from the bar, so they're surely meant. */
    val typedPicked: Boolean get() = typedChoice == 0 && picked == 0 && pickedByHand

    /** Picks the choice at [index] by hand. */
    fun pick(index: Int) {
        if (index !in choices.indices) return
        picked = index
        pickedByHand = true
    }

    /** Picks the next choice (or the one before), going round. */
    fun step(by: Int) {
        if (choices.isEmpty()) return
        pick(Math.floorMod(picked + by, choices.size))
    }

    /** What the text box shows while the word is being typed. */
    fun text(): String = when {
        slots.isEmpty() -> ""
        // Typed letter by letter: the letters themselves, until another choice is picked.
        !usesKeys && !pickedByHand && !isSwiped && !isSymbols -> literal
        else -> choices.getOrNull(picked) ?: literal
    }

    /** The finished word: what goes in the text box, and the word to learn from it. */
    fun finish(): Pair<String, String> {
        val word = choices.getOrNull(picked) ?: literal
        return word to (learnForms.getOrNull(picked) ?: learnForm(word))
    }

    /** A word typed letter by letter, as it's learned: without a capital that only starts the sentence. */
    private fun learnForm(word: String): String =
        if (caps == Caps.FIRST && word.length > 1 && word.drop(1).none { it.isUpperCase() }) word.lowercase() else word

    private fun update() {
        pickedByHand = false
        if (slots.isEmpty()) return clear()
        val raw = predictor.suggestions(slots, before)
        nextLetters = if (usesKeys) emptyMap() else letterOdds(raw.filter { it.cost == 0 }.map { it.word }, slots.size)
        val shownCaps = when {
            usesKeys -> caps
            typed.length > 1 && typed.all { !it.isLetter() || it.isUpperCase() } -> Caps.ALL
            typed.first().isUpperCase() -> Caps.FIRST
            else -> Caps.NONE
        }
        val words = raw.map { applyCaps(it.word, shownCaps) to it }.distinctBy { it.first }
        if (usesKeys) {
            val list = words.map { it.first to it.second.word }.ifEmpty { listOf(applyCaps(literal, caps) to learnForm(literal)) }
            choices = list.map { it.first }
            learnForms = list.map { it.second }
            picked = 0
            addEmoji()
            return
        }
        // Typed letter by letter: the letters come first, then other words. Space puts in the
        // best word instead when the letters aren't a word and it's a fix for them (a mistake or
        // two away, or the same letters: "im" is "I'm"), not just a longer word, but only for
        // touches, which can miss; letters spelled out in abc are meant.
        val letters = literal
        val others = words.filter { it.first != letters }
        choices = listOf(letters) + others.map { it.first }
        learnForms = listOf(learnForm(letters)) + others.map { it.second.word }
        val known = predictor.frequency(letters).takeIf { it > 0 }
            ?: words.firstOrNull { it.first == letters }?.second?.frequency ?: 0
        // The fix: the best word that's a whole word, near the best of all (a longer word the
        // sentence calls for can come first, but Space doesn't put in a word not typed yet).
        val top = others.firstOrNull()?.second?.score ?: 0
        val fixes = others.withIndex().take(3).filter { (_, w) ->
            val (shown, s) = w
            s.whole && (s.cost > 0 || letterCount(shown) == slots.size) && kotlin.math.abs(letterCount(shown) - slots.size) <= 2 &&
                s.score >= top - FIX_BEHIND
        }
        // The same letters with capitals ("i" is "I", "monday" is "Monday"), unless it's a rare
        // name and a much more common word is a fix too ("abd" is "and", not "Abd").
        val fixAt = fixes.firstOrNull { (_, w) ->
            val (shown, s) = w
            !shown.equals(letters, ignoreCase = true) ||
                s.frequency >= 60 && fixes.none { (_, o) -> !o.first.equals(letters, ignoreCase = true) && o.second.frequency >= s.frequency + RARE_GAP }
        }?.index ?: -1
        val fix = others.getOrNull(fixAt)?.second
        val case = others.getOrNull(fixAt)?.first?.equals(letters, ignoreCase = true) == true
        // A word that's hardly used ("wierd", "calender") or the same letters without an
        // apostrophe ("wont", "cant") is taken as a mistake for a much more common fix.
        val mistake = known == 0 || fix != null && predictor.user.count(letters) == 0 && fix.frequency - known >= RARE_GAP &&
            (fix.cost == 0 || known <= RARE && fix.cost <= 4)
        picked = if (mistake && fix != null && (slots.size >= 2 || case) && slots.any { it.touched }) 1 + fixAt else 0
        hasFix = fix != null
        addEmails()
        addEmoji()
    }

    private fun letterCount(word: String) = word.count { !Letters.isJoiner(it) }

    private fun applyCaps(word: String, caps: Caps): String = when {
        caps == Caps.ALL -> word.uppercase()
        // Only a word in small letters gets a capital: iPhone stays iPhone.
        caps == Caps.FIRST && word.none { it.isUpperCase() } -> word.replaceFirstChar { it.uppercaseChar() }
        else -> word
    }

    companion object {
        /** A word this common or less (out of 255) is rare enough to be a mistake for a common one. */
        private const val RARE = 30
        /** How much more common a fix has to be than a word to replace it. */
        private const val RARE_GAP = 60
        /** How far behind the best word a fix can be and still go in on Space. */
        private const val FIX_BEHIND = 1500

        /**
         * How likely each letter is at [at] (counted without joiners) in [words], the most likely
         * words first; a word that ends before it counts for the end of the word, not a letter.
         */
        fun letterOdds(words: List<String>, at: Int): Map<Char, Float> {
            val odds = HashMap<Char, Float>()
            var total = 0f
            words.forEachIndexed { i, word ->
                val w = 1f / (i + 1)
                total += w
                val letters = word.filter { !Letters.isJoiner(it) }
                if (at < letters.length) odds.merge(Letters.fold(letters[at]).lowercaseChar(), w, Float::plus)
            }
            if (total == 0f) return emptyMap()
            return odds.mapValues { it.value / total }
        }
    }
}

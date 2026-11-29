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

    /** The word before this one, for what usually follows it; null at the start of a sentence. */
    var previous: String? = null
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
        if (isSwiped) {
            // Letters after a swipe change it into a typed word.
            isSwiped = false
            pickedByHand = false
        }
        slots += slot
        typed.append(slot.shown)
        update()
    }

    fun removeLast() {
        if (slots.isEmpty()) return
        if (isSwiped || isSymbols) return clear()
        slots.removeAt(slots.lastIndex)
        typed.setLength(typed.length - 1)
        update()
    }

    fun clear() {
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
    }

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
        val raw = predictor.suggest(slots, previous)
        val shownCaps = when {
            usesKeys -> caps
            typed.length > 1 && typed.all { !it.isLetter() || it.isUpperCase() } -> Caps.ALL
            typed.first().isUpperCase() -> Caps.FIRST
            else -> Caps.NONE
        }
        val words = raw.map { applyCaps(it, shownCaps) to it }.distinctBy { it.first }
        if (usesKeys) {
            val list = words.ifEmpty { listOf(applyCaps(literal, caps) to learnForm(literal)) }
            choices = list.map { it.first }
            learnForms = list.map { it.second }
            picked = 0
            addEmoji()
            return
        }
        // Typed letter by letter: the letters come first, then other words. Space puts in the
        // best word instead when the letters aren't a word and a word of the same length fits,
        // but only for touches, which can miss; letters spelled out in abc are meant.
        val letters = literal
        val others = words.filter { !it.first.equals(letters, ignoreCase = true) }
        choices = listOf(letters) + others.map { it.first }
        learnForms = listOf(learnForm(letters)) + others.map { it.second }
        val isWord = predictor.isKnown(letters) || words.size > others.size
        val fix = others.firstOrNull()?.first?.takeIf { letterCount(it) == slots.size }
        picked = if (!isWord && fix != null && slots.size >= 2 && slots.any { it.touched }) 1 else 0
        addEmoji()
    }

    private fun letterCount(word: String) = word.count { !Letters.isJoiner(it) }

    private fun applyCaps(word: String, caps: Caps): String = when {
        caps == Caps.ALL -> word.uppercase()
        // Only a word in small letters gets a capital: iPhone stays iPhone.
        caps == Caps.FIRST && word.none { it.isUpperCase() } -> word.replaceFirstChar { it.uppercaseChar() }
        else -> word
    }
}

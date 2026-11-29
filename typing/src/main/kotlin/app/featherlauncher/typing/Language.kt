package app.featherlauncher.typing

/**
 * A language the keyboard types: its letters on the number keys, its touch layout, and how its
 * letters are compared. [code] names its word list (en.dict).
 */
class Language(
    val code: String,
    /** The language's own name for itself, as the space bar shows it: "English", "עברית". */
    val name: String,
    /** Its name in English, as Feather's settings list it: "Hebrew". */
    val englishName: String,
    /** The short label on the keyboard: "EN", "עב". */
    val label: String,
    /** The first letters, as the key back to letters shows them: "ABC", "אבג". */
    val alphabetLabel: String,
    val rightToLeft: Boolean,
    /** Whether it has capital letters, so Shift and capitalizing sentences mean something. */
    val cased: Boolean,
    /** The letters on keys 0 to 9, in the order a key cycles through them in abc. */
    keys: List<String>,
    /** The touch keyboard's letter rows, top to bottom. */
    val touchRows: List<String>,
) {
    /** keys[digit] as the letters it types, in order. */
    private val keyLetters: Array<CharArray> = keys.map { it.toCharArray() }.toTypedArray()

    /** The letters on [digit], in the order pressing it cycles through them. Empty for 0 and 1. */
    fun letters(digit: Int): CharArray = keyLetters[digit]

    /** The number key [c] is on in this language, or -1. Case, accents and final forms don't matter. */
    fun digitOf(c: Char): Int {
        val f = Letters.fold(c)
        for (d in 2..9) if (f in keyLetters[d]) return d
        return -1
    }

    override fun toString() = code

    companion object {
        private val HEBREW_KEYS = listOf("", "", "דהו", "אבג", "מנ", "יכל", "זחט", "רשת", "צק", "סעפ")
        /** The Israeli standard layout, as Gboard and Samsung have it, finals included. */
        private val HEBREW_ROWS = listOf("קראטוןםפ", "שדגכעיחלךף", "זסבהנמצתץ")

        val ENGLISH = Language(
            code = "en", name = "English", englishName = "English", label = "EN", alphabetLabel = "ABC", rightToLeft = false, cased = true,
            keys = listOf("", "", "abc", "def", "ghi", "jkl", "mno", "pqrs", "tuv", "wxyz"),
            touchRows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm"),
        )

        /**
         * Hebrew on the number keys as Israeli keypad phones have it (2 is דהו, 3 is אבג). Final
         * letters aren't on the keys: they're filled in at the end of a word.
         */
        val HEBREW = Language(
            code = "he", name = "עברית", englishName = "Hebrew", label = "עב", alphabetLabel = "אבג", rightToLeft = true, cased = false,
            keys = HEBREW_KEYS,
            touchRows = HEBREW_ROWS,
        )

        /**
         * Yiddish as it's typed on a Hebrew keyboard: the same letters on the same keys, final
         * letters included, and words spelled without nikud (וו and יי written out).
         */
        val YIDDISH = Language(
            code = "yi", name = "יידיש", englishName = "Yiddish", label = "יי", alphabetLabel = "אבג", rightToLeft = true, cased = false,
            keys = HEBREW_KEYS, touchRows = HEBREW_ROWS,
        )

        val ALL = listOf(ENGLISH, HEBREW, YIDDISH)

        fun byCode(code: String): Language? = ALL.firstOrNull { it.code == code }
    }
}

/** Comparing letters the way typing needs to: without case, accents or Hebrew final forms. */
object Letters {
    private const val FINALS = "ךםןףץ"
    private const val REGULAR = "כמנפצ"

    private val accents: Map<Char, Char> = buildMap {
        fun add(base: Char, variants: String) = variants.forEach { put(it, base) }
        add('a', "àáâãäåāăą"); add('c', "çćĉċč"); add('d', "ďđ"); add('e', "èéêëēĕėęě")
        add('g', "ĝğġģ"); add('h', "ĥħ"); add('i', "ìíîïĩīĭįı"); add('j', "ĵ"); add('k', "ķ")
        add('l', "ĺļľŀł"); add('n', "ñńņňŉ"); add('o', "òóôõöøōŏő"); add('r', "ŕŗř")
        add('s', "śŝşšß"); add('t', "ţťŧ"); add('u', "ùúûüũūŭůűų"); add('w', "ŵ"); add('y', "ýÿŷ")
        add('z', "źżž")
    }

    /** [c] in the form letters are compared in: lower case, no accent, and not a final form. */
    fun fold(c: Char): Char {
        val lower = c.lowercaseChar()
        if (lower < 'À') return lower
        val final = FINALS.indexOf(lower)
        if (final >= 0) return REGULAR[final]
        return accents[lower] ?: lower
    }

    /** Characters a word can have inside it that are skipped when matching keys: don't, e-mail, ג'ירפה. */
    fun isJoiner(c: Char) = c == '\'' || c == '-' || c == '’' || c == '"' || c == '״' || c == '׳'

    fun isHebrew(c: Char) = c in 'א'..'ת'

    /**
     * [word] with its Hebrew letters in the right form: a final form (ם) at the end of the word,
     * the regular form (מ) everywhere else. Other letters are left as they are.
     */
    fun withFinals(word: String): String {
        if (word.none(::isHebrew)) return word
        val out = word.toCharArray()
        // The last Hebrew letter, ignoring a closing quote or geresh after it.
        var last = out.lastIndex
        while (last >= 0 && !isHebrew(out[last])) last--
        for (i in out.indices) {
            val c = out[i]
            if (!isHebrew(c)) continue
            val f = FINALS.indexOf(c)
            val r = REGULAR.indexOf(c)
            // A geresh after the letter makes it a different sound (צ'), which keeps the regular form.
            val geresh = i + 1 < out.size && (out[i + 1] == '\'' || out[i + 1] == '׳')
            if (i == last && r >= 0 && !geresh && i > 0 && isHebrew(out[i - 1])) out[i] = FINALS[r]
            else if (i != last && f >= 0) out[i] = REGULAR[f]
        }
        return String(out)
    }
}

/** The number keys across every language, for T9 search: a letter of any language gives its key. */
object Keypad {
    private val digits = HashMap<Char, Char>().apply {
        for (language in Language.ALL) for (d in 2..9) for (c in language.letters(d)) put(c, '0' + d)
    }

    /** The key [c] is on ('2' for a, b, c, ד, ה, ו), the digit itself for a digit, or null. */
    fun digit(c: Char): Char? = if (c in '0'..'9') c else digits[Letters.fold(c)]
}

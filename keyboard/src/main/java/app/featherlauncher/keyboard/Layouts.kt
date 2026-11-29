package app.featherlauncher.keyboard

import app.featherlauncher.typing.Language

/** A key on the touch keyboard: what it does, what it shows, and how wide it is (a letter is 1). */
class Key(val kind: Kind, val label: String = "", val width: Float = 1f, /** What holding it types (a digit on the top row). */ val hold: String? = null) {
    enum class Kind { LETTER, TEXT, SHIFT, DELETE, SYMBOLS, MORE_SYMBOLS, LETTERS, LANGUAGE, SPACE, ENTER, GAP }

    /** The character a letter key types. */
    val char: Char get() = label[0]
}

/** The touch keyboard's layouts: letters for each language, and two pages of symbols. */
object Layouts {
    enum class Page { LETTERS, SYMBOLS, MORE_SYMBOLS }

    fun rows(page: Page, language: Language, languageKey: Boolean): List<List<Key>> = when (page) {
        Page.LETTERS -> letters(language) + listOf(bottom(Key(Key.Kind.SYMBOLS, "?123", 1.5f), languageKey))
        Page.SYMBOLS -> listOf(
            texts("1234567890"),
            texts(if (language == Language.HEBREW) "@#₪$%&-+()" else "@#$%&-+()/"),
            listOf(Key(Key.Kind.MORE_SYMBOLS, "=\\<", 1.5f)) + texts("*\"':;!?") + Key(Key.Kind.DELETE, width = 1.5f),
            bottom(Key(Key.Kind.LETTERS, language.alphabetLabel, 1.5f), languageKey),
        )
        Page.MORE_SYMBOLS -> listOf(
            texts("~`|•^={}[]"),
            texts(if (language == Language.HEBREW) "\\/_<>€£°©®" else "\\_<>€£₪°©®"),
            listOf(Key(Key.Kind.SYMBOLS, "?123", 1.5f)) + texts("…«»¿¡§¶") + Key(Key.Kind.DELETE, width = 1.5f),
            bottom(Key(Key.Kind.LETTERS, language.alphabetLabel, 1.5f), languageKey),
        )
    }

    private fun letters(language: Language): List<List<Key>> {
        val (top, middle, bottom) = language.touchRows
        return if (language.cased) listOf(
            letterRow(top, digits = true),
            listOf(Key(Key.Kind.GAP, width = 0.5f)) + letterRow(middle) + Key(Key.Kind.GAP, width = 0.5f),
            listOf(Key(Key.Kind.SHIFT, width = 1.5f)) + letterRow(bottom) + Key(Key.Kind.DELETE, width = 1.5f),
        ) else listOf(
            // No Shift without capitals: Delete goes at the end of the top row, as on Gboard.
            letterRow(top, digits = true) + Key(Key.Kind.DELETE, width = 10f - top.length),
            letterRow(middle),
            listOf(Key(Key.Kind.GAP, width = (10f - bottom.length) / 2)) + letterRow(bottom) + Key(Key.Kind.GAP, width = (10f - bottom.length) / 2),
        )
    }

    private fun bottom(switch: Key, languageKey: Boolean): List<Key> = listOfNotNull(
        switch,
        if (languageKey) Key(Key.Kind.LANGUAGE) else null,
        Key(Key.Kind.TEXT, ","),
        Key(Key.Kind.SPACE, width = if (languageKey) 4f else 5f),
        Key(Key.Kind.TEXT, "."),
        Key(Key.Kind.ENTER, width = 1.5f),
    )

    /** A row of letters; on the top row, holding one types a digit, 1 to 0 from the left, as on Gboard. */
    private fun letterRow(letters: String, digits: Boolean = false) = letters.mapIndexed { i, c ->
        Key(Key.Kind.LETTER, c.toString(), hold = if (digits && i < 10) "1234567890"[i].toString() else null)
    }
    private fun texts(symbols: String) = symbols.map { Key(Key.Kind.TEXT, it.toString()) }
}

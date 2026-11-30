package app.featherlauncher.typing

/**
 * Emoji found by their names, in one language: for searching the emoji, and for offering one
 * beside a word as it's typed ("pizza" offers 🍕). Each line of [text] is an emoji, a tab, its
 * name, then other words for it, split by | (Unicode's CLDR names). Words in [blocked] are
 * skipped.
 */
class EmojiNames(text: String, blocked: Blocklist = Blocklist.EMPTY) {
    private class Entry(val emoji: String, val name: List<String>, val words: List<String>)

    private val entries = ArrayList<Entry>()
    /** A single word to the emoji it names, the best first. */
    private val byWord = HashMap<String, ArrayList<String>>()

    init {
        for (line in text.lineSequence()) {
            val tab = line.indexOf('\t')
            if (tab <= 0) continue
            val emoji = line.substring(0, tab)
            val phrases = line.substring(tab + 1).split('|').filter { p -> p.isNotBlank() && p.split(' ').none(blocked::isBlocked) }
            if (phrases.isEmpty()) continue
            val name = split(phrases[0])
            val words = phrases.drop(1).flatMap(::split)
            entries += Entry(emoji, name, words)
            // A word suggests the emoji when it's the whole name ("pizza") or one of its keywords.
            val keys = (if (name.size == 1) name else emptyList()) + phrases.drop(1).filter { ' ' !in it }.map(::fold)
            for (k in keys.distinct()) byWord.getOrPut(k) { ArrayList() } += emoji
        }
    }

    val isEmpty get() = entries.isEmpty()

    /** The emoji for [word] typed on its own ("heart" ❤️), or null. */
    fun forWord(word: String): String? = if (word.length < 2) null else byWord[fold(word)]?.firstOrNull()

    /**
     * Emoji whose names match [query]: every word of it starts a word of the name or keywords.
     * Name matches come first.
     */
    fun search(query: String, limit: Int = 60): List<String> {
        val parts = split(query)
        if (parts.isEmpty()) return emptyList()
        fun matches(words: List<String>) = parts.all { p -> words.any { it.startsWith(p) } }
        val inName = entries.filter { matches(it.name) }
        val inWords = entries.filter { it !in inName && matches(it.name + it.words) }
        return (inName + inWords).map { it.emoji }.distinct().take(limit)
    }

    private companion object {
        fun fold(word: String) = buildString { for (c in word) if (!Letters.isJoiner(c)) append(Letters.fold(c)) }
        fun split(text: String) = text.split(' ', '-', ',', ':').filter { it.isNotBlank() }.map(::fold)
    }
}

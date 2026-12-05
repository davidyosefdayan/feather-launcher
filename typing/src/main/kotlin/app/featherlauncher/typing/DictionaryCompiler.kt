package app.featherlauncher.typing

import java.io.File
import java.util.zip.GZIPInputStream

/**
 * Turns the word lists in a folder into the keyboard's packed word lists, at build time.
 *
 * Every file named `<language>.tsv`, `<language>-<anything>.tsv` (or `.tsv.gz`) is read as a
 * word per line, then a tab and how common it is (0 to 254; no number is 0). Files for the same
 * language are merged, and the more common number wins. Each language becomes `<language>.dict`.
 * Words in `blocked.hashes` ([Blocklist]) are left out, and the list is copied beside them, so
 * the keyboard doesn't learn them either.
 *
 * A file named `<language>.ngrams.gz` (made by `ngrams.py`) is which words come after which:
 * lines of context, a tab, the next word and a tab and how many times; a line with no word is
 * how many times anything came after the context. It becomes `<language>.ngrams` ([Ngrams]).
 *
 * Usage: DictionaryCompiler <word list folder> <output folder>
 */
object DictionaryCompiler {
    @JvmStatic
    fun main(args: Array<String>) {
        val input = File(args[0])
        val output = File(args[1]).apply { mkdirs() }
        val blockedFile = File(input, "blocked.hashes")
        val blocked = if (blockedFile.exists()) Blocklist(blockedFile.readText()) else Blocklist.EMPTY
        if (blockedFile.exists()) blockedFile.copyTo(File(output, "blocked.hashes"), overwrite = true)
        val files = input.listFiles().orEmpty().filter { it.name.endsWith(".tsv") || it.name.endsWith(".tsv.gz") }
        for ((language, lists) in files.groupBy { it.name.substringBefore('.').substringBefore('-') }) {
            val words = HashMap<String, Int>()
            for (file in lists.sortedBy { it.name }) read(file) { word, frequency ->
                if (usable(word) && !blocked.isBlocked(word)) words.merge(word, frequency, ::maxOf)
            }
            val bytes = Dictionary.build(words)
            File(output, "$language.dict").writeBytes(bytes)
            println("$language: ${words.size} words, ${bytes.size / 1024} KB")
        }
        for (file in input.listFiles().orEmpty().filter { it.name.endsWith(".ngrams.gz") }) {
            val language = file.name.substringBefore('.')
            val next = HashMap<String, HashMap<String, Int>>()
            val totals = HashMap<String, Int>()
            GZIPInputStream(file.inputStream()).bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    val p = line.split('\t')
                    if (p.size < 3) continue
                    val context = p[0].split(' ').joinToString(" ") { Ngrams.key(it) }
                    val n = p[2].toIntOrNull() ?: continue
                    if (p[1].isEmpty()) totals.merge(context, n, Int::plus)
                    else if (!blocked.isBlocked(p[1])) next.getOrPut(context) { HashMap() }.merge(p[1], n, Int::plus)
                }
            }
            val bytes = Ngrams.build(next, totals)
            File(output, "$language.ngrams").writeBytes(bytes)
            println("$language: ${next.size} contexts, ${bytes.size / 1024} KB of next words")
        }
    }

    private fun read(file: File, each: (String, Int) -> Unit) {
        val stream = file.inputStream().let { if (file.name.endsWith(".gz")) GZIPInputStream(it) else it }
        stream.bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                if (line.isBlank() || line.startsWith("#")) continue
                val tab = line.indexOf('\t')
                val word = (if (tab < 0) line else line.substring(0, tab)).trim()
                val frequency = if (tab < 0) 0 else line.substring(tab + 1).trim().toIntOrNull() ?: 0
                each(word, frequency)
            }
        }
    }

    /**
     * Letters, with joiners only inside the word: "don't" yes, "'s" and "a-" no. Not a Hebrew word
     * ending in the regular form of a letter that has a final one (שלומ): those are mistakes in
     * the list. פ is allowed, as words from other languages end in it (טיפ).
     */
    private fun usable(word: String): Boolean =
        word.isNotEmpty() && word.length <= 40 && word.first().isLetter() && word.last().isLetter() &&
            word.all { it.isLetter() || Letters.isJoiner(it) } &&
            !(word.length > 1 && word.last() in "כמנצ" && Letters.isHebrew(word[word.length - 2]))
}

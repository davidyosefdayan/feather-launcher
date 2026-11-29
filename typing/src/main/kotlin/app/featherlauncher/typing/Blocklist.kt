package app.featherlauncher.typing

import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Words the keyboard never suggests or learns: curses, sexual words and the like. They can still
 * be typed letter by letter; they just never come up on their own.
 *
 * The words themselves aren't in the app or its public code: the list is kept privately, and
 * only scrambled forms of them ship ([hash]), one per line:
 * - `w <hash>`: the word.
 * - `s <length> <hash>`: any word starting with those letters.
 * - `c <length> <hash>`: any word containing them.
 *
 * Case, accents, Hebrew final letters and joiners (', ") don't matter. A word also matches with
 * up to three of the letters Hebrew joins to the front of words (ו ה ב כ ל מ ש), so a blocked
 * Hebrew word is blocked with ו or ה before it too.
 */
class Blocklist(hashed: String) {
    private val words = HashSet<Long>()
    private val starts = HashMap<Int, HashSet<Long>>()
    private val contains = HashMap<Int, HashSet<Long>>()

    init {
        for (line in hashed.lineSequence()) {
            val p = line.trim().split(' ')
            when {
                p.size == 2 && p[0] == "w" -> words += p[1].toULong(16).toLong()
                p.size == 3 && p[0] == "s" -> starts.getOrPut(p[1].toInt()) { HashSet() } += p[2].toULong(16).toLong()
                p.size == 3 && p[0] == "c" -> contains.getOrPut(p[1].toInt()) { HashSet() } += p[2].toULong(16).toLong()
            }
        }
    }

    val isEmpty get() = words.isEmpty() && starts.isEmpty() && contains.isEmpty()

    fun isBlocked(word: String): Boolean {
        if (isEmpty) return false
        val k = key(word)
        if (matches(k)) return true
        var i = 0
        while (i < 3 && i < k.length - 1 && k[i] in PREFIXES) {
            i++
            if (matches(k.substring(i))) return true
        }
        return false
    }

    private fun matches(k: String): Boolean {
        if (hash(k, 0, k.length) in words) return true
        for ((length, set) in starts) if (k.length >= length && hash(k, 0, length) in set) return true
        for ((length, set) in contains) for (from in 0..k.length - length) if (hash(k, from, from + length) in set) return true
        return false
    }

    companion object {
        private const val PREFIXES = "והבכלמש"
        val EMPTY = Blocklist("")

        /** A word in the form it's compared in: folded letters, no joiners. */
        fun key(word: String) = buildString(word.length) { for (c in word) if (!Letters.isJoiner(c)) append(Letters.fold(c)) }

        /** A one-way 64-bit hash (FNV-1a) of [k] from [from] until [to]. */
        fun hash(k: String, from: Int, to: Int): Long {
            var h = -0x340d631b7bdddcdbL
            for (c in SALT) { h = (h xor c.code.toLong()) * 0x100000001b3L }
            for (i in from until to) { h = (h xor k[i].code.toLong()) * 0x100000001b3L }
            return h
        }

        private const val SALT = "feather-keyboard:"

        /**
         * The shipped form of a readable list: one entry per line, a word (`word`), a word and
         * anything after it (`word*`), or anything containing it (`*word*`); # starts a comment.
         */
        fun hashList(readable: String): String = readable.lineSequence()
            .map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
            .map { line ->
                when {
                    line.startsWith('*') && line.endsWith('*') && line.length > 2 ->
                        key(line.trim('*')).let { "c ${it.length} ${hex(hash(it, 0, it.length))}" }
                    line.endsWith('*') -> key(line.dropLast(1)).let { "s ${it.length} ${hex(hash(it, 0, it.length))}" }
                    else -> key(line).let { "w ${hex(hash(it, 0, it.length))}" }
                }
            }.distinct().sorted().joinToString("\n", postfix = "\n")

        private fun hex(h: Long) = h.toULong().toString(16)

        /**
         * Keeping the list up to date, run by Gradle (`:keyboard:updateBlockedWords`):
         * `hash <readable list> <out>` writes the shipped form, and `clean <list> <folder>`
         * takes blocked words out of the word lists in a folder.
         */
        @JvmStatic
        fun main(args: Array<String>) {
            val readable = File(args[1]).readText()
            when (args[0]) {
                "hash" -> File(args[2]).writeText(hashList(readable))
                "clean" -> {
                    val list = Blocklist(hashList(readable))
                    for (file in File(args[2]).listFiles().orEmpty().filter { it.name.endsWith(".tsv") || it.name.endsWith(".tsv.gz") }) {
                        val gz = file.name.endsWith(".gz")
                        val lines = (if (gz) GZIPInputStream(file.inputStream()) else file.inputStream()).bufferedReader().readLines()
                        val kept = lines.filter { it.startsWith("#") || !list.isBlocked(it.substringBefore('\t').trim()) }
                        if (kept.size == lines.size) continue
                        val out = kept.joinToString("\n", postfix = "\n").toByteArray()
                        if (gz) GZIPOutputStream(file.outputStream()).use { it.write(out) } else file.writeBytes(out)
                        println("${file.name}: took out ${lines.size - kept.size}")
                    }
                }
            }
        }
    }
}

package app.featherlauncher.typing

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * A language's word list as a letter tree packed into one block of bytes, read in place (from a
 * memory-mapped file on the phone), so nothing is loaded or unpacked before typing.
 *
 * The file:
 * - "FKD1", then the number of different letters (a byte) and each letter (two bytes).
 * - The number of words (four bytes).
 * - The tree, starting with the first letters of every word.
 *
 * A group of letters that can follow one point of a word: the number of letters and the size
 * of their entries (both [varints][readVarint]), then each letter's entry, then the groups that
 * follow each letter, one after the other. An entry is four parts:
 * - the letter, as its place in the list of letters (a byte);
 * - how common the word ending here is, 1 to 255, or 0 if no word ends here;
 * - the highest of those numbers anywhere at or below this letter, so a search can go to the
 *   most common words first and skip the rest;
 * - where its group starts, counted from the end of these entries, plus 1 (a varint), or 0 if
 *   no letter follows it.
 */
class Dictionary(@PublishedApi internal val bytes: ByteBuffer) {
    val letters: CharArray
    val wordCount: Int
    private val root: Int

    init {
        val magic = ByteArray(4).also { for (i in 0..3) it[i] = bytes.get(i) }
        require(String(magic, Charsets.US_ASCII) == MAGIC) { "Not a word list" }
        val count = bytes.get(4).toInt() and 0xFF
        letters = CharArray(count) { bytes.getChar(5 + it * 2) }
        wordCount = bytes.getInt(5 + count * 2)
        root = 9 + count * 2
    }

    /** The first letters of every word, for [forEachLetter]. */
    fun root(): Int = root

    /**
     * Calls [visit] for each letter in the group at [group]: the letter, how common the word
     * ending there is (0 if none), the highest such number at or below it, and its group (or -1).
     */
    inline fun forEachLetter(group: Int, visit: (letter: Char, frequency: Int, best: Int, next: Int) -> Unit) {
        var p = group
        var count = 0
        var shift = 0
        while (true) {
            val b = bytes.get(p++).toInt()
            count = count or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) break
            shift += 7
        }
        var size = 0
        shift = 0
        while (true) {
            val b = bytes.get(p++).toInt()
            size = size or ((b and 0x7F) shl shift)
            if (b and 0x80 == 0) break
            shift += 7
        }
        val end = p + size
        repeat(count) {
            val letter = letters[bytes.get(p).toInt() and 0xFF]
            val frequency = bytes.get(p + 1).toInt() and 0xFF
            val best = bytes.get(p + 2).toInt() and 0xFF
            p += 3
            var at = 0
            shift = 0
            while (true) {
                val b = bytes.get(p++).toInt()
                at = at or ((b and 0x7F) shl shift)
                if (b and 0x80 == 0) break
                shift += 7
            }
            visit(letter, frequency, best, if (at == 0) -1 else end + at - 1)
        }
    }

    /** How common [word] is (1 to 255), spelled exactly so, or 0 if it isn't in the list. */
    fun frequency(word: String): Int {
        var group = root
        for (i in word.indices) {
            var found = -1
            var frequency = 0
            forEachLetter(group) { letter, f, _, next ->
                if (found == -1 && letter == word[i]) {
                    found = next
                    frequency = f
                    if (i == word.lastIndex) return frequency
                }
            }
            if (found == -1) return 0
            group = found
        }
        return 0
    }

    companion object {
        const val MAGIC = "FKD1"

        /**
         * Packs [words] (each with how common it is, 0 to 254) into a word list. Words are kept
         * as spelled; an empty word is skipped.
         */
        fun build(words: Map<String, Int>): ByteArray {
            val sorted = words.keys.filter { it.isNotEmpty() }.sorted()
            val letters = sorted.flatMap { it.toList() }.toSortedSet().toCharArray()
            require(letters.size <= 255) { "Too many different letters: ${letters.size}" }
            val index = letters.withIndex().associate { (i, c) -> c to i }
            val frequency = IntArray(sorted.size) { (words.getValue(sorted[it]).coerceIn(0, 254)) + 1 }

            /** The group for the words in [lo] until [hi], which all share their first [depth] letters. */
            fun group(lo: Int, hi: Int, depth: Int): ByteArray {
                val entries = ByteArrayOutputStream()
                val below = ByteArrayOutputStream()
                var count = 0
                var i = lo
                // Words exactly [depth] long sort first; they end at the letter above, not here.
                while (i < hi && sorted[i].length == depth) i++
                while (i < hi) {
                    val letter = sorted[i][depth]
                    var j = i
                    while (j < hi && sorted[j][depth] == letter) j++
                    // Words in i until j continue with this letter; one of them may end with it.
                    val ends = sorted[i].length == depth + 1
                    var best = 0
                    for (k in i until j) best = maxOf(best, frequency[k])
                    entries.write(index.getValue(letter))
                    entries.write(if (ends) frequency[i] else 0)
                    entries.write(best)
                    val hasNext = j - i > (if (ends) 1 else 0)
                    if (hasNext) {
                        writeVarint(entries, below.size() + 1)
                        below.write(group(i, j, depth + 1))
                    } else {
                        writeVarint(entries, 0)
                    }
                    count++
                    i = j
                }
                val out = ByteArrayOutputStream()
                writeVarint(out, count)
                writeVarint(out, entries.size())
                entries.writeTo(out)
                below.writeTo(out)
                return out.toByteArray()
            }

            val out = ByteArrayOutputStream()
            out.write(MAGIC.toByteArray(Charsets.US_ASCII))
            out.write(letters.size)
            for (c in letters) { out.write(c.code shr 8); out.write(c.code and 0xFF) }
            val n = sorted.size
            out.write(n ushr 24); out.write((n ushr 16) and 0xFF); out.write((n ushr 8) and 0xFF); out.write(n and 0xFF)
            out.write(group(0, sorted.size, 0))
            return out.toByteArray()
        }

        private fun writeVarint(out: ByteArrayOutputStream, value: Int) {
            var v = value
            while (v >= 0x80) {
                out.write((v and 0x7F) or 0x80)
                v = v ushr 7
            }
            out.write(v)
        }
    }
}

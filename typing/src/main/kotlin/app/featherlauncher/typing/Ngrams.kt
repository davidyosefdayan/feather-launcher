package app.featherlauncher.typing

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Which words usually come after one or two words, counted from a lot of real writing: "going"
 * is followed by "to", "thank" by "you", and a sentence often starts with "I". Packed into one
 * block of bytes and read in place (memory-mapped on the phone), like [Dictionary].
 *
 * A context is one or two words before, folded ([key]); [START] stands for the start of a
 * sentence. For each context the file keeps its most likely next words, each with how likely it
 * is after that context.
 *
 * The file:
 * - "FKN1", the number of words (four bytes), where each word's letters start (four bytes each,
 *   one more than the words), and the letters (two bytes each).
 * - The number of contexts (four bytes), each context's [hash] (eight bytes each, in order),
 *   where each context's next words start (four bytes each, one more than the contexts).
 * - The next words: four bytes each, the word's number shifted up a byte, with how likely it is
 *   in the low byte ([QUANT] × −ln of the chance, so 0 is certain).
 */
class Ngrams(private val bytes: ByteBuffer) {
    private val wordCount: Int
    private val wordStarts: Int
    private val letters: Int
    private val contextCount: Int
    private val hashes: Int
    private val entryStarts: Int
    private val entries: Int

    init {
        val magic = ByteArray(4).also { for (i in 0..3) it[i] = bytes.get(i) }
        require(String(magic, Charsets.US_ASCII) == MAGIC) { "Not a list of next words" }
        wordCount = bytes.getInt(4)
        wordStarts = 8
        letters = wordStarts + (wordCount + 1) * 4
        val letterCount = bytes.getInt(wordStarts + wordCount * 4)
        var p = letters + letterCount * 2
        contextCount = bytes.getInt(p)
        p += 4
        hashes = p
        entryStarts = hashes + contextCount * 8
        entries = entryStarts + (contextCount + 1) * 4
    }

    private fun word(id: Int): String {
        val start = bytes.getInt(wordStarts + id * 4)
        val end = bytes.getInt(wordStarts + (id + 1) * 4)
        val chars = CharArray(end - start) { bytes.getChar(letters + (start + it) * 2) }
        return String(chars)
    }

    private fun find(hash: Long): Int {
        var lo = 0
        var hi = contextCount - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val h = bytes.getLong(hashes + mid * 8)
            when {
                h < hash -> lo = mid + 1
                h > hash -> hi = mid - 1
                else -> return mid
            }
        }
        return -1
    }

    /**
     * The words most likely after [context] (one or two words, the last one last), most likely
     * first, each with the chance of it coming next (0 to 1). Empty if the context isn't known.
     */
    fun after(context: List<String>): List<Pair<String, Double>> {
        if (context.isEmpty()) return emptyList()
        val i = find(hash(context.joinToString(" ") { key(it) }))
        if (i < 0) return emptyList()
        val from = bytes.getInt(entryStarts + i * 4)
        val to = bytes.getInt(entryStarts + (i + 1) * 4)
        return (from until to).map {
            val e = bytes.getInt(entries + it * 4)
            word(e ushr 8) to exp(-(e and 0xFF) / QUANT)
        }
    }

    companion object {
        const val MAGIC = "FKN1"
        /** The start of a sentence, as a context word. */
        const val START = "<s>"
        private const val QUANT = 16.0

        /** A context word as it's looked up: small letters, plain forms, no joiners. */
        fun key(word: String): String = if (word == START) word else
            buildString(word.length) { for (c in word) if (!Letters.isJoiner(c)) append(Letters.fold(c).lowercaseChar()) }

        /** FNV-1a, 64 bits. */
        fun hash(s: String): Long {
            var h = -0x340d631b7bdddcdbL
            for (c in s) {
                h = h xor (c.code.toLong() and 0xFFFF)
                h *= 0x100000001b3L
            }
            return h
        }

        /**
         * Packs [next]: for each context (its words joined by a space, as [key] makes them), its
         * next words with how many times each came after it, out of [totals] times anything came
         * after it (the sum of its next words if not given). Keeps the [keep] most common for
         * each context.
         */
        fun build(next: Map<String, Map<String, Int>>, totals: Map<String, Int> = emptyMap(), keep: Int = 24): ByteArray {
            val ids = HashMap<String, Int>()
            val words = ArrayList<String>()
            class Context(val hash: Long, val entries: IntArray)
            val contexts = ArrayList<Context>()
            for ((context, counts) in next) {
                val total = maxOf(totals[context] ?: 0, counts.values.sum()).toDouble()
                if (total <= 0) continue
                val top = counts.entries.sortedByDescending { it.value }.take(keep)
                val entries = top.map { (w, n) ->
                    val id = ids.getOrPut(w) { words += w; words.size - 1 }
                    val q = (-ln(n / total) * QUANT).roundToInt().coerceIn(0, 255)
                    (id shl 8) or q
                }.toIntArray()
                contexts += Context(hash(context), entries)
            }
            contexts.sortBy { it.hash }
            // Two contexts with the same hash: only the first is kept.
            val unique = contexts.filterIndexed { i, c -> i == 0 || contexts[i - 1].hash != c.hash }
            require(words.size < (1 shl 24)) { "Too many words" }

            val out = ByteArrayOutputStream()
            val data = DataOutputStream(out)
            data.write(MAGIC.toByteArray(Charsets.US_ASCII))
            data.writeInt(words.size)
            var at = 0
            for (w in words) { data.writeInt(at); at += w.length }
            data.writeInt(at)
            for (w in words) for (c in w) data.writeChar(c.code)
            data.writeInt(unique.size)
            for (c in unique) data.writeLong(c.hash)
            at = 0
            for (c in unique) { data.writeInt(at); at += c.entries.size }
            data.writeInt(at)
            for (c in unique) for (e in c.entries) data.writeInt(e)
            data.flush()
            return out.toByteArray()
        }
    }
}

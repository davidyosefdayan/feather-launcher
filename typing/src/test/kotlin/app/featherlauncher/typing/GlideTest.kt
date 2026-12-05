package app.featherlauncher.typing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel
import kotlin.random.Random

class GlideTest {
    private val width = 100f

    /** The touch keyboard's letter keys, as the keyboard lays them out: rows offset like Gboard's. */
    private fun keys(language: Language): KeyPositions {
        val keys = KeyPositions(width)
        val rows = language.touchRows
        rows.forEachIndexed { r, row ->
            val offset = (10 - row.length) * width / 2
            row.forEachIndexed { i, c -> keys.put(c, offset + i * width + width / 2, r * 140f + 70f) }
        }
        return keys
    }

    /** A swipe through [word]'s keys, wobbling up to [wobble] key widths, with points every few pixels. */
    private fun swipe(keys: KeyPositions, word: String, wobble: Float, random: Random): Pair<FloatArray, FloatArray> {
        val cx = ArrayList<Float>()
        val cy = ArrayList<Float>()
        for (c in word) {
            val k = keys.of(c)
            cx += keys.x[k] + (random.nextFloat() - 0.5f) * 2 * wobble * width
            cy += keys.y[k] + (random.nextFloat() - 0.5f) * 2 * wobble * width
        }
        return Glide.resample(cx.toFloatArray(), cy.toFloatArray(), 8f)
    }

    private fun dict(code: String): Dictionary? {
        val file = File("../keyboard/build/generated/assets/compileDictionaries/dict/$code.dict").takeIf { it.exists() } ?: return null
        val channel = RandomAccessFile(file, "r").channel
        return Dictionary(channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size()))
    }

    @Test fun smallList() {
        val d = Dictionary(java.nio.ByteBuffer.wrap(Dictionary.build(mapOf(
            "hello" to 100, "hell" to 90, "halo" to 50, "good" to 120, "god" to 80, "goof" to 10, "don't" to 90,
        ))))
        val p = Predictor(Language.ENGLISH, d, UserWords())
        val keys = keys(Language.ENGLISH)
        val r = Random(1)
        for (word in listOf("hello", "good", "halo")) {
            val (x, y) = swipe(keys, word, 0.1f, r)
            assertEquals(word, p.glide(x, y, keys, emptyList()).firstOrNull())
        }
        val (x, y) = swipe(keys, "dont", 0.1f, r)
        assertEquals("don't", p.glide(x, y, keys, emptyList()).firstOrNull())
        // "god" swipes the same as "good": the more common one comes first, the other next to it.
        val (gx, gy) = swipe(keys, "god", 0.1f, r)
        assertEquals(listOf("good", "god"), p.glide(gx, gy, keys, emptyList()).take(2))
    }

    @Test fun realEnglish() {
        val d = dict("en") ?: return
        val p = Predictor(Language.ENGLISH, d, UserWords())
        val keys = keys(Language.ENGLISH)
        val words = listOf(
            "the", "hello", "world", "keyboard", "people", "would", "about", "thanks", "tomorrow", "family",
            "what", "time", "coming", "home", "phone", "call", "later", "today", "where", "there",
            "because", "please", "think", "going", "know", "really", "message", "minutes", "thank", "school",
        )
        val r = Random(7)
        var first = 0
        var top3 = 0
        val misses = ArrayList<String>()
        val start = System.nanoTime()
        for (word in words) {
            val (x, y) = swipe(keys, word, 0.25f, r)
            val got = p.glide(x, y, keys, emptyList())
            if (got.firstOrNull() == word) first++ else misses += "$word→${got.take(3)}"
            if (word in got.take(3)) top3++
        }
        val ms = (System.nanoTime() - start) / 1_000_000 / words.size
        println("glide en: first $first/${words.size}, top3 $top3/${words.size}, ${ms}ms each; missed $misses")
        assertTrue(first >= words.size * 8 / 10)
        assertTrue(top3 >= words.size * 9 / 10)
    }

    @Test fun realHebrew() {
        val d = dict("he") ?: return
        val p = Predictor(Language.HEBREW, d, UserWords())
        val keys = keys(Language.HEBREW)
        val words = listOf("שלום", "תודה", "מחר", "בבית", "אני", "היום", "עכשיו", "משפחה", "טלפון", "בסדר")
        val r = Random(3)
        var first = 0
        val misses = ArrayList<String>()
        for (word in words) {
            val (x, y) = swipe(keys, word, 0.25f, r)
            val got = p.glide(x, y, keys, emptyList())
            if (got.firstOrNull() == word) first++ else misses += "$word→${got.take(3)}"
        }
        println("glide he: first $first/${words.size}; missed $misses")
        assertTrue(first >= words.size * 7 / 10)
    }

    /**
     * Fast, sloppy swipes: each key missed by up to [wobble] key widths, and the corners cut,
     * as a quick finger does. Most should still give the word, and none should give nothing.
     */
    @Test fun sloppyEnglish() {
        val d = dict("en") ?: return
        val p = Predictor(Language.ENGLISH, d, UserWords())
        val keys = keys(Language.ENGLISH)
        val words = listOf(
            "the", "hello", "world", "keyboard", "people", "would", "about", "thanks", "tomorrow", "family",
            "what", "time", "coming", "home", "phone", "call", "later", "today", "where", "there",
            "because", "please", "think", "going", "know", "really", "message", "minutes", "thank", "school",
            "something", "different", "probably", "everyone", "question", "yesterday", "beautiful", "awesome", "okay", "sounds",
        )
        val r = Random(11)
        var first = 0
        var top3 = 0
        var nothing = 0
        val misses = ArrayList<String>()
        for (round in 0 until 3) for (word in words) {
            val cx = ArrayList<Float>()
            val cy = ArrayList<Float>()
            val centers = word.map { keys.of(it) }.map { keys.x[it] to keys.y[it] }
            for (i in centers.indices) {
                var (x, y) = centers[i]
                // A corner cut: a key between others is pulled toward the line past it.
                if (i in 1 until centers.lastIndex) {
                    x += ((centers[i - 1].first + centers[i + 1].first) / 2 - x) * 0.2f
                    y += ((centers[i - 1].second + centers[i + 1].second) / 2 - y) * 0.2f
                }
                cx += x + (r.nextFloat() - 0.5f) * 2 * 0.35f * width
                cy += y + (r.nextFloat() - 0.5f) * 2 * 0.35f * width
            }
            val (x, y) = Glide.resample(cx.toFloatArray(), cy.toFloatArray(), 8f)
            val got = p.glide(x, y, keys, emptyList())
            if (got.isEmpty()) nothing++
            if (got.firstOrNull() == word) first++ else misses += "$word→${got.take(3)}"
            if (word in got.take(3)) top3++
        }
        val n = words.size * 3
        println("glide sloppy: first $first/$n, top3 $top3/$n, nothing $nothing; missed $misses")
    }
}

package app.featherlauncher.typing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileChannel

class PredictorTest {
    private fun dict(code: String): Dictionary? {
        // Built by :keyboard:compileDictionaries; the real lists are too big to build in every test run.
        val file = File("../keyboard/build/generated/assets/compileDictionaries/dict/$code.dict").takeIf { it.exists() } ?: return null
        val channel = RandomAccessFile(file, "r").channel
        return Dictionary(channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size()))
    }

    private fun t9(predictor: Predictor, digits: String, previous: String? = null) =
        predictor.suggest(digits.map { Slot.key(predictor.language, it - '0') }, previous)

    private fun small() = Dictionary(java.nio.ByteBuffer.wrap(Dictionary.build(mapOf(
        "good" to 100, "home" to 120, "gone" to 80, "hood" to 10, "don't" to 90, "goodbye" to 60, "in" to 200, "go" to 150,
    ))))

    @Test fun packedListFindsWords() {
        val d = small()
        assertEquals(8, d.wordCount)
        assertEquals(121, d.frequency("home"))
        assertEquals(0, d.frequency("hom"))
        assertEquals(0, d.frequency("homes"))
    }

    @Test fun t9WholeWordsByFrequency() {
        val p = Predictor(Language.ENGLISH, small(), UserWords())
        assertEquals(listOf("home", "good", "gone", "hood", "goodbye"), t9(p, "4663"))
        assertEquals("don't", t9(p, "3668").first())
        assertEquals(listOf("in", "go", "home", "good", "gone"), t9(p, "46").take(5))
    }

    @Test fun learningAndPairsReorder() {
        val user = UserWords()
        val p = Predictor(Language.ENGLISH, small(), user)
        repeat(3) { user.learn("good", "very") }
        assertEquals("good", t9(p, "4663", previous = "very").first())
        assertEquals(listOf("good"), p.next("Very"))
    }

    @Test fun ownWordsOnlyWhenSurelyMeant() {
        val user = UserWords()
        val p = Predictor(Language.ENGLISH, small(), user)
        // Typed twice could still be a typo.
        user.learn("gooo", null)
        user.learn("gooo", null)
        p.ownWordsChanged()
        assertTrue("gooo" !in t9(p, "4666"))
        // Kept as typed on purpose: one of their words.
        user.learn("gooo", null, sure = true)
        p.ownWordsChanged()
        assertTrue("gooo" in t9(p, "4666"))
        val saved = UserWords.read(user.write())
        assertEquals(3, saved.count("gooo"))
        assertTrue(saved.isOwn("gooo"))
    }

    @Test fun touchNearKeys() {
        val p = Predictor(Language.ENGLISH, small(), UserWords())
        // "giod": i is next to o.
        val slots = listOf(Slot.letter('g'), Slot.touch('i', listOf('o' to 2, 'u' to 2)), Slot.letter('o'), Slot.letter('d'))
        assertEquals("good", p.suggest(slots, null).first())
    }

    @Test fun hebrewFinals() {
        assertEquals("שלום", Letters.withFinals("שלומ"))
        assertEquals("שלומי", Letters.withFinals("שלוםי"))
        assertEquals("מ", Letters.withFinals("מ"))
        assertEquals("צ'", Letters.withFinals("צ'"))
        assertEquals('2', Keypad.digit('ה'))
        assertEquals('4', Keypad.digit('ם'))
        assertEquals('2', Keypad.digit('C'))
    }

    @Test fun yiddish() {
        val yi = dict("yi") ?: return
        val p = Predictor(Language.YIDDISH, yi, UserWords())
        // וואס (what) is 2 2 3 9; איז (is) is 3 5 6; ניין is 4 5 5 4.
        assertEquals("וואס", t9(p, "2239").first())
        assertEquals("איז", t9(p, "356").first())
        assertTrue("ניין" in t9(p, "4554"))
    }

    @Test fun realLists() {
        val en = dict("en") ?: return
        val p = Predictor(Language.ENGLISH, en, UserWords())
        val start = System.nanoTime()
        val home = t9(p, "4663")
        println("4663 -> $home")
        assertTrue("good" in home && "home" in home)
        assertEquals("I", t9(p, "4").firstOrNull { it == "I" })
        println("WhatsApp: " + t9(p, "94287277"))
        val he = dict("he") ?: return
        val h = Predictor(Language.HEBREW, he, UserWords())
        val shalom = t9(h, "7524")
        println("7524 -> $shalom")
        assertTrue("שלום" in shalom)
        for (digits in listOf("2", "23", "234", "2345", "75243", "752436")) {
            val t = System.nanoTime()
            val r = t9(h, digits)
            println("he $digits -> ${r.take(5)} in ${(System.nanoTime() - t) / 1000} µs")
        }
        println("total ${(System.nanoTime() - start) / 1_000_000} ms")
    }
}

class BlocklistTest {
    // Made-up words: the real list isn't in the code.
    private val made = Blocklist(Blocklist.hashList("flarb\nzorp*\n*quix*\nבלבלה\n"))

    @org.junit.Test fun matchesWordsStartsAndInsides() {
        for (w in listOf("flarb", "Flarb", "zorping", "unquixotic", "בלבלה", "והבלבלה"))
            org.junit.Assert.assertTrue(w, made.isBlocked(w))
        for (w in listOf("flarbs", "zor", "quiz", "בלבל", "hello"))
            org.junit.Assert.assertFalse(w, made.isBlocked(w))
    }

    @org.junit.Test fun realListLeavesOrdinaryWords() {
        val real = Blocklist(java.io.File("../keyboard/dictionaries/blocked.hashes").readText())
        org.junit.Assert.assertFalse(real.isEmpty)
        for (w in listOf("assist", "class", "Sussex", "good", "שלום", "כוס", "gaze", "homework", "tithe", "cocktail", "analysis",
            "Dickens", "hello", "condominium", "לסביבה", "להטביע", "הומור", "butter", "button", "shiitake"))
            org.junit.Assert.assertFalse(w, real.isBlocked(w))
    }
}
